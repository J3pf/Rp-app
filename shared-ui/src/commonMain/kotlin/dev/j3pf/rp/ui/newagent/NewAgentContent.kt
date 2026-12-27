package dev.j3pf.rp.ui.newagent

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.ui.agents.projectAccentColor
import dev.j3pf.rp.ui.components.ColorDot
import dev.j3pf.rp.ui.components.SectionTitle
import dev.j3pf.rp.ui.components.formatLocalizedRecommendedReason
import dev.j3pf.rp.ui.components.launcherMatchesQuotaFamily
import dev.j3pf.rp.ui.theme.LocalRpMonoFontFamily
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSemantic
import dev.j3pf.rp.ui.theme.rpSurfaces
import dev.j3pf.rp.ui.util.parseColor
import kotlinx.coroutines.launch

@Composable
private fun darkPrecisionChipColors() =
    FilterChipDefaults.filterChipColors(
        containerColor = MaterialTheme.colorScheme.rpSurfaces.idleCard,
        labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.88f),
        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
        selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
    )

@Composable
private fun darkPrecisionChipBorder(selected: Boolean): BorderStroke {
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    return if (selected) {
        BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.60f))
    } else {
        BorderStroke(1.dp, surfaces.hairline)
    }
}

private fun launcherGlyph(launcher: String): String =
    when (launcher.trim().lowercase()) {
        "agy", "antigravity" -> "✦"
        "pi" -> "π"
        "gentle-shell", "gentle-shell-desktop", "gentle-shell-server" -> ">_"
        "claude", "claude-code" -> "✳"
        "codex" -> "⌘"
        else -> "●"
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewAgentContent(
    ui: NewAgentUi,
    onBack: () -> Unit,
    onPickMachine: (String) -> Unit,
    onOpenDir: (String) -> Unit,
    onEnterDir: (String) -> Unit,
    onUpDir: () -> Unit,
    canGoUp: Boolean,
    onSetLauncher: (String) -> Unit,
    onSetBackend: (String) -> Unit,
    onSetName: (String) -> Unit,
    onSetPrompt: (String) -> Unit,
    onCreate: () -> Unit,
    modifier: Modifier = Modifier,
    onSetContinueLast: (Boolean) -> Unit = {},
    onSetUseWorktree: (Boolean) -> Unit = {},
    onSetWorktreeBranch: (String) -> Unit = {},
    onSetWorktreeBaseRef: (String) -> Unit = {},
    onSetAgyModel: (String?) -> Unit = {},
    onSetAgyEffort: (String?) -> Unit = {},
    onSetAgyMode: (String?) -> Unit = {},
    onSetAgySandbox: (Boolean) -> Unit = {},
    onSetAgyAgent: (String?) -> Unit = {},
    onSetAgyResumeConversation: (String?) -> Unit = {},
    onRefreshAgyCatalog: () -> Unit = {},
    herdrSection: @Composable () -> Unit = {},
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    val f = ui.form
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val surfaces = MaterialTheme.colorScheme.rpSurfaces
    val monoFont = LocalRpMonoFontFamily.current
    val primaryColor = MaterialTheme.colorScheme.primary

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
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
                                                primaryColor.copy(alpha = 0.16f),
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
                    windowInsets = WindowInsets(0, 0, 0, 0),
                    title = {
                        Text(
                            text = "Nuevo agente",
                            fontWeight = FontWeight.Bold,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás")
                        }
                    },
                )
                HorizontalDivider(color = surfaces.hairline)
            }
        },
        bottomBar = {
            if (f.machineId != null) {
                Surface(
                    color = MaterialTheme.colorScheme.background,
                    tonalElevation = 0.dp,
                ) {
                    Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding()) {
                        HorizontalDivider(color = surfaces.hairline)
                        f.error?.let {
                            Text(
                                text = it,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Button(
                            onClick = onCreate,
                            enabled = ui.canCreate,
                            shape = RpShapes.pill,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp)
                                    .heightIn(min = 48.dp),
                        ) {
                            if (f.spawning) {
                                CircularProgressIndicator(
                                    Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            } else {
                                Text("Crear agente", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        modifier = modifier,
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 24.dp),
        ) {
            // 1) PC
            SectionTitle("1 · PC")
            if (ui.machines.isEmpty()) {
                OutlinedCard(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Servicio rp-host requerido",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            "Para crear nuevos agentes y espacios (Workspaces de Herdr) desde tu dispositivo móvil, " +
                                "es necesario tener el daemon rp-host activo en tu PC.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Card(
                            modifier =
                                Modifier.fillMaxWidth().clickable {
                                    clipboardManager.setText(AnnotatedString("npx @j3pf/pi-rp rp-host run"))
                                    scope.launch { snackbarHostState.showSnackbar("Comando copiado al portapapeles") }
                                },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    "npx @j3pf/pi-rp rp-host run",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = monoFont),
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(Icons.Filled.ContentCopy, "Copiar comando", modifier = Modifier.size(18.dp))
                            }
                        }
                        Text(
                            "Al ejecutarlo, tu PC aparecerá aquí automáticamente para " +
                                "seleccionar carpetas, lanzadores y espacios.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ui.machines.forEach { m ->
                        val selected = f.machineId == m.machineId
                        FilterChip(
                            selected = selected,
                            onClick = { onPickMachine(m.machineId) },
                            colors = darkPrecisionChipColors(),
                            border = darkPrecisionChipBorder(selected),
                            leadingIcon = { ColorDot(parseColor(m.color)) },
                            label = { Text(m.name, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium) },
                        )
                    }
                }
            }

            if (f.machineId != null) {
                // 2) Carpeta
                SectionTitle("2 · Carpeta")
                if (f.workspaces.isNotEmpty()) {
                    Text(
                        text = "Workspaces de Gentle Desktop",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                    )
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        f.workspaces.forEach { ws ->
                            val selected = f.path.trimEnd('/', '\\') == ws.path.trimEnd('/', '\\')
                            val label =
                                buildString {
                                    if (ws.active == true) append("● ")
                                    append(ws.name)
                                    val tabs = ws.tabs
                                    if (tabs != null && tabs > 0) append(" ($tabs)")
                                }
                            FilterChip(
                                selected = selected,
                                onClick = { onOpenDir(ws.path) },
                                colors = darkPrecisionChipColors(),
                                border = darkPrecisionChipBorder(selected),
                                label = { Text(label) },
                            )
                        }
                    }
                }
                val roots = ui.host?.roots.orEmpty()
                if (roots.size > 1) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        roots.forEach { r ->
                            val selected = f.path.startsWith(r)
                            FilterChip(
                                selected = selected,
                                onClick = { onOpenDir(r) },
                                colors = darkPrecisionChipColors(),
                                border = darkPrecisionChipBorder(selected),
                                label = { Text(r, fontFamily = monoFont) },
                            )
                        }
                    }
                }
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    shape = RpShapes.card,
                    color = surfaces.idleCard,
                    border =
                        BorderStroke(
                            width = 1.dp,
                            brush = Brush.verticalGradient(listOf(surfaces.topHighlight, surfaces.hairline)),
                        ),
                ) {
                    Column {
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .background(surfaces.elevatedDeck)
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Folder,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = f.path.ifBlank { "—" },
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = monoFont),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (f.loadingDirs) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else if (canGoUp) {
                                Surface(
                                    onClick = onUpDir,
                                    shape = RpShapes.extraSmall,
                                    color = surfaces.activeCard,
                                    border = BorderStroke(1.dp, surfaces.hairline),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.ArrowUpward,
                                            contentDescription = "Subir carpeta",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(13.dp),
                                        )
                                        Text(
                                            text = "..",
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = surfaces.hairline)
                        Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                            f.dirs.forEachIndexed { idx, d ->
                                val folderTint = projectAccentColor(d, primaryColor)
                                Row(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .clickable { onEnterDir(d) }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier =
                                            Modifier
                                                .size(26.dp)
                                                .clip(RpShapes.extraSmall)
                                                .background(folderTint.copy(alpha = 0.14f)),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Folder,
                                            contentDescription = null,
                                            tint = folderTint,
                                            modifier = Modifier.size(15.dp),
                                        )
                                    }
                                    Text(
                                        text = d,
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                if (idx < f.dirs.lastIndex) {
                                    HorizontalDivider(
                                        color = surfaces.hairline.copy(alpha = 0.55f),
                                        modifier = Modifier.padding(start = 48.dp),
                                    )
                                }
                            }
                            if (f.dirs.isEmpty() && !f.loadingDirs) {
                                Text(
                                    text = "Sin subcarpetas",
                                    modifier = Modifier.padding(14.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    shape = RpShapes.card,
                    color = if (f.continueLast && !f.useWorktree) surfaces.activeCard else surfaces.idleCard,
                    border =
                        BorderStroke(
                            width = 1.dp,
                            color =
                                if (f.continueLast && !f.useWorktree) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                                } else {
                                    surfaces.hairline
                                },
                        ),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                "Continuar última sesión",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                "Retoma la última conversación en esta carpeta (--continue)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = f.continueLast && !f.useWorktree,
                            onCheckedChange = onSetContinueLast,
                        )
                    }
                }
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    shape = RpShapes.card,
                    color = if (f.useWorktree) surfaces.activeCard else surfaces.idleCard,
                    border =
                        BorderStroke(
                            width = 1.dp,
                            color =
                                if (f.useWorktree) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                                } else {
                                    surfaces.hairline
                                },
                        ),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    "Crear en git worktree aislado",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    "Crea una rama y carpeta aislada sin tocar tus cambios locales",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = f.useWorktree, onCheckedChange = onSetUseWorktree)
                        }
                        if (f.useWorktree) {
                            OutlinedTextField(
                                value = f.worktreeBranch,
                                onValueChange = onSetWorktreeBranch,
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Nombre de la rama nueva") },
                                placeholder = { Text("feat/mi-tarea") },
                                singleLine = true,
                            )
                            OutlinedTextField(
                                value = f.worktreeBaseRef,
                                onValueChange = onSetWorktreeBaseRef,
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Rama base (opcional, por defecto HEAD)") },
                                placeholder = { Text("main") },
                                singleLine = true,
                            )
                        }
                    }
                }

                // 3) Lanzador
                SectionTitle("3 · Lanzador")
                val selectedMachine = ui.machines.firstOrNull { it.machineId == f.machineId }
                val recommendedQuota = selectedMachine?.quotas?.firstOrNull { it.ok && !it.notConfigured && it.recommended }
                val semantic = MaterialTheme.colorScheme.rpSemantic
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ui.host
                        ?.launchers
                        .orEmpty()
                        .forEach { l ->
                            val selected = f.launcher == l
                            val isRecommendedLauncher =
                                recommendedQuota != null && launcherMatchesQuotaFamily(l, recommendedQuota.family)
                            FilterChip(
                                selected = selected,
                                onClick = { onSetLauncher(l) },
                                colors = darkPrecisionChipColors(),
                                border =
                                    if (!selected && isRecommendedLauncher) {
                                        BorderStroke(1.dp, semantic.success.copy(alpha = 0.55f))
                                    } else {
                                        darkPrecisionChipBorder(selected)
                                    },
                                leadingIcon = {
                                    Text(
                                        text = launcherGlyph(l),
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                                        fontWeight = FontWeight.Bold,
                                    )
                                },
                                label = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(l, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
                                        if (isRecommendedLauncher) {
                                            Text(
                                                text = "★",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = semantic.success,
                                            )
                                        }
                                    }
                                },
                            )
                        }
                }
                if (recommendedQuota != null) {
                    val recReason = formatLocalizedRecommendedReason(recommendedQuota)
                    val recName = recommendedQuota.label.ifBlank { recommendedQuota.family }
                    Text(
                        text = if (recReason != null) "★ Mejor margen: $recName · $recReason" else "★ Mejor margen: $recName",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                        color = semantic.success,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 2.dp),
                    )
                }

                val isAgyLauncher =
                    f.launcher.equals("agy", ignoreCase = true) ||
                        f.launcher.equals("antigravity", ignoreCase = true)
                if (isAgyLauncher) {
                    AgySpawnOptionsCard(
                        form = f,
                        onSetModel = onSetAgyModel,
                        onSetEffort = onSetAgyEffort,
                        onSetMode = onSetAgyMode,
                        onSetSandbox = onSetAgySandbox,
                        onSetAgent = onSetAgyAgent,
                        onSetResumeConversation = onSetAgyResumeConversation,
                        onRefreshCatalog = onRefreshAgyCatalog,
                    )
                }

                // 4) Dónde
                SectionTitle("4 · Dónde")
                if (ui.backends.size > 1) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ui.backends.forEach { b ->
                            val selected = ui.effectiveBackend == b
                            FilterChip(
                                selected = selected,
                                onClick = { onSetBackend(b) },
                                colors = darkPrecisionChipColors(),
                                border = darkPrecisionChipBorder(selected),
                                label = { Text(backendLabel(b), fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium) },
                            )
                        }
                    }
                } else {
                    Text(
                        ui.backends.firstOrNull()?.let(::backendLabel) ?: "Sin backend disponible",
                        Modifier.padding(horizontal = 16.dp),
                    )
                }
                if (ui.effectiveBackend == "herdr") herdrSection()

                // 5) Nombre y prompt
                SectionTitle("5 · Nombre y prompt inicial (opcional)")
                OutlinedTextField(
                    value = f.name,
                    onValueChange = onSetName,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    label = {
                        Text("Nombre de la sesión")
                    },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = f.initialPrompt,
                    onValueChange = onSetPrompt,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    label = { Text("Prompt inicial") },
                    minLines = 3,
                )
            }
        }
    }
}

