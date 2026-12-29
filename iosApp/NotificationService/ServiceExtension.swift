import CryptoKit
import Foundation
import Security
import UserNotifications

// RemotePi Notification Service Extension (NSE).
//
// Contract (O2 app-bridge <-> NSE boundary, relay v0.7.0, O1 Move 3):
// - Payload is the OPAQUE {k, n, c} envelope verbatim (k = push kind, n = 12-byte Base64 nonce,
//   c = Base64 ciphertext || 16-byte GCM tag); `aps.mutable-content` = 1.
// - Decrypt: AES-256-GCM, AAD = ASCII "rp1"; key = the 32-byte Base64 `pushKey` fetched from the
//   iOS Keychain ACCESS GROUP shared by app and NSE (entitlements, S12-reserved plumbing).
// - `aps-collapse-id` = promptId (relay clamps to 64 B); dedupe by promptId is registered BEFORE
//   the mute filter (Android-pinned order).
// - The NSE must NOT: re-register tokens, transform the envelope beyond the contract, log
//   ciphertext or key material, or assume any FCM budget (APNs path: relay final JSON <= 4041 B,
//   body budget 2900 B).
final class NotificationService: UNNotificationServiceExtension {
    private static let aad = Data("rp1".utf8)
    private static let keychainService = "dev.j3pf.rp.secrets"
    private static let sharedAccessGroup: String? = {
        guard
            let raw = Bundle.main.object(forInfoDictionaryKey: "RPKeychainAccessGroup") as? String,
            !raw.isEmpty,
            !raw.contains("$(")
        else {
            return nil
        }
        return raw
    }()
    private static let pushKeyAccount = "rp_nse_push_key"
    private static let mutedAgentsAccount = "rp_nse_muted_agents"
    private static let criticalAlwaysAccount = "rp_nse_critical_always"
    // Optional NSE-scoped E2E accounts (populated only if the host app opts in to mirroring
    // per-machine enc1 push keys into the shared NSE Keychain group; main app keeps rp_device_e2e
    // isolated in its app-private Keychain group by default, in which case NSE fails closed).
    private static let enc1KeysAccount = "rp_nse_e2e_keys"
    private static let enc1DeviceKeyAccount = "rp_nse_device_e2e"
    private static let enc1MachinePubkeysAccount = "rp_nse_machine_pubkeys"
    private static let enc1HkdfInfo = Data("rp-e2e-v1".utf8)
    private static let enc1KeyIdLength = 22
    private static let maxSeenPromptIds = 256
    private static let dedupeLock = NSLock()
    private static var seenPromptIds = Set<String>()
    private static var seenPromptOrder = [String]()
    private static let keyCacheLock = NSLock()
    private static var cachedPushKeyB64: String?

    private let handlerLock = NSLock()
    private var contentHandler: ((UNNotificationContent) -> Void)?
    private var bestAttemptContent: UNMutableNotificationContent?

    private func deliver(_ content: UNNotificationContent) {
        handlerLock.lock()
        let handler = contentHandler
        contentHandler = nil
        handlerLock.unlock()
        handler?(content)
    }

    private static func silence(_ content: UNMutableNotificationContent) {
        content.title = ""
        content.subtitle = ""
        content.body = ""
        content.sound = nil
        content.badge = nil
        content.interruptionLevel = .passive
    }

