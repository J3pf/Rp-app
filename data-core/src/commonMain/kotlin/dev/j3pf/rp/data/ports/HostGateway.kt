package dev.j3pf.rp.data.ports

import dev.j3pf.rp.protocol.AgentControlRequest
import dev.j3pf.rp.protocol.AgentControlResult
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.HerdrLayout
import dev.j3pf.rp.protocol.HostAgyArtifactsRequest
import dev.j3pf.rp.protocol.HostAgyArtifactsResult
import dev.j3pf.rp.protocol.HostAgyCatalogRequest
import dev.j3pf.rp.protocol.HostAgyCatalogResult
import dev.j3pf.rp.protocol.HostDirs
import dev.j3pf.rp.protocol.HostFileExportResult
import dev.j3pf.rp.protocol.HostFileReadResult
import dev.j3pf.rp.protocol.HostFilesListResult
import dev.j3pf.rp.protocol.HostGentleBotsRequest
import dev.j3pf.rp.protocol.HostGentleBotsResult
import dev.j3pf.rp.protocol.HostGentleSessionsRequest
import dev.j3pf.rp.protocol.HostGentleSessionsResult
import dev.j3pf.rp.protocol.HostGitDiffResult
import dev.j3pf.rp.protocol.HostGitDiscardResult
import dev.j3pf.rp.protocol.HostInfo
import dev.j3pf.rp.protocol.HostMemoryResult
import dev.j3pf.rp.protocol.HostPreviewOpened
import dev.j3pf.rp.protocol.HostSpawn
import dev.j3pf.rp.protocol.HostSpawned
import dev.j3pf.rp.protocol.HostTermInputResult
import dev.j3pf.rp.protocol.HostTermSnapshotResult
import dev.j3pf.rp.protocol.HostWorktreeRemoveResult
import kotlinx.coroutines.flow.StateFlow

/**
 * Relay-backed host operations and host-presence state.
 *
 * This is a pure delegate: asks pass through 1:1, in order, with no retry, backoff, deduplication,
 * or reordering. Ordering and retries belong to the caller/model; S19 exactly-once behavior remains
 * in the prompt sheet unless an orchestrator ruling changes that ownership.
 */
interface HostGateway {
    val hosts: StateFlow<Map<String, HostInfo>>

    fun start()

    fun clear()

    suspend fun listDirs(
        machineId: String,
        path: String,
    ): HostResult<HostDirs>

    suspend fun herdrLayout(machineId: String): HostResult<HerdrLayout>

    suspend fun spawn(req: HostSpawn): HostResult<HostSpawned>

    suspend fun gitDiff(
        machineId: String,
        cwd: String,
        path: String? = null,
    ): HostResult<HostGitDiffResult>

    suspend fun gitDiscard(
        machineId: String,
        cwd: String,
        path: String,
    ): HostResult<HostGitDiscardResult>

    suspend fun fileExport(
        machineId: String,
        cwd: String,
        path: String,
    ): HostResult<HostFileExportResult> = HostResult.Failed("Exportación de archivos no soportada")

    suspend fun listFiles(
        machineId: String,
        cwd: String,
        query: String? = null,
        limit: Int = 60,
    ): HostResult<HostFilesListResult> = HostResult.Failed("Explorador de archivos no soportado")

    suspend fun readFile(
        machineId: String,
        cwd: String,
        path: String,
        maxBytes: Int = 131_072,
    ): HostResult<HostFileReadResult> = HostResult.Failed("Lectura de archivos no soportada")

    suspend fun termSnapshot(
        machineId: String,
        paneId: String,
        backend: String? = null,
        lines: Int = 120,
        ifNoneMatch: String? = null,
    ): HostResult<HostTermSnapshotResult> = HostResult.Failed("Terminal en vivo no soportada")

    suspend fun termInput(
        machineId: String,
        paneId: String,
        backend: String? = null,
        text: String? = null,
        keys: List<String>? = null,
    ): HostResult<HostTermInputResult> = HostResult.Failed("Entrada de terminal no soportada")

    suspend fun openPreview(
        machineId: String,
        agentId: String,
        port: Int,
    ): HostResult<HostPreviewOpened> = HostResult.Failed("Preview remoto no soportado")

    suspend fun removeWorktree(
        machineId: String,
        path: String,
        force: Boolean = false,
    ): HostResult<HostWorktreeRemoveResult> = HostResult.Failed("Limpieza de worktree no soportada")

    suspend fun queryMemory(
        machineId: String,
        cwd: String? = null,
        allProjects: Boolean = false,
        query: String? = null,
        limit: Int = 30,
    ): HostResult<HostMemoryResult> = HostResult.Failed("Memoria no soportada")

    suspend fun agentControl(req: AgentControlRequest): HostResult<AgentControlResult> =
        HostResult.Failed("Control Gentle no soportado")

    suspend fun gentleSessions(req: HostGentleSessionsRequest): HostResult<HostGentleSessionsResult> =
        HostResult.Failed("Sesiones Gentle Server no soportadas")

    suspend fun gentleBots(req: HostGentleBotsRequest): HostResult<HostGentleBotsResult> =
        HostResult.Failed("Bots privados no soportados")

    suspend fun agyCatalog(req: HostAgyCatalogRequest): HostResult<HostAgyCatalogResult> =
        HostResult.Failed("Catálogo AGY no soportado")

    suspend fun agyArtifacts(req: HostAgyArtifactsRequest): HostResult<HostAgyArtifactsResult> =
        HostResult.Failed("Artefactos AGY no soportados")

    /** Android keeps today's resume-argument derivation; common callers pass the agent unchanged. */
    suspend fun resumeAgent(agent: AgentSummary): HostResult<HostSpawned>
}

sealed interface HostResult<out T> {
    data class Ok<T>(
        val value: T,
    ) : HostResult<T>

    data class Failed(
        val message: String,
    ) : HostResult<Nothing>
}
