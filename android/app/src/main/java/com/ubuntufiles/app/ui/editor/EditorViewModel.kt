package com.ubuntufiles.app.ui.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ubuntufiles.app.data.BridgeApiClient
import com.ubuntufiles.app.data.BridgeApiException
import com.ubuntufiles.app.data.GrepMatch
import com.ubuntufiles.app.data.SettingsStore
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ViewerMode {
    EDIT_TEXT,
    CHUNKED_READONLY,
    HEX_READONLY,
}

data class EditorUiState(
    val path: String = "",
    val fileName: String = "",
    val language: CodeLanguage = CodeLanguage.PLAIN,
    val mode: ViewerMode = ViewerMode.EDIT_TEXT,
    val content: String = "",
    val originalContent: String = "",
    val mtimeNs: String? = null,
    val fileSize: Long = 0L,
    val chunkOffset: Long = 0L,
    val chunkNextOffset: Long = 0L,
    val eof: Boolean = true,
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val error: String? = null,
    val externalConflict: Boolean = false,
    val searchQuery: String = "",
    val showSearchBar: Boolean = false,
    val grepMatches: List<GrepMatch> = emptyList(),
    val isGrepping: Boolean = false,
    val wordWrap: Boolean = false,
    val fontSizeSp: Int = 13,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
) {
    val isDirty: Boolean
        get() = mode == ViewerMode.EDIT_TEXT && content != originalContent
}

