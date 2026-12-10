package com.ubuntufiles.app.ui.browser

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ubuntufiles.app.data.AppSettings
import com.ubuntufiles.app.data.SettingsStore
import com.ubuntufiles.app.data.phone.PhoneFileEntry
import com.ubuntufiles.app.data.phone.PhoneLocation
import com.ubuntufiles.app.data.phone.PhoneStorageRepository
import com.ubuntufiles.app.data.phone.PhoneStorageRoot
import com.ubuntufiles.app.data.phone.PhoneStorageUsage
import com.ubuntufiles.app.data.phone.StorageOrigin
import com.ubuntufiles.app.data.transfer.TransferManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PhoneBrowserUiState(
    val hasDirectAccess: Boolean = false,
    val needsManageAllFilesSettings: Boolean = false,
    val roots: List<PhoneStorageRoot> = emptyList(),
    val currentLocation: PhoneLocation? = null,
    val breadcrumbs: List<PhoneLocation> = emptyList(),
    val entries: List<PhoneFileEntry> = emptyList(),
    val storageUsage: PhoneStorageUsage? = null,
    val isLoading: Boolean = false,
    val error: String? = null,
    val isSearchMode: Boolean = false,
    val searchQuery: String = "",
    val searchResults: List<PhoneFileEntry> = emptyList(),
    val isSearching: Boolean = false,
    val selectedIds: Set<String> = emptySet(),
    val settings: AppSettings = AppSettings(),
) {
    val isSelectionMode: Boolean get() = selectedIds.isNotEmpty()
    val hasAnyAccess: Boolean get() = hasDirectAccess || roots.isNotEmpty()
}

