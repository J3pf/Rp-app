package dev.j3pf.rp.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.j3pf.rp.protocol.AgentControlResult
import dev.j3pf.rp.protocol.AgentModelInfo
import dev.j3pf.rp.protocol.AgentModelsState
import dev.j3pf.rp.protocol.AgentSummary
import dev.j3pf.rp.ui.components.RpModalBottomSheet
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces
import kotlinx.coroutines.launch
import kotlin.math.roundToLong

fun supportsModelPicker(agent: AgentSummary?): Boolean {
    if (agent == null || !agent.online || agent.redacted) return false
    val launcher =
        agent.launcher
            ?.trim()
            ?.lowercase()
            .orEmpty()
    if (
        launcher == "agy" ||
        launcher == "antigravity" ||
        launcher == "claude" ||
        launcher == "claude-code" ||
        launcher == "codex"
    ) {
        return false
    }
    return true
}

data class ModelProviderGroup(
    val provider: String,
    val models: List<AgentModelInfo>,
    val hasActive: Boolean,
)

fun groupAndFilterModels(
    items: List<AgentModelInfo>,
    query: String,
    activeProvider: String? = null,
    activeModelId: String? = null,
): List<ModelProviderGroup> {
    val q = query.trim().lowercase()
    val filtered =
        if (q.isEmpty()) {
            items
        } else {
            items.filter { m ->
                m.provider.lowercase().contains(q) ||
                    m.id.lowercase().contains(q) ||
                    m.name.lowercase().contains(q)
            }
        }
    return filtered
        .groupBy { it.provider.trim().ifEmpty { "otros" } }
        .map { (provider, models) ->
            val sortedModels =
                models.sortedWith(
                    compareByDescending<AgentModelInfo> { m ->
                        isModelActive(m, activeProvider, activeModelId)
                    }.thenBy { m -> m.name.ifBlank { m.id }.lowercase() },
                )
            val hasActive = sortedModels.any { isModelActive(it, activeProvider, activeModelId) }
            ModelProviderGroup(
                provider = provider,
                models = sortedModels,
                hasActive = hasActive,
            )
        }.sortedWith(
            compareByDescending<ModelProviderGroup> { it.hasActive }
                .thenBy { it.provider.lowercase() },
        )
}

internal fun isModelActive(
    model: AgentModelInfo,
    activeProvider: String? = null,
    activeModelId: String? = null,
): Boolean {
    if (model.active) return true
    if (activeModelId.isNullOrBlank()) return false
    val sameId = model.id == activeModelId
    val sameProvider = activeProvider.isNullOrBlank() || model.provider.equals(activeProvider, ignoreCase = true)
    return sameId && sameProvider
}

fun formatModelPricing(model: AgentModelInfo): String? {
    val input = model.inputCost
    val output = model.outputCost
    if (input == null && output == null) return null
    val inStr = input?.let(::formatUsdPerMillion) ?: "—"
    val outStr = output?.let(::formatUsdPerMillion) ?: "—"
    val base = "$inStr / $outStr"
    val cache = model.cacheReadCost?.takeIf { it.isFinite() && it > 0.0 }
    return if (cache != null) "$base · cache ${formatUsdPerMillion(cache)}" else base
}

