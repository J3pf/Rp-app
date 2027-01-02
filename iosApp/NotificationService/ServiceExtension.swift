import CryptoKit
import Foundation
import Security
import UserNotifications

// RemotePi Notification Service Extension (NSE).
//
// Contract (O2 app-bridge <-> NSE boundary, relay v0.7.0+, Protocol v2 enc1):
// - Payload is the OPAQUE {k, n, c} envelope verbatim (k = push kind, n = 12-byte Base64 nonce,
//   c = Base64 ciphertext || 16-byte GCM tag); `aps.mutable-content` = 1.
// - Decrypt: AES-256-GCM, AAD = ASCII "rp1"; key = the 32-byte Base64 `pushKey` fetched fresh
//   from the shared iOS Keychain ACCESS GROUP on every delivery so logout takes immediate effect.
// - Optional `enc1` inner sealing uses derived per-machine symmetric keys mirrored in
//   `rp_nse_e2e_keys` (the device private ECDH key `rp_device_e2e` stays isolated in the main
//   app's private Keychain group), enforcing `rp_nse_strict_e2e`, `rp_nse_pinned_fingerprint`,
//   and `rp_nse_machine_pins` fail-closed.
// - Dedupe is kind-scoped and registered BEFORE the mute filter (Android-pinned order).
// - The NSE must NOT: re-register tokens, transform the envelope beyond the contract, log
//   ciphertext or key material, or assume any FCM budget.
final class NotificationService: UNNotificationServiceExtension {
    private static let aad = Data("rp1".utf8)
    private static let keychainService = "dev.j3pf.rp.secrets"
    private static let missingEntitlementStatus: OSStatus = -34018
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
    private static let enc1KeysAccount = "rp_nse_e2e_keys"
    private static let enc1StrictE2eAccount = "rp_nse_strict_e2e"
    private static let enc1PinnedFingerprintAccount = "rp_nse_pinned_fingerprint"
    private static let enc1MachinePinsAccount = "rp_nse_machine_pins"

    private static let enc1KeyIdLength = 22
    private static let maxSeenDedupeKeys = 256
    private static let knownKinds: Set<String> = [
        "prompt",
        "settled",
        "terminal_wait",
        "error",
        "test",
        "cancel",
    ]
    private static let promptContextFields = [
        "happening",
        "done",
        "risk",
        "recommendation",
        "ifUnanswered",
    ]

    private static let dedupeLock = NSLock()
    private static var seenDedupeKeys = Set<String>()
    private static var seenDedupeOrder = [String]()

    private let handlerLock = NSLock()
    private var contentHandler: ((UNNotificationContent) -> Void)?
    private var fallbackContent: UNNotificationContent?

    private func publishFallback(_ content: UNNotificationContent) {
        let immutable = (content.copy() as? UNNotificationContent) ?? content
        handlerLock.lock()
        if contentHandler != nil {
            fallbackContent = immutable
        }
        handlerLock.unlock()
    }

    private func deliver(_ content: UNNotificationContent) {
        let immutable = (content.copy() as? UNNotificationContent) ?? content
        handlerLock.lock()
        let handler = contentHandler
        contentHandler = nil
        fallbackContent = nil
        handlerLock.unlock()
        handler?(immutable)
    }

    private static func silence(_ content: UNMutableNotificationContent) {
        content.title = ""
        content.subtitle = ""
        content.body = ""
        content.sound = nil
        content.badge = nil
        content.interruptionLevel = .passive
    }

    private static func makeDraft(from request: UNNotificationRequest) -> UNMutableNotificationContent {
        let draft = (request.content.mutableCopy() as? UNMutableNotificationContent) ?? UNMutableNotificationContent()
        draft.userInfo = request.content.userInfo
        return draft
    }

