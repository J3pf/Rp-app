package dev.j3pf.rp.protocol

import kotlinx.serialization.json.JsonObject
import kotlin.concurrent.Volatile

/**
 * Gancho de contenido sellado (PROTOCOLO-V2 §4).
 *
 * `:protocol` no conoce claves ni debe conocerlas: quien tiene el par E2E registra aquí su resolutor y, a
 * partir de ese momento, `Envelope.parse` entrega los cuerpos con los campos descifrados. Sin resolutor
 * registrado todo funciona como v1 y los campos sellados se quedan como vengan.
 */
object ContentCodec {
    /** Devuelve el cuerpo con los campos de contenido en claro cuando puede abrirlos. */
    @Volatile
    var unseal: ((type: String, body: JsonObject, id: String?) -> JsonObject)? = null

    fun resolve(
        type: String,
        body: JsonObject,
        id: String? = null,
    ): JsonObject = unseal?.invoke(type, body, id) ?: body
}
