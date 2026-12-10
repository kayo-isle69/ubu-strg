package com.ubuntufiles.app.data.phone

import com.ubuntufiles.app.data.SortField
import com.ubuntufiles.app.data.SortOrder
import java.io.File

enum class StorageOrigin(val label: String) {
    PHONE("Phone Storage"),
    UBUNTU("Ubuntu Storage"),
}

enum class PhoneBackend {
    DIRECT_SHARED,
    SAF_TREE,
}

data class PhoneLocation(
    val backend: PhoneBackend,
    val id: String,
    val treeUri: String? = null,
    val displayPath: String,
    val label: String,
    val breadcrumbTrail: List<PhoneLocation> = emptyList(),
)

data class PhoneFileEntry(
    val id: String,
    val name: String,
    val isDirectory: Boolean,
    val size: Long = 0L,
    val lastModifiedMs: Long = 0L,
    val mimeType: String = "",
    val extension: String = "",
    val hidden: Boolean = false,
    val writable: Boolean = true,
    val backend: PhoneBackend,
    val treeUri: String? = null,
    val displayPath: String = name,
) {
    val lastModifiedEpochSeconds: Double
        get() = if (lastModifiedMs > 0L) lastModifiedMs / 1000.0 else 0.0
}

data class PhoneStorageRoot(
    val id: String,
    val label: String,
    val subtitle: String,
    val location: PhoneLocation,
    val isSaf: Boolean,
)

data class PhoneStorageUsage(
    val total: Long,
    val used: Long,
    val free: Long,
)

data class PhoneWalkItem(
    val relPath: String,
    val entry: PhoneFileEntry,
)

data class PhoneWalkResult(
    val items: List<PhoneWalkItem>,
    val totalBytes: Long,
    val totalFiles: Int,
    val totalDirs: Int,
)

/**
 * Pure path, restriction, naming, and sorting helpers for Android Phone Storage.
 */
object PhonePathUtils {

    private val RESTRICTED_SHARED_SEGMENTS = setOf(
        "android/data",
        "android/obb",
    )

    private val RESTRICTED_SYSTEM_PREFIXES = listOf(
        "/data/data",
        "/data/user",
        "/system",
        "/vendor",
        "/product",
        "/proc",
        "/sys",
        "/dev",
    )

    /**
     * Returns true if [absolutePath] refers to Android private app data or protected system paths
     * that Android restricts under Scoped Storage / SELinux.
     */
    fun isRestrictedAndroidPath(absolutePath: String, sharedStorageRoot: String = "/storage/emulated/0"): Boolean {
        val norm = absolutePath.replace('\\', '/').trimEnd('/')
        if (norm.isEmpty()) return true
        val lower = norm.lowercase()
        for (prefix in RESTRICTED_SYSTEM_PREFIXES) {
            if (lower == prefix || lower.startsWith("$prefix/")) return true
        }
        val normRoot = sharedStorageRoot.replace('\\', '/').trimEnd('/').lowercase()
        if (lower.startsWith("$normRoot/")) {
            val rel = lower.removePrefix("$normRoot/")
            for (seg in RESTRICTED_SHARED_SEGMENTS) {
                if (rel == seg || rel.startsWith("$seg/")) return true
            }
        }
        return false
    }

    /**
     * Ensures [candidate] stays strictly inside [sharedStorageRoot] (no escaping into system roots).
     */
    fun isWithinSharedStorage(candidate: File, sharedStorageRoot: File): Boolean {
        val rootPath = runCatching { sharedStorageRoot.canonicalPath }.getOrDefault(sharedStorageRoot.absolutePath)
        val candPath = runCatching { candidate.canonicalPath }.getOrDefault(candidate.absolutePath)
        return candPath == rootPath || candPath.startsWith("$rootPath/")
    }

    fun extensionOf(name: String, isDirectory: Boolean): String {
        if (isDirectory) return ""
        val base = if (name.startsWith(".")) name.substring(1) else name
        val dot = base.lastIndexOf('.')
        return if (dot <= 0 || dot == base.lastIndex) "" else base.substring(dot + 1).lowercase()
    }

    fun uniqueFileName(existingNames: Set<String>, desiredName: String): String {
        if (desiredName !in existingNames) return desiredName
        val (stem, ext) = splitStemAndExtension(desiredName)
        for (i in 1..10_000) {
            val candidate = "$stem ($i)$ext"
            if (candidate !in existingNames) return candidate
        }
        return "${stem}_${System.currentTimeMillis()}$ext"
    }

    fun splitStemAndExtension(name: String): Pair<String, String> {
        if (name.startsWith(".") && name.indexOf('.', 1) == -1) {
            return name to ""
        }
        val searchBase = name.trimStart('.')
        val dot = searchBase.lastIndexOf('.')
        if (dot <= 0) return name to ""
        val actualDot = name.length - (searchBase.length - dot)
        var stem = name.substring(0, actualDot)
        var ext = name.substring(actualDot)
        if (stem.endsWith(".tar", ignoreCase = true)) {
            ext = stem.substring(stem.length - 4) + ext
            stem = stem.substring(0, stem.length - 4)
        }
        return stem to ext
    }

    fun formatSharedDisplayPath(sharedRootPath: String, absolutePath: String): String {
        val normRoot = sharedRootPath.trimEnd('/')
        val normPath = absolutePath.trimEnd('/')
        if (normPath == normRoot || !normPath.startsWith("$normRoot/")) {
            return "Internal Storage"
        }
        val rel = normPath.removePrefix("$normRoot/")
        return "Internal Storage/$rel"
    }

    fun sortPhoneEntries(
        entries: List<PhoneFileEntry>,
        sortField: SortField,
        sortOrder: SortOrder,
        dirsFirst: Boolean,
    ): List<PhoneFileEntry> {
        val baseComparator = Comparator<PhoneFileEntry> { a, b ->
            val cmp = when (sortField) {
                SortField.NAME -> naturalCompare(a.name, b.name)
                SortField.SIZE -> a.size.compareTo(b.size)
                SortField.MTIME -> a.lastModifiedMs.compareTo(b.lastModifiedMs)
                SortField.TYPE -> {
                    val extCmp = a.extension.compareTo(b.extension, ignoreCase = true)
                    if (extCmp != 0) extCmp else naturalCompare(a.name, b.name)
                }
            }
            if (sortOrder == SortOrder.DESC) -cmp else cmp
        }
        val comparator = if (dirsFirst) {
            Comparator<PhoneFileEntry> { a, b ->
                when {
                    a.isDirectory && !b.isDirectory -> -1
                    !a.isDirectory && b.isDirectory -> 1
                    else -> baseComparator.compare(a, b)
                }
            }
        } else {
            baseComparator
        }
        return entries.sortedWith(comparator)
    }

    fun naturalCompare(a: String, b: String): Int {
        var i = 0
        var j = 0
        val la = a.length
        val lb = b.length
        while (i < la && j < lb) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                var na = 0L
                while (i < la && a[i].isDigit()) {
                    na = (na * 10L + (a[i] - '0')).coerceAtMost(Long.MAX_VALUE / 10)
                    i++
                }
                var nb = 0L
                while (j < lb && b[j].isDigit()) {
                    nb = (nb * 10L + (b[j] - '0')).coerceAtMost(Long.MAX_VALUE / 10)
                    j++
                }
                if (na != nb) return na.compareTo(nb)
            } else {
                val cmp = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (cmp != 0) return cmp
                i++
                j++
            }
        }
        return (la - i).compareTo(lb - j)
    }
}
