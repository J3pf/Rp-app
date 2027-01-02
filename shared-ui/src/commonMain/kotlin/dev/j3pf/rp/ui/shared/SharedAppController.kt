package dev.j3pf.rp.ui.shared

import dev.j3pf.rp.chat.ChatReducer
import dev.j3pf.rp.chat.ChatState
import dev.j3pf.rp.client.chat.ChatDeliveryPolicy
import dev.j3pf.rp.client.chat.ChatPlatform
import dev.j3pf.rp.client.chat.ChatSession
import dev.j3pf.rp.client.chat.ChatSessionRegistry
import dev.j3pf.rp.client.chat.ChatSocketConnection
import dev.j3pf.rp.client.chat.OutboxItem
import dev.j3pf.rp.client.chat.TextSealResult
import dev.j3pf.rp.client.http.RelayCredentials
import dev.j3pf.rp.client.http.RelayHttpClient
import dev.j3pf.rp.client.http.RelayHttpRequest
import dev.j3pf.rp.client.http.RelayHttpResponse
import dev.j3pf.rp.client.http.RelayHttpTransport
import dev.j3pf.rp.client.session.SessionPlatform
import dev.j3pf.rp.client.session.SessionPolicy
import dev.j3pf.rp.client.session.SessionPushPlatform
import dev.j3pf.rp.client.ws.ReconnectingSocketPolicy
import dev.j3pf.rp.client.ws.RelayLock
import dev.j3pf.rp.client.ws.RelayMessageBus
import dev.j3pf.rp.client.ws.RelaySocketDriver
import dev.j3pf.rp.client.ws.RelaySocketListener
import dev.j3pf.rp.client.ws.RelayWsClient
import dev.j3pf.rp.data.chat.HeldDraftNotices
import dev.j3pf.rp.data.chat.HeldDraftReconciler
import dev.j3pf.rp.data.crypto.DeviceKeyStore
import dev.j3pf.rp.data.crypto.E2eContentHub
import dev.j3pf.rp.data.crypto.MachineKeyCache
import dev.j3pf.rp.data.crypto.MachinePinStore
import dev.j3pf.rp.data.crypto.PromptAnswerSealResult
import dev.j3pf.rp.data.crypto.SealResult
import dev.j3pf.rp.data.crypto.loadOrCreateDeviceIdentity
import dev.j3pf.rp.data.crypto.userMessage
import dev.j3pf.rp.data.db.InMemoryAgentSeenStore
import dev.j3pf.rp.data.db.InMemoryChatQueueStore
import dev.j3pf.rp.data.db.InMemoryDraftStore
import dev.j3pf.rp.data.db.InMemoryHeldDraftStore
import dev.j3pf.rp.data.net.AnswerOutcome
import dev.j3pf.rp.data.net.ApiResult
import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.data.net.DirectTunnelHint
import dev.j3pf.rp.data.net.WsReply
import dev.j3pf.rp.data.net.isRfc1918PrivateIpv4
import dev.j3pf.rp.data.pairing.PairingQr
import dev.j3pf.rp.data.pairing.PairingQrParser
import dev.j3pf.rp.data.ports.AgentSeenRecord
import dev.j3pf.rp.data.ports.AgentSeenStore
import dev.j3pf.rp.data.ports.BiometricAuthResult
import dev.j3pf.rp.data.ports.BiometricAuthorizer
import dev.j3pf.rp.data.ports.ChatQueueStore
import dev.j3pf.rp.data.ports.DraftStore
import dev.j3pf.rp.data.ports.HeldDraftStore
import dev.j3pf.rp.data.ports.SecretStore
import dev.j3pf.rp.data.ports.SettingsStore
import dev.j3pf.rp.data.repo.AppSettings
import dev.j3pf.rp.data.repo.NotifyCategory
import dev.j3pf.rp.data.repo.PairResult
import dev.j3pf.rp.data.repo.SendResult
import dev.j3pf.rp.data.secure.EncryptedKeyValueSecretStore
import dev.j3pf.rp.data.secure.InMemorySecretKeyValueBacking
import dev.j3pf.rp.data.secure.Session
import dev.j3pf.rp.protocol.AgentArchivedList
import dev.j3pf.rp.protocol.AgentArchivedRequest
import dev.j3pf.rp.protocol.AgentControlRequest
import dev.j3pf.rp.protocol.AgentControlResult
import dev.j3pf.rp.protocol.AgentEvent
import dev.j3pf.rp.protocol.AgentHistory
import dev.j3pf.rp.protocol.AgentRef
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.AgentsUpdate
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.AppHello
import dev.j3pf.rp.protocol.AppInfo
import dev.j3pf.rp.protocol.AppWelcome
import dev.j3pf.rp.protocol.ArchivedAgentSummary
import dev.j3pf.rp.protocol.AttachmentRef
import dev.j3pf.rp.protocol.ContentCodec
import dev.j3pf.rp.protocol.Danger
import dev.j3pf.rp.protocol.Delivery
import dev.j3pf.rp.protocol.DeliveryMethod
import dev.j3pf.rp.protocol.DeviceInfo
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.ErrorCodes
import dev.j3pf.rp.protocol.GentleProfileDraft
import dev.j3pf.rp.protocol.HerdrLayout
import dev.j3pf.rp.protocol.HerdrTarget
import dev.j3pf.rp.protocol.HostAgyArtifactsRequest
import dev.j3pf.rp.protocol.HostAgyArtifactsResult
import dev.j3pf.rp.protocol.HostAgyCatalogRequest
import dev.j3pf.rp.protocol.HostAgyCatalogResult
import dev.j3pf.rp.protocol.HostDirs
import dev.j3pf.rp.protocol.HostFileEntry
import dev.j3pf.rp.protocol.HostFileExport
import dev.j3pf.rp.protocol.HostFileExportResult
import dev.j3pf.rp.protocol.HostFileRead
import dev.j3pf.rp.protocol.HostFileReadResult
import dev.j3pf.rp.protocol.HostFilesList
import dev.j3pf.rp.protocol.HostFilesListResult
import dev.j3pf.rp.protocol.HostGentleBotsRequest
import dev.j3pf.rp.protocol.HostGentleBotsResult
import dev.j3pf.rp.protocol.HostGentleSessionsRequest
import dev.j3pf.rp.protocol.HostGentleSessionsResult
import dev.j3pf.rp.protocol.HostGitDiff
import dev.j3pf.rp.protocol.HostGitDiffResult
import dev.j3pf.rp.protocol.HostGitDiscard
import dev.j3pf.rp.protocol.HostInfo
import dev.j3pf.rp.protocol.HostListDirs
import dev.j3pf.rp.protocol.HostMachineRef
import dev.j3pf.rp.protocol.HostMemoryQuery
import dev.j3pf.rp.protocol.HostMemoryResult
import dev.j3pf.rp.protocol.HostPreviewOpen
import dev.j3pf.rp.protocol.HostPreviewOpened
import dev.j3pf.rp.protocol.HostSpawn
import dev.j3pf.rp.protocol.HostTermInput
import dev.j3pf.rp.protocol.HostTermInputResult
import dev.j3pf.rp.protocol.HostTermSnapshot
import dev.j3pf.rp.protocol.HostTermSnapshotResult
import dev.j3pf.rp.protocol.HostWorktreeRemove
import dev.j3pf.rp.protocol.HostWorktreeRemoveResult
import dev.j3pf.rp.protocol.HostWorktreeSpec
import dev.j3pf.rp.protocol.HostsUpdate
import dev.j3pf.rp.protocol.MachinePatch
import dev.j3pf.rp.protocol.MachinePrefs
import dev.j3pf.rp.protocol.MachineSummary
import dev.j3pf.rp.protocol.MachinesUpdate
import dev.j3pf.rp.protocol.MeshComm
import dev.j3pf.rp.protocol.MeshCommEvent
import dev.j3pf.rp.protocol.MeshNode
import dev.j3pf.rp.protocol.MeshSnapshot
import dev.j3pf.rp.protocol.MeshSubscribe
import dev.j3pf.rp.protocol.MeshUnsubscribe
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.PromptAnswerRequest
import dev.j3pf.rp.protocol.PromptAnswerResult
import dev.j3pf.rp.protocol.PromptCategory
import dev.j3pf.rp.protocol.PromptResolved
import dev.j3pf.rp.protocol.QuietHours
import dev.j3pf.rp.protocol.ResolvedBy
import dev.j3pf.rp.protocol.RpJson
import dev.j3pf.rp.protocol.Ulid
import dev.j3pf.rp.protocol.UserMessage
import dev.j3pf.rp.protocol.isManagedWorktreePath
import dev.j3pf.rp.protocol.normalized
import dev.j3pf.rp.protocol.resolvePreviewUrl
import dev.j3pf.rp.ui.agents.AgentsUiState
import dev.j3pf.rp.ui.agents.MachineGroup
import dev.j3pf.rp.ui.agents.computeDoneUnseenAgentIds
import dev.j3pf.rp.ui.agents.deferPromptId
import dev.j3pf.rp.ui.agents.extractFailedAgents
import dev.j3pf.rp.ui.agents.indexOpenPromptsByAgent
import dev.j3pf.rp.ui.agents.orderTriagePrompts
import dev.j3pf.rp.ui.agents.sortAgentsWithinGroup
import dev.j3pf.rp.ui.chat.DeliveryChoice
import dev.j3pf.rp.ui.chat.MessageQueueHelper
import dev.j3pf.rp.ui.chat.ParkedProfileDraft
import dev.j3pf.rp.ui.chat.ParsedProfileConfig
import dev.j3pf.rp.ui.chat.ProfileDraftParking
import dev.j3pf.rp.ui.mesh.LiveCommBubble
import dev.j3pf.rp.ui.mesh.MeshConversationDetail
import dev.j3pf.rp.ui.mesh.MeshGroupChip
import dev.j3pf.rp.ui.mesh.MeshMachineChip
import dev.j3pf.rp.ui.mesh.MeshNodeDetail
import dev.j3pf.rp.ui.mesh.MeshNodeDetailTarget
import dev.j3pf.rp.ui.mesh.MeshUiState
import dev.j3pf.rp.ui.mesh.formatMeshDisplayName
import dev.j3pf.rp.ui.mesh.isIdLooking
import dev.j3pf.rp.ui.mesh.layout.MeshLayoutEngine
import dev.j3pf.rp.ui.mesh.layout.MeshTopologyFingerprint
import dev.j3pf.rp.ui.mesh.resolveMeshNodeDetailTarget
import dev.j3pf.rp.ui.nav.AboutRoute
import dev.j3pf.rp.ui.nav.AddMachineRoute
import dev.j3pf.rp.ui.nav.AgentsRoute
import dev.j3pf.rp.ui.nav.AppTab
import dev.j3pf.rp.ui.nav.ArchivedAgentsRoute
import dev.j3pf.rp.ui.nav.BatteryRoute
import dev.j3pf.rp.ui.nav.ChatRoute
import dev.j3pf.rp.ui.nav.DevicesRoute
import dev.j3pf.rp.ui.nav.MachinesRoute
import dev.j3pf.rp.ui.nav.MeshRoute
import dev.j3pf.rp.ui.nav.NewAgentRoute
import dev.j3pf.rp.ui.nav.NotificationSettingsRoute
import dev.j3pf.rp.ui.nav.OnboardingRoute
import dev.j3pf.rp.ui.nav.PairRoute
import dev.j3pf.rp.ui.nav.ScanRoute
import dev.j3pf.rp.ui.nav.SecuritySettingsRoute
import dev.j3pf.rp.ui.newagent.HerdrPlacement
import dev.j3pf.rp.ui.newagent.NewAgentForm
import dev.j3pf.rp.ui.newagent.NewAgentUi
import dev.j3pf.rp.ui.onboarding.PairUiState
import dev.j3pf.rp.ui.pending.PendingItem
import dev.j3pf.rp.ui.pending.PendingUiState
import dev.j3pf.rp.ui.pending.filterPendingItems
import dev.j3pf.rp.ui.pending.sortPendingItems
import dev.j3pf.rp.ui.promptsheet.PromptSheetChromeState
import dev.j3pf.rp.ui.settings.HealthState
import dev.j3pf.rp.ui.settings.SettingsDest
import dev.j3pf.rp.ui.settings.SettingsUiState
import dev.j3pf.rp.ui.util.currentTimeMillis
import dev.j3pf.rp.ui.util.sha256Hex
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Fail-closed default [BiometricAuthorizer] when no platform authenticator is wired. */
object UnavailableBiometricAuthorizer : BiometricAuthorizer {
    override suspend fun authenticate(reason: String): BiometricAuthResult = BiometricAuthResult.UNAVAILABLE
}

/** Test-only [BiometricAuthorizer] for non-device/headless unit tests. */
object PermissiveBiometricAuthorizer : BiometricAuthorizer {
    override suspend fun authenticate(reason: String): BiometricAuthResult = BiometricAuthResult.OK
}

/**
 * Multiplatform composition root & screen coordinator for `RemotePiApp()` (O3/O4).
 *
 * Connects [SecretStore], [SettingsStore], [RelayHttpClient], [RelayWsClient],
 * [ReconnectingSocketPolicy], [SessionPolicy], [ChatDeliveryPolicy], and [ChatSessionRegistry]
 * to the 5 shared UI screens (Onboarding, Agents, Mesh, Pending, Settings, plus Chat, NewAgent,
 * PromptSheet, and DiffSheet).
 */
