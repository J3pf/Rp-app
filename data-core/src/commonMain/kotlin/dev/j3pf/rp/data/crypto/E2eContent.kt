package dev.j3pf.rp.data.crypto

import dev.j3pf.rp.client.ws.RelayLock
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.QuestionAnswer
import dev.j3pf.rp.protocol.RpJson
import dev.j3pf.rp.protocol.TextOrSealed
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** Reason an outbound send was refused under fail-closed E2E sealing. */
enum class SealRefusalReason {
    MISSING_KEY,
    FINGERPRINT_MISMATCH,
}

/** User-facing neutral Spanish explanation for a fail-closed E2E refusal. */
fun SealRefusalReason.userMessage(): String =
    when (this) {
        SealRefusalReason.FINGERPRINT_MISMATCH ->
            "No se puede enviar: la clave del equipo no coincide con la huella emparejada"
        SealRefusalReason.MISSING_KEY ->
            "No se puede enviar: falta la clave cifrada del equipo"
    }

/** Explicit outcome of outbound content sealing distinguishing legacy clear peers from refusals. */
sealed interface SealResult {
    data class Sealed(
        val value: TextOrSealed.Sealed,
    ) : SealResult

    data class Clear(
        val value: TextOrSealed.Clear,
    ) : SealResult

    data class Refused(
        val reason: SealRefusalReason,
    ) : SealResult
}

/** Explicit outcome of outbound prompt-answer sealing. */
sealed interface PromptAnswerSealResult {
    data class Ready(
        val answer: Answer,
    ) : PromptAnswerSealResult

    data class Refused(
        val reason: SealRefusalReason,
    ) : PromptAnswerSealResult
}

internal fun sealPromptAnswerWith(
    answer: Answer,
    sealField: (String) -> SealResult,
): PromptAnswerSealResult {
    val sealedTopText: TextOrSealed? =
        when (val t = answer.text) {
            null -> null
            is TextOrSealed.Sealed -> t
            is TextOrSealed.Clear -> {
                if (t.text.isEmpty()) {
                    t
                } else {
                    when (val res = sealField(t.text)) {
                        is SealResult.Sealed -> res.value
                        is SealResult.Clear -> res.value
                        is SealResult.Refused -> return PromptAnswerSealResult.Refused(res.reason)
                    }
                }
            }
        }

    val sealedItems: List<QuestionAnswer>? =
        answer.answers?.map { item ->
            when (val t = item.text) {
                null -> item
                is TextOrSealed.Sealed -> item
                is TextOrSealed.Clear -> {
                    if (t.text.isEmpty()) {
                        item
                    } else {
                        when (val res = sealField(t.text)) {
                            is SealResult.Sealed -> item.copy(text = res.value)
                            is SealResult.Clear -> item.copy(text = res.value)
                            is SealResult.Refused -> return PromptAnswerSealResult.Refused(res.reason)
                        }
                    }
                }
            }
        }

    return PromptAnswerSealResult.Ready(
        answer.copy(
            text = sealedTopText,
            answers = sealedItems,
        ),
    )
}

/**
 * Lightweight persistence seam for non-secret machine public keys (`machineId -> SPKI base64url`
 * or `keyId -> SPKI base64url`). Allows cold-start background push wake-ups (e.g., FCM) to derive
 * E2E content keys immediately before any WebSocket `app.welcome` frame arrives.
 */
interface MachineKeyCache {
    fun loadMachinePubkeys(): Map<String, String>

    fun saveMachinePubkeys(pubkeys: Map<String, String>)

    fun clearMachinePubkeys()
}

/**
 * Persistent Trust-On-First-Use (TOFU) pin store mapping `machineId -> keyId`.
 * Once an `enc1`-capable machine has been observed with a valid public key, its `keyId` is pinned
 * so a compromised relay cannot silently strip `enc1` or substitute a different machine key.
 */
interface MachinePinStore {
    fun loadMachinePins(): Map<String, String>

    fun saveMachinePins(pins: Map<String, String>)

    fun clearMachinePins()
}

/** Default in-memory [MachinePinStore] fallback for tests and ephemeral instances. */
class InMemoryMachinePinStore(
    initial: Map<String, String> = emptyMap(),
) : MachinePinStore {
    private val lock = RelayLock()
    private var pins: Map<String, String> = initial.toMap()

    override fun loadMachinePins(): Map<String, String> = lock.withLock { pins.toMap() }

    override fun saveMachinePins(pins: Map<String, String>) {
        lock.withLock { this.pins = pins.toMap() }
    }

    override fun clearMachinePins() {
        lock.withLock { pins = emptyMap() }
    }
}

/**
 * Resolución del contenido sellado en el cable (PROTOCOLO-V2 §4).
 *
 * La app recibe un JSON donde un campo de contenido puede ser texto en claro (v1) o un objeto
 * `{s,k,n,c}`. Este objeto lo abre y devuelve el JSON con texto plano, para que el resto de la app —y el
 * modelo del protocolo— no tenga que saber que el cifrado existe.
 *
 * Los pares (tipo, campo, id del AAD) están fijados en el contrato: si el emisor sella con otros, el
 * descifrado falla y el campo se deja como estaba (la UI nunca muestra basura como si fuera texto).
 */
