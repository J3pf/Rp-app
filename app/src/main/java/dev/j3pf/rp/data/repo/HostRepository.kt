package dev.j3pf.rp.data.repo

import android.util.Log
import dev.j3pf.rp.data.net.MessageBus
import dev.j3pf.rp.data.net.RelayConnection
import dev.j3pf.rp.data.net.WsReply
import dev.j3pf.rp.data.ports.HostGateway
import dev.j3pf.rp.data.ports.HostResult
import dev.j3pf.rp.di.AppScope
import dev.j3pf.rp.protocol.AgentControlRequest
import dev.j3pf.rp.protocol.AgentControlResult
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.HerdrLayout
import dev.j3pf.rp.protocol.HerdrTarget
import dev.j3pf.rp.protocol.HostAgyArtifactsRequest
import dev.j3pf.rp.protocol.HostAgyArtifactsResult
import dev.j3pf.rp.protocol.HostAgyCatalogRequest
import dev.j3pf.rp.protocol.HostAgyCatalogResult
import dev.j3pf.rp.protocol.HostDirs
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
import dev.j3pf.rp.protocol.HostGitDiscardResult
import dev.j3pf.rp.protocol.HostInfo
import dev.j3pf.rp.protocol.HostListDirs
import dev.j3pf.rp.protocol.HostMachineRef
import dev.j3pf.rp.protocol.HostMemoryQuery
import dev.j3pf.rp.protocol.HostMemoryResult
import dev.j3pf.rp.protocol.HostPreviewOpen
import dev.j3pf.rp.protocol.HostPreviewOpened
import dev.j3pf.rp.protocol.HostSpawn
import dev.j3pf.rp.protocol.HostSpawned
import dev.j3pf.rp.protocol.HostTermInput
import dev.j3pf.rp.protocol.HostTermInputResult
import dev.j3pf.rp.protocol.HostTermSnapshot
import dev.j3pf.rp.protocol.HostTermSnapshotResult
import dev.j3pf.rp.protocol.HostWorktreeRemove
import dev.j3pf.rp.protocol.HostWorktreeRemoveResult
import dev.j3pf.rp.protocol.HostsUpdate
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.Ulid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/** Cliente de `rp-host` (PROTOCOLO §9) a través del relay: listar carpetas, layout de herdr y crear agentes. */
@Singleton
class HostRepository
    @Inject
    constructor(
        private val connection: RelayConnection,
        private val bus: MessageBus,
        @AppScope private val scope: CoroutineScope,
    ) : HostGateway {
        private val _hosts = MutableStateFlow<Map<String, HostInfo>>(emptyMap())
        override val hosts: StateFlow<Map<String, HostInfo>> = _hosts.asStateFlow()

        override fun start() {
            bus.messages
                .onEach { env ->
                    try {
                        if (env.t == MsgType.HOSTS_UPDATE) {
                            val u = runCatching { env.body<HostsUpdate>() }.getOrNull() ?: return@onEach
                            _hosts.update { cur -> cur - u.remove.toSet() + u.upsert.associateBy { it.machineId } }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e("HostRepository", "Error handling envelope ${env.t}", e)
                    }
                }.launchIn(scope)
        }

        override fun clear() {
            _hosts.value = emptyMap()
        }

        override suspend fun listDirs(
            machineId: String,
            path: String,
        ): HostResult<HostDirs> = ask(MsgType.HOST_LIST_DIRS, HostListDirs(machineId, path)) { it.body<HostDirs>() }

        override suspend fun herdrLayout(machineId: String): HostResult<HerdrLayout> =
            ask(MsgType.HOST_HERDR_LAYOUT, HostMachineRef(machineId)) { it.body<HerdrLayout>() }

        override suspend fun spawn(req: HostSpawn): HostResult<HostSpawned> =
            ask(MsgType.HOST_SPAWN, req, timeoutMs = 30_000) { it.body<HostSpawned>() }

        override suspend fun gitDiff(
            machineId: String,
            cwd: String,
            path: String?,
        ): HostResult<HostGitDiffResult> = ask(MsgType.HOST_GIT_DIFF, HostGitDiff(machineId, cwd, path)) { it.body<HostGitDiffResult>() }

        override suspend fun gitDiscard(
            machineId: String,
            cwd: String,
            path: String,
        ): HostResult<HostGitDiscardResult> =
            ask(MsgType.HOST_GIT_DISCARD, HostGitDiscard(machineId, cwd, path)) { it.body<HostGitDiscardResult>() }

        override suspend fun fileExport(
            machineId: String,
            cwd: String,
            path: String,
        ): HostResult<HostFileExportResult> =
            ask(MsgType.HOST_FILE_EXPORT, HostFileExport(machineId, cwd, path), timeoutMs = 45_000) {
                it.body<HostFileExportResult>()
            }

        override suspend fun listFiles(
            machineId: String,
            cwd: String,
            query: String?,
            limit: Int,
        ): HostResult<HostFilesListResult> =
            ask(MsgType.HOST_FILES_LIST, HostFilesList(machineId, cwd, query?.takeIf { it.isNotBlank() }, limit)) {
                it.body<HostFilesListResult>()
            }

        override suspend fun readFile(
            machineId: String,
            cwd: String,
            path: String,
            maxBytes: Int,
        ): HostResult<HostFileReadResult> =
            ask(MsgType.HOST_FILE_READ, HostFileRead(machineId, cwd, path, maxBytes)) {
                it.body<HostFileReadResult>()
            }

        override suspend fun termSnapshot(
            machineId: String,
            paneId: String,
            backend: String?,
            lines: Int,
            ifNoneMatch: String?,
        ): HostResult<HostTermSnapshotResult> =
            ask(MsgType.HOST_TERM_SNAPSHOT, HostTermSnapshot(machineId, paneId, backend, lines, ifNoneMatch), timeoutMs = 8_000) {
                it.body<HostTermSnapshotResult>()
            }

        override suspend fun termInput(
            machineId: String,
            paneId: String,
            backend: String?,
            text: String?,
            keys: List<String>?,
        ): HostResult<HostTermInputResult> =
            ask(MsgType.HOST_TERM_INPUT, HostTermInput(machineId, paneId, backend, text, keys), timeoutMs = 8_000) {
                it.body<HostTermInputResult>()
            }

        override suspend fun openPreview(
            machineId: String,
            agentId: String,
            port: Int,
        ): HostResult<HostPreviewOpened> =
            ask(MsgType.HOST_PREVIEW_OPEN, HostPreviewOpen(machineId, agentId, port), timeoutMs = 10_000) {
                it.body<HostPreviewOpened>()
            }

        override suspend fun removeWorktree(
            machineId: String,
            path: String,
            force: Boolean,
        ): HostResult<HostWorktreeRemoveResult> =
            ask(MsgType.HOST_WORKTREE_REMOVE, HostWorktreeRemove(machineId, path, force = force), timeoutMs = 15_000) {
                it.body<HostWorktreeRemoveResult>()
            }

        override suspend fun queryMemory(
            machineId: String,
            cwd: String?,
            allProjects: Boolean,
            query: String?,
            limit: Int,
        ): HostResult<HostMemoryResult> =
            ask(
                MsgType.HOST_MEMORY_QUERY,
                HostMemoryQuery(
                    machineId = machineId,
                    cwd = if (allProjects) null else cwd?.takeIf { it.isNotBlank() },
                    allProjects = if (allProjects) true else null,
                    query = query?.trim()?.take(200)?.takeIf { it.isNotBlank() },
                    limit = limit.coerceIn(1, 100),
                ),
                timeoutMs = 12_000,
            ) {
                it.body<HostMemoryResult>()
            }

        override suspend fun agentControl(req: AgentControlRequest): HostResult<AgentControlResult> =
            ask(MsgType.AGENT_CONTROL, req, timeoutMs = 12_000) {
                it.body<AgentControlResult>()
            }

        override suspend fun gentleSessions(req: HostGentleSessionsRequest): HostResult<HostGentleSessionsResult> =
            ask(MsgType.HOST_GENTLE_SESSIONS, req, timeoutMs = 15_000) {
                it.body<HostGentleSessionsResult>()
            }

        override suspend fun gentleBots(req: HostGentleBotsRequest): HostResult<HostGentleBotsResult> =
            ask(MsgType.HOST_GENTLE_BOTS, req, timeoutMs = 15_000) {
                it.body<HostGentleBotsResult>()
            }

        override suspend fun agyCatalog(req: HostAgyCatalogRequest): HostResult<HostAgyCatalogResult> =
            ask(MsgType.HOST_AGY_CATALOG, req, timeoutMs = 15_000) {
                it.body<HostAgyCatalogResult>()
            }

        override suspend fun agyArtifacts(req: HostAgyArtifactsRequest): HostResult<HostAgyArtifactsResult> =
            ask(MsgType.HOST_AGY_ARTIFACTS, req, timeoutMs = 12_000) {
                it.body<HostAgyArtifactsResult>()
            }

        fun currentRelayUrl(): String? = connection.currentRelayUrl()

        override suspend fun resumeAgent(agent: AgentSummary): HostResult<HostSpawned> {
            val cwd = agent.cwd?.trim().orEmpty()
            if (cwd.isEmpty()) {
                return HostResult.Failed("No se puede reanudar: directorio de trabajo desconocido")
            }
            val sessionId = agent.agentId.substringAfter(':')
            val host = _hosts.value[agent.machineId]
            val effectiveBackend =
                host?.defaultBackend
                    ?: when {
                        host?.backends?.herdr != null -> "herdr"
                        host?.backends?.rex != null -> "rex"
                        else -> null
                    }
            val target = if (effectiveBackend == "herdr") HerdrTarget(type = "workspace") else null
            return spawn(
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
                    sessionId = sessionId,
                ),
            )
        }

        private suspend inline fun <reified B, T> ask(
            type: String,
            body: B,
            timeoutMs: Long = 12_000,
            crossinline parse: (Envelope) -> T,
        ): HostResult<T> =
            when (val r = connection.request(Envelope.of(type, body, id = Ulid.new()), timeoutMs)) {
                is WsReply.Ok ->
                    runCatching { HostResult.Ok(parse(r.envelope)) }
                        .getOrElse { HostResult.Failed("Respuesta inválida") }
                is WsReply.Error -> HostResult.Failed(r.message.ifEmpty { r.code })
                WsReply.Timeout -> HostResult.Failed("Tiempo de espera agotado")
                WsReply.NotConnected -> HostResult.Failed("Sin conexión con el relay")
            }
    }