class SharedAppController(
    val scope: CoroutineScope,
    val secrets: SecretStore = EncryptedKeyValueSecretStore(InMemorySecretKeyValueBacking()),
    val settingsStore: SettingsStore = KeyValueSettingsStore(),
    httpTransport: RelayHttpTransport = NoOpRelayHttpTransport(),
    val biometricAuthorizer: BiometricAuthorizer = UnavailableBiometricAuthorizer,
    val appVersion: String = APP_VERSION,
    private val pushPlatform: SessionPushPlatform = SessionPushPlatform.IOS,
    private val deviceNameProvider: () -> String = { "RemotePi iOS" },
    private val apnsEnvironmentProvider: () -> String? = { "sandbox" },
    private val currentApnsTokenProvider: () -> String? = { null },
    private val startSocketConnection: () -> Unit = {},
    private val stopSocketConnection: () -> Unit = {},
    private val retrySocketConnection: () -> Unit = { startSocketConnection() },
    private val forceRetrySocketConnection: () -> Unit = retrySocketConnection,
    private val isSocketConnected: () -> Boolean = { false },
    private val sendSocketText: (String) -> Boolean = { false },
    val connState: StateFlow<ConnState> = MutableStateFlow(ConnState.Disconnected),
    private val onFileDownloaded: ((HostFileExportResult, ByteArray) -> Unit)? = null,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    val consecutiveFailures: StateFlow<Int> = MutableStateFlow(0),
    private val onDisposePlatform: () -> Unit = {},
    private val onSessionClearedPlatform: () -> Unit = {},
    private val onOpenSystemSettingsPlatform: (() -> Unit)? = null,
    val showBatterySettings: Boolean = true,
    val draftStore: DraftStore = InMemoryDraftStore(),
    val heldDraftStore: HeldDraftStore = InMemoryHeldDraftStore(),
    val agentSeenStore: AgentSeenStore = InMemoryAgentSeenStore(),
    val chatQueueStore: ChatQueueStore = InMemoryChatQueueStore(),
    private val onFileDownloadedSuspend: (suspend (HostFileExportResult, ByteArray) -> Boolean)? = null,
    private val onCopySensitiveTextPlatform: ((String) -> Unit)? = null,
    private val monotonicTimeSource: TimeSource = TimeSource.Monotonic,
) {
    private val directoryUsableHandler: () -> Unit = { sendAppHello() }

    private fun installE2eHubIfSupported() {
        runCatching {
            (secrets as? DeviceKeyStore)?.let {
                E2eContentHub.install(
                    store = it,
                    machineKeyCache = secrets as? MachineKeyCache,
                    machinePinStore = secrets as? MachinePinStore,
                ) { secrets.current()?.fingerprint }
            }
        }
    }

    init {
        // Modo directo: si el almacén de secretos también guarda el par E2E, desde aquí los campos
        // sellados llegan descifrados al resto de la app (Android lo instala en su Application).
        installE2eHubIfSupported()
        // Mismo gancho que en Android: `Envelope.parse` entrega el cuerpo ya descifrado a todo el que lo
        // lea, y el directorio de claves (`app.welcome`, `machines.update`, `agents.update`) se alimenta
        // en esa misma pasada. Fuera de toda rama de éxito: un descifrado fallido no debe impedir
        // aprender la clave del mensaje siguiente.
        ContentCodec.unseal = E2eContentHub::resolve
        E2eContentHub.onDirectoryUsable = directoryUsableHandler
    }

    private val storeLock = RelayLock()

    val bus = RelayMessageBus()

    val wsClient =
        RelayWsClient(
            isConnected = isSocketConnected,
            sendText = sendSocketText,
            newId = ::newId,
            bus = bus,
        )

    val httpClient =
        RelayHttpClient(
            transport = httpTransport,
            credentials = {
                secrets.current()?.let { s ->
                    RelayCredentials(s.relayUrl, s.deviceToken)
                }
            },
            encodeQueryComponent = ::percentEncodeComponent,
            invalidResponse = { IllegalStateException(it) },
        )

    private val _settings =
        MutableStateFlow((settingsStore as? KeyValueSettingsStore)?.state?.value ?: AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _currentRoute =
        MutableStateFlow<Any>(
            if (secrets.current() != null) AgentsRoute else OnboardingRoute,
        )
    val currentRoute: StateFlow<Any> = _currentRoute.asStateFlow()
    private val backStack = mutableListOf<Any>()
    private val drafts = mutableMapOf<String, String>()
    private val draftFlows = mutableMapOf<String, MutableStateFlow<String>>()
    private val draftDebounceJobs = mutableMapOf<String, Job>()
    private val pendingDraftWrites = mutableMapOf<String, Pair<String, String>>()
    internal var draftPersistDebounceMs: Long = DEFAULT_DRAFT_DEBOUNCE_MS
    private val queueFlows = mutableMapOf<String, MutableStateFlow<List<String>>>()
    private val queueCollectorJobs = mutableMapOf<String, Job>()
    private val sessionWatcherJobs = mutableMapOf<String, Job>()
    private val historySnapshotGenerations = mutableMapOf<String, Long>()
    private val _switchingSessionAgents = MutableStateFlow<Set<String>>(emptySet())
    val switchingSessionAgents: StateFlow<Set<String>> = _switchingSessionAgents.asStateFlow()
    private val _sendingAgents = MutableStateFlow<Set<String>>(emptySet())
    val sendingAgents: StateFlow<Set<String>> = _sendingAgents.asStateFlow()
    private val sessionSwitchTimeoutJobs = mutableMapOf<String, Job>()
    internal var sessionSwitchTimeoutMs: Long = 10_000L
    private val suppressedAutoFlushAgents = mutableSetOf<String>()
    private val authenticatingQueuedSendAgents = mutableSetOf<String>()
    private val coldStartupMarkedRelays = mutableSetOf<String>()
    private val heldDraftReconciler = HeldDraftReconciler(heldDraftStore)

    private fun currentRelayId(): String = secrets.current()?.relayId ?: DEFAULT_LOCAL_RELAY_ID

    fun observeDraft(agentId: String): StateFlow<String> {
        val (flow, needsHydrate) =
            storeLock.withLock {
                val existing = draftFlows[agentId]
                if (existing != null) {
                    existing to false
                } else {
                    val created = MutableStateFlow(drafts[agentId].orEmpty())
                    draftFlows[agentId] = created
                    created to drafts[agentId].isNullOrEmpty()
                }
            }
        if (needsHydrate) {
            val relayId = currentRelayId()
            scope.launch {
                val persisted = draftStore.get(relayId, agentId)?.text.orEmpty()
                if (persisted.isNotEmpty()) {
                    storeLock.withLock {
                        if (drafts[agentId].isNullOrEmpty()) {
                            drafts[agentId] = persisted
                            flow.value = persisted
                        }
                    }
                }
            }
        }
        return flow.asStateFlow()
    }

    fun getDraft(agentId: String): String = storeLock.withLock { drafts[agentId].orEmpty() }

    fun setDraft(
        agentId: String,
        text: String,
    ) {
        val relayId = currentRelayId()
        val flow =
            storeLock.withLock {
                if (text.isBlank()) {
                    drafts.remove(agentId)
                } else {
                    drafts[agentId] = text
                }
                pendingDraftWrites[agentId] = relayId to text
                draftDebounceJobs.remove(agentId)?.cancel()
                draftFlows.getOrPut(agentId) { MutableStateFlow("") }
            }
        flow.value = text
        val debounceMs = draftPersistDebounceMs
        if (text.isBlank() || debounceMs <= 0L) {
            flushPendingDraft(agentId)
        } else {
            val job =
                scope.launch {
                    delay(debounceMs)
                    val entry =
                        storeLock.withLock {
                            draftDebounceJobs.remove(agentId)
                            pendingDraftWrites.remove(agentId)
                        } ?: return@launch
                    persistDraftEntry(entry.first, agentId, entry.second)
                }
            storeLock.withLock {
                if (!job.isCompleted) {
                    draftDebounceJobs.put(agentId, job)?.cancel()
                }
            }
        }
    }

    private suspend fun persistDraftEntry(
        relayId: String,
        agentId: String,
        text: String,
    ) {
        if (text.isBlank()) {
            draftStore.delete(relayId, agentId)
        } else {
            draftStore.put(relayId, agentId, text, currentTimeMillis())
        }
    }

    private fun flushPendingDraft(agentId: String) {
        val entry =
            storeLock.withLock {
                draftDebounceJobs.remove(agentId)?.cancel()
                pendingDraftWrites.remove(agentId)
            } ?: return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            persistDraftEntry(entry.first, agentId, entry.second)
        }
    }

    private fun flushAllPendingDrafts() {
        val snapshot =
            storeLock.withLock {
                draftDebounceJobs.values.forEach { it.cancel() }
                draftDebounceJobs.clear()
                val copy = pendingDraftWrites.entries.map { (agentId, pair) -> Triple(agentId, pair.first, pair.second) }
                pendingDraftWrites.clear()
                copy
            }
        if (snapshot.isEmpty()) return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            for ((agentId, relayId, text) in snapshot) {
                persistDraftEntry(relayId, agentId, text)
            }
        }
    }

    private suspend fun restoreRestoredDrafts(
        agentId: String,
        restoredTexts: List<String>,
        notice: String?,
        onRestoreDraft: (String) -> Unit = {},
    ) {
        if (restoredTexts.isEmpty()) return
        val next =
            storeLock.withLock {
                draftDebounceJobs.remove(agentId)?.cancel()
                pendingDraftWrites.remove(agentId)
                val current = drafts[agentId].orEmpty()
                val merged = HeldDraftReconciler.prependRestoredToDraft(restoredTexts, current)
                if (merged.isBlank()) {
                    drafts.remove(agentId)
                } else {
                    drafts[agentId] = merged
                }
                draftFlows.getOrPut(agentId) { MutableStateFlow("") }.value = merged
                merged
            }
        val relayId = currentRelayId()
        if (next.isBlank()) {
            draftStore.delete(relayId, agentId)
        } else {
            draftStore.put(relayId, agentId, next, currentTimeMillis())
        }
        onRestoreDraft(next)
        if (!notice.isNullOrBlank()) {
            _actionMessage.value = notice
        }
    }

    fun observeQueuedMessages(agentId: String): StateFlow<List<String>> {
        val (flow, needsStart) =
            storeLock.withLock {
                val existing = queueFlows[agentId]
                if (existing != null) {
                    existing to false
                } else {
                    val created = MutableStateFlow<List<String>>(emptyList())
                    queueFlows[agentId] = created
                    created to true
                }
            }
        if (needsStart) {
            val relayId = currentRelayId()
            val collector =
                scope.launch {
                    val initial = chatQueueStore.list(relayId, agentId)
                    if (initial.isNotEmpty() && flow.value.isEmpty()) {
                        flow.value = initial
                    }
                    chatQueueStore.observe(relayId, agentId).collect { persisted ->
                        flow.value = persisted
                    }
                }
            storeLock.withLock {
                queueCollectorJobs.put(agentId, collector)?.cancel()
            }
        }
        return flow.asStateFlow()
    }

    fun enqueueChatMessage(
        agentId: String,
        text: String,
    ) {
        val flow =
            storeLock.withLock {
                suppressedAutoFlushAgents.remove(agentId)
                queueFlows.getOrPut(agentId) { MutableStateFlow(emptyList()) }
            }
        val next = MessageQueueHelper.enqueue(flow.value, text)
        flow.value = next
        val relayId = currentRelayId()
        scope.launch {
            chatQueueStore.replace(relayId, agentId, next, currentTimeMillis())
        }
    }

    fun editQueuedMessage(
        agentId: String,
        index: Int,
    ) {
        val flow = storeLock.withLock { queueFlows.getOrPut(agentId) { MutableStateFlow(emptyList()) } }
        val (popped, rest) = MessageQueueHelper.popAt(flow.value, index)
        flow.value = rest
        val relayId = currentRelayId()
        scope.launch {
            chatQueueStore.replace(relayId, agentId, rest, currentTimeMillis())
        }
        if (popped != null) {
            val merged = MessageQueueHelper.putAheadOfDraft(popped, getDraft(agentId))
            setDraft(agentId, merged)
        }
    }

    fun removeQueuedMessage(
        agentId: String,
        index: Int,
    ) {
        val flow = storeLock.withLock { queueFlows.getOrPut(agentId) { MutableStateFlow(emptyList()) } }
        val (_, rest) = MessageQueueHelper.popAt(flow.value, index)
        flow.value = rest
        val relayId = currentRelayId()
        scope.launch {
            chatQueueStore.replace(relayId, agentId, rest, currentTimeMillis())
        }
    }

    /**
     * Safe Stop: rescues all pending queued follow-ups back into the composer (preserving order),
     * suppresses auto-flush for the aborted turn, and sends abort to the agent.
     */
    fun safeStopChat(session: ChatSession) {
        val agentId = session.agentId
        val rescued =
            storeLock.withLock {
                suppressedAutoFlushAgents.add(agentId)
                val flow = queueFlows.getOrPut(agentId) { MutableStateFlow(emptyList()) }
                val items = flow.value
                flow.value = emptyList()
                items
            }
        val relayId = currentRelayId()
        scope.launch {
            chatQueueStore.clearAgent(relayId, agentId)
        }
        if (rescued.isNotEmpty()) {
            val merged = MessageQueueHelper.rescueAllAheadOfDraft(rescued, getDraft(agentId))
            setDraft(agentId, merged)
        }
        session.abort()
    }

    fun sendQueuedMessageNow(
        session: ChatSession,
        index: Int,
        choice: DeliveryChoice,
        agent: AgentSummary? = _agents.value.firstOrNull { it.agentId == session.agentId },
    ) {
        val agentId = session.agentId
        val peeked =
            storeLock.withLock {
                if (agentId in authenticatingQueuedSendAgents) return@withLock null
                val flow = queueFlows.getOrPut(agentId) { MutableStateFlow(emptyList()) }
                val item = flow.value.getOrNull(index) ?: return@withLock null
                authenticatingQueuedSendAgents.add(agentId)
                item
            } ?: return
        scope.launch {
            try {
                if (requiresChatSendAuth(agent, choice)) {
                    when (
                        biometricAuthorizer.authenticate(
                            "Enviar mensaje en cola",
                            "Este mensaje autoriza acciones en modo Auto",
                        )
                    ) {
                        BiometricAuthResult.OK -> {}
                        BiometricAuthResult.UNAVAILABLE -> {
                            _actionMessage.value = "Configura un bloqueo de pantalla para enviar como tecleado"
                            return@launch
                        }

                        BiometricAuthResult.FAILED -> {
                            _actionMessage.value = "Desbloqueo cancelado"
                            return@launch
                        }
                    }
                }
                withTimeoutOrNull(800L) { session.abortAndWait() }
                delay(160L)
                val poppedResult =
                    storeLock.withLock {
                        if (agentId in _sendingAgents.value) return@withLock null
                        val flow = queueFlows.getOrPut(agentId) { MutableStateFlow(emptyList()) }
                        val current = flow.value
                        val resolvedIdx =
                            if (current.getOrNull(index) == peeked) {
                                index
                            } else {
                                current.indexOf(peeked)
                            }
                        if (resolvedIdx < 0) {
                            null
                        } else {
                            val (popped, rest) = MessageQueueHelper.popAt(current, resolvedIdx)
                            if (popped == null || popped.isBlank()) {
                                null
                            } else {
                                flow.value = rest
                                suppressedAutoFlushAgents.remove(agentId)
                                _sendingAgents.value = _sendingAgents.value + agentId
                                popped to rest
                            }
                        }
                    } ?: return@launch
                val (picked, rest) = poppedResult
                val relayId = currentRelayId()
                var handedToSend = false
                try {
                    chatQueueStore.replace(relayId, agentId, rest, currentTimeMillis())
                    handedToSend = true
                    sendChatMessageInternal(
                        session = session,
                        text = picked,
                        choice = choice,
                        workingDelivery = Delivery.AUTO,
                        working = false,
                        agent = agent,
                        onSent = {},
                        skipAuth = true,
                        alreadyClaimed = true,
                    )
                } finally {
                    if (!handedToSend) {
                        storeLock.withLock { _sendingAgents.value = _sendingAgents.value - agentId }
                    }
                }
            } finally {
                storeLock.withLock { authenticatingQueuedSendAgents.remove(agentId) }
            }
        }
    }

    fun flushNextQueuedIfIdle(
        session: ChatSession,
        choice: DeliveryChoice,
        agent: AgentSummary? = _agents.value.firstOrNull { it.agentId == session.agentId },
    ) {
        val agentId = session.agentId
        val status = agent?.status
        val busy = status == AgentStatus.WORKING || status == AgentStatus.COMPACTING
        if (busy || agent?.online != true || agentId in _switchingSessionAgents.value) return
        if (requiresChatSendAuth(agent, choice)) return
        val popped =
            storeLock.withLock {
                if (agentId in suppressedAutoFlushAgents || agentId in _sendingAgents.value) return@withLock null
                val flow = queueFlows[agentId] ?: return@withLock null
                if (flow.value.isEmpty()) return@withLock null
                val (head, rest) = MessageQueueHelper.popAt(flow.value, 0)
                if (head == null || head.isBlank()) return@withLock null
                flow.value = rest
                suppressedAutoFlushAgents.remove(agentId)
                _sendingAgents.value = _sendingAgents.value + agentId
                head to rest
            } ?: return
        val (text, rest) = popped
        val relayId = currentRelayId()
        scope.launch {
            chatQueueStore.replace(relayId, agentId, rest, currentTimeMillis())
        }
        sendChatMessageInternal(
            session = session,
            text = text,
            choice = choice,
            workingDelivery = Delivery.AUTO,
            working = false,
            agent = agent,
            onSent = {},
            skipAuth = true,
            alreadyClaimed = true,
        )
    }

    private val _archivedAgents = MutableStateFlow<List<ArchivedAgentSummary>>(emptyList())
    val archivedAgents: StateFlow<List<ArchivedAgentSummary>> = _archivedAgents.asStateFlow()

    private val _archivedNextBefore = MutableStateFlow<Long?>(null)
    val archivedNextBefore: StateFlow<Long?> = _archivedNextBefore.asStateFlow()

    private val _archivedLoading = MutableStateFlow(false)
    val archivedLoading: StateFlow<Boolean> = _archivedLoading.asStateFlow()

    private val _archivedError = MutableStateFlow<String?>(null)
    val archivedError: StateFlow<String?> = _archivedError.asStateFlow()

    private val _isAppLocked = MutableStateFlow(true)
    val isAppLocked: StateFlow<Boolean> = _isAppLocked.asStateFlow()

    private val _appLockMessage = MutableStateFlow<String?>(null)
    val appLockMessage: StateFlow<String?> = _appLockMessage.asStateFlow()

    private var backgroundedMark: TimeMark? = null
    private var wasBackgrounded: Boolean = false
    private var unlockJob: Job? = null

    private val _interactiveUnavailable = MutableStateFlow(false)
    val interactiveUnavailable: StateFlow<Boolean> = _interactiveUnavailable.asStateFlow()

    private val _pairState = MutableStateFlow(PairUiState())
    val pairState: StateFlow<PairUiState> = _pairState.asStateFlow()

    private val _machines = MutableStateFlow<List<MachineSummary>>(emptyList())
    val machines: StateFlow<List<MachineSummary>> = _machines.asStateFlow()

    private val _agents = MutableStateFlow<List<AgentSummary>>(emptyList())
    val agents: StateFlow<List<AgentSummary>> = _agents.asStateFlow()

    private val _openPrompts = MutableStateFlow<List<Prompt>>(emptyList())
    val openPrompts: StateFlow<List<Prompt>> = _openPrompts.asStateFlow()

    private val _deferredPromptIds = MutableStateFlow<Set<String>>(emptySet())
    val deferredPromptIds: StateFlow<Set<String>> = _deferredPromptIds.asStateFlow()

    private val localFallbackDoneAgents = MutableStateFlow<Set<String>>(emptySet())
    private val agentSeenById = MutableStateFlow<Map<String, AgentSeenRecord>>(emptyMap())

    private val _quickSendBusy = MutableStateFlow(false)
    val quickSendBusy: StateFlow<Boolean> = _quickSendBusy.asStateFlow()

    private val _hosts = MutableStateFlow<Map<String, HostInfo>>(emptyMap())
    val hosts: StateFlow<Map<String, HostInfo>> = _hosts.asStateFlow()

    private val refreshingAgents = MutableStateFlow(false)

    private val _pendingForgetAgentId = MutableStateFlow<String?>(null)
    val pendingForgetAgentId: StateFlow<String?> = _pendingForgetAgentId.asStateFlow()

    private val _actionMessage = MutableStateFlow<String?>(null)
    val actionMessage: StateFlow<String?> = _actionMessage.asStateFlow()

    private val _devices = MutableStateFlow<List<DeviceInfo>>(emptyList())
    val devices: StateFlow<List<DeviceInfo>> = _devices.asStateFlow()

    private val _pairCode = MutableStateFlow<String?>(null)
    val pairCode: StateFlow<String?> = _pairCode.asStateFlow()

    private val _activePromptId = MutableStateFlow<String?>(null)
    val activePromptId: StateFlow<String?> = _activePromptId.asStateFlow()

    private val _busyPromptIds = MutableStateFlow<Set<String>>(emptySet())
    val busyPromptIds: StateFlow<Set<String>> = _busyPromptIds.asStateFlow()

    private val _busyPromptId = MutableStateFlow<String?>(null)
    val busyPromptId: StateFlow<String?> = _busyPromptId.asStateFlow()

    private val _promptSheetState = MutableStateFlow<PromptSheetChromeState>(PromptSheetChromeState.Content)
    val promptSheetState: StateFlow<PromptSheetChromeState> = _promptSheetState.asStateFlow()

    private val _promptSheetError = MutableStateFlow<String?>(null)
    val promptSheetError: StateFlow<String?> = _promptSheetError.asStateFlow()

    private val _promptSheetAuthMessage = MutableStateFlow<String?>(null)
    val promptSheetAuthMessage: StateFlow<String?> = _promptSheetAuthMessage.asStateFlow()

    private val meshLayoutEngine = MeshLayoutEngine()
    private var meshViewportWidth = DEFAULT_MESH_VIEWPORT_SIZE
    private var meshViewportHeight = DEFAULT_MESH_VIEWPORT_SIZE
    private var meshCardHeights: Map<String, Float> = emptyMap()
    private var lastMeshTopologyFingerprint: MeshTopologyFingerprint? = null
    private var meshRefreshJob: Job? = null
    private var meshBubbleCleanupJob: Job? = null
    private val _meshState = MutableStateFlow(MeshUiState(isLoading = false))
    val meshState: StateFlow<MeshUiState> = _meshState.asStateFlow()

    private val _newAgentForm = MutableStateFlow(NewAgentForm())
    val newAgentForm: StateFlow<NewAgentForm> = _newAgentForm.asStateFlow()

    private val _diffResult = MutableStateFlow<HostGitDiffResult?>(null)
    val diffResult: StateFlow<HostGitDiffResult?> = _diffResult.asStateFlow()

    private val _selectedDiffFile = MutableStateFlow<String?>(null)
    val selectedDiffFile: StateFlow<String?> = _selectedDiffFile.asStateFlow()

    private val _diffLoading = MutableStateFlow(false)
    val diffLoading: StateFlow<Boolean> = _diffLoading.asStateFlow()

    private val _showDiffSheet = MutableStateFlow(false)
    val showDiffSheet: StateFlow<Boolean> = _showDiffSheet.asStateFlow()

    private val _downloadingFile = MutableStateFlow<String?>(null)
    val downloadingFile: StateFlow<String?> = _downloadingFile.asStateFlow()

    private val chatHistoryStore = LinkedHashMap<String, ChatState>()
    private val activeChatSessions = mutableMapOf<String, ChatSession>()
    private val outboxStore = mutableMapOf<String, UserMessage>()
    private val pendingPromptAnswers = LinkedHashMap<String, Answer>()
    private val _memoryWarningTick = MutableStateFlow(0)
    val memoryWarningTick: StateFlow<Int> = _memoryWarningTick.asStateFlow()

    internal val cachedChatHistoryCount: Int
        get() = storeLock.withLock { chatHistoryStore.size }

    internal fun cachedChatHistoryIds(): List<String> = storeLock.withLock { chatHistoryStore.keys.toList() }

    internal fun cachedChatState(agentId: String): ChatState? = storeLock.withLock { chatHistoryStore[agentId] }

    internal val hasPendingMeshBubbleCleanupJob: Boolean
        get() = storeLock.withLock { meshBubbleCleanupJob?.isActive == true }

    /** Evicts inactive cached chat histories and signals image caches under OS memory pressure (e.g. iOS memory warning). */
    fun onMemoryWarning() {
        storeLock.withLock {
            if (activeChatSessions.isEmpty()) {
                chatHistoryStore.clear()
            } else {
                chatHistoryStore.keys.retainAll(activeChatSessions.keys)
            }
        }
        _memoryWarningTick.update { it + 1 }
    }

    private fun getChatHistoryLocked(agentId: String): ChatState? {
        val existing = chatHistoryStore.remove(agentId) ?: return null
        chatHistoryStore[agentId] = existing
        return existing
    }

    private fun putChatHistoryLocked(
        agentId: String,
        state: ChatState,
    ) {
        chatHistoryStore.remove(agentId)
        chatHistoryStore[agentId] = state
        while (chatHistoryStore.size > MAX_CACHED_CHAT_HISTORIES) {
            val eldestKey = chatHistoryStore.keys.firstOrNull() ?: break
            chatHistoryStore.remove(eldestKey)
        }
    }

    private val chatPlatform =
        object : ChatPlatform {
            override fun currentSession(): Session? = secrets.current()

            override suspend fun touchAgent(
                relayId: String,
                agentId: String,
                timestamp: Long,
            ) {}

            override suspend fun putOutbox(
                relayId: String,
                msg: UserMessage,
                createdAt: Long,
            ) {
                storeLock.withLock { outboxStore[msg.clientMsgId] = msg }
            }

            override suspend fun deleteOutbox(clientMsgId: String) {
                storeLock.withLock { outboxStore.remove(clientMsgId) }
            }

            override suspend fun isOutboxPending(
                relayId: String,
                clientMsgId: String,
            ): Boolean = storeLock.withLock { outboxStore.containsKey(clientMsgId) }

            override suspend fun findOutboxMessage(
                relayId: String,
                clientMsgId: String,
            ): UserMessage? = storeLock.withLock { outboxStore[clientMsgId] }

            override suspend fun allPendingOutbox(relayId: String): List<OutboxItem> =
                storeLock.withLock { outboxStore.map { (id, msg) -> OutboxItem(id, msg) } }

            override suspend fun clearOutbox() {
                storeLock.withLock { outboxStore.clear() }
            }

            override suspend fun loadInitialState(agentId: String): ChatState? = storeLock.withLock { getChatHistoryLocked(agentId) }

            override suspend fun persistHistory(
                agentId: String,
                history: AgentHistory,
                epochChanged: Boolean,
            ) {
                storeLock.withLock {
                    val alreadyReduced = activeChatSessions[agentId]?.state?.value
                    if (alreadyReduced != null) {
                        putChatHistoryLocked(agentId, alreadyReduced)
                    } else {
                        val prev = if (epochChanged) ChatState() else (getChatHistoryLocked(agentId) ?: ChatState())
                        putChatHistoryLocked(agentId, ChatReducer.applyHistory(prev, history))
                    }
                }
            }

            override suspend fun persistEvent(
                agentId: String,
                event: AgentEvent,
            ) {
                storeLock.withLock {
                    val alreadyReduced = activeChatSessions[agentId]?.state?.value
                    if (alreadyReduced != null) {
                        putChatHistoryLocked(agentId, alreadyReduced)
                    } else {
                        val prev = getChatHistoryLocked(agentId) ?: ChatState()
                        putChatHistoryLocked(agentId, ChatReducer.reduce(prev, event, now = currentTimeMillis()))
                    }
                }
            }

            override suspend fun clearChat(relayId: String) {
                storeLock.withLock { chatHistoryStore.clear() }
            }

            override fun enqueueBackgroundSend() {}
        }

    private val chatSocketConnection =
        object : ChatSocketConnection {
            override val isConnected: Boolean get() = isSocketConnected()
            override val state: StateFlow<ConnState> get() = connState
            override val messages: Flow<Envelope> get() = wsClient.messages

            override fun send(env: Envelope): Boolean = wsClient.send(env)

            override suspend fun request(
                env: Envelope,
                timeoutMs: Long,
            ): WsReply = wsClient.request(env, timeoutMs)
        }

    val chatDeliveryPolicy =
        ChatDeliveryPolicy(
            scope = scope,
            platform = chatPlatform,
            isWsConnected = isSocketConnected,
            requestWs = { wsClient.request(it) },
            httpSendMessage = { httpClient.sendMessage(it) },
            sealTextResult = { agentId, text, clientMsgId ->
                val session = secrets.current()
                val requiresEncryption = session?.isDirect == true || !session?.fingerprint.isNullOrBlank()
                val machineId = _agents.value.firstOrNull { it.agentId == agentId }?.machineId
                when (
                    val res =
                        E2eContentHub.sealForAgentChecked(
                            agentId = agentId,
                            plain = text,
                            type = MsgType.USER_MESSAGE,
                            id = clientMsgId,
                            requiresEncryption = requiresEncryption,
                            machineId = machineId,
                        )
                ) {
                    is SealResult.Sealed -> TextSealResult.Ok(res.value)
                    is SealResult.Clear -> TextSealResult.Ok(res.value)
                    is SealResult.Refused -> TextSealResult.Refused(res.reason.userMessage())
                }
            },
            onOutboxRejected = { msg, ack ->
                val reconciled = heldDraftReconciler.onAsyncAck(ack)
                if (reconciled.hasRestored) {
                    val mapped = ack.error?.takeIf { it.isNotBlank() }?.let(::mapSendErrorCode)
                    if (ack.error == "interactive_unavailable" || ack.error == "herdr_unavailable") {
                        _interactiveUnavailable.value = true
                    }
                    restoreRestoredDrafts(
                        agentId = msg.agentId,
                        restoredTexts = reconciled.restoredTexts,
                        notice = mapped ?: reconciled.notice,
                    )
                } else {
                    val err = ack.error?.takeIf { it.isNotBlank() }
                    if (err != null) {
                        handleSendErrorCode(err)
                    } else {
                        _actionMessage.value = HeldDraftNotices.DELIVERY_FAILED
                    }
                }
            },
            newId = ::newId,
            now = ::currentTimeMillis,
        )

    val chatSessions =
        ChatSessionRegistry(
            create = { agentId ->
                ChatSession(
                    agentId = agentId,
                    scope = scope,
                    platform = chatPlatform,
                    connection = chatSocketConnection,
                    deliveryPolicy = chatDeliveryPolicy,
                    promptFlow = { targetAgentId ->
                        openPrompts.map { list -> list.filter { it.agentId == targetAgentId } }
                    },
                    newId = ::newId,
                    now = ::currentTimeMillis,
                ).also { session ->
                    storeLock.withLock { activeChatSessions[agentId] = session }
                }
            },
            onStart = { session ->
                session.start()
                val agentId = session.agentId
                val watcher =
                    scope.launch {
                        launch {
                            session.historySnapshots.collect { snapshot ->
                                storeLock.withLock {
                                    historySnapshotGenerations[agentId] = (historySnapshotGenerations[agentId] ?: 0L) + 1L
                                }
                                clearSessionSwitching(agentId)
                                val pendingOutboxIds =
                                    storeLock.withLock {
                                        outboxStore.values
                                            .asSequence()
                                            .filter { it.agentId == agentId }
                                            .map { it.clientMsgId }
                                            .toSet()
                                    }
                                val reconciled =
                                    heldDraftReconciler.reconcileOnHistorySnapshot(
                                        relayId = currentRelayId(),
                                        agentId = agentId,
                                        snapshotItems = snapshot.items,
                                        pendingOutboxClientMsgIds = pendingOutboxIds,
                                    )
                                if (reconciled.hasRestored) {
                                    restoreRestoredDrafts(agentId, reconciled.restoredTexts, reconciled.notice)
                                }
                            }
                        }
                        launch {
                            session.rejectedAcks.collect { ack ->
                                val reconciled = heldDraftReconciler.onAsyncAck(ack)
                                if (reconciled.hasRestored) {
                                    val mapped = ack.error?.takeIf { it.isNotBlank() }?.let(::mapSendErrorCode)
                                    if (ack.error == "interactive_unavailable" || ack.error == "herdr_unavailable") {
                                        _interactiveUnavailable.value = true
                                    }
                                    restoreRestoredDrafts(
                                        agentId = agentId,
                                        restoredTexts = reconciled.restoredTexts,
                                        notice = mapped ?: reconciled.notice,
                                    )
                                }
                            }
                        }
                    }
                storeLock.withLock {
                    sessionWatcherJobs.put(agentId, watcher)?.cancel()
                }
            },
            onStop = { session ->
                clearSessionSwitching(session.agentId)
                storeLock.withLock {
                    sessionWatcherJobs.remove(session.agentId)?.cancel()
                    queueCollectorJobs.remove(session.agentId)?.cancel()
                    queueFlows.remove(session.agentId)
                }
                session.stop()
                val finalState = session.state.value
                storeLock.withLock {
                    activeChatSessions.remove(session.agentId)
                    if (finalState.items.isNotEmpty() || finalState.epoch != null) {
                        putChatHistoryLocked(session.agentId, finalState)
                    }
                }
            },
        )

    val sessionPolicy =
        SessionPolicy(
            normalizeUrl = ::normalizeRelayUrl,
            healthz = { httpClient.healthz(it) },
            pairDevice = { url, code, name, fcm -> httpClient.pairDevice(url, code, name, fcm) },
            pairDeviceWithPubkey = { url, code, name, fcm, pubkey -> httpClient.pairDevice(url, code, name, fcm, pubkey) },
            putPush = { fcm, direct, platform, apns, env -> httpClient.putPush(fcm, direct, platform, apns, env) },
            revokeDevice = { httpClient.revokeDevice(it) },
            platform =
                object : SessionPlatform {
                    override fun currentSession(): Session? = secrets.current()

                    override fun newRelayId(): String = secrets.newRelayId()

                    override fun saveSession(session: Session) {
                        secrets.save(session)
                    }

                    override suspend fun clearLocalSession() {
                        stopSocketConnection()
                        chatSessions.clear()
                        storeLock.withLock {
                            chatHistoryStore.clear()
                            outboxStore.clear()
                            pendingPromptAnswers.clear()
                            drafts.clear()
                            draftDebounceJobs.values.forEach { it.cancel() }
                            draftDebounceJobs.clear()
                            pendingDraftWrites.clear()
                            draftFlows.values.forEach { it.value = "" }
                            draftFlows.clear()
                            queueCollectorJobs.values.forEach { it.cancel() }
                            queueCollectorJobs.clear()
                            queueFlows.values.forEach { it.value = emptyList() }
                            queueFlows.clear()
                            sessionWatcherJobs.values.forEach { it.cancel() }
                            sessionWatcherJobs.clear()
                            historySnapshotGenerations.clear()
                            sessionSwitchTimeoutJobs.values.forEach { it.cancel() }
                            sessionSwitchTimeoutJobs.clear()
                            suppressedAutoFlushAgents.clear()
                            coldStartupMarkedRelays.clear()
                        }
                        draftStore.clearAll()
                        heldDraftStore.clearAll()
                        agentSeenStore.clearAll()
                        chatQueueStore.clearAll()
                        _switchingSessionAgents.value = emptySet()
                        _sendingAgents.value = emptySet()
                        _machines.value = emptyList()
                        _agents.value = emptyList()
                        _openPrompts.value = emptyList()
                        _deferredPromptIds.value = emptySet()
                        localFallbackDoneAgents.value = emptySet()
                        agentSeenById.value = emptyMap()
                        _parkedProfileDrafts.value = emptyMap()
                        _archivedAgents.value = emptyList()
                        _archivedNextBefore.value = null
                        _archivedError.value = null
                    }

                    override suspend fun clearCredentialsAndSettings() {
                        secrets.clear()
                        settingsStore.wipe()
                    }

                    override suspend fun currentToken(): String? = null

                    override suspend fun currentApnsToken(): String? = currentApnsTokenProvider()

                    override fun apnsEnvironment(): String? = apnsEnvironmentProvider()

                    override fun pushPlatform(): SessionPushPlatform = pushPlatform

                    override fun deviceName(): String = deviceNameProvider()

                    override fun devicePubkey(): String? =
                        (secrets as? DeviceKeyStore)?.let { loadOrCreateDeviceIdentity(it)?.pubkeyBase64Url }

                    override fun onSessionPaired() {
                        E2eContentHub.clearMachinePins()
                        (secrets as? MachinePinStore)?.clearMachinePins()
                        E2eContentHub.reset()
                        (secrets as? MachineKeyCache)?.clearMachinePubkeys()
                        installE2eHubIfSupported()
                    }

                    override fun onSessionCleared() {
                        E2eContentHub.clearMachinePins()
                        (secrets as? MachinePinStore)?.clearMachinePins()
                        (secrets as? MachineKeyCache)?.clearMachinePubkeys()
                        E2eContentHub.reset()
                        onSessionClearedPlatform()
                    }

                    override suspend fun directPush(): Boolean = _settings.value.directPush

                    override suspend fun setDirectPush(direct: Boolean) {
                        settingsStore.setDirectPush(direct)
                    }

                    override fun startDirectPush() {}

                    override fun stopDirectPush() {}

                    override fun startConnection() {
                        startSocketConnection()
                    }
                },
        )

    val agentsUiState: Flow<AgentsUiState> =
        combine(
            combine(_machines, _agents, _openPrompts, _settings, refreshingAgents) { machines, agents, prompts, cfg, refreshing ->
                AgentsBaseInputs(machines, agents, prompts, cfg, refreshing)
            },
            _deferredPromptIds,
            agentSeenById,
            localFallbackDoneAgents,
        ) { base, deferred, seenById, localFallbackDone ->
            buildAgentsUiState(
                machines = base.machines,
                agents = base.agents,
                selectedContext = base.cfg.selectedContext,
                refreshing = base.refreshing,
                openPrompts = base.prompts,
                viewMode = base.cfg.agentsViewMode,
                groupByProject = base.cfg.agentsGroupByProject,
                pinnedAgentIds = base.cfg.pinnedAgents,
                deferredPromptIds = deferred,
                seenByAgentId = seenById,
                localFallbackDoneAgentIds = localFallbackDone,
            )
        }

    val doneUnseenAgentIds: Flow<Set<String>> =
        combine(_agents, agentSeenById, localFallbackDoneAgents) { agents, seenById, localFallbackDone ->
            computeDoneUnseenAgentIds(
                agents = agents,
                seenByAgentId = seenById,
                localFallbackDoneAgentIds = localFallbackDone,
            )
        }

    val pendingUiState: Flow<PendingUiState> =
        combine(_machines, _agents, _openPrompts, _settings) { machines, agents, prompts, cfg ->
            val agentMap = agents.associateBy { it.agentId }
            val allItems = sortPendingItems(prompts.map { p -> PendingItem(p, agentMap[p.agentId]) })
            val filtered = filterPendingItems(allItems, cfg.selectedContext)
            PendingUiState(
                machines = machines,
                agents = agents,
                items = filtered,
                selected = cfg.selectedContext,
            )
        }

    val isLikelyExpiredQuickTunnel: Flow<Boolean> =
        combine(secrets.session, connState, consecutiveFailures) { session, conn, failures ->
            conn != ConnState.Connected &&
                conn !is ConnState.Fatal &&
                DirectTunnelHint.isLikelyExpiredQuickTunnel(
                    relayUrl = session?.relayUrl,
                    isDirect = session?.isDirect == true,
                    consecutiveFailures = failures,
                )
        }

    val settingsUiState: Flow<SettingsUiState> =
        combine(
            combine(secrets.session, connState, _settings, _machines, _agents) { session, conn, cfg, machines, agents ->
                SettingsUiState(
                    session = session,
                    conn = conn,
                    settings = cfg,
                    machines = machines,
                    health = HealthState(),
                    agents = agents,
                )
            },
            E2eContentHub.unsealFailuresFlow,
            consecutiveFailures,
        ) { ui, unsealFailures, failures ->
            ui.copy(
                unsealFailures = unsealFailures,
                consecutiveFailures = failures,
            )
        }

    val newAgentUiState: Flow<NewAgentUi> =
        combine(_machines, _hosts, _newAgentForm) { machines, hosts, form ->
            val onlineHostMachines = machines.filter { it.hostOnline || hosts[it.machineId]?.online == true }
            val effectiveMachineId = form.machineId ?: onlineHostMachines.firstOrNull()?.machineId
            val host = effectiveMachineId?.let { hosts[it] }
            val adjustedForm =
                if (form.machineId == null && effectiveMachineId != null) {
                    form.copy(
                        machineId = effectiveMachineId,
                        path = form.path.ifEmpty { host?.roots?.firstOrNull().orEmpty() },
                    )
                } else {
                    form
                }
            NewAgentUi(
                machines = onlineHostMachines,
                host = host,
                form = adjustedForm,
            )
        }

    init {
        scope.launch {
            settingsStore.settings.collectLatest { cfg ->
                _settings.value = cfg
                if (!cfg.appLock) {
                    _isAppLocked.value = false
                    _appLockMessage.value = null
                }
            }
        }
        scope.launch {
            secrets.session.collectLatest { s ->
                val relayId = s?.relayId ?: DEFAULT_LOCAL_RELAY_ID
                agentSeenStore.observe(relayId).collect { records ->
                    agentSeenById.value = records.associateBy { it.agentId }
                }
            }
        }
        scope.launch {
            secrets.session.collectLatest { s ->
                if (s != null) {
                    val shouldMarkLost = storeLock.withLock { coldStartupMarkedRelays.add(s.relayId) }
                    if (shouldMarkLost) {
                        heldDraftReconciler.markAllLostForRelay(s.relayId)
                    }
                    if (_currentRoute.value is OnboardingRoute || _currentRoute.value is PairRoute || _currentRoute.value is ScanRoute) {
                        _currentRoute.value = AgentsRoute
                        storeLock.withLock { backStack.clear() }
                    }
                    startSocketConnection()
                    refreshAll()
                } else {
                    if (_currentRoute.value is MeshRoute) {
                        sendMeshUnsubscribe()
                    }
                    stopSocketConnection()
                    storeLock.withLock { backStack.clear() }
                    _currentRoute.value = OnboardingRoute
                }
            }
        }
        scope.launch {
            var wasConnected = false
            connState.collect { st ->
                if (st == ConnState.Connected) {
                    wasConnected = true
                    chatDeliveryPolicy.flushOutbox()
                    flushPendingPromptAnswers()
                    if (_currentRoute.value is MeshRoute) {
                        sendMeshSubscribe(_meshState.value.selectedMachineId)
                    }
                } else if (wasConnected) {
                    wasConnected = false
                    val activeIds = storeLock.withLock { activeChatSessions.keys.toList() }
                    val relayId = currentRelayId()
                    activeIds.forEach { id ->
                        heldDraftReconciler.markTransportDropped(relayId, id)
                    }
                }
            }
        }
        scope.launch {
            combine(_machines, _hosts) { ms, hs -> ms to hs }.collect { (ms, hs) ->
                val online = ms.filter { it.hostOnline || hs[it.machineId]?.online == true }
                val curId = _newAgentForm.value.machineId
                if (curId == null && online.isNotEmpty()) {
                    pickNewAgentMachine(online.first().machineId)
                } else if (curId != null && _newAgentForm.value.path.isEmpty()) {
                    val h = hs[curId]
                    if (h != null && h.roots.isNotEmpty()) {
                        val root = h.roots.first()
                        val resolvedLauncher = _newAgentForm.value.launcher ?: h.defaultLauncher ?: h.launchers.firstOrNull()
                        _newAgentForm.update {
                            it.copy(
                                path = root,
                                launcher = resolvedLauncher,
                                backend = it.backend ?: h.defaultBackend,
                            )
                        }
                        loadHostDirs(curId, root)
                        val normalizedLauncher = resolvedLauncher?.trim()?.lowercase()
                        if (normalizedLauncher == "agy" || normalizedLauncher == "antigravity") {
                            loadNewAgentAgyCatalog(refresh = false)
                        }
                    }
                }
            }
        }
        scope.launch {
            _agents.collect { agents ->
                val switching = _switchingSessionAgents.value
                if (switching.isEmpty()) return@collect
                val onlineIds =
                    agents
                        .asSequence()
                        .filter { it.online }
                        .map { it.agentId }
                        .toSet()
                switching.filterNot { it in onlineIds }.forEach(::clearSessionSwitching)
            }
        }
        scope.launch {
            wsClient.messages.collect { env ->
                handleIncomingEnvelope(env)
            }
        }
    }

    fun consumeActionMessage() {
        _actionMessage.value = null
    }

    fun sendAppHello() {
        val s = secrets.current() ?: return
        wsClient.send(
            Envelope.of(
                MsgType.APP_HELLO,
                AppHello(
                    deviceId = s.deviceId,
                    app = AppInfo(version = appVersion),
                    caps = E2eContentHub.advertisedCaps(),
                ),
                id = newId(),
            ),
        )
    }

    private fun syncAgentPromptCounts(prompts: List<Prompt> = _openPrompts.value) {
        val counts = prompts.groupingBy { it.agentId }.eachCount()
        _agents.update { list ->
            list.map { a ->
                val count = counts[a.agentId] ?: 0
                if (a.openPromptCount == count) a else a.copy(openPromptCount = count)
            }
        }
    }

    private fun handleIncomingEnvelope(env: Envelope) {
        when (env.t) {
            MsgType.APP_WELCOME -> {
                val welcome = runCatching { env.body<AppWelcome>() }.getOrNull() ?: return
                _machines.value = welcome.machines
                _openPrompts.value = welcome.openPrompts
                val counts = welcome.openPrompts.groupingBy { it.agentId }.eachCount()
                val isRexAgent: (AgentSummary) -> Boolean = {
                    it.agentId.contains(":rex:") || it.herdr?.paneId?.startsWith("block:") == true
                }
                val isHerdrAgent: (AgentSummary) -> Boolean = {
                    !isRexAgent(it) && (it.herdr != null || it.agentId.contains(":herdr:"))
                }
                val onlineRexMachines =
                    welcome.agents
                        .filter { it.online && isRexAgent(it) }
                        .map { it.machineId }
                        .toSet()
                val onlineHerdrMachines =
                    welcome.agents
                        .filter { it.online && isHerdrAgent(it) }
                        .map { it.machineId }
                        .toSet()
                val (staleHerdr, liveAgents) =
                    welcome.agents.partition {
                        !it.online &&
                            (
                                (isRexAgent(it) && it.machineId in onlineRexMachines) ||
                                    (isHerdrAgent(it) && it.machineId in onlineHerdrMachines)
                            )
                    }
                val prevById = _agents.value.associateBy { it.agentId }
                val transitionedToDone = mutableSetOf<String>()
                val clearedFallback = mutableSetOf<String>()
                _agents.value =
                    liveAgents.map { raw ->
                        val a = raw.normalized()
                        val prev = prevById[a.agentId]
                        if (a.status == AgentStatus.WORKING || a.status == AgentStatus.COMPACTING) {
                            clearedFallback.add(a.agentId)
                        } else if (
                            a.lastDoneSeq == null &&
                            a.status == AgentStatus.DONE &&
                            (prev?.status == AgentStatus.WORKING || prev?.status == AgentStatus.COMPACTING)
                        ) {
                            transitionedToDone.add(a.agentId)
                        }
                        val count = counts[a.agentId] ?: a.openPromptCount
                        val isActive = a.status == AgentStatus.WORKING || a.status == AgentStatus.COMPACTING
                        val activeTask = a.activeTask ?: if (isActive) prev?.activeTask else null
                        val todoCompleted =
                            if (a.todoTotal > 0) {
                                a.todoCompleted
                            } else if (isActive) {
                                (prev?.todoCompleted ?: 0)
                            } else {
                                0
                            }
                        val todoTotal =
                            if (a.todoTotal > 0) {
                                a.todoTotal
                            } else if (isActive) {
                                (prev?.todoTotal ?: 0)
                            } else {
                                0
                            }
                        a.copy(
                            openPromptCount = count,
                            activeTask = activeTask,
                            todoCompleted = todoCompleted,
                            todoTotal = todoTotal,
                        )
                    }
                val liveIds = liveAgents.mapTo(HashSet()) { it.agentId }
                localFallbackDoneAgents.update { current ->
                    ((current intersect liveIds) - clearedFallback) + transitionedToDone
                }
                val openIds = welcome.openPrompts.mapTo(HashSet()) { it.promptId }
                _deferredPromptIds.update { current -> current.filterTo(LinkedHashSet()) { it in openIds } }
                if (staleHerdr.isNotEmpty()) {
                    scope.launch {
                        staleHerdr.forEach { stale ->
                            wsClient.request(Envelope.of(MsgType.AGENT_FORGET, AgentRef(stale.agentId), id = newId()))
                        }
                    }
                }
            }

            MsgType.MACHINES_UPDATE -> {
                val upd = runCatching { env.body<MachinesUpdate>() }.getOrNull() ?: return
                _machines.update { current ->
                    val map = current.associateBy { it.machineId }.toMutableMap()
                    upd.remove.forEach { map.remove(it) }
                    upd.upsert.forEach { map[it.machineId] = it }
                    map.values.toList()
                }
            }

            MsgType.AGENTS_UPDATE -> {
                val upd = runCatching { env.body<AgentsUpdate>() }.getOrNull() ?: return
                val counts = _openPrompts.value.groupingBy { it.agentId }.eachCount()
                val transitionedToDone = mutableSetOf<String>()
                val clearedFallback = mutableSetOf<String>()
                _agents.update { current ->
                    val map = current.associateBy { it.agentId }.toMutableMap()
                    upd.remove.forEach {
                        map.remove(it)
                        clearedFallback.add(it)
                    }
                    upd.upsert.forEach { raw ->
                        val a = raw.normalized()
                        val prev = map[a.agentId]
                        if (a.status == AgentStatus.WORKING || a.status == AgentStatus.COMPACTING) {
                            clearedFallback.add(a.agentId)
                        } else if (
                            a.lastDoneSeq == null &&
                            a.status == AgentStatus.DONE &&
                            (prev?.status == AgentStatus.WORKING || prev?.status == AgentStatus.COMPACTING)
                        ) {
                            transitionedToDone.add(a.agentId)
                        }
                        val count = counts[a.agentId] ?: a.openPromptCount
                        val isActive = a.status == AgentStatus.WORKING || a.status == AgentStatus.COMPACTING
                        val activeTask = a.activeTask ?: if (isActive) prev?.activeTask else null
                        val todoCompleted =
                            if (a.todoTotal > 0) {
                                a.todoCompleted
                            } else if (isActive) {
                                (prev?.todoCompleted ?: 0)
                            } else {
                                0
                            }
                        val todoTotal =
                            if (a.todoTotal > 0) {
                                a.todoTotal
                            } else if (isActive) {
                                (prev?.todoTotal ?: 0)
                            } else {
                                0
                            }
                        map[a.agentId] =
                            a.copy(
                                openPromptCount = count,
                                activeTask = activeTask,
                                todoCompleted = todoCompleted,
                                todoTotal = todoTotal,
                            )
                    }
                    map.values.toList()
                }
                if (clearedFallback.isNotEmpty() || transitionedToDone.isNotEmpty()) {
                    localFallbackDoneAgents.update { current -> (current - clearedFallback) + transitionedToDone }
                }
            }

            MsgType.PROMPT_OPENED -> {
                val prompt = runCatching { env.body<Prompt>() }.getOrNull() ?: return
                _openPrompts.update { list ->
                    list.filterNot { it.promptId == prompt.promptId } + prompt
                }
                syncAgentPromptCounts()
            }

            MsgType.PROMPT_RESOLVED -> {
                val resolved = runCatching { env.body<PromptResolved>() }.getOrNull() ?: return
                storeLock.withLock { pendingPromptAnswers.remove(resolved.promptId) }
                _openPrompts.update { list ->
                    list.filterNot { it.promptId == resolved.promptId }
                }
                _deferredPromptIds.update { current -> current - resolved.promptId }
                syncAgentPromptCounts()
                if (_activePromptId.value == resolved.promptId) {
                    _promptSheetState.value = PromptSheetChromeState.AlreadyResolved
                }
            }

            MsgType.HOSTS_UPDATE -> {
                val upd = runCatching { env.body<HostsUpdate>() }.getOrNull() ?: return
                _hosts.update { current ->
                    val map = current.toMutableMap()
                    upd.remove.forEach { map.remove(it) }
                    upd.upsert.forEach { map[it.machineId] = it }
                    map
                }
            }

            MsgType.MESH_SNAPSHOT, MsgType.MESH_UPDATE -> {
                val snap = runCatching { env.body<MeshSnapshot>() }.getOrNull() ?: return
                applyMeshSnapshot(snap)
            }

            MsgType.MESH_COMM -> {
                val comm =
                    runCatching { env.body<MeshCommEvent>().comm }
                        .recoverCatching { env.body<MeshComm>() }
                        .getOrNull() ?: return
                onIncomingMeshComm(comm)
            }
        }
    }

    fun openSystemSettings() {
        onOpenSystemSettingsPlatform?.invoke()
    }

    fun copySensitiveText(text: String): Boolean {
        val handler = onCopySensitiveTextPlatform ?: return false
        handler(text)
        return true
    }

    fun dispose() {
        flushAllPendingDrafts()
        if (_currentRoute.value is MeshRoute) {
            sendMeshUnsubscribe()
        }
        storeLock.withLock {
            meshRefreshJob?.cancel()
            meshRefreshJob = null
            meshBubbleCleanupJob?.cancel()
            meshBubbleCleanupJob = null
        }
        unlockJob?.cancel()
        unlockJob = null
        if (E2eContentHub.onDirectoryUsable === directoryUsableHandler) {
            E2eContentHub.onDirectoryUsable = null
        }
        stopSocketConnection()
        chatSessions.clear()
        storeLock.withLock {
            activeChatSessions.clear()
            pendingPromptAnswers.clear()
            queueCollectorJobs.values.forEach { it.cancel() }
            queueCollectorJobs.clear()
            queueFlows.clear()
            sessionWatcherJobs.values.forEach { it.cancel() }
            sessionWatcherJobs.clear()
            draftDebounceJobs.values.forEach { it.cancel() }
            draftDebounceJobs.clear()
            pendingDraftWrites.clear()
            sessionSwitchTimeoutJobs.values.forEach { it.cancel() }
            sessionSwitchTimeoutJobs.clear()
        }
        _switchingSessionAgents.value = emptySet()
        _sendingAgents.value = emptySet()
        onDisposePlatform()
    }

    // ───────────────────────────── Navigation ─────────────────────────────

    fun navigateTo(route: Any) {
        val current = _currentRoute.value
        if (current != route) {
            if (current is MeshRoute && route !is MeshRoute) {
                sendMeshUnsubscribe()
            }
            if (current !is ChatRoute || route !is ChatRoute) {
                storeLock.withLock { backStack.add(current) }
            }
            _currentRoute.value = route
        }
        when (route) {
            is MeshRoute -> refreshMesh()
            is DevicesRoute -> loadDevices()
            is AddMachineRoute -> generatePairCode()
            is NewAgentRoute -> initNewAgentForm()
            is ArchivedAgentsRoute -> loadArchived()
            is ChatRoute -> _interactiveUnavailable.value = false
        }
    }

    fun onAppBackgrounded() {
        backgroundedMark = monotonicTimeSource.markNow()
        wasBackgrounded = true
        flushAllPendingDrafts()
        stopSocketConnection()
    }

    fun onAppForegrounded() {
        val bgMark = backgroundedMark
        val resumedFromBackground = wasBackgrounded
        backgroundedMark = null
        wasBackgrounded = false
        secrets.reloadIfNeeded()
        if (E2eContentHub.current() == null) {
            installE2eHubIfSupported()
        }
        val hasSession = secrets.current() != null
        if (_settings.value.appLock && hasSession && bgMark != null) {
            if (bgMark.elapsedNow().inWholeMilliseconds > APP_LOCK_TIMEOUT_MS) {
                _isAppLocked.value = true
                _appLockMessage.value = null
            }
        }
        if (hasSession) {
            if (resumedFromBackground) {
                startSocketConnection()
            } else {
                startSocketConnection()
                forceRetrySocketConnection()
            }
            refreshAll()
        }
    }

    fun unlockApp() {
        if (unlockJob?.isActive == true) return
        unlockJob =
            scope.launch {
                _appLockMessage.value = null
                when (biometricAuthorizer.authenticate("Desbloquear RemotePi")) {
                    BiometricAuthResult.OK -> {
                        _isAppLocked.value = false
                    }
                    BiometricAuthResult.FAILED -> {
                        _appLockMessage.value = "Desbloqueo cancelado"
                    }
                    BiometricAuthResult.UNAVAILABLE -> {
                        _isAppLocked.value = true
                        _appLockMessage.value = "Configura Face ID, Touch ID o código para desbloquear"
                    }
                }
            }
    }

    fun loadArchived(before: Long? = null) {
        if (before != null && _archivedLoading.value) return
        _archivedLoading.value = true
        if (before == null) {
            _archivedError.value = null
        }
        scope.launch {
            try {
                val req = AgentArchivedRequest(before = before, limit = 30)
                val reply = wsClient.request(Envelope.of(MsgType.AGENT_ARCHIVED, req, id = newId()))
                when (reply) {
                    is WsReply.Ok -> {
                        val res = runCatching { reply.envelope.body<AgentArchivedList>() }.getOrNull()
                        if (res != null) {
                            _archivedAgents.update { prev ->
                                if (before == null) {
                                    res.agents.distinctBy { it.agentId }
                                } else {
                                    (prev + res.agents).distinctBy { it.agentId }
                                }
                            }
                            _archivedNextBefore.value = res.nextBefore
                        } else {
                            _archivedError.value = "Respuesta inválida del relay"
                        }
                    }
                    is WsReply.Error -> {
                        _archivedError.value = reply.message.ifEmpty { reply.code }
                    }
                    WsReply.Timeout -> {
                        _archivedError.value = "Tiempo de espera agotado"
                    }
                    WsReply.NotConnected -> {
                        _archivedError.value = "Sin conexión con el relay"
                    }
                }
            } finally {
                _archivedLoading.value = false
            }
        }
    }

    fun loadMoreArchived() {
        val next = _archivedNextBefore.value ?: return
        if (_archivedLoading.value) return
        loadArchived(next)
    }

    fun purgeArchived(agentId: String) {
        scope.launch {
            when (val reply = wsClient.request(Envelope.of(MsgType.AGENT_PURGE, AgentRef(agentId), id = newId()))) {
                is WsReply.Ok -> {
                    _archivedAgents.update { list -> list.filterNot { it.agentId == agentId } }
                    cleanupAgentOrphans(agentId)
                }
                is WsReply.Error -> {
                    _archivedError.value = reply.message.ifEmpty { "No se pudo eliminar" }
                }
                else -> {
                    _archivedError.value = "No se pudo eliminar"
                }
            }
        }
    }

    private suspend fun cleanupAgentOrphans(agentId: String) {
        val relayId = currentRelayId()
        chatSessions.release(agentId)
        storeLock.withLock {
            chatHistoryStore.remove(agentId)
            draftDebounceJobs.remove(agentId)?.cancel()
            pendingDraftWrites.remove(agentId)
            drafts.remove(agentId)
            draftFlows[agentId]?.value = ""
            draftFlows.remove(agentId)
            queueCollectorJobs.remove(agentId)?.cancel()
            queueFlows[agentId]?.value = emptyList()
            queueFlows.remove(agentId)
            sessionWatcherJobs.remove(agentId)?.cancel()
            historySnapshotGenerations.remove(agentId)
            sessionSwitchTimeoutJobs.remove(agentId)?.cancel()
            suppressedAutoFlushAgents.remove(agentId)
            _switchingSessionAgents.value = _switchingSessionAgents.value - agentId
            _sendingAgents.value = _sendingAgents.value - agentId
        }
        localFallbackDoneAgents.update { it - agentId }
        agentSeenById.update { it - agentId }
        runCatching { draftStore.delete(relayId, agentId) }
        runCatching { heldDraftStore.clearAgent(relayId, agentId) }
        runCatching { agentSeenStore.delete(relayId, agentId) }
        runCatching { chatQueueStore.clearAgent(relayId, agentId) }
    }

    fun selectTab(tab: AppTab) {
        val leavingMesh = _currentRoute.value is MeshRoute && tab != AppTab.MESH
        storeLock.withLock { backStack.clear() }
        _currentRoute.value = tab.route
        if (leavingMesh) {
            sendMeshUnsubscribe()
        }
        if (tab == AppTab.MESH) {
            refreshMesh()
        }
    }

    fun navigateBack(): Boolean {
        val previous = storeLock.withLock { backStack.removeLastOrNull() } ?: return false
        val leavingMesh = _currentRoute.value is MeshRoute && previous !is MeshRoute
        _currentRoute.value = previous
        if (leavingMesh) {
            sendMeshUnsubscribe()
        }
        return true
    }

    // ───────────────────────────── Onboarding & Pairing ─────────────────────────────

    fun clearPairError() {
        _pairState.update { it.copy(error = null) }
    }

    fun pair(
        url: String,
        code: String,
        endpointKind: String = Session.ENDPOINT_RELAY,
        fingerprint: String? = null,
    ) {
        if (_pairState.value.busy) return
        _pairState.value = PairUiState(busy = true)
        scope.launch {
            when (val res = sessionPolicy.pair(url, code, endpointKind, fingerprint)) {
                is PairResult.Success -> {
                    settingsStore.setOnboardingDone(true)
                    _isAppLocked.value = false
                    _appLockMessage.value = null
                    _pairState.value = PairUiState(done = true)
                    storeLock.withLock { backStack.clear() }
                    _currentRoute.value = AgentsRoute
                }

                is PairResult.Failure -> {
                    _pairState.value = PairUiState(error = res.message)
                }
            }
        }
    }

    fun onQrScanned(raw: String) {
        val parsed = parsePairingQr(raw)
        if (parsed != null) {
            val route =
                PairRoute(
                    url = parsed.url,
                    code = parsed.code,
                    endpointKind = parsed.endpointKind,
                    fingerprint = parsed.fingerprint,
                )
            _currentRoute.value = route
            if (secrets.current() == null) {
                pair(parsed.url, parsed.code, parsed.endpointKind, parsed.fingerprint)
            }
        } else {
            _pairState.value = PairUiState(error = "Código QR no reconocido")
            _currentRoute.value = PairRoute()
        }
    }

    // ───────────────────────────── Agents & Prompts ─────────────────────────────

    fun refreshAll() {
        secrets.current() ?: return
        retrySocketConnection()
        if (isSocketConnected()) {
            sendAppHello()
        }
        scope.launch {
            refreshingAgents.value = true
            try {
                when (val mRes = httpClient.machines()) {
                    is ApiResult.Ok -> {
                        _machines.value = mRes.value
                        runCatching {
                            val body =
                                RpJson
                                    .encodeToJsonElement(
                                        MachinesUpdate.serializer(),
                                        MachinesUpdate(upsert = mRes.value),
                                    ).jsonObject
                            E2eContentHub.observe(MsgType.MACHINES_UPDATE, body)
                        }
                    }
                    else -> {}
                }
                when (val pRes = httpClient.openPrompts()) {
                    is ApiResult.Ok -> _openPrompts.value = pRes.value
                    else -> {}
                }
                syncAgentPromptCounts()
            } finally {
                refreshingAgents.value = false
            }
        }
    }

    fun selectContext(context: String) {
        scope.launch { settingsStore.setSelectedContext(context) }
    }

    fun requestForgetAgent(agentId: String) {
        _pendingForgetAgentId.value = agentId
        _actionMessage.value = null
    }

    fun cancelForgetAgent() {
        _pendingForgetAgentId.value = null
    }

    fun confirmForgetAgent(
        removeWorktree: Boolean = false,
        onClosed: () -> Unit = {},
    ) {
        val agentId = _pendingForgetAgentId.value ?: return
        _pendingForgetAgentId.value = null
        closeOrForgetAgent(agentId, removeWorktree = removeWorktree, onClosed = onClosed)
    }

    fun forgetAgent(agentId: String) {
        closeOrForgetAgent(agentId)
    }

    fun closeOrQuitAgent(agentId: String) {
        closeOrForgetAgent(agentId)
    }

    fun cleanWorktree(agent: AgentSummary?) {
        if (agent == null || !isManagedWorktreePath(agent.cwd)) return
        scope.launch {
            removeManagedWorktreeIfRequested(agent, removeWorktree = true)
        }
    }

    private suspend fun removeManagedWorktreeIfRequested(
        target: AgentSummary?,
        removeWorktree: Boolean,
    ) {
        if (!removeWorktree || target == null || !isManagedWorktreePath(target.cwd)) return
        val cwd = target.cwd.orEmpty()
        val reply =
            wsClient.request(
                Envelope.of(
                    MsgType.HOST_WORKTREE_REMOVE,
                    HostWorktreeRemove(machineId = target.machineId, path = cwd, force = false),
                    id = newId(),
                ),
                timeoutMs = 15_000,
            )
        val wtNotice =
            when (reply) {
                is WsReply.Ok ->
                    runCatching { reply.envelope.body<HostWorktreeRemoveResult>() }.fold(
                        onSuccess = { res ->
                            when {
                                res.ok -> "Worktree eliminado"
                                res.dirty -> "Worktree conservado: tiene cambios sin commitear"
                                else -> res.error ?: "No se pudo eliminar el worktree"
                            }
                        },
                        onFailure = { "Worktree conservado: respuesta inválida" },
                    )
                is WsReply.Error -> "Worktree conservado: ${reply.message.ifBlank { reply.code }}"
                WsReply.Timeout -> "Worktree conservado: tiempo de espera agotado"
                WsReply.NotConnected -> "Worktree conservado: sin conexión con el relay"
            }
        _actionMessage.value = wtNotice
    }

    private fun closeOrForgetAgent(
        agentId: String,
        removeWorktree: Boolean = false,
        onClosed: () -> Unit = {},
    ) {
        scope.launch {
            val ref = AgentRef(agentId)
            val target = _agents.value.firstOrNull { it.agentId == agentId }
            val targetPaneId = target?.herdr?.paneId
            val sharedActivePane =
                target != null &&
                    !target.online &&
                    !targetPaneId.isNullOrBlank() &&
                    _agents.value.any { other ->
                        other.agentId != agentId &&
                            other.machineId == target.machineId &&
                            other.online &&
                            other.herdr?.paneId == targetPaneId
                    }
            if (sharedActivePane) {
                when (wsClient.request(Envelope.of(MsgType.AGENT_FORGET, ref, id = newId()))) {
                    is WsReply.Ok -> {
                        _agents.update { list -> list.filterNot { it.agentId == agentId } }
                        cleanupAgentOrphans(agentId)
                        removeManagedWorktreeIfRequested(target, removeWorktree)
                        onClosed()
                    }
                    else -> {
                        _actionMessage.value = "No se pudo archivar el agente"
                    }
                }
                return@launch
            }
            when (val reply = wsClient.request(Envelope.of(MsgType.AGENT_CLOSE, ref, id = newId()))) {
                is WsReply.Ok -> {
                    _agents.update { list -> list.filterNot { it.agentId == agentId } }
                    cleanupAgentOrphans(agentId)
                    removeManagedWorktreeIfRequested(target, removeWorktree)
                    onClosed()
                }

                is WsReply.Error -> {
                    if (reply.code == ErrorCodes.NOT_FOUND) {
                        _agents.update { list -> list.filterNot { it.agentId == agentId } }
                        cleanupAgentOrphans(agentId)
                        removeManagedWorktreeIfRequested(target, removeWorktree)
                        onClosed()
                    } else if (reply.code == ErrorCodes.AGENT_CLOSE_UNSUPPORTED) {
                        when (wsClient.request(Envelope.of(MsgType.AGENT_FORGET, ref, id = newId()))) {
                            is WsReply.Ok -> {
                                _agents.update { list -> list.filterNot { it.agentId == agentId } }
                                cleanupAgentOrphans(agentId)
                                _actionMessage.value = "No había un panel de terminal vinculado; el historial quedó archivado."
                                removeManagedWorktreeIfRequested(target, removeWorktree)
                                onClosed()
                            }

                            else -> {
                                _actionMessage.value = "No se pudo archivar el agente"
                            }
                        }
                    } else {
                        _actionMessage.value =
                            if (reply.message.isBlank()) {
                                "No se pudo cerrar el agente"
                            } else {
                                "No se pudo cerrar el agente: ${reply.message}"
                            }
                    }
                }

                WsReply.Timeout -> {
                    _actionMessage.value = "Tiempo de espera agotado al cerrar el agente"
                }

                WsReply.NotConnected -> {
                    _actionMessage.value = "Sin conexión con el relay"
                }
            }
        }
    }

    fun quitAgent(
        session: ChatSession,
        onDone: () -> Unit = { navigateBack() },
    ) {
        scope.launch {
            session.send("/quit", emptyList(), Delivery.AUTO, DeliveryMethod.AUTO, asCommand = true)
            onDone()
        }
    }

    fun resumeAgent(agent: AgentSummary) {
        val cwd = agent.cwd ?: return
        val host = _hosts.value[agent.machineId]
        val effectiveBackend =
            host?.defaultBackend ?: when {
                host?.backends?.herdr != null -> "herdr"
                host?.backends?.rex != null -> "rex"
                else -> null
            }
        val target = if (effectiveBackend == "herdr") HerdrTarget(type = "workspace") else null
        scope.launch {
            val reply =
                wsClient.request(
                    Envelope.of(
                        MsgType.HOST_SPAWN,
                        HostSpawn(
                            machineId = agent.machineId,
                            cwd = cwd,
                            name = agent.sessionName,
                            launcher =
                                agent.launcher?.let {
                                    if (
                                        it.equals("gentle-shell-desktop", ignoreCase = true) ||
                                        it.equals("gentle-shell-server", ignoreCase = true)
                                    ) {
                                        "gentle-shell"
                                    } else {
                                        it
                                    }
                                } ?: host?.defaultLauncher,
                            backend = effectiveBackend,
                            herdrTarget = target,
                            sessionId = agent.agentId.substringAfter(':', agent.agentId),
                        ),
                    ),
                    timeoutMs = 30_000,
                )
            when (reply) {
                is WsReply.Ok -> _actionMessage.value = "Agente reanudado en la PC"
                is WsReply.Error -> _actionMessage.value = "No se pudo reanudar: ${reply.message.ifEmpty { reply.code }}"
                else -> _actionMessage.value = "No se pudo reanudar el agente"
            }
        }
    }

    fun openPromptSheet(promptId: String) {
        _activePromptId.value = promptId
        _promptSheetState.value =
            if (_openPrompts.value.any { it.promptId == promptId }) {
                PromptSheetChromeState.Content
            } else {
                PromptSheetChromeState.PromptMissing
            }
        _promptSheetError.value = null
        _promptSheetAuthMessage.value = null
    }

    fun dismissPromptSheet() {
        _activePromptId.value = null
        _promptSheetError.value = null
        _promptSheetAuthMessage.value = null
    }

    fun requiresPromptAuth(prompt: Prompt): Boolean =
        _settings.value.requireUnlockToApprove &&
            (prompt.category == PromptCategory.PERMISSION || prompt.danger == Danger.HIGH)

    fun requiresChatSendAuth(
        agent: AgentSummary?,
        choice: DeliveryChoice,
    ): Boolean =
        when (choice) {
            DeliveryChoice.TYPED -> true
            DeliveryChoice.AUTO, DeliveryChoice.COMMAND ->
                _settings.value.requireUnlockToApprove && agent?.gentleMode == "auto"
            DeliveryChoice.EXTENSION -> false
        }

    fun answerPrompt(
        promptId: String,
        answer: Answer,
    ) {
        val added =
            storeLock.withLock {
                if (promptId in _busyPromptIds.value) {
                    false
                } else {
                    _busyPromptIds.value = _busyPromptIds.value + promptId
                    _busyPromptId.value = promptId
                    true
                }
            }
        if (!added) return
        val prompt = _openPrompts.value.firstOrNull { it.promptId == promptId }
        _promptSheetError.value = null
        _promptSheetAuthMessage.value = null
        scope.launch {
            try {
                if (prompt != null && requiresPromptAuth(prompt)) {
                    when (biometricAuthorizer.authenticate("Confirma tu identidad", prompt.title.take(80))) {
                        BiometricAuthResult.OK -> {}
                        BiometricAuthResult.FAILED -> {
                            _promptSheetAuthMessage.value = "Desbloqueo cancelado"
                            _actionMessage.value = "Desbloqueo cancelado"
                            return@launch
                        }

                        BiometricAuthResult.UNAVAILABLE -> {
                            _promptSheetAuthMessage.value = "Configura un bloqueo de pantalla para aprobar"
                            _actionMessage.value = "Configura un bloqueo de pantalla para aprobar"
                            return@launch
                        }
                    }
                }
                val session = secrets.current()
                val requiresEncryption = session?.isDirect == true || !session?.fingerprint.isNullOrBlank()
                val agentId = prompt?.agentId.orEmpty()
                val machineId =
                    if (agentId.isNotEmpty()) {
                        _agents.value.firstOrNull { it.agentId == agentId }?.machineId
                    } else {
                        null
                    }
                val wireAnswer =
                    when (
                        val sealed =
                            E2eContentHub.sealPromptAnswer(
                                agentId = agentId,
                                promptId = promptId,
                                answer = answer,
                                requiresEncryption = requiresEncryption,
                                machineId = machineId,
                            )
                    ) {
                        is PromptAnswerSealResult.Ready -> sealed.answer
                        is PromptAnswerSealResult.Refused -> {
                            val msg = sealed.reason.userMessage()
                            _promptSheetError.value = msg
                            _actionMessage.value = msg
                            return@launch
                        }
                    }
                val outcome =
                    if (isSocketConnected()) {
                        when (
                            val reply =
                                wsClient.request(
                                    Envelope.of(MsgType.PROMPT_ANSWER, PromptAnswerRequest(promptId, wireAnswer), id = newId()),
                                )
                        ) {
                            is WsReply.Ok -> {
                                val res = runCatching { reply.envelope.body<PromptAnswerResult>() }.getOrNull()
                                when {
                                    res?.alreadyResolved == true -> AnswerOutcome.AlreadyResolved
                                    res?.ok == false && res.reason == "agent_offline_queued" -> AnswerOutcome.Sent
                                    res?.ok == false -> AnswerOutcome.Failed(res.reason ?: "Error")
                                    else -> AnswerOutcome.Sent
                                }
                            }

                            is WsReply.Error -> {
                                if (reply.code == ErrorCodes.CONFLICT) {
                                    AnswerOutcome.AlreadyResolved
                                } else {
                                    httpClient.answerPrompt(promptId, wireAnswer)
                                }
                            }

                            else -> httpClient.answerPrompt(promptId, wireAnswer)
                        }
                    } else {
                        httpClient.answerPrompt(promptId, wireAnswer)
                    }
                when (outcome) {
                    is AnswerOutcome.Sent -> {
                        _openPrompts.update { list -> list.filterNot { it.promptId == promptId } }
                        syncAgentPromptCounts()
                        if (_activePromptId.value == promptId) {
                            _activePromptId.value = null
                        }
                        bus.publish(
                            Envelope.of(
                                MsgType.PROMPT_RESOLVED,
                                PromptResolved(promptId = promptId, by = ResolvedBy.REMOTE, answer = answer),
                            ),
                        )
                    }

                    is AnswerOutcome.AlreadyResolved -> {
                        _openPrompts.update { list -> list.filterNot { it.promptId == promptId } }
                        syncAgentPromptCounts()
                        if (_activePromptId.value == promptId) {
                            _promptSheetState.value = PromptSheetChromeState.AlreadyResolved
                        }
                        bus.publish(
                            Envelope.of(
                                MsgType.PROMPT_RESOLVED,
                                PromptResolved(promptId = promptId, by = ResolvedBy.REMOTE),
                            ),
                        )
                    }

                    is AnswerOutcome.Queued -> {
                        enqueuePendingPromptAnswer(promptId, wireAnswer)
                        if (_activePromptId.value == promptId) {
                            _promptSheetState.value =
                                PromptSheetChromeState.Queued("Sin conexión — respuesta en cola")
                        }
                    }

                    is AnswerOutcome.Failed -> {
                        _promptSheetError.value = outcome.message
                        _actionMessage.value = outcome.message
                    }
                }
            } finally {
                storeLock.withLock {
                    val remaining = _busyPromptIds.value - promptId
                    _busyPromptIds.value = remaining
                    _busyPromptId.value = remaining.firstOrNull()
                }
            }
        }
    }

    private fun enqueuePendingPromptAnswer(
        promptId: String,
        answer: Answer,
    ) {
        storeLock.withLock {
            pendingPromptAnswers.remove(promptId)
            pendingPromptAnswers[promptId] = answer
            while (pendingPromptAnswers.size > MAX_PENDING_PROMPT_ANSWERS) {
                val oldestKey = pendingPromptAnswers.keys.firstOrNull() ?: break
                pendingPromptAnswers.remove(oldestKey)
            }
        }
    }

    private suspend fun flushPendingPromptAnswers() {
        val snapshot = storeLock.withLock { pendingPromptAnswers.entries.map { it.key to it.value } }
        if (snapshot.isEmpty()) return
        val session = secrets.current()
        val requiresEncryption = session?.isDirect == true || !session?.fingerprint.isNullOrBlank()
        for ((promptId, answer) in snapshot) {
            val prompt = _openPrompts.value.firstOrNull { it.promptId == promptId }
            val agentId = prompt?.agentId.orEmpty()
            val machineId =
                if (agentId.isNotEmpty()) {
                    _agents.value.firstOrNull { it.agentId == agentId }?.machineId
                } else {
                    null
                }
            val wireAnswer =
                when (
                    val sealed =
                        E2eContentHub.sealPromptAnswer(
                            agentId = agentId,
                            promptId = promptId,
                            answer = answer,
                            requiresEncryption = requiresEncryption,
                            machineId = machineId,
                        )
                ) {
                    is PromptAnswerSealResult.Ready -> sealed.answer
                    is PromptAnswerSealResult.Refused -> {
                        storeLock.withLock { pendingPromptAnswers.remove(promptId) }
                        _actionMessage.value = sealed.reason.userMessage()
                        continue
                    }
                }
            val outcome = httpClient.answerPrompt(promptId, wireAnswer)
            when (outcome) {
                is AnswerOutcome.Sent, is AnswerOutcome.AlreadyResolved -> {
                    storeLock.withLock { pendingPromptAnswers.remove(promptId) }
                    _openPrompts.update { list -> list.filterNot { it.promptId == promptId } }
                    syncAgentPromptCounts()
                    if (_activePromptId.value == promptId) {
                        _activePromptId.value = null
                    }
                    bus.publish(
                        Envelope.of(
                            MsgType.PROMPT_RESOLVED,
                            PromptResolved(
                                promptId = promptId,
                                by = ResolvedBy.REMOTE,
                                answer = if (outcome is AnswerOutcome.Sent) answer else null,
                            ),
                        ),
                    )
                }

                is AnswerOutcome.Failed -> {
                    storeLock.withLock { pendingPromptAnswers.remove(promptId) }
                    _actionMessage.value = outcome.message
                }

                is AnswerOutcome.Queued -> {
                    // Still offline / 5xx: keep queued for the next reconnect.
                    break
                }
            }
        }
    }

    // ───────────────────────────── Chat & Diff ─────────────────────────────

    private fun mapSendErrorCode(errorCode: String): String? =
        when (errorCode) {
            "agent_blocked" -> "El agente espera un diálogo en la terminal; el mensaje quedó en cola"
            "interactive_unavailable" -> "No se pudo teclear en la terminal: el mensaje no autoriza acciones en Auto"
            "herdr_unavailable" -> "herdr no está disponible en esa PC"
            "e2e_unseal_failed" ->
                "El agente no pudo descifrar el mensaje (clave E2E desfasada o E2E desactivado en la PC). Revisa /rp e2e o re-empareja."
            else -> null
        }

    private fun handleSendErrorCode(errorCode: String) {
        if (errorCode == "interactive_unavailable" || errorCode == "herdr_unavailable") {
            _interactiveUnavailable.value = true
        }
        val mapped = mapSendErrorCode(errorCode)
        if (mapped != null) {
            _actionMessage.value = mapped
            return
        }
        val normalized = errorCode.trim()
        val isGenericReject =
            normalized.isEmpty() ||
                normalized.equals("rejected", ignoreCase = true) ||
                normalized.equals("rechazado", ignoreCase = true)
        _actionMessage.value =
            if (isGenericReject) {
                HeldDraftNotices.DELIVERY_FAILED
            } else {
                "${HeldDraftNotices.DELIVERY_FAILED}: $normalized"
            }
    }

    fun sendChatMessage(
        session: ChatSession,
        text: String,
        choice: DeliveryChoice,
        workingDelivery: String,
        working: Boolean,
        agent: AgentSummary? = _agents.value.firstOrNull { it.agentId == session.agentId },
        onSent: () -> Unit = {},
        onRestoreDraft: (String) -> Unit = {},
        asCommandOverride: Boolean? = null,
        holdDraft: Boolean = true,
    ) = sendChatMessageInternal(
        session = session,
        text = text,
        choice = choice,
        workingDelivery = workingDelivery,
        working = working,
        agent = agent,
        onSent = onSent,
        onRestoreDraft = onRestoreDraft,
        asCommandOverride = asCommandOverride,
        holdDraft = holdDraft,
        skipAuth = false,
    )

    private fun sendChatMessageInternal(
        session: ChatSession,
        text: String,
        choice: DeliveryChoice,
        workingDelivery: String,
        working: Boolean,
        agent: AgentSummary? = _agents.value.firstOrNull { it.agentId == session.agentId },
        onSent: () -> Unit = {},
        onRestoreDraft: (String) -> Unit = {},
        asCommandOverride: Boolean? = null,
        holdDraft: Boolean = true,
        skipAuth: Boolean = false,
        alreadyClaimed: Boolean = false,
    ) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            if (alreadyClaimed) {
                storeLock.withLock { _sendingAgents.value = _sendingAgents.value - session.agentId }
            }
            return
        }
        val isSlash = trimmed.startsWith("/")
        val asCommand = asCommandOverride ?: (isSlash && (choice == DeliveryChoice.COMMAND || choice == DeliveryChoice.AUTO))
        val method =
            when (choice) {
                DeliveryChoice.TYPED -> DeliveryMethod.INTERACTIVE
                DeliveryChoice.EXTENSION -> DeliveryMethod.API
                else -> DeliveryMethod.AUTO
            }
        val delivery = if (working) workingDelivery else Delivery.AUTO
        if (!alreadyClaimed) {
            val claimed =
                storeLock.withLock {
                    if (session.agentId in _sendingAgents.value) {
                        false
                    } else {
                        suppressedAutoFlushAgents.remove(session.agentId)
                        _sendingAgents.value = _sendingAgents.value + session.agentId
                        true
                    }
                }
            if (!claimed) return
        }
        flushPendingDraft(session.agentId)
        scope.launch {
            try {
                if (!skipAuth && requiresChatSendAuth(agent, choice)) {
                    when (biometricAuthorizer.authenticate("Enviar como tecleado", "Este mensaje autoriza acciones en modo Auto")) {
                        BiometricAuthResult.OK -> {}
                        BiometricAuthResult.UNAVAILABLE -> {
                            _actionMessage.value = "Configura un bloqueo de pantalla para enviar como tecleado"
                            return@launch
                        }

                        BiometricAuthResult.FAILED -> {
                            _actionMessage.value = "Desbloqueo cancelado"
                            return@launch
                        }
                    }
                }
                val clientMsgId = newId()
                if (holdDraft) {
                    heldDraftReconciler.holdBeforeSend(
                        relayId = currentRelayId(),
                        agentId = session.agentId,
                        clientMsgId = clientMsgId,
                        text = text,
                        visibleItems = session.state.value.items,
                        now = currentTimeMillis(),
                    )
                }
                onSent()
                _interactiveUnavailable.value = false
                when (
                    val res =
                        session.send(
                            text = trimmed,
                            delivery = delivery,
                            method = method,
                            asCommand = asCommand,
                            clientMsgId = clientMsgId,
                        )
                ) {
                    is SendResult.Failed -> {
                        if (holdDraft) {
                            val reconciled = heldDraftReconciler.onSendResult(clientMsgId, res)
                            if (reconciled.hasRestored) {
                                restoreRestoredDrafts(
                                    agentId = session.agentId,
                                    restoredTexts = reconciled.restoredTexts,
                                    notice = null,
                                    onRestoreDraft = onRestoreDraft,
                                )
                            }
                        }
                        handleSendErrorCode(res.reason)
                    }

                    is SendResult.Delivered -> {
                        val reconciled = if (holdDraft) heldDraftReconciler.onSendResult(clientMsgId, res) else null
                        if (reconciled != null && reconciled.hasRestored) {
                            restoreRestoredDrafts(
                                agentId = session.agentId,
                                restoredTexts = reconciled.restoredTexts,
                                notice = null,
                                onRestoreDraft = onRestoreDraft,
                            )
                        }
                        val err = res.ack?.error
                        if (!err.isNullOrBlank()) {
                            handleSendErrorCode(err)
                        } else if (res.ack?.isFailure == true) {
                            _actionMessage.value = HeldDraftNotices.DELIVERY_FAILED
                        } else if (res.ack?.disposition == "typed_after_dialog") {
                            _actionMessage.value = "Se enviará al cerrarse el diálogo"
                        }
                    }

                    SendResult.Queued -> {
                        if (holdDraft) {
                            heldDraftReconciler.onSendResult(clientMsgId, SendResult.Queued)
                        }
                    }
                }
            } finally {
                storeLock.withLock {
                    _sendingAgents.value = _sendingAgents.value - session.agentId
                }
            }
        }
    }

    fun deferPrompt(promptId: String) {
        _deferredPromptIds.update { deferPromptId(it, promptId) }
    }

    fun markAgentSeen(
        agentId: String,
        lastSeq: Long? = null,
        lastDoneSeq: Long? = null,
    ) {
        val agent = _agents.value.firstOrNull { it.agentId == agentId }
        val activeState = storeLock.withLock { activeChatSessions[agentId]?.state?.value }
        val existing = agentSeenById.value[agentId]
        val effectiveSeq =
            maxOf(
                lastSeq ?: 0L,
                agent?.lastSeq ?: 0L,
                activeState?.lastSeq ?: 0L,
                existing?.lastSeenSeq ?: 0L,
            )
        val effectiveDoneSeq =
            maxOf(
                lastDoneSeq ?: 0L,
                agent?.lastDoneSeq ?: 0L,
                existing?.lastSeenDoneSeq ?: 0L,
            )
        localFallbackDoneAgents.update { it - agentId }
        val relayId = currentRelayId()
        val now = currentTimeMillis()
        scope.launch {
            agentSeenStore.markSeen(
                relayId = relayId,
                agentId = agentId,
                lastSeenSeq = effectiveSeq,
                lastSeenDoneSeq = effectiveDoneSeq,
                lastSeenAt = now,
            )
        }
    }

    fun openNewAgentWithPrompt(initialPrompt: String) {
        navigateTo(NewAgentRoute)
        val trimmed = initialPrompt.trim()
        if (trimmed.isNotEmpty()) {
            _newAgentForm.update { it.copy(initialPrompt = trimmed) }
        }
    }

    /**
     * Sends a one-shot quick message from Home directly via [chatDeliveryPolicy] + [heldDraftReconciler],
     * enforcing E2E fail-closed sealing and Auto-mode biometric check without requiring a full chat subscription.
     */
    fun sendQuickMessage(
        agentId: String,
        text: String,
        onDone: (Boolean) -> Unit = {},
    ) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            onDone(false)
            return
        }
        val agent = _agents.value.firstOrNull { it.agentId == agentId }
        val isSlash = trimmed.startsWith("/")
        scope.launch {
            if (requiresChatSendAuth(agent, DeliveryChoice.AUTO)) {
                when (biometricAuthorizer.authenticate("Enviar mensaje rápido", "Este mensaje autoriza acciones en modo Auto")) {
                    BiometricAuthResult.OK -> {}
                    BiometricAuthResult.UNAVAILABLE -> {
                        _actionMessage.value = "Configura un bloqueo de pantalla para enviar en modo Auto"
                        onDone(false)
                        return@launch
                    }

                    BiometricAuthResult.FAILED -> {
                        _actionMessage.value = "Desbloqueo cancelado"
                        onDone(false)
                        return@launch
                    }
                }
            }
            _quickSendBusy.value = true
            try {
                val clientMsgId = newId()
                val existingSession = storeLock.withLock { activeChatSessions[agentId] }
                val baselineItems = existingSession?.state?.value?.items ?: cachedChatState(agentId)?.items.orEmpty()
                heldDraftReconciler.holdBeforeSend(
                    relayId = currentRelayId(),
                    agentId = agentId,
                    clientMsgId = clientMsgId,
                    text = trimmed,
                    visibleItems = baselineItems,
                    now = currentTimeMillis(),
                )
                val res =
                    if (existingSession != null) {
                        existingSession.send(
                            text = trimmed,
                            delivery = Delivery.AUTO,
                            method = DeliveryMethod.AUTO,
                            asCommand = isSlash,
                            clientMsgId = clientMsgId,
                        )
                    } else {
                        var scratch = cachedChatState(agentId) ?: ChatState()
                        chatDeliveryPolicy.send(
                            agentId = agentId,
                            getState = { scratch },
                            updateState = { transform -> scratch = transform(scratch) },
                            text = trimmed,
                            delivery = Delivery.AUTO,
                            method = DeliveryMethod.AUTO,
                            asCommand = isSlash,
                            clientMsgId = clientMsgId,
                        )
                    }
                when (res) {
                    is SendResult.Failed -> {
                        heldDraftReconciler.onSendResult(clientMsgId, res)
                        handleSendErrorCode(res.reason)
                        onDone(false)
                    }

                    is SendResult.Delivered -> {
                        heldDraftReconciler.onSendResult(clientMsgId, res)
                        val err = res.ack?.error
                        if (!err.isNullOrBlank()) {
                            handleSendErrorCode(err)
                            onDone(false)
                        } else if (res.ack?.isFailure == true) {
                            _actionMessage.value = HeldDraftNotices.DELIVERY_FAILED
                            onDone(false)
                        } else {
                            _actionMessage.value = "Mensaje enviado"
                            onDone(true)
                        }
                    }

                    SendResult.Queued -> {
                        heldDraftReconciler.onSendResult(clientMsgId, SendResult.Queued)
                        _actionMessage.value = "Mensaje en cola para enviar al reconectar"
                        onDone(true)
                    }
                }
            } finally {
                _quickSendBusy.value = false
            }
        }
    }

    fun switchToNormal(session: ChatSession) {
        scope.launch {
            _interactiveUnavailable.value = false
            val res =
                session.send(
                    text = "/gentle:mode normal",
                    delivery = Delivery.AUTO,
                    method = DeliveryMethod.API,
                    asCommand = true,
                )
            when (res) {
                is SendResult.Failed -> {
                    when (res.reason) {
                        "agent_blocked", "interactive_unavailable", "herdr_unavailable" -> handleSendErrorCode(res.reason)
                        else -> _actionMessage.value = "No se pudo cambiar a modo Normal: ${res.reason}"
                    }
                }
                else -> {}
            }
        }
    }

    fun openDiffSheet(
        agent: AgentSummary?,
        targetFile: String? = null,
    ) {
        val target = agent ?: return
        val cwd = target.cwd ?: return
        _diffResult.value = null
        _selectedDiffFile.value = targetFile
        _showDiffSheet.value = true
        _diffLoading.value = true
        scope.launch {
            try {
                when (
                    val reply =
                        wsClient.request(
                            Envelope.of(MsgType.HOST_GIT_DIFF, HostGitDiff(machineId = target.machineId, cwd = cwd, path = targetFile)),
                        )
                ) {
                    is WsReply.Ok -> {
                        val diff = runCatching { reply.envelope.body<HostGitDiffResult>() }.getOrNull()
                        if (diff != null) {
                            _diffResult.value = diff
                            _selectedDiffFile.value = targetFile ?: diff.files.firstOrNull()?.path
                        } else {
                            _actionMessage.value = "Respuesta inválida al cargar cambios"
                        }
                    }

                    is WsReply.Error -> {
                        _actionMessage.value =
                            if (reply.message.isNotBlank()) {
                                "No se pudo cargar el diff: ${reply.message}"
                            } else {
                                "No se pudo cargar el diff: ${reply.code}"
                            }
                    }

                    WsReply.Timeout -> {
                        _actionMessage.value = "Tiempo de espera agotado al cargar cambios"
                    }

                    WsReply.NotConnected -> {
                        _actionMessage.value = "Sin conexión con el relay"
                    }
                }
            } finally {
                _diffLoading.value = false
            }
        }
    }

    fun selectDiffFile(path: String) {
        _selectedDiffFile.value = path
    }

    fun discardDiffFile(
        agent: AgentSummary?,
        path: String,
    ) {
        val target = agent ?: return
        val cwd = target.cwd ?: return
        scope.launch {
            when (
                val reply =
                    wsClient.request(
                        Envelope.of(
                            MsgType.HOST_GIT_DISCARD,
                            HostGitDiscard(machineId = target.machineId, cwd = cwd, path = path),
                            id = newId(),
                        ),
                    )
            ) {
                is WsReply.Ok -> openDiffSheet(target)
                is WsReply.Error -> {
                    _actionMessage.value =
                        if (reply.message.isNotBlank()) {
                            "No se pudo descartar: ${reply.message}"
                        } else {
                            "No se pudo descartar: ${reply.code}"
                        }
                }
                WsReply.Timeout -> {
                    _actionMessage.value = "Tiempo de espera agotado al descartar cambios"
                }
                WsReply.NotConnected -> {
                    _actionMessage.value = "Sin conexión con el relay"
                }
            }
        }
    }

    fun dismissDiffSheet() {
        _showDiffSheet.value = false
    }

    /** Downloads a chat media blob (sent or agent image) and verifies optional [expectedSha256]. */
    suspend fun downloadChatImageBytes(
        blobId: String,
        expectedSha256: String? = null,
    ): ByteArray? =
        when (val dl = httpClient.downloadBlob(blobId, maxBytes = 10L * 1024 * 1024)) {
            is ApiResult.Ok -> {
                val bytes = dl.value
                val expected = expectedSha256?.trim().orEmpty()
                if (expected.isNotEmpty()) {
                    val actual = withContext(computeDispatcher) { sha256Hex(bytes) }
                    if (!actual.equals(expected, ignoreCase = true)) {
                        null
                    } else {
                        bytes
                    }
                } else {
                    bytes
                }
            }
            else -> null
        }

    suspend fun listAgentFiles(
        agent: AgentSummary?,
        query: String? = null,
    ): Result<List<HostFileEntry>> {
        val target = agent ?: return Result.failure(IllegalStateException("Agente no disponible"))
        if (!target.online || target.redacted) return Result.failure(IllegalStateException("Explorador no disponible"))
        val cwd = target.cwd?.takeIf { it.isNotBlank() } ?: return Result.failure(IllegalStateException("Carpeta no disponible"))
        return when (
            val reply =
                wsClient.request(
                    Envelope.of(
                        MsgType.HOST_FILES_LIST,
                        HostFilesList(target.machineId, cwd, query?.takeIf { it.isNotBlank() }, 60),
                        id = newId(),
                    ),
                    timeoutMs = 12_000L,
                )
        ) {
            is WsReply.Ok ->
                runCatching { reply.envelope.body<HostFilesListResult>().files }
                    .fold(onSuccess = { Result.success(it) }, onFailure = { Result.failure(it) })
            is WsReply.Error -> Result.failure(IllegalStateException(reply.message.ifBlank { reply.code }))
            else -> Result.failure(IllegalStateException("Sin respuesta del host"))
        }
    }

    suspend fun readAgentFile(
        agent: AgentSummary?,
        path: String,
    ): Result<HostFileReadResult> {
        val target = agent ?: return Result.failure(IllegalStateException("Agente no disponible"))
        if (!target.online || target.redacted) return Result.failure(IllegalStateException("Lectura no disponible"))
        val cwd = target.cwd?.takeIf { it.isNotBlank() } ?: return Result.failure(IllegalStateException("Carpeta no disponible"))
        return when (
            val reply =
                wsClient.request(
                    Envelope.of(
                        MsgType.HOST_FILE_READ,
                        HostFileRead(target.machineId, cwd, path, 131_072),
                        id = newId(),
                    ),
                    timeoutMs = 12_000L,
                )
        ) {
            is WsReply.Ok ->
                runCatching { reply.envelope.body<HostFileReadResult>() }
                    .fold(onSuccess = { Result.success(it) }, onFailure = { Result.failure(it) })
            is WsReply.Error -> Result.failure(IllegalStateException(reply.message.ifBlank { reply.code }))
            else -> Result.failure(IllegalStateException("Sin respuesta del host"))
        }
    }

    suspend fun queryAgentMemory(
        agent: AgentSummary?,
        query: String? = null,
        allProjects: Boolean = false,
        limit: Int = 30,
    ): Result<HostMemoryResult> {
        val target = agent ?: return Result.failure(IllegalStateException("Agente no disponible"))
        if (!target.online || target.redacted) return Result.failure(IllegalStateException("Memoria no disponible"))
        val cwd = target.cwd?.takeIf { it.isNotBlank() }
        return when (
            val reply =
                wsClient.request(
                    Envelope.of(
                        MsgType.HOST_MEMORY_QUERY,
                        HostMemoryQuery(
                            machineId = target.machineId,
                            cwd = if (allProjects) null else cwd,
                            allProjects = if (allProjects) true else null,
                            query = query?.trim()?.take(200)?.takeIf { it.isNotBlank() },
                            limit = limit.coerceIn(1, 100),
                        ),
                        id = newId(),
                    ),
                    timeoutMs = 12_000L,
                )
        ) {
            is WsReply.Ok ->
                runCatching { reply.envelope.body<HostMemoryResult>() }
                    .fold(onSuccess = { Result.success(it) }, onFailure = { Result.failure(it) })
            is WsReply.Error -> Result.failure(IllegalStateException(reply.message.ifBlank { reply.code }))
            else -> Result.failure(IllegalStateException("Sin respuesta del host"))
        }
    }

    suspend fun getGentleControlState(agent: AgentSummary?): Result<AgentControlResult> =
        sendGentleControl(agent = agent, action = "get_state")

    suspend fun gentleSessions(req: HostGentleSessionsRequest): Result<HostGentleSessionsResult> =
        when (
            val reply =
                wsClient.request(
                    Envelope.of(MsgType.HOST_GENTLE_SESSIONS, req, id = newId()),
                    timeoutMs = 15_000L,
                )
        ) {
            is WsReply.Ok ->
                runCatching { reply.envelope.body<HostGentleSessionsResult>() }
                    .fold(onSuccess = { Result.success(it) }, onFailure = { Result.failure(it) })
            is WsReply.Error -> Result.failure(IllegalStateException(reply.message.ifBlank { reply.code }))
            else -> Result.failure(IllegalStateException("Sin respuesta del host"))
        }

    suspend fun undoGentleSession(
        machineId: String,
        sessionId: String,
    ): Result<HostGentleSessionsResult> =
        gentleSessions(HostGentleSessionsRequest(machineId = machineId, action = "undo", sessionId = sessionId))

    suspend fun getGentleSessionDetails(
        machineId: String,
        sessionId: String,
        subagentId: String? = null,
    ): Result<HostGentleSessionsResult> =
        gentleSessions(
            HostGentleSessionsRequest(
                machineId = machineId,
                action = "details",
                sessionId = sessionId,
                subagentId = subagentId,
            ),
        )

    suspend fun holdGentleSession(
        machineId: String,
        sessionId: String,
    ): Result<HostGentleSessionsResult> =
        gentleSessions(HostGentleSessionsRequest(machineId = machineId, action = "hold", sessionId = sessionId))

    suspend fun getGentleCloseAsleep(machineId: String): Result<HostGentleSessionsResult> =
        gentleSessions(HostGentleSessionsRequest(machineId = machineId, action = "get_close_asleep"))

    suspend fun setGentleCloseAsleep(
        machineId: String,
        seconds: Int,
    ): Result<HostGentleSessionsResult> =
        gentleSessions(HostGentleSessionsRequest(machineId = machineId, action = "set_close_asleep", seconds = seconds))

    suspend fun restartGentleSessionIfIdle(
        machineId: String,
        sessionId: String,
    ): Result<HostGentleSessionsResult> =
        gentleSessions(
            HostGentleSessionsRequest(
                machineId = machineId,
                action = "restart_if_idle",
                sessionId = sessionId,
            ),
        )

    suspend fun gentleBots(req: HostGentleBotsRequest): Result<HostGentleBotsResult> =
        when (
            val reply =
                wsClient.request(
                    Envelope.of(MsgType.HOST_GENTLE_BOTS, req, id = newId()),
                    timeoutMs = 15_000L,
                )
        ) {
            is WsReply.Ok ->
                runCatching { reply.envelope.body<HostGentleBotsResult>() }
                    .fold(onSuccess = { Result.success(it) }, onFailure = { Result.failure(it) })
            is WsReply.Error -> Result.failure(IllegalStateException(reply.message.ifBlank { reply.code }))
            else -> Result.failure(IllegalStateException("Sin respuesta del host"))
        }

    suspend fun agyCatalog(
        machineId: String,
        refresh: Boolean = false,
    ): Result<HostAgyCatalogResult> =
        when (
            val reply =
                wsClient.request(
                    Envelope.of(
                        MsgType.HOST_AGY_CATALOG,
                        HostAgyCatalogRequest(machineId = machineId, refresh = if (refresh) true else null),
                        id = newId(),
                    ),
                    timeoutMs = 15_000L,
                )
        ) {
            is WsReply.Ok ->
                runCatching { reply.envelope.body<HostAgyCatalogResult>() }
                    .fold(onSuccess = { Result.success(it) }, onFailure = { Result.failure(it) })
            is WsReply.Error -> Result.failure(IllegalStateException(reply.message.ifBlank { reply.code }))
            else -> Result.failure(IllegalStateException("Sin respuesta del host"))
        }

    suspend fun agyArtifacts(
        machineId: String,
        conversationId: String,
    ): Result<HostAgyArtifactsResult> =
        when (
            val reply =
                wsClient.request(
                    Envelope.of(
                        MsgType.HOST_AGY_ARTIFACTS,
                        HostAgyArtifactsRequest(
                            machineId = machineId,
                            conversationId = conversationId,
                        ),
                        id = newId(),
                    ),
                    timeoutMs = 12_000L,
                )
        ) {
            is WsReply.Ok ->
                runCatching { reply.envelope.body<HostAgyArtifactsResult>() }
                    .fold(onSuccess = { Result.success(it) }, onFailure = { Result.failure(it) })
            is WsReply.Error -> Result.failure(IllegalStateException(reply.message.ifBlank { reply.code }))
            else -> Result.failure(IllegalStateException("Sin respuesta del host"))
        }

    suspend fun setGentlePermissionMode(
        agent: AgentSummary?,
        mode: String,
    ): Result<AgentControlResult> = sendGentleControl(agent = agent, action = "set_permission_mode", mode = mode)

    suspend fun setGentleReviewMode(
        agent: AgentSummary?,
        enabled: Boolean,
        scope: String = "clone",
    ): Result<AgentControlResult> = sendGentleControl(agent = agent, action = "set_review_mode", enabled = enabled, scope = scope)

    suspend fun cancelGentleSubagent(
        agent: AgentSummary?,
        taskId: String,
    ): Result<AgentControlResult> = sendGentleControl(agent = agent, action = "cancel_subagent", taskId = taskId.trim().take(128))

    suspend fun applyGentleProfile(
        agent: AgentSummary?,
        profile: String,
        profileMode: String = "session",
        confirmation: String? = null,
    ): Result<AgentControlResult> =
        sendGentleControl(
            agent = agent,
            action = "apply_profile",
            profile = profile.trim().take(128),
            profileMode = profileMode,
            confirmation = confirmation?.trim()?.take(128)?.takeIf { it.isNotEmpty() },
        )

    suspend fun clearGentleProfile(agent: AgentSummary?): Result<AgentControlResult> =
        sendGentleControl(agent = agent, action = "clear_profile")

    private val _parkedProfileDrafts = MutableStateFlow<Map<String, ParkedProfileDraft>>(emptyMap())
    val parkedProfileDrafts: StateFlow<Map<String, ParkedProfileDraft>> = _parkedProfileDrafts.asStateFlow()

    private fun parkedProfileKey(
        machineId: String?,
        profileName: String,
    ): String {
        val cleanMachine = machineId?.trim().orEmpty()
        val cleanProfile = profileName.trim()
        return if (cleanMachine.isEmpty()) cleanProfile else "$cleanMachine:$cleanProfile"
    }

    fun parkedProfileDraftsForMachine(machineId: String): Map<String, ParkedProfileDraft> {
        val cleanMachine = machineId.trim()
        if (cleanMachine.isEmpty()) return emptyMap()
        val prefix = "$cleanMachine:"
        return buildMap {
            for ((key, draft) in _parkedProfileDrafts.value) {
                if (key.startsWith(prefix)) {
                    val cleanName = key.removePrefix(prefix)
                    put(cleanName, draft.copy(profileName = cleanName))
                }
            }
        }
    }

    fun parkProfileDraft(
        profileName: String,
        base: ParsedProfileConfig,
        baseJson: JsonObject,
        draft: ParsedProfileConfig,
        machineId: String? = null,
    ) {
        val key = parkedProfileKey(machineId, profileName)
        _parkedProfileDrafts.update { ProfileDraftParking.park(it, key, base, baseJson, draft) }
    }

    fun markProfileDraftStale(
        profileName: String,
        message: String? = null,
        machineId: String? = null,
    ) {
        val key = parkedProfileKey(machineId, profileName)
        _parkedProfileDrafts.update { ProfileDraftParking.markStale(it, key, message) }
    }

    fun rebaseProfileDraft(
        profileName: String,
        freshBase: ParsedProfileConfig,
        freshBaseJson: JsonObject,
        machineId: String? = null,
    ) {
        val key = parkedProfileKey(machineId, profileName)
        _parkedProfileDrafts.update { ProfileDraftParking.rebaseOnReload(it, key, freshBase, freshBaseJson) }
    }

    fun discardProfileDraft(
        profileName: String,
        machineId: String? = null,
    ) {
        val key = parkedProfileKey(machineId, profileName)
        _parkedProfileDrafts.update { ProfileDraftParking.discard(it, key) }
    }

    suspend fun getGentleProfileEditor(agent: AgentSummary?): Result<AgentControlResult> =
        runGentleControlAction(agent = agent, req = AgentControlRequest(agentId = "", action = "get_profile_editor"))

    suspend fun saveGentleProfile(
        agent: AgentSummary?,
        profile: String,
        draft: GentleProfileDraft,
        base: JsonObject? = null,
    ): Result<AgentControlResult> {
        val cleanName = profile.trim().take(128)
        val result =
            runGentleControlAction(
                agent = agent,
                req =
                    AgentControlRequest(
                        agentId = "",
                        action = "save_profile",
                        profile = cleanName,
                        profileDraft = draft,
                        profileBase = base,
                    ),
            )
        result.onSuccess { res ->
            when (res.profileSave?.status) {
                "saved" -> discardProfileDraft(cleanName, machineId = agent?.machineId)
                "stale" ->
                    markProfileDraftStale(
                        cleanName,
                        res.profileSave
                            ?.notes
                            ?.firstOrNull()
                            ?.text
                            ?: res.error,
                        machineId = agent?.machineId,
                    )
            }
        }
        return result
    }

    private fun markSessionSwitching(agentId: String) {
        _switchingSessionAgents.update { it + agentId }
        val timeoutJob =
            scope.launch {
                delay(sessionSwitchTimeoutMs)
                clearSessionSwitching(agentId)
            }
        storeLock.withLock {
            if (!timeoutJob.isCompleted) {
                sessionSwitchTimeoutJobs.put(agentId, timeoutJob)?.cancel()
            } else {
                sessionSwitchTimeoutJobs.remove(agentId)?.cancel()
            }
        }
    }

    private fun clearSessionSwitching(agentId: String) {
        storeLock.withLock {
            sessionSwitchTimeoutJobs.remove(agentId)?.cancel()
        }
        _switchingSessionAgents.update { if (agentId in it) it - agentId else it }
    }

    suspend fun switchGentleSession(
        agent: AgentSummary?,
        sessionId: String,
    ): Result<AgentControlResult> {
        val targetId = agent?.agentId
        val preGen = if (targetId != null) storeLock.withLock { historySnapshotGenerations[targetId] ?: 0L } else 0L
        val canPreMark = targetId != null && agent.online && !agent.redacted
        if (canPreMark) {
            markSessionSwitching(targetId)
        }
        val result = sendGentleControl(agent = agent, action = "switch_session", sessionId = sessionId.trim().take(256))
        if (targetId != null) {
            val ok = result.getOrNull()?.ok == true
            val postGen = storeLock.withLock { historySnapshotGenerations[targetId] ?: 0L }
            if (!ok || postGen > preGen) {
                clearSessionSwitching(targetId)
            } else if (!canPreMark) {
                markSessionSwitching(targetId)
            }
        }
        return result
    }

    suspend fun runGentleControlAction(
        agent: AgentSummary?,
        req: AgentControlRequest,
    ): Result<AgentControlResult> {
        val target = agent ?: return Result.failure(IllegalStateException("Agente no disponible"))
        if (!target.online || target.redacted) {
            return Result.failure(IllegalStateException("Control Gentle no disponible para esta sesión"))
        }
        val authPrompt =
            gentleControlBiometricPrompt(
                action = req.action,
                mode = req.mode,
                enabled = req.enabled,
                scope = req.scope,
                profileMode = req.profileMode,
                policy = req.policy,
                agyMode = req.agyMode,
            )
        if (authPrompt != null) {
            when (biometricAuthorizer.authenticate(authPrompt.first, authPrompt.second)) {
                BiometricAuthResult.OK -> {}
                BiometricAuthResult.UNAVAILABLE ->
                    return Result.failure(
                        IllegalStateException("Configura un bloqueo de pantalla para autorizar esta acción"),
                    )
                BiometricAuthResult.FAILED ->
                    return Result.failure(IllegalStateException("Autenticación biométrica cancelada"))
            }
        }
        return when (
            val reply =
                wsClient.request(
                    Envelope.of(MsgType.AGENT_CONTROL, req.copy(agentId = target.agentId), id = newId()),
                    timeoutMs = 12_000L,
                )
        ) {
            is WsReply.Ok ->
                runCatching { reply.envelope.body<AgentControlResult>() }
                    .fold(onSuccess = { Result.success(it) }, onFailure = { Result.failure(it) })
            is WsReply.Error -> Result.failure(IllegalStateException(reply.message.ifBlank { reply.code }))
            else -> Result.failure(IllegalStateException("Sin respuesta del agente"))
        }
    }

    private suspend fun sendGentleControl(
        agent: AgentSummary?,
        action: String,
        mode: String? = null,
        enabled: Boolean? = null,
        scope: String? = null,
        taskId: String? = null,
        profile: String? = null,
        profileMode: String? = null,
        confirmation: String? = null,
        sessionScope: String? = null,
        sessionId: String? = null,
    ): Result<AgentControlResult> {
        val target = agent ?: return Result.failure(IllegalStateException("Agente no disponible"))
        if (!target.online || target.redacted) {
            return Result.failure(IllegalStateException("Control Gentle no disponible para esta sesión"))
        }
        val authPrompt =
            gentleControlBiometricPrompt(
                action = action,
                mode = mode,
                enabled = enabled,
                scope = scope,
                profileMode = profileMode,
            )
        if (authPrompt != null) {
            when (biometricAuthorizer.authenticate(authPrompt.first, authPrompt.second)) {
                BiometricAuthResult.OK -> {}
                BiometricAuthResult.UNAVAILABLE ->
                    return Result.failure(
                        IllegalStateException("Configura un bloqueo de pantalla para autorizar esta acción"),
                    )
                BiometricAuthResult.FAILED ->
                    return Result.failure(IllegalStateException("Autenticación biométrica cancelada"))
            }
        }
        return when (
            val reply =
                wsClient.request(
                    Envelope.of(
                        MsgType.AGENT_CONTROL,
                        AgentControlRequest(
                            agentId = target.agentId,
                            action = action,
                            mode = mode,
                            enabled = enabled,
                            scope = scope,
                            taskId = taskId,
                            profile = profile,
                            profileMode = profileMode,
                            confirmation = confirmation,
                            sessionScope = sessionScope,
                            sessionId = sessionId,
                        ),
                        id = newId(),
                    ),
                    timeoutMs = 12_000L,
                )
        ) {
            is WsReply.Ok ->
                runCatching { reply.envelope.body<AgentControlResult>() }
                    .fold(onSuccess = { Result.success(it) }, onFailure = { Result.failure(it) })
            is WsReply.Error -> Result.failure(IllegalStateException(reply.message.ifBlank { reply.code }))
            else -> Result.failure(IllegalStateException("Sin respuesta del agente"))
        }
    }

    private val termUnlock =
        dev.j3pf.rp.ui.chat
            .TermUnlockWindow()

    fun clearTermUnlock() {
        termUnlock.clear()
    }

    suspend fun termSnapshot(
        agent: AgentSummary?,
        paneId: String,
        backend: String? = null,
        lines: Int = 120,
        ifNoneMatch: String? = null,
    ): Result<HostTermSnapshotResult> {
        val target = agent ?: return Result.failure(IllegalStateException("Agente no disponible"))
        if (!target.online || target.redacted) return Result.failure(IllegalStateException("Terminal no disponible"))
        return when (
            val reply =
                wsClient.request(
                    Envelope.of(
                        MsgType.HOST_TERM_SNAPSHOT,
                        HostTermSnapshot(target.machineId, paneId, backend, lines, ifNoneMatch),
                        id = newId(),
                    ),
                    timeoutMs = 8_000L,
                )
        ) {
            is WsReply.Ok ->
                runCatching { reply.envelope.body<HostTermSnapshotResult>() }
                    .fold(onSuccess = { Result.success(it) }, onFailure = { Result.failure(it) })
            is WsReply.Error -> Result.failure(IllegalStateException(reply.message.ifBlank { reply.code }))
            else -> Result.failure(IllegalStateException("Sin respuesta del host"))
        }
    }

    suspend fun termInput(
        agent: AgentSummary?,
        paneId: String,
        backend: String? = null,
        text: String? = null,
        keys: List<String>? = null,
    ): Result<HostTermInputResult> {
        val target = agent ?: return Result.failure(IllegalStateException("Agente no disponible"))
        if (!target.online || target.redacted) return Result.failure(IllegalStateException("Terminal no disponible"))
        if (!termUnlock.isUnlocked(target.agentId, paneId)) {
            when (biometricAuthorizer.authenticate("Enviar entrada de terminal", "Desbloqueo válido por 60 s para esta terminal")) {
                BiometricAuthResult.OK -> termUnlock.grant(target.agentId, paneId)
                BiometricAuthResult.UNAVAILABLE ->
                    return Result.failure(
                        IllegalStateException("Configura un bloqueo de pantalla para enviar entrada de terminal"),
                    )
                BiometricAuthResult.FAILED ->
                    return Result.failure(IllegalStateException("Desbloqueo cancelado"))
            }
        }
        return when (
            val reply =
                wsClient.request(
                    Envelope.of(
                        MsgType.HOST_TERM_INPUT,
                        HostTermInput(target.machineId, paneId, backend, text, keys),
                        id = newId(),
                    ),
                    timeoutMs = 8_000L,
                )
        ) {
            is WsReply.Ok ->
                runCatching { reply.envelope.body<HostTermInputResult>() }
                    .fold(onSuccess = { Result.success(it) }, onFailure = { Result.failure(it) })
            is WsReply.Error -> Result.failure(IllegalStateException(reply.message.ifBlank { reply.code }))
            else -> Result.failure(IllegalStateException("Sin respuesta del host"))
        }
    }

    suspend fun openDevPortPreview(
        agent: AgentSummary?,
        port: Int,
    ): Result<String> {
        val target = agent ?: return Result.failure(IllegalStateException("Agente no disponible"))
        if (!target.online || target.redacted) return Result.failure(IllegalStateException("Preview no disponible"))
        return when (
            val reply =
                wsClient.request(
                    Envelope.of(
                        MsgType.HOST_PREVIEW_OPEN,
                        HostPreviewOpen(target.machineId, target.agentId, port),
                        id = newId(),
                    ),
                    timeoutMs = 10_000L,
                )
        ) {
            is WsReply.Ok ->
                runCatching { reply.envelope.body<HostPreviewOpened>() }
                    .fold(
                        onSuccess = { opened ->
                            val url = resolvePreviewUrl(opened, secrets.current()?.relayUrl)
                            if (url != null) {
                                Result.success(url)
                            } else {
                                Result.failure(IllegalStateException("URL de preview inválida"))
                            }
                        },
                        onFailure = { Result.failure(it) },
                    )
            is WsReply.Error -> Result.failure(IllegalStateException(reply.message.ifBlank { reply.code }))
            else -> Result.failure(IllegalStateException("Sin respuesta del host"))
        }
    }

    suspend fun exportAgentFileForPreview(
        agent: AgentSummary?,
        path: String,
    ): Result<AttachmentRef> {
        val target = agent ?: return Result.failure(IllegalStateException("Agente no disponible"))
        if (!target.online || target.redacted) {
            return Result.failure(IllegalStateException("Vista previa de imágenes no disponible"))
        }
        val cwd =
            target.cwd?.takeIf { it.isNotBlank() }
                ?: return Result.failure(IllegalStateException("El agente no tiene carpeta de trabajo"))
        val cleanPath = path.trim()
        if (cleanPath.isEmpty()) return Result.failure(IllegalStateException("Ruta vacía"))
        return when (
            val reply =
                wsClient.request(
                    Envelope.of(
                        MsgType.HOST_FILE_EXPORT,
                        HostFileExport(machineId = target.machineId, cwd = cwd, path = cleanPath),
                        id = newId(),
                    ),
                    timeoutMs = 45_000L,
                )
        ) {
            is WsReply.Ok -> {
                val res = runCatching { reply.envelope.body<HostFileExportResult>() }.getOrNull()
                if (res == null) {
                    Result.failure(IllegalStateException("Respuesta inválida al exportar archivo"))
                } else {
                    Result.success(
                        AttachmentRef(
                            blobId = res.blobId,
                            name = res.name,
                            mime = res.mime,
                            size = res.size,
                            sha256 = res.sha256,
                        ),
                    )
                }
            }
            is WsReply.Error -> Result.failure(IllegalStateException(reply.message.ifBlank { reply.code }))
            WsReply.Timeout -> Result.failure(IllegalStateException("Tiempo de espera agotado al exportar imagen"))
            WsReply.NotConnected -> Result.failure(IllegalStateException("Sin conexión con el relay"))
        }
    }

    fun exportFile(
        agent: AgentSummary?,
        path: String,
        onExported: ((HostFileExportResult, ByteArray) -> Unit)? = null,
    ) {
        val target = agent ?: return
        if (!target.online || target.redacted) return
        val cwd = target.cwd?.takeIf { it.isNotBlank() } ?: return
        val cleanPath = path.trim()
        if (cleanPath.isEmpty() || _downloadingFile.value != null) return
        _downloadingFile.value = cleanPath
        scope.launch {
            try {
                when (
                    val reply =
                        wsClient.request(
                            Envelope.of(
                                MsgType.HOST_FILE_EXPORT,
                                HostFileExport(machineId = target.machineId, cwd = cwd, path = cleanPath),
                                id = newId(),
                            ),
                            timeoutMs = 45_000L,
                        )
                ) {
                    is WsReply.Ok -> {
                        val res = runCatching { reply.envelope.body<HostFileExportResult>() }.getOrNull()
                        if (res == null) {
                            _actionMessage.value = "Respuesta inválida al exportar archivo"
                        } else {
                            when (val dl = httpClient.downloadBlob(res.blobId)) {
                                is ApiResult.Ok -> {
                                    val bytes = dl.value
                                    val expectedSha = res.sha256.trim()
                                    val integrityOk =
                                        bytes.size.toLong() == res.size &&
                                            expectedSha.isNotEmpty() &&
                                            withContext(computeDispatcher) {
                                                sha256Hex(bytes)
                                            }.equals(expectedSha, ignoreCase = true)
                                    if (!integrityOk) {
                                        _actionMessage.value = "Error de integridad al descargar ${res.name}"
                                    } else {
                                        onExported?.invoke(res, bytes)
                                        val savedOk =
                                            if (onFileDownloadedSuspend != null) {
                                                onFileDownloadedSuspend.invoke(res, bytes)
                                            } else {
                                                onFileDownloaded?.invoke(res, bytes)
                                                true
                                            }
                                        _actionMessage.value =
                                            if (savedOk) {
                                                "Archivo descargado: ${res.name} (${bytes.size} bytes)"
                                            } else {
                                                "No se pudo guardar ${res.name} en el dispositivo"
                                            }
                                    }
                                }

                                is ApiResult.Http -> {
                                    _actionMessage.value = "Error descargando ${res.name} (${dl.code})"
                                }

                                is ApiResult.Network -> {
                                    _actionMessage.value = "Error de red descargando ${res.name}"
                                }
                            }
                        }
                    }

                    is WsReply.Error -> {
                        _actionMessage.value =
                            if (reply.message.isNotBlank()) {
                                "No se pudo exportar: ${reply.message}"
                            } else {
                                "No se pudo exportar: ${reply.code}"
                            }
                    }

                    WsReply.Timeout -> {
                        _actionMessage.value = "Tiempo de espera agotado al exportar archivo"
                    }

                    WsReply.NotConnected -> {
                        _actionMessage.value = "Sin conexión con el relay"
                    }
                }
            } finally {
                _downloadingFile.value = null
            }
        }
    }

    // ───────────────────────────── New Agent ─────────────────────────────

    private fun initNewAgentForm() {
        val onlineHostMachines =
            _machines.value.filter { it.hostOnline || _hosts.value[it.machineId]?.online == true }
        val machineId = onlineHostMachines.firstOrNull()?.machineId
        if (machineId != null) {
            pickNewAgentMachine(machineId)
        } else {
            _newAgentForm.value = NewAgentForm()
        }
    }

    fun pickNewAgentMachine(machineId: String) {
        val host = _hosts.value[machineId]
        val rootPath = host?.roots?.firstOrNull().orEmpty()
        val initialLauncher = host?.defaultLauncher ?: host?.launchers?.firstOrNull()
        _newAgentForm.value =
            NewAgentForm(
                machineId = machineId,
                path = rootPath,
                launcher = initialLauncher,
                backend = host?.defaultBackend,
            )
        if (rootPath.isNotBlank()) {
            loadHostDirs(machineId, rootPath)
        }
        if (host?.backends?.herdr != null) {
            loadNewAgentHerdrLayout()
        }
        if (initialLauncher.equals("agy", ignoreCase = true) || initialLauncher.equals("antigravity", ignoreCase = true)) {
            loadNewAgentAgyCatalog(refresh = false)
        }
    }

    fun openNewAgentDir(path: String) {
        val machineId = _newAgentForm.value.machineId ?: return
        _newAgentForm.update { it.copy(path = path, error = null) }
        loadHostDirs(machineId, path)
    }

    fun enterNewAgentSubDir(subDir: String) {
        val cur = _newAgentForm.value.path
        val sep = if (cur.contains('\\') && !cur.contains('/')) "\\" else "/"
        val trimmed = cur.trimEnd('/', '\\')
        val next = if (trimmed.isEmpty()) subDir else "$trimmed$sep$subDir"
        openNewAgentDir(next)
    }

    fun upNewAgentDir() {
        val cur = _newAgentForm.value.path
        val machineId = _newAgentForm.value.machineId
        val host = machineId?.let { _hosts.value[it] }
        val trimmed = cur.trimEnd('/', '\\')
        if (host != null && host.roots.any { it.trimEnd('/', '\\') == trimmed }) {
            openNewAgentDir("")
            return
        }
        val idx = maxOf(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'))
        if (idx > 0) {
            openNewAgentDir(trimmed.substring(0, idx))
        } else {
            openNewAgentDir("")
        }
    }

    private fun loadHostDirs(
        machineId: String,
        path: String,
    ) {
        _newAgentForm.update { it.copy(loadingDirs = true, error = null) }
        scope.launch {
            try {
                val reply = wsClient.request(Envelope.of(MsgType.HOST_LIST_DIRS, HostListDirs(machineId, path), id = newId()))
                when (reply) {
                    is WsReply.Ok -> {
                        val hostDirs = runCatching { reply.envelope.body<HostDirs>() }.getOrNull()
                        val dirs = hostDirs?.dirs?.sorted().orEmpty()
                        val workspaces = hostDirs?.workspaces.orEmpty()
                        _newAgentForm.update {
                            if (it.machineId != machineId || it.path != path) return@update it
                            it.copy(
                                dirs = dirs,
                                workspaces = if (workspaces.isNotEmpty()) workspaces else it.workspaces,
                                loadingDirs = false,
                            )
                        }
                    }

                    is WsReply.Error -> {
                        _newAgentForm.update {
                            if (it.machineId != machineId || it.path != path) return@update it
                            it.copy(dirs = emptyList(), loadingDirs = false, error = reply.message.ifEmpty { reply.code })
                        }
                    }

                    else -> {
                        _newAgentForm.update {
                            if (it.machineId != machineId || it.path != path) return@update it
                            it.copy(dirs = emptyList(), loadingDirs = false)
                        }
                    }
                }
            } finally {
                _newAgentForm.update {
                    if (it.machineId == machineId && it.path == path && it.loadingDirs) it.copy(loadingDirs = false) else it
                }
            }
        }
    }

    fun loadNewAgentHerdrLayout() {
        val machineId = _newAgentForm.value.machineId ?: return
        _newAgentForm.update { it.copy(loadingLayout = true) }
        scope.launch {
            var layout: HerdrLayout? = null
            try {
                val reply = wsClient.request(Envelope.of(MsgType.HOST_HERDR_LAYOUT, HostMachineRef(machineId), id = newId()))
                if (reply is WsReply.Ok) {
                    layout = runCatching { reply.envelope.body<HerdrLayout>() }.getOrNull()
                }
            } finally {
                _newAgentForm.update { it.copy(layout = layout, loadingLayout = false) }
            }
        }
    }

    fun setNewAgentPlacement(placement: HerdrPlacement) {
        _newAgentForm.update { it.copy(placement = placement) }
        if (placement != HerdrPlacement.NEW_WORKSPACE) {
            loadNewAgentHerdrLayout()
        }
    }

    fun updateNewAgentForm(transform: (NewAgentForm) -> NewAgentForm) {
        _newAgentForm.update(transform)
    }

    fun loadNewAgentAgyCatalog(refresh: Boolean = false) {
        val f = _newAgentForm.value
        val machineId = f.machineId ?: return
        if (!refresh && f.agyCatalog != null) return
        _newAgentForm.update { it.copy(loadingAgyCatalog = true) }
        scope.launch {
            val catalog = agyCatalog(machineId, refresh = refresh).getOrNull()
            _newAgentForm.update {
                if (it.machineId == machineId) {
                    it.copy(agyCatalog = catalog, loadingAgyCatalog = false)
                } else {
                    it
                }
            }
        }
    }

    fun createNewAgent() {
        val f = _newAgentForm.value
        val onlineHostMachines = _machines.value.filter { it.hostOnline || _hosts.value[it.machineId]?.online == true }
        val machineId = f.machineId ?: onlineHostMachines.firstOrNull()?.machineId ?: return
        val host = _hosts.value[machineId]
        val ui = NewAgentUi(machines = onlineHostMachines, host = host, form = f.copy(machineId = machineId))
        if (!ui.canCreate) return
        val effectiveBackend = ui.effectiveBackend
        _newAgentForm.update { it.copy(spawning = true, error = null) }
        scope.launch {
            val target =
                if (effectiveBackend == "herdr") {
                    when (f.placement) {
                        HerdrPlacement.NEW_WORKSPACE -> HerdrTarget(type = "workspace")
                        HerdrPlacement.TAB -> HerdrTarget(type = "tab", workspaceId = f.workspaceId)
                        HerdrPlacement.SPLIT ->
                            HerdrTarget(type = "split", paneId = f.paneId, direction = f.direction)
                    }
                } else {
                    null
                }
            val worktree =
                if (f.useWorktree && f.worktreeBranch.isNotBlank()) {
                    HostWorktreeSpec(
                        branch = f.worktreeBranch.trim(),
                        baseRef = f.worktreeBaseRef.trim().ifEmpty { null },
                    )
                } else {
                    null
                }
            val effectiveLauncher = f.launcher ?: host?.defaultLauncher
            val isAgy = effectiveLauncher == "agy"
            val reply =
                wsClient.request(
                    Envelope.of(
                        MsgType.HOST_SPAWN,
                        HostSpawn(
                            machineId = machineId,
                            cwd = f.path,
                            name = f.name.trim().ifEmpty { null },
                            launcher = f.launcher,
                            backend = effectiveBackend,
                            herdrTarget = target,
                            initialPrompt = f.initialPrompt.trim().ifEmpty { null },
                            continueLast =
                                if (f.continueLast && !f.useWorktree && (!isAgy || f.agyResumeConversationId == null)) {
                                    true
                                } else {
                                    null
                                },
                            worktree = worktree,
                            model = if (isAgy) f.agyModel?.trim()?.ifEmpty { null } else null,
                            effort = if (isAgy) f.agyEffort?.trim()?.ifEmpty { null } else null,
                            mode = if (isAgy) f.agyMode?.trim()?.ifEmpty { null } else null,
                            sandbox = if (isAgy && f.agySandbox) true else null,
                            agent = if (isAgy) f.agyAgent?.trim()?.ifEmpty { null } else null,
                            resumeConversationId =
                                if (isAgy && !f.useWorktree) f.agyResumeConversationId?.trim()?.ifEmpty { null } else null,
                        ),
                        id = newId(),
                    ),
                    timeoutMs = 30_000,
                )
            when (reply) {
                is WsReply.Ok -> {
                    _newAgentForm.update { it.copy(spawning = false, created = true) }
                    navigateBack()
                }

                is WsReply.Error -> {
                    _newAgentForm.update {
                        it.copy(spawning = false, error = reply.message.ifBlank { reply.code })
                    }
                }

                else -> {
                    _newAgentForm.update {
                        it.copy(spawning = false, error = "No se pudo contactar con rp-host")
                    }
                }
            }
        }
    }

    // ───────────────────────────── Mesh ─────────────────────────────

    private fun sendMeshSubscribe(machineId: String?) {
        wsClient.send(Envelope.of(MsgType.MESH_SUBSCRIBE, MeshSubscribe(machineId), id = newId()))
    }

    private fun sendMeshUnsubscribe() {
        meshRefreshJob?.cancel()
        meshRefreshJob = null
        wsClient.send(Envelope.of(MsgType.MESH_UNSUBSCRIBE, MeshUnsubscribe(), id = newId()))
    }

    fun refreshMesh(machineId: String? = _meshState.value.selectedMachineId) {
        if (secrets.current() == null) return
        meshRefreshJob?.cancel()
        _meshState.update { it.copy(isLoading = it.snapshot == null, selectedMachineId = machineId, errorMessage = null) }
        meshRefreshJob =
            scope.launch {
                sendMeshSubscribe(machineId)
                when (val res = httpClient.getMesh(machineId)) {
                    is ApiResult.Ok -> {
                        if (_meshState.value.selectedMachineId == machineId) {
                            applyMeshSnapshot(res.value)
                        }
                    }
                    is ApiResult.Http ->
                        _meshState.update { it.copy(isLoading = false, errorMessage = "HTTP ${res.code}") }
                    is ApiResult.Network ->
                        _meshState.update {
                            it.copy(isLoading = false, errorMessage = res.error.message ?: "Error de red")
                        }
                }
            }
    }

    private fun applyMeshSnapshot(snapshot: MeshSnapshot) {
        storeLock.withLock {
            _meshState.update { current ->
                val machineId = current.selectedMachineId
                val machineChips = buildMeshMachineChips(_machines.value, snapshot)
                val groupChips = buildMeshGroupChips(snapshot, machineId)
                var nextGroupId = current.selectedGroupId
                if (nextGroupId != null && groupChips.none { it.groupId == nextGroupId }) {
                    nextGroupId = null
                }
                if (nextGroupId == null && groupChips.isNotEmpty()) {
                    nextGroupId = mostActiveMeshGroup(snapshot, groupChips, machineId)
                }
                val (nextState, nextFingerprint) =
                    current
                        .copy(
                            isLoading = false,
                            snapshot = snapshot,
                            selectedGroupId = nextGroupId,
                            machineChips = machineChips,
                            groupChips = groupChips,
                            errorMessage = null,
                        ).withComputedLayout(
                            meshLayoutEngine,
                            meshViewportWidth,
                            meshViewportHeight,
                            lastMeshTopologyFingerprint,
                            meshCardHeights,
                        )
                lastMeshTopologyFingerprint = nextFingerprint
                nextState
            }
        }
    }

    private fun onIncomingMeshComm(comm: MeshComm) {
        val now = currentTimeMillis()
        val expiresAt = now + MESH_BUBBLE_LIFETIME_MS
        _meshState.update { state ->
            state.copy(
                liveComms = (listOf(comm) + state.liveComms.filterNot { it.commKey == comm.commKey }).take(MAX_MESH_LIVE_COMMS),
                activeBubbles =
                    (
                        listOf(LiveCommBubble(comm, expiresAt)) +
                            state.activeBubbles.filterNot { it.comm.commKey == comm.commKey }
                    ).filter { it.expiresAtMs > now }
                        .take(MAX_MESH_ACTIVE_BUBBLES),
            )
        }
        scheduleMeshBubbleCleanup()
    }

    private fun scheduleMeshBubbleCleanup() {
        storeLock.withLock {
            meshBubbleCleanupJob?.cancel()
            val earliest =
                _meshState.value.activeBubbles.minOfOrNull { it.expiresAtMs } ?: run {
                    meshBubbleCleanupJob = null
                    return@withLock
                }
            val waitMs = (earliest - currentTimeMillis()).coerceAtLeast(0L)
            meshBubbleCleanupJob =
                scope.launch {
                    if (waitMs > 0L) delay(waitMs)
                    val pruneNow = currentTimeMillis()
                    _meshState.update { st ->
                        st.copy(activeBubbles = st.activeBubbles.filter { it.expiresAtMs > pruneNow })
                    }
                    if (_meshState.value.activeBubbles.isNotEmpty()) {
                        scheduleMeshBubbleCleanup()
                    } else {
                        storeLock.withLock { meshBubbleCleanupJob = null }
                    }
                }
        }
    }

    fun toggleMeshListView() {
        _meshState.update { it.copy(isListView = !it.isListView) }
    }

    fun selectMeshMachine(machineId: String?) {
        scope.launch { settingsStore.setMeshSelectedMachine(machineId) }
        storeLock.withLock {
            _meshState.update { current ->
                val snapshot = current.snapshot
                val groupChips = buildMeshGroupChips(snapshot, machineId)
                var nextGroup = current.selectedGroupId
                if (snapshot != null) {
                    if (nextGroup != null && groupChips.none { it.groupId == nextGroup }) nextGroup = null
                    if (nextGroup == null && groupChips.isNotEmpty()) {
                        nextGroup = mostActiveMeshGroup(snapshot, groupChips, machineId)
                    }
                }
                val (nextState, nextFingerprint) =
                    current
                        .copy(
                            selectedMachineId = machineId,
                            selectedGroupId = nextGroup,
                            groupChips = groupChips,
                        ).withComputedLayout(
                            meshLayoutEngine,
                            meshViewportWidth,
                            meshViewportHeight,
                            lastMeshTopologyFingerprint,
                            meshCardHeights,
                        )
                lastMeshTopologyFingerprint = nextFingerprint
                nextState
            }
        }
        refreshMesh(machineId)
    }

    fun selectMeshGroup(groupId: String?) {
        scope.launch { settingsStore.setMeshSelectedGroup(groupId) }
        storeLock.withLock {
            _meshState.update { current ->
                val (nextState, nextFingerprint) =
                    current
                        .copy(selectedGroupId = groupId)
                        .withComputedLayout(
                            meshLayoutEngine,
                            meshViewportWidth,
                            meshViewportHeight,
                            lastMeshTopologyFingerprint,
                            meshCardHeights,
                        )
                lastMeshTopologyFingerprint = nextFingerprint
                nextState
            }
        }
    }

    fun onMeshViewportSizeChanged(
        width: Float,
        height: Float,
    ) {
        val w = width.coerceAtLeast(1f)
        val h = height.coerceAtLeast(1f)
        storeLock.withLock {
            if (w == meshViewportWidth && h == meshViewportHeight && _meshState.value.layoutResult != null) return@withLock
            meshViewportWidth = w
            meshViewportHeight = h
            _meshState.update { current ->
                val (nextState, nextFingerprint) =
                    current.withComputedLayout(
                        meshLayoutEngine,
                        meshViewportWidth,
                        meshViewportHeight,
                        lastMeshTopologyFingerprint,
                        meshCardHeights,
                    )
                lastMeshTopologyFingerprint = nextFingerprint
                nextState
            }
        }
    }

    fun onMeshCardHeightsChanged(heights: Map<String, Float>) {
        val next = heights.toMap()
        storeLock.withLock {
            if (next == meshCardHeights && _meshState.value.layoutResult != null) return@withLock
            meshCardHeights = next
            _meshState.update { current ->
                val (nextState, nextFingerprint) =
                    current.withComputedLayout(
                        meshLayoutEngine,
                        meshViewportWidth,
                        meshViewportHeight,
                        lastMeshTopologyFingerprint,
                        meshCardHeights,
                    )
                lastMeshTopologyFingerprint = nextFingerprint
                nextState
            }
        }
    }

    fun selectMeshNode(agentId: String) {
        val state = _meshState.value
        val node =
            when (val target = resolveMeshNodeDetailTarget(agentId, state.snapshot, state.layoutResult)) {
                is MeshNodeDetailTarget.Subagent -> {
                    _meshState.update { it.copy(nodeDetail = target.detail, conversationDetail = null) }
                    return
                }
                is MeshNodeDetailTarget.Agent -> target.node
                null -> return
            }
        _meshState.update {
            it.copy(nodeDetail = MeshNodeDetail(node = node, isLoadingComms = true), conversationDetail = null)
        }
        scope.launch {
            val comms =
                when (val r = httpClient.getMeshAgentComms(agentId)) {
                    is ApiResult.Ok -> r.value.items
                    else -> emptyList()
                }
            _meshState.update { st ->
                val detail = st.nodeDetail?.takeIf { it.node.agentId == agentId } ?: return@update st
                st.copy(nodeDetail = detail.copy(recentComms = comms, isLoadingComms = false))
            }
        }
    }

    fun dismissMeshNodeDetail() {
        _meshState.update { it.copy(nodeDetail = null) }
    }

    fun onMeshEdgeClick(edgeId: String) {
        val snapshot = _meshState.value.snapshot ?: return
        val edge = snapshot.edges.firstOrNull { it.edgeId == edgeId } ?: return
        openMeshConversationBetween(edge.a, edge.b)
    }

    fun openMeshConversation(peerAgentId: String) {
        val nodeA = _meshState.value.nodeDetail?.node ?: return
        openMeshConversationBetween(nodeA.agentId, peerAgentId)
    }

    private fun openMeshConversationBetween(
        agentA: String,
        agentB: String,
    ) {
        val currentSnapshot = _meshState.value.snapshot
        val allNodes = currentSnapshot?.nodes.orEmpty()
        val nodesById = allNodes.associateBy { it.agentId }
        val nodeA = nodesById[agentA]
        val nodeB = nodesById[agentB]
        val nameA =
            nodeA?.let { formatMeshDisplayName(it, allNodes) }
                ?: if (!isIdLooking(agentA) && !agentA.equals("Agent", ignoreCase = true)) agentA else "Agente"
        val nameB =
            nodeB?.let { formatMeshDisplayName(it, allNodes) }
                ?: if (!isIdLooking(agentB) && !agentB.equals("Agent", ignoreCase = true)) agentB else "Agente"
        val detail =
            MeshConversationDetail(
                agentA = agentA,
                agentB = agentB,
                agentAName = nameA,
                agentBName = nameB,
                isLoading = true,
            )
        _meshState.update { it.copy(nodeDetail = null, conversationDetail = detail) }
        scope.launch { loadMeshConversationPage(detail, before = null, append = false) }
    }

    fun loadMoreMeshConversation() {
        val detail = _meshState.value.conversationDetail ?: return
        val before = detail.nextBefore ?: return
        if (detail.isLoading || detail.isLoadingMore) return
        _meshState.update { st ->
            st.copy(conversationDetail = st.conversationDetail?.copy(isLoadingMore = true))
        }
        scope.launch { loadMeshConversationPage(detail, before = before, append = true) }
    }

    private suspend fun loadMeshConversationPage(
        detail: MeshConversationDetail,
        before: Long?,
        append: Boolean,
    ) {
        val r = httpClient.getMeshConversation(detail.agentA, detail.agentB, before, limit = 50)
        _meshState.update { st ->
            val current =
                st.conversationDetail?.takeIf {
                    it.agentA == detail.agentA && it.agentB == detail.agentB
                } ?: return@update st
            val response = (r as? ApiResult.Ok)?.value
            val items = response?.items.orEmpty()
            val merged =
                if (append) {
                    (current.items + items).distinctBy { it.commKey }
                } else {
                    items.distinctBy { it.commKey }
                }
            val nextBefore =
                if (response != null) {
                    response.nextBefore
                } else if (append) {
                    current.nextBefore
                } else {
                    null
                }
            st.copy(
                conversationDetail =
                    current.copy(
                        items = merged,
                        nextBefore = nextBefore,
                        isLoading = false,
                        isLoadingMore = false,
                    ),
            )
        }
    }

    fun dismissMeshConversation() {
        _meshState.update { it.copy(conversationDetail = null) }
    }

    // ───────────────────────────── Settings & Subscreens ─────────────────────────────

    fun navigateSettingsDest(dest: SettingsDest) {
        val route =
            when (dest) {
                SettingsDest.Devices -> DevicesRoute
                SettingsDest.Machines -> MachinesRoute
                SettingsDest.AddMachine -> AddMachineRoute
                SettingsDest.Notifications -> NotificationSettingsRoute
                SettingsDest.Security -> SecuritySettingsRoute
                SettingsDest.Battery -> BatteryRoute
                SettingsDest.About -> AboutRoute
            }
        navigateTo(route)
    }

    /** Opens the QR pairing scanner directly so users can update a rotated tunnel URL without logging out first. */
    fun openRepairScanner() {
        navigateTo(ScanRoute)
    }

    fun loadDevices() {
        scope.launch {
            when (val r = httpClient.devices()) {
                is ApiResult.Ok -> {
                    val myDeviceId = secrets.current()?.deviceId
                    _devices.value = r.value.map { it.copy(current = it.current || it.deviceId == myDeviceId) }
                }

                else -> {
                    _actionMessage.value = "No se pudo cargar la lista de dispositivos"
                }
            }
        }
    }

    fun revokeDevice(deviceId: String) {
        scope.launch {
            if (httpClient.revokeDevice(deviceId) is ApiResult.Ok) {
                _devices.update { list -> list.filterNot { it.deviceId == deviceId } }
                _actionMessage.value = "Dispositivo revocado"
            } else {
                _actionMessage.value = "No se pudo revocar"
            }
        }
    }

    fun editMachine(
        machineId: String,
        name: String,
        context: String,
        color: String,
    ) {
        scope.launch {
            val patch =
                MachinePatch(
                    name = name.trim().ifEmpty { null },
                    context = context.trim().ifEmpty { null },
                    color = color,
                )
            when (val r = httpClient.patchMachine(machineId, patch)) {
                is ApiResult.Ok -> {
                    _machines.update { list ->
                        list.map { if (it.machineId == machineId) r.value else it }
                    }
                    _actionMessage.value = "PC actualizada"
                }

                else -> {
                    _actionMessage.value = "No se pudo guardar"
                }
            }
        }
    }

    fun revokeMachine(machineId: String) {
        scope.launch {
            if (httpClient.revokeMachine(machineId) is ApiResult.Ok) {
                _machines.update { list -> list.filterNot { it.machineId == machineId } }
                _actionMessage.value = "PC revocada"
            } else {
                _actionMessage.value = "No se pudo revocar"
            }
        }
    }

    fun generatePairCode() {
        _pairCode.value = null
        scope.launch {
            when (val r = httpClient.createMachineCode()) {
                is ApiResult.Ok -> _pairCode.value = r.value.code
                else -> _actionMessage.value = "No se pudo generar el código"
            }
        }
    }

    fun sendTestNotification() {
        scope.launch {
            when (val r = httpClient.pushTest()) {
                is ApiResult.Ok -> _actionMessage.value = "Notificación de prueba enviada"
                is ApiResult.Http -> _actionMessage.value = "Error al enviar prueba (HTTP ${r.code})"
                is ApiResult.Network -> _actionMessage.value = "Sin conexión al enviar notificación de prueba"
            }
        }
    }

    fun setDirectPush(enabled: Boolean) {
        scope.launch { sessionPolicy.applyPushChannels(enabled) }
    }

    private suspend fun pushNotifyPrefs() {
        val cfg = _settings.value
        val s = cfg.notifyPrefs
        val wireMachines =
            s.machines.mapValues { (_, mp) ->
                mp.copy(categories = NotifyCategory.toWireCategories(mp.categories))
            }
        val prefs =
            s.copy(
                categories = NotifyCategory.toWireCategories(s.categories),
                machines = wireMachines,
                criticalAlways = cfg.criticalAlways,
            )
        when (val r = httpClient.putPrefs(prefs)) {
            is ApiResult.Ok -> Unit
            is ApiResult.Http -> _actionMessage.value = "No se pudieron guardar las preferencias (HTTP ${r.code})"
            is ApiResult.Network -> _actionMessage.value = "Sin conexión al guardar preferencias"
        }
    }

    fun setCategoryEnabled(
        category: String,
        enabled: Boolean,
    ) {
        scope.launch {
            val cur = _settings.value.notifyPrefs
            val next = cur.copy(categories = cur.categories + (category to enabled))
            settingsStore.setNotifyPrefs(next)
            _settings.update { it.copy(notifyPrefs = next) }
            pushNotifyPrefs()
        }
    }

    fun setCriticalAlways(enabled: Boolean) {
        scope.launch {
            settingsStore.setCriticalAlways(enabled)
            _settings.update { it.copy(criticalAlways = enabled) }
            pushNotifyPrefs()
        }
    }

    fun setAgentMuted(
        agentId: String,
        muted: Boolean,
    ) {
        scope.launch { settingsStore.setAgentMuted(agentId, muted) }
    }

    fun setMachineMute(
        machineId: String,
        muted: Boolean,
    ) {
        scope.launch {
            val cur = _settings.value.notifyPrefs
            val prevMachine = cur.machines[machineId] ?: MachinePrefs()
            val next = cur.copy(machines = cur.machines + (machineId to prevMachine.copy(mute = muted)))
            settingsStore.setNotifyPrefs(next)
            _settings.update { it.copy(notifyPrefs = next) }
            pushNotifyPrefs()
        }
    }

    fun setMachineQuietHours(
        machineId: String,
        from: String,
        to: String,
        tz: String,
    ) {
        scope.launch {
            val cur = _settings.value.notifyPrefs
            val prevMachine = cur.machines[machineId] ?: MachinePrefs()
            val qh = if (from.isBlank() || to.isBlank()) null else QuietHours(from, to, tz.ifBlank { null })
            val next = cur.copy(machines = cur.machines + (machineId to prevMachine.copy(quietHours = qh)))
            settingsStore.setNotifyPrefs(next)
            _settings.update { it.copy(notifyPrefs = next) }
            pushNotifyPrefs()
        }
    }

    fun setMachineCategory(
        machineId: String,
        category: String,
        enabled: Boolean,
    ) {
        scope.launch {
            val cur = _settings.value.notifyPrefs
            val prevMachine = cur.machines[machineId] ?: MachinePrefs()
            val nextCats = prevMachine.categories + (category to enabled)
            val next = cur.copy(machines = cur.machines + (machineId to prevMachine.copy(categories = nextCats)))
            settingsStore.setNotifyPrefs(next)
            _settings.update { it.copy(notifyPrefs = next) }
            pushNotifyPrefs()
        }
    }

    fun setTheme(theme: String) {
        scope.launch { settingsStore.setAppTheme(theme) }
    }

    fun setChatFontScale(scale: Float) {
        scope.launch { settingsStore.setChatFontScale(scale) }
    }

    fun setFileViewerFontScale(scale: Float) {
        scope.launch { settingsStore.setFileViewerFontScale(scale) }
    }

    fun setChatMessageSpacing(spacing: String) {
        scope.launch { settingsStore.setChatMessageSpacing(spacing) }
    }

    fun setMultitaskGrouping(mode: String) {
        scope.launch { settingsStore.setMultitaskGrouping(mode) }
    }

    fun toggleAgentsViewMode() {
        val next =
            if (_settings.value.agentsViewMode == AppSettings.AGENTS_VIEW_GALLERY) {
                AppSettings.AGENTS_VIEW_LIST
            } else {
                AppSettings.AGENTS_VIEW_GALLERY
            }
        scope.launch { settingsStore.setAgentsViewMode(next) }
    }

    fun toggleAgentsGroupByProject() {
        val next = !_settings.value.agentsGroupByProject
        scope.launch { settingsStore.setAgentsGroupByProject(next) }
    }

    fun setShowThinkingByDefault(enabled: Boolean) {
        scope.launch { settingsStore.setShowThinkingByDefault(enabled) }
    }

    fun togglePinAgent(agentId: String) {
        val isPinned = agentId in _settings.value.pinnedAgents
        scope.launch { settingsStore.setAgentPinned(agentId, !isPinned) }
    }

    fun setPromptSnippets(snippets: List<String>) {
        scope.launch { settingsStore.setPromptSnippets(snippets) }
    }

    fun setRequireUnlock(enabled: Boolean) {
        scope.launch { settingsStore.setRequireUnlock(enabled) }
    }

    fun setAppLock(enabled: Boolean) {
        scope.launch { settingsStore.setAppLock(enabled) }
    }

    fun setFlagSecure(enabled: Boolean) {
        scope.launch { settingsStore.setFlagSecure(enabled) }
    }

    fun logout() {
        scope.launch {
            if (_currentRoute.value is MeshRoute) {
                sendMeshUnsubscribe()
            }
            sessionPolicy.logout()
            storeLock.withLock { backStack.clear() }
            _currentRoute.value = OnboardingRoute
        }
    }

    companion object {
        const val APP_VERSION = "0.16.2"
        private const val DEFAULT_LOCAL_RELAY_ID = "local"
        private const val DEFAULT_DRAFT_DEBOUNCE_MS = 300L
        private const val MAX_PENDING_PROMPT_ANSWERS = 32
        const val SOLO_GROUP_ID = "solo"
        internal const val MAX_CACHED_CHAT_HISTORIES = 8
        private const val APP_LOCK_TIMEOUT_MS = 30_000L
        private const val MAX_MESH_LIVE_COMMS = 20
        private const val MAX_MESH_ACTIVE_BUBBLES = 50
        private const val MESH_BUBBLE_LIFETIME_MS = 6_000L
        private const val DEFAULT_MESH_VIEWPORT_SIZE = 800f

        fun buildAgentsUiState(
            machines: List<MachineSummary>,
            agents: List<AgentSummary>,
            selectedContext: String,
            refreshing: Boolean = false,
            openPrompts: List<Prompt> = emptyList(),
            viewMode: String = AppSettings.AGENTS_VIEW_LIST,
            groupByProject: Boolean = false,
            pinnedAgentIds: Set<String> = emptySet(),
            deferredPromptIds: Set<String> = emptySet(),
            seenByAgentId: Map<String, AgentSeenRecord> = emptyMap(),
            localFallbackDoneAgentIds: Set<String> = emptySet(),
        ): AgentsUiState {
            val visibleMachines =
                if (selectedContext == AppSettings.ALL) {
                    machines
                } else {
                    machines.filter { it.context == selectedContext || it.machineId == selectedContext }
                }
            val visibleAgents =
                if (selectedContext == AppSettings.ALL) {
                    agents
                } else {
                    agents.filter { it.machineContext == selectedContext || it.machineId == selectedContext }
                }
            val visibleAgentIds = visibleAgents.mapTo(HashSet()) { it.agentId }
            val visiblePrompts =
                if (selectedContext == AppSettings.ALL) {
                    openPrompts
                } else {
                    openPrompts.filter { it.agentId in visibleAgentIds }
                }
            val doneUnseenAgentIds =
                computeDoneUnseenAgentIds(
                    agents = visibleAgents,
                    seenByAgentId = seenByAgentId,
                    localFallbackDoneAgentIds = localFallbackDoneAgentIds,
                )
            val byMachine = visibleAgents.groupBy { it.machineId }
            val groups =
                visibleMachines.mapNotNull { m ->
                    val list = byMachine[m.machineId].orEmpty()
                    if (list.isEmpty()) null else MachineGroup(m, sortAgentsWithinGroup(list, pinnedAgentIds, doneUnseenAgentIds))
                } +
                    byMachine
                        .filterKeys { id -> visibleMachines.none { it.machineId == id } }
                        .map { (id, list) ->
                            val first = list.first()
                            MachineGroup(
                                MachineSummary(id, first.machineName, first.machineContext, first.machineColor),
                                sortAgentsWithinGroup(list, pinnedAgentIds, doneUnseenAgentIds),
                            )
                        }
            val sortedGroups =
                groups.sortedWith(
                    compareByDescending<MachineGroup> { g -> g.agents.any { it.openPromptCount > 0 } }
                        .thenByDescending { g -> g.agents.any { it.status == "working" && it.online } }
                        .thenByDescending { g -> g.agents.maxOfOrNull { it.lastSeenAt ?: 0L } ?: 0L },
                )
            val orderedTriagePrompts = orderTriagePrompts(visiblePrompts, deferredPromptIds)
            val failedAgents = extractFailedAgents(visibleAgents)
            return AgentsUiState(
                machines = machines,
                allAgents = agents,
                groups = sortedGroups,
                selected = selectedContext,
                isLoading = false,
                canSpawn = visibleMachines.any { it.hostOnline },
                refreshing = refreshing,
                openPrompts = orderedTriagePrompts,
                openPromptsByAgent = indexOpenPromptsByAgent(openPrompts),
                deferredPromptIds = deferredPromptIds,
                failedAgents = failedAgents,
                doneUnseenAgentIds = doneUnseenAgentIds,
                viewMode = viewMode,
                groupByProject = groupByProject,
                pinnedAgentIds = pinnedAgentIds,
            )
        }

        private fun isSoloNode(node: MeshNode): Boolean = node.role == "solo" || node.groupId == null

        private fun meshMembersOf(
            snapshot: MeshSnapshot,
            groupId: String?,
            machineId: String? = null,
        ): Set<String> {
            val machineNodes = snapshot.nodes.asSequence().filter { machineId == null || it.machineId == machineId }
            if (groupId == SOLO_GROUP_ID) {
                return machineNodes.filter(::isSoloNode).mapTo(mutableSetOf()) { it.agentId }
            }
            val group = snapshot.groups.firstOrNull { it.groupId == groupId } ?: return emptySet()
            val groupMembers = group.memberAgentIds.toSet()
            return machineNodes
                .filter { it.groupId == groupId || it.agentId in groupMembers }
                .mapTo(mutableSetOf()) { it.agentId }
        }

        private fun buildMeshMachineChips(
            machines: List<MachineSummary>,
            snapshot: MeshSnapshot?,
        ): List<MeshMachineChip> {
            val nodeCounts =
                snapshot
                    ?.nodes
                    .orEmpty()
                    .groupingBy { it.machineId }
                    .eachCount()
            val byId = linkedMapOf<String, MeshMachineChip>()
            machines.forEach { m ->
                byId[m.machineId] =
                    MeshMachineChip(
                        machineId = m.machineId,
                        name = m.name,
                        color = m.color,
                        icon = m.icon,
                        agentCount = nodeCounts[m.machineId] ?: m.agentCount,
                    )
            }
            snapshot?.nodes.orEmpty().forEach { node ->
                if (node.machineId !in byId) {
                    byId[node.machineId] =
                        MeshMachineChip(
                            machineId = node.machineId,
                            name = node.machineName,
                            color = node.machineColor,
                            agentCount = nodeCounts[node.machineId] ?: 0,
                        )
                }
            }
            val allAgentCount = snapshot?.nodes?.size ?: machines.sumOf { it.agentCount }
            return listOf(MeshMachineChip(machineId = null, name = "", color = "", agentCount = allAgentCount)) + byId.values
        }

        private fun buildMeshGroupChips(
            snapshot: MeshSnapshot?,
            machineId: String? = null,
        ): List<MeshGroupChip> {
            if (snapshot == null) return emptyList()
            val groups =
                snapshot.groups.mapNotNull { group ->
                    val count = meshMembersOf(snapshot, group.groupId, machineId).size
                    if (machineId != null && count == 0) {
                        null
                    } else {
                        MeshGroupChip(
                            groupId = group.groupId,
                            label = group.label.ifEmpty { group.groupId },
                            memberCount = count,
                        )
                    }
                }
            val soloNodes = snapshot.nodes.filter { (machineId == null || it.machineId == machineId) && isSoloNode(it) }
            return groups +
                if (soloNodes.isNotEmpty()) {
                    listOf(MeshGroupChip(SOLO_GROUP_ID, "", isSolo = true, memberCount = soloNodes.size))
                } else {
                    emptyList()
                }
        }

        private fun mostActiveMeshGroup(
            snapshot: MeshSnapshot,
            chips: List<MeshGroupChip>,
            machineId: String? = null,
        ): String? =
            chips
                .maxWithOrNull(
                    compareBy<MeshGroupChip> { meshActivityFor(snapshot, it, machineId) }
                        .thenByDescending { it.groupId.orEmpty() },
                )?.groupId

        private fun meshActivityFor(
            snapshot: MeshSnapshot,
            chip: MeshGroupChip,
            machineId: String? = null,
        ): Long {
            val members = meshMembersOf(snapshot, chip.groupId, machineId)
            val nodeActivity =
                snapshot.nodes
                    .filter { it.agentId in members }
                    .mapNotNull { it.lastCommAt }
                    .maxOrNull() ?: Long.MIN_VALUE
            val edgeActivity =
                snapshot.edges
                    .filter { it.a in members && it.b in members }
                    .mapNotNull { it.lastAt }
                    .maxOrNull() ?: Long.MIN_VALUE
            return maxOf(nodeActivity, edgeActivity)
        }

        private fun MeshUiState.withComputedLayout(
            layoutEngine: MeshLayoutEngine,
            width: Float,
            height: Float,
            previousFingerprint: MeshTopologyFingerprint?,
            cardHeights: Map<String, Float> = emptyMap(),
        ): Pair<MeshUiState, MeshTopologyFingerprint?> {
            val mesh = snapshot ?: return copy(layoutResult = null) to null
            val selectedGroupMembers =
                if (selectedGroupId != null && selectedGroupId != SOLO_GROUP_ID) {
                    mesh.groups
                        .firstOrNull { it.groupId == selectedGroupId }
                        ?.memberAgentIds
                        ?.toSet()
                        .orEmpty()
                } else {
                    emptySet()
                }
            val filteredNodes =
                mesh.nodes.filter { node ->
                    val machineMatches = selectedMachineId == null || node.machineId == selectedMachineId
                    val groupMatches =
                        when (selectedGroupId) {
                            SOLO_GROUP_ID -> isSoloNode(node)
                            null -> true
                            else -> node.groupId == selectedGroupId || node.agentId in selectedGroupMembers
                        }
                    machineMatches && groupMatches
                }
            val visibleIds = filteredNodes.mapTo(mutableSetOf()) { it.agentId }
            val filteredEdges = mesh.edges.filter { it.a in visibleIds && it.b in visibleIds }
            val (layout, fingerprint) =
                layoutEngine.computeOrUpdateLayout(
                    nodes = filteredNodes,
                    edges = filteredEdges,
                    width = width,
                    height = height,
                    previousLayout = layoutResult,
                    previousFingerprint = previousFingerprint,
                    cardHeights = cardHeights,
                )
            return copy(layoutResult = layout) to fingerprint
        }

        fun normalizeRelayUrl(raw: String): String? {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return null
            if (trimmed.any { ch -> ch.code < 0x20 || ch.code == 0x7F || ch.isWhitespace() || ch == '?' || ch == '#' || ch == '\\' }) {
                return null
            }
            val (scheme, rest) =
                if (trimmed.contains("://")) {
                    val s = trimmed.substringBefore("://").lowercase()
                    if (s != "https" && s != "http") return null
                    s to trimmed.substringAfter("://")
                } else {
                    "https" to trimmed
                }
            if (rest.isEmpty() || rest.startsWith('/') || rest.startsWith(':')) return null
            val authority = rest.substringBefore('/')
            if (authority.isBlank() || authority.contains('@')) return null

            val host: String
            if (authority.startsWith('[')) {
                val close = authority.indexOf(']')
                if (close <= 1) return null
                host = authority.substring(1, close).lowercase()
                val suffix = authority.substring(close + 1)
                if (suffix.isNotEmpty()) {
                    if (!suffix.startsWith(':')) return null
                    val port = suffix.substring(1).toIntOrNull() ?: return null
                    if (port !in 1..65535) return null
                }
            } else {
                val colonIdx = authority.indexOf(':')
                if (colonIdx >= 0) {
                    if (authority.indexOf(':', colonIdx + 1) >= 0) return null
                    host = authority.substring(0, colonIdx).lowercase()
                    val portStr = authority.substring(colonIdx + 1)
                    if (portStr.isEmpty() || portStr.any { !it.isDigit() }) return null
                    val port = portStr.toIntOrNull() ?: return null
                    if (port !in 1..65535) return null
                } else {
                    host = authority.lowercase()
                }
            }
            if (host.isBlank() || host.startsWith('.') || host.endsWith('.') || host.contains("..")) return null
            if (scheme == "http" && host != "localhost" && host != "127.0.0.1" && !isRfc1918PrivateIpv4(host)) {
                return null
            }
            return "$scheme://$rest"
        }

        /** QR v2 (PROTOCOLO-V2 §9); el parser vive en `:data-core` para compartirlo con Android. */
        fun parsePairingQr(raw: String): PairingQr? = PairingQrParser.parse(raw)

        fun percentEncodeComponent(value: String): String {
            val bytes = value.encodeToByteArray()
            val sb = StringBuilder(bytes.size)
            for (b in bytes) {
                val c = b.toInt() and 0xFF
                when {
                    c == ' '.code -> sb.append('+')
                    (c in 'a'.code..'z'.code) ||
                        (c in 'A'.code..'Z'.code) ||
                        (c in '0'.code..'9'.code) ||
                        c == '-'.code ||
                        c == '_'.code ||
                        c == '.'.code ||
                        c == '*'.code -> sb.append(c.toChar())
                    else -> {
                        sb.append('%')
                        sb.append(HEX_UPPER[(c ushr 4) and 0x0F])
                        sb.append(HEX_UPPER[c and 0x0F])
                    }
                }
            }
            return sb.toString()
        }

        internal fun percentDecodeComponent(value: String): String {
            val bytes = ArrayList<Byte>(value.length)
            var i = 0
            while (i < value.length) {
                val ch = value[i]
                if (ch == '+') {
                    bytes.add(' '.code.toByte())
                    i++
                } else if (ch == '%' && i + 2 < value.length) {
                    val hi = value[i + 1].digitToIntOrNull(16)
                    val lo = value[i + 2].digitToIntOrNull(16)
                    if (hi != null && lo != null) {
                        bytes.add(((hi shl 4) or lo).toByte())
                        i += 3
                    } else {
                        for (b in ch.toString().encodeToByteArray()) bytes.add(b)
                        i++
                    }
                } else if (ch.isHighSurrogate() && i + 1 < value.length && value[i + 1].isLowSurrogate()) {
                    for (b in value.substring(i, i + 2).encodeToByteArray()) bytes.add(b)
                    i += 2
                } else {
                    for (b in ch.toString().encodeToByteArray()) bytes.add(b)
                    i++
                }
            }
            return ByteArray(bytes.size) { bytes[it] }.decodeToString()
        }

        private fun newId(): String = Ulid.new()

        private const val HEX_UPPER = "0123456789ABCDEF"
    }
}