class E2eContent(
    private val identity: DeviceIdentity,
    /** Clave pública de la máquina (SPKI base64url) por `keyId`, tal como llega del relay. */
    private val peerPubkeys: () -> Map<String, String> = { emptyMap() },
    /**
     * Huella fijada al emparejar (el `f` del QR). Si hay una, sólo se sella y se abre con la máquina que
     * la reproduce: una clave sustituida por el relay no puede leer ni escribir nada.
     */
    private val pinnedFingerprint: () -> String? = { null },
    /** Optional persistence callback fired whenever [observe] learns or updates machine public keys. */
    private val onMachinePubkeysChanged: ((Map<String, String>) -> Unit)? = null,
    /** Persistent TOFU pin store (`machineId -> keyId`) guarding against relay cap-stripping and key swaps. */
    private val machinePinStore: MachinePinStore = InMemoryMachinePinStore(),
) {
    private val lock = RelayLock()
    private val keyCache = mutableMapOf<String, ByteArray?>()

    /**
     * Campos sellados que llegaron y no se pudieron abrir (sin clave, AAD que no cuadra). Se cuentan para
     * que el fallo deje de ser invisible: los consumidores descartan el cuerpo en silencio, así que sin
     * este contador un canal roto y un canal sin tráfico se ven exactamente igual desde fuera.
     */
    private var _unsealFailures: Int = 0
    val unsealFailures: Int
        get() = lock.withLock { _unsealFailures }

    /** `keyId` → clave pública de la máquina, aprendida de los resúmenes del relay. */
    private val keys = mutableMapOf<String, String>()

    /** `machineId` → `keyId` de su clave pública. */
    private val machineKeys = mutableMapOf<String, String>()

    /** `agentId` → `machineId`. */
    private val agents = mutableMapOf<String, String>()

    /** `agentId` → live `caps` announced by the relay for that agent (`[]` means connected without `enc1`). */
    private val agentCaps = mutableMapOf<String, List<String>>()

    /** `machineId` values that advertised `enc1` via `caps` or a non-empty `pubkey`. */
    private val enc1Machines = mutableSetOf<String>()

    /** Persisted TOFU pins: `machineId` → pinned `keyId`. */
    private val pinnedMachineKeys = mutableMapOf<String, String>()

    /** Machines for which the relay advertised a conflicting `pubkey` (`keyId != pinnedKeyId`). */
    private val mismatchedMachines = mutableSetOf<String>()

    /** True when [MachinePinStore.loadMachinePins] threw and persisted pins have not loaded cleanly yet. */
    private var pinStoreUnavailable: Boolean = false

    /** Bounded `promptId -> machineId` cache so `PROMPT_RESOLVED` can bind answers to the prompt's machine. */
    private val promptMachines = LinkedHashMap<String, String>()

    init {
        try {
            val loaded = machinePinStore.loadMachinePins()
            applyLoadedPinsLocked(loaded)
            pinStoreUnavailable = false
        } catch (_: Throwable) {
            pinStoreUnavailable = true
        }
    }

    /** True while persisted TOFU pins could not be loaded and outbound sealing fails closed. */
    val isPinStoreUnavailable: Boolean
        get() = lock.withLock { pinStoreUnavailable }

    private fun applyLoadedPinsLocked(loaded: Map<String, String>) {
        loaded.forEach { (machineId, rawKeyId) ->
            val cleanId = machineId.trim()
            val cleanKeyId = rawKeyId.trim()
            if (cleanId.isNotEmpty() && EndpointIdentity.isValidKeyId(cleanKeyId)) {
                pinnedMachineKeys[cleanId] = cleanKeyId
                enc1Machines.add(cleanId)
                val existingMachineKey = machineKeys[cleanId]
                if (existingMachineKey != null && existingMachineKey != cleanKeyId) {
                    machineKeys.remove(cleanId)
                    purgeKeyIfUnreferencedLocked(existingMachineKey)
                    mismatchedMachines.add(cleanId)
                    _unsealFailures++
                }
            }
        }
    }

    private fun tryRecoverPinStoreIfNeeded(): Boolean {
        if (!lock.withLock { pinStoreUnavailable }) return true
        val reloaded =
            try {
                machinePinStore.loadMachinePins()
            } catch (_: Throwable) {
                return false
            }
        lock.withLock {
            if (pinStoreUnavailable) {
                applyLoadedPinsLocked(reloaded)
                pinStoreUnavailable = false
            }
        }
        return true
    }

    private fun evictKeyCacheLocked(keyId: String) {
        keyCache.remove(keyId)?.fill(0)
    }

    private fun purgeKeyIfUnreferencedLocked(keyId: String) {
        val stillReferenced =
            machineKeys.values.any { it == keyId } ||
                pinnedMachineKeys.values.any { it == keyId }
        if (!stillReferenced) {
            keys.remove(keyId)
            evictKeyCacheLocked(keyId)
        }
    }

    private fun rememberPromptMachineLocked(
        promptId: String?,
        machineId: String?,
    ) {
        if (promptId.isNullOrEmpty() || machineId.isNullOrEmpty()) return
        promptMachines[promptId] = machineId
        while (promptMachines.size > MAX_PROMPT_MACHINE_CACHE) {
            val eldest = promptMachines.entries.firstOrNull()?.key ?: break
            promptMachines.remove(eldest)
        }
    }

    /** Clave de contenido del par con la máquina que tiene ese `keyId`, o `null` si no se conoce. */
    fun contentKey(senderKeyId: String): ByteArray? {
        val pinned = pinnedFingerprint()?.trim().orEmpty()
        if (pinned.isNotEmpty() && pinned != senderKeyId) {
            return null
        }
        val (cachedCopy, knownPubkey) =
            lock.withLock {
                val cached = keyCache[senderKeyId]
                if (cached != null) {
                    cached.copyOf() to null
                } else {
                    null to keys[senderKeyId]
                }
            }
        if (cachedCopy != null) return cachedCopy

        val pubkey =
            knownPubkey
                ?: peerPubkeys()[senderKeyId]?.takeIf { P256.publicPointFromSpkiBase64Url(it) != null }
                ?: return null
        val shared = identity.sharedSecret(pubkey) ?: return null
        val derived =
            try {
                SealedContent.deriveContentKey(identity.keyId, senderKeyId, shared)
            } finally {
                shared.fill(0)
            }
        lock.withLock {
            val currentPubkey = keys[senderKeyId]
            if (currentPubkey == null || currentPubkey == pubkey) {
                keyCache.put(senderKeyId, derived.copyOf())?.fill(0)
            }
        }
        return derived
    }

    /**
     * Unseals a push `enc` payload (`AAD = ("push", null)`), enforcing `s == 1`, valid 22-char `k`,
     * fail-closed pin-store availability, `pinnedFingerprint`, and cross-machine TOFU key binding
     * against the decrypted payload's `machineId` / `agentId`.
     */
    fun openSealedPush(enc: JsonObject): JsonObject? {
        val shape = sealedFrom(enc)
        if (shape == null || !EndpointIdentity.isValidKeyId(shape.keyId)) {
            recordUnsealFailure()
            return null
        }
        if (!tryRecoverPinStoreIfNeeded()) {
            recordUnsealFailure()
            return null
        }
        val pinnedDirect = pinnedFingerprint()?.trim().orEmpty()
        if (pinnedDirect.isNotEmpty() && pinnedDirect != shape.keyId) {
            recordUnsealFailure()
            return null
        }
        val key = contentKey(shape.keyId)
        if (key == null) {
            recordUnsealFailure()
            return null
        }
        val plain =
            try {
                SealedContent.open(key, shape.toField(), "push", null)
            } finally {
                key.fill(0)
            }
        if (plain == null) {
            recordUnsealFailure()
            return null
        }
        val payload = runCatching { RpJson.parseToJsonElement(plain) as? JsonObject }.getOrNull()
        if (payload == null) {
            recordUnsealFailure()
            return null
        }
        val explicitMachineId = payload["machineId"].strictString()?.trim()?.takeIf { it.isNotEmpty() }
        val agentMachineId =
            payload["agentId"].strictString()?.let { agentId ->
                lock.withLock { agents[agentId] }
                    ?: agentId.substringBefore(':', missingDelimiterValue = "").trim().takeIf { it.isNotEmpty() }
            }
        if (explicitMachineId != null && agentMachineId != null && explicitMachineId != agentMachineId) {
            recordUnsealFailure()
            return null
        }
        val resolvedMachineIds = listOfNotNull(explicitMachineId, agentMachineId).distinct()
        if (resolvedMachineIds.isNotEmpty()) {
            val authorized =
                lock.withLock {
                    resolvedMachineIds.all { machineId ->
                        if (machineId in mismatchedMachines) return@all false
                        val pinnedKeyId = pinnedMachineKeys[machineId]
                        if (pinnedKeyId != null && pinnedKeyId != shape.keyId) return@all false
                        val knownKeyId = machineKeys[machineId]
                        if (knownKeyId != null && knownKeyId != shape.keyId) return@all false
                        true
                    }
                }
            if (!authorized) {
                recordUnsealFailure()
                return null
            }
        }
        return payload
    }

    /**
     * Derives symmetric push keys (`keyId -> standard Base64(32B key)`) for trusted non-mismatched
     * machines so the iOS Notification Service Extension can unseal `enc1` pushes without reading
     * the device's private ECDH key.
     */
    @OptIn(ExperimentalEncodingApi::class)
    fun exportDerivedPushKeys(): Map<String, String> {
        if (!tryRecoverPinStoreIfNeeded()) return emptyMap()
        val pinnedDirect = pinnedFingerprint()?.trim().orEmpty()
        val candidateKeyIds =
            lock.withLock {
                val blockedKeyIds =
                    buildSet {
                        mismatchedMachines.forEach { m ->
                            machineKeys[m]?.let(::add)
                            pinnedMachineKeys[m]?.let(::add)
                        }
                    }
                keys.keys.filter { keyId ->
                    if (pinnedDirect.isNotEmpty() && keyId != pinnedDirect) return@filter false
                    keyId !in blockedKeyIds
                }
            }
        val out = LinkedHashMap<String, String>(candidateKeyIds.size)
        for (keyId in candidateKeyIds) {
            val derived = contentKey(keyId) ?: continue
            try {
                out[keyId] = Base64.encode(derived)
            } finally {
                derived.fill(0)
            }
        }
        return out
    }

    /** Records an external unseal failure (for example, a sealed push or plaintext downgrade rejected by PushRouter). */
    fun recordUnsealFailure(): Int =
        lock.withLock {
            _unsealFailures++
            _unsealFailures
        }

    /** True whenever this codec holds a valid device E2E identity able to negotiate `enc1`. */
    fun canSeal(): Boolean = identity.keyId.isNotBlank() && identity.pubkeyBase64Url.isNotBlank()

    /** True once at least one learned machine public key can derive a usable content key. */
    fun hasUsableDirectory(): Boolean {
        val candidateKeyIds = lock.withLock { keys.keys.toList() }
        return candidateKeyIds.any { keyId ->
            val key = contentKey(keyId) ?: return@any false
            key.fill(0)
            true
        }
    }

    /** Invalida las claves derivadas (al cambiar el directorio de máquinas). */
    fun reset() {
        lock.withLock {
            keyCache.values.forEach { it?.fill(0) }
            keyCache.clear()
        }
    }

    /** Claves públicas conocidas, indexadas por `keyId`. */
    fun knownKeyIds(): Set<String> = lock.withLock { keys.keys.toSet() }

    /** Máquina de cada agente, aprendida de los mismos resúmenes. */
    fun machineOfAgent(agentId: String): String? = lock.withLock { agents[agentId] }

    /** Current TOFU pins (`machineId -> keyId`). */
    fun pinnedMachineKeys(): Map<String, String> = lock.withLock { pinnedMachineKeys.toMap() }

    /** Machines currently blocked due to a detected TOFU key substitution attempt. */
    fun mismatchedMachineIds(): Set<String> = lock.withLock { mismatchedMachines.toSet() }

    /** True when [machineId] has a TOFU pin recorded or is currently flagged as mismatched. */
    fun isMachinePinned(machineId: String): Boolean {
        val id = machineId.trim().takeIf { it.isNotEmpty() } ?: return false
        tryRecoverPinStoreIfNeeded()
        return lock.withLock { id in pinnedMachineKeys || id in mismatchedMachines }
    }

    private fun pinnedKeyIdForMachine(machineId: String): String? = lock.withLock { pinnedMachineKeys[machineId] }

    /**
     * Explicitly clears the TOFU pin (and any mismatch state) for [machineId], allowing the next
     * observed `machines.update` to re-pin a legitimately rotated key or accept a v1 downgrade.
     */
    fun resetMachinePin(machineId: String): Boolean {
        tryRecoverPinStoreIfNeeded()
        val (hadPin, pinSnapshot, pubkeySnapshot) =
            lock.withLock {
                val oldPinnedKeyId = pinnedMachineKeys.remove(machineId)
                val removedPin = oldPinnedKeyId != null
                val removedMismatch = mismatchedMachines.remove(machineId)
                val removedEnc1 = enc1Machines.remove(machineId)
                val oldMachineKeyId = machineKeys.remove(machineId)
                if (oldPinnedKeyId != null) {
                    purgeKeyIfUnreferencedLocked(oldPinnedKeyId)
                }
                if (oldMachineKeyId != null && oldMachineKeyId != oldPinnedKeyId) {
                    purgeKeyIfUnreferencedLocked(oldMachineKeyId)
                }
                val changed = removedPin || removedMismatch
                Triple(
                    changed,
                    if (removedPin && !pinStoreUnavailable) pinnedMachineKeys.toMap() else null,
                    if (removedEnc1 || oldMachineKeyId != null || removedPin) snapshotMachinePubkeysLocked() else null,
                )
            }
        if (pinSnapshot != null) {
            runCatching { machinePinStore.saveMachinePins(pinSnapshot) }
        }
        if (pubkeySnapshot != null) {
            onMachinePubkeysChanged?.invoke(pubkeySnapshot)
        }
        return hadPin
    }

    /** Clears all TOFU machine pins and mismatch state (e.g. on logout). */
    fun clearMachinePins() {
        lock.withLock {
            val oldKeyIds = (pinnedMachineKeys.values + machineKeys.values).toSet()
            pinnedMachineKeys.clear()
            mismatchedMachines.clear()
            enc1Machines.clear()
            machineKeys.clear()
            oldKeyIds.forEach { keyId ->
                keys.remove(keyId)
                evictKeyCacheLocked(keyId)
            }
            keyCache.values.forEach { it?.fill(0) }
            keyCache.clear()
        }
        val cleared = runCatching { machinePinStore.clearMachinePins() }.isSuccess
        if (cleared) {
            lock.withLock { pinStoreUnavailable = false }
        }
    }

    /**
     * Preloads cached non-secret machine public keys (`machineId -> pubkey` or `keyId -> pubkey`)
     * into RAM without triggering [onMachinePubkeysChanged].
     */
    fun preloadMachinePubkeys(entries: Map<String, String>) {
        if (entries.isEmpty()) return
        lock.withLock {
            entries.forEach { (id, rawPubkey) ->
                if (P256.publicPointFromSpkiBase64Url(rawPubkey) == null) return@forEach
                val keyId = EndpointIdentity.keyIdOfPubkey(rawPubkey) ?: return@forEach
                if (id.isNotBlank() && id != keyId) {
                    val pinnedKeyId = pinnedMachineKeys[id]
                    if (pinnedKeyId != null && pinnedKeyId != keyId) {
                        return@forEach
                    }
                    val previous = keys.put(keyId, rawPubkey)
                    if (previous != rawPubkey || keyCache[keyId] == null) {
                        evictKeyCacheLocked(keyId)
                    }
                    machineKeys[id] = keyId
                    enc1Machines.add(id)
                } else {
                    val previous = keys.put(keyId, rawPubkey)
                    if (previous != rawPubkey || keyCache[keyId] == null) {
                        evictKeyCacheLocked(keyId)
                    }
                }
            }
        }
    }

    /**
     * Aprende las claves públicas que traen los resúmenes de máquinas y agentes.
     *
     * Se alimenta sola: el primer `machines.update` o `app.welcome` publica los `pubkey` de cada máquina y
     * a partir de ahí el contenido de esa máquina se puede descifrar, sin almacén adicional ni migración.
     */
    fun observe(
        type: String,
        body: JsonObject,
    ) {
        tryRecoverPinStoreIfNeeded()
        val (updatedPubkeys, updatedPins) =
            when (type) {
                MsgType.APP_WELCOME -> {
                    lock.withLock {
                        agentCaps.clear()
                        agents.clear()
                        val (mPubChanged, mPinChanged) = harvestMachinesLocked(body["machines"])
                        val (aPubChanged, aPinChanged) = harvestAgentsLocked(body["agents"])
                        val pubSnap = if (mPubChanged || aPubChanged) snapshotMachinePubkeysLocked() else null
                        val pinSnap = if ((mPinChanged || aPinChanged) && !pinStoreUnavailable) pinnedMachineKeys.toMap() else null
                        pubSnap to pinSnap
                    }
                }

                MsgType.MACHINES_UPDATE ->
                    lock.withLock {
                        val (pubChanged, pinChanged) = harvestMachinesLocked(body["upsert"])
                        val pubSnap = if (pubChanged) snapshotMachinePubkeysLocked() else null
                        val pinSnap = if (pinChanged && !pinStoreUnavailable) pinnedMachineKeys.toMap() else null
                        pubSnap to pinSnap
                    }

                MsgType.AGENTS_UPDATE ->
                    lock.withLock {
                        pruneRemovedAgentsLocked(body["remove"])
                        val (pubChanged, pinChanged) = harvestAgentsLocked(body["upsert"])
                        val pubSnap = if (pubChanged) snapshotMachinePubkeysLocked() else null
                        val pinSnap = if (pinChanged && !pinStoreUnavailable) pinnedMachineKeys.toMap() else null
                        pubSnap to pinSnap
                    }

                else -> return
            }
        if (updatedPins != null) {
            runCatching { machinePinStore.saveMachinePins(updatedPins) }
        }
        if (updatedPubkeys != null) {
            onMachinePubkeysChanged?.invoke(updatedPubkeys)
        }
    }

    private fun snapshotMachinePubkeysLocked(): Map<String, String> {
        val snapshot = LinkedHashMap<String, String>()
        val coveredKeyIds = HashSet<String>()
        machineKeys.forEach { (machineId, keyId) ->
            val pubkey = keys[keyId] ?: return@forEach
            snapshot[machineId] = pubkey
            coveredKeyIds.add(keyId)
        }
        keys.forEach { (keyId, pubkey) ->
            if (keyId !in coveredKeyIds) {
                snapshot[keyId] = pubkey
            }
        }
        return snapshot
    }

    private fun hasEnc1Cap(caps: JsonElement?): Boolean {
        val list = caps as? JsonArray ?: return false
        return list.any { it.strictString() == E2eContentHub.CAP_ENC }
    }

    private fun recordMachineKeyLocked(
        machineId: String,
        pubkey: String,
        recordPin: Boolean,
    ): Pair<Boolean, Boolean> {
        if (P256.publicPointFromSpkiBase64Url(pubkey) == null) return false to false
        val keyId = EndpointIdentity.keyIdOfPubkey(pubkey) ?: return false to false
        val existingPin = pinnedMachineKeys[machineId]
        if (existingPin != null && existingPin != keyId) {
            // Relay attempted to swap the public key of a TOFU-pinned machine: refuse fail-closed.
            mismatchedMachines.add(machineId)
            _unsealFailures++
            return false to false
        }
        enc1Machines.add(machineId)
        val previous = keys.put(keyId, pubkey)
        if (previous != pubkey || keyCache[keyId] == null) {
            evictKeyCacheLocked(keyId)
        }
        val previousMachineKey = machineKeys.put(machineId, keyId)
        var pinChanged = false
        if (recordPin && existingPin == null && !pinStoreUnavailable) {
            pinnedMachineKeys[machineId] = keyId
            pinChanged = true
        }
        val pubChanged = previous != pubkey || previousMachineKey != keyId
        return pubChanged to pinChanged
    }

    private fun harvestMachinesLocked(list: JsonElement?): Pair<Boolean, Boolean> {
        val items = list as? JsonArray ?: return false to false
        var pubChanged = false
        var pinChanged = false
        for (item in items) {
            val obj = item as? JsonObject ?: continue
            val machineId = obj["machineId"].strictString() ?: continue
            val isOnline = obj["online"].strictBooleanTrue()
            val hasEnc1 = hasEnc1Cap(obj["caps"])
            val pubkey = obj["pubkey"].strictString().orEmpty()
            val existingPin = pinnedMachineKeys[machineId]

            if (existingPin != null) {
                // Once TOFU-pinned, never strip enc1 or delete machineKeys if the relay omits caps.
                enc1Machines.add(machineId)
                if (pubkey.isNotEmpty()) {
                    val (pkCh, pinCh) = recordMachineKeyLocked(machineId, pubkey, recordPin = true)
                    if (pkCh) pubChanged = true
                    if (pinCh) pinChanged = true
                }
                continue
            }

            if (isOnline && !hasEnc1) {
                val removedEnc1 = enc1Machines.remove(machineId)
                val removedKeyId = machineKeys.remove(machineId)
                if (removedKeyId != null) {
                    purgeKeyIfUnreferencedLocked(removedKeyId)
                }
                if (removedEnc1 || removedKeyId != null) {
                    pubChanged = true
                }
                // Never insert non-enc1 machine pubkeys into keys[] (prevents key-directory pollution).
                continue
            }
            if (hasEnc1) {
                enc1Machines.add(machineId)
            }
            if (pubkey.isEmpty()) continue
            val (pkCh, pinCh) = recordMachineKeyLocked(machineId, pubkey, recordPin = hasEnc1)
            if (pkCh) pubChanged = true
            if (pinCh) pinChanged = true
        }
        return pubChanged to pinChanged
    }

    private fun pruneRemovedAgentsLocked(list: JsonElement?) {
        val items = list as? JsonArray ?: return
        for (item in items) {
            val agentId = item.strictString() ?: continue
            agentCaps.remove(agentId)
            agents.remove(agentId)
        }
    }

    private fun harvestAgentsLocked(list: JsonElement?): Pair<Boolean, Boolean> {
        val items = list as? JsonArray ?: return false to false
        var pubChanged = false
        var pinChanged = false
        for (item in items) {
            val obj = item as? JsonObject ?: continue
            val agentId = obj["agentId"].strictString() ?: continue
            val machineId = obj["machineId"].strictString() ?: continue
            agents[agentId] = machineId
            val capsArr = obj["caps"] as? JsonArray
            var agentHasEnc1 = false
            if (capsArr != null) {
                val parsedCaps = capsArr.mapNotNull { it.strictString() }
                agentCaps[agentId] = parsedCaps
                if (E2eContentHub.CAP_ENC in parsedCaps) {
                    agentHasEnc1 = true
                    enc1Machines.add(machineId)
                }
            } else {
                agentCaps.remove(agentId)
            }
            val pubkey = obj["pubkey"].strictString().orEmpty()
            if (pubkey.isEmpty()) continue
            if (capsArr != null && !agentHasEnc1 && machineId !in pinnedMachineKeys) continue
            val (pkCh, pinCh) = recordMachineKeyLocked(machineId, pubkey, recordPin = agentHasEnc1)
            if (pkCh) pubChanged = true
            if (pinCh) pinChanged = true
        }
        return pubChanged to pinChanged
    }

    /** Abre un campo de un cuerpo: `String` en claro se devuelve igual, objeto sellado se descifra. */
    fun openField(
        value: JsonElement?,
        type: String,
        id: String? = null,
    ): JsonElement? = openFieldInternal(value, type, id, expectedKeyId = null)

    private fun openFieldInternal(
        value: JsonElement?,
        type: String,
        id: String?,
        expectedKeyId: String?,
    ): JsonElement? {
        if (value == null) return null
        val obj = value as? JsonObject ?: return value
        val sealed = sealedFrom(obj) ?: return value
        if (expectedKeyId != null && sealed.keyId != expectedKeyId) {
            lock.withLock { _unsealFailures++ }
            return value
        }
        val key = contentKey(sealed.keyId)
        if (key == null) {
            lock.withLock { _unsealFailures++ }
            return value
        }
        val plain =
            try {
                SealedContent.open(key, sealed.toField(), type, id)
            } finally {
                key.fill(0)
            }
        if (plain == null) {
            lock.withLock { _unsealFailures++ }
            return value
        }
        return JsonPrimitive(plain)
    }

    private fun openOwnSealedAnswerField(
        value: JsonElement?,
        promptId: String?,
        expectedMachineKeyId: String?,
        preferredMachineKeyId: String?,
    ): JsonElement? {
        if (value == null) return null
        val obj = value as? JsonObject ?: return value
        val sealed = sealedFrom(obj) ?: return value
        // Only unseal answers sealed by THIS device identity; another device's answer stays sealed silently.
        if (sealed.keyId != identity.keyId) return value

        val pinned = pinnedFingerprint()?.trim()?.takeIf { it.isNotEmpty() }
        val candidates: List<String> =
            when {
                expectedMachineKeyId != null -> listOf(expectedMachineKeyId)
                preferredMachineKeyId != null -> listOf(preferredMachineKeyId)
                pinned != null -> listOf(pinned)
                else -> {
                    val known = lock.withLock { keys.keys.toList() }
                    val external = peerPubkeys().keys.toList()
                    (known + external).distinct()
                }
            }

        for (machineKeyId in candidates) {
            val key = contentKey(machineKeyId) ?: continue
            val plain =
                try {
                    SealedContent.open(key, sealed.toField(), MsgType.PROMPT_ANSWER, promptId)
                } finally {
                    key.fill(0)
                }
            if (plain != null) {
                return JsonPrimitive(plain)
            }
        }
        lock.withLock { _unsealFailures++ }
        return value
    }

    private fun openResolvedAnswer(
        value: JsonElement,
        promptId: String?,
        expectedMachineKeyId: String?,
        preferredMachineKeyId: String?,
    ): JsonElement {
        val obj = value as? JsonObject ?: return value
        return buildJsonObject {
            obj.forEach { (k, v) ->
                when (k) {
                    "text" -> put(k, openOwnSealedAnswerField(v, promptId, expectedMachineKeyId, preferredMachineKeyId) ?: v)
                    "answers" -> {
                        val arr = v as? JsonArray
                        if (arr == null) {
                            put(k, v)
                        } else {
                            put(
                                k,
                                buildJsonArray {
                                    arr.forEach { item ->
                                        val itemObj = item as? JsonObject
                                        if (itemObj == null) {
                                            add(item)
                                        } else {
                                            add(
                                                withField(
                                                    itemObj,
                                                    "text",
                                                    openOwnSealedAnswerField(
                                                        itemObj["text"],
                                                        promptId,
                                                        expectedMachineKeyId,
                                                        preferredMachineKeyId,
                                                    ),
                                                ),
                                            )
                                        }
                                    }
                                },
                            )
                        }
                    }

                    else -> put(k, v)
                }
            }
        }
    }

    /**
     * Aplica [openField] a los campos de contenido del tipo indicado. Cualquier tipo desconocido se
     * devuelve intacto: el sellado nunca bloquea el enrutado.
     */
    fun unsealEnvelope(
        type: String,
        body: JsonObject,
        id: String? = null,
    ): JsonObject {
        fun str(name: String): JsonElement? = body[name]

        // Las claves salen de `MsgType` y no de literales: la versión anterior comparaba contra
        // `prompt.open`, `prompt.settled` y `agent.snapshot`, que son los nombres del gateway de AGENTES
        // (`agentGateway.ts`), no los que el relay emite hacia la app (`prompt.opened`,
        // `prompt.resolved`, `agent.history`). Ningún prompt se descifraba y el `else` lo escondía: con
        // constantes, un renombrado del protocolo rompe la compilación en vez de caer en el caso por
        // defecto.
        return when (type) {
            MsgType.APP_WELCOME -> withOpenPrompts(body)

            MsgType.PROMPT_OPENED -> {
                tryRecoverPinStoreIfNeeded()
                // Agents seal prompt fields under the canonical upstream type "prompt.open"
                // (PROTOCOLO-V2 §3, Rp-plugin sealing.ts); the relay forwards them unchanged inside
                // "prompt.opened" envelopes, so AAD must bind to "prompt.open".
                val promptId = body["promptId"].strictString() ?: id
                val isRedacted = body["redacted"].strictBooleanTrue()
                val promptAgentId = body["agentId"].strictString()
                val promptMachineId =
                    promptAgentId?.let { machineOfAgent(it) }
                        ?: body["machineId"].strictString()
                val (expectedKeyId, unavailable) =
                    lock.withLock {
                        rememberPromptMachineLocked(promptId, promptMachineId)
                        val pin = promptMachineId?.let { pinnedMachineKeys[it] }
                        pin to pinStoreUnavailable
                    }
                val requireSealed =
                    unavailable ||
                        !pinnedFingerprint()?.trim().isNullOrEmpty() ||
                        expectedKeyId != null
                if (requireSealed) {
                    val downgraded =
                        if (isRedacted) {
                            hasForbiddenRedactedPromptContent(body)
                        } else {
                            hasUnsealedPromptPlaintext(body)
                        }
                    if (downgraded) {
                        recordUnsealFailure()
                        return redactDowngradedPrompt(body)
                    }
                }
                val aadType = PROMPT_OPEN_AAD_TYPE
                buildJsonObject {
                    body.forEach { (k, v) -> if (k !in PROMPT_OPEN_FIELDS) put(k, v) }
                    body["title"]?.let { value ->
                        openFieldInternal(value, aadType, promptId, expectedKeyId)?.let { opened -> put("title", opened) }
                    }
                    body["message"]?.let { value ->
                        openFieldInternal(value, aadType, promptId, expectedKeyId)?.let { opened -> put("message", opened) }
                    }
                    body["context"]?.let { put("context", openContext(it, aadType, promptId, expectedKeyId)) }
                    body["options"]?.let { put("options", openLabels(it, aadType, promptId, expectedKeyId)) }
                    body["questions"]?.let { put("questions", openQuestions(it, aadType, promptId, expectedKeyId)) }
                }
            }

            MsgType.PROMPT_RESOLVED -> {
                tryRecoverPinStoreIfNeeded()
                val promptId = body["promptId"].strictString() ?: id
                val promptAgentId = body["agentId"].strictString()
                val (expectedKeyId, preferredMachineKeyId) =
                    lock.withLock {
                        val machineId =
                            promptAgentId?.let { agents[it] }
                                ?: body["machineId"].strictString()
                                ?: promptId?.let { promptMachines.remove(it) }
                        val pin = machineId?.let { pinnedMachineKeys[it] }
                        val knownKey = machineId?.let { machineKeys[it] }
                        pin to knownKey
                    }
                val previewKeyId = (str("preview") as? JsonObject)?.let { sealedFrom(it)?.keyId }
                val effectivePreferredKeyId = preferredMachineKeyId ?: previewKeyId
                val openedPreview = openFieldInternal(str("preview"), PROMPT_SETTLED_AAD_TYPE, promptId, expectedKeyId)
                val openedAnswer =
                    body["answer"]?.let {
                        openResolvedAnswer(it, promptId, expectedKeyId, effectivePreferredKeyId)
                    }
                buildJsonObject {
                    body.forEach { (k, v) ->
                        when (k) {
                            "preview" -> put(k, openedPreview ?: v)
                            "answer" -> put(k, openedAnswer ?: v)
                            else -> put(k, v)
                        }
                    }
                }
            }

            else -> body
        }
    }

    private sealed interface SealPlan {
        data class Refused(
            val reason: SealRefusalReason,
        ) : SealPlan

        data object Clear : SealPlan

        data class SealWith(
            val keyId: String,
        ) : SealPlan
    }

    /**
     * Fail-closed outbound sealing:
     * - If the session has a pinned fingerprint OR the agent/machine advertised `enc1`, returns
     *   [SealResult.Refused] when no valid content key can be derived (missing key or fingerprint mismatch).
     * - Only peers with NO pin and no `enc1` advertisement fall back to [SealResult.Clear].
     */
    fun sealForAgentChecked(
        agentId: String,
        plain: String,
        type: String,
        id: String? = null,
        requiresEncryption: Boolean = false,
        machineId: String? = null,
    ): SealResult {
        tryRecoverPinStoreIfNeeded()
        val pinned = pinnedFingerprint()?.trim()?.takeIf { it.isNotEmpty() }
        val plan: SealPlan =
            lock.withLock {
                if (pinStoreUnavailable) {
                    return@withLock SealPlan.Refused(SealRefusalReason.MISSING_KEY)
                }
                val resolvedMachineId = agents[agentId] ?: machineId?.trim()?.takeIf { it.isNotEmpty() }
                val tofuPinnedKeyId = resolvedMachineId?.let { pinnedMachineKeys[it] }
                val hasTofuPin = tofuPinnedKeyId != null
                if (resolvedMachineId != null && resolvedMachineId in mismatchedMachines) {
                    return@withLock SealPlan.Refused(SealRefusalReason.FINGERPRINT_MISMATCH)
                }
                val liveAgentCaps = agentCaps[agentId]
                val liveAgentExplicitlyClear = liveAgentCaps != null && E2eContentHub.CAP_ENC !in liveAgentCaps
                if (pinned == null && !hasTofuPin && !requiresEncryption && liveAgentExplicitlyClear) {
                    return@withLock SealPlan.Clear
                }
                val keyId =
                    resolvedMachineId?.let { machineKeys[it] }
                        ?: if (resolvedMachineId == null && pinned != null && pinned in keys) pinned else null
                val peerAdvertisedEnc1 = resolvedMachineId != null && (hasTofuPin || resolvedMachineId in enc1Machines || keyId != null)

                if (keyId != null) {
                    if (pinned != null && pinned != keyId) {
                        return@withLock SealPlan.Refused(SealRefusalReason.FINGERPRINT_MISMATCH)
                    }
                    if (tofuPinnedKeyId != null && tofuPinnedKeyId != keyId) {
                        return@withLock SealPlan.Refused(SealRefusalReason.FINGERPRINT_MISMATCH)
                    }
                    return@withLock SealPlan.SealWith(keyId)
                }

                if (pinned != null || peerAdvertisedEnc1 || requiresEncryption) {
                    return@withLock SealPlan.Refused(SealRefusalReason.MISSING_KEY)
                }

                SealPlan.Clear
            }

        return when (plan) {
            is SealPlan.Refused -> SealResult.Refused(plan.reason)
            SealPlan.Clear -> SealResult.Clear(TextOrSealed.Clear(plain))
            is SealPlan.SealWith -> {
                val key = contentKey(plan.keyId) ?: return SealResult.Refused(SealRefusalReason.MISSING_KEY)
                val sealed =
                    try {
                        SealedContent.seal(key, identity.keyId, plain, type, id)
                    } finally {
                        key.fill(0)
                    }
                SealResult.Sealed(TextOrSealed.Sealed(sealed.keyId, sealed.nonce, sealed.ciphertext))
            }
        }
    }

    /**
     * Seals non-empty free-text fields (`Answer.text` and `QuestionAnswer.text`) under canonical
     * AAD `("prompt.answer", promptId)`. Structured answers (`optionIds` / `confirmed` / `cancelled`)
     * and already-sealed fields pass through untouched; fails closed when [requiresEncryption] is true
     * or the peer is pinned/`enc1` and sealing cannot proceed.
     */
    fun sealPromptAnswer(
        agentId: String,
        promptId: String,
        answer: Answer,
        requiresEncryption: Boolean = false,
        machineId: String? = null,
    ): PromptAnswerSealResult {
        lock.withLock {
            val resolvedMachineId = agents[agentId] ?: machineId?.trim()?.takeIf { it.isNotEmpty() }
            rememberPromptMachineLocked(promptId, resolvedMachineId)
        }
        return sealPromptAnswerWith(answer) { plain ->
            sealForAgentChecked(
                agentId = agentId,
                plain = plain,
                type = MsgType.PROMPT_ANSWER,
                id = promptId,
                requiresEncryption = requiresEncryption,
                machineId = machineId,
            )
        }
    }

    /**
     * Legacy convenience wrapper preserved for unit tests inside `:data-core`. Production senders must use
     * [sealForAgentChecked] so pinned or `enc1` peers fail closed instead of downgrading to clear text.
     */
    internal fun sealForAgent(
        agentId: String,
        plain: String,
        type: String,
        id: String? = null,
    ): TextOrSealed =
        when (val result = sealForAgentChecked(agentId, plain, type, id)) {
            is SealResult.Sealed -> result.value
            is SealResult.Clear -> result.value
            is SealResult.Refused -> TextOrSealed.Clear(plain)
        }

    private fun withOpenPrompts(body: JsonObject): JsonObject {
        val prompts = body["openPrompts"] as? JsonArray ?: return body
        val opened =
            buildJsonArray {
                prompts.forEach { item ->
                    val obj = item as? JsonObject
                    if (obj == null) {
                        add(item)
                    } else {
                        add(unsealEnvelope(MsgType.PROMPT_OPENED, obj))
                    }
                }
            }
        return buildJsonObject {
            body.forEach { (k, v) -> put(k, if (k == "openPrompts") opened else v) }
        }
    }

    private fun JsonElement?.strictString(): String? =
        (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonElement?.strictBooleanTrue(): Boolean {
        val prim = this as? JsonPrimitive ?: return false
        return !prim.isString && prim.content == "true"
    }

    private fun isNonEmptyPlaintext(value: JsonElement?): Boolean {
        val prim = value as? JsonPrimitive ?: return false
        return prim.isString && prim.content.isNotEmpty()
    }

    private fun isUnsealedOrMalformedSealedField(value: JsonElement?): Boolean {
        if (value == null || value is JsonNull) return false
        return when (value) {
            is JsonPrimitive -> !value.isString || value.content.isNotEmpty()
            is JsonObject -> sealedFrom(value) == null
            is JsonArray -> true
        }
    }

    private fun hasDisallowedPlaintextValue(value: JsonElement?): Boolean {
        if (value == null || value is JsonNull) return false
        return when (value) {
            is JsonPrimitive -> !value.isString || value.content.isNotEmpty()
            else -> true
        }
    }

    private fun hasDisallowedOptions(value: JsonElement?): Boolean {
        if (value == null || value is JsonNull) return false
        val items = value as? JsonArray ?: return true
        return items.any { item ->
            val obj = item as? JsonObject ?: return@any true
            isUnsealedOrMalformedSealedField(obj["label"]) ||
                hasDisallowedPlaintextValue(obj["description"]) ||
                hasDisallowedPlaintextValue(obj["preview"])
        }
    }

    private fun hasDisallowedQuestions(value: JsonElement?): Boolean {
        if (value == null || value is JsonNull) return false
        val items = value as? JsonArray ?: return true
        return items.any { item ->
            val obj = item as? JsonObject ?: return@any true
            isUnsealedOrMalformedSealedField(obj["question"]) ||
                isUnsealedOrMalformedSealedField(obj["header"]) ||
                hasDisallowedOptions(obj["options"])
        }
    }

    private fun hasDisallowedContext(value: JsonElement?): Boolean {
        if (value == null || value is JsonNull) return false
        val obj = value as? JsonObject ?: return true
        return PROMPT_CONTEXT_FIELDS.any { key -> isUnsealedOrMalformedSealedField(obj[key]) }
    }

    private fun hasAnyContextContent(value: JsonElement?): Boolean {
        val obj = value as? JsonObject ?: return false
        return PROMPT_CONTEXT_FIELDS.any { key ->
            val el = obj[key]
            el != null && el !is JsonNull
        }
    }

    private fun hasUnsealedPromptPlaintext(body: JsonObject): Boolean {
        val tool = body["tool"]
        return isUnsealedOrMalformedSealedField(body["title"]) ||
            isUnsealedOrMalformedSealedField(body["message"]) ||
            hasDisallowedContext(body["context"]) ||
            hasDisallowedOptions(body["options"]) ||
            hasDisallowedQuestions(body["questions"]) ||
            (tool != null && tool !is JsonNull) ||
            hasDisallowedPlaintextValue(body["placeholder"])
    }

    private fun hasForbiddenRedactedPromptContent(body: JsonObject): Boolean =
        hasForbiddenRedactedPromptPushContent(body)

    private fun redactDowngradedPrompt(body: JsonObject): JsonObject =
        buildJsonObject {
            body.forEach { (k, v) ->
                if (k !in REDACTED_STRIP_FIELDS) put(k, v)
            }
            put("title", JsonPrimitive(REDACTED_PROMPT_TITLE))
            put("options", buildJsonArray {})
            put("allowFreeText", JsonPrimitive(false))
            put("redacted", JsonPrimitive(true))
        }

    private fun openContext(
        value: JsonElement,
        type: String,
        id: String?,
        expectedKeyId: String?,
    ): JsonElement {
        val obj = value as? JsonObject ?: return value
        return buildJsonObject {
            obj.forEach { (k, v) ->
                if (k in PROMPT_CONTEXT_FIELDS) {
                    put(k, openFieldInternal(v, type, id, expectedKeyId) ?: v)
                } else {
                    put(k, v)
                }
            }
        }
    }

    private fun openLabels(
        value: JsonElement,
        type: String,
        id: String?,
        expectedKeyId: String?,
    ): JsonElement {
        val items = value as? JsonArray ?: return value
        return buildJsonArray {
            items.forEach { item ->
                val obj = item as? JsonObject
                if (obj == null) {
                    add(item)
                    return@forEach
                }
                add(withField(obj, "label", openFieldInternal(obj["label"], type, id, expectedKeyId)))
            }
        }
    }

    private fun openQuestions(
        value: JsonElement,
        type: String,
        id: String?,
        expectedKeyId: String?,
    ): JsonElement {
        val items = value as? JsonArray ?: return value
        return buildJsonArray {
            items.forEach { item ->
                val obj = item as? JsonObject
                if (obj == null) {
                    add(item)
                    return@forEach
                }
                add(
                    buildJsonObject {
                        obj.forEach { (k, v) ->
                            when (k) {
                                "question" -> put(k, openFieldInternal(v, type, id, expectedKeyId) ?: v)
                                "header" -> put(k, openFieldInternal(v, type, id, expectedKeyId) ?: v)
                                "options" -> put(k, openLabels(v, type, id, expectedKeyId))
                                else -> put(k, v)
                            }
                        }
                    },
                )
            }
        }
    }

    private fun withField(
        body: JsonObject,
        name: String,
        value: JsonElement?,
    ): JsonObject =
        buildJsonObject {
            body.forEach { (k, v) -> put(k, v) }
            if (value != null) put(name, value)
        }

    private fun sealedFrom(obj: JsonObject): SealedShape? {
        val s = obj["s"] as? JsonPrimitive ?: return null
        if (s.isString || s.content != "1") return null
        val keyId = obj["k"].strictString() ?: return null
        val nonce = obj["n"].strictString() ?: return null
        val ciphertext = obj["c"].strictString() ?: return null
        return SealedShape(keyId, nonce, ciphertext)
    }

    private class SealedShape(
        val keyId: String,
        val nonce: String,
        val ciphertext: String,
    ) {
        fun toField(): SealedContent.Field = SealedContent.Field.Sealed(keyId, nonce, ciphertext)
    }

    companion object {
        private const val PROMPT_OPEN_AAD_TYPE = "prompt.open"
        private const val PROMPT_SETTLED_AAD_TYPE = "prompt.settled"
        private const val REDACTED_PROMPT_TITLE = "Contenido protegido (sin cifrar)"
        private const val MAX_PROMPT_MACHINE_CACHE = 512
        private val PROMPT_CONTEXT_FIELDS = setOf("happening", "done", "risk", "recommendation", "ifUnanswered")
        private val PROMPT_OPEN_FIELDS = setOf("title", "message", "context", "options", "questions")
        private val REDACTED_STRIP_FIELDS =
            setOf(
                "title",
                "message",
                "context",
                "options",
                "questions",
                "placeholder",
                "tool",
                "allowFreeText",
                "redacted",
            )

        /**
         * Returns `true` when a `redacted: true` prompt (wire or push) carries forbidden content
         * fields (`message`, `context`, non-empty/malformed `options` or `questions`, `tool`,
         * `placeholder`, or strict `allowFreeText == true`).
         */
        fun hasForbiddenRedactedPromptPushContent(body: JsonObject): Boolean {
            val options = body["options"]
            val questions = body["questions"]
            val tool = body["tool"]
            val message = body["message"]
            val placeholder = body["placeholder"]
            val context = body["context"]
            val hasMessage =
                when (message) {
                    null, is JsonNull -> false
                    is JsonPrimitive -> !message.isString || message.content.isNotEmpty()
                    else -> true
                }
            val hasPlaceholder =
                when (placeholder) {
                    null, is JsonNull -> false
                    is JsonPrimitive -> !placeholder.isString || placeholder.content.isNotEmpty()
                    else -> true
                }
            val hasContext =
                when (context) {
                    null, is JsonNull -> false
                    is JsonObject -> PROMPT_CONTEXT_FIELDS.any { key -> context[key].let { it != null && it !is JsonNull } }
                    else -> true
                }
            val hasOptions =
                when (options) {
                    null, is JsonNull -> false
                    is JsonArray -> options.isNotEmpty()
                    else -> true
                }
            val hasQuestions =
                when (questions) {
                    null, is JsonNull -> false
                    is JsonArray -> questions.isNotEmpty()
                    else -> true
                }
            val allowFreeText =
                (body["allowFreeText"] as? JsonPrimitive)?.let { !it.isString && it.content == "true" } == true
            return hasMessage ||
                hasContext ||
                hasOptions ||
                hasQuestions ||
                (tool != null && tool !is JsonNull) ||
                hasPlaceholder ||
                allowFreeText
        }
    }
}
