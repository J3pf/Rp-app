package dev.j3pf.rp.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.protocol.HostMemoryObservation
import dev.j3pf.rp.protocol.HostMemoryResult
import dev.j3pf.rp.ui.components.RpModalBottomSheet
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSurfaces
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemoryBrowserSheet(
    cwd: String,
    onQueryMemory: suspend (query: String?, allProjects: Boolean, limit: Int) -> Result<HostMemoryResult>,
    onCiteInChat: ((HostMemoryObservation) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    var query by remember { mutableStateOf("") }
    var allProjects by remember { mutableStateOf(false) }
    var limit by remember { mutableIntStateOf(30) }
    var reloadNonce by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var resolvedProject by remember { mutableStateOf<String?>(null) }
    var observations by remember { mutableStateOf<List<HostMemoryObservation>>(emptyList()) }
    var hasMore by remember { mutableStateOf(false) }

    LaunchedEffect(query, allProjects, limit, reloadNonce) {
        if (query.isNotBlank()) delay(250)
        loading = true
        error = null
        val res = onQueryMemory(query.trim().takeIf { it.isNotEmpty() }, allProjects, limit)
        res
            .onSuccess { payload ->
                resolvedProject = payload.project
                observations = payload.observations
                hasMore = payload.hasMore
                error = payload.error?.takeIf { it.isNotBlank() }
            }.onFailure { err ->
                observations = emptyList()
                hasMore = false
                error = err.message ?: "No se pudo consultar Engram"
            }
        loading = false
    }

    RpModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RpShapes.sheet,
    ) {
        val surfaces = MaterialTheme.colorScheme.rpSurfaces
        val monoFont = LocalRpMonoFontFamily.current

        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.86f)
                    .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Memoria Engram",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text =
                            if (allProjects) {
                                "Todos los proyectos"
                            } else {
                                resolvedProject
                                    ?: cwd
                                        .trimEnd('/', '\\')
                                        .substringAfterLast('/')
                                        .substringAfterLast('\\')
                                        .ifBlank { "Proyecto actual" }
                            },
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = { reloadNonce++ }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Actualizar")
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "Cerrar")
                }
            }

            val filterChipColors =
                FilterChipDefaults.filterChipColors(
                    containerColor = surfaces.idleCard,
                    labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.88f),
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = !allProjects,
                    onClick = {
                        allProjects = false
                        limit = 30
                    },
                    shape = RpShapes.pill,
                    colors = filterChipColors,
                    border =
                        if (!allProjects) {
                            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.60f))
                        } else {
                            BorderStroke(1.dp, surfaces.hairline)
                        },
                    label = { Text("Proyecto") },
                )
                FilterChip(
                    selected = allProjects,
                    onClick = {
                        allProjects = true
                        limit = 30
                    },
                    shape = RpShapes.pill,
                    colors = filterChipColors,
                    border =
                        if (allProjects) {
                            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.60f))
                        } else {
                            BorderStroke(1.dp, surfaces.hairline)
                        },
                    label = { Text("Todos") },
                )
                Spacer(Modifier.weight(1f))
                if (!loading && observations.isNotEmpty()) {
                    Text(
                        text = "${observations.size} entradas",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            OutlinedTextField(
                value = query,
                onValueChange = {
                    query = it.take(200)
                    limit = 30
                },
                placeholder = { Text("Buscar decisiones, bugs, arquitectura…") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon =
                    if (query.isNotEmpty()) {
                        {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Filled.Close, contentDescription = "Limpiar")
                            }
                        }
                    } else {
                        null
                    },
                shape = RpShapes.card,
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { reloadNonce++ }),
                modifier = Modifier.fillMaxWidth(),
            )

            HorizontalDivider(color = surfaces.hairline)

            when {
                loading && observations.isEmpty() -> {
                    Box(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
                error != null && observations.isEmpty() -> {
                    Box(
                        modifier = Modifier.fillMaxWidth().weight(1f).padding(16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = error ?: "Engram no disponible",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                            OutlinedButton(
                                onClick = { reloadNonce++ },
                                shape = RpShapes.pill,
                                border = BorderStroke(1.dp, surfaces.hairline),
                            ) {
                                Text("Reintentar")
                            }
                        }
                    }
                }
                observations.isEmpty() -> {
                    Box(
                        modifier = Modifier.fillMaxWidth().weight(1f).padding(16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text =
                                if (query.isNotBlank()) {
                                    "Sin resultados para \"$query\"."
                                } else if (allProjects) {
                                    "Todavía no hay memorias guardadas."
                                } else {
                                    "Todavía no hay memorias guardadas para este proyecto."
                                },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(observations, key = { it.id }) { obs ->
                            MemoryObservationCard(
                                obs = obs,
                                showProject = allProjects,
                                onCite =
                                    onCiteInChat?.let { cite ->
                                        {
                                            scope.launch { cite(obs) }
                                        }
                                    },
                            )
                        }
                        if (hasMore && limit < 100) {
                            item(key = "load-more") {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    OutlinedButton(
                                        onClick = { limit = (limit + 30).coerceAtMost(100) },
                                        shape = RpShapes.pill,
                                        border = BorderStroke(1.dp, surfaces.hairline),
                                    ) {
                                        Text("Cargar más")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryObservationCard(
    obs: HostMemoryObservation,
    showProject: Boolean,
    onCite: (() -> Unit)?,
) {
    var expanded by remember(obs.id) { mutableStateOf(false) }
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val monoFont = LocalRpMonoFontFamily.current
    val typeColor = memoryTypeColor(obs.type)

    Surface(
        shape = RpShapes.card,
        color = if (expanded) surfaces.activeCard else surfaces.idleCard,
        border =
            if (expanded) {
                BorderStroke(1.dp, Brush.verticalGradient(listOf(surfaces.topHighlight, surfaces.hairline)))
            } else {
                BorderStroke(1.dp, surfaces.hairline)
            },
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RpShapes.card)
                .clickable { expanded = !expanded },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    shape = RpShapes.extraSmall,
                    color = typeColor.copy(alpha = 0.16f),
                ) {
                    Text(
                        text = obs.type.uppercase(),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                        fontWeight = FontWeight.Bold,
                        color = typeColor,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                val obsProject = obs.project
                if (showProject && !obsProject.isNullOrBlank()) {
                    Text(
                        text = obsProject,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.weight(1f))
                obs.createdAt?.take(10)?.takeIf { it.isNotBlank() }?.let { date ->
                    Text(
                        text = date,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = if (expanded) "▾" else "▸",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = obs.title.ifBlank { "Observación #${obs.id}" },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = if (expanded) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
            )
            obs.topicKey?.takeIf { it.isNotBlank() }?.let { key ->
                Text(
                    text = key,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = monoFont,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    HorizontalDivider(color = surfaces.hairline.copy(alpha = 0.65f))
                    Surface(
                        shape = RpShapes.small,
                        color = surfaces.insetBlock,
                        border = BorderStroke(1.dp, surfaces.hairline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = obs.content.ifBlank { "(Sin contenido)" },
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = monoFont),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                    if (onCite != null) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(
                                onClick = onCite,
                                shape = RpShapes.pill,
                            ) {
                                Text("Citar en chat")
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun memoryTypeColor(type: String): Color =
    when (type.trim().lowercase()) {
        "decision", "architecture" -> Color(0xFF60A5FA)
        "bugfix" -> Color(0xFFF87171)
        "pattern" -> Color(0xFF34D399)
        "discovery" -> Color(0xFFA78BFA)
        "config", "preference" -> Color(0xFFFBBF24)
        else -> Color(0xFF94A3B8)
    }
