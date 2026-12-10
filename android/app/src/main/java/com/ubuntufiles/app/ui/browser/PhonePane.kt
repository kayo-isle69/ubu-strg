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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.ubuntufiles.app.data.phone.PhoneFileEntry
import com.ubuntufiles.app.data.phone.PhoneLocation
import com.ubuntufiles.app.ui.components.Formatters
import com.ubuntufiles.app.ui.components.fileIconForPhone

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhonePane(
    state: PhoneBrowserUiState,
    compactHeader: Boolean,
    ubuntuConnected: Boolean,
    onRequestSafFolder: () -> Unit,
    onRequestSharedStorage: () -> Unit,
    onSelectRoot: (PhoneLocation) -> Unit,
    onNavigateBreadcrumb: (PhoneLocation) -> Unit,
    onNavigateUp: () -> Unit,
    onEnterDir: (PhoneFileEntry) -> Unit,
    onToggleSelect: (String) -> Unit,
    onCopyEntries: (List<PhoneFileEntry>) -> Unit,
    onCutEntries: (List<PhoneFileEntry>) -> Unit,
    onSendToUbuntu: (List<PhoneFileEntry>, move: Boolean) -> Unit,
    onRename: (PhoneFileEntry) -> Unit,
    onDelete: (List<PhoneFileEntry>) -> Unit,
    onCreateFolder: () -> Unit,
    onRefresh: () -> Unit,
    onSearchChange: (String) -> Unit,
    onCloseSearch: () -> Unit,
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
                        Icons.Default.PhoneAndroid,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Phone Storage",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (state.isSelectionMode) {
                        Text(
                            text = "${state.selectedIds.size} sel",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    IconButton(onClick = onRequestSafFolder, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.FolderOpen, contentDescription = "Add SAF folder", modifier = Modifier.size(18.dp))
                    }
                    if (state.currentLocation != null) {
                        IconButton(onClick = onCreateFolder, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Default.CreateNewFolder, contentDescription = "New folder", modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = onRefresh, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
            HorizontalDivider()
        }

        if (!state.hasAnyAccess) {
            PhonePermissionOnboarding(
                needsManageAllFiles = state.needsManageAllFilesSettings,
                onRequestSafFolder = onRequestSafFolder,
                onRequestSharedStorage = onRequestSharedStorage,
            )
            return@Column
        }

        // Quick root selector chips (Internal Storage, Download, Documents, Pictures, Movies, SAF folders)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            state.roots.forEach { root ->
                val active = state.currentLocation?.id == root.location.id
                FilterChip(
                    selected = active,
                    onClick = { onSelectRoot(root.location) },
                    label = { Text(root.label, maxLines = 1) },
                )
            }
            AssistChip(
                onClick = onRequestSafFolder,
                leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text("Add Folder (SAF)") },
            )
            if (!state.hasDirectAccess) {
                AssistChip(
                    onClick = onRequestSharedStorage,
                    leadingIcon = { Icon(Icons.Default.Security, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Shared Storage") },
                )
            }
        }

        // Breadcrumbs
        if (state.breadcrumbs.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.breadcrumbs.size > 1) {
                    IconButton(onClick = onNavigateUp, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Up", modifier = Modifier.size(18.dp))
                    }
                }
                state.breadcrumbs.forEachIndexed { idx, crumb ->
                    if (idx > 0) {
                        Icon(
                            Icons.Default.ChevronRight,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(
                        onClick = { onNavigateBreadcrumb(crumb) },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    ) {
                        Text(
                            text = crumb.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (idx == state.breadcrumbs.lastIndex) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1,
                        )
                    }
                }
            }
            HorizontalDivider()
        }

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
                    placeholder = { Text("Search Phone Storage…") },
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
            state.error != null -> {
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = state.error,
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
                            text = if (state.isSearchMode) "No matching files" else "Empty folder",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 72.dp),
                    ) {
                        items(itemsToShow, key = { it.id }) { entry ->
                            PhoneEntryRow(
                                entry = entry,
                                selected = entry.id in state.selectedIds,
                                showPath = state.isSearchMode,
                                ubuntuConnected = ubuntuConnected,
                                onClick = {
                                    if (state.isSelectionMode) {
                                        onToggleSelect(entry.id)
                                    } else if (entry.isDirectory) {
                                        onEnterDir(entry)
                                    } else {
                                        onToggleSelect(entry.id)
                                    }
                                },
                                onLongClick = { onToggleSelect(entry.id) },
                                onCopy = { onCopyEntries(listOf(entry)) },
                                onCut = { onCutEntries(listOf(entry)) },
                                onSendToUbuntu = { onSendToUbuntu(listOf(entry), false) },
                                onMoveToUbuntu = { onSendToUbuntu(listOf(entry), true) },
                                onRename = { onRename(entry) },
                                onDelete = { onDelete(listOf(entry)) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PhoneEntryRow(
    entry: PhoneFileEntry,
    selected: Boolean,
    showPath: Boolean,
    ubuntuConnected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCopy: () -> Unit,
    onCut: () -> Unit,
    onSendToUbuntu: () -> Unit,
    onMoveToUbuntu: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val (icon, tint) = fileIconForPhone(entry.isDirectory, entry.extension)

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
                    append(entry.displayPath)
                    append(" • ")
                }
                if (!entry.isDirectory) {
                    append(Formatters.formatBytes(entry.size))
                    append(" • ")
                }
                append(Formatters.formatTimestamp(entry.lastModifiedEpochSeconds))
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
                    if (ubuntuConnected) {
                        DropdownMenuItem(
                            text = { Text("Copy to Ubuntu") },
                            leadingIcon = { Icon(Icons.Default.Upload, contentDescription = null) },
                            onClick = { menuExpanded = false; onSendToUbuntu() },
                        )
                        DropdownMenuItem(
                            text = { Text("Move to Ubuntu") },
                            leadingIcon = { Icon(Icons.Default.DriveFileMove, contentDescription = null) },
                            onClick = { menuExpanded = false; onMoveToUbuntu() },
                        )
                        HorizontalDivider()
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
private fun PhonePermissionOnboarding(
    needsManageAllFiles: Boolean,
    onRequestSafFolder: () -> Unit,
    onRequestSharedStorage: () -> Unit,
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
                Icon(
                    Icons.Default.PhoneAndroid,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(44.dp),
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Access Phone Storage",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Grant access to your Android shared folders (Download, Documents, Pictures, Movies, or Internal Storage) using Android Storage Access Framework (SAF) or shared storage permission.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Android scoped storage restrictions are respected: private app directories (Android/data, Android/obb) and protected system folders are never accessed.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = onRequestSafFolder,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Grant Folder via SAF (Recommended)")
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onRequestSharedStorage,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.Security, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (needsManageAllFiles) {
                            "Grant All Shared Storage Access"
                        } else {
                            "Grant Shared Storage Permission"
                        }
                    )
                }
            }
        }
    }
}
