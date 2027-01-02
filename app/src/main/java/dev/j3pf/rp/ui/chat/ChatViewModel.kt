package dev.j3pf.rp.ui.chat

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.j3pf.rp.chat.ChatState
import dev.j3pf.rp.chat.UserMsg
import dev.j3pf.rp.data.chat.HeldDraftNotices
import dev.j3pf.rp.data.chat.HeldDraftReconciler
import dev.j3pf.rp.data.db.InMemoryAgentSeenStore
import dev.j3pf.rp.data.db.InMemoryChatQueueStore
import dev.j3pf.rp.data.db.InMemoryDraftStore
import dev.j3pf.rp.data.db.InMemoryHeldDraftStore
import dev.j3pf.rp.data.net.ApiResult
import dev.j3pf.rp.data.net.ConnState
import dev.j3pf.rp.data.net.RelayConnection
import dev.j3pf.rp.data.ports.AgentSeenStore
import dev.j3pf.rp.data.ports.BiometricAuthorizer
import dev.j3pf.rp.data.ports.ChatQueueStore
import dev.j3pf.rp.data.ports.CloseOutcome
import dev.j3pf.rp.data.ports.DraftStore
import dev.j3pf.rp.data.ports.HeldDraftStore
import dev.j3pf.rp.data.ports.HostResult
import dev.j3pf.rp.data.repo.AgentsRepository
import dev.j3pf.rp.data.repo.AppSettings
import dev.j3pf.rp.data.repo.AttachmentUi
import dev.j3pf.rp.data.repo.AttachmentsRepository
import dev.j3pf.rp.data.repo.ChatRepository
import dev.j3pf.rp.data.repo.HostRepository
import dev.j3pf.rp.data.repo.LocalAttachment
import dev.j3pf.rp.data.repo.PromptsRepository
import dev.j3pf.rp.data.repo.SendResult
import dev.j3pf.rp.data.repo.SettingsRepository
import dev.j3pf.rp.data.repo.UploadState
import dev.j3pf.rp.protocol.AgentControlRequest
import dev.j3pf.rp.protocol.AgentControlResult
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.Delivery
import dev.j3pf.rp.protocol.DeliveryMethod
import dev.j3pf.rp.protocol.GentleProfileDraft
import dev.j3pf.rp.protocol.HostFileEntry
import dev.j3pf.rp.protocol.HostFileReadResult
import dev.j3pf.rp.protocol.HostMemoryResult
import dev.j3pf.rp.protocol.HostTermInputResult
import dev.j3pf.rp.protocol.HostTermSnapshotResult
import dev.j3pf.rp.protocol.isManagedWorktreePath
import dev.j3pf.rp.protocol.resolvePreviewUrl
import dev.j3pf.rp.protocol.HostGitDiffResult
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.Ulid
import dev.j3pf.rp.ui.agents.indexOpenPromptsByAgent
import dev.j3pf.rp.ui.nav.ChatRoute
import dev.j3pf.rp.ui.shared.gentleControlBiometricPrompt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import javax.inject.Inject
import kotlin.math.abs

data class ChatUiState(
    val agent: AgentSummary? = null,
    val allAgents: List<AgentSummary> = emptyList(),
    val otherActiveAgents: List<AgentSummary> = emptyList(),
    val openPromptsByAgent: Map<String, Prompt> = emptyMap(),
    val chat: ChatState = ChatState(),
    val conn: ConnState = ConnState.Disconnected,
    val attachments: List<AttachmentUi> = emptyList(),
    val choice: DeliveryChoice = DeliveryChoice.AUTO,
    /** Qué hacer si el agente está trabajando: encolar (follow‑up) o interrumpir y dirigir (steer). */
    val workingDelivery: String = Delivery.FOLLOW_UP,
    val sending: Boolean = false,
    val refreshing: Boolean = false,
    val syncingHistory: Boolean = false,
    val switchingSession: Boolean = false,
    val loadingOlder: Boolean = false,
    /** Notificaciones de este agente silenciadas (preferencia local). */
    val muted: Boolean = false,
    val chatFontScale: Float = 1.0f,
    val fileViewerFontScale: Float = AppSettings.DEFAULT_FILE_VIEWER_FONT_SCALE,
    val chatMessageSpacing: String = "normal",
    val multitaskGrouping: String = AppSettings.MULTITASK_STATUS,
    val showThinkingByDefault: Boolean = false,
    /** Última entrega interactiva falló por indisponibilidad → ofrecer "Pasar a Normal". */
    val interactiveUnavailable: Boolean = false,
    val message: String? = null,
    val unreadCount: Int = 0,
    val diffResult: HostGitDiffResult? = null,
    val loadingDiff: Boolean = false,
    val showDiffSheet: Boolean = false,
    val selectedDiffFile: String? = null,
    val downloadingFile: String? = null,
    val showForgetConfirmation: Boolean = false,
    val readOnly: Boolean = false,
    val requireUnlockToApprove: Boolean = true,
    val promptSnippets: List<String> = AppSettings.DEFAULT_PROMPT_SNIPPETS,
    val pinnedAgentIds: Set<String> = emptySet(),
    val doneUnseenAgentIds: Set<String> = emptySet(),
    val queuedMessages: List<String> = emptyList(),
) {
    val isAuto get() = agent?.gentleMode == "auto"
    val canSend get() = !sending && !switchingSession && attachments.none { it.state != UploadState.DONE && it.state != UploadState.ERROR }
}

