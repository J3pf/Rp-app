package dev.j3pf.rp.ui.newagent

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.j3pf.rp.data.ports.HostResult
import dev.j3pf.rp.data.repo.HostRepository
import dev.j3pf.rp.data.repo.MachinesRepository
import dev.j3pf.rp.protocol.HerdrTarget
import dev.j3pf.rp.protocol.HostAgyCatalogRequest
import dev.j3pf.rp.protocol.HostSpawn
import dev.j3pf.rp.protocol.HostWorktreeSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Flujo "Nuevo agente": PC → carpeta → lanzador (gentle-shell/pi) → dónde (herdr/tmux/wt) → prompt inicial. */
@HiltViewModel
class NewAgentViewModel
    @Inject
    constructor(
        machines: MachinesRepository,
        private val hosts: HostRepository,
    ) : ViewModel() {
        private val form = MutableStateFlow(NewAgentForm())

        val state: StateFlow<NewAgentUi> =
            combine(machines.machines, hosts.hosts, form) { ms, hs, f ->
                NewAgentUi(ms.filter { it.hostOnline }, f.machineId?.let(hs::get), f)
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), NewAgentUi())

        init {
            combine(machines.machines, hosts.hosts) { ms, hs ->
                val online = ms.filter { it.hostOnline }
                val curId = form.value.machineId
                if (curId == null && online.isNotEmpty()) {
                    pickMachine(online.first().machineId)
                } else if (curId != null && form.value.path.isEmpty()) {
                    val h = hs[curId]
                    if (h != null && h.roots.isNotEmpty()) {
                        val root = h.roots.first()
                        val resolvedLauncher = form.value.launcher ?: h.defaultLauncher ?: h.launchers.firstOrNull()
                        form.update {
                            it.copy(
                                path = root,
                                launcher = resolvedLauncher,
                                backend = it.backend ?: h.defaultBackend,
                            )
                        }
                        loadDirs(root)
                        if (
                            resolvedLauncher.equals("agy", ignoreCase = true) ||
                            resolvedLauncher.equals("antigravity", ignoreCase = true)
                        ) {
                            loadAgyCatalog(refresh = false)
                        }
                    }
                }
            }.launchIn(viewModelScope)
        }

        fun pickMachine(id: String) {
            val host = hosts.hosts.value[id]
            val initialPath = host?.roots?.firstOrNull().orEmpty()
            val initialLauncher = host?.defaultLauncher ?: host?.launchers?.firstOrNull()
            val preservedPrompt = form.value.initialPrompt
            form.value =
                NewAgentForm(
                    machineId = id,
                    path = initialPath,
                    launcher = initialLauncher,
                    backend = host?.defaultBackend,
                    initialPrompt = preservedPrompt,
                )
            loadDirs(initialPath)
            if (host?.backends?.herdr != null) loadLayout()
            if (initialLauncher.equals("agy", ignoreCase = true) || initialLauncher.equals("antigravity", ignoreCase = true)) {
                loadAgyCatalog(refresh = false)
            }
        }

        fun openDir(path: String) {
            form.update { it.copy(path = path) }
            loadDirs(path)
        }

        fun enter(child: String) {
            val cur = form.value.path
            val sep = if (cur.contains('\\') && !cur.contains('/')) "\\" else "/"
            openDir(cur.trimEnd('/', '\\') + sep + child)
        }

        fun up() {
            val cur = form.value.path
            val host = state.value.host
            if (host != null && host.roots.any { it.trimEnd('/', '\\') == cur.trimEnd('/', '\\') }) {
                openDir("")
                return
            }
            val idx = maxOf(cur.trimEnd('/', '\\').lastIndexOf('/'), cur.trimEnd('/', '\\').lastIndexOf('\\'))
            if (idx > 0) openDir(cur.substring(0, idx)) else openDir("")
        }

        val canGoUp: Boolean
            get() {
                val cur = form.value.path.trimEnd('/', '\\')
                return cur.isNotEmpty()
            }

        private fun loadDirs(path: String) {
            val machineId = form.value.machineId ?: return
            form.update { it.copy(loadingDirs = true, error = null) }
            viewModelScope.launch {
                when (val r = hosts.listDirs(machineId, path)) {
                    is HostResult.Ok ->
                        form.update {
                            it.copy(
                                dirs = r.value.dirs.sorted(),
                                workspaces = r.value.workspaces,
                                loadingDirs = false,
                            )
                        }
                    is HostResult.Failed -> form.update { it.copy(dirs = emptyList(), loadingDirs = false, error = r.message) }
                }
            }
        }

        fun loadLayout() {
            val machineId = form.value.machineId ?: return
            form.update { it.copy(loadingLayout = true) }
            viewModelScope.launch {
                when (val r = hosts.herdrLayout(machineId)) {
                    is HostResult.Ok -> form.update { it.copy(layout = r.value, loadingLayout = false) }
                    is HostResult.Failed -> form.update { it.copy(loadingLayout = false, error = r.message) }
                }
            }
        }

        fun setLauncher(l: String) {
            val isAgy = l.equals("agy", ignoreCase = true) || l.equals("antigravity", ignoreCase = true)
            form.update {
                it.copy(
                    launcher = l,
                    backend = if (!isAgy && it.backend == "acp") null else it.backend,
                )
            }
            if (isAgy) {
                loadAgyCatalog(refresh = false)
            }
        }

        fun loadAgyCatalog(refresh: Boolean = true) {
            val machineId = form.value.machineId ?: return
            if (!refresh && form.value.agyCatalog != null) return
            form.update { it.copy(loadingAgyCatalog = true) }
            viewModelScope.launch {
                when (val r = hosts.agyCatalog(HostAgyCatalogRequest(machineId = machineId, refresh = if (refresh) true else null))) {
                    is HostResult.Ok ->
                        form.update {
                            if (it.machineId == machineId) {
                                it.copy(agyCatalog = r.value, loadingAgyCatalog = false)
                            } else {
                                it
                            }
                        }
                    is HostResult.Failed ->
                        form.update {
                            if (it.machineId == machineId) it.copy(loadingAgyCatalog = false) else it
                        }
                }
            }
        }

        fun setAgyModel(v: String?) = form.update { it.copy(agyModel = v) }

        fun setAgyEffort(v: String?) = form.update { it.copy(agyEffort = v) }

        fun setAgyMode(v: String?) = form.update { it.copy(agyMode = v) }

        fun setAgySandbox(enabled: Boolean) = form.update { it.copy(agySandbox = enabled) }

        fun setAgyAgent(v: String?) = form.update { it.copy(agyAgent = v) }

        fun setAgyResumeConversation(v: String?) =
            form.update {
                it.copy(
                    agyResumeConversationId = v,
                    continueLast = if (v != null) false else it.continueLast,
                    useWorktree = if (v != null) false else it.useWorktree,
                )
            }

        fun setBackend(b: String) = form.update { it.copy(backend = b) }

        fun setPlacement(p: HerdrPlacement) {
            form.update { it.copy(placement = p) }
            if (p != HerdrPlacement.NEW_WORKSPACE) loadLayout()
        }

        fun setWorkspace(id: String) = form.update { it.copy(workspaceId = id) }

        fun setPane(id: String) = form.update { it.copy(paneId = id) }

        fun setDirection(d: String) = form.update { it.copy(direction = d) }

        fun setName(v: String) = form.update { it.copy(name = v) }

        fun setPrompt(v: String) = form.update { it.copy(initialPrompt = v) }

        fun seedInitialPrompt(v: String) {
            val trimmed = v.trim()
            if (trimmed.isNotEmpty()) {
                form.update { cur -> if (cur.initialPrompt.isBlank()) cur.copy(initialPrompt = trimmed) else cur }
            }
        }

        fun setContinueLast(enabled: Boolean) =
            form.update {
                it.copy(
                    continueLast = enabled,
                    useWorktree = if (enabled) false else it.useWorktree,
                )
            }

        fun setUseWorktree(enabled: Boolean) =
            form.update {
                it.copy(
                    useWorktree = enabled,
                    continueLast = if (enabled) false else it.continueLast,
                    agyResumeConversationId = if (enabled) null else it.agyResumeConversationId,
                )
            }

        fun setWorktreeBranch(v: String) = form.update { it.copy(worktreeBranch = v) }

        fun setWorktreeBaseRef(v: String) = form.update { it.copy(worktreeBaseRef = v) }

        fun create() {
            val ui = state.value
            val f = ui.form
            val machineId = f.machineId ?: return
            if (!ui.canCreate) return
            val backend = ui.effectiveBackend
            val target =
                if (backend == "herdr") {
                    when (f.placement) {
                        HerdrPlacement.NEW_WORKSPACE -> HerdrTarget("workspace")
                        HerdrPlacement.TAB -> HerdrTarget("tab", workspaceId = f.workspaceId)
                        HerdrPlacement.SPLIT -> HerdrTarget("split", paneId = f.paneId, direction = f.direction)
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
            val isAgy =
                f.launcher.equals("agy", ignoreCase = true) ||
                    f.launcher.equals("antigravity", ignoreCase = true)
            form.update { it.copy(spawning = true, error = null) }
            viewModelScope.launch {
                val r =
                    hosts.spawn(
                        HostSpawn(
                            machineId = machineId,
                            cwd = f.path,
                            name = f.name.trim().ifEmpty { null },
                            launcher = f.launcher,
                            backend = backend,
                            herdrTarget = target,
                            initialPrompt = f.initialPrompt.trim().ifEmpty { null },
                            continueLast = if (f.continueLast && !f.useWorktree && (!isAgy || f.agyResumeConversationId == null)) true else null,
                            worktree = worktree,
                            model = if (isAgy) f.agyModel?.takeIf { it.isNotBlank() } else null,
                            effort = if (isAgy) f.agyEffort?.takeIf { it.isNotBlank() } else null,
                            mode = if (isAgy) f.agyMode?.takeIf { it.isNotBlank() && it != "default" } else null,
                            sandbox = if (isAgy && f.agySandbox) true else null,
                            agent = if (isAgy) f.agyAgent?.takeIf { it.isNotBlank() } else null,
                            resumeConversationId =
                                if (isAgy && !f.useWorktree) f.agyResumeConversationId?.takeIf { it.isNotBlank() } else null,
                        ),
                    )
                form.update {
                    when (r) {
                        is HostResult.Ok -> it.copy(spawning = false, created = true)
                        is HostResult.Failed -> it.copy(spawning = false, error = r.message)
                    }
                }
            }
        }
    }
