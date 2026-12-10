package com.ubuntufiles.app.data.phone

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.core.content.ContextCompat
import com.ubuntufiles.app.data.SortField
import com.ubuntufiles.app.data.SortOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CancellationException

class PhoneStorageException(message: String, cause: Throwable? = null) : IOException(message, cause)

class PhoneStorageRepository(private val context: Context) {

    private val resolver get() = context.contentResolver

    private val sharedRootFile: File
        get() = Environment.getExternalStorageDirectory()

    // ---- Permissions & Access ----

    fun hasDirectSharedStorageAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            val read = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
            val write = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
            read && write
        }
    }

    fun needsManageAllFilesSettings(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    fun createAllFilesAccessIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        }
    }

    fun persistSafTreeUri(treeUri: Uri): PhoneStorageRoot {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching {
            resolver.takePersistableUriPermission(treeUri, flags)
        }.onFailure {
            // Some providers only grant read permission.
            runCatching {
                resolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        return buildSafRoot(treeUri)
    }

    fun releaseSafTreeUri(treeUriString: String) {
        val uri = Uri.parse(treeUriString)
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { resolver.releasePersistableUriPermission(uri, flags) }
    }

    fun persistedSafRoots(): List<PhoneStorageRoot> {
        return resolver.persistedUriPermissions
            .filter { it.isReadPermission }
            .mapNotNull { perm ->
                val uri = perm.uri
                if (DocumentsContract.isTreeUri(uri)) {
                    runCatching { buildSafRoot(uri) }.getOrNull()
                } else {
                    null
                }
            }
    }

    private fun buildSafRoot(treeUri: Uri): PhoneStorageRoot {
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        val displayName = queryDocumentDisplayName(docUri)
            ?: docId.substringAfterLast(':').substringAfterLast('/').ifBlank { "Shared Folder" }
        val location = PhoneLocation(
            backend = PhoneBackend.SAF_TREE,
            id = docUri.toString(),
            treeUri = treeUri.toString(),
            displayPath = displayName,
            label = displayName,
            breadcrumbTrail = emptyList(),
        )
        return PhoneStorageRoot(
            id = treeUri.toString(),
            label = displayName,
            subtitle = "SAF Folder",
            location = location,
            isSaf = true,
        )
    }

    fun availableRoots(): List<PhoneStorageRoot> {
        val roots = mutableListOf<PhoneStorageRoot>()
        if (hasDirectSharedStorageAccess()) {
            val base = sharedRootFile
            roots += PhoneStorageRoot(
                id = base.absolutePath,
                label = "Internal Storage",
                subtitle = base.absolutePath,
                location = directLocation(base),
                isSaf = false,
            )
            val standardFolders = listOf(
                Environment.DIRECTORY_DOWNLOADS to "Download",
                Environment.DIRECTORY_DOCUMENTS to "Documents",
                Environment.DIRECTORY_PICTURES to "Pictures",
                Environment.DIRECTORY_MOVIES to "Movies",
                Environment.DIRECTORY_DCIM to "DCIM",
                Environment.DIRECTORY_MUSIC to "Music",
            )
            for ((dirName, label) in standardFolders) {
                val f = File(base, dirName)
                if (f.exists() && f.isDirectory) {
                    roots += PhoneStorageRoot(
                        id = f.absolutePath,
                        label = label,
                        subtitle = "Internal Storage/$dirName",
                        location = directLocation(f),
                        isSaf = false,
                    )
                }
            }
        }
        roots += persistedSafRoots()
        return roots
    }

    fun defaultLocation(): PhoneLocation? = availableRoots().firstOrNull()?.location

    fun storageUsage(): PhoneStorageUsage? = runCatching {
        val stat = StatFs(sharedRootFile.path)
        val total = stat.totalBytes
        val free = stat.availableBytes
        PhoneStorageUsage(total = total, used = (total - free).coerceAtLeast(0L), free = free)
    }.getOrNull()

    private fun directLocation(dir: File): PhoneLocation {
        val rootPath = sharedRootFile.absolutePath
        val display = PhonePathUtils.formatSharedDisplayPath(rootPath, dir.absolutePath)
        val label = if (dir.absolutePath == rootPath) "Internal Storage" else dir.name
        return PhoneLocation(
            backend = PhoneBackend.DIRECT_SHARED,
            id = dir.absolutePath,
            treeUri = null,
            displayPath = display,
            label = label,
            breadcrumbTrail = emptyList(),
        )
    }

    // ---- Navigation ----

    fun enterDirectory(current: PhoneLocation, entry: PhoneFileEntry): PhoneLocation {
        if (!entry.isDirectory) {
            throw PhoneStorageException("${entry.name} is not a directory")
        }
        return when (entry.backend) {
            PhoneBackend.DIRECT_SHARED -> {
                val target = File(entry.id)
                validateDirectAccess(target)
                directLocation(target)
            }
            PhoneBackend.SAF_TREE -> {
                val nextTrail = current.breadcrumbTrail + current.copy(breadcrumbTrail = emptyList())
                PhoneLocation(
                    backend = PhoneBackend.SAF_TREE,
                    id = entry.id,
                    treeUri = entry.treeUri ?: current.treeUri,
                    displayPath = "${current.displayPath}/${entry.name}",
                    label = entry.name,
                    breadcrumbTrail = nextTrail,
                )
            }
        }
    }

    fun parentLocation(current: PhoneLocation): PhoneLocation? {
        return when (current.backend) {
            PhoneBackend.DIRECT_SHARED -> {
                val rootPath = sharedRootFile.absolutePath.trimEnd('/')
                val curFile = File(current.id)
                if (curFile.absolutePath.trimEnd('/') == rootPath) return null
                val parent = curFile.parentFile ?: return null
                if (!PhonePathUtils.isWithinSharedStorage(parent, sharedRootFile)) return null
                directLocation(parent)
            }
            PhoneBackend.SAF_TREE -> {
                if (current.breadcrumbTrail.isEmpty()) return null
                val prev = current.breadcrumbTrail.last()
                prev.copy(breadcrumbTrail = current.breadcrumbTrail.dropLast(1))
            }
        }
    }

    fun breadcrumbsFor(current: PhoneLocation): List<PhoneLocation> {
        return when (current.backend) {
            PhoneBackend.DIRECT_SHARED -> {
                val root = sharedRootFile
                val rootPath = root.absolutePath.trimEnd('/')
                val curPath = current.id.trimEnd('/')
                val crumbs = mutableListOf(directLocation(root))
                if (curPath.startsWith("$rootPath/")) {
                    val rel = curPath.removePrefix("$rootPath/")
                    var acc = root
                    for (seg in rel.split('/').filter { it.isNotEmpty() }) {
                        acc = File(acc, seg)
                        crumbs += directLocation(acc)
                    }
                }
                crumbs
            }
            PhoneBackend.SAF_TREE -> {
                val result = mutableListOf<PhoneLocation>()
                val trail = current.breadcrumbTrail
                for (i in trail.indices) {
                    result += trail[i].copy(breadcrumbTrail = trail.take(i))
                }
                result += current
                result
            }
        }
    }

    // ---- Listing & Search ----

    suspend fun listDirectory(
        location: PhoneLocation,
        showHidden: Boolean = true,
        sortField: SortField = SortField.NAME,
        sortOrder: SortOrder = SortOrder.ASC,
        dirsFirst: Boolean = true,
        filter: String = "",
    ): List<PhoneFileEntry> = withContext(Dispatchers.IO) {
        val raw = when (location.backend) {
            PhoneBackend.DIRECT_SHARED -> listDirect(location)
            PhoneBackend.SAF_TREE -> listSaf(location)
        }
        val needle = filter.trim().lowercase()
        val filtered = raw.filter { entry ->
            (showHidden || !entry.hidden) &&
                (needle.isEmpty() || entry.name.lowercase().contains(needle))
        }
        PhonePathUtils.sortPhoneEntries(filtered, sortField, sortOrder, dirsFirst)
    }

    private fun validateDirectAccess(file: File) {
        if (!hasDirectSharedStorageAccess()) {
            throw PhoneStorageException("Shared storage permission is not granted.")
        }
        if (!PhonePathUtils.isWithinSharedStorage(file, sharedRootFile)) {
            throw PhoneStorageException("Access outside Android shared storage is not permitted.")
        }
        if (PhonePathUtils.isRestrictedAndroidPath(file.absolutePath, sharedRootFile.absolutePath)) {
            throw PhoneStorageException(
                "Android restricts access to private app directories (Android/data, Android/obb) and system folders."
            )
        }
    }

    private fun listDirect(location: PhoneLocation): List<PhoneFileEntry> {
        val dir = File(location.id)
        validateDirectAccess(dir)
        if (!dir.exists() || !dir.isDirectory) {
            throw PhoneStorageException("Folder not found: ${location.displayPath}")
        }
        val children = dir.listFiles()
            ?: throw PhoneStorageException("Cannot read folder: ${location.displayPath}")
        val rootPath = sharedRootFile.absolutePath
        return children.mapNotNull { file ->
            if (PhonePathUtils.isRestrictedAndroidPath(file.absolutePath, rootPath)) {
                return@mapNotNull null
            }
            fileToEntry(file)
        }
    }

    private fun fileToEntry(file: File): PhoneFileEntry {
        val isDir = file.isDirectory
        val name = file.name
        val ext = PhonePathUtils.extensionOf(name, isDir)
        val mime = if (isDir) DocumentsContract.Document.MIME_TYPE_DIR else guessMimeType(name)
        return PhoneFileEntry(
            id = file.absolutePath,
            name = name,
            isDirectory = isDir,
            size = if (isDir) 0L else file.length(),
            lastModifiedMs = file.lastModified(),
            mimeType = mime,
            extension = ext,
            hidden = name.startsWith("."),
            writable = file.canWrite(),
            backend = PhoneBackend.DIRECT_SHARED,
            treeUri = null,
            displayPath = PhonePathUtils.formatSharedDisplayPath(sharedRootFile.absolutePath, file.absolutePath),
        )
    }

    private fun listSaf(location: PhoneLocation): List<PhoneFileEntry> {
        val treeUri = Uri.parse(
            location.treeUri ?: throw PhoneStorageException("Missing SAF tree URI")
        )
        val parentDocUri = Uri.parse(location.id)
        val parentDocId = DocumentsContract.getDocumentId(parentDocUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)

        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_FLAGS,
        )
        val results = mutableListOf<PhoneFileEntry>()
        val cursor = resolver.query(childrenUri, projection, null, null, null)
            ?: throw PhoneStorageException("Cannot query SAF folder: ${location.displayPath}")
        cursor.use { c ->
            val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val mtimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            val flagsIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS)

            while (c.moveToNext()) {
                val docId = if (idIdx >= 0) c.getString(idIdx) else continue
                val name = (if (nameIdx >= 0) c.getString(nameIdx) else null) ?: docId
                val mime = (if (mimeIdx >= 0) c.getString(mimeIdx) else null) ?: ""
                val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                val size = if (!isDir && sizeIdx >= 0 && !c.isNull(sizeIdx)) c.getLong(sizeIdx) else 0L
                val mtime = if (mtimeIdx >= 0 && !c.isNull(mtimeIdx)) c.getLong(mtimeIdx) else 0L
                val flags = if (flagsIdx >= 0 && !c.isNull(flagsIdx)) c.getInt(flagsIdx) else 0
                val writable = (flags and DocumentsContract.Document.FLAG_SUPPORTS_WRITE) != 0 ||
                    (flags and DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE) != 0
                val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                results += PhoneFileEntry(
                    id = childUri.toString(),
                    name = name,
                    isDirectory = isDir,
                    size = size,
                    lastModifiedMs = mtime,
                    mimeType = mime,
                    extension = PhonePathUtils.extensionOf(name, isDir),
                    hidden = name.startsWith("."),
                    writable = writable,
                    backend = PhoneBackend.SAF_TREE,
                    treeUri = location.treeUri,
                    displayPath = "${location.displayPath}/$name",
                )
            }
        }
        return results
    }

    suspend fun search(
        location: PhoneLocation,
        query: String,
        showHidden: Boolean = true,
        maxResults: Int = 200,
    ): List<PhoneFileEntry> = withContext(Dispatchers.IO) {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return@withContext emptyList()
        val matches = mutableListOf<PhoneFileEntry>()
        val queue = ArrayDeque<PhoneLocation>()
        queue.add(location)
        var scanned = 0
        val maxScan = 10_000
        while (queue.isNotEmpty() && matches.size < maxResults && scanned < maxScan) {
            val dir = queue.removeFirst()
            val children = runCatching {
                when (dir.backend) {
                    PhoneBackend.DIRECT_SHARED -> listDirect(dir)
                    PhoneBackend.SAF_TREE -> listSaf(dir)
                }
            }.getOrDefault(emptyList())
            for (child in children) {
                scanned++
                if (!showHidden && child.hidden) continue
                if (child.name.lowercase().contains(needle)) {
                    matches += child
                    if (matches.size >= maxResults) break
                }
                if (child.isDirectory && scanned < maxScan) {
                    runCatching { enterDirectory(dir, child) }.onSuccess { queue.add(it) }
                }
            }
        }
        matches
    }

    // ---- Mutations ----

    suspend fun findChild(parent: PhoneLocation, name: String): PhoneFileEntry? = withContext(Dispatchers.IO) {
        when (parent.backend) {
            PhoneBackend.DIRECT_SHARED -> {
                val file = File(parent.id, name)
                if (file.exists()) fileToEntry(file) else null
            }
            PhoneBackend.SAF_TREE -> {
                listSaf(parent).firstOrNull { it.name == name }
            }
        }
    }

    suspend fun createDirectory(
        parent: PhoneLocation,
        name: String,
        existOk: Boolean = false,
    ): PhoneFileEntry = withContext(Dispatchers.IO) {
        val clean = sanitizeName(name)
        when (parent.backend) {
            PhoneBackend.DIRECT_SHARED -> {
                val dir = File(parent.id, clean)
                validateDirectAccess(dir)
                if (dir.exists()) {
                    if (existOk && dir.isDirectory) return@withContext fileToEntry(dir)
                    throw PhoneStorageException("Folder '$clean' already exists")
                }
                if (!dir.mkdir()) {
                    throw PhoneStorageException("Could not create folder '$clean'")
                }
                fileToEntry(dir)
            }
            PhoneBackend.SAF_TREE -> {
                val existing = listSaf(parent).firstOrNull { it.name == clean }
                if (existing != null) {
                    if (existOk && existing.isDirectory) return@withContext existing
                    throw PhoneStorageException("Folder '$clean' already exists")
                }
                val parentUri = Uri.parse(parent.id)
                val createdUri = DocumentsContract.createDocument(
                    resolver,
                    parentUri,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    clean,
                ) ?: throw PhoneStorageException("Could not create folder '$clean' via SAF")
                PhoneFileEntry(
                    id = createdUri.toString(),
                    name = clean,
                    isDirectory = true,
                    size = 0L,
                    lastModifiedMs = System.currentTimeMillis(),
                    mimeType = DocumentsContract.Document.MIME_TYPE_DIR,
                    extension = "",
                    hidden = clean.startsWith("."),
                    writable = true,
                    backend = PhoneBackend.SAF_TREE,
                    treeUri = parent.treeUri,
                    displayPath = "${parent.displayPath}/$clean",
                )
            }
        }
    }

    suspend fun ensureDirectoryPath(
        root: PhoneLocation,
        relativeDirPath: String,
    ): PhoneLocation = withContext(Dispatchers.IO) {
        val segments = relativeDirPath.split('/').filter { it.isNotBlank() && it != "." && it != ".." }
        var current = root
        for (seg in segments) {
            val childEntry = createDirectory(current, seg, existOk = true)
            current = enterDirectory(current, childEntry)
        }
        current
    }

    suspend fun createFile(parent: PhoneLocation, name: String): PhoneFileEntry = withContext(Dispatchers.IO) {
        val clean = sanitizeName(name)
        when (parent.backend) {
            PhoneBackend.DIRECT_SHARED -> {
                val file = File(parent.id, clean)
                validateDirectAccess(file)
                if (file.exists()) throw PhoneStorageException("File '$clean' already exists")
                if (!file.createNewFile()) throw PhoneStorageException("Could not create file '$clean'")
                fileToEntry(file)
            }
            PhoneBackend.SAF_TREE -> {
                val existing = listSaf(parent).firstOrNull { it.name == clean }
                if (existing != null) throw PhoneStorageException("File '$clean' already exists")
                val parentUri = Uri.parse(parent.id)
                val mime = guessMimeType(clean)
                val createdUri = DocumentsContract.createDocument(resolver, parentUri, mime, clean)
                    ?: throw PhoneStorageException("Could not create file '$clean' via SAF")
                PhoneFileEntry(
                    id = createdUri.toString(),
                    name = clean,
                    isDirectory = false,
                    size = 0L,
                    lastModifiedMs = System.currentTimeMillis(),
                    mimeType = mime,
                    extension = PhonePathUtils.extensionOf(clean, false),
                    hidden = clean.startsWith("."),
                    writable = true,
                    backend = PhoneBackend.SAF_TREE,
                    treeUri = parent.treeUri,
                    displayPath = "${parent.displayPath}/$clean",
                )
            }
        }
    }

    suspend fun rename(entry: PhoneFileEntry, newName: String): PhoneFileEntry = withContext(Dispatchers.IO) {
        val clean = sanitizeName(newName)
        when (entry.backend) {
            PhoneBackend.DIRECT_SHARED -> {
                val src = File(entry.id)
                validateDirectAccess(src)
                val dest = File(src.parentFile, clean)
                validateDirectAccess(dest)
                if (dest.exists()) throw PhoneStorageException("'$clean' already exists")
                if (!src.renameTo(dest)) throw PhoneStorageException("Could not rename '${entry.name}'")
                fileToEntry(dest)
            }
            PhoneBackend.SAF_TREE -> {
                val renamedUri = DocumentsContract.renameDocument(resolver, Uri.parse(entry.id), clean)
                    ?: throw PhoneStorageException("Could not rename '${entry.name}' via SAF")
                entry.copy(
                    id = renamedUri.toString(),
                    name = clean,
                    extension = PhonePathUtils.extensionOf(clean, entry.isDirectory),
                    hidden = clean.startsWith("."),
                )
            }
        }
    }

    suspend fun delete(entry: PhoneFileEntry): Boolean = withContext(Dispatchers.IO) {
        when (entry.backend) {
            PhoneBackend.DIRECT_SHARED -> {
                val file = File(entry.id)
                validateDirectAccess(file)
                if (file.absolutePath.trimEnd('/') == sharedRootFile.absolutePath.trimEnd('/')) {
                    throw PhoneStorageException("Cannot delete Internal Storage root")
                }
                file.deleteRecursively()
            }
            PhoneBackend.SAF_TREE -> {
                DocumentsContract.deleteDocument(resolver, Uri.parse(entry.id))
            }
        }
    }

    // ---- Recursive Walk & Streaming ----

    suspend fun walkEntry(
        entry: PhoneFileEntry,
        isCancelled: () -> Boolean = { false },
    ): PhoneWalkResult = withContext(Dispatchers.IO) {
        if (!entry.isDirectory) {
            return@withContext PhoneWalkResult(
                items = listOf(PhoneWalkItem(entry.name, entry)),
                totalBytes = entry.size,
                totalFiles = 1,
                totalDirs = 0,
            )
        }
        val items = mutableListOf<PhoneWalkItem>()
        var totalBytes = 0L
        var totalFiles = 0
        var totalDirs = 0

        fun visit(loc: PhoneLocation, relPrefix: String) {
            if (isCancelled()) throw CancellationException("Transfer cancelled")
            val children = when (loc.backend) {
                PhoneBackend.DIRECT_SHARED -> listDirect(loc)
                PhoneBackend.SAF_TREE -> listSaf(loc)
            }
            for (child in children) {
                if (isCancelled()) throw CancellationException("Transfer cancelled")
                val rel = if (relPrefix.isEmpty()) child.name else "$relPrefix/${child.name}"
                items += PhoneWalkItem(rel, child)
                if (child.isDirectory) {
                    totalDirs++
                    visit(enterDirectory(loc, child), rel)
                } else {
                    totalFiles++
                    totalBytes += child.size
                }
            }
        }

        val rootLoc = PhoneLocation(
            backend = entry.backend,
            id = entry.id,
            treeUri = entry.treeUri,
            displayPath = entry.displayPath,
            label = entry.name,
        )
        items += PhoneWalkItem(entry.name, entry)
        totalDirs++
        visit(rootLoc, entry.name)

        PhoneWalkResult(
            items = items,
            totalBytes = totalBytes,
            totalFiles = totalFiles,
            totalDirs = totalDirs,
        )
    }

    fun openInputStream(entry: PhoneFileEntry): InputStream {
        return when (entry.backend) {
            PhoneBackend.DIRECT_SHARED -> {
                val file = File(entry.id)
                validateDirectAccess(file)
                FileInputStream(file)
            }
            PhoneBackend.SAF_TREE -> {
                resolver.openInputStream(Uri.parse(entry.id))
                    ?: throw PhoneStorageException("Cannot open '${entry.name}' for reading")
            }
        }
    }

    /**
     * Opens an [OutputStream] for writing [fileName] inside [parent].
     * If [overwriteExisting] is provided, truncates and overwrites that file; otherwise creates a new file.
     */
    fun openOutputStream(
        parent: PhoneLocation,
        fileName: String,
        overwriteExisting: PhoneFileEntry? = null,
    ): OutputStream {
        val clean = sanitizeName(fileName)
        return when (parent.backend) {
            PhoneBackend.DIRECT_SHARED -> {
                val file = if (overwriteExisting != null) File(overwriteExisting.id) else File(parent.id, clean)
                validateDirectAccess(file)
                FileOutputStream(file, false)
            }
            PhoneBackend.SAF_TREE -> {
                val targetUri = if (overwriteExisting != null) {
                    Uri.parse(overwriteExisting.id)
                } else {
                    val mime = guessMimeType(clean)
                    DocumentsContract.createDocument(resolver, Uri.parse(parent.id), mime, clean)
                        ?: throw PhoneStorageException("Could not create '$clean' in ${parent.displayPath}")
                }
                resolver.openOutputStream(targetUri, "wt")
                    ?: resolver.openOutputStream(targetUri)
                    ?: throw PhoneStorageException("Cannot open '$clean' for writing")
            }
        }
    }

    // ---- Helpers ----

    private fun queryDocumentDisplayName(docUri: Uri): String? {
        return runCatching {
            resolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
            }
        }.getOrNull()
    }

    private fun sanitizeName(name: String): String {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed == "." || trimmed == ".." || trimmed.contains('/') || trimmed.contains('\u0000')) {
            throw PhoneStorageException("Invalid file or folder name: '$name'")
        }
        return trimmed
    }

    companion object {
        fun guessMimeType(fileName: String): String {
            val ext = PhonePathUtils.extensionOf(fileName, false)
            if (ext.isEmpty()) return "application/octet-stream"
            return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
    }
}
