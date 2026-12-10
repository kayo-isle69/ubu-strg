package com.ubuntufiles.app.ui.browser

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ubuntufiles.app.data.FileEntry
import com.ubuntufiles.app.data.TermuxBridgeLauncher
import com.ubuntufiles.app.data.TermuxLaunchResult
import com.ubuntufiles.app.ui.components.ConflictPolicyDialog
import com.ubuntufiles.app.ui.components.DeleteConfirmDialog
import com.ubuntufiles.app.ui.components.Formatters
import com.ubuntufiles.app.ui.components.PropertiesDialog
import com.ubuntufiles.app.ui.components.SortOptionsDialog
import com.ubuntufiles.app.ui.components.TextInputDialog
import com.ubuntufiles.app.ui.components.fileIconFor
import kotlinx.coroutines.launch

private val QuickLocations = listOf(
    "/" to "Root (/)",
    "/root" to "/root",
    "/home" to "/home",
    "/etc" to "/etc",
    "/var" to "/var",
    "/usr" to "/usr",
    "/opt" to "/opt",
    "/tmp" to "/tmp",
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BrowserScreen(
    viewModel: BrowserViewModel,
    onOpenFile: (String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    var showCreateFolder by remember { mutableStateOf(false) }
    var showCreateFile by remember { mutableStateOf(false) }
    var showSortDialog by remember { mutableStateOf(false) }
    var showPasteConflictDialog by remember { mutableStateOf(false) }
    var showFabMenu by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<FileEntry?>(null) }
    var deleteTargets by remember { mutableStateOf<List<String>?>(null) }
    var pendingDownloadEntry by remember { mutableStateOf<FileEntry?>(null) }

    val uploadLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.uploadFromAndroid(context.contentResolver, uri)
        }
    }

    val downloadLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri: Uri? ->
        val entry = pendingDownloadEntry
        pendingDownloadEntry = null
        if (uri != null && entry != null) {
            viewModel.downloadToAndroid(context.contentResolver, entry, uri)
        }
    }

    val termuxInstalled = remember(context) { TermuxBridgeLauncher.isTermuxInstalled(context) }

    val triggerStartUbuntu: () -> Unit = {
        when (
            val result = TermuxBridgeLauncher.launchBridgeInBackground(
                context = context,
                distro = state.settings.termuxDistro,
                bridgeDir = state.settings.termuxBridgeDir,
                port = state.settings.port,
            )
        ) {
            TermuxLaunchResult.Launched -> viewModel.onUbuntuLaunchTriggered()
            TermuxLaunchResult.TermuxNotInstalled ->
                viewModel.onUbuntuLaunchError("Termux is not installed on this device.")
            TermuxLaunchResult.PermissionRequired ->
                viewModel.onUbuntuLaunchError("Grant Termux 'Run commands' permission and try again.")
            is TermuxLaunchResult.Failed ->
                viewModel.onUbuntuLaunchError(result.reason)
        }
    }

    val termuxPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            triggerStartUbuntu()
        } else {
            viewModel.onUbuntuLaunchError(
                "Permission denied. Enable 'Run commands in Termux environment' in Android App Info to auto-start Ubuntu."
            )
        }
    }

    val requestAndStartUbuntu: () -> Unit = {
        if (!termuxInstalled) {
            viewModel.onUbuntuLaunchError("Termux is not installed on this device.")
        } else if (TermuxBridgeLauncher.hasRunCommandPermission(context)) {
            triggerStartUbuntu()
        } else {
            termuxPermissionLauncher.launch(TermuxBridgeLauncher.PERMISSION_RUN_COMMAND)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    BackHandler(enabled = state.isSelectionMode || state.isSearchMode || state.currentPath != "/") {
        when {
            state.isSelectionMode -> viewModel.clearSelection()
            state.isSearchMode -> viewModel.setSearchMode(false)
            else -> viewModel.navigateUp()
        }
    }

    val drawerContent: @Composable () -> Unit = {
        DrawerBody(
            state = state,
            onNavigate = { path ->
                viewModel.navigateTo(path)
                scope.launch { drawerState.close() }
            },
            onOpenSettings = {
                scope.launch { drawerState.close() }
                onOpenSettings()
            },
            onReconnect = { viewModel.connectAndRefresh() },
        )
    }

    val scaffoldContent: @Composable (showMenuButton: Boolean) -> Unit = { showMenuButton ->
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                if (state.isSelectionMode) {
                    TopAppBar(
                        title = { Text("${state.selectedPaths.size} selected") },
                        navigationIcon = {
                            IconButton(onClick = { viewModel.clearSelection() }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear selection")
                            }
                        },
                        actions = {
                            IconButton(onClick = { viewModel.selectAll() }) {
                                Icon(Icons.Default.SelectAll, contentDescription = "Select all")
                            }
                            IconButton(onClick = {
                                viewModel.setClipboard(ClipboardMode.COPY, state.selectedPaths.toList())
                            }) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy")
                            }
                            IconButton(onClick = {
                                viewModel.setClipboard(ClipboardMode.CUT, state.selectedPaths.toList())
                            }) {
                                Icon(Icons.Default.ContentCut, contentDescription = "Cut")
                            }
                            if (state.selectedPaths.size == 1) {
                                val single = state.entries.firstOrNull { it.path in state.selectedPaths }
                                if (single != null) {
                                    IconButton(onClick = { renameTarget = single }) {
                                        Icon(Icons.Default.DriveFileRenameOutline, contentDescription = "Rename")
                                    }
                                }
                            }
                            IconButton(onClick = { deleteTargets = state.selectedPaths.toList() }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete")
                            }
                        },
                    )
                } else {
                    TopAppBar(
                        title = {
                            Column {
                                Text("Ubuntu Files", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val sub = when (state.connectionState) {
                                    ConnectionState.CONNECTED -> state.serverInfo?.os ?: "Connected"
                                    ConnectionState.CONNECTING -> "Connecting…"
                                    ConnectionState.UNCONFIGURED -> "Setup required"
                                    ConnectionState.ERROR -> "Disconnected"
                                }
                                Text(
                                    text = sub,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (state.connectionState == ConnectionState.CONNECTED) {
                                        MaterialTheme.colorScheme.tertiary
                                    } else {
                                        MaterialTheme.colorScheme.error
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        },
                        navigationIcon = {
                            if (showMenuButton) {
                                IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                    Icon(Icons.Default.Menu, contentDescription = "Menu")
                                }
                            }
                        },
                        actions = {
                            IconButton(onClick = { viewModel.setSearchMode(!state.isSearchMode) }) {
                                Icon(Icons.Default.Search, contentDescription = "Search")
                            }
                            IconButton(onClick = { viewModel.toggleHidden() }) {
                                Icon(
                                    if (state.settings.showHidden) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                    contentDescription = "Toggle hidden files",
                                )
                            }
                            IconButton(onClick = { showSortDialog = true }) {
                                Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = "Sort")
                            }
                            IconButton(onClick = { viewModel.refresh() }) {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                            }
                        },
                    )
                }
            },
            floatingActionButton = {
                if (state.connectionState == ConnectionState.CONNECTED && !state.isSelectionMode) {
                    Box {
                        FloatingActionButton(onClick = { showFabMenu = true }) {
                            Icon(Icons.Default.Add, contentDescription = "New / Upload")
                        }
                        DropdownMenu(expanded = showFabMenu, onDismissRequest = { showFabMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("New folder") },
                                leadingIcon = { Icon(Icons.Default.CreateNewFolder, null) },
                                onClick = {
                                    showFabMenu = false
                                    showCreateFolder = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("New file") },
                                leadingIcon = { Icon(Icons.Default.NoteAdd, null) },
                                onClick = {
                                    showFabMenu = false
                                    showCreateFile = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Upload from Android") },
                                leadingIcon = { Icon(Icons.Default.UploadFile, null) },
                                onClick = {
                                    showFabMenu = false
                                    uploadLauncher.launch(arrayOf("*/*"))
                                },
                            )
                        }
                    }
                }
            },
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                if (state.isStartingUbuntu) {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator()
                            Text(
                                "Starting Ubuntu bridge in background…",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                "Waiting for Termux (${state.settings.termuxDistro}) on port ${state.settings.port}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    return@Column
                }

                if (state.connectionState == ConnectionState.UNCONFIGURED ||
                    state.connectionState == ConnectionState.ERROR
                ) {
                    DisconnectedCard(
                        title = if (state.connectionState == ConnectionState.UNCONFIGURED) {
                            "Connect to Ubuntu Files Bridge"
                        } else {
                            "Bridge Disconnected"
                        },
                        message = state.connectionError ?: "Unable to connect to the local bridge.",
                        canStartUbuntu = state.connectionState == ConnectionState.ERROR && termuxInstalled,
                        onStartUbuntu = requestAndStartUbuntu,
                        onRetry = { viewModel.connectAndRefresh() },
                        onOpenSettings = onOpenSettings,
                    )
                    return@Column
                }

                // Breadcrumbs
                BreadcrumbBar(
                    path = state.currentPath,
                    onNavigate = { viewModel.navigateTo(it) },
                )

                // Search bar (recursive search)
                if (state.isSearchMode) {
                    SearchBarRow(
                        query = state.searchQuery,
                        isSearching = state.isSearching,
                        onQueryChange = { viewModel.runSearch(it) },
                        onClose = { viewModel.setSearchMode(false) },
                    )
                }

                // Clipboard bar
                state.clipboard?.let { clip ->
                    Surface(
                        tonalElevation = 3.dp,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = "${if (clip.mode == ClipboardMode.COPY) "Copy" else "Move"} ${clip.paths.size} item(s) here",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { showPasteConflictDialog = true }) {
                                Icon(Icons.Default.ContentPaste, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Paste")
                            }
                            IconButton(onClick = { viewModel.clearClipboard() }) {
                                Icon(Icons.Default.Close, contentDescription = "Cancel clipboard")
                            }
                        }
                    }
                }

                // Transfer / active background jobs progress
                state.transferProgress?.let { tp ->
                    Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            Text(
                                "${tp.label} (${Formatters.formatBytes(tp.bytesDone)}" +
                                    if (tp.bytesTotal > 0) " / ${Formatters.formatBytes(tp.bytesTotal)})" else ")",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Spacer(Modifier.height(4.dp))
                            if (tp.bytesTotal > 0) {
                                LinearProgressIndicator(
                                    progress = { (tp.bytesDone.toFloat() / tp.bytesTotal.toFloat()).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }

                state.activeJobs.forEach { job ->
                    Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "${job.kind.uppercase()}: ${job.progress.itemsDone}/${job.progress.itemsTotal} items",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                )
                                job.progress.current?.let {
                                    Text(it, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            TextButton(onClick = { viewModel.cancelJob(job.id) }) { Text("Cancel") }
                        }
                    }
                }

                // Main content
                val displayed = if (state.isSearchMode) state.searchResults else state.entries
                when {
                    state.isLoading && displayed.isEmpty() -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }

                    state.listError != null -> {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(Icons.Default.Warning, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(40.dp))
                                Spacer(Modifier.height(8.dp))
                                Text(state.listError!!, style = MaterialTheme.typography.bodyMedium)
                                Spacer(Modifier.height(12.dp))
                                Button(onClick = { viewModel.refresh() }) { Text("Retry") }
                            }
                        }
                    }

                    displayed.isEmpty() -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = if (state.isSearchMode) "No matching files found" else "This folder is empty",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    else -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 84.dp),
                        ) {
                            if (!state.isSearchMode && state.currentPath != "/") {
                                item(key = "__parent__") {
                                    ListItem(
                                        headlineContent = { Text("..") },
                                        supportingContent = { Text("Parent directory") },
                                        leadingContent = {
                                            Icon(Icons.AutoMirrored.Filled.ArrowBack, null)
                                        },
                                        modifier = Modifier.combinedClickable(
                                            onClick = { viewModel.navigateUp() },
                                        ),
                                    )
                                    HorizontalDivider()
                                }
                            }

                            items(displayed, key = { it.path }) { entry ->
                                val selected = entry.path in state.selectedPaths
                                FileEntryRow(
                                    entry = entry,
                                    selected = selected,
                                    showFullPath = state.isSearchMode,
                                    onClick = {
                                        if (state.isSelectionMode) {
                                            viewModel.toggleSelection(entry.path)
                                        } else if (entry.isDirectory) {
                                            viewModel.navigateTo(entry.path)
                                        } else if (entry.isRegularFile) {
                                            onOpenFile(entry.path)
                                        } else {
                                            viewModel.showProperties(entry)
                                        }
                                    },
                                    onLongClick = { viewModel.toggleSelection(entry.path) },
                                    onRename = { renameTarget = entry },
                                    onCopy = { viewModel.setClipboard(ClipboardMode.COPY, listOf(entry.path)) },
                                    onCut = { viewModel.setClipboard(ClipboardMode.CUT, listOf(entry.path)) },
                                    onDownload = {
                                        pendingDownloadEntry = entry
                                        downloadLauncher.launch(entry.name)
                                    },
                                    onProperties = { viewModel.showProperties(entry) },
                                    onDelete = { deleteTargets = listOf(entry.path) },
                                )
                                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                            }

                            if (!state.isSearchMode && state.hasMore) {
                                item(key = "__load_more__") {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (state.isLoadingMore) {
                                            CircularProgressIndicator(Modifier.size(24.dp))
                                        } else {
                                            OutlinedButton(onClick = { viewModel.loadMore() }) {
                                                Text("Load more (${state.entries.size} / ${state.totalEntries})")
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

    // Responsive navigation drawer: permanent on wide tablets, modal on phones.
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= 840.dp) {
            PermanentNavigationDrawer(
                drawerContent = {
                    PermanentDrawerSheet(Modifier.width(280.dp)) { drawerContent() }
                },
            ) {
                scaffoldContent(false)
            }
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ModalDrawerSheet(Modifier.width(300.dp)) { drawerContent() }
                },
            ) {
                scaffoldContent(true)
            }
        }
    }

    // ---- Dialogs ----

    if (showCreateFolder) {
        TextInputDialog(
            title = "New folder",
            label = "Folder name",
            confirmLabel = "Create",
            onDismiss = { showCreateFolder = false },
            onConfirm = { name ->
                showCreateFolder = false
                viewModel.createDirectory(name)
            },
        )
    }

    if (showCreateFile) {
        TextInputDialog(
            title = "New file",
            label = "File name",
            confirmLabel = "Create",
            onDismiss = { showCreateFile = false },
            onConfirm = { name ->
                showCreateFile = false
                viewModel.createFile(name)
            },
        )
    }

    renameTarget?.let { entry ->
        TextInputDialog(
            title = "Rename",
            label = "New name",
            initialValue = entry.name,
            confirmLabel = "Rename",
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                renameTarget = null
                viewModel.renameEntry(entry.path, newName)
            },
        )
    }

    deleteTargets?.let { paths ->
        DeleteConfirmDialog(
            paths = paths,
            onDismiss = { deleteTargets = null },
            onConfirm = {
                deleteTargets = null
                viewModel.deletePaths(paths)
            },
        )
    }

    if (showSortDialog) {
        SortOptionsDialog(
            currentField = state.settings.sortField,
            currentOrder = state.settings.sortOrder,
            dirsFirst = state.settings.dirsFirst,
            onDismiss = { showSortDialog = false },
            onApply = { field, order, dirsFirst ->
                showSortDialog = false
                viewModel.updateSort(field, order, dirsFirst)
            },
        )
    }

    if (showPasteConflictDialog) {
        ConflictPolicyDialog(
            title = "Paste items",
            onDismiss = { showPasteConflictDialog = false },
            onSelect = { policy ->
                showPasteConflictDialog = false
                viewModel.pasteClipboard(policy)
            },
        )
    }

    state.propertiesEntry?.let { entry ->
        PropertiesDialog(
            entry = entry,
            dirSize = state.propertiesDirSize,
            dirSizeLoading = state.propertiesDirSizeLoading,
            onDismiss = { viewModel.dismissProperties() },
        )
    }

    if (state.shouldPromptStartUbuntu && termuxInstalled) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissStartUbuntuPrompt() },
            title = { Text("Start Ubuntu in background?") },
            text = {
                Text(
                    "The Ubuntu Files bridge isn't running right now. " +
                        "Would you like to fire up Ubuntu (${state.settings.termuxDistro}) in Termux in the background automatically?"
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.dismissStartUbuntuPrompt()
                    requestAndStartUbuntu()
                }) {
                    Text("Yes, Start Ubuntu")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissStartUbuntuPrompt() }) {
                    Text("Not now")
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileEntryRow(
    entry: FileEntry,
    selected: Boolean,
    showFullPath: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onRename: () -> Unit,
    onCopy: () -> Unit,
    onCut: () -> Unit,
    onDownload: () -> Unit,
    onProperties: () -> Unit,
    onDelete: () -> Unit,
) {
    val (icon, tint) = fileIconFor(entry)
    var menuExpanded by remember { mutableStateOf(false) }

    ListItem(
        colors = if (selected) {
            ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f))
        } else {
            ListItemDefaults.colors()
        },
        leadingContent = {
            if (selected) {
                Icon(Icons.Default.CheckCircle, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary)
            } else {
                Icon(icon, contentDescription = entry.type, tint = tint)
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
                if (showFullPath) {
                    append(entry.path)
                    append(" • ")
                }
                if (!entry.isDirectory) {
                    append(Formatters.formatBytes(entry.size))
                    append(" • ")
                }
                append(Formatters.formatTimestamp(entry.mtime))
                if (entry.permissions.isNotEmpty()) {
                    append(" • ")
                    append(entry.permissions)
                }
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
                    Icon(Icons.Default.MoreVert, contentDescription = "Actions")
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, null) },
                        onClick = { menuExpanded = false; onRename() },
                    )
                    DropdownMenuItem(
                        text = { Text("Copy") },
                        leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                        onClick = { menuExpanded = false; onCopy() },
                    )
                    DropdownMenuItem(
                        text = { Text("Cut") },
                        leadingIcon = { Icon(Icons.Default.ContentCut, null) },
                        onClick = { menuExpanded = false; onCut() },
                    )
                    if (entry.isRegularFile) {
                        DropdownMenuItem(
                            text = { Text("Download to Android") },
                            leadingIcon = { Icon(Icons.Default.Download, null) },
                            onClick = { menuExpanded = false; onDownload() },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Properties") },
                        leadingIcon = { Icon(Icons.Default.Info, null) },
                        onClick = { menuExpanded = false; onProperties() },
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                        leadingIcon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
                        onClick = { menuExpanded = false; onDelete() },
                    )
                }
            }
        },
        modifier = Modifier.combinedClickable(
            onClick = onClick,
            onLongClick = onLongClick,
        ),
    )
}

