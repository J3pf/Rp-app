package dev.j3pf.rp.data.pairing

import dev.j3pf.rp.data.crypto.EndpointIdentity
import dev.j3pf.rp.data.secure.Session

/**
 * Contenido de un QR de emparejamiento (PROTOCOLO-V2 §9):
 * `rp://pair?u=<url>&c=<código>[&k=relay|direct][&f=<huella>][&n=<nombre>]`.
 *
 * `endpointKind` distingue un relay propio de un endpoint directo; `fingerprint` es la huella de la
 * clave de máquina que se fija antes de enviar nada. `name` es sólo una etiqueta de presentación: nunca
 * autoriza nada.
 */
data class PairingQr(
    val url: String,
    val code: String,
    val endpointKind: String = Session.ENDPOINT_RELAY,
    val fingerprint: String? = null,
    val name: String? = null,
) {
    val isDirect: Boolean get() = endpointKind == Session.ENDPOINT_DIRECT
}

/**
 * Parser del QR de emparejamiento, en común para Android e iOS.
 *
 * Un QR v1 (`?u=&c=`) sigue siendo válido y se lee como relay. Un `k` desconocido **no** se degrada a
 * relay: se rechaza, porque adivinar el tipo de endpoint es exactamente lo que el QR evita. Un `k=direct`
 * sin huella válida tampoco se acepta.
 */
object PairingQrParser {
    private const val PREFIX = "rp://pair"

    fun parse(raw: String): PairingQr? {
        val text = raw.trim()
        if (!text.startsWith(PREFIX, ignoreCase = true)) return null
        val params = parseQuery(text.substringAfter('?', ""))
        val url = params["u"] ?: params["url"] ?: return null
        val code = params["c"] ?: params["code"] ?: return null
        if (url.isBlank() || code.isBlank()) return null

        val kind =
            when (val k = params["k"]?.trim()?.lowercase()) {
                null, "", Session.ENDPOINT_RELAY -> Session.ENDPOINT_RELAY
                Session.ENDPOINT_DIRECT -> Session.ENDPOINT_DIRECT
                else -> return null
            }
        val hasFingerprintParam = params.containsKey("f")
        val fingerprint = params["f"]?.trim()?.takeIf { it.isNotEmpty() }
        if (kind == Session.ENDPOINT_DIRECT &&
            ((hasFingerprintParam && fingerprint == null) || (fingerprint != null && fingerprint.length != EndpointIdentity.KEY_ID_LENGTH))
        ) {
            return null
        }
        return PairingQr(
            url = url,
            code = code,
            endpointKind = kind,
            fingerprint = fingerprint,
            name = params["n"]?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isEmpty()) return emptyMap()
        val out = mutableMapOf<String, String>()
        for (part in query.split('&')) {
            val idx = part.indexOf('=')
            if (idx <= 0) continue
            val key = part.substring(0, idx)
            if (out.containsKey(key)) continue
            out[key] = percentDecode(part.substring(idx + 1))
        }
        return out
    }

    private fun percentDecode(value: String): String {
        if (!value.contains('%')) return value.replace("+", " ")
        val bytes = ArrayList<Byte>(value.length)
        var i = 0
        while (i < value.length) {
            val ch = value[i]
            if (ch == '%' && i + 2 < value.length) {
                val hex = value.substring(i + 1, i + 3).toIntOrNull(16)
                if (hex != null) {
                    bytes.add(hex.toByte())
                    i += 3
                    continue
                }
            }
            if (ch == '+') {
                bytes.add(' '.code.toByte())
                i += 1
            } else if (ch.isHighSurrogate() && i + 1 < value.length && value[i + 1].isLowSurrogate()) {
                for (b in value.substring(i, i + 2).encodeToByteArray()) {
                    bytes.add(b)
                }
                i += 2
            } else {
                for (b in ch.toString().encodeToByteArray()) {
                    bytes.add(b)
                }
                i += 1
            }
        }
        return bytes.toByteArray().decodeToString()
    }
}