    override func didReceive(
        _ request: UNNotificationRequest,
        withContentHandler contentHandler: @escaping (UNNotificationContent) -> Void,
    ) {
        let best = (request.content.mutableCopy() as? UNMutableNotificationContent) ?? UNMutableNotificationContent()
        best.userInfo = request.content.userInfo
        handlerLock.lock()
        self.contentHandler = contentHandler
        self.bestAttemptContent = best
        handlerLock.unlock()

        guard
            let k = request.content.userInfo["k"] as? String,
            let nonceB64 = request.content.userInfo["n"] as? String,
            let cipherB64 = request.content.userInfo["c"] as? String,
            let plaintext = Self.decryptWithCachedPushKey(nonceB64: nonceB64, cipherB64: cipherB64),
            let outerJson = (try? JSONSerialization.jsonObject(with: Data(plaintext.utf8))) as? [String: Any]
        else {
            deliver(best)
            return
        }

        let json: [String: Any]
        if outerJson["enc"] != nil {
            if let sealed = outerJson["enc"] as? [String: Any],
               let opened = Self.openSealedPush(enc: sealed)
            {
                json = opened
            } else {
                handleSealedFallback(kind: k, outerJson: outerJson, request: request, best: best)
                return
            }
        } else {
            json = outerJson
        }

        let promptId =
            (json["promptId"] as? String)
                ?? (outerJson["promptId"] as? String)
                ?? (request.content.userInfo["aps-collapse-id"] as? String)
        let agentId = (json["agentId"] as? String) ?? (outerJson["agentId"] as? String)
        if k != "cancel" {
            if let promptId, !promptId.isEmpty {
                // Register promptId dedupe BEFORE the mute filter (Android-pinned order).
                if !Self.markFirstSeen(promptId: promptId) {
                    Self.silence(best)
                    deliver(best)
                    return
                }
            }

            let danger = (json["danger"] as? String) ?? (outerJson["danger"] as? String)
            if let agentId, Self.isMuted(agentId: agentId, isCritical: danger == "high") {
                Self.silence(best)
                deliver(best)
                return
            }
        }

        let machineName = ((json["machineName"] as? String)?.isEmpty == false ? (json["machineName"] as? String) : nil) ?? "RP"
        let agentLabel = ((json["agentLabel"] as? String)?.isEmpty == false ? (json["agentLabel"] as? String) : nil) ?? "agent"
        best.title = "\(machineName) · \(agentLabel)"

        let redacted = (json["redacted"] as? Bool) == true
        let titleText = redacted ? nil : Self.cleanPreview((json["title"] as? String))
        let previewText = redacted ? nil : Self.cleanPreview((json["preview"] as? String))
        let messageText = redacted ? nil : Self.cleanPreview((json["message"] as? String))
        let detailText = redacted ? nil : Self.cleanPreview((json["detail"] as? String))

        switch k {
        case "prompt":
            if let titleText, !titleText.isEmpty, let messageText, !messageText.isEmpty {
                best.body = "\(titleText)\n\(messageText)"
            } else {
                best.body = titleText ?? messageText ?? "Acción requerida"
            }
        case "settled":
            best.body = previewText ?? messageText ?? "Terminado"
        case "terminal_wait":
            if let titleText, !titleText.isEmpty {
                best.body = "Esperando en la terminal: \(titleText)"
            } else {
                best.body = "Esperando en la terminal"
            }
        case "error":
            best.body = detailText ?? messageText ?? titleText ?? "Error en el agente"
        case "test":
            best.title = titleText ?? "RemotePi"
            best.body = messageText ?? previewText ?? "Notificación de prueba"
        case "cancel":
            handleCancel(promptId: promptId, best: best)
            return
        default:
            best.body = titleText ?? previewText ?? messageText ?? best.body
        }

        if let agentId, !agentId.isEmpty {
            best.threadIdentifier = "rp.agent.\(agentId)"
        }

        deliver(best)
    }

    private func handleCancel(promptId: String?, best: UNMutableNotificationContent) {
        Self.silence(best)
        if let promptId, !promptId.isEmpty {
            let center = UNUserNotificationCenter.current()
            center.removeDeliveredNotifications(withIdentifiers: [promptId])
            center.removePendingNotificationRequests(withIdentifiers: [promptId])
            center.getDeliveredNotifications { notifications in
                let matchingIds = notifications
                    .filter { notification in
                        let collapseId = notification.request.content.userInfo["aps-collapse-id"] as? String
                        return notification.request.identifier == promptId || collapseId == promptId
                    }
                    .map(\.request.identifier)
                if !matchingIds.isEmpty {
                    center.removeDeliveredNotifications(withIdentifiers: matchingIds)
                }
                self.deliver(best)
            }
            return
        }
        deliver(best)
    }