private class NoOpRelayHttpTransport : RelayHttpTransport {
    override suspend fun execute(request: RelayHttpRequest): ApiResult<RelayHttpResponse> =
        ApiResult.Network(IllegalStateException("Offline"))
}

internal class NoOpSocketDriver : RelaySocketDriver<String, Unit> {
    override fun connect(
        request: String,
        listener: RelaySocketListener<Unit>,
    ) {}

    override fun send(
        socket: Unit,
        text: String,
    ): Boolean = false

    override fun close(
        socket: Unit,
        code: Int,
        reason: String,
    ) {}

    override fun cancel(socket: Unit) {}
}

internal fun createInMemorySocketController(
    scope: CoroutineScope,
    secrets: SecretStore = EncryptedKeyValueSecretStore(InMemorySecretKeyValueBacking()),
    settingsStore: SettingsStore = KeyValueSettingsStore(),
    httpTransport: RelayHttpTransport = NoOpRelayHttpTransport(),
    biometricAuthorizer: BiometricAuthorizer = UnavailableBiometricAuthorizer,
): SharedAppController {
    var controllerRef: SharedAppController? = null
    val socketPolicy =
        ReconnectingSocketPolicy(
            scope = scope,
            driver = NoOpSocketDriver(),
            requestProvider = { secrets.current()?.relayUrl },
            onSocketOpen = { controllerRef?.sendAppHello() },
            onSocketText = { text -> controllerRef?.wsClient?.onText(text) },
            onSocketClosed = { controllerRef?.wsClient?.failPending(WsReply.NotConnected) },
        )
    return SharedAppController(
        scope = scope,
        secrets = secrets,
        settingsStore = settingsStore,
        httpTransport = httpTransport,
        biometricAuthorizer = biometricAuthorizer,
        startSocketConnection = { socketPolicy.start() },
        stopSocketConnection = { socketPolicy.stop() },
        retrySocketConnection = { socketPolicy.retryNow() },
        forceRetrySocketConnection = { socketPolicy.retryNow(force = true) },
        isSocketConnected = { socketPolicy.isConnected },
        sendSocketText = { socketPolicy.send(it) },
        connState = socketPolicy.state,
    ).also { controllerRef = it }
}