internal fun formatUsdPerMillion(usd: Double): String {
    if (!usd.isFinite() || usd < 0.0) return "$0"
    if (usd == 0.0) return "$0"
    val cents = (usd * 100.0).roundToLong()
    val dollars = cents / 100
    val rem = (cents % 100).toInt()
    return if (rem == 0) {
        "$$dollars"
    } else if (rem % 10 == 0) {
        "$$dollars.${rem / 10}"
    } else {
        val padded = rem.toString().padStart(2, '0')
        "$$dollars.$padded"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelPickerSheet(
    onLoadModels: suspend () -> Result<AgentControlResult>,
    onSelectModel: suspend (provider: String, modelId: String) -> Result<AgentControlResult>,
    onDismiss: () -> Unit,
    currentModelLabel: String? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val semantic = MaterialTheme.colorScheme.rpSemantic
    val monoFont = LocalRpMonoFontFamily.current

    var modelsState by remember { mutableStateOf<AgentModelsState?>(null) }
    var loading by remember { mutableStateOf(true) }
    var switchingKey by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }

    fun reload() {
        scope.launch {
            loading = true
            error = null
            onLoadModels()
                .onSuccess { res ->
                    if (!res.ok) {
                        error = res.error ?: "No se pudieron cargar los modelos"
                    } else {
                        modelsState = res.models ?: AgentModelsState(available = false)
                    }
                }.onFailure { err ->
                    error = err.message ?: "Error cargando modelos"
                }
            loading = false
        }
    }

    LaunchedEffect(Unit) { reload() }

    val groups =
        remember(modelsState, query) {
            val st = modelsState
            if (st == null) {
                emptyList()
            } else {
                groupAndFilterModels(
                    items = st.items,
                    query = query,
                    activeProvider = st.activeProvider,
                    activeModelId = st.activeModelId,
                )
            }
        }

    RpModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Selector de modelo",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    val subtitle =
                        listOfNotNull(
                            modelsState?.activeProvider?.takeIf { it.isNotBlank() },
                            modelsState?.activeModelId?.takeIf { it.isNotBlank() } ?: currentModelLabel?.takeIf { it.isNotBlank() },
                        ).joinToString(" / ")
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = "Activo: $subtitle",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = ::reload, enabled = !loading && switchingKey == null) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Actualizar modelos")
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "Cerrar")
                    }
                }
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RpShapes.medium,
                placeholder = {
                    Text("Buscar proveedor o modelo…", style = MaterialTheme.typography.bodySmall)
                },
                leadingIcon = {
                    Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                },
                trailingIcon =
                    if (query.isNotEmpty()) {
                        {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Filled.Close, contentDescription = "Limpiar", modifier = Modifier.size(16.dp))
                            }
                        }
                    } else {
                        null
                    },
            )

            error?.let { errMsg ->
                Surface(
                    shape = RpShapes.small,
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = errMsg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }

            when {
                loading -> {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(160.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
                    }
                }

                modelsState?.available != true -> {
                    Surface(
                        shape = RpShapes.card,
                        color = surfaces.idleCard,
                        border = BorderStroke(1.dp, surfaces.hairline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Este agente no expone listado dinámico de modelos.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                }

                groups.isEmpty() -> {
                    Surface(
                        shape = RpShapes.card,
                        color = surfaces.idleCard,
                        border = BorderStroke(1.dp, surfaces.hairline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = if (query.isBlank()) "No hay modelos disponibles." else "Sin modelos para \"$query\".",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        groups.forEach { group ->
                            item(key = "prov-${group.provider}") {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = group.provider.uppercase(),
                                        style =
                                            MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = monoFont,
                                                letterSpacing = 0.8.sp,
                                            ),
                                        fontWeight = FontWeight.Bold,
                                        color =
                                            if (group.hasActive) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                    )
                                    Text(
                                        text = "${group.models.size}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                    )
                                }
                            }
                            items(
                                items = group.models,
                                key = { m -> "m-${m.provider}-${m.id}" },
                            ) { model ->
                                val isActive =
                                    isModelActive(
                                        model = model,
                                        activeProvider = modelsState?.activeProvider,
                                        activeModelId = modelsState?.activeModelId,
                                    )
                                val key = "${model.provider}:${model.id}"
                                val isSwitching = switchingKey == key
                                val pricing = remember(model) { formatModelPricing(model) }
                                Surface(
                                    shape = RpShapes.small,
                                    color = if (isActive) surfaces.activeCard else surfaces.idleCard,
                                    border =
                                        BorderStroke(
                                            width = 1.dp,
                                            color =
                                                if (isActive) {
                                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                                                } else {
                                                    surfaces.hairline
                                                },
                                        ),
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RpShapes.small)
                                            .clickable(enabled = switchingKey == null && !isActive) {
                                                scope.launch {
                                                    switchingKey = key
                                                    error = null
                                                    onSelectModel(model.provider, model.id)
                                                        .onSuccess { res ->
                                                            if (!res.ok) {
                                                                error = res.error ?: "No se pudo cambiar el modelo"
                                                            } else {
                                                                res.models?.let { modelsState = it }
                                                                onDismiss()
                                                            }
                                                        }.onFailure { err ->
                                                            error = err.message ?: "Error cambiando el modelo"
                                                        }
                                                    switchingKey = null
                                                }
                                            },
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    text = model.name.ifBlank { model.id },
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false),
                                                )
                                                if (model.reasoning) {
                                                    Surface(
                                                        shape = RoundedCornerShape(4.dp),
                                                        color = semantic.working.copy(alpha = 0.16f),
                                                    ) {
                                                        Text(
                                                            text = "reasoning",
                                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                                            color = semantic.working,
                                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                                        )
                                                    }
                                                }
                                            }
                                            if (model.name.isNotBlank() && model.name != model.id) {
                                                Text(
                                                    text = model.id,
                                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            if (pricing != null) {
                                                Text(
                                                    text = "$pricing / 1M",
                                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                        when {
                                            isSwitching -> {
                                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                            }

                                            isActive -> {
                                                Box(
                                                    contentAlignment = Alignment.Center,
                                                    modifier =
                                                        Modifier
                                                            .size(24.dp)
                                                            .clip(RpShapes.extraSmall)
                                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)),
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Filled.Check,
                                                        contentDescription = "Modelo activo",
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(15.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            item(key = "div-${group.provider}") {
                                Spacer(Modifier.height(2.dp))
                                HorizontalDivider(color = surfaces.hairline.copy(alpha = 0.45f))
                            }
                        }
                    }
                }
            }
        }
    }
}
