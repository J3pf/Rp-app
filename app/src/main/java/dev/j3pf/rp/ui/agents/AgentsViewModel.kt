package dev.j3pf.rp.ui.agents

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.j3pf.rp.data.chat.HeldDraftNotices
import dev.j3pf.rp.data.db.InMemoryHeldDraftStore
import dev.j3pf.rp.data.net.AnswerOutcome
import dev.j3pf.rp.data.net.RelayConnection
import dev.j3pf.rp.data.ports.AgentSeenRecord
import dev.j3pf.rp.data.ports.AgentSeenStore
import dev.j3pf.rp.data.ports.ArchivedAgentsResult
import dev.j3pf.rp.data.ports.BiometricAuthResult
import dev.j3pf.rp.data.ports.BiometricAuthorizer
import dev.j3pf.rp.data.ports.CloseOutcome
import dev.j3pf.rp.data.ports.HeldDraftStore
import dev.j3pf.rp.data.ports.HostResult
import dev.j3pf.rp.data.repo.AgentsRepository
import dev.j3pf.rp.data.repo.AppSettings
import dev.j3pf.rp.data.repo.ChatRepository
import dev.j3pf.rp.data.repo.HostRepository
import dev.j3pf.rp.data.repo.MachinesRepository
import dev.j3pf.rp.data.repo.PromptsRepository
import dev.j3pf.rp.data.repo.SendResult
import dev.j3pf.rp.data.repo.SettingsRepository
import dev.j3pf.rp.data.secure.SecretStore
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.Answer
import dev.j3pf.rp.protocol.ArchivedAgentSummary
import dev.j3pf.rp.protocol.Danger
import dev.j3pf.rp.protocol.HostGentleBotsRequest
import dev.j3pf.rp.protocol.HostGentleBotsResult
import dev.j3pf.rp.protocol.HostGentleSessionsRequest
import dev.j3pf.rp.protocol.HostGentleSessionsResult
import dev.j3pf.rp.protocol.MachineSummary
import dev.j3pf.rp.protocol.Prompt
import dev.j3pf.rp.protocol.PromptCategory
import dev.j3pf.rp.protocol.isManagedWorktreePath
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Estado de la sección Archivados y del diálogo de cierre; vive en el view model, no en Room. */
data class AgentsLifecycleState(
    val forgetAgentId: String? = null,
    val archivedAgents: List<ArchivedAgentSummary> = emptyList(),
    val archivedNextBefore: Long? = null,
    val archivedLoading: Boolean = false,
    val archivedError: String? = null,
    val message: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AgentsViewModel
    internal constructor(
        machines: MachinesRepository,
        agents: AgentsRepository,
        private val settings: SettingsRepository,
        private val connection: RelayConnection,
        private val hostRepo: HostRepository,
        openPrompts: Flow<List<Prompt>> = flowOf(emptyList()),
        seenByAgentId: Flow<Map<String, AgentSeenRecord>> = flowOf(emptyMap()),
        private val promptsRepo: PromptsRepository? = null,
        private val chats: ChatRepository? = null,
        private val heldDraftStore: HeldDraftStore = InMemoryHeldDraftStore(),
        private val gate: BiometricAuthorizer? = null,
    ) : ViewModel() {
        @Inject
        constructor(
            machines: MachinesRepository,
            agents: AgentsRepository,
            settings: SettingsRepository,
            connection: RelayConnection,
            hostRepo: HostRepository,
            prompts: PromptsRepository,
            secrets: SecretStore,
            agentSeenStore: AgentSeenStore,
            chats: ChatRepository,
            heldDraftStore: HeldDraftStore,
            gate: BiometricAuthorizer,
        ) : this(
            machines = machines,
            agents = agents,
            settings = settings,
            connection = connection,
            hostRepo = hostRepo,
            openPrompts = prompts.open,
            seenByAgentId =
                secrets.session.flatMapLatest { s ->
                    val relayId = s?.relayId ?: "local"
                    agentSeenStore.observe(relayId).map { list -> list.associateBy { it.agentId } }
                },
            promptsRepo = prompts,
            chats = chats,
            heldDraftStore = heldDraftStore,
            gate = gate,
        )

        private val isRefreshing = MutableStateFlow(false)
        private val _deferredPromptIds = MutableStateFlow<Set<String>>(emptySet())
        private val _busyPromptId = MutableStateFlow<String?>(null)
        val busyPromptId: StateFlow<String?> = _busyPromptId.asStateFlow()
        private val _quickSendBusy = MutableStateFlow(false)
        val quickSendBusy: StateFlow<Boolean> = _quickSendBusy.asStateFlow()
        private var latestRequireUnlockToApprove: Boolean = true
        private val _lifecycleState = MutableStateFlow(AgentsLifecycleState())
        val lifecycleState: StateFlow<AgentsLifecycleState> = _lifecycleState.asStateFlow()

        private data class BaseInputs(
            val machines: List<MachineSummary>,
            val agents: List<AgentSummary>,
            val prompts: List<Prompt>,
            val settings: AppSettings,
            val refreshing: Boolean,
        )

        suspend fun gentleSessions(req: HostGentleSessionsRequest): Result<HostGentleSessionsResult> =
            when (val res = hostRepo.gentleSessions(req)) {
                is HostResult.Ok -> Result.success(res.value)
                is HostResult.Failed -> Result.failure(IllegalStateException(res.message))
            }

        suspend fun gentleBots(req: HostGentleBotsRequest): Result<HostGentleBotsResult> =
            when (val res = hostRepo.gentleBots(req)) {
                is HostResult.Ok -> Result.success(res.value)
                is HostResult.Failed -> Result.failure(IllegalStateException(res.message))
            }

        val state: StateFlow<AgentsUiState> =
            combine(
                combine(machines.machines, agents.agents, openPrompts, settings.settings, isRefreshing, ::BaseInputs),
                _deferredPromptIds,
                seenByAgentId,
                agents.localFallbackDoneAgentIds,
            ) { base, deferred, seenMap, localFallbackDone ->
                val ms = base.machines
                val all = base.agents
                val prompts = base.prompts
                val st = base.settings
                val refreshing = base.refreshing
                latestRequireUnlockToApprove = st.requireUnlockToApprove
                val sel = st.selectedContext
                val visibleMachines = if (sel == AppSettings.ALL) ms else ms.filter { it.context == sel || it.machineId == sel }
                val visibleAgents = if (sel == AppSettings.ALL) all else all.filter { it.machineContext == sel || it.machineId == sel }
                val visibleAgentIds = visibleAgents.mapTo(HashSet()) { it.agentId }
                val visiblePrompts = if (sel == AppSettings.ALL) prompts else prompts.filter { it.agentId in visibleAgentIds }
                val openIds = prompts.mapTo(HashSet()) { it.promptId }
                val activeDeferred = deferred.filterTo(LinkedHashSet()) { it in openIds }
                val doneUnseenIds = computeDoneUnseenAgentIds(visibleAgents, seenMap, localFallbackDone)
                val byMachine = visibleAgents.groupBy { it.machineId }
                // Agrupado por PC (cabecera de color); orden: prompts primero, working segundo, lastSeenAt más reciente.
                val groups =
                    visibleMachines.mapNotNull { m ->
                        val list = byMachine[m.machineId].orEmpty()
                        if (list.isEmpty()) null else MachineGroup(m, sortAgentsWithinGroup(list, st.pinnedAgents, doneUnseenIds))
                    } +
                        byMachine.filterKeys { id -> visibleMachines.none { it.machineId == id } }.map { (id, list) ->
                            MachineGroup(
                                MachineSummary(id, list.first().machineName, list.first().machineContext, list.first().machineColor),
                                sortAgentsWithinGroup(list, st.pinnedAgents, doneUnseenIds),
                            )
                        }
                val sortedGroups =
                    groups.sortedWith(
                        compareByDescending<MachineGroup> { g ->
                            when {
                                g.agents.any { it.openPromptCount > 0 } -> 2
                                g.agents.any { it.status == "working" && it.online } -> 1
                                else -> 0
                            }
                        }.thenByDescending { g ->
                            g.agents.maxOfOrNull { it.lastSeenAt ?: Long.MIN_VALUE } ?: Long.MIN_VALUE
                        },
                    )
                AgentsUiState(
                    machines = ms,
                    allAgents = all,
                    groups = sortedGroups,
                    selected = sel,
                    canSpawn = visibleMachines.any { it.hostOnline },
                    refreshing = refreshing,
                    openPrompts = orderTriagePrompts(visiblePrompts, activeDeferred),
                    openPromptsByAgent = indexOpenPromptsByAgent(prompts),
                    deferredPromptIds = activeDeferred,
                    failedAgents = extractFailedAgents(visibleAgents),
                    doneUnseenAgentIds = doneUnseenIds,
                    viewMode = st.agentsViewMode,
                    groupByProject = st.agentsGroupByProject,
                    pinnedAgentIds = st.pinnedAgents,
                )
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AgentsUiState())

        private val agentsRepo = agents

        fun deferPrompt(promptId: String) {
            _deferredPromptIds.update { deferPromptId(it, promptId) }
        }

        private fun requiresPromptAuth(prompt: Prompt): Boolean =
            latestRequireUnlockToApprove &&
                (prompt.category == PromptCategory.PERMISSION || prompt.danger == Danger.HIGH)

        fun quickAnswerPrompt(
            prompt: Prompt,
            answer: Answer,
            hasActivity: Boolean,
            onOpenPrompt: (String) -> Unit,
        ) {
            val repo = promptsRepo
            if (repo == null) {
                onOpenPrompt(prompt.promptId)
                return
            }
            if (!_busyPromptId.compareAndSet(null, prompt.promptId)) return
            viewModelScope.launch {
                try {
                    if (requiresPromptAuth(prompt)) {
                        val authGate = gate
                        if (!hasActivity || authGate == null) {
                            onOpenPrompt(prompt.promptId)
                            return@launch
                        }
                        when (authGate.authenticate("Confirma tu identidad", prompt.title.take(80))) {
                            BiometricAuthResult.OK -> {}
                            BiometricAuthResult.UNAVAILABLE -> {
                                _lifecycleState.update { it.copy(message = "Configura un bloqueo de pantalla para aprobar") }
                                return@launch
                            }

                            BiometricAuthResult.FAILED -> {
                                _lifecycleState.update { it.copy(message = "Desbloqueo cancelado") }
                                return@launch
                            }
                        }
                    }
                    when (val res = repo.answer(prompt.promptId, answer)) {
                        AnswerOutcome.Sent -> {}
                        AnswerOutcome.AlreadyResolved -> {
                            _lifecycleState.update { it.copy(message = "Esta solicitud ya fue respondida") }
                        }

                        AnswerOutcome.Queued -> {
                            _lifecycleState.update { it.copy(message = "Respuesta en cola para enviar al reconectar") }
                        }

                        is AnswerOutcome.Failed -> {
                            _lifecycleState.update { it.copy(message = res.message) }
                        }
                    }
                } finally {
                    _busyPromptId.value = null
                }
            }
        }

        fun sendQuickMessage(
            agentId: String,
            text: String,
            hasActivity: Boolean = true,
            onDone: (Boolean) -> Unit,
        ) {
            val chatRepository = chats
            if (chatRepository == null) {
                onDone(false)
                return
            }
            val trimmed = text.trim()
            if (trimmed.isEmpty()) {
                onDone(false)
                return
            }
            if (!_quickSendBusy.compareAndSet(false, true)) {
                onDone(false)
                return
            }
            val agent = state.value.allAgents.firstOrNull { it.agentId == agentId }
            val requiresAuth = latestRequireUnlockToApprove && agent?.gentleMode == "auto"
            viewModelScope.launch {
                try {
                    if (requiresAuth) {
                        val authGate = gate
                        if (!hasActivity || authGate == null) {
                            _lifecycleState.update { it.copy(message = "Configura un bloqueo de pantalla para enviar en modo Auto") }
                            onDone(false)
                            return@launch
                        }
                        when (authGate.authenticate("Enviar mensaje rápido", "Este mensaje autoriza acciones en modo Auto")) {
                            BiometricAuthResult.OK -> {}
                            BiometricAuthResult.UNAVAILABLE -> {
                                _lifecycleState.update { it.copy(message = "Configura un bloqueo de pantalla para enviar en modo Auto") }
                                onDone(false)
                                return@launch
                            }

                            BiometricAuthResult.FAILED -> {
                                _lifecycleState.update { it.copy(message = "Desbloqueo cancelado") }
                                onDone(false)
                                return@launch
                            }
                        }
                    }
                    when (val res = chatRepository.sendQuickMessage(agentId, trimmed, heldDraftStore)) {
                        is SendResult.Delivered -> {
                            val err = res.ack?.error
                            if (!err.isNullOrBlank()) {
                                _lifecycleState.update { it.copy(message = "${HeldDraftNotices.DELIVERY_FAILED}: $err") }
                                onDone(false)
                            } else if (res.ack?.isFailure == true) {
                                _lifecycleState.update { it.copy(message = HeldDraftNotices.DELIVERY_FAILED) }
                                onDone(false)
                            } else {
                                _lifecycleState.update { it.copy(message = "Mensaje enviado") }
                                onDone(true)
                            }
                        }

                        SendResult.Queued -> {
                            _lifecycleState.update { it.copy(message = "Mensaje en cola para enviar al reconectar") }
                            onDone(true)
                        }

                        is SendResult.Failed -> {
                            _lifecycleState.update { it.copy(message = res.reason.ifBlank { HeldDraftNotices.DELIVERY_FAILED }) }
                            onDone(false)
                        }
                    }
                } finally {
                    _quickSendBusy.value = false
                }
            }
        }

        fun refresh() {
            viewModelScope.launch {
                isRefreshing.value = true
                connection.retryNow()
                delay(600)
                isRefreshing.value = false
            }
        }

        fun select(ctx: String) {
            viewModelScope.launch { settings.setSelectedContext(ctx) }
        }

        fun toggleViewMode() {
            val next =
                if (state.value.viewMode == AppSettings.AGENTS_VIEW_GALLERY) {
                    AppSettings.AGENTS_VIEW_LIST
                } else {
                    AppSettings.AGENTS_VIEW_GALLERY
                }
            viewModelScope.launch { settings.setAgentsViewMode(next) }
        }

        fun toggleGroupByProject() {
            val next = !state.value.groupByProject
            viewModelScope.launch { settings.setAgentsGroupByProject(next) }
        }

        fun togglePinAgent(agentId: String) {
            val isPinned = agentId in state.value.pinnedAgentIds
            viewModelScope.launch { settings.setAgentPinned(agentId, !isPinned) }
        }

        fun forget(agentId: String) {
            _lifecycleState.update { it.copy(forgetAgentId = agentId, message = null) }
        }

        fun cancelForget() {
            _lifecycleState.update { it.copy(forgetAgentId = null) }
        }

        fun confirmForget(
            onForgotten: ((String) -> Unit)? = null,
            removeWorktree: Boolean = false,
        ) {
            val agentId = _lifecycleState.value.forgetAgentId ?: return
            val targetAgent = state.value.allAgents.firstOrNull { it.agentId == agentId }
            _lifecycleState.update { it.copy(forgetAgentId = null) }
            viewModelScope.launch {
                val closedOk =
                    when (val result = agentsRepo.close(agentId)) {
                        CloseOutcome.Closed -> true
                        CloseOutcome.Archived -> {
                            _lifecycleState.update { it.copy(message = "No había un pane de Herdr vinculado; el historial quedó archivado.") }
                            true
                        }
                        is CloseOutcome.Failed -> {
                            _lifecycleState.update { it.copy(message = result.message) }
                            false
                        }
                    }
                if (!closedOk) return@launch
                if (removeWorktree && targetAgent != null && isManagedWorktreePath(targetAgent.cwd)) {
                    val wtMsg =
                        when (val wt = hostRepo.removeWorktree(targetAgent.machineId, targetAgent.cwd.orEmpty(), force = false)) {
                            is HostResult.Ok ->
                                when {
                                    wt.value.ok -> "Worktree eliminado"
                                    wt.value.dirty -> "Worktree conservado: tiene cambios sin commitear"
                                    else -> wt.value.error ?: "No se pudo eliminar el worktree"
                                }
                            is HostResult.Failed -> "Worktree conservado: ${wt.message}"
                        }
                    _lifecycleState.update { it.copy(message = wtMsg) }
                }
                onForgotten?.invoke(agentId)
            }
        }

        fun loadArchived(before: Long? = null) {
            if (before != null && _lifecycleState.value.archivedLoading) return
            _lifecycleState.update { it.copy(archivedLoading = true, archivedError = null) }
            viewModelScope.launch {
                when (val result = agentsRepo.archived(before = before)) {
                    is ArchivedAgentsResult.Ok ->
                        _lifecycleState.update {
                            val combined = if (before == null) result.agents else it.archivedAgents + result.agents
                            it.copy(
                                archivedAgents = combined.distinctBy { a -> a.agentId },
                                archivedNextBefore = result.nextBefore,
                                archivedLoading = false,
                                archivedError = null,
                            )
                        }
                    is ArchivedAgentsResult.Failed ->
                        _lifecycleState.update { it.copy(archivedLoading = false, archivedError = result.message) }
                }
            }
        }

        fun loadMoreArchived() {
            val current = _lifecycleState.value
            if (current.archivedLoading) return
            current.archivedNextBefore?.let(::loadArchived)
        }

        fun purgeArchived(agentId: String) {
            viewModelScope.launch {
                if (agentsRepo.purge(agentId)) {
                    _lifecycleState.update { it.copy(archivedAgents = it.archivedAgents.filterNot { a -> a.agentId == agentId }) }
                } else {
                    _lifecycleState.update { it.copy(message = "No se pudo eliminar definitivamente el historial") }
                }
            }
        }

        fun consumeLifecycleMessage() {
            _lifecycleState.update { it.copy(message = null) }
        }

        fun resumeAgent(
            agent: AgentSummary,
            onMessage: (String) -> Unit,
        ) {
            viewModelScope.launch {
                when (val r = hostRepo.resumeAgent(agent)) {
                    is HostResult.Ok -> onMessage("Agente reanudado en la PC")
                    is HostResult.Failed -> onMessage("No se pudo reanudar: ${r.message}")
                }
            }
        }
    }