fun gentleControlBiometricPrompt(
    action: String,
    mode: String? = null,
    enabled: Boolean? = null,
    scope: String? = null,
    profileMode: String? = null,
    policy: String? = null,
    agyMode: String? = null,
): Pair<String, String>? =
    when (action) {
        "set_permission_mode" -> {
            val normalized = mode?.trim()?.lowercase()
            if (normalized == "normal") {
                null
            } else {
                val label = normalized?.uppercase()?.ifBlank { "DESCONOCIDO" } ?: "DESCONOCIDO"
                "Cambiar modo de permisos" to "Autoriza cambiar esta sesión a modo $label"
            }
        }
        "set_review_mode" -> {
            if (enabled == true) {
                null
            } else {
                val scopeLabel = if (scope == "global") "global" else "este repositorio"
                "Desactivar modo revisión (RDD)" to "Autoriza desactivar la revisión automática ($scopeLabel)"
            }
        }
        "apply_profile" -> {
            if (profileMode == "default") {
                "Cambiar perfil por defecto" to "Autoriza establecer este perfil para nuevas sesiones"
            } else {
                null
            }
        }
        "save_profile" ->
            "Guardar perfil" to "Autoriza guardar los cambios del perfil en esta PC"
        "set_background_subagents" -> {
            val normalized = policy?.trim()?.lowercase()
            if (normalized == "off") {
                null
            } else {
                "Subagentes en segundo plano" to "Autoriza habilitar subagentes autónomos en segundo plano"
            }
        }
        "set_agy_mode" -> {
            val normalized = agyMode?.trim()?.lowercase()
            if (normalized == "default" || normalized == "plan") {
                null
            } else {
                "Cambiar modo AGY" to "Autoriza cambiar el modo por defecto de AGY a ${(normalized ?: "otro").uppercase()}"
            }
        }
        "compact_conversations" ->
            "Compactar conversaciones AGY" to "Autoriza compactar las conversaciones seleccionadas en disco"
        else -> null
    }

private data class AgentsBaseInputs(
    val machines: List<MachineSummary>,
    val agents: List<AgentSummary>,
    val prompts: List<Prompt>,
    val cfg: AppSettings,
    val refreshing: Boolean,
)
