package com.ubuntufiles.app.ui.browser

import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VerticalSplit
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ubuntufiles.app.data.FileEntry
import com.ubuntufiles.app.data.TermuxBridgeLauncher
import com.ubuntufiles.app.data.TermuxLaunchResult
import com.ubuntufiles.app.data.phone.PhoneFileEntry
import com.ubuntufiles.app.data.phone.PhoneLocation
import com.ubuntufiles.app.data.phone.PhoneStorageRepository
import com.ubuntufiles.app.data.phone.StorageOrigin
import com.ubuntufiles.app.data.transfer.TransferManager
import com.ubuntufiles.app.data.transfer.TransferOperation
import com.ubuntufiles.app.ui.components.ConflictPolicyDialog
import com.ubuntufiles.app.ui.components.DeleteConfirmDialog
import com.ubuntufiles.app.ui.components.Formatters
import com.ubuntufiles.app.ui.components.PropertiesDialog
import com.ubuntufiles.app.ui.components.SortOptionsDialog
import com.ubuntufiles.app.ui.components.TextInputDialog
import com.ubuntufiles.app.ui.transfers.ActiveTransfersBanner
import com.ubuntufiles.app.ui.transfers.TransferConflictDialog
import kotlinx.coroutines.launch

enum class BrowserLayoutMode(val label: String) {
    PHONE("Phone"),
    UBUNTU("Ubuntu"),
    DUAL_PANE("Dual"),
}

sealed class UnifiedClipboard {
    abstract val mode: ClipboardMode
    abstract val count: Int
    abstract val origin: StorageOrigin

    data class FromUbuntu(
        override val mode: ClipboardMode,
        val entries: List<FileEntry>,
    ) : UnifiedClipboard() {
        override val count: Int get() = entries.size
        override val origin: StorageOrigin get() = StorageOrigin.UBUNTU
    }

    data class FromPhone(
        override val mode: ClipboardMode,
        val entries: List<PhoneFileEntry>,
    ) : UnifiedClipboard() {
        override val count: Int get() = entries.size
        override val origin: StorageOrigin get() = StorageOrigin.PHONE
    }
}