@HiltViewModel
class ChatViewModel
    private constructor(
        savedStateHandle: SavedStateHandle,
        private val chats: ChatRepository,
        private val agentsRepo: AgentsRepository,
        private val settingsRepo: SettingsRepository,
        private val attachmentsRepo: AttachmentsRepository,
        private val hostRepo: HostRepository,
        connection: RelayConnection,
        val gate: BiometricAuthorizer,
        openPrompts: Flow<List<Prompt>>,
        private val draftStore: DraftStore,
        private val heldDraftStore: HeldDraftStore,
        private val chatQueueStore: ChatQueueStore,
        private val agentSeenStore: AgentSeenStore,
    ) : ViewModel() {
        @Inject
        constructor(
            savedStateHandle: SavedStateHandle,
            chats: ChatRepository,
            agentsRepo: AgentsRepository,
            settingsRepo: SettingsRepository,
            attachmentsRepo: AttachmentsRepository,
            hostRepo: HostRepository,
            connection: RelayConnection,
            gate: BiometricAuthorizer,
            promptsRepo: PromptsRepository,
            draftStore: DraftStore,
            heldDraftStore: HeldDraftStore,
            chatQueueStore: ChatQueueStore,
            agentSeenStore: AgentSeenStore,
        ) : this(
            savedStateHandle = savedStateHandle,
            chats = chats,
            agentsRepo = agentsRepo,
            settingsRepo = settingsRepo,
            attachmentsRepo = attachmentsRepo,
            hostRepo = hostRepo,
            connection = connection,
            gate = gate,
            openPrompts = promptsRepo.open,
            draftStore = draftStore,
            heldDraftStore = heldDraftStore,
            chatQueueStore = chatQueueStore,
            agentSeenStore = agentSeenStore,
        )

        internal constructor(
            savedStateHandle: SavedStateHandle,
            chats: ChatRepository,
            agentsRepo: AgentsRepository,
            settingsRepo: SettingsRepository,
            attachmentsRepo: AttachmentsRepository,
            hostRepo: HostRepository,
            connection: RelayConnection,
            gate: BiometricAuthorizer,
            draftStore: DraftStore = InMemoryDraftStore(),
            heldDraftStore: HeldDraftStore = InMemoryHeldDraftStore(),
            chatQueueStore: ChatQueueStore = InMemoryChatQueueStore(),
            agentSeenStore: AgentSeenStore = InMemoryAgentSeenStore(),
        ) : this(
            savedStateHandle = savedStateHandle,
            chats = chats,
            agentsRepo = agentsRepo,
            settingsRepo = settingsRepo,
            attachmentsRepo = attachmentsRepo,
            hostRepo = hostRepo,
            connection = connection,
            gate = gate,
            openPrompts = flowOf(emptyList()),
            draftStore = draftStore,
            heldDraftStore = heldDraftStore,
            chatQueueStore = chatQueueStore,
            agentSeenStore = agentSeenStore,
        )

        private val route: ChatRoute = savedStateHandle.toRoute<ChatRoute>()
        val agentId: String = route.agentId
        private val session = chats.open(agentId)
        private val heldDraftReconciler = HeldDraftReconciler(heldDraftStore)

        private val lifecycleLock = Any()
        private var cleared = false
        private var suppressAutoFlush = false
        private var authenticatingQueuedSend = false
        private var historySnapshotGeneration = 0L
        private var draftSaveJob: Job? = null
        private var pendingDraftDirty = false
        internal var draftPersistDebounceMs: Long = DRAFT_PERSIST_DEBOUNCE_MS
        private val local = java.util.concurrent.ConcurrentHashMap<String, LocalAttachment>()
        private val attachmentJobs = java.util.concurrent.ConcurrentHashMap<String, Job>()
        private val removedAttachments =
            java.util.concurrent.ConcurrentHashMap
                .newKeySet<String>()
        private val _draft = MutableStateFlow(drafts[agentId].orEmpty())
        val draft: StateFlow<String> = _draft.asStateFlow()
        private val _queuedMessages = MutableStateFlow<List<String>>(emptyList())
        private val extra = MutableStateFlow(ChatUiState(readOnly = route.readOnly))
        private var sessionSwitchTimeoutJob: Job? = null
        internal var sessionSwitchTimeoutMs: Long = SESSION_SWITCH_TIMEOUT_MS
        private var forgetOnDone: ((CloseOutcome, String?) -> Unit)? = null

        init {
            viewModelScope.launch {
                val relayId = chats.currentRelayId()
                val persistedDraft = draftStore.get(relayId, agentId)?.text.orEmpty()
                if (persistedDraft.isNotEmpty() && _draft.value.isEmpty()) {
                    drafts[agentId] = persistedDraft
                    _draft.value = persistedDraft
                }
            }
            viewModelScope.launch {
                val relayId = chats.currentRelayId()
                val initialQueue = chatQueueStore.list(relayId, agentId)
                if (initialQueue.isNotEmpty() && _queuedMessages.value.isEmpty()) {
                    _queuedMessages.value = initialQueue
                }
                chatQueueStore.observe(relayId, agentId).collect { persisted ->
                    _queuedMessages.value = persisted
                }
            }
            viewModelScope.launch {
                session.historySnapshots.collect { snapshot ->
                    synchronized(lifecycleLock) {
                        historySnapshotGeneration++
                    }
                    clearSessionSwitching()
                    val reconciled =
                        heldDraftReconciler.reconcileOnHistorySnapshot(
                            relayId = chats.currentRelayId(),
                            agentId = agentId,
                            snapshotItems = snapshot.items,
                            pendingOutboxClientMsgIds = chats.pendingOutboxClientMsgIds(agentId),
                        )
                    if (reconciled.hasRestored) {
                        restoreRestoredDrafts(reconciled.restoredTexts, reconciled.notice)
                    }
                }
            }
            viewModelScope.launch {
                session.rejectedAcks.collect { ack ->
                    val reconciled = heldDraftReconciler.onAsyncAck(ack)
                    if (reconciled.hasRestored) {
                        val unavailable = ack.error == "interactive_unavailable" || ack.error == "herdr_unavailable"
                        val notice = mapDeliveryErrorMessage(ack.error) ?: reconciled.notice
                        restoreRestoredDrafts(reconciled.restoredTexts, notice = null)
                        extra.update {
                            it.copy(
                                interactiveUnavailable = it.interactiveUnavailable || unavailable,
                                message = notice,
                            )
                        }
                    }
                }
            }
            viewModelScope.launch {
                combine(agentsRepo.observe(agentId), session.state) { agent, chat ->
                    Triple(
                        maxOf(agent?.lastSeq ?: 0L, chat.lastSeq),
                        agent?.lastDoneSeq ?: 0L,
                        agent?.status,
                    )
                }.distinctUntilChanged().collect { (seq, doneSeq, _) ->
                    stampSeen(seq, doneSeq)
                }
            }
            viewModelScope.launch {
                agentsRepo
                    .observe(agentId)
                    .map { it?.online == true }
                    .distinctUntilChanged()
                    .collect { online ->
                        if (!online) clearSessionSwitching()
                    }
            }
            viewModelScope.launch {
                var wasConnected = false
                connection.state.collect { st ->
                    if (st == ConnState.Connected) {
                        wasConnected = true
                    } else if (wasConnected) {
                        wasConnected = false
                        heldDraftReconciler.markTransportDropped(chats.currentRelayId(), agentId)
                    }
                }
            }
        }

        private val otherActiveAgentsFlow: StateFlow<List<AgentSummary>> =
            agentsRepo.agents
                .map { allAgents ->
                    allAgents
                        .filter {
                            it.agentId != agentId &&
                                it.online &&
                                (
                                    it.status == AgentStatus.WAITING_INPUT ||
                                        it.status == AgentStatus.WORKING ||
                                        it.status == AgentStatus.COMPACTING
                                )
                        }.sortedBy { if (it.status == AgentStatus.WAITING_INPUT) 0 else 1 }
                }.distinctUntilChanged()
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

        private val openPromptsByAgentFlow: StateFlow<Map<String, Prompt>> =
            openPrompts
                .map(::indexOpenPromptsByAgent)
                .distinctUntilChanged()
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

        private val doneUnseenAgentIdsFlow: StateFlow<Set<String>> =
            combine(
                agentsRepo.agents,
                agentSeenStore
                    .observe(chats.currentRelayId())
                    .map { records -> records.associateBy { it.agentId } },
                agentsRepo.localFallbackDoneAgentIds,
            ) { allAgents, seenMap, localFallbackDone ->
                dev.j3pf.rp.ui.agents
                    .computeDoneUnseenAgentIds(allAgents, seenMap, localFallbackDone)
            }.distinctUntilChanged()
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

        val state: StateFlow<ChatUiState> =
            combine(
                combine(session.state, session.syncing, session.loadingOlder, ::Triple),
                combine(agentsRepo.observe(agentId), agentsRepo.agents, otherActiveAgentsFlow, ::Triple),
                combine(connection.state, openPromptsByAgentFlow, _queuedMessages, ::Triple),
                combine(extra, doneUnseenAgentIdsFlow, ::Pair),
                settingsRepo.settings,
            ) { (chat, syncing, loadingOlder), (agent, allAgents, siblings), (conn, openPromptsByAgent, queued), (e, doneUnseenIds), st ->
                val hasHistoryEpoch = chat.epoch != null
                val enrichedAgent =
                    agent?.copy(
                        todoCompleted = if (hasHistoryEpoch) chat.todoCompletedCount else agent.todoCompleted,
                        todoTotal = if (hasHistoryEpoch) chat.todoTotalCount else agent.todoTotal,
                        activeTask = chat.activeTaskLabel() ?: agent.activeTask,
                        contextTokens = chat.contextTokens ?: agent.contextTokens,
                        contextWindow = chat.contextWindow ?: agent.contextWindow,
                        contextPercent = chat.contextPercent ?: agent.contextPercent,
                    )
                e.copy(
                    chat = chat,
                    syncingHistory = syncing,
                    loadingOlder = loadingOlder,
                    agent = enrichedAgent,
                    allAgents = allAgents,
                    otherActiveAgents = siblings,
                    openPromptsByAgent = openPromptsByAgent,
                    conn = conn,
                    muted = agentId in st.mutedAgents,
                    chatFontScale = st.chatFontScale,
                    fileViewerFontScale = st.fileViewerFontScale,
                    chatMessageSpacing = st.chatMessageSpacing,
                    multitaskGrouping = st.multitaskGrouping,
                    showThinkingByDefault = st.showThinkingByDefault,
                    requireUnlockToApprove = st.requireUnlockToApprove,
                    promptSnippets = st.promptSnippets,
                    pinnedAgentIds = st.pinnedAgents,
                    doneUnseenAgentIds = doneUnseenIds,
                    queuedMessages = queued,
                )
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ChatUiState(readOnly = route.readOnly))

        fun getDraft(): String = _draft.value

        fun setDraft(text: String) {
            if (text.isBlank()) {
                drafts.remove(agentId)
            } else {
                drafts[agentId] = text
            }
            _draft.value = text
            scheduleDraftPersist(text)
        }

        private fun scheduleDraftPersist(text: String) {
            val debounceMs = draftPersistDebounceMs
            if (debounceMs <= 0L) {
                persistDraftImmediate(text)
                return
            }
            val shouldPersistNow =
                synchronized(lifecycleLock) {
                    draftSaveJob?.cancel()
                    draftSaveJob = null
                    pendingDraftDirty = true
                    cleared
                }
            if (shouldPersistNow) {
                persistDraftImmediate(text)
                return
            }
            val job =
                viewModelScope.launch {
                    kotlinx.coroutines.delay(debounceMs)
                    val stillPending =
                        synchronized(lifecycleLock) {
                            if (draftSaveJob === coroutineContext[Job]) {
                                draftSaveJob = null
                                pendingDraftDirty = false
                                true
                            } else {
                                false
                            }
                        }
                    if (stillPending) {
                        persistDraftToStore(text)
                    }
                }
            synchronized(lifecycleLock) {
                if (cleared) {
                    job.cancel()
                    pendingDraftDirty = false
                    persistDraftToStore(text)
                } else if (!job.isCompleted) {
                    draftSaveJob?.cancel()
                    draftSaveJob = job
                }
            }
        }

        private fun persistDraftImmediate(text: String) {
            synchronized(lifecycleLock) {
                draftSaveJob?.cancel()
                draftSaveJob = null
                pendingDraftDirty = false
            }
            persistDraftToStore(text)
        }

        private fun clearDraftImmediately() {
            drafts.remove(agentId)
            _draft.value = ""
            persistDraftImmediate("")
        }

        private fun flushPendingDraftPersist() {
            val dirty =
                synchronized(lifecycleLock) {
                    draftSaveJob?.cancel()
                    draftSaveJob = null
                    val wasDirty = pendingDraftDirty
                    pendingDraftDirty = false
                    wasDirty
                }
            if (dirty) {
                persistDraftToStore(_draft.value)
            }
        }

        private fun persistDraftToStore(text: String) {
            val relayId = chats.currentRelayId()
            chats.runInRepositoryScope {
                if (text.isBlank()) {
                    draftStore.delete(relayId, agentId)
                } else {
                    draftStore.put(relayId, agentId, text, System.currentTimeMillis())
                }
            }
        }

        private suspend fun restoreRestoredDrafts(
            restoredTexts: List<String>,
            notice: String?,
            onRestoreDraft: (String) -> Unit = {},
        ) {
            if (restoredTexts.isEmpty()) return
            synchronized(lifecycleLock) {
                draftSaveJob?.cancel()
                draftSaveJob = null
                pendingDraftDirty = false
            }
            val merged = HeldDraftReconciler.prependRestoredToDraft(restoredTexts, _draft.value)
            if (merged.isBlank()) {
                drafts.remove(agentId)
            } else {
                drafts[agentId] = merged
            }
            _draft.value = merged
            val relayId = chats.currentRelayId()
            if (merged.isBlank()) {
                draftStore.delete(relayId, agentId)
            } else {
                draftStore.put(relayId, agentId, merged, System.currentTimeMillis())
            }
            onRestoreDraft(merged)
            if (!notice.isNullOrBlank()) {
                extra.update { it.copy(message = notice) }
            }
        }

        fun setChoice(c: DeliveryChoice) = extra.update { it.copy(choice = c) }

        fun setWorkingDelivery(d: String) = extra.update { it.copy(workingDelivery = d) }

        fun consumeMessage() = extra.update { it.copy(message = null) }

        /**
         * Safe Stop: rescues pending queued items back into composer (preserving order),
         * prevents auto-flush for the aborted turn, and aborts the active run.
         */
        fun abort() {
            val rescued =
                synchronized(lifecycleLock) {
                    suppressAutoFlush = true
                    val pending = _queuedMessages.value
                    _queuedMessages.value = emptyList()
                    pending
                }
            val relayId = chats.currentRelayId()
            chats.runInRepositoryScope {
                chatQueueStore.clearAgent(relayId, agentId)
            }
            if (rescued.isNotEmpty()) {
                val merged = MessageQueueHelper.rescueAllAheadOfDraft(rescued, _draft.value)
                setDraft(merged)
            }
            session.abort()
        }

        fun refresh() {
            extra.update { it.copy(refreshing = true) }
            viewModelScope.launch {
                session.subscribe()
                kotlinx.coroutines.delay(600)
                extra.update { it.copy(refreshing = false) }
            }
        }

        fun loadOlder() {
            viewModelScope.launch { session.loadOlder() }
        }

        fun toggleMute() {
            viewModelScope.launch { settingsRepo.setAgentMuted(agentId, !state.value.muted) }
        }

        fun setChatFontScale(scale: Float) {
            viewModelScope.launch { settingsRepo.setChatFontScale(scale) }
        }

        fun setFileViewerFontScale(scale: Float) {
            viewModelScope.launch { settingsRepo.setFileViewerFontScale(scale) }
        }

        fun setChatMessageSpacing(spacing: String) {
            viewModelScope.launch { settingsRepo.setChatMessageSpacing(spacing) }
        }

        fun setMultitaskGrouping(mode: String) {
            viewModelScope.launch { settingsRepo.setMultitaskGrouping(mode) }
        }

        fun setPromptSnippets(snippets: List<String>) {
            viewModelScope.launch { settingsRepo.setPromptSnippets(snippets) }
        }

        fun openDiffSheet(targetFile: String? = null) {
            val agent = state.value.agent ?: return
            val cwd = agent.cwd ?: return
            extra.update { it.copy(showDiffSheet = true, loadingDiff = true, selectedDiffFile = targetFile) }
            viewModelScope.launch {
                when (val r = hostRepo.gitDiff(agent.machineId, cwd, targetFile)) {
                    is HostResult.Ok ->
                        extra.update {
                            val fileToSelect =
                                targetFile ?: it.selectedDiffFile ?: r.value.files
                                    .firstOrNull()
                                    ?.path
                            it.copy(diffResult = r.value, loadingDiff = false, selectedDiffFile = fileToSelect)
                        }
                    is HostResult.Failed -> extra.update { it.copy(loadingDiff = false, message = r.message) }
                }
            }
        }

        fun closeDiffSheet() {
            extra.update { it.copy(showDiffSheet = false) }
        }

        fun selectDiffFile(path: String) {
            extra.update { it.copy(selectedDiffFile = path) }
        }

        fun discardDiffFile(path: String) {
            val agent = state.value.agent ?: return
            val cwd = agent.cwd ?: return
            viewModelScope.launch {
                when (val r = hostRepo.gitDiscard(agent.machineId, cwd, path)) {
                    is HostResult.Ok -> openDiffSheet(null)
                    is HostResult.Failed -> extra.update { it.copy(message = r.message) }
                }
            }
        }

        /** Exports a file from the host PC and downloads it into FileProvider-backed cache. */
        fun downloadHostFile(
            path: String,
            onReady: (Uri, String, String) -> Unit,
        ) {
            val agent = state.value.agent ?: return
            if (state.value.readOnly || !agent.online || agent.redacted) return
            val cwd = agent.cwd?.takeIf { it.isNotBlank() } ?: return
            val cleanPath = path.trim()
            if (cleanPath.isEmpty() || extra.value.downloadingFile != null) return
            extra.update { it.copy(downloadingFile = cleanPath) }
            viewModelScope.launch {
                try {
                    when (val exported = hostRepo.fileExport(agent.machineId, cwd, cleanPath)) {
                        is HostResult.Failed -> extra.update { it.copy(message = exported.message) }
                        is HostResult.Ok -> {
                            val meta = exported.value
                            when (
                                val dl =
                                    attachmentsRepo.downloadExportedBlob(
                                        blobId = meta.blobId,
                                        fileName = meta.name,
                                        expectedSize = meta.size,
                                        expectedSha256 = meta.sha256,
                                    )
                            ) {
                                is ApiResult.Ok -> {
                                    val uri = attachmentsRepo.contentUriForExport(dl.value)
                                    onReady(uri, meta.mime, meta.name)
                                }

                                is ApiResult.Http ->
                                    extra.update { it.copy(message = "Error descargando ${meta.name} (${dl.code})") }

                                is ApiResult.Network ->
                                    extra.update { it.copy(message = "Error de red descargando ${meta.name}") }
                            }
                        }
                    }
                } finally {
                    extra.update { it.copy(downloadingFile = null) }
                }
            }
        }

        suspend fun exportAgentFileForPreview(path: String): Result<dev.j3pf.rp.protocol.AttachmentRef> {
            val agent = state.value.agent ?: return Result.failure(IllegalStateException("Agente no disponible"))
            if (state.value.readOnly || !agent.online || agent.redacted) {
                return Result.failure(IllegalStateException("Vista previa de imágenes no disponible"))
            }
            val cwd =
                agent.cwd?.takeIf { it.isNotBlank() }
                    ?: return Result.failure(IllegalStateException("El agente no tiene carpeta de trabajo"))
            val cleanPath = path.trim()
            if (cleanPath.isEmpty()) return Result.failure(IllegalStateException("Ruta vacía"))
            return when (val exported = hostRepo.fileExport(agent.machineId, cwd, cleanPath)) {
                is HostResult.Failed -> Result.failure(IllegalStateException(exported.message))
                is HostResult.Ok -> {
                    val meta = exported.value
                    Result.success(
                        dev.j3pf.rp.protocol.AttachmentRef(
                            blobId = meta.blobId,
                            name = meta.name,
                            mime = meta.mime,
                            size = meta.size,
                            sha256 = meta.sha256,
                        ),
                    )
                }
            }
        }

        /** Solicita confirmación antes de cerrar el agente o archivar su historial. */
        fun forget(onDone: (CloseOutcome) -> Unit) {
            forgetWithNotice { outcome, _ -> onDone(outcome) }
        }

        fun forgetWithNotice(onDone: (CloseOutcome, String?) -> Unit) {
            forgetOnDone = onDone
            extra.update { it.copy(showForgetConfirmation = true) }
        }

        fun cancelForget() {
            forgetOnDone = null
            extra.update { it.copy(showForgetConfirmation = false) }
        }

        fun confirmForget(removeWorktree: Boolean = false) {
            if (!extra.value.showForgetConfirmation) return
            val targetAgent = state.value.agent
            extra.update { it.copy(showForgetConfirmation = false) }
            viewModelScope.launch {
                when (val outcome = agentsRepo.close(agentId)) {
                    CloseOutcome.Closed, CloseOutcome.Archived -> {
                        val wtNotice =
                            if (removeWorktree && targetAgent != null && isManagedWorktreePath(targetAgent.cwd)) {
                                when (val wt = hostRepo.removeWorktree(targetAgent.machineId, targetAgent.cwd.orEmpty(), force = false)) {
                                    is HostResult.Ok ->
                                        when {
                                            wt.value.ok -> "Worktree eliminado"
                                            wt.value.dirty -> "Worktree conservado: tiene cambios sin commitear"
                                            else -> wt.value.error ?: "No se pudo eliminar el worktree"
                                        }
                                    is HostResult.Failed -> "Worktree conservado: ${wt.message}"
                                }
                            } else {
                                null
                            }
                        forgetOnDone?.invoke(outcome, wtNotice)
                    }
                    is CloseOutcome.Failed -> extra.update { it.copy(message = outcome.message) }
                }
                forgetOnDone = null
            }
        }

        fun cleanWorktree() {
            val targetAgent = state.value.agent ?: return
            val cwd = targetAgent.cwd?.takeIf { isManagedWorktreePath(it) } ?: return
            viewModelScope.launch {
                val msg =
                    when (val wt = hostRepo.removeWorktree(targetAgent.machineId, cwd, force = false)) {
                        is HostResult.Ok ->
                            when {
                                wt.value.ok -> "Worktree eliminado"
                                wt.value.dirty -> "Worktree conservado: tiene cambios sin commitear"
                                else -> wt.value.error ?: "No se pudo eliminar el worktree"
                            }
                        is HostResult.Failed -> "No se pudo limpiar worktree: ${wt.message}"
                    }
                extra.update { it.copy(message = msg) }
            }
        }

        /** Cierra limpiamente el agente activo enviando `/quit`. */
        fun quit(onDone: () -> Unit = {}) {
            viewModelScope.launch {
                session.send("/quit", emptyList(), Delivery.AUTO, DeliveryMethod.AUTO, asCommand = true)
                onDone()
            }
        }

        /** Sends a terminal inspection or control command (such as `/term` or `/term enter`). */
        fun sendTerminalCommand(cmd: String) {
            viewModelScope.launch {
                val s = state.value
                if (s.isAuto && s.requireUnlockToApprove) {
                    when (gate.authenticate("Enviar comando de terminal", "Este comando actúa sobre la terminal en modo Auto")) {
                        dev.j3pf.rp.data.ports.BiometricAuthResult.OK -> {}
                        dev.j3pf.rp.data.ports.BiometricAuthResult.UNAVAILABLE -> {
                            extra.update { it.copy(message = "Configura un bloqueo de pantalla para enviar comandos de terminal") }
                            return@launch
                        }
                        dev.j3pf.rp.data.ports.BiometricAuthResult.FAILED -> {
                            extra.update { it.copy(message = "Desbloqueo cancelado") }
                            return@launch
                        }
                    }
                }
                session.send(cmd, emptyList(), Delivery.AUTO, DeliveryMethod.AUTO, asCommand = true)
            }
        }

        /** Retries sending a failed user message preserving original clientMsgId (idempotent). */
        fun retryUserMessage(msg: UserMsg) {
            val cId = msg.clientMsgId ?: msg.key.removePrefix("local:")
            viewModelScope.launch {
                session.retry(cId)
            }
        }

        /** Reintenta la subida de un adjunto que falló. */
        fun retryAttachment(id: String) {
            val la = local[id] ?: return
            removedAttachments.remove(id)
            attachmentJobs.remove(id)?.cancel()
            replace(id) { it.copy(state = UploadState.UPLOADING, progress = 0f, error = null) }
            val job =
                viewModelScope.launch(start = CoroutineStart.LAZY) {
                    val self = coroutineContext[Job]
                    try {
                        val onProgress = throttledProgressUpdater(id)
                        when (val r = attachmentsRepo.upload(la, onProgress)) {
                            is ApiResult.Ok -> {
                                replace(id) { it.copy(state = UploadState.DONE, progress = 1f, blobId = r.value.blobId) }
                            }

                            is ApiResult.Http -> {
                                replace(id) {
                                    it.copy(
                                        state = UploadState.ERROR,
                                        error =
                                            if (r.code ==
                                                413
                                            ) {
                                                "Supera 25 MB"
                                            } else {
                                                "HTTP ${r.code}"
                                            },
                                    )
                                }
                            }

                            is ApiResult.Network -> {
                                replace(id) { it.copy(state = UploadState.ERROR, error = "Sin conexión") }
                            }
                        }
                    } finally {
                        if (self != null) attachmentJobs.remove(id, self)
                    }
                }
            attachmentJobs[id] = job
            job.start()
        }

        /** ¿Este envío cuenta como "tecleado" y por tanto debe pedir biometría? (válida 5 min) */
        fun needsAuth(choice: DeliveryChoice = state.value.choice): Boolean {
            val s = state.value
            return choice == DeliveryChoice.TYPED ||
                (
                    s.requireUnlockToApprove &&
                        s.isAuto &&
                        (choice == DeliveryChoice.AUTO || choice == DeliveryChoice.COMMAND)
                )
        }

        // ───────────────────────────── Adjuntos ─────────────────────────────

        fun addAttachments(uris: List<Uri>) {
            uris.forEach { uri -> addAttachment(uri, cropRect = null) }
        }

        fun addAttachment(
            uri: Uri,
            cropRect: NormalizedCropRect? = null,
            rotationDegrees: Int = 0,
        ) {
            val tempId = "pending-${System.nanoTime()}"
            extra.update {
                it.copy(
                    attachments =
                        it.attachments +
                            AttachmentUi(tempId, uri.lastPathSegment ?: "archivo", "", 0, UploadState.PREPARING, previewUri = uri),
                )
            }
            launchPrepareAndUpload(
                slotId = tempId,
                uri = uri,
                cropRect = cropRect,
                rotationDegrees = rotationDegrees,
                displayName = null,
                oldLocal = null,
            )
        }

        fun addAttachmentWithEdit(
            uri: Uri,
            edit: ImageEditSpec,
        ) = addAttachment(uri = uri, cropRect = edit.effectiveCrop, rotationDegrees = edit.normalizedRotation)

        fun cropAttachment(
            id: String,
            cropRect: NormalizedCropRect,
        ) = editAttachment(id = id, edit = ImageEditSpec(cropRect = cropRect))

        fun editAttachment(
            id: String,
            edit: ImageEditSpec,
        ) {
            if (edit.isNoOp) return
            val existing = extra.value.attachments.firstOrNull { it.id == id } ?: return
            if (existing.state == UploadState.PREPARING) return
            val oldLocal = local.remove(id)
            val sourceUri = oldLocal?.file?.let(Uri::fromFile) ?: existing.previewUri ?: return
            attachmentJobs.remove(id)?.cancel()
            removedAttachments.remove(id)
            replace(id) {
                it.copy(state = UploadState.PREPARING, progress = 0f, blobId = null, error = null)
            }
            launchPrepareAndUpload(
                slotId = id,
                uri = sourceUri,
                cropRect = edit.effectiveCrop,
                rotationDegrees = edit.normalizedRotation,
                displayName = existing.name,
                oldLocal = oldLocal,
            )
        }

        private fun launchPrepareAndUpload(
            slotId: String,
            uri: Uri,
            cropRect: NormalizedCropRect?,
            rotationDegrees: Int,
            displayName: String?,
            oldLocal: LocalAttachment?,
        ) {
            val job =
                viewModelScope.launch(start = CoroutineStart.LAZY) {
                    val self = coroutineContext[Job]
                    var currentId = slotId
                    var oldLocalHandled = false
                    try {
                        val prepared =
                            try {
                                attachmentsRepo.prepare(
                                    uri = uri,
                                    compressImages = true,
                                    cropRect = cropRect,
                                    displayName = displayName,
                                    rotationDegrees = rotationDegrees,
                                )
                            } catch (ce: CancellationException) {
                                oldLocal?.let(attachmentsRepo::discard)
                                oldLocalHandled = true
                                throw ce
                            }
                        val la =
                            prepared.getOrElse { e ->
                                if (oldLocal != null) {
                                    oldLocalHandled = true
                                    if (slotId !in removedAttachments && attachmentJobs[slotId] === self) {
                                        putLocalIfActive(slotId, oldLocal)
                                    } else {
                                        attachmentsRepo.discard(oldLocal)
                                    }
                                }
                                if (slotId !in removedAttachments && attachmentJobs[slotId] === self) {
                                    replace(slotId) {
                                        it.copy(state = UploadState.ERROR, error = e.message ?: "No se pudo leer el archivo")
                                    }
                                }
                                return@launch
                            }
                        if (self == null || slotId in removedAttachments || !attachmentJobs.remove(slotId, self)) {
                            attachmentsRepo.discard(la)
                            if (oldLocal != null && !oldLocalHandled) {
                                attachmentsRepo.discard(oldLocal)
                                oldLocalHandled = true
                            }
                            return@launch
                        }
                        currentId = la.id
                        attachmentJobs[la.id] = self
                        if (!putLocalIfActive(la.id, la)) {
                            if (oldLocal != null && !oldLocalHandled) {
                                attachmentsRepo.discard(oldLocal)
                                oldLocalHandled = true
                            }
                            return@launch
                        }
                        if (oldLocal != null && !oldLocalHandled) {
                            attachmentsRepo.discard(oldLocal)
                            oldLocalHandled = true
                        }
                        if (la.id in removedAttachments) {
                            local.remove(la.id)?.let(attachmentsRepo::discard)
                            return@launch
                        }
                        replace(slotId) {
                            it.copy(
                                id = la.id,
                                name = la.name,
                                mime = la.mime,
                                size = la.size,
                                state = UploadState.UPLOADING,
                                progress = 0f,
                                blobId = null,
                                error = null,
                                previewUri = Uri.fromFile(la.file),
                            )
                        }
                        val onProgress = throttledProgressUpdater(la.id)
                        when (val r = attachmentsRepo.upload(la, onProgress)) {
                            is ApiResult.Ok -> {
                                replace(la.id) {
                                    it.copy(
                                        state = UploadState.DONE,
                                        progress = 1f,
                                        blobId = r.value.blobId,
                                        size =
                                            r.value.size.takeIf { s -> s > 0 } ?: it.size,
                                    )
                                }
                            }

                            is ApiResult.Http -> {
                                replace(la.id) {
                                    it.copy(
                                        state = UploadState.ERROR,
                                        error =
                                            if (r.code ==
                                                413
                                            ) {
                                                "Supera 25 MB"
                                            } else {
                                                "HTTP ${r.code}"
                                            },
                                    )
                                }
                            }

                            is ApiResult.Network -> {
                                replace(la.id) { it.copy(state = UploadState.ERROR, error = "Sin conexión") }
                            }
                        }
                    } finally {
                        if (oldLocal != null && !oldLocalHandled) {
                            attachmentsRepo.discard(oldLocal)
                        }
                        val ownedSlot = self != null && attachmentJobs.remove(slotId, self)
                        val ownedCurrent = self != null && attachmentJobs.remove(currentId, self)
                        if (ownedSlot) removedAttachments.remove(slotId)
                        if (ownedCurrent) removedAttachments.remove(currentId)
                    }
                }
            attachmentJobs[slotId] = job
            job.start()
        }

        fun removeAttachment(id: String) {
            removedAttachments.add(id)
            attachmentJobs.remove(id)?.cancel()
            local.remove(id)?.let(attachmentsRepo::discard)
            extra.update { it.copy(attachments = it.attachments.filterNot { a -> a.id == id }) }
        }

        fun newCameraTarget(): Uri = attachmentsRepo.newCameraTarget()

        fun discardTempCameraUri(uri: Uri) = attachmentsRepo.discardTempCameraUri(uri)

        suspend fun decodePreviewBitmap(
            uri: Uri,
            maxDim: Int = 1600,
            rotationDegrees: Int = 0,
        ): Bitmap? = attachmentsRepo.decodePreviewBitmap(uri, maxDim, rotationDegrees)

        suspend fun loadSentBlobBitmap(
            blobId: String,
            maxDim: Int = 512,
        ): Bitmap? = attachmentsRepo.loadSentBlobBitmap(blobId, maxDim)

        suspend fun loadChatImageBitmap(
            blobId: String,
            maxDim: Int = 720,
            expectedSha256: String? = null,
        ): Bitmap? = attachmentsRepo.loadChatImageBitmap(blobId, maxDim, expectedSha256)

        suspend fun shareChatImage(
            blobId: String,
            filename: String,
            expectedSha256: String? = null,
        ): Uri? = attachmentsRepo.exportCachedImageForShare(blobId, filename, expectedSha256)

        suspend fun listAgentFiles(query: String? = null): Result<List<HostFileEntry>> {
            val agent = state.value.agent ?: return Result.failure(IllegalStateException("Agente no disponible"))
            if (!agent.online || agent.redacted) return Result.failure(IllegalStateException("Explorador no disponible"))
            val cwd = agent.cwd?.takeIf { it.isNotBlank() } ?: return Result.failure(IllegalStateException("Carpeta no disponible"))
            return when (val r = hostRepo.listFiles(agent.machineId, cwd, query = query, limit = 60)) {
                is HostResult.Ok -> Result.success(r.value.files)
                is HostResult.Failed -> Result.failure(IllegalStateException(r.message))
            }
        }

        suspend fun readAgentFile(path: String): Result<HostFileReadResult> {
            val agent = state.value.agent ?: return Result.failure(IllegalStateException("Agente no disponible"))
            if (!agent.online || agent.redacted) return Result.failure(IllegalStateException("Lectura no disponible"))
            val cwd = agent.cwd?.takeIf { it.isNotBlank() } ?: return Result.failure(IllegalStateException("Carpeta no disponible"))
            return when (val r = hostRepo.readFile(agent.machineId, cwd, path)) {
                is HostResult.Ok -> Result.success(r.value)
                is HostResult.Failed -> Result.failure(IllegalStateException(r.message))
            }
        }

        private val termUnlock = TermUnlockWindow().also(::registerTermUnlock)

        fun clearTermUnlock() {
            termUnlock.clear()
        }

        suspend fun termSnapshot(
            paneId: String,
            backend: String? = null,
            lines: Int = 120,
            ifNoneMatch: String? = null,
        ): Result<HostTermSnapshotResult> {
            val agent = state.value.agent ?: return Result.failure(IllegalStateException("Agente no disponible"))
            if (!agent.online || agent.redacted) return Result.failure(IllegalStateException("Terminal no disponible"))
            return when (val r = hostRepo.termSnapshot(agent.machineId, paneId, backend, lines, ifNoneMatch)) {
                is HostResult.Ok -> Result.success(r.value)
                is HostResult.Failed -> Result.failure(IllegalStateException(r.message))
            }
        }

        suspend fun termInput(
            paneId: String,
            backend: String? = null,
            text: String? = null,
            keys: List<String>? = null,
        ): Result<HostTermInputResult> {
            val agent = state.value.agent ?: return Result.failure(IllegalStateException("Agente no disponible"))
            if (!agent.online || agent.redacted) return Result.failure(IllegalStateException("Terminal no disponible"))
            if (!termUnlock.isUnlocked(agent.agentId, paneId)) {
                when (gate.authenticateFresh("Enviar entrada de terminal", "Desbloqueo válido por 60 s para esta terminal")) {
                    dev.j3pf.rp.data.ports.BiometricAuthResult.OK -> termUnlock.grant(agent.agentId, paneId)
                    dev.j3pf.rp.data.ports.BiometricAuthResult.UNAVAILABLE ->
                        return Result.failure(
                            IllegalStateException("Configura un bloqueo de pantalla para enviar entrada de terminal"),
                        )
                    dev.j3pf.rp.data.ports.BiometricAuthResult.FAILED ->
                        return Result.failure(IllegalStateException("Desbloqueo cancelado"))
                }
            }
            return when (val r = hostRepo.termInput(agent.machineId, paneId, backend, text, keys)) {
                is HostResult.Ok -> Result.success(r.value)
                is HostResult.Failed -> Result.failure(IllegalStateException(r.message))
            }
        }

        suspend fun openDevPortPreview(port: Int): Result<String> {
            val agent = state.value.agent ?: return Result.failure(IllegalStateException("Agente no disponible"))
            if (!agent.online || agent.redacted) return Result.failure(IllegalStateException("Preview no disponible"))
            return when (val r = hostRepo.openPreview(agent.machineId, agent.agentId, port)) {
                is HostResult.Ok -> {
                    val url = resolvePreviewUrl(r.value, hostRepo.currentRelayUrl())
                    if (url != null) {
                        Result.success(url)
                    } else {
                        Result.failure(IllegalStateException("URL de preview inválida"))
                    }
                }
                is HostResult.Failed -> Result.failure(IllegalStateException(r.message))
            }
        }

        suspend fun queryAgentMemory(
            query: String? = null,
            allProjects: Boolean = false,
            limit: Int = 30,
        ): Result<HostMemoryResult> {
            val agent = state.value.agent ?: return Result.failure(IllegalStateException("Agente no disponible"))
            if (!agent.online || agent.redacted) return Result.failure(IllegalStateException("Memoria no disponible"))
            return when (
                val r =
                    hostRepo.queryMemory(
                        machineId = agent.machineId,
                        cwd = agent.cwd,
                        allProjects = allProjects,
                        query = query,
                        limit = limit,
                    )
            ) {
                is HostResult.Ok -> Result.success(r.value)
                is HostResult.Failed -> Result.failure(IllegalStateException(r.message))
            }
        }

        suspend fun getGentleControlState(): Result<AgentControlResult> = sendGentleControl(action = "get_state")

        suspend fun setGentlePermissionMode(mode: String): Result<AgentControlResult> =
            sendGentleControl(action = "set_permission_mode", mode = mode)

        suspend fun setGentleReviewMode(
            enabled: Boolean,
            scope: String = "clone",
        ): Result<AgentControlResult> = sendGentleControl(action = "set_review_mode", enabled = enabled, scope = scope)

        suspend fun cancelGentleSubagent(taskId: String): Result<AgentControlResult> =
            sendGentleControl(action = "cancel_subagent", taskId = taskId.trim().take(128))

        suspend fun applyGentleProfile(
            profile: String,
            profileMode: String = "session",
            confirmation: String? = null,
        ): Result<AgentControlResult> =
            sendGentleControl(
                action = "apply_profile",
                profile = profile.trim().take(128),
                profileMode = profileMode,
                confirmation = confirmation?.trim()?.take(128)?.takeIf { it.isNotEmpty() },
            )

        suspend fun clearGentleProfile(): Result<AgentControlResult> = sendGentleControl(action = "clear_profile")

        private val _parkedProfileDrafts = MutableStateFlow<Map<String, ParkedProfileDraft>>(emptyMap())
        val parkedProfileDrafts: StateFlow<Map<String, ParkedProfileDraft>> = _parkedProfileDrafts.asStateFlow()

        fun parkProfileDraft(
            profileName: String,
            base: ParsedProfileConfig,
            baseJson: JsonObject,
            draft: ParsedProfileConfig,
        ) {
            _parkedProfileDrafts.update { ProfileDraftParking.park(it, profileName, base, baseJson, draft) }
        }

        fun markProfileDraftStale(
            profileName: String,
            message: String? = null,
        ) {
            _parkedProfileDrafts.update { ProfileDraftParking.markStale(it, profileName, message) }
        }

        fun rebaseProfileDraft(
            profileName: String,
            freshBase: ParsedProfileConfig,
            freshBaseJson: JsonObject,
        ) {
            _parkedProfileDrafts.update { ProfileDraftParking.rebaseOnReload(it, profileName, freshBase, freshBaseJson) }
        }

        fun discardProfileDraft(profileName: String) {
            _parkedProfileDrafts.update { ProfileDraftParking.discard(it, profileName) }
        }

        suspend fun getGentleProfileEditor(): Result<AgentControlResult> =
            runGentleControlAction(AgentControlRequest(agentId = "", action = "get_profile_editor"))

        suspend fun saveGentleProfile(
            profile: String,
            draft: GentleProfileDraft,
            base: JsonObject? = null,
        ): Result<AgentControlResult> {
            val cleanName = profile.trim().take(128)
            val result =
                runGentleControlAction(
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
                    "saved" -> discardProfileDraft(cleanName)
                    "stale" ->
                        markProfileDraftStale(
                            cleanName,
                            res.profileSave
                                ?.notes
                                ?.firstOrNull()
                                ?.text
                                ?: res.error,
                        )
                }
            }
            return result
        }

        private fun markSessionSwitching() {
            synchronized(lifecycleLock) {
                if (cleared) return
                sessionSwitchTimeoutJob?.cancel()
                sessionSwitchTimeoutJob = null
            }
            extra.update { it.copy(switchingSession = true) }
            val job =
                viewModelScope.launch {
                    kotlinx.coroutines.delay(sessionSwitchTimeoutMs)
                    clearSessionSwitching()
                }
            synchronized(lifecycleLock) {
                if (cleared) {
                    job.cancel()
                } else if (!job.isCompleted) {
                    sessionSwitchTimeoutJob?.cancel()
                    sessionSwitchTimeoutJob = job
                }
            }
        }

        private fun clearSessionSwitching() {
            synchronized(lifecycleLock) {
                sessionSwitchTimeoutJob?.cancel()
                sessionSwitchTimeoutJob = null
            }
            extra.update { if (it.switchingSession) it.copy(switchingSession = false) else it }
        }

        suspend fun switchGentleSession(sessionId: String): Result<AgentControlResult> {
            val agent = state.value.agent
            val canSwitch = agent != null && !state.value.readOnly && agent.online && !agent.redacted
            val snapshotGenBefore = synchronized(lifecycleLock) { historySnapshotGeneration }
            if (canSwitch) {
                markSessionSwitching()
            }
            val result =
                try {
                    sendGentleControl(action = "switch_session", sessionId = sessionId.trim().take(256))
                } catch (e: CancellationException) {
                    if (canSwitch) clearSessionSwitching()
                    throw e
                }
            if (result.getOrNull()?.ok != true) {
                if (canSwitch) clearSessionSwitching()
            } else if (synchronized(lifecycleLock) { historySnapshotGeneration } != snapshotGenBefore) {
                clearSessionSwitching()
            }
            return result
        }

        suspend fun runGentleControlAction(req: AgentControlRequest): Result<AgentControlResult> {
            val agent = state.value.agent ?: return Result.failure(IllegalStateException("Agente no disponible"))
            if (state.value.readOnly || !agent.online || agent.redacted) {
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
                when (gate.authenticate(authPrompt.first, authPrompt.second)) {
                    dev.j3pf.rp.data.ports.BiometricAuthResult.OK -> {}
                    dev.j3pf.rp.data.ports.BiometricAuthResult.UNAVAILABLE ->
                        return Result.failure(
                            IllegalStateException("Configura un bloqueo de pantalla para autorizar esta acción"),
                        )
                    dev.j3pf.rp.data.ports.BiometricAuthResult.FAILED ->
                        return Result.failure(IllegalStateException("Autenticación biométrica cancelada"))
                }
            }
            return when (val r = hostRepo.agentControl(req.copy(agentId = agent.agentId))) {
                is HostResult.Ok -> Result.success(r.value)
                is HostResult.Failed -> Result.failure(IllegalStateException(r.message))
            }
        }

        suspend fun loadAgyArtifacts(conversationId: String): Result<dev.j3pf.rp.protocol.HostAgyArtifactsResult> {
            val agent = state.value.agent ?: return Result.failure(IllegalStateException("Agente no disponible"))
            if (state.value.readOnly || !agent.online || agent.redacted) {
                return Result.failure(IllegalStateException("Artefactos no disponibles para esta sesión"))
            }
            return when (
                val r =
                    hostRepo.agyArtifacts(
                        dev.j3pf.rp.protocol.HostAgyArtifactsRequest(
                            machineId = agent.machineId,
                            conversationId = conversationId,
                        ),
                    )
            ) {
                is HostResult.Ok -> Result.success(r.value)
                is HostResult.Failed -> Result.failure(IllegalStateException(r.message))
            }
        }

        private suspend fun sendGentleControl(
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
            val agent = state.value.agent ?: return Result.failure(IllegalStateException("Agente no disponible"))
            if (state.value.readOnly || !agent.online || agent.redacted) {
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
                when (gate.authenticate(authPrompt.first, authPrompt.second)) {
                    dev.j3pf.rp.data.ports.BiometricAuthResult.OK -> {}
                    dev.j3pf.rp.data.ports.BiometricAuthResult.UNAVAILABLE ->
                        return Result.failure(
                            IllegalStateException("Configura un bloqueo de pantalla para autorizar esta acción"),
                        )
                    dev.j3pf.rp.data.ports.BiometricAuthResult.FAILED ->
                        return Result.failure(IllegalStateException("Autenticación biométrica cancelada"))
                }
            }
            return when (
                val r =
                    hostRepo.agentControl(
                        AgentControlRequest(
                            agentId = agent.agentId,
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
                    )
            ) {
                is HostResult.Ok -> Result.success(r.value)
                is HostResult.Failed -> Result.failure(IllegalStateException(r.message))
            }
        }

        private fun putLocalIfActive(
            id: String,
            att: LocalAttachment,
        ): Boolean {
            val stored =
                synchronized(lifecycleLock) {
                    if (cleared) {
                        false
                    } else {
                        local[id] = att
                        true
                    }
                }
            if (!stored) {
                attachmentsRepo.discard(att)
            }
            return stored
        }

        private fun replace(
            id: String,
            f: (AttachmentUi) -> AttachmentUi,
        ) = extra.update { s -> s.copy(attachments = s.attachments.map { if (it.id == id) f(it) else it }) }

        private fun throttledProgressUpdater(id: String): (Float) -> Unit {
            var lastProgress = -1f
            var lastUpdateMs = 0L
            return { progress ->
                val nowMs = System.nanoTime() / 1_000_000L
                val delta = abs(progress - lastProgress)
                if (progress >= 1f ||
                    lastProgress < 0f ||
                    delta >= UPLOAD_PROGRESS_MIN_DELTA ||
                    nowMs - lastUpdateMs >= UPLOAD_PROGRESS_MIN_INTERVAL_MS
                ) {
                    lastProgress = progress
                    lastUpdateMs = nowMs
                    replace(id) { it.copy(progress = progress) }
                }
            }
        }

        // ───────────────────────────── Envío ─────────────────────────────

        fun send(
            text: String,
            onSent: () -> Unit,
        ) = send(text = text, onSent = onSent, onRestoreDraft = {})

        private data class ClaimedSend(
            val sentAttachments: List<Pair<String, dev.j3pf.rp.protocol.AttachmentRef>>,
            val sentUiAttachments: List<AttachmentUi>,
            val refs: List<dev.j3pf.rp.protocol.AttachmentRef>,
            val takenLocals: Map<String, LocalAttachment>,
            val choice: DeliveryChoice,
            val workingDelivery: String,
        )

        fun send(
            text: String,
            onSent: () -> Unit,
            onRestoreDraft: (String) -> Unit,
        ) {
            val body = text.trim()
            val s = state.value
            val workingNow = s.agent?.status == "working"
            if (
                MessageQueueHelper.shouldQueueLocally(
                    working = workingNow,
                    workingDelivery = extra.value.workingDelivery,
                    body = body,
                    hasAttachments = extra.value.attachments.isNotEmpty(),
                )
            ) {
                val next =
                    synchronized(lifecycleLock) {
                        suppressAutoFlush = false
                        MessageQueueHelper.enqueue(_queuedMessages.value, body).also {
                            _queuedMessages.value = it
                        }
                    }
                val relayId = chats.currentRelayId()
                chats.runInRepositoryScope {
                    chatQueueStore.replace(relayId, agentId, next, System.currentTimeMillis())
                }
                clearDraftImmediately()
                onSent()
                return
            }
            sendImmediate(
                text = text,
                onSent = onSent,
                onRestoreDraft = onRestoreDraft,
                forceAutoDelivery = false,
                includeComposerState = true,
            )
        }

        fun editQueuedMessage(
            index: Int,
            currentDraft: String,
            onUpdateDraft: (String) -> Unit,
        ) {
            val (picked, rest) =
                synchronized(lifecycleLock) {
                    val res = MessageQueueHelper.popAt(_queuedMessages.value, index)
                    _queuedMessages.value = res.second
                    res
                }
            val relayId = chats.currentRelayId()
            chats.runInRepositoryScope {
                chatQueueStore.replace(relayId, agentId, rest, System.currentTimeMillis())
            }
            picked?.let { q ->
                val next = MessageQueueHelper.putAheadOfDraft(q, currentDraft)
                setDraft(next)
                onUpdateDraft(next)
            }
        }

        fun removeQueuedMessage(index: Int) {
            val rest =
                synchronized(lifecycleLock) {
                    val (_, remaining) = MessageQueueHelper.popAt(_queuedMessages.value, index)
                    _queuedMessages.value = remaining
                    remaining
                }
            val relayId = chats.currentRelayId()
            chats.runInRepositoryScope {
                chatQueueStore.replace(relayId, agentId, rest, System.currentTimeMillis())
            }
        }

        fun sendQueuedNow(index: Int) {
            val s = state.value
            val peeked =
                synchronized(lifecycleLock) {
                    if (authenticatingQueuedSend || extra.value.sending) return
                    val item = _queuedMessages.value.getOrNull(index) ?: return
                    authenticatingQueuedSend = true
                    item
                }
            viewModelScope.launch {
                try {
                    if (needsAuth(s.choice)) {
                        when (
                            gate.authenticate(
                                "Enviar mensaje en cola",
                                "Este mensaje autoriza acciones en modo Auto",
                            )
                        ) {
                            dev.j3pf.rp.data.ports.BiometricAuthResult.OK -> {}
                            dev.j3pf.rp.data.ports.BiometricAuthResult.UNAVAILABLE -> {
                                extra.update {
                                    it.copy(message = "Configura un bloqueo de pantalla para enviar como tecleado")
                                }
                                return@launch
                            }
                            dev.j3pf.rp.data.ports.BiometricAuthResult.FAILED -> {
                                extra.update { it.copy(message = "Desbloqueo cancelado") }
                                return@launch
                            }
                        }
                    }
                    withTimeoutOrNull(800L) { session.abortAndWait() }
                    kotlinx.coroutines.delay(160)
                    val candidate =
                        synchronized(lifecycleLock) {
                            val current = _queuedMessages.value
                            val resolvedIdx =
                                if (current.getOrNull(index) == peeked) {
                                    index
                                } else {
                                    current.indexOf(peeked)
                                }
                            if (resolvedIdx < 0) null else current[resolvedIdx]
                        } ?: return@launch
                    var restToPersist: List<String>? = null
                    val claimed =
                        sendImmediate(
                            text = candidate,
                            onSent = {},
                            onRestoreDraft = {},
                            forceAutoDelivery = true,
                            includeComposerState = false,
                            onClaimedInLock = {
                                val current = _queuedMessages.value
                                val resolvedIdx =
                                    if (current.getOrNull(index) == candidate) {
                                        index
                                    } else {
                                        current.indexOf(candidate)
                                    }
                                if (resolvedIdx < 0) {
                                    false
                                } else {
                                    val (picked, rest) = MessageQueueHelper.popAt(current, resolvedIdx)
                                    if (picked == null) {
                                        false
                                    } else {
                                        _queuedMessages.value = rest
                                        restToPersist = rest
                                        true
                                    }
                                }
                            },
                        )
                    if (claimed) {
                        restToPersist?.let { rest ->
                            val relayId = chats.currentRelayId()
                            chatQueueStore.replace(relayId, agentId, rest, System.currentTimeMillis())
                        }
                    }
                } finally {
                    synchronized(lifecycleLock) {
                        authenticatingQueuedSend = false
                    }
                }
            }
        }

        fun flushNextQueuedIfIdle() {
            val s = state.value
            val status = s.agent?.status
            val busy = status == "working" || status == "compacting"
            if (busy || s.agent?.online != true || s.sending || s.switchingSession) return
            if (needsAuth(s.choice)) return
            val head =
                synchronized(lifecycleLock) {
                    if (suppressAutoFlush || authenticatingQueuedSend || _queuedMessages.value.isEmpty()) {
                        return@synchronized null
                    }
                    _queuedMessages.value.firstOrNull()
                } ?: return
            var restToPersist: List<String>? = null
            val claimed =
                sendImmediate(
                    text = head,
                    onSent = {},
                    onRestoreDraft = {},
                    forceAutoDelivery = true,
                    includeComposerState = false,
                    onClaimedInLock = {
                        if (suppressAutoFlush || authenticatingQueuedSend) return@sendImmediate false
                        val current = _queuedMessages.value
                        if (current.firstOrNull() != head) return@sendImmediate false
                        val (picked, rest) = MessageQueueHelper.popAt(current, 0)
                        if (picked == null) {
                            false
                        } else {
                            _queuedMessages.value = rest
                            restToPersist = rest
                            true
                        }
                    },
                )
            if (claimed) {
                restToPersist?.let { rest ->
                    val relayId = chats.currentRelayId()
                    chats.runInRepositoryScope {
                        chatQueueStore.replace(relayId, agentId, rest, System.currentTimeMillis())
                    }
                }
            }
        }

        private fun sendImmediate(
            text: String,
            onSent: () -> Unit,
            onRestoreDraft: (String) -> Unit,
            forceAutoDelivery: Boolean,
            includeComposerState: Boolean = true,
            onClaimedInLock: (() -> Boolean)? = null,
        ): Boolean {
            val body = text.trim()
            val s = state.value
            val claimed =
                synchronized(lifecycleLock) {
                    if (cleared) return false
                    val e = extra.value
                    if (includeComposerState) {
                        if (body.isEmpty() && e.attachments.isEmpty()) return false
                        val canSendNow =
                            !e.sending &&
                                !e.switchingSession &&
                                e.attachments.none { it.state != UploadState.DONE && it.state != UploadState.ERROR }
                        if (!canSendNow) return false
                        if (e.attachments.any { it.state == UploadState.ERROR }) {
                            extra.update { it.copy(message = "Quita los adjuntos con error antes de enviar") }
                            return false
                        }
                    } else {
                        if (body.isEmpty()) return false
                        val canSendNow = !e.sending && !e.switchingSession
                        if (!canSendNow) return false
                    }
                    if (onClaimedInLock != null && !onClaimedInLock()) {
                        return false
                    }
                    suppressAutoFlush = false
                    val sentAttachments =
                        if (includeComposerState) {
                            e.attachments.mapNotNull { a -> a.toRef()?.let { a.id to it } }
                        } else {
                            emptyList()
                        }
                    val sentIds = sentAttachments.map { it.first }.toSet()
                    val sentUiAttachments =
                        if (includeComposerState) {
                            e.attachments.filter { it.id in sentIds }
                        } else {
                            emptyList()
                        }
                    val refs = sentAttachments.map { it.second }
                    val takenLocals =
                        if (includeComposerState) {
                            sentIds.mapNotNull { id -> local.remove(id)?.let { id to it } }.toMap()
                        } else {
                            emptyMap()
                        }
                    extra.update {
                        it.copy(
                            sending = true,
                            interactiveUnavailable = false,
                            message = null,
                            attachments =
                                if (includeComposerState) {
                                    it.attachments.filterNot { a -> a.id in sentIds }
                                } else {
                                    it.attachments
                                },
                        )
                    }
                    ClaimedSend(
                        sentAttachments = sentAttachments,
                        sentUiAttachments = sentUiAttachments,
                        refs = refs,
                        takenLocals = takenLocals,
                        choice = e.choice,
                        workingDelivery = e.workingDelivery,
                    )
                }

            val sentAttachments = claimed.sentAttachments
            val sentUiAttachments = claimed.sentUiAttachments
            val refs = claimed.refs
            val takenLocals = claimed.takenLocals
            val choice = claimed.choice
            val workingDelivery = claimed.workingDelivery

            val working = !forceAutoDelivery && s.agent?.status == "working"
            val delivery = if (working) workingDelivery else Delivery.AUTO
            val method =
                when (choice) {
                    DeliveryChoice.TYPED -> DeliveryMethod.INTERACTIVE
                    DeliveryChoice.EXTENSION -> DeliveryMethod.API
                    else -> DeliveryMethod.AUTO
                }
            val isSlash = body.startsWith("/")
            val asCommand = isSlash && (choice == DeliveryChoice.COMMAND || choice == DeliveryChoice.AUTO)
            val imageFilesToCache =
                sentAttachments.mapNotNull { (id, ref) ->
                    if (ref.mime.startsWith("image/")) {
                        takenLocals[id]?.file?.let { file -> ref.blobId to file }
                    } else {
                        null
                    }
                }
            val clientMsgId = Ulid.new()
            val relayId = chats.currentRelayId()
            val visibleItemsSnapshot = session.state.value.items
            if (includeComposerState) {
                clearDraftImmediately()
            }
            onSent()
            val sendDeferred =
                chats.runInRepositoryScope {
                    var handedBackToViewModel = false
                    try {
                        if (body.isNotEmpty()) {
                            heldDraftReconciler.holdBeforeSend(
                                relayId = relayId,
                                agentId = agentId,
                                clientMsgId = clientMsgId,
                                text = text,
                                visibleItems = visibleItemsSnapshot,
                                now = System.currentTimeMillis(),
                            )
                        }
                        for ((blobId, file) in imageFilesToCache) {
                            attachmentsRepo.cacheSentImage(blobId, file)
                        }
                        val res = session.send(body, refs, delivery, method, asCommand, clientMsgId = clientMsgId)
                        val reconciled =
                            if (body.isNotEmpty()) {
                                heldDraftReconciler.onSendResult(clientMsgId, res)
                            } else {
                                dev.j3pf.rp.data.chat.HeldDraftReconcileResult()
                            }
                        if (res is SendResult.Failed) {
                            if (reconciled.hasRestored) {
                                synchronized(lifecycleLock) {
                                    draftSaveJob?.cancel()
                                    draftSaveJob = null
                                    pendingDraftDirty = false
                                }
                                val merged = HeldDraftReconciler.prependRestoredToDraft(reconciled.restoredTexts, _draft.value)
                                drafts[agentId] = merged
                                _draft.value = merged
                                draftStore.put(relayId, agentId, merged, System.currentTimeMillis())
                            } else if (body.isNotEmpty()) {
                                drafts.putIfAbsent(agentId, text)
                            }
                            synchronized(lifecycleLock) {
                                if (!cleared) {
                                    takenLocals.forEach { (id, att) -> local[id] = att }
                                    handedBackToViewModel = true
                                }
                            }
                        } else if (res is SendResult.Delivered && reconciled.hasRestored) {
                            synchronized(lifecycleLock) {
                                draftSaveJob?.cancel()
                                draftSaveJob = null
                                pendingDraftDirty = false
                            }
                            val merged = HeldDraftReconciler.prependRestoredToDraft(reconciled.restoredTexts, _draft.value)
                            drafts[agentId] = merged
                            _draft.value = merged
                            draftStore.put(relayId, agentId, merged, System.currentTimeMillis())
                        }
                        res to reconciled
                    } finally {
                        if (!handedBackToViewModel) {
                            takenLocals.values.forEach(attachmentsRepo::discard)
                        }
                    }
                }
            viewModelScope.launch {
                try {
                    val (res, reconciled) = sendDeferred.await()
                    when (res) {
                        is SendResult.Delivered -> {
                            val err = res.ack?.error
                            val unavailable = err == "interactive_unavailable" || err == "herdr_unavailable"
                            if (reconciled.hasRestored && isActive) {
                                onRestoreDraft(_draft.value)
                            }
                            extra.update {
                                it.copy(
                                    sending = false,
                                    interactiveUnavailable = unavailable,
                                    message =
                                        mapDeliveryErrorMessage(err)
                                            ?: if (res.ack?.isFailure == true) {
                                                HeldDraftNotices.DELIVERY_FAILED
                                            } else if (res.ack?.disposition == "typed_after_dialog") {
                                                "Se enviará al cerrarse el diálogo"
                                            } else {
                                                null
                                            },
                                )
                            }
                        }

                        SendResult.Queued -> {
                            extra.update {
                                it.copy(
                                    sending = false,
                                    message = "Sin conexión: se enviará al volver la red",
                                )
                            }
                        }

                        is SendResult.Failed -> {
                            val unavailable = res.reason == "interactive_unavailable" || res.reason == "herdr_unavailable"
                            if (body.isNotEmpty() && isActive) {
                                onRestoreDraft(_draft.value.ifEmpty { text })
                            }
                            val mapped = mapDeliveryErrorMessage(res.reason)
                            val fallbackNotice =
                                if (mapped != null) {
                                    mapped
                                } else {
                                    val clean = res.reason.trim()
                                    val isGenericReject =
                                        clean.isEmpty() ||
                                            clean.equals("rejected", ignoreCase = true) ||
                                            clean.equals("rechazado", ignoreCase = true)
                                    if (isGenericReject) {
                                        HeldDraftNotices.DELIVERY_FAILED
                                    } else {
                                        "${HeldDraftNotices.DELIVERY_FAILED}: $clean"
                                    }
                                }
                            extra.update {
                                it.copy(
                                    sending = false,
                                    attachments =
                                        if (sentUiAttachments.isEmpty()) {
                                            it.attachments
                                        } else {
                                            val existingIds = it.attachments.mapTo(HashSet()) { a -> a.id }
                                            sentUiAttachments.filterNot { a -> a.id in existingIds } + it.attachments
                                        },
                                    interactiveUnavailable = unavailable,
                                    message = fallbackNotice,
                                )
                            }
                        }
                    }
                } finally {
                    extra.update { it.copy(sending = false) }
                }
            }
            return true
        }

        /**
         * Envía la respuesta de una tarjeta interactiva `gentle_ui` de forma aislada respecto al
         * compositor: nunca lee, adjunta ni descarta los adjuntos en curso/con error ni borra el
         * borrador de texto del usuario.
         */
        fun sendGentleUiAction(formattedReply: String) {
            val s = state.value
            val body = formattedReply.trim()
            if (body.isEmpty() || s.readOnly || s.sending) return
            val working = s.agent?.status == "working"
            val delivery = if (working) s.workingDelivery else Delivery.AUTO
            val method =
                when (s.choice) {
                    DeliveryChoice.TYPED -> DeliveryMethod.INTERACTIVE
                    DeliveryChoice.EXTENSION -> DeliveryMethod.API
                    else -> DeliveryMethod.AUTO
                }
            extra.update { it.copy(sending = true, interactiveUnavailable = false) }
            val sendDeferred =
                chats.runInRepositoryScope {
                    session.send(body, emptyList(), delivery, method, asCommand = false)
                }
            viewModelScope.launch {
                val res =
                    try {
                        sendDeferred.await()
                    } finally {
                        extra.update { it.copy(sending = false) }
                    }
                when (res) {
                    is SendResult.Delivered -> {
                        val err = res.ack?.error
                        val unavailable = err == "interactive_unavailable" || err == "herdr_unavailable"
                        extra.update {
                            it.copy(
                                interactiveUnavailable = unavailable,
                                message =
                                    mapDeliveryErrorMessage(err)
                                        ?: if (res.ack?.disposition == "typed_after_dialog") {
                                            "Se enviará al cerrarse el diálogo"
                                        } else {
                                            null
                                        },
                            )
                        }
                    }

                    SendResult.Queued -> {
                        extra.update {
                            it.copy(
                                message = "Sin conexión: se enviará al volver la red",
                            )
                        }
                    }

                    is SendResult.Failed -> {
                        val unavailable = res.reason == "interactive_unavailable" || res.reason == "herdr_unavailable"
                        extra.update {
                            it.copy(
                                interactiveUnavailable = unavailable,
                                message = mapDeliveryErrorMessage(res.reason) ?: res.reason,
                            )
                        }
                    }
                }
            }
        }

        private fun mapDeliveryErrorMessage(code: String?): String? =
            when (code) {
                "agent_blocked" -> "El agente espera un diálogo en la terminal; el mensaje quedó en cola"
                "interactive_unavailable" -> "No se pudo teclear en la terminal: el mensaje no autoriza acciones en Auto"
                "herdr_unavailable" -> "herdr no está disponible en esa PC"
                "e2e_unseal_failed" ->
                    "El agente no pudo descifrar el mensaje (clave E2E desfasada o E2E desactivado en la PC). Revisa /rp e2e o re-empareja."
                else -> null
            }

        /** "Pasar a Normal": `/gentle:mode normal` como comando (último recurso si no hay entrega interactiva). */
        fun switchToNormal() {
            viewModelScope.launch {
                val res = session.send("/gentle:mode normal", emptyList(), Delivery.AUTO, DeliveryMethod.AUTO, asCommand = true)
                extra.update {
                    it.copy(
                        interactiveUnavailable = false,
                        message = if (res is SendResult.Failed) res.reason else "Modo de permisos: Normal",
                    )
                }
            }
        }

        private suspend fun stampSeen(
            seq: Long,
            doneSeq: Long,
        ) {
            val relayId = chats.currentRelayId()
            val existing = agentSeenStore.get(relayId, agentId)
            val effectiveSeq = maxOf(seq, existing?.lastSeenSeq ?: 0L)
            val effectiveDoneSeq = maxOf(doneSeq, existing?.lastSeenDoneSeq ?: 0L)
            agentsRepo.clearLocalFallbackDone(agentId)
            agentSeenStore.markSeen(
                relayId = relayId,
                agentId = agentId,
                lastSeenSeq = effectiveSeq,
                lastSeenDoneSeq = effectiveDoneSeq,
                lastSeenAt = System.currentTimeMillis(),
            )
        }

        override fun onCleared() {
            flushPendingDraftPersist()
            val currentAgent = state.value.agent
            val finalSeq = maxOf(currentAgent?.lastSeq ?: 0L, session.state.value.lastSeq)
            val finalDoneSeq = currentAgent?.lastDoneSeq ?: 0L
            chats.runInRepositoryScope {
                stampSeen(finalSeq, finalDoneSeq)
            }
            attachmentJobs.values.forEach { it.cancel() }
            attachmentJobs.clear()
            removedAttachments.clear()
            val toDiscard =
                synchronized(lifecycleLock) {
                    cleared = true
                    sessionSwitchTimeoutJob?.cancel()
                    sessionSwitchTimeoutJob = null
                    val pending = local.values.toList()
                    local.clear()
                    pending
                }
            toDiscard.forEach(attachmentsRepo::discard)
            chats.release(agentId)
        }

        companion object {
            private const val SESSION_SWITCH_TIMEOUT_MS = 10_000L
            internal const val DRAFT_PERSIST_DEBOUNCE_MS = 300L
            private const val UPLOAD_PROGRESS_MIN_DELTA = 0.05f
            private const val UPLOAD_PROGRESS_MIN_INTERVAL_MS = 100L
            private val drafts = java.util.concurrent.ConcurrentHashMap<String, String>()
            private val activeTermUnlocks =
                java.util.concurrent.CopyOnWriteArrayList<java.lang.ref.WeakReference<TermUnlockWindow>>()

            private fun registerTermUnlock(window: TermUnlockWindow) {
                activeTermUnlocks.removeIf { it.get() == null }
                activeTermUnlocks.add(java.lang.ref.WeakReference(window))
            }

            fun clearAllTermUnlocks() {
                for (ref in activeTermUnlocks) {
                    val window = ref.get()
                    if (window != null) {
                        window.clear()
                    } else {
                        activeTermUnlocks.remove(ref)
                    }
                }
            }

            fun clearDrafts() {
                drafts.clear()
            }
        }
    }
