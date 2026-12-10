package com.ubuntufiles.app.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.ubuntufiles.app.data.FileEntry

@Composable
fun fileIconFor(entry: FileEntry): Pair<ImageVector, Color> {
    val cs = MaterialTheme.colorScheme
    if (entry.isBrokenSymlink) {
        return Icons.Default.LinkOff to cs.error
    }
    if (entry.isSymlink && entry.isDirectory) {
        return Icons.Default.FolderSpecial to cs.secondary
    }
    if (entry.isSymlink) {
        return Icons.Default.Link to cs.secondary
    }
    if (entry.isDirectory) {
        return Icons.Default.Folder to cs.primary
    }

    return fileIconForExtension(entry.extension)
}

@Composable
fun fileIconForPhone(isDirectory: Boolean, extension: String): Pair<ImageVector, Color> {
    val cs = MaterialTheme.colorScheme
    if (isDirectory) {
        return Icons.Default.Folder to cs.primary
    }
    return fileIconForExtension(extension)
}

@Composable
private fun fileIconForExtension(extension: String): Pair<ImageVector, Color> {
    val cs = MaterialTheme.colorScheme
    val ext = extension.lowercase()
    return when (ext) {
        "sh", "bash", "zsh", "fish", "csh" ->
            Icons.Default.Terminal to Color(0xFF2E7D32)
        "kt", "kts", "java", "py", "js", "jsx", "ts", "tsx", "c", "h", "cpp", "hpp",
        "rs", "go", "rb", "php", "swift", "dart", "lua", "pl", "r", "scala", "html", "css", "scss" ->
            Icons.Default.Code to Color(0xFF1565C0)
        "json", "yaml", "yml", "toml", "ini", "conf", "cfg", "env", "properties", "xml", "service" ->
            Icons.Default.Settings to Color(0xFF6A1B9A)
        "md", "txt", "log", "csv", "tsv", "rst" ->
            Icons.Default.Description to cs.onSurfaceVariant
        "png", "jpg", "jpeg", "gif", "webp", "bmp", "svg", "ico", "heic" ->
            Icons.Default.Image to Color(0xFF00838F)
        "mp3", "wav", "ogg", "flac", "aac", "m4a", "opus" ->
            Icons.Default.AudioFile to Color(0xFFC2185B)
        "mp4", "mkv", "avi", "mov", "webm", "wmv" ->
            Icons.Default.VideoFile to Color(0xFFD84315)
        "zip", "tar", "gz", "tgz", "bz2", "xz", "7z", "rar", "deb", "rpm", "apk" ->
            Icons.Default.Archive to Color(0xFFEF6C00)
        "pdf" ->
            Icons.Default.PictureAsPdf to Color(0xFFC62828)
        "db", "sqlite", "sqlite3", "sql" ->
            Icons.Default.Storage to Color(0xFF4527A0)
        else ->
            Icons.AutoMirrored.Filled.InsertDriveFile to cs.onSurfaceVariant
    }
}
