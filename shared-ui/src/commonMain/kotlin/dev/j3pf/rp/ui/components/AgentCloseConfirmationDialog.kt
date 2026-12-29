package dev.j3pf.rp.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Shared confirmation dialog for closing or archiving an agent, with optional git worktree removal.
 */
@Composable
fun AgentCloseConfirmationDialog(
    isWorktree: Boolean = false,
    onConfirm: (removeWorktree: Boolean) -> Unit,
    onDismiss: () -> Unit,
    title: String = "Cerrar agente",
    confirmationText: String = "¿Quieres cerrar este agente o archivar su historial si ya no tiene una ventana activa?",
    confirmLabel: String = "Cerrar",
    dismissLabel: String = "Cancelar",
) {
    var removeWorktree by remember(isWorktree) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(confirmationText)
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
                Text(confirmLabel, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(dismissLabel)
            }
        },
    )
}