private val UbuntuQuickLocations = listOf(
    "/" to "Root (/)",
    "/root" to "/root",
    "/home" to "/home",
    "/etc" to "/etc",
    "/var" to "/var",
    "/usr" to "/usr",
    "/opt" to "/opt",
    "/tmp" to "/tmp",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DualStorageScreen(
    ubuntuViewModel: BrowserViewModel,
    phoneViewModel: PhoneBrowserViewModel,
    phoneRepo: PhoneStorageRepository,
    transferManager: TransferManager,
    onOpenUbuntuFile: (String) -> Unit,
    onOpenTransfers: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val ubuntuState by ubuntuViewModel.uiState.collectAsState()
    val phoneState by phoneViewModel.uiState.collectAsState()
    val transferTasks by transferManager.tasks.collectAsState()
    val activeConflict by transferManager.activeConflict.collectAsState()

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    var layoutMode by remember { mutableStateOf(BrowserLayoutMode.DUAL_PANE) }
    var activePaneForCreate by remember { mutableStateOf(StorageOrigin.UBUNTU) }
    var unifiedClipboard by remember { mutableStateOf<UnifiedClipboard?>(null) }

    var showCreateFolder by remember { mutableStateOf(false) }
    var showCreateFile by remember { mutableStateOf(false) }
    var showSortDialog by remember { mutableStateOf(false) }
    var showFabMenu by remember { mutableStateOf(false) }
    var showUbuntuPasteConflict by remember { mutableStateOf(false) }

    var renameUbuntuTarget by remember { mutableStateOf<FileEntry?>(null) }
    var renamePhoneTarget by remember { mutableStateOf<PhoneFileEntry?>(null) }
    var deleteUbuntuTargets by remember { mutableStateOf<List<String>?>(null) }
    var deletePhoneTargets by remember { mutableStateOf<List<PhoneFileEntry>?>(null) }
    var pendingSafDownloadEntry by remember { mutableStateOf<FileEntry?>(null) }
    var autoStartAttempted by remember { mutableStateOf(false) }

    val termuxInstalled = remember(context) { TermuxBridgeLauncher.isTermuxInstalled(context) }

    // SAF folder picker for Phone Storage
    val safTreeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            phoneViewModel.onSafTreeGranted(uri)
        }
    }

    // Legacy runtime storage permission (Android 8–10)
    val legacyStoragePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        phoneViewModel.refreshAccessAndRoots()
    }

    // Android 11+ All Files Access settings launcher
    val manageAllFilesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        phoneViewModel.refreshAccessAndRoots()
    }

    val requestSharedStoragePermission: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                manageAllFilesLauncher.launch(phoneRepo.createAllFilesAccessIntent())
            }.onFailure {
                scope.launch { snackbarHostState.showSnackbar("Could not open Android storage settings") }
            }
        } else {
            legacyStoragePermLauncher.launch(
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                )
            )
        }
    }

    // Single-file SAF upload / Save-as download (preserved from original workflow)
    val singleUploadLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            ubuntuViewModel.uploadFromAndroid(context.contentResolver, uri)
        }
    }

    val safDownloadLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri: Uri? ->
        val entry = pendingSafDownloadEntry
        pendingSafDownloadEntry = null
        if (uri != null && entry != null) {
            ubuntuViewModel.downloadToAndroid(context.contentResolver, entry, uri)
        }
    }

    // Termux background bridge launcher
    val triggerStartUbuntu: () -> Unit = {
        when (
            val result = TermuxBridgeLauncher.launchBridgeInBackground(
                context = context,
                distro = ubuntuState.settings.termuxDistro,
                bridgeDir = ubuntuState.settings.termuxBridgeDir,
                port = ubuntuState.settings.port,
            )
        ) {
            TermuxLaunchResult.Launched -> ubuntuViewModel.onUbuntuLaunchTriggered()
            TermuxLaunchResult.TermuxNotInstalled ->
                ubuntuViewModel.onUbuntuLaunchError("Termux is not installed on this device.")
            TermuxLaunchResult.PermissionRequired ->
                ubuntuViewModel.onUbuntuLaunchError("Grant Termux 'Run commands' permission to auto-start Ubuntu.")
            is TermuxLaunchResult.Failed ->
                ubuntuViewModel.onUbuntuLaunchError(result.reason)
        }
    }

    val termuxPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            triggerStartUbuntu()
        } else {
            ubuntuViewModel.onUbuntuLaunchError(
                "Permission denied. Enable 'Run commands in Termux environment' in App Info to auto-start Ubuntu."
            )
        }
    }

    val requestAndStartUbuntu: () -> Unit = {
        if (!termuxInstalled) {
            ubuntuViewModel.onUbuntuLaunchError("Termux is not installed on this device.")
        } else if (TermuxBridgeLauncher.hasRunCommandPermission(context)) {
            triggerStartUbuntu()
        } else {
            termuxPermissionLauncher.launch(TermuxBridgeLauncher.PERMISSION_RUN_COMMAND)
        }
    }

    // Automatically start the background bridge without opening Termux if permission is already granted.
    LaunchedEffect(ubuntuState.shouldPromptStartUbuntu, termuxInstalled) {
        if (ubuntuState.shouldPromptStartUbuntu &&
            !autoStartAttempted &&
            termuxInstalled &&
            TermuxBridgeLauncher.hasRunCommandPermission(context)
        ) {
            autoStartAttempted = true
            triggerStartUbuntu()
        }
    }

    // Collect snackbar messages from all 3 sources
    LaunchedEffect(Unit) {
        launch { ubuntuViewModel.messages.collect { snackbarHostState.showSnackbar(it) } }
        launch { phoneViewModel.messages.collect { snackbarHostState.showSnackbar(it) } }
        launch { transferManager.events.collect { snackbarHostState.showSnackbar(it) } }
    }

    val activeTransfers = remember(transferTasks) { transferTasks.filter { it.isActive } }
    val ubuntuConnected = ubuntuState.connectionState == ConnectionState.CONNECTED
    val phoneReady = phoneState.currentLocation != null

    // Cross-storage transfer helpers
    val transferPhoneToUbuntu: (List<PhoneFileEntry>, Boolean) -> Unit = { entries, move ->
        if (!ubuntuConnected) {
            scope.launch { snackbarHostState.showSnackbar("Connect to Ubuntu Storage first.") }
        } else if (entries.isNotEmpty()) {
            transferManager.enqueuePhoneToUbuntu(
                sources = entries,
                destUbuntuDir = ubuntuState.currentPath,
                operation = if (move) TransferOperation.MOVE else TransferOperation.COPY,
            )
            phoneViewModel.clearSelection()
            scope.launch {
                snackbarHostState.showSnackbar(
                    "${if (move) "Moving" else "Copying"} ${entries.size} item(s) to Ubuntu:${ubuntuState.currentPath}"
                )
            }
        }
    }

    val transferUbuntuToPhone: (List<FileEntry>, Boolean) -> Unit = { entries, move ->
        val dest = phoneState.currentLocation
        if (dest == null) {
            scope.launch { snackbarHostState.showSnackbar("Grant Phone Storage folder access first.") }
        } else if (entries.isNotEmpty()) {
            transferManager.enqueueUbuntuToPhone(
                sources = entries,
                destPhoneDir = dest,
                operation = if (move) TransferOperation.MOVE else TransferOperation.COPY,
            )
            ubuntuViewModel.clearSelection()
            scope.launch {
                snackbarHostState.showSnackbar(
                    "${if (move) "Moving" else "Copying"} ${entries.size} item(s) to ${dest.displayPath}"
                )
            }
        }
    }

    val pasteIntoPhone: () -> Unit = {
        val clip = unifiedClipboard
        val dest = phoneState.currentLocation
        if (clip != null && dest != null) {
            val op = if (clip.mode == ClipboardMode.CUT) TransferOperation.MOVE else TransferOperation.COPY
            when (clip) {
                is UnifiedClipboard.FromUbuntu -> {
                    transferManager.enqueueUbuntuToPhone(clip.entries, dest, op)
                    unifiedClipboard = null
                }
                is UnifiedClipboard.FromPhone -> {
                    transferManager.enqueuePhoneToPhone(clip.entries, dest, op)
                    unifiedClipboard = null
                }
            }
        } else if (dest == null) {
            scope.launch { snackbarHostState.showSnackbar("Open a Phone Storage folder first.") }
        }
    }

    val pasteIntoUbuntu: () -> Unit = {
        val clip = unifiedClipboard
        if (clip != null) {
            if (!ubuntuConnected) {
                scope.launch { snackbarHostState.showSnackbar("Connect to Ubuntu Storage first.") }
            } else {
                when (clip) {
                    is UnifiedClipboard.FromPhone -> {
                        val op = if (clip.mode == ClipboardMode.CUT) TransferOperation.MOVE else TransferOperation.COPY
                        transferManager.enqueuePhoneToUbuntu(clip.entries, ubuntuState.currentPath, op)
                        unifiedClipboard = null
                    }
                    is UnifiedClipboard.FromUbuntu -> {
                        // Use bridge's fast native same-storage copy/move job with conflict policy dialog
                        ubuntuViewModel.setClipboard(clip.mode, clip.entries.map { it.path })
                        showUbuntuPasteConflict = true
                        unifiedClipboard = null
                    }
                }
            }
        }
    }

    val anySelection = phoneState.isSelectionMode || ubuntuState.isSelectionMode

    BackHandler(
        enabled = anySelection ||
            phoneState.isSearchMode ||
            ubuntuState.isSearchMode ||
            (layoutMode == BrowserLayoutMode.PHONE && phoneState.breadcrumbs.size > 1) ||
            (layoutMode == BrowserLayoutMode.UBUNTU && ubuntuState.currentPath != "/")
    ) {
        when {
            phoneState.isSelectionMode -> phoneViewModel.clearSelection()
            ubuntuState.isSelectionMode -> ubuntuViewModel.clearSelection()
            phoneState.isSearchMode -> phoneViewModel.setSearchMode(false)
            ubuntuState.isSearchMode -> ubuntuViewModel.setSearchMode(false)
            layoutMode == BrowserLayoutMode.PHONE -> phoneViewModel.navigateUp()
            layoutMode == BrowserLayoutMode.UBUNTU -> ubuntuViewModel.navigateUp()
        }
    }

    val drawerContent: @Composable () -> Unit = {
        DualStorageDrawer(
            phoneState = phoneState,
            ubuntuState = ubuntuState,
            activeTransferCount = activeTransfers.size,
            onSelectPhoneRoot = { loc ->
                phoneViewModel.navigateTo(loc)
                if (layoutMode == BrowserLayoutMode.UBUNTU) layoutMode = BrowserLayoutMode.PHONE
                scope.launch { drawerState.close() }
            },
            onAddSafFolder = {
                scope.launch { drawerState.close() }
                safTreeLauncher.launch(null)
            },
            onSelectUbuntuPath = { path ->
                ubuntuViewModel.navigateTo(path)
                if (layoutMode == BrowserLayoutMode.PHONE) layoutMode = BrowserLayoutMode.UBUNTU
                scope.launch { drawerState.close() }
            },
            onReconnectUbuntu = { ubuntuViewModel.connectAndRefresh() },
            onOpenTransfers = {
                scope.launch { drawerState.close() }
                onOpenTransfers()
            },
            onOpenSettings = {
                scope.launch { drawerState.close() }
                onOpenSettings()
            },
        )
    }

    val scaffoldContent: @Composable (showMenuButton: Boolean) -> Unit = { showMenuButton ->
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                if (anySelection) {
                    val selectingPhone = phoneState.isSelectionMode
                    val count = if (selectingPhone) phoneState.selectedIds.size else ubuntuState.selectedPaths.size
                    TopAppBar(
                        title = {
                            Text(
                                text = "$count selected (${if (selectingPhone) "Phone" else "Ubuntu"})",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = {
                                phoneViewModel.clearSelection()
                                ubuntuViewModel.clearSelection()
                            }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear selection")
                            }
                        },
                        actions = {
                            IconButton(onClick = {
                                if (selectingPhone) phoneViewModel.selectAll() else ubuntuViewModel.selectAll()
                            }) {
                                Icon(Icons.Default.SelectAll, contentDescription = "Select all")
                            }
                            if (selectingPhone && ubuntuConnected) {
                                IconButton(onClick = {
                                    transferPhoneToUbuntu(phoneViewModel.selectedEntries(), false)
                                }) {
                                    Icon(Icons.Default.Upload, contentDescription = "Copy to Ubuntu")
                                }
                            } else if (!selectingPhone && phoneReady) {
                                IconButton(onClick = {
                                    transferUbuntuToPhone(ubuntuViewModel.selectedEntries(), false)
                                }) {
                                    Icon(Icons.Default.Download, contentDescription = "Copy to Phone")
                                }
                            }
                            IconButton(onClick = {
                                if (selectingPhone) {
                                    val entries = phoneViewModel.selectedEntries()
                                    unifiedClipboard = UnifiedClipboard.FromPhone(ClipboardMode.COPY, entries)
                                    phoneViewModel.clearSelection()
                                } else {
                                    val entries = ubuntuViewModel.selectedEntries()
                                    unifiedClipboard = UnifiedClipboard.FromUbuntu(ClipboardMode.COPY, entries)
                                    ubuntuViewModel.clearSelection()
                                }
                            }) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy")
                            }
                            IconButton(onClick = {
                                if (selectingPhone) {
                                    val entries = phoneViewModel.selectedEntries()
                                    unifiedClipboard = UnifiedClipboard.FromPhone(ClipboardMode.CUT, entries)
                                    phoneViewModel.clearSelection()
                                } else {
                                    val entries = ubuntuViewModel.selectedEntries()
                                    unifiedClipboard = UnifiedClipboard.FromUbuntu(ClipboardMode.CUT, entries)
                                    ubuntuViewModel.clearSelection()
                                }
                            }) {
                                Icon(Icons.Default.ContentCut, contentDescription = "Cut")
                            }
                            IconButton(onClick = {
                                if (selectingPhone) {
                                    deletePhoneTargets = phoneViewModel.selectedEntries()
                                } else {
                                    deleteUbuntuTargets = ubuntuState.selectedPaths.toList()
                                }
                            }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete")
                            }
                        },
                    )
                } else {
                    TopAppBar(
                        title = {
                            Text("Ubuntu Files", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        navigationIcon = {
                            if (showMenuButton) {
                                IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                    Icon(Icons.Default.Menu, contentDescription = "Menu")
                                }
                            }
                        },
                        actions = {
                            IconButton(onClick = onOpenTransfers) {
                                BadgedBox(
                                    badge = {
                                        if (activeTransfers.isNotEmpty()) {
                                            Badge { Text(activeTransfers.size.toString()) }
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.SwapHoriz, contentDescription = "Transfer Manager")
                                }
                            }
                            IconButton(onClick = {
                                when (layoutMode) {
                                    BrowserLayoutMode.PHONE -> phoneViewModel.setSearchMode(!phoneState.isSearchMode)
                                    BrowserLayoutMode.UBUNTU -> ubuntuViewModel.setSearchMode(!ubuntuState.isSearchMode)
                                    BrowserLayoutMode.DUAL_PANE -> ubuntuViewModel.setSearchMode(!ubuntuState.isSearchMode)
                                }
                            }) {
                                Icon(Icons.Default.Search, contentDescription = "Search")
                            }
                            IconButton(onClick = { showSortDialog = true }) {
                                Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = "Sort")
                            }
                            IconButton(onClick = { ubuntuViewModel.toggleHidden() }) {
                                Icon(
                                    imageVector = if (ubuntuState.settings.showHidden) {
                                        Icons.Default.Visibility
                                    } else {
                                        Icons.Default.VisibilityOff
                                    },
                                    contentDescription = "Toggle hidden files",
                                )
                            }
                            IconButton(onClick = {
                                phoneViewModel.refresh()
                                ubuntuViewModel.refresh()
                            }) {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                            }
                        },
                    )
                }
            },
            floatingActionButton = {
                if (!anySelection && layoutMode != BrowserLayoutMode.DUAL_PANE) {
                    val isPhone = layoutMode == BrowserLayoutMode.PHONE
                    val enabled = if (isPhone) phoneReady else ubuntuConnected
                    if (enabled) {
                        Box {
                            FloatingActionButton(onClick = { showFabMenu = true }) {
                                Icon(Icons.Default.Add, contentDescription = "Create or upload")
                            }
                            DropdownMenu(expanded = showFabMenu, onDismissRequest = { showFabMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text("New folder") },
                                    leadingIcon = { Icon(Icons.Default.CreateNewFolder, contentDescription = null) },
                                    onClick = {
                                        showFabMenu = false
                                        activePaneForCreate = if (isPhone) StorageOrigin.PHONE else StorageOrigin.UBUNTU
                                        showCreateFolder = true
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("New file") },
                                    leadingIcon = { Icon(Icons.Default.NoteAdd, contentDescription = null) },
                                    onClick = {
                                        showFabMenu = false
                                        activePaneForCreate = if (isPhone) StorageOrigin.PHONE else StorageOrigin.UBUNTU
                                        showCreateFile = true
                                    },
                                )
                                if (!isPhone) {
                                    DropdownMenuItem(
                                        text = { Text("Upload file (SAF)") },
                                        leadingIcon = { Icon(Icons.Default.UploadFile, contentDescription = null) },
                                        onClick = {
                                            showFabMenu = false
                                            singleUploadLauncher.launch(arrayOf("*/*"))
                                        },
                                    )
                                } else {
                                    DropdownMenuItem(
                                        text = { Text("Grant SAF folder") },
                                        leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
                                        onClick = {
                                            showFabMenu = false
                                            safTreeLauncher.launch(null)
                                        },
                                    )
                                }
                            }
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
                // Mode switcher bar: [Phone | Ubuntu | Dual]
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            BrowserLayoutMode.entries.forEachIndexed { idx, mode ->
                                SegmentedButton(
                                    selected = layoutMode == mode,
                                    onClick = { layoutMode = mode },
                                    shape = SegmentedButtonDefaults.itemShape(
                                        index = idx,
                                        count = BrowserLayoutMode.entries.size,
                                    ),
                                    icon = {
                                        Icon(
                                            imageVector = when (mode) {
                                                BrowserLayoutMode.PHONE -> Icons.Default.PhoneAndroid
                                                BrowserLayoutMode.UBUNTU -> Icons.Default.Storage
                                                BrowserLayoutMode.DUAL_PANE -> Icons.Default.VerticalSplit
                                            },
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    },
                                    label = { Text(mode.label, maxLines = 1) },
                                )
                            }
                        }
                    }
                }

                // Active cross-storage transfers banner
                ActiveTransfersBanner(
                    activeTasks = activeTransfers,
                    onOpenManager = onOpenTransfers,
                    onCancel = { transferManager.cancelTransfer(it) },
                )

                // Unified cross-storage clipboard bar
                unifiedClipboard?.let { clip ->
                    Surface(color = MaterialTheme.colorScheme.tertiaryContainer) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Default.ContentPaste,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "${if (clip.mode == ClipboardMode.COPY) "Copy" else "Cut"} ${clip.count} from ${clip.origin.label}",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (layoutMode == BrowserLayoutMode.DUAL_PANE) {
                                if (phoneReady) {
                                    TextButton(onClick = pasteIntoPhone) { Text("Paste Phone") }
                                }
                                if (ubuntuConnected) {
                                    TextButton(onClick = pasteIntoUbuntu) { Text("Paste Ubuntu") }
                                }
                            } else if (layoutMode == BrowserLayoutMode.PHONE && phoneReady) {
                                TextButton(onClick = pasteIntoPhone) { Text("Paste here") }
                            } else if (layoutMode == BrowserLayoutMode.UBUNTU && ubuntuConnected) {
                                TextButton(onClick = pasteIntoUbuntu) { Text("Paste here") }
                            }
                            IconButton(onClick = { unifiedClipboard = null }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "Clear clipboard")
                            }
                        }
                    }
                }

                // Main content area
                val phonePaneComposable: @Composable (Boolean, Modifier) -> Unit = { compact, mod ->
                    PhonePane(
                        state = phoneState,
                        compactHeader = compact,
                        ubuntuConnected = ubuntuConnected,
                        onRequestSafFolder = { safTreeLauncher.launch(null) },
                        onRequestSharedStorage = requestSharedStoragePermission,
                        onSelectRoot = { phoneViewModel.navigateTo(it) },
                        onNavigateBreadcrumb = { phoneViewModel.navigateTo(it) },
                        onNavigateUp = { phoneViewModel.navigateUp() },
                        onEnterDir = { phoneViewModel.enterDirectory(it) },
                        onToggleSelect = { id ->
                            ubuntuViewModel.clearSelection()
                            phoneViewModel.toggleSelection(id)
                        },
                        onCopyEntries = { entries ->
                            unifiedClipboard = UnifiedClipboard.FromPhone(ClipboardMode.COPY, entries)
                            scope.launch { snackbarHostState.showSnackbar("Copied ${entries.size} item(s) from Phone") }
                        },
                        onCutEntries = { entries ->
                            unifiedClipboard = UnifiedClipboard.FromPhone(ClipboardMode.CUT, entries)
                            scope.launch { snackbarHostState.showSnackbar("Cut ${entries.size} item(s) from Phone") }
                        },
                        onSendToUbuntu = transferPhoneToUbuntu,
                        onRename = { renamePhoneTarget = it },
                        onDelete = { deletePhoneTargets = it },
                        onCreateFolder = {
                            activePaneForCreate = StorageOrigin.PHONE
                            showCreateFolder = true
                        },
                        onRefresh = { phoneViewModel.refresh() },
                        onSearchChange = { phoneViewModel.runSearch(it) },
                        onCloseSearch = { phoneViewModel.setSearchMode(false) },
                        modifier = mod,
                    )
                }

                val ubuntuPaneComposable: @Composable (Boolean, Modifier) -> Unit = { compact, mod ->
                    UbuntuPane(
                        state = ubuntuState,
                        compactHeader = compact,
                        phoneReady = phoneReady,
                        termuxInstalled = termuxInstalled,
                        onNavigate = { ubuntuViewModel.navigateTo(it) },
                        onNavigateUp = { ubuntuViewModel.navigateUp() },
                        onOpenFile = onOpenUbuntuFile,
                        onToggleSelect = { path ->
                            phoneViewModel.clearSelection()
                            ubuntuViewModel.toggleSelection(path)
                        },
                        onCopyEntries = { entries ->
                            unifiedClipboard = UnifiedClipboard.FromUbuntu(ClipboardMode.COPY, entries)
                            scope.launch { snackbarHostState.showSnackbar("Copied ${entries.size} item(s) from Ubuntu") }
                        },
                        onCutEntries = { entries ->
                            unifiedClipboard = UnifiedClipboard.FromUbuntu(ClipboardMode.CUT, entries)
                            scope.launch { snackbarHostState.showSnackbar("Cut ${entries.size} item(s) from Ubuntu") }
                        },
                        onSendToPhone = transferUbuntuToPhone,
                        onDownloadSaf = { entry ->
                            pendingSafDownloadEntry = entry
                            safDownloadLauncher.launch(entry.name)
                        },
                        onRename = { renameUbuntuTarget = it },
                        onDelete = { deleteUbuntuTargets = it },
                        onShowProperties = { ubuntuViewModel.showProperties(it) },
                        onCreateFolder = {
                            activePaneForCreate = StorageOrigin.UBUNTU
                            showCreateFolder = true
                        },
                        onRefresh = { ubuntuViewModel.refresh() },
                        onLoadMore = { ubuntuViewModel.loadMore() },
                        onCancelJob = { ubuntuViewModel.cancelJob(it) },
                        onSearchChange = { ubuntuViewModel.runSearch(it) },
                        onCloseSearch = { ubuntuViewModel.setSearchMode(false) },
                        onReconnect = { ubuntuViewModel.connectAndRefresh() },
                        onStartUbuntu = requestAndStartUbuntu,
                        onOpenSettings = onOpenSettings,
                        modifier = mod,
                    )
                }

                when (layoutMode) {
                    BrowserLayoutMode.PHONE -> phonePaneComposable(false, Modifier.weight(1f))
                    BrowserLayoutMode.UBUNTU -> ubuntuPaneComposable(false, Modifier.weight(1f))
                    BrowserLayoutMode.DUAL_PANE -> {
                        BoxWithConstraints(modifier = Modifier.weight(1f)) {
                            val sideBySide = maxWidth >= 680.dp
                            if (sideBySide) {
                                Row(modifier = Modifier.fillMaxSize()) {
                                    phonePaneComposable(true, Modifier.weight(1f).fillMaxHeight())
                                    VerticalDivider()
                                    DualPaneTransferColumn(
                                        phoneSelectedCount = phoneState.selectedIds.size,
                                        ubuntuSelectedCount = ubuntuState.selectedPaths.size,
                                        canSendToUbuntu = ubuntuConnected && phoneState.isSelectionMode,
                                        canSendToPhone = phoneReady && ubuntuState.isSelectionMode,
                                        onCopyToUbuntu = { transferPhoneToUbuntu(phoneViewModel.selectedEntries(), false) },
                                        onMoveToUbuntu = { transferPhoneToUbuntu(phoneViewModel.selectedEntries(), true) },
                                        onCopyToPhone = { transferUbuntuToPhone(ubuntuViewModel.selectedEntries(), false) },
                                        onMoveToPhone = { transferUbuntuToPhone(ubuntuViewModel.selectedEntries(), true) },
                                    )
                                    VerticalDivider()
                                    ubuntuPaneComposable(true, Modifier.weight(1f).fillMaxHeight())
                                }
                            } else {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    phonePaneComposable(true, Modifier.weight(1f).fillMaxWidth())
                                    HorizontalDivider()
                                    DualPaneTransferBar(
                                        phoneSelectedCount = phoneState.selectedIds.size,
                                        ubuntuSelectedCount = ubuntuState.selectedPaths.size,
                                        canSendToUbuntu = ubuntuConnected && phoneState.isSelectionMode,
                                        canSendToPhone = phoneReady && ubuntuState.isSelectionMode,
                                        onCopyToUbuntu = { transferPhoneToUbuntu(phoneViewModel.selectedEntries(), false) },
                                        onMoveToUbuntu = { transferPhoneToUbuntu(phoneViewModel.selectedEntries(), true) },
                                        onCopyToPhone = { transferUbuntuToPhone(ubuntuViewModel.selectedEntries(), false) },
                                        onMoveToPhone = { transferUbuntuToPhone(ubuntuViewModel.selectedEntries(), true) },
                                    )
                                    HorizontalDivider()
                                    ubuntuPaneComposable(true, Modifier.weight(1f).fillMaxWidth())
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val usePermanentDrawer = maxWidth >= 900.dp
        if (usePermanentDrawer) {
            PermanentNavigationDrawer(
                drawerContent = {
                    PermanentDrawerSheet(modifier = Modifier.width(270.dp)) {
                        drawerContent()
                    }
                },
            ) {
                scaffoldContent(false)
            }
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ModalDrawerSheet(modifier = Modifier.width(290.dp)) {
                        drawerContent()
                    }
                },
            ) {
                scaffoldContent(true)
            }
        }
    }

    // ---- Dialogs ----

    activeConflict?.let { prompt ->
        TransferConflictDialog(
            prompt = prompt,
            onResolve = { resolution, applyAll ->
                transferManager.resolveConflict(resolution, applyAll)
            },
        )
    }

    if (showCreateFolder) {
        TextInputDialog(
            title = "New folder (${activePaneForCreate.label})",
            label = "Folder name",
            confirmLabel = "Create",
            onConfirm = { name ->
                showCreateFolder = false
                if (activePaneForCreate == StorageOrigin.PHONE) {
                    phoneViewModel.createDirectory(name)
                } else {
                    ubuntuViewModel.createDirectory(name)
                }
            },
            onDismiss = { showCreateFolder = false },
        )
    }

    if (showCreateFile) {
        TextInputDialog(
            title = "New file (${activePaneForCreate.label})",
            label = "File name",
            confirmLabel = "Create",
            onConfirm = { name ->
                showCreateFile = false
                if (activePaneForCreate == StorageOrigin.PHONE) {
                    phoneViewModel.createFile(name)
                } else {
                    ubuntuViewModel.createFile(name)
                }
            },
            onDismiss = { showCreateFile = false },
        )
    }

    renameUbuntuTarget?.let { target ->
        TextInputDialog(
            title = "Rename (Ubuntu)",
            label = "New name",
            initialValue = target.name,
            confirmLabel = "Rename",
            onConfirm = { newName ->
                renameUbuntuTarget = null
                ubuntuViewModel.renameEntry(target.path, newName)
            },
            onDismiss = { renameUbuntuTarget = null },
        )
    }

    renamePhoneTarget?.let { target ->
        TextInputDialog(
            title = "Rename (Phone)",
            label = "New name",
            initialValue = target.name,
            confirmLabel = "Rename",
            onConfirm = { newName ->
                renamePhoneTarget = null
                phoneViewModel.renameEntry(target, newName)
            },
            onDismiss = { renamePhoneTarget = null },
        )
    }

    deleteUbuntuTargets?.let { paths ->
        DeleteConfirmDialog(
            paths = paths,
            onConfirm = {
                deleteUbuntuTargets = null
                ubuntuViewModel.deletePaths(paths)
            },
            onDismiss = { deleteUbuntuTargets = null },
        )
    }

    deletePhoneTargets?.let { entries ->
        DeleteConfirmDialog(
            paths = entries.map { it.displayPath },
            onConfirm = {
                deletePhoneTargets = null
                phoneViewModel.deleteEntries(entries)
            },
            onDismiss = { deletePhoneTargets = null },
        )
    }

    if (showSortDialog) {
        SortOptionsDialog(
            currentField = ubuntuState.settings.sortField,
            currentOrder = ubuntuState.settings.sortOrder,
            dirsFirst = ubuntuState.settings.dirsFirst,
            onApply = { field, order, dirsFirst ->
                showSortDialog = false
                ubuntuViewModel.updateSort(field, order, dirsFirst)
            },
            onDismiss = { showSortDialog = false },
        )
    }

    if (showUbuntuPasteConflict) {
        ConflictPolicyDialog(
            title = "Paste into Ubuntu",
            onSelect = { policy ->
                showUbuntuPasteConflict = false
                ubuntuViewModel.pasteClipboard(policy)
            },
            onDismiss = {
                showUbuntuPasteConflict = false
                ubuntuViewModel.clearClipboard()
            },
        )
    }

    ubuntuState.propertiesEntry?.let { entry ->
        PropertiesDialog(
            entry = entry,
            dirSize = ubuntuState.propertiesDirSize,
            dirSizeLoading = ubuntuState.propertiesDirSizeLoading,
            onDismiss = { ubuntuViewModel.dismissProperties() },
        )
    }

    if (ubuntuState.shouldPromptStartUbuntu && termuxInstalled && !TermuxBridgeLauncher.hasRunCommandPermission(context)) {
        AlertDialog(
            onDismissRequest = { ubuntuViewModel.dismissStartUbuntuPrompt() },
            title = { Text("Start Ubuntu bridge?") },
            text = {
                Text(
                    "Ubuntu Files Bridge is offline. Grant permission to start the Ubuntu bridge in the background via Termux without leaving this app."
                )
            },
            confirmButton = {
                Button(onClick = requestAndStartUbuntu) { Text("Start in background") }
            },
            dismissButton = {
                TextButton(onClick = { ubuntuViewModel.dismissStartUbuntuPrompt() }) { Text("Not now") }
            },
        )
    }
}

