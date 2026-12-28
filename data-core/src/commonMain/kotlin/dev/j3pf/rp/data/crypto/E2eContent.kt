package dev.j3pf.rp.data.crypto

import dev.j3pf.rp.client.ws.RelayLock
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.QuestionAnswer
import dev.j3pf.rp.protocol.TextOrSealed
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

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

    /** Clave de contenido del par con la máquina que tiene ese `keyId`, o `null` si no se conoce. */
    fun contentKey(senderKeyId: String): ByteArray? =
        lock.withLock {
            val pinned = pinnedFingerprint()?.trim().orEmpty()
            if (pinned.isNotEmpty() && pinned != senderKeyId) {
                return@withLock null
            }
            keyCache[senderKeyId]?.let { return@withLock it }
            val pubkey = keys[senderKeyId] ?: peerPubkeys()[senderKeyId] ?: return@withLock null
            val shared = identity.sharedSecret(pubkey) ?: return@withLock null
            val key = SealedContent.deriveContentKey(identity.keyId, senderKeyId, shared)
            keyCache[senderKeyId] = key
            key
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
    fun hasUsableDirectory(): Boolean =
        lock.withLock {
            keys.keys.any { contentKey(it) != null }
        }

    /** Invalida las claves derivadas (al cambiar el directorio de máquinas). */
    fun reset() {
        lock.withLock {
            keyCache.clear()
        }
    }

    /** Claves públicas conocidas, indexadas por `keyId`. */
    fun knownKeyIds(): Set<String> = lock.withLock { keys.keys.toSet() }

    /** Máquina de cada agente, aprendida de los mismos resúmenes. */
    fun machineOfAgent(agentId: String): String? = lock.withLock { agents[agentId] }

    /**
     * Preloads cached non-secret machine public keys (`machineId -> pubkey` or `keyId -> pubkey`)
     * into RAM without triggering [onMachinePubkeysChanged].
     */
    fun preloadMachinePubkeys(entries: Map<String, String>) {
        if (entries.isEmpty()) return
        lock.withLock {
            entries.forEach { (id, rawPubkey) ->
                val pubkey = rawPubkey.trim()
                if (pubkey.isEmpty()) return@forEach
                val keyId = EndpointIdentity.keyIdOfPubkey(pubkey) ?: return@forEach
                val previous = keys.put(keyId, pubkey)
                if (previous != pubkey || keyCache[keyId] == null) {
                    keyCache.remove(keyId)
                }
                if (id.isNotBlank() && id != keyId) {
                    machineKeys[id] = keyId
                    enc1Machines.add(id)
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
        val updatedSnapshot =
            when (type) {
                MsgType.APP_WELCOME -> {
                    lock.withLock {
                        agentCaps.clear()
                        agents.clear()
                        val mChanged = harvestMachinesLocked(body["machines"])
                        val aChanged = harvestAgentsLocked(body["agents"])
                        if (mChanged || aChanged) snapshotMachinePubkeysLocked() else null
                    }
                }

                MsgType.MACHINES_UPDATE ->
                    lock.withLock {
                        if (harvestMachinesLocked(body["upsert"])) snapshotMachinePubkeysLocked() else null
                    }

                MsgType.AGENTS_UPDATE ->
                    lock.withLock {
                        pruneRemovedAgentsLocked(body["remove"])
                        if (harvestAgentsLocked(body["upsert"])) snapshotMachinePubkeysLocked() else null
                    }

                else -> return
            }
        if (updatedSnapshot != null) {
            onMachinePubkeysChanged?.invoke(updatedSnapshot)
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
        return list.any { (it as? JsonPrimitive)?.contentOrNull == E2eContentHub.CAP_ENC }
    }

    private fun recordMachineKeyLocked(
        machineId: String,
        pubkey: String,
    ): Boolean {
        enc1Machines.add(machineId)
        val keyId = EndpointIdentity.keyIdOfPubkey(pubkey) ?: return false
        val previous = keys.put(keyId, pubkey)
        if (previous != pubkey || keyCache[keyId] == null) {
            keyCache.remove(keyId)
        }
        val previousMachineKey = machineKeys.put(machineId, keyId)
        return previous != pubkey || previousMachineKey != keyId
    }

    private fun harvestMachinesLocked(list: JsonElement?): Boolean {
        val items = list as? JsonArray ?: return false
        var changed = false
        for (item in items) {
            val obj = item as? JsonObject ?: continue
            val machineId = (obj["machineId"] as? JsonPrimitive)?.contentOrNull ?: continue
            val isOnline = (obj["online"] as? JsonPrimitive)?.contentOrNull == "true"
            val hasEnc1 = hasEnc1Cap(obj["caps"])
            val pubkey = (obj["pubkey"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (isOnline && !hasEnc1) {
                val removedEnc1 = enc1Machines.remove(machineId)
                val removedMachineKey = machineKeys.remove(machineId) != null
                if (removedEnc1 || removedMachineKey) {
                    changed = true
                }
                if (pubkey.isNotEmpty()) {
                    val keyId = EndpointIdentity.keyIdOfPubkey(pubkey)
                    if (keyId != null) {
                        val previous = keys.put(keyId, pubkey)
                        if (previous != pubkey || keyCache[keyId] == null) {
                            keyCache.remove(keyId)
                        }
                        if (previous != pubkey) {
                            changed = true
                        }
                    }
                }
                continue
            }
            if (hasEnc1) {
                enc1Machines.add(machineId)
            }
            if (pubkey.isEmpty()) continue
            if (recordMachineKeyLocked(machineId, pubkey)) {
                changed = true
            }
        }
        return changed
    }

    private fun pruneRemovedAgentsLocked(list: JsonElement?) {
        val items = list as? JsonArray ?: return
        for (item in items) {
            val agentId = (item as? JsonPrimitive)?.contentOrNull ?: continue
            agentCaps.remove(agentId)
            agents.remove(agentId)
        }
    }

    private fun harvestAgentsLocked(list: JsonElement?): Boolean {
        val items = list as? JsonArray ?: return false
        var changed = false
        for (item in items) {
            val obj = item as? JsonObject ?: continue
            val agentId = (obj["agentId"] as? JsonPrimitive)?.contentOrNull ?: continue
            val machineId = (obj["machineId"] as? JsonPrimitive)?.contentOrNull ?: continue
            agents[agentId] = machineId
            val capsArr = obj["caps"] as? JsonArray
            if (capsArr != null) {
                val parsedCaps = capsArr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                agentCaps[agentId] = parsedCaps
                if (E2eContentHub.CAP_ENC in parsedCaps) {
                    enc1Machines.add(machineId)
                }
            } else {
                agentCaps.remove(agentId)
            }
            val pubkey = (obj["pubkey"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (pubkey.isEmpty()) continue
            if (recordMachineKeyLocked(machineId, pubkey)) {
                changed = true
            }
        }
        return changed
    }

    /** Abre un campo de un cuerpo: `String` en claro se devuelve igual, objeto sellado se descifra. */
    fun openField(
        value: JsonElement?,
        type: String,
        id: String? = null,
    ): JsonElement? {
        if (value == null) return null
        val obj = value as? JsonObject ?: return value
        val sealed = sealedFrom(obj) ?: return value
        val key = contentKey(sealed.keyId)
        if (key == null) {
            lock.withLock { _unsealFailures++ }
            return value
        }
        val plain = SealedContent.open(key, sealed.toField(), type, id)
        if (plain == null) {
            lock.withLock { _unsealFailures++ }
            return value
        }
        return JsonPrimitive(plain)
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
                // Agents seal prompt fields under the canonical upstream type "prompt.open"
                // (PROTOCOLO-V2 §3, Rp-plugin sealing.ts); the relay forwards them unchanged inside
                // "prompt.opened" envelopes, so AAD must bind to "prompt.open".
                val promptId = (body["promptId"] as? JsonPrimitive)?.contentOrNull ?: id
                val isRedacted = (body["redacted"] as? JsonPrimitive)?.contentOrNull == "true"
                val requireSealed = !pinnedFingerprint()?.trim().isNullOrEmpty()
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
                    body["title"]?.let { put("title", openField(it, aadType, promptId)!!) }
                    body["message"]?.let { put("message", openField(it, aadType, promptId)!!) }
                    body["context"]?.let { put("context", openContext(it, aadType, promptId)) }
                    body["options"]?.let { put("options", openLabels(it, aadType, promptId)) }
                    body["questions"]?.let { put("questions", openQuestions(it, aadType, promptId)) }
                }
            }

            MsgType.PROMPT_RESOLVED -> {
                val promptId = (body["promptId"] as? JsonPrimitive)?.contentOrNull ?: id
                withField(body, "preview", openField(str("preview"), PROMPT_SETTLED_AAD_TYPE, promptId))
            }

            else -> body
        }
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
    ): SealResult =
        lock.withLock {
            val pinned = pinnedFingerprint()?.trim()?.takeIf { it.isNotEmpty() }
            val liveAgentCaps = agentCaps[agentId]
            val liveAgentExplicitlyClear = liveAgentCaps != null && E2eContentHub.CAP_ENC !in liveAgentCaps
            if (pinned == null && !requiresEncryption && liveAgentExplicitlyClear) {
                return@withLock SealResult.Clear(TextOrSealed.Clear(plain))
            }
            val resolvedMachineId = agents[agentId] ?: machineId?.trim()?.takeIf { it.isNotEmpty() }
            val keyId =
                resolvedMachineId?.let { machineKeys[it] }
                    ?: if (resolvedMachineId == null && pinned != null && pinned in keys) pinned else null
            val peerAdvertisedEnc1 = resolvedMachineId != null && (resolvedMachineId in enc1Machines || keyId != null)

            if (keyId != null) {
                if (pinned != null && pinned != keyId) {
                    return@withLock SealResult.Refused(SealRefusalReason.FINGERPRINT_MISMATCH)
                }
                val key = contentKey(keyId)
                if (key != null) {
                    val sealed = SealedContent.seal(key, identity.keyId, plain, type, id)
                    return@withLock SealResult.Sealed(TextOrSealed.Sealed(sealed.keyId, sealed.nonce, sealed.ciphertext))
                }
                return@withLock SealResult.Refused(SealRefusalReason.MISSING_KEY)
            }

            if (pinned != null || peerAdvertisedEnc1 || requiresEncryption) {
                return@withLock SealResult.Refused(SealRefusalReason.MISSING_KEY)
            }

            SealResult.Clear(TextOrSealed.Clear(plain))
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
    ): PromptAnswerSealResult =
        sealPromptAnswerWith(answer) { plain ->
            sealForAgentChecked(
                agentId = agentId,
                plain = plain,
                type = MsgType.PROMPT_ANSWER,
                id = promptId,
                requiresEncryption = requiresEncryption,
                machineId = machineId,
            )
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

    private fun isNonEmptyPlaintext(value: JsonElement?): Boolean {
        val prim = value as? JsonPrimitive ?: return false
        return prim.isString && prim.content.isNotEmpty()
    }

    private fun hasUnsealedLabels(value: JsonElement?): Boolean {
        val items = value as? JsonArray ?: return false
        return items.any { item ->
            val obj = item as? JsonObject ?: return@any false
            isNonEmptyPlaintext(obj["label"])
        }
    }

    private fun hasUnsealedQuestions(value: JsonElement?): Boolean {
        val items = value as? JsonArray ?: return false
        return items.any { item ->
            val obj = item as? JsonObject ?: return@any false
            isNonEmptyPlaintext(obj["question"]) ||
                isNonEmptyPlaintext(obj["header"]) ||
                hasUnsealedLabels(obj["options"])
        }
    }

    private fun hasUnsealedContext(value: JsonElement?): Boolean {
        val obj = value as? JsonObject ?: return false
        return PROMPT_CONTEXT_FIELDS.any { key -> isNonEmptyPlaintext(obj[key]) }
    }

    private fun hasAnyContextContent(value: JsonElement?): Boolean {
        val obj = value as? JsonObject ?: return false
        return PROMPT_CONTEXT_FIELDS.any { key ->
            val el = obj[key]
            el != null && el !is JsonNull
        }
    }

    private fun hasUnsealedPromptPlaintext(body: JsonObject): Boolean =
        isNonEmptyPlaintext(body["title"]) ||
            isNonEmptyPlaintext(body["message"]) ||
            hasUnsealedContext(body["context"]) ||
            hasUnsealedLabels(body["options"]) ||
            hasUnsealedQuestions(body["questions"])

    private fun hasForbiddenRedactedPromptContent(body: JsonObject): Boolean {
        val options = body["options"] as? JsonArray
        val questions = body["questions"] as? JsonArray
        val tool = body["tool"]
        val allowFreeText = (body["allowFreeText"] as? JsonPrimitive)?.contentOrNull == "true"
        return isNonEmptyPlaintext(body["message"]) ||
            hasAnyContextContent(body["context"]) ||
            (options != null && options.isNotEmpty()) ||
            (questions != null && questions.isNotEmpty()) ||
            (tool != null && tool !is JsonNull) ||
            isNonEmptyPlaintext(body["placeholder"]) ||
            allowFreeText
    }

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
    ): JsonElement {
        val obj = value as? JsonObject ?: return value
        return buildJsonObject {
            obj.forEach { (k, v) ->
                if (k in PROMPT_CONTEXT_FIELDS) {
                    put(k, openField(v, type, id) ?: v)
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
    ): JsonElement {
        val items = value as? JsonArray ?: return value
        return buildJsonArray {
            items.forEach { item ->
                val obj = item as? JsonObject
                if (obj == null) {
                    add(item)
                    return@forEach
                }
                add(withField(obj, "label", openField(obj["label"], type, id)))
            }
        }
    }

    private fun openQuestions(
        value: JsonElement,
        type: String,
        id: String?,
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
                                "question" -> put(k, openField(v, type, id) ?: v)
                                "header" -> put(k, openField(v, type, id) ?: v)
                                "options" -> put(k, openLabels(v, type, id))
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
        val s = (obj["s"] as? JsonPrimitive)?.contentOrNull
        if (s != "1") return null
        val keyId = (obj["k"] as? JsonPrimitive)?.contentOrNull ?: return null
        val nonce = (obj["n"] as? JsonPrimitive)?.contentOrNull ?: return null
        val ciphertext = (obj["c"] as? JsonPrimitive)?.contentOrNull ?: return null
        return SealedShape(keyId, nonce, ciphertext)
    }

    private class SealedShape(
        val keyId: String,
        val nonce: String,
        val ciphertext: String,
    ) {
        fun toField(): SealedContent.Field = SealedContent.Field.Sealed(keyId, nonce, ciphertext)
    }

    private companion object {
        const val PROMPT_OPEN_AAD_TYPE = "prompt.open"
        const val PROMPT_SETTLED_AAD_TYPE = "prompt.settled"
        const val REDACTED_PROMPT_TITLE = "Contenido protegido (sin cifrar)"
        val PROMPT_CONTEXT_FIELDS = setOf("happening", "done", "risk", "recommendation", "ifUnanswered")
        val PROMPT_OPEN_FIELDS = setOf("title", "message", "context", "options", "questions")
        val REDACTED_STRIP_FIELDS = setOf("title", "message", "context", "options", "questions", "placeholder", "tool", "allowFreeText", "redacted")
    }
}
