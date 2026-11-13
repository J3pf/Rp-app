package dev.j3pf.rp.protocol

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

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
        val primitive = element as? JsonPrimitive
        if (primitive != null && primitive.isString) return TextOrSealed.Clear(primitive.content)
        val obj = element as? JsonObject ?: return TextOrSealed.Clear("")
        val keyId = (obj["k"] as? JsonPrimitive)?.contentOrNull
        val nonce = (obj["n"] as? JsonPrimitive)?.contentOrNull
        val ciphertext = (obj["c"] as? JsonPrimitive)?.contentOrNull
        if (keyId == null || nonce == null || ciphertext == null) return TextOrSealed.Clear("")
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