    /// Fail-closed handler for `enc1` sealed push envelopes when NSE cannot unseal `json["enc"]`
    /// (for example because the device P-256 identity remains isolated in the app-private Keychain
    /// group, or a machine key is unavailable). Never leaks raw JSON and still honors dedupe/mute
    /// filters whenever outer routing metadata is present.
    private func handleSealedFallback(
        kind: String,
        outerJson: [String: Any],
        request: UNNotificationRequest,
        best: UNMutableNotificationContent
    ) {
        let promptId = (outerJson["promptId"] as? String) ?? (request.content.userInfo["aps-collapse-id"] as? String)
        let agentId = outerJson["agentId"] as? String

        if kind == "cancel" {
            handleCancel(promptId: promptId, best: best)
            return
        }

        if let promptId, !promptId.isEmpty {
            if !Self.markFirstSeen(promptId: promptId) {
                Self.silence(best)
                deliver(best)
                return
            }
        }

        let danger = outerJson["danger"] as? String
        if let agentId, !agentId.isEmpty, Self.isMuted(agentId: agentId, isCritical: danger == "high") {
            Self.silence(best)
            deliver(best)
            return
        }

        let outerMachine = Self.cleanPreview(outerJson["machineName"] as? String, maxLen: 60)
        let outerAgent = Self.cleanPreview(outerJson["agentLabel"] as? String, maxLen: 60)
        let encryptedLabel = (kind == "prompt") ? "Nueva solicitud cifrada" : "Notificación cifrada"

        if let outerMachine, !outerMachine.isEmpty, let outerAgent, !outerAgent.isEmpty {
            best.title = "\(outerMachine) · \(outerAgent)"
            best.subtitle = encryptedLabel
        } else {
            best.title = encryptedLabel
            best.subtitle = ""
        }
        best.body = (kind == "prompt") ? "Abre RP para ver y responder" : "Abre RP para ver el contenido"

        if let agentId, !agentId.isEmpty {
            best.threadIdentifier = "rp.agent.\(agentId)"
        }

        deliver(best)
    }

    override func serviceExtensionTimeWillExpire() {
        handlerLock.lock()
        let best = bestAttemptContent
        handlerLock.unlock()
        if let best {
            deliver(best)
        }
    }

    private static func markFirstSeen(promptId: String) -> Bool {
        dedupeLock.lock()
        defer { dedupeLock.unlock() }
        guard seenPromptIds.insert(promptId).inserted else {
            return false
        }
        seenPromptOrder.append(promptId)
        while seenPromptOrder.count > maxSeenPromptIds {
            let evicted = seenPromptOrder.removeFirst()
            seenPromptIds.remove(evicted)
        }
        return true
    }

    private static func isMuted(agentId: String, isCritical: Bool) -> Bool {
        let criticalAlways = (readKeychainString(account: criticalAlwaysAccount) ?? "true") != "false"
        if isCritical && criticalAlways { return false }
        guard let raw = readKeychainString(account: mutedAgentsAccount), !raw.isEmpty else {
            return false
        }
        let muted = Set(raw.split(separator: ",").map(String.init))
        return muted.contains(agentId)
    }

    private static func isRawJsonOrCode(_ s: String) -> Bool {
        let t = s.trimmingCharacters(in: .whitespacesAndNewlines)
        return t.hasPrefix("{") || t.hasPrefix("[") || t.hasPrefix("```")
    }

    private static func cleanPreview(_ raw: String?, maxLen: Int = 140) -> String? {
        guard let raw else { return nil }
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty || isRawJsonOrCode(trimmed) { return nil }
        let cleaned = trimmed
            .components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty && !isRawJsonOrCode($0) }
            .joined(separator: " ")
            .replacingOccurrences(of: "**", with: "")
            .replacingOccurrences(of: "__", with: "")
            .replacingOccurrences(of: "`", with: "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        if cleaned.isEmpty || isRawJsonOrCode(cleaned) { return nil }
        if cleaned.count <= maxLen { return cleaned }
        return String(cleaned.prefix(maxLen)) + "…"
    }