    override func didReceive(
        _ request: UNNotificationRequest,
        withContentHandler contentHandler: @escaping (UNNotificationContent) -> Void
    ) {
        // Store a clean immutable snapshot for timeout fallback; mutate only local `draft` below.
        let initialFallback = (request.content.copy() as? UNNotificationContent) ?? request.content
        handlerLock.lock()
        self.contentHandler = contentHandler
        self.fallbackContent = initialFallback
        handlerLock.unlock()

        let draft = Self.makeDraft(from: request)
        let rawKind = request.content.userInfo["k"] as? String

        guard
            let k = rawKind,
            Self.knownKinds.contains(k),
            let nonceB64 = request.content.userInfo["n"] as? String,
            let cipherB64 = request.content.userInfo["c"] as? String,
            let plaintext = Self.decryptWithFreshPushKey(nonceB64: nonceB64, cipherB64: cipherB64),
            let outerJson = (try? JSONSerialization.jsonObject(with: Data(plaintext.utf8))) as? [String: Any]
        else {
            if rawKind == "cancel" || (rawKind != nil && !Self.knownKinds.contains(rawKind!)) {
                Self.silence(draft)
                deliver(draft)
                return
            }
            deliver(draft)
            return
        }

        let pinnedFingerprint = Self.readPinnedFingerprint()
        let machinePins = Self.readMachinePins()
        let strictE2e = Self.readStrictE2e()

        let json: [String: Any]
        let wasSealed: Bool
        if let rawEnc = outerJson["enc"], !(rawEnc is NSNull) {
            guard let sealed = rawEnc as? [String: Any] else {
                Self.silence(draft)
                deliver(draft)
                return
            }
            switch Self.openSealedPush(
                enc: sealed,
                pinnedFingerprint: pinnedFingerprint,
                machinePins: machinePins
            ) {
            case .opened(let opened):
                json = opened
                wasSealed = true
            case .missingKey:
                if k == "cancel" {
                    Self.silence(draft)
                    deliver(draft)
                } else {
                    handleSealedFallback(kind: k, outerJson: outerJson, request: request, draft: draft)
                }
                return
            case .rejected:
                // Fail closed silently on security/pin/schema rejections: no visible alert,
                // no routing metadata, no settled cleanup, and no unauthenticated cancel.
                Self.silence(draft)
                deliver(draft)
                return
            }
        } else {
            wasSealed = false
            if k == "prompt" {
                let explicitOuterMachine = Self.strictNonEmptyString(outerJson["machineId"])
                let agentOuterMachine = Self.machinePrefix(ofAgentId: Self.strictNonEmptyString(outerJson["agentId"]))
                let isPinnedMachine =
                    (explicitOuterMachine.map { machinePins[$0] != nil } ?? false)
                    || (agentOuterMachine.map { machinePins[$0] != nil } ?? false)
                let requiresStrictPrompt = strictE2e || isPinnedMachine
                if requiresStrictPrompt {
                    let machineDisagrees =
                        explicitOuterMachine != nil
                        && agentOuterMachine != nil
                        && explicitOuterMachine != agentOuterMachine
                    let isRedacted = Self.strictBool(outerJson["redacted"]) == true
                    if machineDisagrees
                        || !isRedacted
                        || Self.hasForbiddenRedactedPromptPushContent(outerJson)
                    {
                        // Strict E2E downgrade rejection: silence immediately without stamping
                        // unauthenticated routing metadata or clearing prior settled alerts.
                        Self.silence(draft)
                        deliver(draft)
                        return
                    }
                }
            }
            json = outerJson
        }

        // When `enc` was opened, never fall back to unauthenticated relay-controlled `outerJson`
        // for routing/pinning (`promptId`, `agentId`) or mute-bypass (`danger`).
        let promptId: String?
        let agentId: String?
        if wasSealed {
            promptId = Self.strictNonEmptyString(json["promptId"])
            agentId = Self.strictNonEmptyString(json["agentId"])
        } else {
            promptId =
                Self.strictNonEmptyString(json["promptId"])
                    ?? Self.strictNonEmptyString(outerJson["promptId"])
                    ?? Self.strictNonEmptyString(request.content.userInfo["aps-collapse-id"])
            agentId =
                Self.strictNonEmptyString(json["agentId"])
                    ?? Self.strictNonEmptyString(outerJson["agentId"])
        }

        if k == "cancel" {
            handleCancel(promptId: promptId, draft: draft)
            return
        }

        // Register kind-scoped dedupe BEFORE the mute filter (Android-pinned order).
        if let dedupeKey = Self.dedupeKey(
            kind: k,
            json: json,
            outerJson: outerJson,
            promptId: promptId,
            agentId: agentId,
            request: request
        ) {
            if !Self.markFirstSeen(key: dedupeKey) {
                Self.silence(draft)
                deliver(draft)
                return
            }
        }

        let danger = wasSealed
            ? Self.strictNonEmptyString(json["danger"])
            : (Self.strictNonEmptyString(json["danger"]) ?? Self.strictNonEmptyString(outerJson["danger"]))
        if let agentId, Self.isMuted(agentId: agentId, isCritical: danger == "high") {
            Self.silence(draft)
            deliver(draft)
            return
        }

        Self.stampRoutingMetadata(draft: draft, kind: k, promptId: promptId, agentId: agentId)

        let redacted = Self.strictBool(json["redacted"]) == true
        let machineName = Self.cleanPreview(json["machineName"] as? String, maxLen: 60) ?? "RP"
        let agentLabel = Self.cleanPreview(json["agentLabel"] as? String, maxLen: 60) ?? "agent"
        draft.title = "\(machineName) · \(agentLabel)"
        draft.subtitle = ""

        let titleText = redacted ? nil : Self.cleanPreview(json["title"] as? String)
        let previewText = redacted ? nil : Self.cleanPreview(json["preview"] as? String)
        let messageText = redacted ? nil : Self.cleanPreview(json["message"] as? String)
        let detailText = redacted ? nil : Self.cleanPreview(json["detail"] as? String)

        switch k {
        case "prompt":
            if let titleText, !titleText.isEmpty, let messageText, !messageText.isEmpty {
                draft.body = "\(titleText)\n\(messageText)"
            } else {
                draft.body = titleText ?? messageText ?? "Acción requerida"
            }
        case "settled":
            draft.body = previewText ?? messageText ?? "Terminado"
        case "terminal_wait":
            if let titleText, !titleText.isEmpty {
                draft.body = "Esperando en la terminal: \(titleText)"
            } else {
                draft.body = "Esperando en la terminal"
            }
        case "error":
            draft.body = detailText ?? messageText ?? titleText ?? "Error en el agente"
        case "test":
            draft.title = titleText ?? "RemotePi"
            draft.subtitle = ""
            draft.body = messageText ?? previewText ?? "Notificación de prueba"
        default:
            Self.silence(draft)
            deliver(draft)
            return
        }

        if let agentId {
            draft.threadIdentifier = "rp.agent.\(agentId)"
        }

        if k == "prompt", let agentId {
            publishFallback(draft)
            removePriorSettledNotifications(forAgentId: agentId) {
                self.deliver(draft)
            }
            return
        }

        deliver(draft)
    }

