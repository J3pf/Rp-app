package dev.j3pf.rp.ui.agents

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.j3pf.rp.R
import dev.j3pf.rp.protocol.isManagedWorktreePath
import dev.j3pf.rp.ui.MainViewModel
import dev.j3pf.rp.ui.components.rememberActivity
import kotlinx.coroutines.launch

@Composable
fun AgentsScreen(
    onOpenChat: (String) -> Unit,
    onNewAgent: () -> Unit,
    onNewAgentWithDraft: ((String) -> Unit)? = null,
    onOpenArchived: () -> Unit = {},
    selectedAgentId: String? = null,
    onAgentForgotten: ((String) -> Unit)? = null,
    onRepair: (() -> Unit)? = null,
    mainVm: MainViewModel,
    vm: AgentsViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val conn by mainVm.connState.collectAsStateWithLifecycle()
    val expiredQuickTunnel by mainVm.isLikelyExpiredQuickTunnel.collectAsStateWithLifecycle()
    val lifecycle by vm.lifecycleState.collectAsStateWithLifecycle()
    val quickSendBusy by vm.quickSendBusy.collectAsStateWithLifecycle()
    val busyPromptId by vm.busyPromptId.collectAsStateWithLifecycle()
    val activity = rememberActivity()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showGentleServer by remember { mutableStateOf(false) }

    LaunchedEffect(lifecycle.message) {
        lifecycle.message?.let {
            snackbar.showSnackbar(it)
            vm.consumeLifecycleMessage()
        }
    }

    AgentsContent(
        state = state,
        conn = conn,
        snackbarHostState = snackbar,
        modifier = Modifier.fillMaxSize(),
        onOpenChat = onOpenChat,
        onNewAgent = onNewAgent,
        onSelect = vm::select,
        onRefresh = vm::refresh,
        onResume = { a, machineName ->
            if (state.machines.find { it.machineId == a.machineId }?.hostOnline == true) {
                vm.resumeAgent(a) { msg -> scope.launch { snackbar.showSnackbar(msg) } }
            } else {
                scope.launch { snackbar.showSnackbar("Para reanudar agentes, ejecuta rp-host en $machineName") }
            }
        },
        onForget = vm::forget,
        onOpenPrompt = mainVm::openPrompt,
        onOpenArchived = onOpenArchived,
        selectedAgentId = selectedAgentId,
        onToggleViewMode = vm::toggleViewMode,
        onToggleGroupByProject = vm::toggleGroupByProject,
        onTogglePin = vm::togglePinAgent,
        onOpenGentleServer = { showGentleServer = true },
        expiredQuickTunnel = expiredQuickTunnel,
        onRepair = onRepair,
        busyPromptId = busyPromptId,
        onQuickAnswerPrompt = { prompt, answer ->
            vm.quickAnswerPrompt(
                prompt = prompt,
                answer = answer,
                hasActivity = activity != null,
                onOpenPrompt = mainVm::openPrompt,
            )
        },
        onDeferPrompt = vm::deferPrompt,
        quickSendBusy = quickSendBusy,
        onQuickSend = { agentId, text, onDone ->
            vm.sendQuickMessage(
                agentId = agentId,
                text = text,
                hasActivity = activity != null,
                onDone = onDone,
            )
        },
        onNewAgentWithDraft = onNewAgentWithDraft ?: { onNewAgent() },
    )

    if (showGentleServer) {
        GentleServerSheet(
            machines = state.machines,
            agents = state.allAgents,
            onGentleSessions = vm::gentleSessions,
            onGentleBots = vm::gentleBots,
            onRefreshAgents = vm::refresh,
            onOpenChat = { id ->
                showGentleServer = false
                onOpenChat(id)
            },
            onDismiss = { showGentleServer = false },
        )
    }

    lifecycle.forgetAgentId?.let { forgetId ->
        val forgetAgent = state.allAgents.firstOrNull { it.agentId == forgetId }
        AgentCloseConfirmationDialog(
            isWorktree = isManagedWorktreePath(forgetAgent?.cwd),
            onConfirm = { removeWorktree -> vm.confirmForget(onAgentForgotten, removeWorktree = removeWorktree) },
            onDismiss = vm::cancelForget,
        )
    }
}

@Composable
fun AgentCloseConfirmationDialog(
    isWorktree: Boolean = false,
    onConfirm: (removeWorktree: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var removeWorktree by remember(isWorktree) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.agent_close_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.agent_close_confirmation))
                if (isWorktree) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable { removeWorktree = !removeWorktree }
                                .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Checkbox(
                            checked = removeWorktree,
                            onCheckedChange = { removeWorktree = it },
                        )
                        Column {
                            Text(
                                text = "Eliminar git worktree del disco",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = "Solo se borra si no tiene cambios sin commitear",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(isWorktree && removeWorktree) }) {
                Text(stringResource(R.string.agent_close_confirm), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
