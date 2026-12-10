package com.ubuntufiles.app.ui.browser

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ubuntufiles.app.data.FileEntry
import com.ubuntufiles.app.data.JobInfo
import com.ubuntufiles.app.ui.components.Formatters
import com.ubuntufiles.app.ui.components.fileIconFor

@Composable
fun UbuntuPane(
    state: BrowserUiState,
    compactHeader: Boolean,
    phoneReady: Boolean,
    termuxInstalled: Boolean,
    onNavigate: (String) -> Unit,
    onNavigateUp: () -> Unit,
    onOpenFile: (String) -> Unit,
    onToggleSelect: (String) -> Unit,
    onCopyEntries: (List<FileEntry>) -> Unit,
    onCutEntries: (List<FileEntry>) -> Unit,
    onSendToPhone: (List<FileEntry>, move: Boolean) -> Unit,
    onDownloadSaf: (FileEntry) -> Unit,
    onRename: (FileEntry) -> Unit,
    onDelete: (List<String>) -> Unit,
    onShowProperties: (FileEntry) -> Unit,
    onCreateFolder: () -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onCancelJob: (String) -> Unit,
    onSearchChange: (String) -> Unit,
    onCloseSearch: () -> Unit,
    onReconnect: () -> Unit,
    onStartUbuntu: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize()) {
        if (compactHeader) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Default.Storage,
                        contentDescription = null,
                        tint = if (state.connectionState == ConnectionState.CONNECTED) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Ubuntu Storage",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (state.isSelectionMode) {
                        Text(
                            text = "${state.selectedPaths.size} sel",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    if (state.connectionState == ConnectionState.CONNECTED) {
                        IconButton(onClick = onCreateFolder, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Default.CreateNewFolder, contentDescription = "New folder", modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = onRefresh, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh", modifier = Modifier.size(18.dp))
                        }
                    } else {
                        IconButton(onClick = onReconnect, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Default.Refresh, contentDescription = "Reconnect", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
            HorizontalDivider()
        }

        if (state.connectionState != ConnectionState.CONNECTED) {
            UbuntuDisconnectedState(
                state = state,
                termuxInstalled = termuxInstalled,
                onStartUbuntu = onStartUbuntu,
                onRetry = onReconnect,
                onOpenSettings = onOpenSettings,
            )
            return@Column
        }

        // Active bridge jobs
        if (state.activeJobs.isNotEmpty()) {
            state.activeJobs.forEach { job ->
                UbuntuJobBanner(job = job, onCancel = { onCancelJob(job.id) })
            }
        }

        // Breadcrumbs
        val crumbs = remember(state.currentPath) { Formatters.breadcrumbs(state.currentPath) }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.currentPath != "/") {
                IconButton(onClick = onNavigateUp, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Up", modifier = Modifier.size(18.dp))
                }
            }
            crumbs.forEachIndexed { idx, (label, path) ->
                if (idx > 0) {
                    Icon(
                        Icons.Default.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(
                    onClick = { onNavigate(path) },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (idx == crumbs.lastIndex) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1,
                    )
                }
            }
        }
        HorizontalDivider()

        if (state.isSearchMode) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = onSearchChange,
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text("Search Ubuntu (${state.currentPath})…") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        IconButton(onClick = onCloseSearch) {
                            Icon(Icons.Default.Close, contentDescription = "Close search")
                        }
                    },
                )
            }
        }

        when {
            state.isLoading || state.isSearching -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            state.listError != null -> {
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = state.listError,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(onClick = onRefresh) { Text("Retry") }
                    }
                }
            }
            else -> {
                val itemsToShow = if (state.isSearchMode) state.searchResults else state.entries
                if (itemsToShow.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = if (state.isSearchMode) "No matching files" else "Empty directory",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 72.dp),
                    ) {
                        items(itemsToShow, key = { it.path }) { entry ->
                            UbuntuEntryRow(
                                entry = entry,
                                selected = entry.path in state.selectedPaths,
                                showPath = state.isSearchMode,
                                phoneReady = phoneReady,
                                onClick = {
                                    if (state.isSelectionMode) {
                                        onToggleSelect(entry.path)
                                    } else if (entry.isDirectory) {
                                        onNavigate(entry.path)
                                    } else if (entry.isRegularFile) {
                                        onOpenFile(entry.path)
                                    } else {
                                        onShowProperties(entry)
                                    }
                                },
                                onLongClick = { onToggleSelect(entry.path) },
                                onCopy = { onCopyEntries(listOf(entry)) },
                                onCut = { onCutEntries(listOf(entry)) },
                                onSendToPhone = { onSendToPhone(listOf(entry), false) },
                                onMoveToPhone = { onSendToPhone(listOf(entry), true) },
                                onDownloadSaf = { onDownloadSaf(entry) },
                                onRename = { onRename(entry) },
                                onProperties = { onShowProperties(entry) },
                                onDelete = { onDelete(listOf(entry.path)) },
                            )
                        }
                        if (!state.isSearchMode && state.hasMore) {
                            item("load_more") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (state.isLoadingMore) {
                                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                                    } else {
                                        OutlinedButton(onClick = onLoadMore) {
                                            Text("Load more (${state.entries.size}/${state.totalEntries})")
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
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UbuntuEntryRow(
    entry: FileEntry,
    selected: Boolean,
    showPath: Boolean,
    phoneReady: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCopy: () -> Unit,
    onCut: () -> Unit,
    onSendToPhone: () -> Unit,
    onMoveToPhone: () -> Unit,
    onDownloadSaf: () -> Unit,
    onRename: () -> Unit,
    onProperties: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val (icon, tint) = fileIconFor(entry)

    ListItem(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        colors = ListItemDefaults.colors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        leadingContent = {
            if (selected) {
                Icon(
                    Icons.Default.CheckCircle,
                    contentDescription = "Selected",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(26.dp),
                )
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(26.dp),
                )
            }
        },
        headlineContent = {
            Text(
                text = entry.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = if (entry.isDirectory) FontWeight.Medium else FontWeight.Normal,
            )
        },
        supportingContent = {
            val meta = buildString {
                if (showPath) {
                    append(entry.path)
                    append(" • ")
                }
                if (entry.isSymlink && entry.linkTarget != null) {
                    append("→ ${entry.linkTarget} • ")
                }
                if (!entry.isDirectory) {
                    append(Formatters.formatBytes(entry.size))
                    append(" • ")
                }
                if (entry.permissions.isNotEmpty()) {
                    append(entry.permissions)
                    append(" • ")
                }
                append(Formatters.formatTimestamp(entry.mtime))
            }
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingContent = {
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "More actions")
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    if (phoneReady) {
                        DropdownMenuItem(
                            text = { Text("Copy to Phone") },
                            leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
                            onClick = { menuExpanded = false; onSendToPhone() },
                        )
                        DropdownMenuItem(
                            text = { Text("Move to Phone") },
                            leadingIcon = { Icon(Icons.Default.DriveFileMove, contentDescription = null) },
                            onClick = { menuExpanded = false; onMoveToPhone() },
                        )
                        HorizontalDivider()
                    }
                    if (entry.isRegularFile) {
                        DropdownMenuItem(
                            text = { Text("Save as… (SAF)") },
                            leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
                            onClick = { menuExpanded = false; onDownloadSaf() },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Copy") },
                        leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                        onClick = { menuExpanded = false; onCopy() },
                    )
                    DropdownMenuItem(
                        text = { Text("Cut") },
                        leadingIcon = { Icon(Icons.Default.ContentCut, contentDescription = null) },
                        onClick = { menuExpanded = false; onCut() },
                    )
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, contentDescription = null) },
                        onClick = { menuExpanded = false; onRename() },
                    )
                    DropdownMenuItem(
                        text = { Text("Properties") },
                        leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
                        onClick = { menuExpanded = false; onProperties() },
                    )
                    DropdownMenuItem(
                        text = { Text("Delete") },
                        leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null) },
                        onClick = { menuExpanded = false; onDelete() },
                    )
                }
            }
        },
    )
}

