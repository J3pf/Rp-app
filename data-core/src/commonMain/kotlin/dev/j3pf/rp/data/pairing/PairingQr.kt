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
    private val FINGERPRINT_REGEX = Regex("^[A-Za-z0-9_-]{${EndpointIdentity.KEY_ID_LENGTH}}$")

    fun parse(raw: String): PairingQr? {
        val text = raw.trim()
        if (!text.startsWith(PREFIX, ignoreCase = true)) return null
        val rest = text.substring(PREFIX.length)
        val rawQueryWithFragment =
            when {
                rest.startsWith("?") -> rest.substring(1)
                rest.startsWith("/?") -> rest.substring(2)
                else -> return null
            }
        val rawQuery = rawQueryWithFragment.substringBefore('#')
        val params = parseQuery(rawQuery) ?: return null
        val url = params["u"] ?: params["url"] ?: return null
        val code = params["c"] ?: params["code"] ?: return null
        if (url.isBlank() || code.isBlank()) return null
        if (!isValidHttpUrl(url)) return null

        val kind =
            when (val k = params["k"]?.trim()?.lowercase()) {
                null, "", Session.ENDPOINT_RELAY -> Session.ENDPOINT_RELAY
                Session.ENDPOINT_DIRECT -> Session.ENDPOINT_DIRECT
                else -> return null
            }
        val rawFingerprint = params["f"]
        val fingerprint =
            if (rawFingerprint != null) {
                if (!FINGERPRINT_REGEX.matches(rawFingerprint)) return null
                rawFingerprint
            } else {
                null
            }
        if (kind == Session.ENDPOINT_DIRECT && fingerprint == null) {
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

    private fun isValidHttpUrl(url: String): Boolean {
        if (url.any { it.code <= 0x20 || it.code == 0x7F }) return false
        val afterScheme =
            when {
                url.startsWith("https://", ignoreCase = true) -> url.substring(8)
                url.startsWith("http://", ignoreCase = true) -> url.substring(7)
                else -> return false
            }
        val authorityEnd = afterScheme.indexOfFirst { it == '/' || it == '?' || it == '#' }
        val authority = if (authorityEnd == -1) afterScheme else afterScheme.substring(0, authorityEnd)
        if (authority.isEmpty() || '@' in authority || '\\' in authority) return false

        return if (authority.startsWith('[')) {
            val closeIdx = authority.indexOf(']')
            if (closeIdx <= 1) return false
            val ipv6 = authority.substring(1, closeIdx)
            if (':' !in ipv6 || !ipv6.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }) {
                return false
            }
            val remainder = authority.substring(closeIdx + 1)
            remainder.isEmpty() || (remainder.startsWith(':') && isValidPort(remainder.substring(1)))
        } else {
            if ('[' in authority || ']' in authority) return false
            val colonIdx = authority.indexOf(':')
            val host =
                if (colonIdx == -1) {
                    authority
                } else {
                    if (authority.indexOf(':', colonIdx + 1) != -1) return false
                    if (!isValidPort(authority.substring(colonIdx + 1))) return false
                    authority.substring(0, colonIdx)
                }
            isValidHost(host)
        }
    }

    private fun isValidPort(portText: String): Boolean {
        if (portText.isEmpty() || portText.length > 5 || !portText.all { it in '0'..'9' }) return false
        val port = portText.toIntOrNull() ?: return false
        return port in 1..65535
    }

    private fun isValidHost(host: String): Boolean {
        if (host.isEmpty() || host.startsWith('.') || host.endsWith('.') || ".." in host) return false
        return host.all { ch ->
            ch in 'A'..'Z' ||
                ch in 'a'..'z' ||
                ch in '0'..'9' ||
                ch == '-' ||
                ch == '.' ||
                (ch.code >= 0x80 && !ch.isISOControl() && !ch.isWhitespace())
        }
    }

    private fun parseQuery(query: String): Map<String, String>? {
        if (query.isEmpty()) return emptyMap()
        val out = mutableMapOf<String, String>()
        for (part in query.split('&')) {
            val idx = part.indexOf('=')
            if (idx <= 0) continue
            val key = part.substring(0, idx)
            if (out.containsKey(key)) continue
            val decoded = percentDecode(part.substring(idx + 1)) ?: return null
            out[key] = decoded
        }
        return out
    }

    private fun percentDecode(value: String): String? {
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
        return runCatching { bytes.toByteArray().decodeToString(throwOnInvalidSequence = true) }.getOrNull()
    }
}