class EditorViewModel(
    private val filePath: String,
    private val api: BridgeApiClient,
    private val settingsStore: SettingsStore,
) : ViewModel() {

    companion object {
        private const val MAX_EDITABLE_BYTES = 1024L * 1024L // 1 MB
        private const val TEXT_CHUNK_BYTES = 128L * 1024L    // 128 KB
        private const val HEX_CHUNK_BYTES = 32L * 1024L      // 32 KB
        private const val MAX_UNDO_DEPTH = 40
    }

    private val _uiState = MutableStateFlow(
        EditorUiState(
            path = filePath,
            fileName = filePath.substringAfterLast('/').ifEmpty { filePath },
            language = SyntaxHighlighter.detectLanguage(filePath.substringAfterLast('/')),
        )
    )
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()
    private val chunkHistory = ArrayDeque<Long>()

    init {
        viewModelScope.launch {
            val prefs = settingsStore.current()
            _uiState.update {
                it.copy(wordWrap = prefs.editorWordWrap, fontSizeSp = prefs.editorFontSizeSp)
            }
            loadInitial()
        }
    }

    fun loadInitial() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null, externalConflict = false) }
            try {
                val probe = api.readRange(
                    path = filePath,
                    offset = 0L,
                    length = TEXT_CHUNK_BYTES,
                    alignLines = true,
                    format = "text",
                )
                undoStack.clear()
                redoStack.clear()
                chunkHistory.clear()

                when {
                    probe.binary -> {
                        val hex = api.readRange(
                            path = filePath,
                            offset = 0L,
                            length = HEX_CHUNK_BYTES,
                            alignLines = false,
                            format = "hex",
                        )
                        _uiState.update {
                            it.copy(
                                mode = ViewerMode.HEX_READONLY,
                                content = hex.text,
                                originalContent = hex.text,
                                mtimeNs = hex.mtimeNs,
                                fileSize = hex.size,
                                chunkOffset = hex.offset,
                                chunkNextOffset = hex.nextOffset,
                                eof = hex.eof,
                                isLoading = false,
                            )
                        }
                    }

                    probe.size > MAX_EDITABLE_BYTES -> {
                        _uiState.update {
                            it.copy(
                                mode = ViewerMode.CHUNKED_READONLY,
                                content = probe.text,
                                originalContent = probe.text,
                                mtimeNs = probe.mtimeNs,
                                fileSize = probe.size,
                                chunkOffset = probe.offset,
                                chunkNextOffset = probe.nextOffset,
                                eof = probe.eof,
                                isLoading = false,
                            )
                        }
                    }

                    else -> {
                        val full = if (probe.eof) {
                            probe
                        } else {
                            api.readRange(
                                path = filePath,
                                offset = 0L,
                                length = probe.size.coerceAtLeast(1L),
                                alignLines = false,
                                format = "text",
                            )
                        }
                        _uiState.update {
                            it.copy(
                                mode = ViewerMode.EDIT_TEXT,
                                content = full.text,
                                originalContent = full.text,
                                mtimeNs = full.mtimeNs,
                                fileSize = full.size,
                                chunkOffset = 0L,
                                chunkNextOffset = full.size,
                                eof = true,
                                isLoading = false,
                                canUndo = false,
                                canRedo = false,
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, error = e.message ?: "Failed to open file")
                }
            }
        }
    }

    fun loadChunkAt(offset: Long, recordHistory: Boolean = true) {
        val s = _uiState.value
        val format = if (s.mode == ViewerMode.HEX_READONLY) "hex" else "text"
        val length = if (s.mode == ViewerMode.HEX_READONLY) HEX_CHUNK_BYTES else TEXT_CHUNK_BYTES
        if (recordHistory) {
            chunkHistory.addLast(s.chunkOffset)
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                val resp = api.readRange(
                    path = filePath,
                    offset = offset.coerceAtLeast(0L),
                    length = length,
                    alignLines = format == "text",
                    format = format,
                )
                _uiState.update {
                    it.copy(
                        content = resp.text,
                        originalContent = resp.text,
                        fileSize = resp.size,
                        chunkOffset = resp.offset,
                        chunkNextOffset = resp.nextOffset,
                        eof = resp.eof,
                        isLoading = false,
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoading = false, error = e.message ?: "Failed to read chunk") }
            }
        }
    }

    fun nextChunk() {
        val s = _uiState.value
        if (!s.eof) loadChunkAt(s.chunkNextOffset, recordHistory = true)
    }

    fun previousChunk() {
        val prev = if (chunkHistory.isNotEmpty()) {
            chunkHistory.removeLast()
        } else {
            val step = if (_uiState.value.mode == ViewerMode.HEX_READONLY) HEX_CHUNK_BYTES else TEXT_CHUNK_BYTES
            (_uiState.value.chunkOffset - step).coerceAtLeast(0L)
        }
        loadChunkAt(prev, recordHistory = false)
    }

    fun switchToHexMode() {
        _uiState.update { it.copy(mode = ViewerMode.HEX_READONLY) }
        chunkHistory.clear()
        loadChunkAt(0L, recordHistory = false)
    }

    fun onContentChanged(newText: String) {
        val current = _uiState.value.content
        if (newText == current) return
        if (undoStack.size >= MAX_UNDO_DEPTH) undoStack.removeFirst()
        undoStack.addLast(current)
        redoStack.clear()
        _uiState.update {
            it.copy(
                content = newText,
                canUndo = undoStack.isNotEmpty(),
                canRedo = false,
            )
        }
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        val prev = undoStack.removeLast()
        redoStack.addLast(_uiState.value.content)
        _uiState.update {
            it.copy(
                content = prev,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
            )
        }
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        val next = redoStack.removeLast()
        undoStack.addLast(_uiState.value.content)
        _uiState.update {
            it.copy(
                content = next,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
            )
        }
    }

    fun save(forceOverwrite: Boolean = false) {
        val s = _uiState.value
        if (s.mode != ViewerMode.EDIT_TEXT || s.isSaving) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true, externalConflict = false) }
            try {
                val entry = api.saveTextFile(
                    path = filePath,
                    content = s.content,
                    expectedMtimeNs = if (forceOverwrite) null else s.mtimeNs,
                    onConflict = if (forceOverwrite) "overwrite" else "fail",
                )
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        originalContent = s.content,
                        mtimeNs = entry.mtimeNs,
                        fileSize = entry.size,
                        externalConflict = false,
                    )
                }
                _messages.tryEmit("Saved ${entry.name}")
            } catch (e: BridgeApiException) {
                if (e.isModifiedConflict) {
                    _uiState.update { it.copy(isSaving = false, externalConflict = true) }
                } else {
                    _uiState.update { it.copy(isSaving = false) }
                    _messages.tryEmit(e.message)
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isSaving = false) }
                _messages.tryEmit(e.message ?: "Save failed")
            }
        }
    }

    fun dismissConflict() {
        _uiState.update { it.copy(externalConflict = false) }
    }

    fun toggleSearchBar() {
        _uiState.update {
            it.copy(
                showSearchBar = !it.showSearchBar,
                searchQuery = if (it.showSearchBar) "" else it.searchQuery,
                grepMatches = if (it.showSearchBar) emptyList() else it.grepMatches,
            )
        }
    }

    fun setSearchQuery(q: String) {
        _uiState.update { it.copy(searchQuery = q) }
    }

    fun runServerGrep() {
        val q = _uiState.value.searchQuery.trim()
        if (q.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isGrepping = true) }
            try {
                val resp = api.grep(filePath, q)
                _uiState.update { it.copy(grepMatches = resp.matches, isGrepping = false) }
                if (resp.matches.isEmpty()) {
                    _messages.tryEmit("No matches found in file")
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isGrepping = false) }
                _messages.tryEmit(e.message ?: "Search failed")
            }
        }
    }

    fun toggleWordWrap() {
        val next = !_uiState.value.wordWrap
        _uiState.update { it.copy(wordWrap = next) }
        viewModelScope.launch {
            settingsStore.updateEditorPrefs(next, _uiState.value.fontSizeSp)
        }
    }

    fun adjustFontSize(delta: Int) {
        val next = (_uiState.value.fontSizeSp + delta).coerceIn(10, 24)
        _uiState.update { it.copy(fontSizeSp = next) }
        viewModelScope.launch {
            settingsStore.updateEditorPrefs(_uiState.value.wordWrap, next)
        }
    }
}
