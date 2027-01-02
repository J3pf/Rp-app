package dev.j3pf.rp.protocol

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * Campo de texto que puede viajar en claro (v1) o sellado (v2), tal como lo define PROTOCOLO-V2 §4.
 *
 * Se usa en el cable, no en la UI: un cliente sin `enc1` nunca ve [Sealed], y con el resolutor de
 * contenido instalado los cuerpos que entran llegan ya como [Clear].
 */
@Serializable(with = TextOrSealedSerializer::class)
sealed interface TextOrSealed {
    data class Clear(
        val text: String,
    ) : TextOrSealed

    data class Sealed(
        val keyId: String,
        val nonce: String,
        val ciphertext: String,
    ) : TextOrSealed

    /** Texto en claro si lo hay; `null` cuando el contenido sigue cifrado (sin clave del par). */
    val clearText: String?
        get() =
            when (this) {
                is Clear -> text
                is Sealed -> null
            }

    companion object {
        fun of(text: String): TextOrSealed = Clear(text)
    }
}

object TextOrSealedSerializer : KSerializer<TextOrSealed> {
    private val BASE64URL_RE = Regex("^[A-Za-z0-9_-]+$")
    private const val KEY_ID_LEN = 22
    private const val NONCE_LEN = 16
    private const val MIN_CIPHERTEXT_LEN = 22

    override val descriptor: SerialDescriptor = JsonElement.serializer().descriptor

    override fun deserialize(decoder: Decoder): TextOrSealed {
        val input = decoder as? JsonDecoder ?: error("TextOrSealed requires a JSON decoder")
        return fromJson(input.decodeJsonElement())
    }

    override fun serialize(
        encoder: Encoder,
        value: TextOrSealed,
    ) {
        val output = encoder as? JsonEncoder ?: error("TextOrSealed requires a JSON encoder")
        output.encodeJsonElement(toJson(value))
    }

    fun fromJson(element: JsonElement): TextOrSealed {
        if (element is JsonPrimitive && element.isString) {
            return TextOrSealed.Clear(element.content)
        }
        val obj = element as? JsonObject
            ?: throw SerializationException("TextOrSealed must be a JSON string or sealed object")
        val version = obj["s"] as? JsonPrimitive
        if (version == null || version.isString || version.content != "1") {
            throw SerializationException("Invalid sealed text version: must be integer 1")
        }
        val kPrim = obj["k"] as? JsonPrimitive
        val nPrim = obj["n"] as? JsonPrimitive
        val cPrim = obj["c"] as? JsonPrimitive
        if (kPrim == null || !kPrim.isString || nPrim == null || !nPrim.isString || cPrim == null || !cPrim.isString) {
            throw SerializationException("Sealed text k, n, and c must be JSON strings")
        }
        val keyId = kPrim.content
        val nonce = nPrim.content
        val ciphertext = cPrim.content
        if (keyId.length != KEY_ID_LEN || !BASE64URL_RE.matches(keyId)) {
            throw SerializationException("Invalid sealed text keyId")
        }
        if (nonce.length != NONCE_LEN || !BASE64URL_RE.matches(nonce)) {
            throw SerializationException("Invalid sealed text nonce")
        }
        if (ciphertext.length < MIN_CIPHERTEXT_LEN || !BASE64URL_RE.matches(ciphertext)) {
            throw SerializationException("Invalid sealed text ciphertext")
        }
        return TextOrSealed.Sealed(keyId, nonce, ciphertext)
    }

    fun toJson(value: TextOrSealed): JsonElement =
        when (value) {
            is TextOrSealed.Clear -> JsonPrimitive(value.text)
            is TextOrSealed.Sealed ->
                buildJsonObject {
                    put("s", JsonPrimitive(1))
                    put("k", JsonPrimitive(value.keyId))
                    put("n", JsonPrimitive(value.nonce))
                    put("c", JsonPrimitive(value.ciphertext))
                }
        }
}
