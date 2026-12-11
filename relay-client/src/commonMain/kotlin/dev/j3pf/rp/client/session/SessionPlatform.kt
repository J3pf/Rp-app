package dev.j3pf.rp.client.session

import dev.j3pf.rp.data.secure.Session

/** Platform owning the push token used by the relay. */
enum class SessionPushPlatform(
    val wireValue: String,
) {
    ANDROID("android"),
    IOS("ios"),
}

/** Native session storage, settings, and push/connection lifecycle operations. */
interface SessionPlatform {
    fun currentSession(): Session?

    fun newRelayId(): String

    fun saveSession(session: Session)

    /** Stop connection, cancel work, clear caches with old credentials, then remove channels. */
    suspend fun clearLocalSession()

    /** Clear native encrypted credentials, then wipe settings. */
    suspend fun clearCredentialsAndSettings()

    suspend fun currentToken(): String?

    /** Null keeps the relay's APNs token; an empty string explicitly clears token and environment (Apple tokens are per-environment). */
    suspend fun currentApnsToken(): String? = null

    /** Valid only with a non-null, non-empty token; "sandbox"|"production". Null keeps the stored environment. */
    fun apnsEnvironment(): String? = null

    /** Existing platforms default to Android to preserve their current registration behavior. */
    fun pushPlatform(): SessionPushPlatform = SessionPushPlatform.ANDROID

    fun deviceName(): String

    /** Device P-256 public key (SPKI base64url) to register during pairing, or null if unavailable. */
    fun devicePubkey(): String? = null

    /** Called immediately before [saveSession] publishes a newly paired session so E2E state resets/reinstalls before sockets reconnect. */
    fun onSessionPaired() {}

    /** Called during logout after credentials are cleared so in-memory E2E state is reset. */
    fun onSessionCleared() {}

    suspend fun directPush(): Boolean

    suspend fun setDirectPush(direct: Boolean)

    fun startDirectPush()

    fun stopDirectPush()

    fun startConnection()
}
