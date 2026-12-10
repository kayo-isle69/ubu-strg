package com.ubuntufiles.app.data.transfer

import com.ubuntufiles.app.data.BridgeApiClient
import com.ubuntufiles.app.data.BridgeApiException
import com.ubuntufiles.app.data.FileEntry
import com.ubuntufiles.app.data.phone.PhoneFileEntry
import com.ubuntufiles.app.data.phone.PhoneLocation
import com.ubuntufiles.app.data.phone.PhonePathUtils
import com.ubuntufiles.app.data.phone.PhoneStorageRepository
import com.ubuntufiles.app.data.phone.StorageOrigin
import com.ubuntufiles.app.ui.components.Formatters
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class TransferManager(
    private val api: BridgeApiClient,
    private val phoneRepo: PhoneStorageRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val conflictMutex = Mutex()

    private val _tasks = MutableStateFlow<List<TransferTask>>(emptyList())
    val tasks: StateFlow<List<TransferTask>> = _tasks.asStateFlow()

    private val _activeConflict = MutableStateFlow<TransferConflictPrompt?>(null)
    val activeConflict: StateFlow<TransferConflictPrompt?> = _activeConflict.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private val _completedOrigins = MutableSharedFlow<StorageOrigin>(extraBufferCapacity = 16)
    val completedOrigins: SharedFlow<StorageOrigin> = _completedOrigins.asSharedFlow()

    private val runningJobs = ConcurrentHashMap<String, Job>()
    private val cancelFlags = ConcurrentHashMap<String, AtomicBoolean>()
    private var pendingConflictDeferred: CompletableDeferred<Pair<ConflictResolution, Boolean>>? = null

    fun enqueuePhoneToUbuntu(
        sources: List<PhoneFileEntry>,
        destUbuntuDir: String,
        operation: TransferOperation,
    ): String {
        val request = TransferRequest.PhoneToUbuntu(sources, destUbuntuDir, operation)
        val title = summarizeNames(sources.map { it.name })
        val srcSummary = sources.firstOrNull()?.displayPath?.substringBeforeLast('/', "Phone Storage")
            ?: "Phone Storage"
        return startTask(
            title = title,
            direction = TransferDirection.PHONE_TO_UBUNTU,
            operation = operation,
            sourceSummary = srcSummary,
            destinationSummary = "Ubuntu:$destUbuntuDir",
            request = request,
        )
    }

    fun enqueueUbuntuToPhone(
        sources: List<FileEntry>,
        destPhoneDir: PhoneLocation,
        operation: TransferOperation,
    ): String {
        val request = TransferRequest.UbuntuToPhone(sources, destPhoneDir, operation)
        val title = summarizeNames(sources.map { it.name })
        val srcSummary = sources.firstOrNull()?.path?.let { Formatters.parentPath(it) } ?: "/"
        return startTask(
            title = title,
            direction = TransferDirection.UBUNTU_TO_PHONE,
            operation = operation,
            sourceSummary = "Ubuntu:$srcSummary",
            destinationSummary = destPhoneDir.displayPath,
            request = request,
        )
    }

    fun enqueuePhoneToPhone(
        sources: List<PhoneFileEntry>,
        destPhoneDir: PhoneLocation,
        operation: TransferOperation,
    ): String {
        val request = TransferRequest.PhoneToPhone(sources, destPhoneDir, operation)
        val title = summarizeNames(sources.map { it.name })
        val srcSummary = sources.firstOrNull()?.displayPath?.substringBeforeLast('/', "Phone Storage")
            ?: "Phone Storage"
        return startTask(
            title = title,
            direction = TransferDirection.PHONE_TO_PHONE,
            operation = operation,
            sourceSummary = srcSummary,
            destinationSummary = destPhoneDir.displayPath,
            request = request,
        )
    }

    fun retryTransfer(taskId: String) {
        val existing = _tasks.value.firstOrNull { it.id == taskId } ?: return
        if (!existing.canRetry) return
        when (val req = existing.request) {
            is TransferRequest.PhoneToUbuntu ->
                enqueuePhoneToUbuntu(req.sources, req.destUbuntuDir, req.operation)
            is TransferRequest.UbuntuToPhone ->
                enqueueUbuntuToPhone(req.sources, req.destPhoneDir, req.operation)
            is TransferRequest.PhoneToPhone ->
                enqueuePhoneToPhone(req.sources, req.destPhoneDir, req.operation)
        }
    }

    fun cancelTransfer(taskId: String) {
        cancelFlags[taskId]?.set(true)
        if (_activeConflict.value?.transferId == taskId) {
            pendingConflictDeferred?.complete(ConflictResolution.CANCEL to false)
        }
        runningJobs[taskId]?.cancel(CancellationException("Transfer cancelled by user"))
        updateTask(taskId) { task ->
            if (task.isActive) {
                task.copy(
                    status = TransferStatus.CANCELLED,
                    bytesPerSecond = 0L,
                    finishedAtMs = System.currentTimeMillis(),
                )
            } else {
                task
            }
        }
    }

    fun resolveConflict(resolution: ConflictResolution, applyToAll: Boolean) {
        val deferred = pendingConflictDeferred
        _activeConflict.value = null
        deferred?.complete(resolution to applyToAll)
    }

    fun clearFinished() {
        _tasks.update { list -> list.filter { it.isActive } }
    }

    fun removeTask(taskId: String) {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return
        if (task.isActive) return
        _tasks.update { list -> list.filterNot { it.id == taskId } }
    }

    private fun startTask(
        title: String,
        direction: TransferDirection,
        operation: TransferOperation,
        sourceSummary: String,
        destinationSummary: String,
        request: TransferRequest,
    ): String {
        val id = UUID.randomUUID().toString().take(12)
        val task = TransferTask(
            id = id,
            title = title,
            direction = direction,
            operation = operation,
            sourceSummary = sourceSummary,
            destinationSummary = destinationSummary,
            status = TransferStatus.QUEUED,
            request = request,
        )
        _tasks.update { listOf(task) + it }
        val cancelled = AtomicBoolean(false)
        cancelFlags[id] = cancelled

        val job = scope.launch {
            runTask(id, request, cancelled)
        }
        runningJobs[id] = job
        return id
    }

    private suspend fun runTask(
        taskId: String,
        request: TransferRequest,
        cancelled: AtomicBoolean,
    ) {
        val isCancelled: () -> Boolean = { cancelled.get() }
        val speedTracker = TransferSpeedTracker()
        val errors = mutableListOf<String>()
        var applyAllPolicy: ConflictResolution? = null

        suspend fun askConflict(
            fileName: String,
            destinationPath: String,
            existingSize: Long?,
            incomingSize: Long?,
        ): ConflictResolution {
            applyAllPolicy?.let { return it }
            return conflictMutex.withLock {
                applyAllPolicy?.let { return@withLock it }
                if (isCancelled()) return@withLock ConflictResolution.CANCEL
                val deferred = CompletableDeferred<Pair<ConflictResolution, Boolean>>()
                pendingConflictDeferred = deferred
                updateTask(taskId) { it.copy(status = TransferStatus.WAITING_CONFLICT, bytesPerSecond = 0L) }
                _activeConflict.value = TransferConflictPrompt(
                    transferId = taskId,
                    fileName = fileName,
                    destinationPath = destinationPath,
                    existingSize = existingSize,
                    incomingSize = incomingSize,
                )
                try {
                    val (choice, applyAll) = deferred.await()
                    if (applyAll && choice != ConflictResolution.CANCEL) {
                        applyAllPolicy = choice
                    }
                    updateTask(taskId) {
                        if (it.status == TransferStatus.WAITING_CONFLICT) {
                            it.copy(status = TransferStatus.RUNNING)
                        } else it
                    }
                    choice
                } finally {
                    if (pendingConflictDeferred === deferred) {
                        pendingConflictDeferred = null
                        _activeConflict.value = null
                    }
                }
            }
        }

        try {
            updateTask(taskId) { it.copy(status = TransferStatus.RUNNING, currentItem = "Scanning files…") }

            when (request) {
                is TransferRequest.PhoneToUbuntu -> executePhoneToUbuntu(
                    taskId, request, isCancelled, speedTracker, errors, ::askConflict,
                )
                is TransferRequest.UbuntuToPhone -> executeUbuntuToPhone(
                    taskId, request, isCancelled, speedTracker, errors, ::askConflict,
                )
                is TransferRequest.PhoneToPhone -> executePhoneToPhone(
                    taskId, request, isCancelled, speedTracker, errors, ::askConflict,
                )
            }

            if (isCancelled()) {
                finishCancelled(taskId)
                return
            }

            val finalStatus = if (errors.isEmpty()) {
                TransferStatus.COMPLETED
            } else {
                TransferStatus.COMPLETED_WITH_ERRORS
            }
            updateTask(taskId) {
                it.copy(
                    status = finalStatus,
                    bytesPerSecond = 0L,
                    currentItem = null,
                    itemErrors = errors.toList(),
                    errorMessage = errors.firstOrNull(),
                    finishedAtMs = System.currentTimeMillis(),
                )
            }
            notifyCompletion(request, finalStatus, errors.size)
        } catch (_: CancellationException) {
            finishCancelled(taskId)
        } catch (e: Exception) {
            if (isCancelled()) {
                finishCancelled(taskId)
            } else {
                val msg = e.message ?: "Transfer failed"
                updateTask(taskId) {
                    it.copy(
                        status = TransferStatus.FAILED,
                        bytesPerSecond = 0L,
                        currentItem = null,
                        errorMessage = msg,
                        itemErrors = (errors + msg).distinct(),
                        finishedAtMs = System.currentTimeMillis(),
                    )
                }
                _events.tryEmit("Transfer failed: $msg")
            }
        } finally {
            runningJobs.remove(taskId)
            cancelFlags.remove(taskId)
        }
    }

    // ---- Phone -> Ubuntu ----

    private suspend fun executePhoneToUbuntu(
        taskId: String,
        req: TransferRequest.PhoneToUbuntu,
        isCancelled: () -> Boolean,
        speedTracker: TransferSpeedTracker,
        errors: MutableList<String>,
        askConflict: suspend (String, String, Long?, Long?) -> ConflictResolution,
    ) {
        val walkedPerSource = req.sources.map { src ->
            if (isCancelled()) throw CancellationException("Cancelled")
            src to phoneRepo.walkEntry(src, isCancelled)
        }
        val totalBytes = walkedPerSource.sumOf { it.second.totalBytes }
        val totalItems = walkedPerSource.sumOf { it.second.items.size }
        updateTask(taskId) { it.copy(bytesTotal = totalBytes, itemsTotal = totalItems) }

        var bytesDone = 0L
        var itemsDone = 0
        var lastUiUpdate = 0L

        for ((sourceRoot, walk) in walkedPerSource) {
            var sourceHadError = false
            for (item in walk.items) {
                if (isCancelled()) throw CancellationException("Cancelled")
                val targetPath = Formatters.joinPath(req.destUbuntuDir, item.relPath)
                updateTask(taskId) { it.copy(currentItem = item.relPath) }

                try {
                    if (item.entry.isDirectory) {
                        api.mkdir(targetPath, parents = true, existOk = true)
                        itemsDone++
                        updateTask(taskId) { it.copy(itemsDone = itemsDone) }
                    } else {
                        val existing = api.exists(targetPath)
                        var conflictPolicy = "fail"
                        var skip = false
                        if (existing != null) {
                            when (askConflict(item.entry.name, "Ubuntu:$targetPath", existing.size, item.entry.size)) {
                                ConflictResolution.OVERWRITE -> conflictPolicy = "overwrite"
                                ConflictResolution.RENAME -> conflictPolicy = "rename"
                                ConflictResolution.SKIP -> skip = true
                                ConflictResolution.CANCEL -> throw CancellationException("Cancelled")
                            }
                        }
                        if (skip) {
                            bytesDone += item.entry.size
                            itemsDone++
                            updateTask(taskId) { it.copy(bytesDone = bytesDone, itemsDone = itemsDone) }
                            continue
                        }
                        val baseBytes = bytesDone
                        api.uploadStream(
                            path = targetPath,
                            inputStreamProvider = { phoneRepo.openInputStream(item.entry) },
                            contentLength = item.entry.size,
                            onConflict = conflictPolicy,
                            isCancelled = isCancelled,
                            onProgress = { fileBytes ->
                                val now = System.currentTimeMillis()
                                val totalNow = baseBytes + fileBytes
                                if (now - lastUiUpdate >= 180L) {
                                    lastUiUpdate = now
                                    val bps = speedTracker.record(totalNow, now)
                                    updateTask(taskId) {
                                        it.copy(bytesDone = totalNow, bytesPerSecond = bps)
                                    }
                                }
                            },
                        )
                        bytesDone = baseBytes + item.entry.size
                        itemsDone++
                        val now = System.currentTimeMillis()
                        val bps = speedTracker.record(bytesDone, now)
                        updateTask(taskId) {
                            it.copy(bytesDone = bytesDone, itemsDone = itemsDone, bytesPerSecond = bps)
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    sourceHadError = true
                    errors += "${item.relPath}: ${e.message ?: "Upload failed"}"
                }
            }

            if (req.operation == TransferOperation.MOVE && !sourceHadError && !isCancelled()) {
                runCatching { phoneRepo.delete(sourceRoot) }.onFailure { e ->
                    errors += "Could not remove source ${sourceRoot.name}: ${e.message}"
                }
            }
        }
    }

    // ---- Ubuntu -> Phone ----

    private suspend fun executeUbuntuToPhone(
        taskId: String,
        req: TransferRequest.UbuntuToPhone,
        isCancelled: () -> Boolean,
        speedTracker: TransferSpeedTracker,
        errors: MutableList<String>,
        askConflict: suspend (String, String, Long?, Long?) -> ConflictResolution,
    ) {
        data class PlannedUbuntuItem(
            val relPath: String,
            val ubuntuPath: String,
            val name: String,
            val isDirectory: Boolean,
            val size: Long,
        )

        val plannedPerSource = mutableListOf<Pair<FileEntry, List<PlannedUbuntuItem>>>()
        var totalBytes = 0L
        var totalItems = 0

        for (src in req.sources) {
            if (isCancelled()) throw CancellationException("Cancelled")
            if (src.isDirectory) {
                val walk = api.walk(src.path)
                val list = mutableListOf(
                    PlannedUbuntuItem(src.name, src.path, src.name, true, 0L)
                )
                for (w in walk.entries) {
                    val rel = "${src.name}/${w.relPath}"
                    val leaf = w.relPath.substringAfterLast('/')
                    list += PlannedUbuntuItem(rel, w.path, leaf, w.isDirectory, w.size)
                }
                totalBytes += walk.totalBytes
                totalItems += list.size
                plannedPerSource += src to list
            } else {
                val item = PlannedUbuntuItem(src.name, src.path, src.name, false, src.size)
                totalBytes += src.size
                totalItems += 1
                plannedPerSource += src to listOf(item)
            }
        }

        updateTask(taskId) { it.copy(bytesTotal = totalBytes, itemsTotal = totalItems) }

        var bytesDone = 0L
        var itemsDone = 0
        var lastUiUpdate = 0L
        val dirCache = HashMap<String, PhoneLocation>()
        dirCache[""] = req.destPhoneDir

        suspend fun resolveDestDir(relDir: String): PhoneLocation {
            dirCache[relDir]?.let { return it }
            val resolved = phoneRepo.ensureDirectoryPath(req.destPhoneDir, relDir)
            dirCache[relDir] = resolved
            return resolved
        }

        val sourcesToDelete = mutableListOf<String>()

        for ((sourceRoot, items) in plannedPerSource) {
            var sourceHadError = false
            for (item in items) {
                if (isCancelled()) throw CancellationException("Cancelled")
                updateTask(taskId) { it.copy(currentItem = item.relPath) }
                try {
                    if (item.isDirectory) {
                        val loc = resolveDestDir(item.relPath)
                        dirCache[item.relPath] = loc
                        itemsDone++
                        updateTask(taskId) { it.copy(itemsDone = itemsDone) }
                    } else {
                        val parentRel = item.relPath.substringBeforeLast('/', "")
                        val parentLoc = resolveDestDir(parentRel)
                        val existing = phoneRepo.findChild(parentLoc, item.name)
                        var targetName = item.name
                        var overwriteTarget: PhoneFileEntry? = null
                        var skip = false

                        if (existing != null) {
                            when (askConflict(item.name, "${parentLoc.displayPath}/${item.name}", existing.size, item.size)) {
                                ConflictResolution.OVERWRITE -> {
                                    if (existing.isDirectory) {
                                        throw IllegalStateException("Cannot overwrite folder '${item.name}' with a file")
                                    }
                                    overwriteTarget = existing
                                }
                                ConflictResolution.RENAME -> {
                                    val siblings = phoneRepo.listDirectory(parentLoc).map { it.name }.toSet()
                                    targetName = PhonePathUtils.uniqueFileName(siblings, item.name)
                                }
                                ConflictResolution.SKIP -> skip = true
                                ConflictResolution.CANCEL -> throw CancellationException("Cancelled")
                            }
                        }

                        if (skip) {
                            bytesDone += item.size
                            itemsDone++
                            updateTask(taskId) { it.copy(bytesDone = bytesDone, itemsDone = itemsDone) }
                            continue
                        }

                        val baseBytes = bytesDone
                        phoneRepo.openOutputStream(parentLoc, targetName, overwriteTarget).use { out ->
                            api.downloadToStream(
                                path = item.ubuntuPath,
                                outputStream = out,
                                isCancelled = isCancelled,
                                onProgress = { fileBytes, _ ->
                                    val now = System.currentTimeMillis()
                                    val totalNow = baseBytes + fileBytes
                                    if (now - lastUiUpdate >= 180L) {
                                        lastUiUpdate = now
                                        val bps = speedTracker.record(totalNow, now)
                                        updateTask(taskId) {
                                            it.copy(bytesDone = totalNow, bytesPerSecond = bps)
                                        }
                                    }
                                },
                            )
                        }
                        bytesDone = baseBytes + item.size
                        itemsDone++
                        val now = System.currentTimeMillis()
                        val bps = speedTracker.record(bytesDone, now)
                        updateTask(taskId) {
                            it.copy(bytesDone = bytesDone, itemsDone = itemsDone, bytesPerSecond = bps)
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    sourceHadError = true
                    errors += "${item.relPath}: ${e.message ?: "Download failed"}"
                }
            }
            if (req.operation == TransferOperation.MOVE && !sourceHadError && !isCancelled()) {
                sourcesToDelete += sourceRoot.path
            }
        }

        if (sourcesToDelete.isNotEmpty() && !isCancelled()) {
            try {
                api.delete(sourcesToDelete)
            } catch (e: BridgeApiException) {
                errors += "Could not remove Ubuntu source after move: ${e.message}"
            }
        }
    }

    // ---- Phone -> Phone ----

    private suspend fun executePhoneToPhone(
        taskId: String,
        req: TransferRequest.PhoneToPhone,
        isCancelled: () -> Boolean,
        speedTracker: TransferSpeedTracker,
        errors: MutableList<String>,
        askConflict: suspend (String, String, Long?, Long?) -> ConflictResolution,
    ) {
        val walkedPerSource = req.sources.map { src ->
            if (isCancelled()) throw CancellationException("Cancelled")
            src to phoneRepo.walkEntry(src, isCancelled)
        }
        val totalBytes = walkedPerSource.sumOf { it.second.totalBytes }
        val totalItems = walkedPerSource.sumOf { it.second.items.size }
        updateTask(taskId) { it.copy(bytesTotal = totalBytes, itemsTotal = totalItems) }

        var bytesDone = 0L
        var itemsDone = 0
        var lastUiUpdate = 0L
        val dirCache = HashMap<String, PhoneLocation>()
        dirCache[""] = req.destPhoneDir

        suspend fun resolveDestDir(relDir: String): PhoneLocation {
            dirCache[relDir]?.let { return it }
            val resolved = phoneRepo.ensureDirectoryPath(req.destPhoneDir, relDir)
            dirCache[relDir] = resolved
            return resolved
        }

        for ((sourceRoot, walk) in walkedPerSource) {
            var sourceHadError = false
            for (item in walk.items) {
                if (isCancelled()) throw CancellationException("Cancelled")
                updateTask(taskId) { it.copy(currentItem = item.relPath) }
                try {
                    if (item.entry.isDirectory) {
                        val loc = resolveDestDir(item.relPath)
                        dirCache[item.relPath] = loc
                        itemsDone++
                        updateTask(taskId) { it.copy(itemsDone = itemsDone) }
                    } else {
                        val parentRel = item.relPath.substringBeforeLast('/', "")
                        val parentLoc = resolveDestDir(parentRel)
                        val existing = phoneRepo.findChild(parentLoc, item.entry.name)
                        var targetName = item.entry.name
                        var overwriteTarget: PhoneFileEntry? = null
                        var skip = false

                        if (existing != null) {
                            if (existing.id == item.entry.id) {
                                // Copying into same folder: auto-rename or ask
                                val siblings = phoneRepo.listDirectory(parentLoc).map { it.name }.toSet()
                                targetName = PhonePathUtils.uniqueFileName(siblings, item.entry.name)
                            } else {
                                when (askConflict(
                                    item.entry.name,
                                    "${parentLoc.displayPath}/${item.entry.name}",
                                    existing.size,
                                    item.entry.size,
                                )) {
                                    ConflictResolution.OVERWRITE -> overwriteTarget = existing
                                    ConflictResolution.RENAME -> {
                                        val siblings = phoneRepo.listDirectory(parentLoc).map { it.name }.toSet()
                                        targetName = PhonePathUtils.uniqueFileName(siblings, item.entry.name)
                                    }
                                    ConflictResolution.SKIP -> skip = true
                                    ConflictResolution.CANCEL -> throw CancellationException("Cancelled")
                                }
                            }
                        }

                        if (skip) {
                            bytesDone += item.entry.size
                            itemsDone++
                            updateTask(taskId) { it.copy(bytesDone = bytesDone, itemsDone = itemsDone) }
                            continue
                        }

                        val baseBytes = bytesDone
                        val buf = ByteArray(64 * 1024)
                        phoneRepo.openInputStream(item.entry).use { input ->
                            phoneRepo.openOutputStream(parentLoc, targetName, overwriteTarget).use { out ->
                                var copied = 0L
                                while (true) {
                                    if (isCancelled()) throw CancellationException("Cancelled")
                                    val read = input.read(buf)
                                    if (read <= 0) break
                                    out.write(buf, 0, read)
                                    copied += read
                                    val now = System.currentTimeMillis()
                                    if (now - lastUiUpdate >= 180L) {
                                        lastUiUpdate = now
                                        val totalNow = baseBytes + copied
                                        val bps = speedTracker.record(totalNow, now)
                                        updateTask(taskId) {
                                            it.copy(bytesDone = totalNow, bytesPerSecond = bps)
                                        }
                                    }
                                }
                                out.flush()
                            }
                        }
                        bytesDone = baseBytes + item.entry.size
                        itemsDone++
                        val now = System.currentTimeMillis()
                        val bps = speedTracker.record(bytesDone, now)
                        updateTask(taskId) {
                            it.copy(bytesDone = bytesDone, itemsDone = itemsDone, bytesPerSecond = bps)
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    sourceHadError = true
                    errors += "${item.relPath}: ${e.message ?: "Copy failed"}"
                }
            }
            if (req.operation == TransferOperation.MOVE && !sourceHadError && !isCancelled()) {
                runCatching { phoneRepo.delete(sourceRoot) }.onFailure { e ->
                    errors += "Could not remove source ${sourceRoot.name}: ${e.message}"
                }
            }
        }
    }

    private fun finishCancelled(taskId: String) {
        updateTask(taskId) {
            it.copy(
                status = TransferStatus.CANCELLED,
                bytesPerSecond = 0L,
                currentItem = null,
                finishedAtMs = System.currentTimeMillis(),
            )
        }
        _events.tryEmit("Transfer cancelled")
    }

    private fun notifyCompletion(
        request: TransferRequest,
        status: TransferStatus,
        errorCount: Int,
    ) {
        when (request) {
            is TransferRequest.PhoneToUbuntu -> {
                _completedOrigins.tryEmit(StorageOrigin.UBUNTU)
                if (request.operation == TransferOperation.MOVE) {
                    _completedOrigins.tryEmit(StorageOrigin.PHONE)
                }
            }
            is TransferRequest.UbuntuToPhone -> {
                _completedOrigins.tryEmit(StorageOrigin.PHONE)
                if (request.operation == TransferOperation.MOVE) {
                    _completedOrigins.tryEmit(StorageOrigin.UBUNTU)
                }
            }
            is TransferRequest.PhoneToPhone -> {
                _completedOrigins.tryEmit(StorageOrigin.PHONE)
            }
        }
        val verb = request.operation.pastTense
        val msg = if (status == TransferStatus.COMPLETED) {
            "$verb successfully"
        } else {
            "$verb with $errorCount error(s)"
        }
        _events.tryEmit(msg)
    }

    private fun updateTask(taskId: String, transform: (TransferTask) -> TransferTask) {
        _tasks.update { list ->
            list.map { if (it.id == taskId) transform(it) else it }
        }
    }

    companion object {
        fun summarizeNames(names: List<String>): String = when {
            names.isEmpty() -> "Transfer"
            names.size == 1 -> names.first()
            else -> "${names.first()} + ${names.size - 1} more"
        }
    }
}