/** Lista viva de workspaces / pestañas / paneles de herdr de la PC (`host.herdr_layout`). */
@Composable
fun HerdrPlacementSection(
    ui: NewAgentUi,
    onSetPlacement: (HerdrPlacement) -> Unit,
    onSetWorkspace: (String) -> Unit,
    onSetPane: (String) -> Unit,
    onSetDirection: (String) -> Unit,
    onRefreshLayout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val f = ui.form
    val chipColors = darkPrecisionChipColors()
    Column(modifier = modifier) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val isNewWorkspace = f.placement == HerdrPlacement.NEW_WORKSPACE
            FilterChip(
                selected = isNewWorkspace,
                onClick = { onSetPlacement(HerdrPlacement.NEW_WORKSPACE) },
                colors = chipColors,
                border = darkPrecisionChipBorder(isNewWorkspace),
                label = { Text("Nuevo espacio (Workspace)") },
            )
            val isTab = f.placement == HerdrPlacement.TAB
            FilterChip(
                selected = isTab,
                onClick = { onSetPlacement(HerdrPlacement.TAB) },
                colors = chipColors,
                border = darkPrecisionChipBorder(isTab),
                label = { Text("Pestaña en espacio…") },
            )
            val isSplit = f.placement == HerdrPlacement.SPLIT
            FilterChip(
                selected = isSplit,
                onClick = { onSetPlacement(HerdrPlacement.SPLIT) },
                colors = chipColors,
                border = darkPrecisionChipBorder(isSplit),
                label = { Text("Junto a un agente…") },
            )
        }
        if (f.placement == HerdrPlacement.NEW_WORKSPACE) return@Column
        if (f.loadingLayout) CircularProgressIndicator(Modifier.padding(16.dp).size(20.dp), strokeWidth = 2.dp)
        val ws = f.layout?.workspaces.orEmpty()
        if (f.placement == HerdrPlacement.TAB) {
            ws.forEach { w ->
                ListItem(
                    headlineContent = { Text(w.label.ifBlank { w.id }) },
                    supportingContent = { Text("${w.tabs.size} pestañas" + (w.cwd?.let { " · $it" } ?: "")) },
                    trailingContent = { if (f.workspaceId == w.id) Text("✓") },
                    modifier = Modifier.clickable { onSetWorkspace(w.id) },
                )
            }
        } else {
            ws.forEach { w ->
                w.tabs.forEach { t ->
                    t.panes.forEach { p ->
                        ListItem(
                            headlineContent = { Text("${w.label.ifBlank { w.id }} › ${t.label.ifBlank { t.id }} › ${p.id}") },
                            supportingContent = { p.agent?.let { Text("agente: $it") } },
                            trailingContent = { if (f.paneId == p.id) Text("✓") },
                            modifier = Modifier.clickable { onSetPane(p.id) },
                        )
                    }
                }
            }
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val isRight = f.direction == "right"
                FilterChip(
                    selected = isRight,
                    onClick = { onSetDirection("right") },
                    colors = chipColors,
                    border = darkPrecisionChipBorder(isRight),
                    label = { Text("A la derecha") },
                )
                val isDown = f.direction == "down"
                FilterChip(
                    selected = isDown,
                    onClick = { onSetDirection("down") },
                    colors = chipColors,
                    border = darkPrecisionChipBorder(isDown),
                    label = { Text("Debajo") },
                )
            }
        }
        TextButton(onClick = onRefreshLayout, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text("Actualizar lista")
        }
    }
}