    private static func decryptWithCachedPushKey(
        nonceB64: String,
        cipherB64: String
    ) -> String? {
        keyCacheLock.lock()
        let cached = cachedPushKeyB64
        keyCacheLock.unlock()

        if let cached,
           let plaintext = decryptEnvelope(pushKeyB64: cached, nonceB64: nonceB64, cipherB64: cipherB64)
        {
            return plaintext
        }

        // Cache miss or decrypt failure (e.g. key rotation): invalidate, re-read Keychain once, and retry once.
        let fresh = readKeychainString(account: pushKeyAccount)
        keyCacheLock.lock()
        cachedPushKeyB64 = fresh
        keyCacheLock.unlock()

        guard let fresh, fresh != cached else {
            return nil
        }
        return decryptEnvelope(pushKeyB64: fresh, nonceB64: nonceB64, cipherB64: cipherB64)
    }

    private static func decryptEnvelope(
        pushKeyB64: String,
        nonceB64: String,
        cipherB64: String,
    ) -> String? {
        guard
            let keyData = Data(base64Encoded: pushKeyB64),
            keyData.count == 32,
            let nonceData = Data(base64Encoded: nonceB64),
            nonceData.count == 12,
            let combinedCipher = Data(base64Encoded: cipherB64),
            combinedCipher.count >= 16
        else {
            return nil
        }

        let ciphertext = combinedCipher.prefix(combinedCipher.count - 16)
        let tag = combinedCipher.suffix(16)

        guard
            let nonce = try? AES.GCM.Nonce(data: nonceData),
            let sealedBox = try? AES.GCM.SealedBox(nonce: nonce, ciphertext: ciphertext, tag: tag),
            let decrypted = try? AES.GCM.open(
                sealedBox,
                using: SymmetricKey(data: keyData),
                authenticating: aad,
            )
        else {
            return nil
        }
        return String(data: decrypted, encoding: .utf8)
    }

    private static func openSealedPush(enc: [String: Any]) -> [String: Any]? {
        if let schemaVersion = enc["s"] {
            guard
                let number = schemaVersion as? NSNumber,
                CFGetTypeID(number) != CFBooleanGetTypeID(),
                number.intValue == 1,
                number.doubleValue == 1.0
            else {
                return nil
            }
        }
        guard
            let keyId = enc["k"] as? String, !keyId.isEmpty,
            let nonceB64Url = enc["n"] as? String, !nonceB64Url.isEmpty,
            let cipherB64Url = enc["c"] as? String, !cipherB64Url.isEmpty,
            let symmetricKey = resolveEnc1Key(keyId: keyId),
            let nonceData = decodeBase64Url(nonceB64Url), nonceData.count == 12,
            let combinedCipher = decodeBase64Url(cipherB64Url), combinedCipher.count >= 16
        else {
            return nil
        }

        let ciphertext = combinedCipher.prefix(combinedCipher.count - 16)
        let tag = combinedCipher.suffix(16)
        // PROTOCOLO-V2 §3: AAD = keyId || 0x00 || "push" || 0x00
        let pushAad = Data("\(keyId)\u{00}push\u{00}".utf8)

        guard
            let nonce = try? AES.GCM.Nonce(data: nonceData),
            let sealedBox = try? AES.GCM.SealedBox(nonce: nonce, ciphertext: ciphertext, tag: tag),
            let decrypted = try? AES.GCM.open(sealedBox, using: symmetricKey, authenticating: pushAad),
            let opened = (try? JSONSerialization.jsonObject(with: decrypted)) as? [String: Any]
        else {
            return nil
        }
        return opened
    }

