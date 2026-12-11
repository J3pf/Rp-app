package dev.j3pf.rp.data.repo

import android.util.Log
import dev.j3pf.rp.data.db.AgentDao
import dev.j3pf.rp.data.db.AgentEntity
import dev.j3pf.rp.data.net.MessageBus
import dev.j3pf.rp.data.net.RelayConnection
import dev.j3pf.rp.data.net.WsReply
import dev.j3pf.rp.data.ports.AgentsGate
import dev.j3pf.rp.data.ports.ArchivedAgentsResult
import dev.j3pf.rp.data.ports.CloseOutcome
import dev.j3pf.rp.data.secure.SecretStore
import dev.j3pf.rp.di.AppScope
import dev.j3pf.rp.domain.model.toEntity
import dev.j3pf.rp.domain.model.toModel
import dev.j3pf.rp.protocol.AgentArchivedList
import dev.j3pf.rp.protocol.AgentArchivedRequest
import dev.j3pf.rp.protocol.AgentRef
import dev.j3pf.rp.protocol.AgentStatus
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.protocol.AgentsUpdate
import dev.j3pf.rp.protocol.AppWelcome
import dev.j3pf.rp.protocol.DevPort
import dev.j3pf.rp.protocol.Envelope
import dev.j3pf.rp.protocol.ErrorCodes
import dev.j3pf.rp.protocol.MsgType
import dev.j3pf.rp.protocol.Ulid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class AgentsRepository
    @Inject
    constructor(
        private val dao: AgentDao,
        private val secrets: SecretStore,
        private val bus: MessageBus,
        private val connection: RelayConnection,
        private val settings: SettingsRepository,
        @AppScope private val scope: CoroutineScope,
    ) : AgentsGate {
        private val liveDevPorts = MutableStateFlow<Map<String, List<DevPort>>>(emptyMap())
        private val liveProgress = MutableStateFlow<Map<String, Int>>(emptyMap())

        /** Todos los agentes con su contador de prompts abiertos. */
        override val agents: Flow<List<AgentSummary>> =
            secrets.session
                .flatMapLatest { s ->
                    if (s == null) {
                        emptyFlow()
                    } else {
                        combine(dao.observe(s.relayId), liveDevPorts, liveProgress) { list, ports, progressByAgent ->
                            list.map { row ->
                                val model = row.agent.toModel(row.openPrompts)
                                val activePorts = if (model.online && !model.redacted) ports[model.agentId].orEmpty() else emptyList()
                                val activeProgress = if (model.online) progressByAgent[model.agentId] else null
                                if (activePorts.isEmpty() && activeProgress == null) {
                                    model
                                } else {
                                    model.copy(
                                        devPorts = activePorts,
                                        progress = activeProgress,
                                    )
                                }
                            }
                        }
                    }
                }.distinctUntilChanged()

        /** Agentes filtrados por el selector de PC (`"all"` o un `context`). */
        val filtered: Flow<List<AgentSummary>> =
            combine(agents, settings.settings.map { it.selectedContext }.distinctUntilChanged()) { list, ctx ->
                if (ctx == AppSettings.ALL) list else list.filter { it.machineContext == ctx }
            }.distinctUntilChanged()

        override fun observe(agentId: String): Flow<AgentSummary?> =
            secrets.session
                .flatMapLatest { s ->
                    if (s == null) {
                        emptyFlow()
                    } else {
                        combine(dao.observeOne(s.relayId, agentId), liveDevPorts, liveProgress) { row, ports, progressByAgent ->
                            val model = row?.agent?.toModel(row.openPrompts) ?: return@combine null
                            val activePorts = if (model.online && !model.redacted) ports[model.agentId].orEmpty() else emptyList()
                            val activeProgress = if (model.online) progressByAgent[model.agentId] else null
                            if (activePorts.isEmpty() && activeProgress == null) {
                                model
                            } else {
                                model.copy(
                                    devPorts = activePorts,
                                    progress = activeProgress,
                                )
                            }
                        }
                    }
                }.distinctUntilChanged()

        override fun start() {
            bus.messages
                .onEach { env ->
                    try {
                        val relayId = secrets.current()?.relayId ?: return@onEach
                        when (env.t) {
                            MsgType.APP_WELCOME -> {
                                val w = runCatching { env.body<AppWelcome>() }.getOrNull() ?: return@onEach
                                val onlineHerdrMachines =
                                    w.agents
                                        .filter { it.online && isHerdrManagedSession(it) }
                                        .map { it.machineId }
                                        .toSet()
                                val (staleHerdr, liveAgents) =
                                    w.agents.partition { !it.online && it.machineId in onlineHerdrMachines && isHerdrManagedSession(it) }
                                val existingById = loadExistingByIds(relayId, liveAgents.map { it.agentId })
                                val mergedLive = liveAgents.map { mergeTelemetry(relayId, it, existingById[it.agentId]) }
                                liveDevPorts.value =
                                    liveAgents
                                        .filter { it.online && !it.redacted && it.devPorts.isNotEmpty() }
                                        .associate { it.agentId to it.devPorts }
                                liveProgress.value =
                                    liveAgents
                                        .mapNotNull { agent ->
                                            val pct = agent.progress?.takeIf { agent.online && it in 0..100 }
                                            pct?.let { agent.agentId to it }
                                        }.toMap()
                                dao.syncWelcome(
                                    relayId,
                                    mergedLive,
                                    liveAgents.map { it.agentId }.ifEmpty { listOf("") },
                                )
                                if (staleHerdr.isNotEmpty()) {
                                    scope.launch {
                                        staleHerdr.forEach { stale ->
                                            connection.request(Envelope.of(MsgType.AGENT_FORGET, AgentRef(stale.agentId), id = Ulid.new()))
                                        }
                                    }
                                }
                            }
                            MsgType.AGENTS_UPDATE -> {
                                val u = runCatching { env.body<AgentsUpdate>() }.getOrNull() ?: return@onEach
                                applyAgentsUpdate(u)
                            }
                            // `agent.closed` no se escucha a propósito: es un frame del puente hacia el relay
                            // (rp-relay registry.ts, dirección plugin→relay) y no lleva agentId propio, así que
                            // la app nunca lo recibe. La retirada llega como `agents.update.remove`.
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e("AgentsRepository", "Error handling envelope ${env.t}", e)
                    }
                }.launchIn(scope)
        }

        /** Persists an `agents.update` frame into Room (used by both foreground bus and `DirectPushService`). */
        internal suspend fun applyAgentsUpdate(u: AgentsUpdate) {
            val relayId = secrets.current()?.relayId ?: return
            if (u.upsert.isNotEmpty() || u.remove.isNotEmpty()) {
                liveDevPorts.update { current ->
                    val next = current.toMutableMap()
                    u.upsert.forEach { s ->
                        if (s.online && !s.redacted && s.devPorts.isNotEmpty()) {
                            next[s.agentId] = s.devPorts
                        } else {
                            next.remove(s.agentId)
                        }
                    }
                    u.remove.forEach { next.remove(it) }
                    next
                }
                liveProgress.update { current ->
                    val next = current.toMutableMap()
                    u.upsert.forEach { s ->
                        val pct = s.progress?.takeIf { s.online && it in 0..100 }
                        if (pct != null) {
                            next[s.agentId] = pct
                        } else {
                            next.remove(s.agentId)
                        }
                    }
                    u.remove.forEach { next.remove(it) }
                    next
                }
            }
            if (u.upsert.isNotEmpty()) {
                val existingById = loadExistingByIds(relayId, u.upsert.map { it.agentId })
                val changed =
                    u.upsert.mapNotNull { s ->
                        val prev = existingById[s.agentId]
                        val merged = mergeTelemetry(relayId, s, prev)
                        merged.takeIf { it != prev }
                    }
                if (changed.isNotEmpty()) {
                    dao.upsert(changed)
                }
            }
            if (u.remove.isNotEmpty()) dao.delete(relayId, u.remove)
        }

        private suspend fun loadExistingByIds(
            relayId: String,
            agentIds: List<String>,
        ): Map<String, AgentEntity> {
            if (agentIds.isEmpty()) return emptyMap()
            return agentIds
                .distinct()
                .chunked(BATCH_LOOKUP_CHUNK_SIZE)
                .flatMap { chunk -> dao.getByIds(relayId, chunk) }
                .associateBy { it.agentId }
        }

        private fun mergeTelemetry(
            relayId: String,
            s: AgentSummary,
            prev: AgentEntity?,
        ): AgentEntity {
            val entity = s.toEntity(relayId)
            val isActive = s.status == AgentStatus.WORKING || s.status == AgentStatus.COMPACTING
            return if (prev != null) {
                entity.copy(
                    todoCompleted =
                        if (s.todoTotal > 0) {
                            s.todoCompleted
                        } else if (isActive) {
                            prev.todoCompleted
                        } else {
                            0
                        },
                    todoTotal =
                        if (s.todoTotal > 0) {
                            s.todoTotal
                        } else if (isActive) {
                            prev.todoTotal
                        } else {
                            0
                        },
                    activeTask =
                        when {
                            s.activeTask != null -> s.activeTask
                            isActive -> prev.activeTask
                            else -> null
                        },
                )
            } else {
                entity
            }
        }

        /** Cierra el pane de Herdr; cuando no hay pane vinculado (o cuando otro agente activo ocupa el mismo pane), archiva el historial con `agent.forget`. */
        override suspend fun close(agentId: String): CloseOutcome {
            val relayId = secrets.current()?.relayId ?: return CloseOutcome.Failed("Sin sesión con el relay")
            val ref = AgentRef(agentId)
            val target = dao.get(relayId, agentId)
            val sharedActivePane =
                if (target != null && !target.online && !target.herdrPaneId.isNullOrBlank()) {
                    agents.firstOrNull()?.any { other ->
                        other.agentId != agentId &&
                            other.machineId == target.machineId &&
                            other.online &&
                            other.herdr?.paneId == target.herdrPaneId
                    } == true
                } else {
                    false
                }
            if (sharedActivePane) {
                return when (connection.request(Envelope.of(MsgType.AGENT_FORGET, ref, id = Ulid.new()))) {
                    is WsReply.Ok -> {
                        liveDevPorts.update { it - agentId }
                        liveProgress.update { it - agentId }
                        dao.delete(relayId, listOf(agentId))
                        CloseOutcome.Archived
                    }
                    else -> CloseOutcome.Failed("No se pudo archivar el agente")
                }
            }
            return when (val reply = connection.request(Envelope.of(MsgType.AGENT_CLOSE, ref, id = Ulid.new()))) {
                is WsReply.Ok -> {
                    liveDevPorts.update { it - agentId }
                    liveProgress.update { it - agentId }
                    dao.delete(relayId, listOf(agentId))
                    CloseOutcome.Closed
                }
                is WsReply.Error -> {
                    // El pane ya no existía: el plugin responde con un fallo tipado y el agente se ha ido
                    // igual. No es un error que merezca banner, es el mismo resultado que cerrarlo.
                    if (reply.code == ErrorCodes.NOT_FOUND) {
                        liveDevPorts.update { it - agentId }
                        liveProgress.update { it - agentId }
                        dao.delete(relayId, listOf(agentId))
                        CloseOutcome.Closed
                    } else if (reply.code != ErrorCodes.AGENT_CLOSE_UNSUPPORTED) {
                        // Ni `not_found` ni `agent_close_unsupported`: el cierre falló de verdad y el panel
                        // puede seguir vivo, así que NO se archiva. Pero la razón del relay se pinta tal
                        // cual: descartarla convertía cualquier fallo en el mismo banner mudo.
                        CloseOutcome.Failed(closeFailureMessage(reply.message))
                    } else {
                        when (connection.request(Envelope.of(MsgType.AGENT_FORGET, ref, id = Ulid.new()))) {
                            is WsReply.Ok -> {
                                liveDevPorts.update { it - agentId }
                                liveProgress.update { it - agentId }
                                dao.delete(relayId, listOf(agentId))
                                CloseOutcome.Archived
                            }
                            else -> CloseOutcome.Failed("No se pudo archivar el agente")
                        }
                    }
                }
                WsReply.Timeout -> CloseOutcome.Failed("Tiempo de espera agotado al cerrar el agente")
                WsReply.NotConnected -> CloseOutcome.Failed("Sin conexión con el relay")
            }
        }

        /**
         * Mensaje del banner de cierre fallido: lleva la razón del relay cuando existe, porque es el único
         * dato que permite diagnosticar desde el teléfono. Sin ella se queda el texto de siempre, sin dos
         * puntos colgando al final.
         */
        internal fun closeFailureMessage(relayMessage: String): String =
            if (relayMessage.isBlank()) "No se pudo cerrar el agente" else "No se pudo cerrar el agente: $relayMessage"

        /** Lista archivados desde el relay; el cursor pertenece al estado de pantalla, no a Room. */
        override suspend fun archived(
            machineId: String?,
            before: Long?,
        ): ArchivedAgentsResult =
            when (
                val reply =
                    connection.request(
                        Envelope.of(MsgType.AGENT_ARCHIVED, AgentArchivedRequest(machineId = machineId, before = before), id = Ulid.new()),
                    )
            ) {
                is WsReply.Ok ->
                    runCatching { reply.envelope.body<AgentArchivedList>() }
                        .fold(
                            onSuccess = { ArchivedAgentsResult.Ok(it.agents, it.nextBefore) },
                            onFailure = { ArchivedAgentsResult.Failed("No se pudieron cargar los agentes archivados") },
                        )
                is WsReply.Error -> ArchivedAgentsResult.Failed("No se pudieron cargar los agentes archivados")
                WsReply.Timeout -> ArchivedAgentsResult.Failed("Se agotó el tiempo al cargar los agentes archivados")
                WsReply.NotConnected -> ArchivedAgentsResult.Failed("Sin conexión para cargar los agentes archivados")
            }

        /** Elimina irreversiblemente el historial archivado en el relay. */
        override suspend fun purge(agentId: String): Boolean {
            val reply = connection.request(Envelope.of(MsgType.AGENT_PURGE, AgentRef(agentId), id = Ulid.new()))
            return reply is WsReply.Ok
        }

        /** `agent.forget`: borra un agente offline de la lista. */
        suspend fun forget(agentId: String): Boolean {
            val relayId = secrets.current()?.relayId ?: return false
            val reply = connection.request(Envelope.of(MsgType.AGENT_FORGET, AgentRef(agentId), id = Ulid.new()))
            if (reply is dev.j3pf.rp.data.net.WsReply.Ok) {
                liveDevPorts.update { it - agentId }
                liveProgress.update { it - agentId }
                dao.delete(relayId, listOf(agentId))
                return true
            }
            return false
        }

        override suspend fun clear() {
            liveDevPorts.value = emptyMap()
            liveProgress.value = emptyMap()
            secrets.current()?.relayId?.let { dao.clear(it) }
        }

        private fun isHerdrManagedSession(agent: AgentSummary): Boolean =
            agent.herdr != null ||
                agent.agentId.contains(":herdr:") ||
                agent.agentId.contains(":rex:") ||
                agent.launcher.equals("rex", ignoreCase = true)

        companion object {
            private const val BATCH_LOOKUP_CHUNK_SIZE = 500
        }
    }
