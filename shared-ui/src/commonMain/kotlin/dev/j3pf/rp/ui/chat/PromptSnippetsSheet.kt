package dev.j3pf.rp.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.j3pf.rp.data.repo.AppSettings
import dev.j3pf.rp.ui.components.RpModalBottomSheet
import dev.j3pf.rp.ui.theme.RpShapes
import dev.j3pf.rp.ui.theme.rpSurfaces

internal fun addPromptSnippet(
    current: List<String>,
    candidate: String,
): List<String> {
    val clean = candidate.trim().take(500)
    if (clean.isEmpty()) return current
    return (listOf(clean) + current.filterNot { it == clean }).take(30)
}

internal fun removePromptSnippet(
    current: List<String>,
    index: Int,
): List<String> = current.filterIndexed { i, _ -> i != index }

/**
 * Reusable modal bottom sheet for inserting, adding, and deleting saved prompt snippets.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PromptSnippetsSheet(
    snippets: List<String>,
    onSelectSnippet: (String) -> Unit,
    onUpdateSnippets: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var draftSnippet by remember { mutableStateOf("") }

    RpModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RpShapes.sheet,
    ) {
        val surfaces = MaterialTheme.colorScheme.rpSurfaces

        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Plantillas de prompt",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Toca una plantilla para insertarla en el chat",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Cerrar plantillas")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = draftSnippet,
                    onValueChange = { draftSnippet = it.take(500) },
                    placeholder = { Text("Nueva plantilla rápida…", style = MaterialTheme.typography.bodySmall) },
                    shape = RpShapes.card,
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    enabled = draftSnippet.trim().isNotEmpty(),
                    shape = RpShapes.pill,
                    onClick = {
                        onUpdateSnippets(addPromptSnippet(snippets, draftSnippet))
                        draftSnippet = ""
                    },
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                }
            }

            HorizontalDivider(color = surfaces.hairline)

            if (snippets.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "No tienes plantillas guardadas.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = { onUpdateSnippets(AppSettings.DEFAULT_PROMPT_SNIPPETS) },
                        shape = RpShapes.pill,
                    ) {
                        Text("Restaurar predeterminadas")
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(snippets, key = { idx, item -> "$idx:$item" }) { index, snippet ->
                        Surface(
                            shape = RpShapes.card,
                            color = surfaces.idleCard,
                            border = BorderStroke(1.dp, surfaces.hairline),
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RpShapes.card)
                                    .clickable {
                                        onSelectSnippet(snippet)
                                        onDismiss()
                                    },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = snippet,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(
                                    onClick = { onUpdateSnippets(removePromptSnippet(snippets, index)) },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.DeleteOutline,
                                        contentDescription = "Eliminar plantilla",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