class PhoneBrowserViewModel(
    private val settingsStore: SettingsStore,
    private val phoneRepo: PhoneStorageRepository,
    private val transferManager: TransferManager,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        PhoneBrowserUiState(
            needsManageAllFilesSettings = phoneRepo.needsManageAllFilesSettings(),
        )
    )
    val uiState: StateFlow<PhoneBrowserUiState> = _uiState.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var loadJob: Job? = null
    private var searchJob: Job? = null

    init {
        viewModelScope.launch {
            settingsStore.settingsFlow.collect { newSettings ->
                val prev = _uiState.value.settings
                _uiState.update { it.copy(settings = newSettings) }
                val listOptsChanged = prev.showHidden != newSettings.showHidden ||
                    prev.sortField != newSettings.sortField ||
                    prev.sortOrder != newSettings.sortOrder ||
                    prev.dirsFirst != newSettings.dirsFirst
                if (listOptsChanged && _uiState.value.currentLocation != null) {
                    loadCurrentDirectory()
                }
            }
        }
        viewModelScope.launch {
            transferManager.completedOrigins.collect { origin ->
                if (origin == StorageOrigin.PHONE) {
                    refresh()
                }
            }
        }
        refreshAccessAndRoots()
    }

    fun refreshAccessAndRoots() {
        val direct = phoneRepo.hasDirectSharedStorageAccess()
        val roots = phoneRepo.availableRoots()
        val usage = phoneRepo.storageUsage()
        val current = _uiState.value.currentLocation
        val nextLoc = when {
            current != null && (direct || roots.any { it.id == current.treeUri }) -> current
            else -> roots.firstOrNull()?.location
        }
        _uiState.update {
            it.copy(
                hasDirectAccess = direct,
                roots = roots,
                storageUsage = usage,
                currentLocation = nextLoc,
                breadcrumbs = nextLoc?.let { loc -> phoneRepo.breadcrumbsFor(loc) }.orEmpty(),
            )
        }
        if (nextLoc != null) {
            loadDirectory(nextLoc)
        } else {
            _uiState.update { it.copy(entries = emptyList(), isLoading = false, error = null) }
        }
    }

    fun onSafTreeGranted(treeUri: Uri) {
        try {
            val root = phoneRepo.persistSafTreeUri(treeUri)
            _messages.tryEmit("Granted access to ${root.label}")
            val roots = phoneRepo.availableRoots()
            _uiState.update {
                it.copy(
                    roots = roots,
                    storageUsage = phoneRepo.storageUsage(),
                )
            }
            navigateTo(root.location)
        } catch (e: Exception) {
            _messages.tryEmit(e.message ?: "Could not access selected folder")
        }
    }

    fun removeSafRoot(treeUri: String) {
        phoneRepo.releaseSafTreeUri(treeUri)
        if (_uiState.value.currentLocation?.treeUri == treeUri) {
            _uiState.update { it.copy(currentLocation = null) }
        }
        refreshAccessAndRoots()
        _messages.tryEmit("Removed SAF folder access")
    }

    fun navigateTo(location: PhoneLocation) {
        _uiState.update {
            it.copy(
                currentLocation = location,
                breadcrumbs = phoneRepo.breadcrumbsFor(location),
                selectedIds = emptySet(),
                isSearchMode = false,
                searchQuery = "",
                searchResults = emptyList(),
            )
        }
        loadDirectory(location)
    }

    fun enterDirectory(entry: PhoneFileEntry) {
        val current = _uiState.value.currentLocation ?: return
        try {
            val next = phoneRepo.enterDirectory(current, entry)
            navigateTo(next)
        } catch (e: Exception) {
            _messages.tryEmit(e.message ?: "Cannot open folder")
        }
    }

    fun navigateUp(): Boolean {
        val current = _uiState.value.currentLocation ?: return false
        val parent = phoneRepo.parentLocation(current) ?: return false
        navigateTo(parent)
        return true
    }

    fun refresh() {
        _uiState.update { it.copy(storageUsage = phoneRepo.storageUsage()) }
        loadCurrentDirectory()
    }

    private fun loadCurrentDirectory() {
        val loc = _uiState.value.currentLocation ?: return
        loadDirectory(loc)
    }

    private fun loadDirectory(location: PhoneLocation) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val s = _uiState.value
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                val list = phoneRepo.listDirectory(
                    location = location,
                    showHidden = s.settings.showHidden,
                    sortField = s.settings.sortField,
                    sortOrder = s.settings.sortOrder,
                    dirsFirst = s.settings.dirsFirst,
                )
                _uiState.update {
                    it.copy(
                        entries = list,
                        isLoading = false,
                        error = null,
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        error = e.message ?: "Could not read folder",
                    )
                }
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
        val loc = _uiState.value.currentLocation ?: return
        if (query.isBlank()) {
            _uiState.update { it.copy(searchResults = emptyList(), isSearching = false) }
            return
        }
        searchJob = viewModelScope.launch {
            _uiState.update { it.copy(isSearching = true) }
            try {
                val results = phoneRepo.search(
                    location = loc,
                    query = query,
                    showHidden = _uiState.value.settings.showHidden,
                )
                _uiState.update { it.copy(searchResults = results, isSearching = false) }
            } catch (e: Exception) {
                _uiState.update { it.copy(isSearching = false) }
                _messages.tryEmit(e.message ?: "Search failed")
            }
        }
    }

    // ---- Selection ----

    fun toggleSelection(id: String) {
        _uiState.update { state ->
            val next = if (id in state.selectedIds) state.selectedIds - id else state.selectedIds + id
            state.copy(selectedIds = next)
        }
    }

    fun selectAll() {
        _uiState.update { state ->
            state.copy(selectedIds = state.entries.map { it.id }.toSet())
        }
    }

    fun clearSelection() {
        _uiState.update { it.copy(selectedIds = emptySet()) }
    }

    fun selectedEntries(): List<PhoneFileEntry> {
        val ids = _uiState.value.selectedIds
        return _uiState.value.entries.filter { it.id in ids }
    }

    // ---- Mutations ----

    fun createDirectory(name: String) {
        val loc = _uiState.value.currentLocation ?: return
        viewModelScope.launch {
            try {
                phoneRepo.createDirectory(loc, name)
                _messages.tryEmit("Created folder $name")
                refresh()
            } catch (e: Exception) {
                _messages.tryEmit(e.message ?: "Could not create folder")
            }
        }
    }

    fun createFile(name: String) {
        val loc = _uiState.value.currentLocation ?: return
        viewModelScope.launch {
            try {
                phoneRepo.createFile(loc, name)
                _messages.tryEmit("Created file $name")
                refresh()
            } catch (e: Exception) {
                _messages.tryEmit(e.message ?: "Could not create file")
            }
        }
    }

    fun renameEntry(entry: PhoneFileEntry, newName: String) {
        viewModelScope.launch {
            try {
                phoneRepo.rename(entry, newName)
                _messages.tryEmit("Renamed to $newName")
                clearSelection()
                refresh()
            } catch (e: Exception) {
                _messages.tryEmit(e.message ?: "Rename failed")
            }
        }
    }

    fun deleteEntries(entries: List<PhoneFileEntry>) {
        if (entries.isEmpty()) return
        viewModelScope.launch {
            var failed = 0
            for (e in entries) {
                runCatching {
                    if (!phoneRepo.delete(e)) failed++
                }.onFailure { failed++ }
            }
            clearSelection()
            refresh()
            if (failed == 0) {
                _messages.tryEmit("Deleted ${entries.size} item(s)")
            } else {
                _messages.tryEmit("Deleted with $failed error(s)")
            }
        }
    }
}
