package com.ubuntufiles.app.ui.transfers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ubuntufiles.app.data.transfer.ConflictResolution
import com.ubuntufiles.app.data.transfer.TransferConflictPrompt
import com.ubuntufiles.app.data.transfer.TransferManager
import com.ubuntufiles.app.data.transfer.TransferStatus
import com.ubuntufiles.app.data.transfer.TransferTask
import com.ubuntufiles.app.ui.components.Formatters

private enum class TransferTab(val label: String) {
    ALL("All"),
    ACTIVE("Active"),
    COMPLETED("Completed"),
    FAILED("Failed"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransferManagerScreen(
    transferManager: TransferManager,
    onBack: () -> Unit,
) {
    val tasks by transferManager.tasks.collectAsState()
    var selectedTab by remember { mutableStateOf(TransferTab.ALL) }

    val activeCount = tasks.count { it.isActive }
    val completedCount = tasks.count { it.isCompleted }
    val failedCount = tasks.count { it.isFailedOrCancelled }

    val filtered = remember(tasks, selectedTab) {
        when (selectedTab) {
            TransferTab.ALL -> tasks
            TransferTab.ACTIVE -> tasks.filter { it.isActive }
            TransferTab.COMPLETED -> tasks.filter { it.isCompleted }
            TransferTab.FAILED -> tasks.filter { it.isFailedOrCancelled }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Transfer Manager")
                        Text(
                            text = "$activeCount active • $completedCount completed • $failedCount failed",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (tasks.any { !it.isActive }) {
                        IconButton(onClick = { transferManager.clearFinished() }) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = "Clear finished")
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TransferTab.entries.forEach { tab ->
                    val count = when (tab) {
                        TransferTab.ALL -> tasks.size
                        TransferTab.ACTIVE -> activeCount
                        TransferTab.COMPLETED -> completedCount
                        TransferTab.FAILED -> failedCount
                    }
                    FilterChip(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        label = { Text("${tab.label} ($count)") },
                    )
                }
            }

            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Default.SwapHoriz,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "No transfers here",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Copy, move, upload, or download files between Phone Storage and Ubuntu.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(filtered, key = { it.id }) { task ->
                        TransferTaskCard(
                            task = task,
                            onCancel = { transferManager.cancelTransfer(task.id) },
                            onRetry = { transferManager.retryTransfer(task.id) },
                            onRemove = { transferManager.removeTask(task.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TransferTaskCard(
    task: TransferTask,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onRemove: () -> Unit,
) {
    val statusColor = when (task.status) {
        TransferStatus.COMPLETED -> MaterialTheme.colorScheme.tertiary
        TransferStatus.COMPLETED_WITH_ERRORS, TransferStatus.WAITING_CONFLICT -> MaterialTheme.colorScheme.secondary
        TransferStatus.FAILED, TransferStatus.CANCELLED -> MaterialTheme.colorScheme.error
        TransferStatus.QUEUED, TransferStatus.RUNNING -> MaterialTheme.colorScheme.primary
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = when (task.status) {
                        TransferStatus.COMPLETED -> Icons.Default.CheckCircle
                        TransferStatus.COMPLETED_WITH_ERRORS -> Icons.Default.Warning
                        TransferStatus.FAILED, TransferStatus.CANCELLED -> Icons.Default.Error
                        else -> Icons.Default.SwapHoriz
                    },
                    contentDescription = null,
                    tint = statusColor,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${task.operation.verb}: ${task.title}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${task.direction.label} • To ${task.destinationSummary}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                AssistChip(
                    onClick = {},
                    label = {
                        Text(
                            text = when (task.status) {
                                TransferStatus.QUEUED -> "Queued"
                                TransferStatus.RUNNING -> "Running"
                                TransferStatus.WAITING_CONFLICT -> "Conflict"
                                TransferStatus.COMPLETED -> "Done"
                                TransferStatus.COMPLETED_WITH_ERRORS -> "Partial"
                                TransferStatus.FAILED -> "Failed"
                                TransferStatus.CANCELLED -> "Cancelled"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = statusColor,
                        )
                    },
                )
            }

            if (task.isActive) {
                Spacer(Modifier.height(10.dp))
                val fraction = task.progressFraction
                if (fraction != null) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val bytesText = if (task.bytesTotal > 0L) {
                        "${Formatters.formatBytes(task.bytesDone)} / ${Formatters.formatBytes(task.bytesTotal)}"
                    } else {
                        Formatters.formatBytes(task.bytesDone)
                    }
                    val itemsText = if (task.itemsTotal > 0) {
                        " (${task.itemsDone}/${task.itemsTotal})"
                    } else ""
                    Text(
                        text = "$bytesText$itemsText",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (task.bytesPerSecond > 0L) {
                        Text(
                            text = Formatters.formatSpeed(task.bytesPerSecond),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                if (!task.currentItem.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = task.currentItem,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Spacer(Modifier.height(6.dp))
                val summary = buildString {
                    if (task.itemsTotal > 0) append("${task.itemsDone}/${task.itemsTotal} item(s)")
                    if (task.bytesTotal > 0L) {
                        if (isNotEmpty()) append(" • ")
                        append(Formatters.formatBytes(task.bytesDone))
                    }
                }
                if (summary.isNotEmpty()) {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (!task.errorMessage.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = task.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                if (task.isActive) {
                    TextButton(onClick = onCancel) {
                        Icon(Icons.Default.Cancel, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Cancel")
                    }
                } else {
                    if (task.canRetry) {
                        OutlinedButton(onClick = onRetry) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Retry")
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                    TextButton(onClick = onRemove) {
                        Text("Dismiss")
                    }
                }
            }
        }
    }
}

@Composable
fun TransferConflictDialog(
    prompt: TransferConflictPrompt,
    onResolve: (ConflictResolution, applyToAll: Boolean) -> Unit,
) {
    var applyToAll by remember(prompt) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { /* Require explicit user choice */ },
        icon = { Icon(Icons.Default.Warning, contentDescription = null) },
        title = { Text("File already exists") },
        text = {
            Column {
                Text(
                    text = "'${prompt.fileName}' already exists at:",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = prompt.destinationPath,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (prompt.existingSize != null || prompt.incomingSize != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = buildString {
                            prompt.existingSize?.let { append("Existing: ${Formatters.formatBytes(it)}") }
                            if (prompt.existingSize != null && prompt.incomingSize != null) append("  •  ")
                            prompt.incomingSize?.let { append("Incoming: ${Formatters.formatBytes(it)}") }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = applyToAll, onCheckedChange = { applyToAll = it })
                    Text(
                        text = "Apply to all conflicts in this transfer",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = { onResolve(ConflictResolution.SKIP, applyToAll) }) {
                    Text("Skip")
                }
                OutlinedButton(onClick = { onResolve(ConflictResolution.RENAME, applyToAll) }) {
                    Text("Keep both")
                }
                Button(onClick = { onResolve(ConflictResolution.OVERWRITE, applyToAll) }) {
                    Text("Overwrite")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = { onResolve(ConflictResolution.CANCEL, false) }) {
                Text("Cancel transfer")
            }
        },
    )
}

@Composable
fun ActiveTransfersBanner(
    activeTasks: List<TransferTask>,
    onOpenManager: () -> Unit,
    onCancel: (String) -> Unit,
) {
    if (activeTasks.isEmpty()) return
    val primary = activeTasks.first()
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        onClick = onOpenManager,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Default.SwapHoriz,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    val extra = if (activeTasks.size > 1) " (+${activeTasks.size - 1} more)" else ""
                    Text(
                        text = "${primary.direction.label}: ${primary.title}$extra",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val speed = if (primary.bytesPerSecond > 0L) " • ${Formatters.formatSpeed(primary.bytesPerSecond)}" else ""
                    val progressText = if (primary.bytesTotal > 0L) {
                        "${Formatters.formatBytes(primary.bytesDone)} / ${Formatters.formatBytes(primary.bytesTotal)}$speed"
                    } else {
                        primary.currentItem ?: "Transferring…"
                    }
                    Text(
                        text = progressText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TextButton(onClick = onOpenManager) {
                    Text("Details")
                }
                IconButton(onClick = { onCancel(primary.id) }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.Cancel, contentDescription = "Cancel transfer")
                }
            }
            Spacer(Modifier.height(4.dp))
            val fraction = primary.progressFraction
            if (fraction != null) {
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}