    private func handleCancel(promptId: String?, draft: UNMutableNotificationContent) {
        Self.silence(draft)
        publishFallback(draft)
        guard let promptId, !promptId.isEmpty else {
            deliver(draft)
            return
        }

        let center = UNUserNotificationCenter.current()
        center.removeDeliveredNotifications(withIdentifiers: [promptId])
        center.removePendingNotificationRequests(withIdentifiers: [promptId])
        center.getDeliveredNotifications { notifications in
            let matchingIds = notifications
                .filter { notification in
                    let info = notification.request.content.userInfo
                    let storedPromptId = info["rp_prompt_id"] as? String
                    let collapseId = info["aps-collapse-id"] as? String
                    return notification.request.identifier == promptId
                        || storedPromptId == promptId
                        || collapseId == promptId
                }
                .map(\.request.identifier)
            if !matchingIds.isEmpty {
                center.removeDeliveredNotifications(withIdentifiers: matchingIds)
            }
            self.deliver(draft)
        }
    }

    private func removePriorSettledNotifications(
        forAgentId agentId: String,
        completion: @escaping () -> Void
    ) {
        let center = UNUserNotificationCenter.current()
        center.getDeliveredNotifications { notifications in
            let settledIds = notifications
                .filter { notification in
                    let info = notification.request.content.userInfo
                    let storedAgentId = info["rp_agent_id"] as? String
                    let kind = (info["rp_push_kind"] as? String) ?? (info["k"] as? String)
                    return storedAgentId == agentId && kind == "settled"
                }
                .map(\.request.identifier)
            if !settledIds.isEmpty {
                center.removeDeliveredNotifications(withIdentifiers: settledIds)
            }
            completion()
        }
    }