    private static func resolveEnc1Key(keyId: String) -> SymmetricKey? {
        if let rawKeys = readKeychainString(account: enc1KeysAccount),
           let data = rawKeys.data(using: .utf8),
           let map = (try? JSONSerialization.jsonObject(with: data)) as? [String: String],
           let keyText = map[keyId],
           let keyData = decodeBase64Flexible(keyText),
           keyData.count == 32
        {
            return SymmetricKey(data: keyData)
        }

        guard
            let rawDeviceKey = readKeychainString(account: enc1DeviceKeyAccount),
            let rawPubkeys = readKeychainString(account: enc1MachinePubkeysAccount),
            let pubkeysData = rawPubkeys.data(using: .utf8),
            let pubkeysMap = (try? JSONSerialization.jsonObject(with: pubkeysData)) as? [String: String]
        else {
            return nil
        }

        let parts = rawDeviceKey.split(separator: ".", omittingEmptySubsequences: false)
        guard
            parts.count == 2,
            let privateBlob = decodeBase64Url(String(parts[1])),
            privateBlob.count == 97,
            let privateKey = try? P256.KeyAgreement.PrivateKey(x963Representation: privateBlob)
        else {
            return nil
        }

        let ownKeyId = keyIdOfSpkiDer(privateKey.publicKey.derRepresentation)
        for spkiB64Url in pubkeysMap.values {
            guard let spkiDer = decodeBase64Url(spkiB64Url) else { continue }
            let peerKeyId = keyIdOfSpkiDer(spkiDer)
            guard peerKeyId == keyId else { continue }
            guard
                let peerKey = try? P256.KeyAgreement.PublicKey(derRepresentation: spkiDer),
                let sharedSecret = try? privateKey.sharedSecretFromKeyAgreement(with: peerKey)
            else {
                return nil
            }
            let ordered =
                ownKeyId.compare(peerKeyId, options: .literal) != .orderedDescending
                    ? "\(ownKeyId)\(peerKeyId)"
                    : "\(peerKeyId)\(ownKeyId)"
            let salt = Data(SHA256.hash(data: Data(ordered.utf8)))
            return sharedSecret.hkdfDerivedSymmetricKey(
                using: SHA256.self,
                salt: salt,
                sharedInfo: enc1HkdfInfo,
                outputByteCount: 32
            )
        }
        return nil
    }

    private static func keyIdOfSpkiDer(_ spkiDer: Data) -> String {
        let digest = Data(SHA256.hash(data: spkiDer))
        return String(encodeBase64UrlNoPadding(digest).prefix(enc1KeyIdLength))
    }

    private static func decodeBase64Url(_ raw: String) -> Data? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, !trimmed.contains("+"), !trimmed.contains("/"), !trimmed.contains("=") else {
            return nil
        }
        var b64 = trimmed
            .replacingOccurrences(of: "-", with: "+")
            .replacingOccurrences(of: "_", with: "/")
        let remainder = b64.count % 4
        if remainder == 1 { return nil }
        if remainder > 0 {
            b64.append(String(repeating: "=", count: 4 - remainder))
        }
        return Data(base64Encoded: b64)
    }

    private static func decodeBase64Flexible(_ raw: String) -> Data? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        if let decoded = decodeBase64Url(trimmed) {
            return decoded
        }
        return Data(base64Encoded: trimmed)
    }

    private static func encodeBase64UrlNoPadding(_ data: Data) -> String {
        data.base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }

    private static func readKeychainString(account: String) -> String? {
        if let group = sharedAccessGroup,
           let value = readKeychainString(account: account, accessGroup: group)
        {
            return value
        }
        return readKeychainString(account: account, accessGroup: nil)
    }

    private static func readKeychainString(account: String, accessGroup: String?) -> String? {
        var query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keychainService,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        if let accessGroup, !accessGroup.isEmpty {
            query[kSecAttrAccessGroup as String] = accessGroup
        }
        var item: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &item)
        guard status == errSecSuccess, let data = item as? Data else {
            return nil
        }
        return String(data: data, encoding: .utf8)
    }
}
