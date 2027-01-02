package dev.j3pf.rp.data.secure

/**
 * Sesión emparejada con un endpoint. `relayId` permite varios endpoints en fase 4 sin migrar la base de datos.
 *
 * `endpointKind` distingue un relay propio de un endpoint directo (el relay embebido del plugin detrás de
 * un túnel). `fingerprint` es la huella de la clave de máquina fijada al escanear el QR (PROTOCOLO-V2 §7):
 * con `direct` es obligatoria y una discrepancia invalida el emparejamiento; con `relay` es TOFU y sólo
 * avisa cuando la clave cambia.
 */
data class Session(
    val relayId: String,
    val relayUrl: String,
    val relayName: String,
    val deviceId: String,
    val deviceToken: String,
    /** Clave AES‑256 (base64) para descifrar los pushes de FCM. */
    val pushKey: String,
    val endpointKind: String = ENDPOINT_RELAY,
    val fingerprint: String? = null,
) {
    val wsBase: String
        get() =
            relayUrl
                .trimEnd('/')
                .replaceFirst("https://", "wss://")
                .replaceFirst("http://", "ws://")

    val isDirect: Boolean get() = endpointKind == ENDPOINT_DIRECT

    /** True whenever outbound/inbound payloads MUST be fail-closed E2E sealed (Direct Mode or pinned fingerprint). */
    val requiresStrictE2e: Boolean get() = isDirect || !fingerprint.isNullOrBlank()

    override fun toString(): String =
        "Session(relayId=$relayId, relayUrl=$relayUrl, relayName=$relayName, deviceId=$deviceId, deviceToken=***, pushKey=***, endpointKind=$endpointKind, fingerprint=$fingerprint)"

    companion object {
        const val ENDPOINT_RELAY = "relay"
        const val ENDPOINT_DIRECT = "direct"
    }
}
