package dev.j3pf.rp.ui.agents

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.j3pf.rp.R
import dev.j3pf.rp.protocol.ArchivedAgentSummary
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces
import dev.j3pf.rp.ui.util.agentTitle
import dev.j3pf.rp.ui.util.relativeTime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchivedScreen(
    onBack: () -> Unit,
    onOpenChat: (String) -> Unit,
    vm: AgentsViewModel = hiltViewModel(),
) {
    val lifecycle by vm.lifecycleState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val primaryGlow = MaterialTheme.colorScheme.primary
    LaunchedEffect(vm) { vm.loadArchived() }
    LaunchedEffect(lifecycle.message) {
        lifecycle.message?.let {
            snackbar.showSnackbar(it)
            vm.consumeLifecycleMessage()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .drawBehind {
                            if (size.minDimension <= 0f) return@drawBehind
                            drawRect(
                                brush =
                                    Brush.radialGradient(
                                        colors =
                                            listOf(
                                                primaryGlow.copy(alpha = 0.16f),
                                                Color.Transparent,
                                            ),
                                        center = Offset(size.width * 0.25f, 0f),
                                        radius = (size.width * 0.85f).coerceAtLeast(1f),
                                    ),
                            )
                        },
            ) {
                TopAppBar(
                    colors =
                        TopAppBarDefaults.topAppBarColors(
                            containerColor = Color.Transparent,
                            scrolledContainerColor = Color.Transparent,
                        ),
                    title = {
                        Text(
                            text = stringResource(R.string.archived_title),
                            fontWeight = FontWeight.Bold,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.action_back),
                            )
                        }
                    },
                )
                HorizontalDivider(color = surfaces.hairline)
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        ArchivedAgentsContent(
            agents = lifecycle.archivedAgents,
            loading = lifecycle.archivedLoading,
            error = lifecycle.archivedError,
            nextBefore = lifecycle.archivedNextBefore,
            onOpenChat = onOpenChat,
            onPurge = vm::purgeArchived,
            onRetry = vm::loadArchived,
            onLoadMore = vm::loadMoreArchived,
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
internal fun ArchivedAgentsContent(
    agents: List<ArchivedAgentSummary>,
    loading: Boolean,
    error: String?,
    onOpenChat: (String) -> Unit,
    onPurge: (String) -> Unit,
    modifier: Modifier = Modifier,
    nextBefore: Long? = null,
    onRetry: () -> Unit = {},
    onLoadMore: () -> Unit = {},
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (error != null) {
            Surface(
                shape = RpShapes.card,
                color = surfaces.idleCard,
                border = BorderStroke(1.dp, semantic.danger.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = error,
                        color = semantic.danger,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedButton(
                        onClick = onRetry,
                        shape = RpShapes.pill,
                        border = BorderStroke(1.dp, surfaces.hairline),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                        modifier = Modifier.height(36.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.action_retry),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }
        when {
            loading && agents.isEmpty() -> {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            }

            agents.isEmpty() && error == null -> {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = RpShapes.card,
                        color = surfaces.idleCard,
                        border = BorderStroke(1.dp, surfaces.hairline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.archived_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(20.dp),
                        )
                    }
                }
            }

            else -> {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    items(agents, key = { it.agentId }) { archived ->
                        ArchivedAgentRow(archived, onOpenChat, onPurge)
                    }
                }
            }
        }
        if (nextBefore != null && error == null) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                OutlinedButton(
                    onClick = onLoadMore,
                    enabled = !loading,
                    shape = RpShapes.pill,
                    border = BorderStroke(1.dp, surfaces.hairline),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 0.dp),
                    modifier = Modifier.height(38.dp),
                ) {
                    Text(
                        text = stringResource(R.string.archived_load_more),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
private fun ArchivedAgentRow(
    archived: ArchivedAgentSummary,
    onOpenChat: (String) -> Unit,
    onPurge: (String) -> Unit,
) {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current
    val name = agentTitle(archived.sessionName, archived.cwd, archived.agentId)
    var confirmPurge by remember { mutableStateOf(false) }

    Surface(
        onClick = { onOpenChat(archived.agentId) },
        shape = RpShapes.card,
        color = surfaces.idleCard,
        border = BorderStroke(1.dp, surfaces.hairline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.archived_machine, archived.machineName),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = monoFont,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.archived_last_seen, relativeTime(archived.lastSeenAt)),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = monoFont,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text =
                        pluralStringResource(
                            R.plurals.archived_message_count,
                            archived.messageCount,
                            archived.messageCount,
                        ),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = monoFont,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            archived.lastMessagePreview?.takeIf { it.isNotBlank() }?.let { preview ->
                Surface(
                    shape = RpShapes.small,
                    color = surfaces.insetBlock,
                    border = BorderStroke(1.dp, surfaces.hairline.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = preview,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                OutlinedButton(
                    onClick = { confirmPurge = true },
                    shape = RpShapes.pill,
                    border = BorderStroke(1.dp, semantic.danger.copy(alpha = 0.45f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = semantic.danger),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Text(
                        text = stringResource(R.string.archived_purge_action),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
    if (confirmPurge) {
        AlertDialog(
            onDismissRequest = { confirmPurge = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text(stringResource(R.string.archived_purge_title, name)) },
            text = { Text(stringResource(R.string.archived_purge_confirmation, name)) },
            confirmButton = {
                TextButton(onClick = { confirmPurge = false }) {
                    Text(stringResource(R.string.archived_keep_action))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        confirmPurge = false
                        onPurge(archived.agentId)
                    },
                ) {
                    Text(
                        text = stringResource(R.string.archived_purge_confirm),
                        color = semantic.danger,
                    )
                }
            },
        )
    }
}
