package com.ubuntufiles.app.ui.components

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow

object Formatters {
    private val dateFormatter = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

    fun formatBytes(bytes: Long): String {
        if (bytes < 0) return "—"
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB", "PB")
        val exp = (ln(bytes.toDouble()) / ln(1024.0)).toInt().coerceAtMost(units.size)
        val value = bytes / 1024.0.pow(exp.toDouble())
        return String.format(Locale.US, "%.1f %s", value, units[exp - 1])
    }

    fun formatSpeed(bytesPerSecond: Long): String {
        if (bytesPerSecond <= 0L) return "—"
        return "${formatBytes(bytesPerSecond)}/s"
    }

    fun formatTimestamp(epochSeconds: Double): String {
        if (epochSeconds <= 0.0) return "—"
        return synchronized(dateFormatter) {
            dateFormatter.format(Date((epochSeconds * 1000.0).toLong()))
        }
    }

    fun joinPath(dir: String, name: String): String {
        val cleanName = name.trimStart('/')
        return if (dir == "/" || dir.isEmpty()) "/$cleanName" else "${dir.trimEnd('/')}/$cleanName"
    }

    fun parentPath(path: String): String {
        val normalized = path.trimEnd('/')
        if (normalized.isEmpty() || normalized == "/") return "/"
        val idx = normalized.lastIndexOf('/')
        return if (idx <= 0) "/" else normalized.substring(0, idx)
    }

    fun breadcrumbs(path: String): List<Pair<String, String>> {
        val result = mutableListOf("/" to "/")
        val clean = path.trim('/')
        if (clean.isEmpty()) return result
        val acc = StringBuilder()
        for (segment in clean.split('/')) {
            if (segment.isEmpty()) continue
            acc.append('/').append(segment)
            result.add(segment to acc.toString())
        }
        return result
    }
}
