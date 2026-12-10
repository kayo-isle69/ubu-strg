package com.ubuntufiles.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ubuntufiles.app.data.DirSizeResponse
import com.ubuntufiles.app.data.FileEntry
import com.ubuntufiles.app.data.SortField
import com.ubuntufiles.app.data.SortOrder

@Composable
fun TextInputDialog(
    title: String,
    label: String,
    initialValue: String = "",
    confirmLabel: String = "Create",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember(initialValue) { mutableStateOf(initialValue) }
    val valid = value.trim().isNotEmpty() && !value.contains('/') && value.trim() != "." && value.trim() != ".."

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                isError = value.isNotEmpty() && !valid,
                supportingText = if (value.isNotEmpty() && !valid) {
                    { Text("Name cannot contain '/' or be '.' / '..'") }
                } else null,
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value.trim()) }, enabled = valid) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
fun DeleteConfirmDialog(
    paths: List<String>,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete ${paths.size} item${if (paths.size == 1) "" else "s"}?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "This permanently deletes the selected item(s) from your Ubuntu filesystem and cannot be undone.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(6.dp))
                paths.take(6).forEach { path ->
                    Text(
                        text = "• $path",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                if (paths.size > 6) {
                    Text(
                        text = "… and ${paths.size - 6} more",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("Delete", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
fun SortOptionsDialog(
    currentField: SortField,
    currentOrder: SortOrder,
    dirsFirst: Boolean,
    onDismiss: () -> Unit,
    onApply: (SortField, SortOrder, Boolean) -> Unit,
) {
    var field by remember { mutableStateOf(currentField) }
    var order by remember { mutableStateOf(currentOrder) }
    var foldersFirst by remember { mutableStateOf(dirsFirst) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sort & Display") },
        text = {
            Column {
                Text("Sort by", style = MaterialTheme.typography.labelLarge)
                SortField.entries.forEach { option ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        RadioButton(selected = field == option, onClick = { field = option })
                        Text(option.label)
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text("Order", style = MaterialTheme.typography.labelLarge)
                SortOrder.entries.forEach { option ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        RadioButton(selected = order == option, onClick = { order = option })
                        Text(option.label)
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Checkbox(checked = foldersFirst, onCheckedChange = { foldersFirst = it })
                    Text("Folders first")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(field, order, foldersFirst) }) { Text("Apply") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
fun ConflictPolicyDialog(
    title: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    var selected by remember { mutableStateOf("rename") }
    val options = listOf(
        "rename" to "Auto-rename duplicates (safest)",
        "skip" to "Skip existing files",
        "fail" to "Stop on conflict",
        "overwrite" to "Overwrite existing files",
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(
                    "Choose what to do if a file with the same name already exists at the destination:",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                options.forEach { (key, label) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        RadioButton(selected = selected == key, onClick = { selected = key })
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSelect(selected) }) { Text("Continue") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
fun PropertiesDialog(
    entry: FileEntry,
    dirSize: DirSizeResponse?,
    dirSizeLoading: Boolean,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(entry.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PropRow("Path", entry.path, mono = true)
                PropRow("Type", entry.type + (entry.special?.let { " ($it)" } ?: ""))
                if (entry.isDirectory) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Contents: ",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (dirSizeLoading) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                            Text(" Calculating…", style = MaterialTheme.typography.bodySmall)
                        } else if (dirSize != null) {
                            val suffix = if (dirSize.complete) "" else " (partial)"
                            Text(
                                "${Formatters.formatBytes(dirSize.size)} (${dirSize.files} files, ${dirSize.dirs} folders)$suffix",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        } else {
                            Text("Unavailable", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                } else {
                    PropRow("Size", "${Formatters.formatBytes(entry.size)} (${entry.size} B)")
                }
                PropRow("Permissions", "${entry.permissions} (${entry.mode})", mono = true)
                PropRow(
                    "Owner",
                    "${entry.owner ?: entry.uid}:${entry.group ?: entry.gid}",
                    mono = true,
                )
                PropRow("Modified", Formatters.formatTimestamp(entry.mtime))
                if (entry.isSymlink) {
                    PropRow("Link target", entry.linkTarget ?: "—", mono = true)
                    PropRow("Target status", entry.targetType ?: "unknown")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@Composable
private fun PropRow(label: String, value: String, mono: Boolean = false) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
        )
    }
}
