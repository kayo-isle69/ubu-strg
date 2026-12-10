package com.ubuntufiles.app.ui.browser

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ubuntufiles.app.data.AppSettings
import com.ubuntufiles.app.data.BridgeApiClient
import com.ubuntufiles.app.data.BridgeApiException
import com.ubuntufiles.app.data.DirSizeResponse
import com.ubuntufiles.app.data.FileEntry
import com.ubuntufiles.app.data.InfoResponse
import com.ubuntufiles.app.data.JobInfo
import com.ubuntufiles.app.data.SettingsStore
import com.ubuntufiles.app.data.SortField
import com.ubuntufiles.app.data.SortOrder
import com.ubuntufiles.app.data.StorageInfo
import com.ubuntufiles.app.data.phone.StorageOrigin
import com.ubuntufiles.app.data.transfer.TransferManager
import com.ubuntufiles.app.ui.components.Formatters
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class ConnectionState { UNCONFIGURED, CONNECTING, CONNECTED, ERROR }

enum class ClipboardMode { COPY, CUT }

data class ClipboardState(
    val mode: ClipboardMode,
    val paths: List<String>,
)

data class TransferProgress(
    val label: String,
    val bytesDone: Long,
    val bytesTotal: Long,
)

data class BrowserUiState(
    val connectionState: ConnectionState = ConnectionState.CONNECTING,
    val connectionError: String? = null,
    val shouldPromptStartUbuntu: Boolean = false,
    val isStartingUbuntu: Boolean = false,
    val serverInfo: InfoResponse? = null,
    val storageInfo: StorageInfo? = null,
    val currentPath: String = "/",
    val entries: List<FileEntry> = emptyList(),
    val totalEntries: Int = 0,
    val writable: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val listError: String? = null,
    val filterText: String = "",
    val isSearchMode: Boolean = false,
    val searchQuery: String = "",
    val searchResults: List<FileEntry> = emptyList(),
    val isSearching: Boolean = false,
    val searchTruncated: Boolean = false,
    val selectedPaths: Set<String> = emptySet(),
    val clipboard: ClipboardState? = null,
    val activeJobs: List<JobInfo> = emptyList(),
    val transferProgress: TransferProgress? = null,
    val propertiesEntry: FileEntry? = null,
    val propertiesDirSize: DirSizeResponse? = null,
    val propertiesDirSizeLoading: Boolean = false,
    val settings: AppSettings = AppSettings(),
) {
    val hasMore: Boolean get() = entries.size < totalEntries
    val isSelectionMode: Boolean get() = selectedPaths.isNotEmpty()
}