@Composable
private fun DualPaneTransferBar(
    phoneSelectedCount: Int,
    ubuntuSelectedCount: Int,
    canSendToUbuntu: Boolean,
    canSendToPhone: Boolean,
    onCopyToUbuntu: () -> Unit,
    onMoveToUbuntu: () -> Unit,
    onCopyToPhone: () -> Unit,
    onMoveToPhone: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                phoneSelectedCount > 0 -> {
                    FilledTonalButton(onClick = onCopyToUbuntu, enabled = canSendToUbuntu) {
                        Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Copy $phoneSelectedCount → Ubuntu")
                    }
                    OutlinedButton(onClick = onMoveToUbuntu, enabled = canSendToUbuntu) {
                        Icon(Icons.Default.DriveFileMove, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Move")
                    }
                }
                ubuntuSelectedCount > 0 -> {
                    FilledTonalButton(onClick = onCopyToPhone, enabled = canSendToPhone) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Copy $ubuntuSelectedCount → Phone")
                    }
                    OutlinedButton(onClick = onMoveToPhone, enabled = canSendToPhone) {
                        Icon(Icons.Default.DriveFileMove, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Move")
                    }
                }
                else -> {
                    Icon(
                        Icons.Default.SwapHoriz,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "Long-press items in either pane to transfer between Phone ↔ Ubuntu",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun DualPaneTransferColumn(
    phoneSelectedCount: Int,
    ubuntuSelectedCount: Int,
    canSendToUbuntu: Boolean,
    canSendToPhone: Boolean,
    onCopyToUbuntu: () -> Unit,
    onMoveToUbuntu: () -> Unit,
    onCopyToPhone: () -> Unit,
    onMoveToPhone: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxHeight()
            .width(56.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            IconButton(onClick = onCopyToUbuntu, enabled = canSendToUbuntu) {
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Copy Phone to Ubuntu")
            }
            if (phoneSelectedCount > 0) {
                Text(
                    text = "$phoneSelectedCount",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                IconButton(onClick = onMoveToUbuntu, enabled = canSendToUbuntu) {
                    Icon(Icons.Default.DriveFileMove, contentDescription = "Move Phone to Ubuntu")
                }
            }
            Spacer(Modifier.height(16.dp))
            IconButton(onClick = onCopyToPhone, enabled = canSendToPhone) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Copy Ubuntu to Phone")
            }
            if (ubuntuSelectedCount > 0) {
                Text(
                    text = "$ubuntuSelectedCount",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                IconButton(onClick = onMoveToPhone, enabled = canSendToPhone) {
                    Icon(Icons.Default.DriveFileMove, contentDescription = "Move Ubuntu to Phone")
                }
            }
        }
    }
}

@Composable
private fun DualStorageDrawer(
    phoneState: PhoneBrowserUiState,
    ubuntuState: BrowserUiState,
    activeTransferCount: Int,
    onSelectPhoneRoot: (PhoneLocation) -> Unit,
    onAddSafFolder: () -> Unit,
    onSelectUbuntuPath: (String) -> Unit,
    onReconnectUbuntu: () -> Unit,
    onOpenTransfers: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 12.dp),
    ) {
        Text(
            text = "Ubuntu Files",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )
        Text(
            text = "Dual-Storage File Manager",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp),
        )

        Spacer(Modifier.height(12.dp))
        HorizontalDivider()

        // ---- Section 1: Phone Storage ----
        Text(
            text = "PHONE STORAGE",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )
        phoneState.storageUsage?.let { st ->
            if (st.total > 0L) {
                Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                    LinearProgressIndicator(
                        progress = { (st.used.toFloat() / st.total.toFloat()).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "${Formatters.formatBytes(st.free)} free of ${Formatters.formatBytes(st.total)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        phoneState.roots.forEach { root ->
            NavigationDrawerItem(
                label = { Text(root.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                selected = phoneState.currentLocation?.id == root.location.id,
                onClick = { onSelectPhoneRoot(root.location) },
                icon = {
                    Icon(
                        if (root.isSaf) Icons.Default.FolderOpen else Icons.Default.PhoneAndroid,
                        contentDescription = null,
                    )
                },
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
        NavigationDrawerItem(
            label = { Text("Grant SAF Folder…") },
            selected = false,
            onClick = onAddSafFolder,
            icon = { Icon(Icons.Default.Add, contentDescription = null) },
            modifier = Modifier.padding(horizontal = 12.dp),
        )

        Spacer(Modifier.height(8.dp))
        HorizontalDivider()

        // ---- Section 2: Ubuntu Storage ----
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "UBUNTU STORAGE",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = when (ubuntuState.connectionState) {
                    ConnectionState.CONNECTED -> "Online"
                    ConnectionState.CONNECTING -> "Connecting"
                    else -> "Offline"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (ubuntuState.connectionState == ConnectionState.CONNECTED) {
                    MaterialTheme.colorScheme.tertiary
                } else {
                    MaterialTheme.colorScheme.error
                },
            )
        }
        ubuntuState.storageInfo?.let { st ->
            if (st.total > 0L) {
                Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                    LinearProgressIndicator(
                        progress = { (st.used.toFloat() / st.total.toFloat()).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "${Formatters.formatBytes(st.free)} free of ${Formatters.formatBytes(st.total)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (ubuntuState.connectionState != ConnectionState.CONNECTED) {
            NavigationDrawerItem(
                label = { Text("Reconnect Ubuntu") },
                selected = false,
                onClick = onReconnectUbuntu,
                icon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
        UbuntuQuickLocations.forEach { (path, label) ->
            NavigationDrawerItem(
                label = { Text(label) },
                selected = ubuntuState.currentPath == path,
                onClick = { onSelectUbuntuPath(path) },
                icon = { Icon(Icons.Default.Folder, contentDescription = null) },
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }

        Spacer(Modifier.height(8.dp))
        HorizontalDivider()

        NavigationDrawerItem(
            label = { Text("Transfer Manager") },
            badge = {
                if (activeTransferCount > 0) {
                    Badge { Text(activeTransferCount.toString()) }
                }
            },
            selected = false,
            onClick = onOpenTransfers,
            icon = { Icon(Icons.Default.SwapHoriz, contentDescription = null) },
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        )
        NavigationDrawerItem(
            label = { Text("Settings") },
            selected = false,
            onClick = onOpenSettings,
            icon = { Icon(Icons.Default.Settings, contentDescription = null) },
            modifier = Modifier.padding(horizontal = 12.dp),
        )
    }
}
