package com.ubuntufiles.app.ui.editor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.WrapText
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ubuntufiles.app.data.ThemeMode
import com.ubuntufiles.app.ui.components.Formatters

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    viewModel: EditorViewModel,
    themeMode: ThemeMode,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    var showUnsavedDialog by remember { mutableStateOf(false) }
    var showOverflow by remember { mutableStateOf(false) }

    val isDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { snackbarHostState.showSnackbar(it) }
    }

    val attemptClose = {
        if (state.isDirty) showUnsavedDialog = true else onBack()
    }

    BackHandler(enabled = true) { attemptClose() }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = (if (state.isDirty) "● " else "") + state.fileName,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val subtitle = when (state.mode) {
                            ViewerMode.EDIT_TEXT -> "${state.language.name.lowercase()} • ${Formatters.formatBytes(state.fileSize)}"
                            ViewerMode.CHUNKED_READONLY -> "Large file (read-only window) • ${Formatters.formatBytes(state.fileSize)}"
                            ViewerMode.HEX_READONLY -> "Binary hex view • ${Formatters.formatBytes(state.fileSize)}"
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = attemptClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (state.mode == ViewerMode.EDIT_TEXT) {
                        IconButton(onClick = { viewModel.undo() }, enabled = state.canUndo) {
                            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo")
                        }
                        IconButton(onClick = { viewModel.redo() }, enabled = state.canRedo) {
                            Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo")
                        }
                        IconButton(
                            onClick = { viewModel.save() },
                            enabled = state.isDirty && !state.isSaving,
                        ) {
                            if (state.isSaving) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Default.Save, contentDescription = "Save")
                            }
                        }
                    }
                    IconButton(onClick = { viewModel.toggleSearchBar() }) {
                        Icon(Icons.Default.Search, contentDescription = "Find in file")
                    }
                    Box {
                        IconButton(onClick = { showOverflow = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "Editor options")
                        }
                        DropdownMenu(expanded = showOverflow, onDismissRequest = { showOverflow = false }) {
                            DropdownMenuItem(
                                text = { Text(if (state.wordWrap) "Disable word wrap" else "Enable word wrap") },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.WrapText, null) },
                                onClick = { showOverflow = false; viewModel.toggleWordWrap() },
                            )
                            DropdownMenuItem(
                                text = { Text("Increase font size (${state.fontSizeSp}sp)") },
                                onClick = { showOverflow = false; viewModel.adjustFontSize(1) },
                            )
                            DropdownMenuItem(
                                text = { Text("Decrease font size") },
                                onClick = { showOverflow = false; viewModel.adjustFontSize(-1) },
                            )
                            if (state.mode != ViewerMode.HEX_READONLY) {
                                DropdownMenuItem(
                                    text = { Text("Open in Hex Viewer") },
                                    onClick = { showOverflow = false; viewModel.switchToHexMode() },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Reload from disk") },
                                onClick = { showOverflow = false; viewModel.loadInitial() },
                            )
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
            if (state.showSearchBar) {
                Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = state.searchQuery,
                                onValueChange = { viewModel.setSearchQuery(it) },
                                placeholder = { Text("Find in file…") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(6.dp))
                            Button(
                                onClick = { viewModel.runServerGrep() },
                                enabled = state.searchQuery.isNotBlank() && !state.isGrepping,
                            ) {
                                Text(if (state.isGrepping) "…" else "Grep")
                            }
                            IconButton(onClick = { viewModel.toggleSearchBar() }) {
                                Icon(Icons.Default.Close, contentDescription = "Close find")
                            }
                        }
                        if (state.grepMatches.isNotEmpty()) {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 160.dp)
                                    .padding(top = 6.dp),
                            ) {
                                items(state.grepMatches) { m ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                if (state.mode != ViewerMode.EDIT_TEXT) {
                                                    viewModel.loadChunkAt(m.offset)
                                                }
                                            }
                                            .padding(vertical = 4.dp, horizontal = 4.dp),
                                    ) {
                                        Text(
                                            text = "L${m.line}: ",
                                            fontFamily = FontFamily.Monospace,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        Text(
                                            text = m.preview.trim(),
                                            fontFamily = FontFamily.Monospace,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    HorizontalDivider()
                                }
                            }
                        }
                    }
                }
            }

            if (state.mode != ViewerMode.EDIT_TEXT) {
                Surface(
                    tonalElevation = 1.dp,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = "Bytes ${Formatters.formatBytes(state.chunkOffset)} – ${Formatters.formatBytes(state.chunkNextOffset)} / ${Formatters.formatBytes(state.fileSize)}",
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { viewModel.previousChunk() },
                                enabled = state.chunkOffset > 0L && !state.isLoading,
                            ) { Text("Prev") }
                            OutlinedButton(
                                onClick = { viewModel.nextChunk() },
                                enabled = !state.eof && !state.isLoading,
                            ) { Text("Next") }
                        }
                    }
                }
            }

            when {
                state.isLoading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }

                state.error != null -> {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(state.error!!, color = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.size(12.dp))
                            Button(onClick = { viewModel.loadInitial() }) { Text("Retry") }
                        }
                    }
                }

                else -> {
                    val vScroll = rememberScrollState()
                    val hScroll = rememberScrollState()
                    val lineCount = remember(state.content) {
                        state.content.count { it == '\n' } + 1
                    }
                    val lineNumbers = remember(lineCount) {
                        (1..lineCount).joinToString("\n")
                    }
                    val textStyle = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = state.fontSizeSp.sp,
                        lineHeight = (state.fontSizeSp + 6).sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    val visualTransformation = remember(state.language, isDark, state.searchQuery, state.mode) {
                        val effectiveLang = if (state.mode == ViewerMode.HEX_READONLY) CodeLanguage.PLAIN else state.language
                        VisualTransformation { text ->
                            TransformedText(
                                SyntaxHighlighter.highlight(
                                    text = text.text,
                                    language = effectiveLang,
                                    isDark = isDark,
                                    searchQuery = state.searchQuery,
                                ),
                                OffsetMapping.Identity,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(vScroll),
                    ) {
                        if (state.mode != ViewerMode.HEX_READONLY) {
                            Box(
                                modifier = Modifier
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                                    .padding(horizontal = 8.dp, vertical = 10.dp),
                            ) {
                                Text(
                                    text = lineNumbers,
                                    style = textStyle.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
                                )
                            }
                        }

                        val editorMod = Modifier
                            .weight(1f)
                            .let { if (state.wordWrap) it else it.horizontalScroll(hScroll) }
                            .padding(horizontal = 10.dp, vertical = 10.dp)

                        BasicTextField(
                            value = state.content,
                            onValueChange = {
                                if (state.mode == ViewerMode.EDIT_TEXT) {
                                    viewModel.onContentChanged(it)
                                }
                            },
                            readOnly = state.mode != ViewerMode.EDIT_TEXT,
                            textStyle = textStyle,
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            visualTransformation = visualTransformation,
                            modifier = editorMod,
                        )
                    }
                }
            }
        }
    }

    if (showUnsavedDialog) {
        AlertDialog(
            onDismissRequest = { showUnsavedDialog = false },
            title = { Text("Unsaved changes") },
            text = { Text("You have unsaved edits in ${state.fileName}. Save before leaving?") },
            confirmButton = {
                TextButton(onClick = {
                    showUnsavedDialog = false
                    viewModel.save()
                }) { Text("Save") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        showUnsavedDialog = false
                        onBack()
                    }) { Text("Discard", color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { showUnsavedDialog = false }) { Text("Cancel") }
                }
            },
        )
    }

    if (state.externalConflict) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissConflict() },
            title = { Text("File modified externally") },
            text = {
                Text(
                    "This file was changed on disk since you opened it. " +
                        "You can reload the latest version (discarding your edits) or overwrite it with your version."
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.save(forceOverwrite = true) }) {
                    Text("Overwrite", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { viewModel.loadInitial() }) { Text("Reload") }
                    TextButton(onClick = { viewModel.dismissConflict() }) { Text("Cancel") }
                }
            },
        )
    }
}