class BrowserViewModel(
    private val settingsStore: SettingsStore,
    private val api: BridgeApiClient,
    private val transferManager: TransferManager? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(BrowserUiState())
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val pageSize = 300
    private var loadJob: Job? = null
    private var searchJob: Job? = null
    private var pollJobsJob: Job? = null
    private var waitBridgeJob: Job? = null
    private var promptedOfflineOnce = false

    init {
        viewModelScope.launch {
            settingsStore.settingsFlow.collect { newSettings ->
                val prev = _uiState.value.settings
                _uiState.update { it.copy(settings = newSettings) }
                val connChanged = prev.host != newSettings.host ||
                    prev.port != newSettings.port ||
                    prev.token != newSettings.token
                val listOptsChanged = prev.showHidden != newSettings.showHidden ||
                    prev.sortField != newSettings.sortField ||
                    prev.sortOrder != newSettings.sortOrder ||
                    prev.dirsFirst != newSettings.dirsFirst

                if (!newSettings.isConfigured) {
                    _uiState.update {
                        it.copy(
                            connectionState = ConnectionState.UNCONFIGURED,
                            connectionError = "Configure bridge address and access token in Settings.",
                        )
                    }
                } else if (connChanged || _uiState.value.connectionState == ConnectionState.UNCONFIGURED) {
                    connectAndRefresh()
                } else if (listOptsChanged && _uiState.value.connectionState == ConnectionState.CONNECTED) {
                    loadDirectory(_uiState.value.currentPath)
                }
            }
        }
        if (transferManager != null) {
            viewModelScope.launch {
                transferManager.completedOrigins.collect { origin ->
                    if (origin == StorageOrigin.UBUNTU && _uiState.value.connectionState == ConnectionState.CONNECTED) {
                        refresh()
                    }
                }
            }
        }
    }

    fun onAppResumed() {
        val state = _uiState.value
        if (!state.settings.isConfigured) return
        if (state.connectionState != ConnectionState.CONNECTED) {
            connectAndRefresh()
        } else {
            viewModelScope.launch {
                try {
                    api.health()
                    refreshStorageAndJobs()
                } catch (_: Exception) {
                    connectAndRefresh()
                }
            }
        }
    }

    fun connectAndRefresh() {
        viewModelScope.launch {
            val cfg = settingsStore.current()
            if (!cfg.isConfigured) {
                _uiState.update {
                    it.copy(
                        connectionState = ConnectionState.UNCONFIGURED,
                        connectionError = "Configure your bridge token in Settings to connect.",
                    )
                }
                return@launch
            }
            _uiState.update { it.copy(connectionState = ConnectionState.CONNECTING, connectionError = null) }
            try {
                val info = api.info()
                promptedOfflineOnce = false
                _uiState.update {
                    it.copy(
                        connectionState = ConnectionState.CONNECTED,
                        connectionError = null,
                        shouldPromptStartUbuntu = false,
                        isStartingUbuntu = false,
                        serverInfo = info,
                        storageInfo = info.storage,
                    )
                }
                loadDirectory(_uiState.value.currentPath)
                refreshStorageAndJobs()
            } catch (e: BridgeApiException) {
                val offerStart = e.isNetworkError && !promptedOfflineOnce && !_uiState.value.isStartingUbuntu
                if (offerStart) promptedOfflineOnce = true
                _uiState.update {
                    it.copy(
                        connectionState = ConnectionState.ERROR,
                        connectionError = e.message,
                        shouldPromptStartUbuntu = offerStart,
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        connectionState = ConnectionState.ERROR,
                        connectionError = e.message ?: "Failed to connect to bridge.",
                    )
                }
            }
        }
    }

    fun dismissStartUbuntuPrompt() {
        _uiState.update { it.copy(shouldPromptStartUbuntu = false) }
    }

    fun onUbuntuLaunchError(message: String) {
        _uiState.update { it.copy(shouldPromptStartUbuntu = false, isStartingUbuntu = false) }
        _messages.tryEmit(message)
    }

    fun onUbuntuLaunchTriggered() {
        waitBridgeJob?.cancel()
        _uiState.update {
            it.copy(
                shouldPromptStartUbuntu = false,
                isStartingUbuntu = true,
                connectionState = ConnectionState.CONNECTING,
                connectionError = null,
            )
        }
        waitBridgeJob = viewModelScope.launch {
            repeat(18) {
                delay(1000)
                val healthy = runCatching { api.health().ok }.getOrDefault(false)
                if (healthy) {
                    _uiState.update { it.copy(isStartingUbuntu = false) }
                    _messages.tryEmit("Ubuntu bridge started!")
                    connectAndRefresh()
                    return@launch
                }
            }
            _uiState.update {
                it.copy(
                    isStartingUbuntu = false,
                    connectionState = ConnectionState.ERROR,
                    connectionError = "Bridge did not respond within 18s. Ensure 'allow-external-apps=true' is enabled in ~/.termux/termux.properties and the bridge path in Settings is correct.",
                )
            }
        }
    }

    fun navigateTo(path: String) {
        _uiState.update {
            it.copy(
                currentPath = path,
                selectedPaths = emptySet(),
                filterText = "",
                isSearchMode = false,
                searchQuery = "",
                searchResults = emptyList(),
            )
        }
        loadDirectory(path)
    }

    fun navigateUp(): Boolean {
        val current = _uiState.value.currentPath
        if (current == "/" || current.isEmpty()) return false
        navigateTo(Formatters.parentPath(current))
        return true
    }

    fun refresh() {
        loadDirectory(_uiState.value.currentPath)
        refreshStorageAndJobs()
    }

    fun setFilterText(text: String) {
        _uiState.update { it.copy(filterText = text) }
        loadDirectory(_uiState.value.currentPath)
    }

    fun loadDirectory(path: String) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val s = _uiState.value
            _uiState.update { it.copy(isLoading = true, listError = null) }
            try {
                val resp = api.listDir(
                    path = path,
                    sort = s.settings.sortField,
                    order = s.settings.sortOrder,
                    hidden = s.settings.showHidden,
                    dirsFirst = s.settings.dirsFirst,
                    offset = 0,
                    limit = pageSize,
                    filter = s.filterText,
                )
                _uiState.update {
                    it.copy(
                        connectionState = ConnectionState.CONNECTED,
                        currentPath = resp.path,
                        entries = resp.entries,
                        totalEntries = resp.total,
                        writable = resp.writable,
                        isLoading = false,
                        listError = null,
                    )
                }
            } catch (e: BridgeApiException) {
                if (e.isNetworkError || e.isAuthError) {
                    _uiState.update {
                        it.copy(
                            connectionState = ConnectionState.ERROR,
                            connectionError = e.message,
                            isLoading = false,
                        )
                    }
                } else {
                    _uiState.update { it.copy(isLoading = false, listError = e.message) }
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoading = false, listError = e.message ?: "Failed to list directory") }
            }
        }
    }

    fun loadMore() {
        val s = _uiState.value
        if (s.isLoading || s.isLoadingMore || !s.hasMore) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMore = true) }
            try {
                val resp = api.listDir(
                    path = s.currentPath,
                    sort = s.settings.sortField,
                    order = s.settings.sortOrder,
                    hidden = s.settings.showHidden,
                    dirsFirst = s.settings.dirsFirst,
                    offset = s.entries.size,
                    limit = pageSize,
                    filter = s.filterText,
                )
                _uiState.update {
                    it.copy(
                        entries = it.entries + resp.entries,
                        totalEntries = resp.total,
                        isLoadingMore = false,
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoadingMore = false) }
                _messages.tryEmit(e.message ?: "Failed to load more items")
            }
        }
    }

    // ---- Search ----

    fun setSearchMode(enabled: Boolean) {
        if (!enabled) searchJob?.cancel()
        _uiState.update {
            it.copy(
                isSearchMode = enabled,
                searchQuery = if (enabled) it.searchQuery else "",
                searchResults = if (enabled) it.searchResults else emptyList(),
                isSearching = false,
            )
        }
    }

    fun runSearch(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        searchJob?.cancel()
        if (query.isBlank()) {
            _uiState.update { it.copy(searchResults = emptyList(), isSearching = false) }
            return
        }
        searchJob = viewModelScope.launch {
            _uiState.update { it.copy(isSearching = true) }
            try {
                val s = _uiState.value
                val resp = api.search(
                    path = s.currentPath,
                    query = query.trim(),
                    hidden = s.settings.showHidden,
                )
                _uiState.update {
                    it.copy(
                        searchResults = resp.results,
                        searchTruncated = resp.truncated || resp.timedOut,
                        isSearching = false,
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isSearching = false) }
                _messages.tryEmit(e.message ?: "Search failed")
            }
        }
    }

    // ---- Selection & Clipboard ----

    fun toggleSelection(path: String) {
        _uiState.update { state ->
            val next = if (path in state.selectedPaths) {
                state.selectedPaths - path
            } else {
                state.selectedPaths + path
            }
            state.copy(selectedPaths = next)
        }
    }

    fun selectAll() {
        _uiState.update { state ->
            state.copy(selectedPaths = state.entries.map { it.path }.toSet())
        }
    }

    fun clearSelection() {
        _uiState.update { it.copy(selectedPaths = emptySet()) }
    }

    fun selectedEntries(): List<FileEntry> {
        val selected = _uiState.value.selectedPaths
        return _uiState.value.entries.filter { it.path in selected }
    }

    fun setClipboard(mode: ClipboardMode, paths: List<String>) {
        if (paths.isEmpty()) return
        _uiState.update {
            it.copy(
                clipboard = ClipboardState(mode, paths),
                selectedPaths = emptySet(),
            )
        }
        val verb = if (mode == ClipboardMode.COPY) "Copied" else "Cut"
        _messages.tryEmit("$verb ${paths.size} item(s). Navigate to destination and tap Paste.")
    }

    fun clearClipboard() {
        _uiState.update { it.copy(clipboard = null) }
    }

    fun pasteClipboard(onConflict: String = "rename") {
        val clip = _uiState.value.clipboard ?: return
        val dest = _uiState.value.currentPath
        viewModelScope.launch {
            try {
                val job = when (clip.mode) {
                    ClipboardMode.COPY -> api.copy(clip.paths, dest, onConflict)
                    ClipboardMode.CUT -> api.move(clip.paths, dest, onConflict)
                }
                _uiState.update { it.copy(clipboard = null) }
                trackJob(job)
            } catch (e: Exception) {
                _messages.tryEmit(e.message ?: "Paste failed")
            }
        }
    }

    // ---- File Operations ----

    fun createDirectory(name: String) {
        val target = Formatters.joinPath(_uiState.value.currentPath, name.trim())
        viewModelScope.launch {
            try {
                api.mkdir(target)
                _messages.tryEmit("Created folder $name")
                refresh()
            } catch (e: Exception) {
                _messages.tryEmit(e.message ?: "Could not create folder")
            }
        }
    }

    fun createFile(name: String) {
        val target = Formatters.joinPath(_uiState.value.currentPath, name.trim())
        viewModelScope.launch {
            try {
                api.touch(target)
                _messages.tryEmit("Created file $name")
                refresh()
            } catch (e: Exception) {
                _messages.tryEmit(e.message ?: "Could not create file")
            }
        }
    }

    fun renameEntry(path: String, newName: String) {
        viewModelScope.launch {
            try {
                api.rename(path, newName.trim())
                _messages.tryEmit("Renamed to $newName")
                clearSelection()
                refresh()
            } catch (e: Exception) {
                _messages.tryEmit(e.message ?: "Rename failed")
            }
        }
    }

    fun deletePaths(paths: List<String>) {
        if (paths.isEmpty()) return
        viewModelScope.launch {
            try {
                val job = api.delete(paths)
                clearSelection()
                trackJob(job)
            } catch (e: Exception) {
                _messages.tryEmit(e.message ?: "Delete failed")
            }
        }
    }

    fun showProperties(entry: FileEntry) {
        _uiState.update {
            it.copy(
                propertiesEntry = entry,
                propertiesDirSize = null,
                propertiesDirSizeLoading = entry.isDirectory,
            )
        }
        if (entry.isDirectory) {
            viewModelScope.launch {
                try {
                    val size = api.dirSize(entry.path)
                    _uiState.update {
                        if (it.propertiesEntry?.path == entry.path) {
                            it.copy(propertiesDirSize = size, propertiesDirSizeLoading = false)
                        } else it
                    }
                } catch (_: Exception) {
                    _uiState.update { it.copy(propertiesDirSizeLoading = false) }
                }
            }
        }
    }

    fun dismissProperties() {
        _uiState.update {
            it.copy(propertiesEntry = null, propertiesDirSize = null, propertiesDirSizeLoading = false)
        }
    }

    // ---- Upload / Download ----

    fun uploadFromAndroid(
        contentResolver: ContentResolver,
        uri: Uri,
        onConflict: String = "rename",
    ) {
        viewModelScope.launch {
            var displayName = "uploaded_file"
            var fileSize = -1L
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0) {
                        cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                    }
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        fileSize = cursor.getLong(sizeIdx)
                    }
                }
            }
            val targetPath = Formatters.joinPath(_uiState.value.currentPath, displayName)
            _uiState.update {
                it.copy(transferProgress = TransferProgress("Uploading $displayName", 0L, fileSize))
            }
            try {
                val entry = api.uploadStream(
                    path = targetPath,
                    inputStreamProvider = {
                        contentResolver.openInputStream(uri)
                            ?: throw IllegalStateException("Cannot open selected Android file")
                    },
                    contentLength = fileSize,
                    onConflict = onConflict,
                    onProgress = { done ->
                        _uiState.update {
                            it.copy(transferProgress = TransferProgress("Uploading $displayName", done, fileSize))
                        }
                    },
                )
                _messages.tryEmit("Uploaded ${entry.name}")
                refresh()
            } catch (e: Exception) {
                _messages.tryEmit(e.message ?: "Upload failed")
            } finally {
                _uiState.update { it.copy(transferProgress = null) }
            }
        }
    }

    fun downloadToAndroid(
        contentResolver: ContentResolver,
        entry: FileEntry,
        targetUri: Uri,
    ) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(transferProgress = TransferProgress("Downloading ${entry.name}", 0L, entry.size))
            }
            try {
                val out = contentResolver.openOutputStream(targetUri)
                    ?: throw IllegalStateException("Cannot open destination file on Android")
                out.use { stream ->
                    api.downloadToStream(
                        path = entry.path,
                        outputStream = stream,
                        onProgress = { done, total ->
                            _uiState.update {
                                it.copy(
                                    transferProgress = TransferProgress(
                                        "Downloading ${entry.name}",
                                        done,
                                        if (total > 0) total else entry.size,
                                    )
                                )
                            }
                        },
                    )
                }
                _messages.tryEmit("Downloaded ${entry.name}")
            } catch (e: Exception) {
                _messages.tryEmit(e.message ?: "Download failed")
            } finally {
                _uiState.update { it.copy(transferProgress = null) }
            }
        }
    }

    // ---- Sort / Hidden ----

    fun updateSort(field: SortField, order: SortOrder, dirsFirst: Boolean) {
        viewModelScope.launch {
            settingsStore.updateSort(field, order, dirsFirst)
        }
    }

    fun toggleHidden() {
        viewModelScope.launch {
            settingsStore.updateShowHidden(!_uiState.value.settings.showHidden)
        }
    }

    // ---- Background Jobs ----

    fun cancelJob(jobId: String) {
        viewModelScope.launch {
            try {
                api.cancelJob(jobId)
                _messages.tryEmit("Cancellation requested")
            } catch (e: Exception) {
                _messages.tryEmit(e.message ?: "Could not cancel job")
            }
        }
    }

    private fun trackJob(initial: JobInfo) {
        handleJobUpdate(initial)
        if (initial.isActive) {
            ensureJobPolling()
        } else {
            announceJobFinished(initial)
            refresh()
        }
    }

    private fun refreshStorageAndJobs() {
        viewModelScope.launch {
            runCatching { api.storage("/") }.onSuccess { st ->
                _uiState.update { it.copy(storageInfo = st) }
            }
            runCatching { api.listJobs() }.onSuccess { jobs ->
                val active = jobs.filter { it.isActive }
                _uiState.update { it.copy(activeJobs = active) }
                if (active.isNotEmpty()) ensureJobPolling()
            }
        }
    }

    private fun ensureJobPolling() {
        if (pollJobsJob?.isActive == true) return
        pollJobsJob = viewModelScope.launch {
            val seenActiveIds = mutableSetOf<String>()
            while (isActive) {
                val jobs = runCatching { api.listJobs() }.getOrNull() ?: break
                val active = jobs.filter { it.isActive }
                active.forEach { seenActiveIds.add(it.id) }
                val finishedNow = jobs.filter { !it.isActive && it.id in seenActiveIds }
                finishedNow.forEach {
                    seenActiveIds.remove(it.id)
                    announceJobFinished(it)
                }
                _uiState.update { it.copy(activeJobs = active) }
                if (finishedNow.isNotEmpty()) {
                    loadDirectory(_uiState.value.currentPath)
                    runCatching { api.storage("/") }.onSuccess { st ->
                        _uiState.update { it.copy(storageInfo = st) }
                    }
                }
                if (active.isEmpty()) break
                delay(700)
            }
        }
    }

    private fun handleJobUpdate(job: JobInfo) {
        _uiState.update { state ->
            val others = state.activeJobs.filterNot { it.id == job.id }
            val updated = if (job.isActive) others + job else others
            state.copy(activeJobs = updated)
        }
    }

    private fun announceJobFinished(job: JobInfo) {
        val msg = when (job.status) {
            "completed" -> "${job.kind.replaceFirstChar { it.uppercase() }} completed"
            "completed_with_errors" -> "${job.kind.replaceFirstChar { it.uppercase() }} finished with ${job.errors.size} error(s)"
            "cancelled" -> "${job.kind.replaceFirstChar { it.uppercase() }} cancelled"
            "failed" -> job.error?.message ?: "${job.kind} failed"
            else -> "${job.kind}: ${job.status}"
        }
        _messages.tryEmit(msg)
    }
}