@Composable
private fun UbuntuJobBanner(job: JobInfo, onCancel: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = job.description.ifBlank { "${job.kind} (${job.status})" },
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(onClick = onCancel, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                    Text("Cancel")
                }
            }
            val total = job.progress.bytesTotal
            if (total > 0L) {
                LinearProgressIndicator(
                    progress = { (job.progress.bytesDone.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun UbuntuDisconnectedState(
    state: BrowserUiState,
    termuxInstalled: Boolean,
    onStartUbuntu: () -> Unit,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (state.connectionState == ConnectionState.CONNECTING || state.isStartingUbuntu) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = if (state.isStartingUbuntu) "Starting Ubuntu bridge in background…" else "Connecting to Ubuntu bridge…",
                        style = MaterialTheme.typography.titleSmall,
                    )
                } else {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(40.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = if (state.connectionState == ConnectionState.UNCONFIGURED) {
                            "Ubuntu Bridge Setup Required"
                        } else {
                            "Ubuntu Bridge Offline"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (!state.connectionError.isNullOrBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = state.connectionError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.connectionState == ConnectionState.ERROR && termuxInstalled) {
                            Button(onClick = onStartUbuntu) {
                                Text("Start Ubuntu")
                            }
                        }
                        OutlinedButton(onClick = onRetry) {
                            Text("Retry")
                        }
                        OutlinedButton(onClick = onOpenSettings) {
                            Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Settings")
                        }
                    }
                }
            }
        }
    }
}