    /// Fail-closed handler for `enc1` sealed push envelopes when the sender's derived symmetric
    /// push key has not been mirrored to NSE yet (`.missingKey`). Never leaks raw JSON and never
    /// executes unauthenticated `cancel` removals.
    private func handleSealedFallback(
        kind: String,
        outerJson: [String: Any],
        request: UNNotificationRequest,
        draft: UNMutableNotificationContent
    ) {
        guard Self.knownKinds.contains(kind), kind != "cancel" else {
            Self.silence(draft)
            deliver(draft)
            return
        }

        let promptId =
            Self.strictNonEmptyString(outerJson["promptId"])
                ?? Self.strictNonEmptyString(request.content.userInfo["aps-collapse-id"])
        let agentId = Self.strictNonEmptyString(outerJson["agentId"])

        if let dedupeKey = Self.dedupeKey(
            kind: kind,
            json: outerJson,
            outerJson: outerJson,
            promptId: promptId,
            agentId: agentId,
            request: request
        ) {
            if !Self.markFirstSeen(key: dedupeKey) {
                Self.silence(draft)
                deliver(draft)
                return
            }
        }

        let danger = Self.strictNonEmptyString(outerJson["danger"])
        if let agentId, Self.isMuted(agentId: agentId, isCritical: danger == "high") {
            Self.silence(draft)
            deliver(draft)
            return
        }

        Self.stampRoutingMetadata(draft: draft, kind: kind, promptId: promptId, agentId: agentId)

        let outerMachine = Self.cleanPreview(outerJson["machineName"] as? String, maxLen: 60)
        let outerAgent = Self.cleanPreview(outerJson["agentLabel"] as? String, maxLen: 60)
        let encryptedLabel = (kind == "prompt") ? "Nueva solicitud cifrada" : "Notificación cifrada"

        if let outerMachine, !outerMachine.isEmpty, let outerAgent, !outerAgent.isEmpty {
            draft.title = "\(outerMachine) · \(outerAgent)"
            draft.subtitle = encryptedLabel
        } else {
            draft.title = encryptedLabel
            draft.subtitle = ""
        }
        draft.body = (kind == "prompt") ? "Abre RP para ver y responder" : "Abre RP para ver el contenido"

        if let agentId {
            draft.threadIdentifier = "rp.agent.\(agentId)"
        }

        if kind == "prompt", let agentId {
            publishFallback(draft)
            removePriorSettledNotifications(forAgentId: agentId) {
                self.deliver(draft)
            }
            return
        }

        deliver(draft)
    }

    override func serviceExtensionTimeWillExpire() {
        handlerLock.lock()
        let handler = contentHandler
        let fallback = fallbackContent
        contentHandler = nil
        fallbackContent = nil
        handlerLock.unlock()
        if let fallback {
            handler?(fallback)
        }
    }

    private static func stampRoutingMetadata(
        draft: UNMutableNotificationContent,
        kind: String,
        promptId: String?,
        agentId: String?
    ) {
        draft.userInfo["rp_push_kind"] = kind
        if let promptId, !promptId.isEmpty {
            draft.userInfo["rp_prompt_id"] = promptId
        }
        if let agentId, !agentId.isEmpty {
            draft.userInfo["rp_agent_id"] = agentId
        }
    }

    private static func dedupeKey(
        kind: String,
        json: [String: Any],
        outerJson: [String: Any],
        promptId: String?,
        agentId: String?,
        request: UNNotificationRequest
    ) -> String? {
        let pushId =
            strictNonEmptyString(json["pushId"])
                ?? strictNonEmptyString(outerJson["pushId"])
                ?? strictNonEmptyString(request.content.userInfo["pushId"])

        switch kind {
        case "prompt":
            if let promptId, !promptId.isEmpty { return "prompt:\(promptId)" }
            if let pushId { return "prompt:\(pushId)" }
            return nil
        case "settled":
            if let pushId { return "settled:\(pushId)" }
            let preview = strictNonEmptyString(json["preview"]) ?? ""
            let message = strictNonEmptyString(json["message"]) ?? ""
            let nonceDisambiguator = (preview.isEmpty && message.isEmpty)
                ? (strictNonEmptyString(request.content.userInfo["n"]) ?? "")
                : ""
            return "settled:\(stableHash([agentId ?? "", preview, message, nonceDisambiguator]))"
        case "error", "terminal_wait":
            if let pushId { return "\(kind):\(pushId)" }
            let detail = strictNonEmptyString(json["detail"]) ?? ""
            let title = strictNonEmptyString(json["title"]) ?? ""
            let message = strictNonEmptyString(json["message"]) ?? ""
            let nonceDisambiguator = (detail.isEmpty && title.isEmpty && message.isEmpty)
                ? (strictNonEmptyString(request.content.userInfo["n"]) ?? "")
                : ""
            return "\(kind):\(stableHash([agentId ?? "", detail, title, message, nonceDisambiguator]))"
        case "test":
            let testId =
                pushId
                    ?? strictNonEmptyString(json["id"])
                    ?? strictNonEmptyString(outerJson["id"])
                    ?? strictNonEmptyString(request.content.userInfo["aps-collapse-id"])
            return testId.map { "test:\($0)" }
        default:
            return nil
        }
    }

