package dev.j3pf.rp.data.crypto

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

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
    private val peerPubkeys: () -> Map<String, String>,
) {
    private val keyCache = mutableMapOf<String, ByteArray?>()

    /** `keyId` → clave pública de la máquina, aprendida de los resúmenes del relay. */
    private val keys = mutableMapOf<String, String>()

    /** Clave de contenido del par con la máquina que tiene ese `keyId`, o `null` si no se conoce. */
    fun contentKey(senderKeyId: String): ByteArray? {
        if (keyCache.containsKey(senderKeyId)) return keyCache[senderKeyId]
        val pubkey = keys[senderKeyId] ?: peerPubkeys()[senderKeyId]
        val key =
            if (pubkey == null) {
                null
            } else {
                val shared = identity.sharedSecret(pubkey)
                if (shared == null) null else SealedContent.deriveContentKey(identity.keyId, senderKeyId, shared)
            }
        keyCache[senderKeyId] = key
        return key
    }

    /** Invalida las claves derivadas (al cambiar el directorio de máquinas). */
    fun reset() = keyCache.clear()

    /** Claves públicas conocidas, indexadas por `keyId`. */
    fun knownKeyIds(): Set<String> = keys.keys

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
        when (type) {
            "app.welcome" -> {
                harvest(body["machines"])
                harvest(body["agents"])
            }

            "machines.update" -> harvest(body["upsert"])
            "agents.update" -> harvest(body["upsert"])
            else -> return
        }
    }

    private fun harvest(list: JsonElement?) {
        val items = list as? kotlinx.serialization.json.JsonArray ?: return
        var learned = false
        for (item in items) {
            val obj = item as? JsonObject ?: continue
            val pubkey = (obj["pubkey"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (pubkey.isEmpty()) continue
            val keyId = EndpointIdentity.keyIdOfPubkey(pubkey) ?: continue
            if (!keys.containsKey(keyId)) {
                keys[keyId] = pubkey
                learned = true
            }
        }
        if (learned) keyCache.clear()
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
        val key = contentKey(sealed.keyId) ?: return value
        val plain = SealedContent.open(key, sealed.toField(), type, id) ?: return value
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

        return when (type) {
            "prompt.open" -> {
                val promptId = (body["promptId"] as? JsonPrimitive)?.contentOrNull ?: id
                buildJsonObject {
                    body.forEach { (k, v) -> if (k !in PROMPT_OPEN_FIELDS) put(k, v) }
                    body["title"]?.let { put("title", openField(it, type, promptId)!!) }
                    body["message"]?.let { put("message", openField(it, type, promptId)!!) }
                    body["options"]?.let { put("options", openLabels(it, type, promptId)) }
                    body["questions"]?.let { put("questions", openLabels(it, type, promptId)) }
                }
            }

            "prompt.settled" -> {
                val promptId = (body["promptId"] as? JsonPrimitive)?.contentOrNull ?: id
                withField(body, "preview", openField(str("preview"), type, promptId))
            }

            "agent.event" ->
                buildJsonObject {
                    body.forEach { (k, v) -> if (k !in AGENT_EVENT_FIELDS) put(k, v) }
                    AGENT_EVENT_FIELDS.forEach { name -> body[name]?.let { put(name, openField(it, type)!!) } }
                }

            "agent.snapshot" -> withMessages(body, type)

            else -> body
        }
    }

    private fun withMessages(
        body: JsonObject,
        type: String,
    ): JsonObject {
        val messages = body["messages"] as? kotlinx.serialization.json.JsonArray ?: return body
        val opened =
            buildJsonArray {
                messages.forEach { item ->
                    val obj = item as? JsonObject
                    if (obj == null) {
                        add(item)
                        return@forEach
                    }
                    val seq = (obj["seq"] as? JsonPrimitive)?.contentOrNull
                    val preview = openField(obj["lastPreview"], type, seq)
                    add(withField(obj, "lastPreview", preview))
                }
            }
        return buildJsonObject {
            body.forEach { (k, v) -> put(k, if (k == "messages") opened else v) }
        }
    }

    private fun openLabels(
        value: JsonElement,
        type: String,
        id: String?,
    ): JsonElement {
        val items = value as? kotlinx.serialization.json.JsonArray ?: return value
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
        val PROMPT_OPEN_FIELDS = setOf("title", "message", "options", "questions")
        val AGENT_EVENT_FIELDS = setOf("text", "preview", "detail")
    }
}
