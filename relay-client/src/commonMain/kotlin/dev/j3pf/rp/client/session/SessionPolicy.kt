package dev.j3pf.rp.client.session

import dev.j3pf.rp.data.net.ApiResult
import dev.j3pf.rp.data.repo.PairResult
import dev.j3pf.rp.data.secure.Session
import dev.j3pf.rp.protocol.HealthResponse
import dev.j3pf.rp.protocol.OkResponse
import dev.j3pf.rp.protocol.PairDeviceResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class PushRegistrationResult {
    OK,
    RETRYABLE_FAILURE,
    PERMANENT_FAILURE,
}

/** Pairing handshake and session transitions; URL parsing and native side effects stay injected. */
class SessionPolicy(
    private val normalizeUrl: (String) -> String?,
    private val healthz: suspend (String) -> ApiResult<HealthResponse>,
    private val pairDevice: suspend (String, String, String, String?) -> ApiResult<PairDeviceResponse>,
    private val putPush: suspend (String?, Boolean, String?, String?, String?) -> ApiResult<OkResponse>,
    private val revokeDevice: suspend (String) -> ApiResult<OkResponse>,
    private val platform: SessionPlatform,
    private val pairDeviceWithPubkey: (suspend (String, String, String, String?, String?) -> ApiResult<PairDeviceResponse>)? = null,
) {
    /**
     * Empareja el dispositivo. Con `endpointKind = direct` la huella del QR es obligatoria: sin ella no
     * hay contra qué fijar la clave de la máquina, así que el emparejamiento se rechaza (PROTOCOLO-V2 §9).
     */
    suspend fun pair(
        rawUrl: String,
        rawCode: String,
        endpointKind: String = Session.ENDPOINT_RELAY,
        fingerprint: String? = null,
    ): PairResult {
        if (endpointKind != Session.ENDPOINT_RELAY && endpointKind != Session.ENDPOINT_DIRECT) {
            return PairResult.Failure("Tipo de endpoint no válido")
        }
        val pinned = fingerprint?.trim()?.takeIf { it.isNotEmpty() }
        val invalidFingerprint =
            (endpointKind == Session.ENDPOINT_DIRECT && pinned == null) ||
                (pinned != null && !FINGERPRINT_RE.matches(pinned))
        if (invalidFingerprint) {
            return PairResult.Failure("La huella del endpoint no es válida: vuelve a escanear el QR desde /rp serve")
        }
        val url = normalizeUrl(rawUrl) ?: return PairResult.Failure("URL del relay no válida (debe ser https://…)")
        val code =
            rawCode
                .trim()
                .uppercase()
                .replace(" ", "")
                .replace("-", "")
        if (code.length < 6) return PairResult.Failure("El código es demasiado corto")

        when (val h = healthz(url)) {
            is ApiResult.Ok -> if (!h.value.ok) return PairResult.Failure("El relay no está listo")
            is ApiResult.Http -> return PairResult.Failure("El relay respondió HTTP ${h.code}")
            is ApiResult.Network -> return PairResult.Failure("No se pudo conectar con el relay: ${h.error.message}")
        }

        val isDirect = endpointKind == Session.ENDPOINT_DIRECT
        val fcm = if (isDirect) null else platform.currentToken()
        val pubkey = platform.devicePubkey()
        val paired =
            when (
                val res =
                    pairDeviceWithPubkey?.invoke(url, code, platform.deviceName(), fcm, pubkey)
                        ?: pairDevice(url, code, platform.deviceName(), fcm)
            ) {
                is ApiResult.Ok -> res.value
                is ApiResult.Http -> return PairResult.Failure(
                    when (res.code) {
                        400, 404 -> "Código incorrecto o caducado"
                        429 -> "Demasiados intentos. Espera un minuto"
                        else -> "El relay rechazó el emparejamiento (HTTP ${res.code})"
                    },
                )
                is ApiResult.Network -> return PairResult.Failure("Error de red: ${res.error.message}")
            }

        val previous = platform.currentSession()
        if (previous != null) {
            revokeBestEffort(previous.deviceId)
            platform.clearLocalSession()
        }
        val nextSession =
            Session(
                relayId = platform.newRelayId(),
                relayUrl = url,
                relayName = paired.relayName.ifEmpty { url.removePrefix("https://") },
                deviceId = paired.deviceId,
                deviceToken = paired.deviceToken,
                pushKey = paired.pushKey,
                endpointKind = endpointKind,
                fingerprint = pinned,
            )
        platform.onSessionPaired()
        platform.saveSession(nextSession)
        val direct = platform.directPush()
        val pushFcm =
            if (isDirect) {
                null
            } else if (fcm == null && previous?.isDirect == true) {
                platform.currentToken()
            } else {
                fcm
            }
        updatePush(pushFcm, direct)
        if (direct) platform.startDirectPush()
        platform.startConnection()
        return PairResult.Success
    }

    suspend fun applyPushChannels(direct: Boolean) {
        platform.setDirectPush(direct)
        val fcm = if (platform.currentSession()?.isDirect == true) null else platform.currentToken()
        updatePush(fcm, direct)
        if (direct) platform.startDirectPush() else platform.stopDirectPush()
    }

    suspend fun registerFcmTokenResult(token: String?): PushRegistrationResult {
        val current = platform.currentSession() ?: return PushRegistrationResult.OK
        if (current.isDirect) return PushRegistrationResult.OK
        return classifyPushRegistration(updatePush(token, platform.directPush()))
    }

    suspend fun registerFcmToken(token: String?): Boolean =
        registerFcmTokenResult(token) == PushRegistrationResult.OK

    suspend fun registerApnsTokenResult(
        token: String?,
        environment: String?,
    ): PushRegistrationResult {
        val validEnvironment = validApnsEnvironment(environment)
        val current = platform.currentSession() ?: return PushRegistrationResult.OK
        if (platform.pushPlatform() != SessionPushPlatform.IOS) return PushRegistrationResult.PERMANENT_FAILURE
        if (environment != null && validEnvironment == null) return PushRegistrationResult.PERMANENT_FAILURE
        if (token != null && token.isNotEmpty() && !APNS_HEX_TOKEN_RE.matches(token)) {
            return PushRegistrationResult.PERMANENT_FAILURE
        }
        val effectiveEnvironment = if (token == "") null else validEnvironment
        val fcm = if (current.isDirect) null else platform.currentToken()
        return classifyPushRegistration(
            putPush(
                fcm,
                platform.directPush(),
                SessionPushPlatform.IOS.wireValue,
                token,
                effectiveEnvironment,
            ),
        )
    }

    suspend fun registerApnsToken(
        token: String?,
        environment: String?,
    ): Boolean = registerApnsTokenResult(token, environment) == PushRegistrationResult.OK

    private fun classifyPushRegistration(result: ApiResult<OkResponse>): PushRegistrationResult =
        when (result) {
            is ApiResult.Ok -> PushRegistrationResult.OK
            is ApiResult.Http -> {
                if (result.code in 400..499 && result.code != 429) {
                    PushRegistrationResult.PERMANENT_FAILURE
                } else {
                    PushRegistrationResult.RETRYABLE_FAILURE
                }
            }
            is ApiResult.Network -> PushRegistrationResult.RETRYABLE_FAILURE
        }

    private suspend fun updatePush(
        fcmToken: String?,
        direct: Boolean,
    ): ApiResult<OkResponse> =
        when (platform.pushPlatform()) {
            SessionPushPlatform.ANDROID -> putPush(fcmToken, direct, null, null, null)
            SessionPushPlatform.IOS -> {
                val environment = platform.apnsEnvironment()
                val validEnvironment = validApnsEnvironment(environment)
                if (environment != null && validEnvironment == null) {
                    ApiResult.Http(400, "Invalid APNs environment")
                } else {
                    val apnsToken = platform.currentApnsToken()
                    val effectiveEnvironment = if (apnsToken == "") null else validEnvironment
                    putPush(
                        fcmToken,
                        direct,
                        SessionPushPlatform.IOS.wireValue,
                        apnsToken,
                        effectiveEnvironment,
                    )
                }
            }
        }

    suspend fun logout() {
        val s = platform.currentSession()
        if (s != null) {
            revokeBestEffort(s.deviceId)
        }
        try {
            platform.stopDirectPush()
            platform.clearLocalSession()
        } finally {
            withContext(NonCancellable) {
                try {
                    platform.clearCredentialsAndSettings()
                } finally {
                    platform.onSessionCleared()
                }
            }
        }
    }

    private suspend fun revokeBestEffort(deviceId: String) {
        try {
            withTimeoutOrNull(REVOKE_TIMEOUT_MS) {
                revokeDevice(deviceId)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Best-effort revocation: continue cleanup if the previous endpoint is unreachable.
        }
    }

    companion object {
        const val DIRECT_FINGERPRINT_LENGTH = 22
        const val REVOKE_TIMEOUT_MS = 3_000L
        private val FINGERPRINT_RE = Regex("^[A-Za-z0-9_-]{22}$")
        private val APNS_HEX_TOKEN_RE = Regex("^([0-9a-f]{2})+$")
    }
}

internal fun validApnsEnvironment(environment: String?): String? =
    when (environment) {
        null, "sandbox", "production" -> environment
        else -> null
    }