    private static func stableHash(_ parts: [String]) -> String {
        let joined = parts.joined(separator: "\u{1F}")
        let digest = SHA256.hash(data: Data(joined.utf8))
        return digest.prefix(8).map { String(format: "%02x", $0) }.joined()
    }

    private static func markFirstSeen(key: String) -> Bool {
        dedupeLock.lock()
        defer { dedupeLock.unlock() }
        guard seenDedupeKeys.insert(key).inserted else {
            return false
        }
        seenDedupeOrder.append(key)
        while seenDedupeOrder.count > maxSeenDedupeKeys {
            let evicted = seenDedupeOrder.removeFirst()
            seenDedupeKeys.remove(evicted)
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

    private static func decryptWithFreshPushKey(
        nonceB64: String,
        cipherB64: String
    ) -> String? {
        guard let pushKeyB64 = readKeychainString(account: pushKeyAccount), !pushKeyB64.isEmpty else {
            return nil
        }
        return decryptEnvelope(pushKeyB64: pushKeyB64, nonceB64: nonceB64, cipherB64: cipherB64)
    }

    private static func decryptEnvelope(
        pushKeyB64: String,
        nonceB64: String,
        cipherB64: String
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
                authenticating: aad
            )
        else {
            return nil
        }
        return String(data: decrypted, encoding: .utf8)
    }

    private enum OpenSealedPushResult {
        case opened([String: Any])
        case missingKey
        case rejected
    }

    private static func openSealedPush(
        enc: [String: Any],
        pinnedFingerprint: String?,
        machinePins: [String: String]
    ) -> OpenSealedPushResult {
        guard
            let schemaVersion = enc["s"] as? NSNumber,
            CFGetTypeID(schemaVersion) != CFBooleanGetTypeID(),
            schemaVersion.intValue == 1,
            schemaVersion.doubleValue == 1.0
        else {
            return .rejected
        }
        guard
            let keyId = enc["k"] as? String,
            isValidKeyId(keyId),
            let nonceB64Url = enc["n"] as? String, !nonceB64Url.isEmpty,
            let cipherB64Url = enc["c"] as? String, !cipherB64Url.isEmpty
        else {
            return .rejected
        }

        if let pinnedFingerprint, !pinnedFingerprint.isEmpty, keyId != pinnedFingerprint {
            return .rejected
        }

        guard let symmetricKey = resolveEnc1Key(keyId: keyId) else {
            return .missingKey
        }

        guard
            let nonceData = decodeBase64Url(nonceB64Url), nonceData.count == 12,
            let combinedCipher = decodeBase64Url(cipherB64Url), combinedCipher.count >= 16
        else {
            return .rejected
        }

        let ciphertext = combinedCipher.prefix(combinedCipher.count - 16)
        let tag = combinedCipher.suffix(16)
        // PROTOCOLO-V2 §3: AAD = keyId || 0x00 || "push" || 0x00
        let pushAad = Data("\(keyId)\u{00}push\u{00}".utf8)

        guard
            let nonce = try? AES.GCM.Nonce(data: nonceData),
            let sealedBox = try? AES.GCM.SealedBox(nonce: nonce, ciphertext: ciphertext, tag: tag),
            let decrypted = try? AES.GCM.open(sealedBox, using: symmetricKey, authenticating: pushAad),
            let plain = String(data: decrypted, encoding: .utf8),
            let opened = (try? JSONSerialization.jsonObject(with: Data(plain.utf8))) as? [String: Any]
        else {
            return .rejected
        }

        let explicitMachineId = strictNonEmptyString(opened["machineId"])
        let agentMachineId = machinePrefix(ofAgentId: strictNonEmptyString(opened["agentId"]))
        if let explicitMachineId, let agentMachineId, explicitMachineId != agentMachineId {
            return .rejected
        }

        var resolvedMachineIds: [String] = []
        if let explicitMachineId {
            resolvedMachineIds.append(explicitMachineId)
        }
        if let agentMachineId, !resolvedMachineIds.contains(agentMachineId) {
            resolvedMachineIds.append(agentMachineId)
        }
        for machineId in resolvedMachineIds {
            if let pinnedKeyId = machinePins[machineId], !pinnedKeyId.isEmpty, pinnedKeyId != keyId {
                return .rejected
            }
        }

        return .opened(opened)
    }

    private static func hasForbiddenRedactedPromptPushContent(_ body: [String: Any]) -> Bool {
        if let message = body["message"], !(message is NSNull) {
            guard let text = message as? String, text.isEmpty else { return true }
        }
        if let placeholder = body["placeholder"], !(placeholder is NSNull) {
            guard let text = placeholder as? String, text.isEmpty else { return true }
        }
        if let context = body["context"], !(context is NSNull) {
            guard let ctxObj = context as? [String: Any] else { return true }
            for key in promptContextFields {
                if let val = ctxObj[key], !(val is NSNull) {
                    return true
                }
            }
        }
        if let options = body["options"], !(options is NSNull) {
            guard let list = options as? [Any], list.isEmpty else { return true }
        }
        if let questions = body["questions"], !(questions is NSNull) {
            guard let list = questions as? [Any], list.isEmpty else { return true }
        }
        if let tool = body["tool"], !(tool is NSNull) {
            return true
        }
        if strictBool(body["allowFreeText"]) == true {
            return true
        }
        return false
    }

    private static func resolveEnc1Key(keyId: String) -> SymmetricKey? {
        guard
            let rawKeys = readKeychainString(account: enc1KeysAccount),
            let data = rawKeys.data(using: .utf8),
            let map = (try? JSONSerialization.jsonObject(with: data)) as? [String: String],
            let keyText = map[keyId],
            let keyData = decodeBase64Flexible(keyText),
            keyData.count == 32
        else {
            return nil
        }
        return SymmetricKey(data: keyData)
    }

    private static func readStrictE2e() -> Bool {
        readKeychainString(account: enc1StrictE2eAccount)?.trimmingCharacters(in: .whitespacesAndNewlines) == "1"
    }

    private static func readPinnedFingerprint() -> String? {
        guard let raw = readKeychainString(account: enc1PinnedFingerprintAccount) else { return nil }
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : trimmed
    }

    private static func readMachinePins() -> [String: String] {
        guard
            let raw = readKeychainString(account: enc1MachinePinsAccount),
            let data = raw.data(using: .utf8),
            let map = (try? JSONSerialization.jsonObject(with: data)) as? [String: String]
        else {
            return [:]
        }
        return map
    }

    private static func strictNonEmptyString(_ value: Any?) -> String? {
        guard let s = value as? String else { return nil }
        let trimmed = s.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : trimmed
    }

    private static func strictBool(_ value: Any?) -> Bool? {
        guard let number = value as? NSNumber, CFGetTypeID(number) == CFBooleanGetTypeID() else {
            return nil
        }
        return number.boolValue
    }

    private static func machinePrefix(ofAgentId agentId: String?) -> String? {
        guard let agentId, let colon = agentId.firstIndex(of: ":") else { return nil }
        let prefix = String(agentId[..<colon]).trimmingCharacters(in: .whitespacesAndNewlines)
        return prefix.isEmpty ? nil : prefix
    }

    private static func isValidKeyId(_ raw: String) -> Bool {
        guard raw.count == enc1KeyIdLength else { return false }
        return raw.unicodeScalars.allSatisfy { scalar in
            (scalar >= "A" && scalar <= "Z")
                || (scalar >= "a" && scalar <= "z")
                || (scalar >= "0" && scalar <= "9")
                || scalar == "-"
                || scalar == "_"
        }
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

    private static func readKeychainString(account: String) -> String? {
        if let group = sharedAccessGroup {
            let result = readKeychainStringWithStatus(account: account, accessGroup: group)
            if result.status == errSecSuccess {
                return result.value
            }
            #if targetEnvironment(simulator)
            if result.status == missingEntitlementStatus {
                return readKeychainStringWithStatus(account: account, accessGroup: nil).value
            }
            #endif
            return nil
        }
        return readKeychainStringWithStatus(account: account, accessGroup: nil).value
    }

    private static func readKeychainStringWithStatus(
        account: String,
        accessGroup: String?
    ) -> (value: String?, status: OSStatus) {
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
            return (nil, status)
        }
        return (String(data: data, encoding: .utf8), status)
    }
}
