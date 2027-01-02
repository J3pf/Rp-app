package dev.j3pf.rp.data.repo

import android.content.Context
import android.os.Build
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.j3pf.rp.BuildConfig
import dev.j3pf.rp.client.session.PushRegistrationResult
import dev.j3pf.rp.client.session.SessionPlatform
import dev.j3pf.rp.client.session.SessionPolicy
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.data.crypto.loadOrCreateDeviceIdentity
import dev.j3pf.rp.data.db.DedupDao
import dev.j3pf.rp.data.db.InMemoryAgentSeenStore
import dev.j3pf.rp.data.db.InMemoryChatQueueStore
import dev.j3pf.rp.data.db.InMemoryDraftStore
import dev.j3pf.rp.data.db.InMemoryHeldDraftStore
import dev.j3pf.rp.data.net.RelayApi
import dev.j3pf.rp.data.net.RelayConnection
import dev.j3pf.rp.data.net.isRfc1918PrivateIpv4
import dev.j3pf.rp.data.pairing.PairingQr
import dev.j3pf.rp.data.pairing.PairingQrParser
import dev.j3pf.rp.data.ports.AgentSeenStore
import dev.j3pf.rp.data.ports.BiometricAuthResult
import dev.j3pf.rp.data.ports.BiometricAuthorizer
import dev.j3pf.rp.data.ports.ChatQueueStore
import dev.j3pf.rp.data.ports.DraftStore
import dev.j3pf.rp.data.ports.HeldDraftStore
import dev.j3pf.rp.data.secure.SecretStore
import dev.j3pf.rp.data.secure.Session
import dev.j3pf.rp.protocol.PushCrypto
import dev.j3pf.rp.push.DirectPushService
import dev.j3pf.rp.push.NotificationChannels
import dev.j3pf.rp.push.PushTokenProvider
import dev.j3pf.rp.ui.chat.ChatViewModel
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** Emparejamiento (PLAN-APP §6), registro de canales de push y cierre de sesión. */
@Singleton
class SessionRepository
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val api: RelayApi,
        private val secrets: SecretStore,
        private val settings: SettingsRepository,
        private val connection: RelayConnection,
        private val machines: MachinesRepository,
        private val agents: AgentsRepository,
        private val chat: ChatRepository,
        private val prompts: PromptsRepository,
        private val hosts: HostRepository,
        private val mesh: MeshRepository,
        private val dedup: DedupDao,
        private val tokens: PushTokenProvider,
        private val channels: NotificationChannels,
        private val draftStore: DraftStore,
        private val heldDraftStore: HeldDraftStore,
        private val agentSeenStore: AgentSeenStore,
        private val chatQueueStore: ChatQueueStore,
        private val biometricAuthorizer: BiometricAuthorizer,
    ) {
        internal constructor(
            context: Context,
            api: RelayApi,
            secrets: SecretStore,
            settings: SettingsRepository,
            connection: RelayConnection,
            machines: MachinesRepository,
            agents: AgentsRepository,
            chat: ChatRepository,
            prompts: PromptsRepository,
            hosts: HostRepository,
            mesh: MeshRepository,
            dedup: DedupDao,
            tokens: PushTokenProvider,
            channels: NotificationChannels,
            biometricAuthorizer: BiometricAuthorizer = NoOpBiometricAuthorizer,
        ) : this(
            context = context,
            api = api,
            secrets = secrets,
            settings = settings,
            connection = connection,
            machines = machines,
            agents = agents,
            chat = chat,
            prompts = prompts,
            hosts = hosts,
            mesh = mesh,
            dedup = dedup,
            tokens = tokens,
            channels = channels,
            draftStore = InMemoryDraftStore(),
            heldDraftStore = InMemoryHeldDraftStore(),
            agentSeenStore = InMemoryAgentSeenStore(),
            chatQueueStore = InMemoryChatQueueStore(),
            biometricAuthorizer = biometricAuthorizer,
        )
        private val shared =
            SessionPolicy(
                normalizeUrl = ::normalizeUrl,
                healthz = api::healthz,
                pairDevice = { url, code, name, fcm -> api.pairDevice(url, code, name, fcm) },
                pairDeviceWithPubkey = api::pairDevice,
                putPush = api::putPush,
                revokeDevice = api::revokeDevice,
                platform =
                    object : SessionPlatform {
                        override fun currentSession(): Session? = secrets.current()

                        override fun newRelayId(): String = secrets.newRelayId()

                        override fun saveSession(session: Session) = secrets.save(session)

                        override suspend fun clearLocalSession() {
                            connection.stop()
                            WorkManager.getInstance(context).cancelAllWork()
                            clearLocalSessionData()
                            channels.removeAll()
                        }

                        override suspend fun clearCredentialsAndSettings() {
                            secrets.clear()
                            settings.wipe()
                        }

                        override suspend fun currentToken(): String? = tokens.currentToken()

                        override fun deviceName(): String = Build.MODEL ?: "Android"

                        override fun devicePubkey(): String? = loadOrCreateDeviceIdentity(secrets)?.pubkeyBase64Url

                        override fun onSessionPaired() {
                            E2eContentHub.reset()
                            secrets.clearMachinePubkeys()
                            secrets.clearMachinePins()
                            E2eContentHub.install(
                                store = secrets,
                                machineKeyCache = secrets,
                                machinePinStore = secrets,
                            ) { secrets.current()?.fingerprint }
                        }

                        override fun onSessionCleared() {
                            secrets.clearMachinePubkeys()
                            secrets.clearMachinePins()
                            E2eContentHub.reset()
                            PushCrypto.clearCachedKey()
                            biometricAuthorizer.invalidate()
                            ChatViewModel.clearAllTermUnlocks()
                        }

                        override suspend fun directPush(): Boolean = settings.current().directPush

                        override suspend fun setDirectPush(direct: Boolean) {
                            settings.setDirectPush(direct)
                        }

                        override fun startDirectPush() = DirectPushService.start(context)

                        override fun stopDirectPush() = DirectPushService.stop(context)

                        override fun startConnection() = connection.start()
                    },
            )

        /** Health-before-pair handshake; native storage is replaced only after successful pairing. */
        suspend fun pair(
            rawUrl: String,
            rawCode: String,
            endpointKind: String = Session.ENDPOINT_RELAY,
            fingerprint: String? = null,
        ): PairResult = shared.pair(rawUrl, rawCode, endpointKind, fingerprint)

        /** Aplica el interruptor de canal directo/FCM en el relay y arranca/detiene el servicio. */
        suspend fun applyPushChannels(direct: Boolean) = shared.applyPushChannels(direct)

        /** `onNewToken` de FCM → `PUT /v1/devices/me/push`. */
        suspend fun registerFcmToken(token: String?): Boolean = shared.registerFcmToken(token)

        /** `onNewToken` de FCM con distinción entre fallo permanente y reintentable. */
        suspend fun registerFcmTokenResult(token: String?): PushRegistrationResult = shared.registerFcmTokenResult(token)

        /** Cerrar sesión: revoca (best-effort) el dispositivo, borra credenciales, base de datos y canales. */
        suspend fun logout() = shared.logout()

        private suspend fun clearLocalSessionData() {
            machines.clear()
            agents.clear()
            chat.clear()
            prompts.clear()
            hosts.clear()
            mesh.clear()
            dedup.clear()
            draftStore.clearAll()
            heldDraftStore.clearAll()
            agentSeenStore.clearAll()
            chatQueueStore.clearAll()
            ChatViewModel.clearDrafts()
            AttachmentsRepository.clearCache(context)
        }

        companion object {
            /** Accepts `rp://pair?u=…&c=…` or URL with/without scheme; enforces HTTPS except loopback/RFC1918 LAN in debug. */
            fun normalizeUrl(
                raw: String,
                allowCleartextLocalhost: Boolean = BuildConfig.DEBUG,
            ): String? {
                var u = raw.trim().trimEnd('/')
                if (u.isEmpty()) return null
                if (!u.contains("://")) u = "https://$u"
                val parsed = u.toHttpUrlOrNull() ?: return null
                if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty() || parsed.query != null || parsed.fragment != null) {
                    return null
                }
                val host = parsed.host.lowercase()
                if (host.isBlank() || host.startsWith(".") || host.endsWith(".")) return null
                val ok =
                    when (parsed.scheme.lowercase()) {
                        "https" -> true
                        "http" ->
                            allowCleartextLocalhost &&
                                (host == "localhost" || host == "10.0.2.2" || host == "127.0.0.1" || isRfc1918PrivateIpv4(host))
                        else -> false
                    }
                return if (ok) parsed.toString().trimEnd('/') else null
            }

            /** Extrae (url, code) de un `rp://pair?u=…&c=…`. Se mantiene para los llamantes v1. */
            fun parsePairingUri(text: String): Pair<String, String>? {
                val qr = parsePairingQr(text) ?: return null
                return qr.url to qr.code
            }

            /** QR v2 (PROTOCOLO-V2 §9): delega en el parser compartido con iOS. */
            fun parsePairingQr(text: String): PairingQr? = PairingQrParser.parse(text)

            private object NoOpBiometricAuthorizer : BiometricAuthorizer {
                override suspend fun authenticate(reason: String): BiometricAuthResult = BiometricAuthResult.UNAVAILABLE
            }
        }
    }