@Composable
private fun BreadcrumbBar(
    path: String,
    onNavigate: (String) -> Unit,
) {
    val crumbs = remember(path) { Formatters.breadcrumbs(path) }
    val scroll = rememberScrollState()
    LaunchedEffect(path) {
        scroll.animateScrollTo(scroll.maxValue)
    }

    Surface(tonalElevation = 1.dp, modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .horizontalScroll(scroll)
                .padding(horizontal = 8.dp, vertical = 2.dp),
        ) {
            crumbs.forEachIndexed { index, (label, targetPath) ->
                if (index > 0) {
                    Icon(
                        Icons.Default.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(
                    onClick = { onNavigate(targetPath) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = label,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = if (index == crumbs.lastIndex) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchBarRow(
    query: String,
    isSearching: Boolean,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = { Text("Search recursively (e.g. *.conf)") },
            singleLine = true,
            modifier = Modifier.weight(1f),
            trailingIcon = {
                if (isSearching) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Default.Close, contentDescription = "Close search")
                    }
                }
            },
        )
    }
}

@Composable
private fun DrawerBody(
    state: BrowserUiState,
    onNavigate: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onReconnect: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .padding(12.dp),
    ) {
        Text(
            text = "Ubuntu Files",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
        Text(
            text = state.settings.baseUrl,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        Spacer(Modifier.height(12.dp))
        HorizontalDivider()
        Spacer(Modifier.height(8.dp))

        QuickLocations.forEach { (path, label) ->
            NavigationDrawerItem(
                label = { Text(label) },
                selected = state.currentPath == path,
                icon = { Icon(Icons.Default.Folder, null) },
                onClick = { onNavigate(path) },
                modifier = Modifier.padding(vertical = 1.dp),
            )
        }

        Spacer(Modifier.weight(1f))

        state.storageInfo?.let { st ->
            if (st.total > 0) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Storage, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Storage", style = MaterialTheme.typography.labelLarge)
                        }
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { (st.used.toFloat() / st.total.toFloat()).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "${Formatters.formatBytes(st.free)} free of ${Formatters.formatBytes(st.total)}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }

        HorizontalDivider()
        NavigationDrawerItem(
            label = { Text("Bridge & App Settings") },
            selected = false,
            icon = { Icon(Icons.Default.Settings, null) },
            onClick = onOpenSettings,
        )
        if (state.connectionState != ConnectionState.CONNECTED) {
            TextButton(onClick = onReconnect, modifier = Modifier.fillMaxWidth()) {
                Text("Reconnect")
            }
        }
    }
}

@Composable
private fun DisconnectedCard(
    title: String,
    message: String,
    canStartUbuntu: Boolean,
    onStartUbuntu: () -> Unit,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(message, style = MaterialTheme.typography.bodyMedium)
                if (canStartUbuntu) {
                    Button(
                        onClick = onStartUbuntu,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Start Ubuntu in Background")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = onRetry) { Text("Retry") }
                    OutlinedButton(onClick = onOpenSettings) { Text("Settings") }
                }
            }
        }
    }
}
