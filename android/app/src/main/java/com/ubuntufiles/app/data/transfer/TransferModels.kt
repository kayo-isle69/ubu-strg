package com.ubuntufiles.app.data.transfer

import com.ubuntufiles.app.data.FileEntry
import com.ubuntufiles.app.data.phone.PhoneFileEntry
import com.ubuntufiles.app.data.phone.PhoneLocation

enum class TransferDirection(val label: String) {
    PHONE_TO_UBUNTU("Phone → Ubuntu"),
    UBUNTU_TO_PHONE("Ubuntu → Phone"),
    PHONE_TO_PHONE("Phone → Phone"),
}

enum class TransferOperation(val verb: String, val pastTense: String) {
    COPY("Copy", "Copied"),
    MOVE("Move", "Moved"),
}

enum class TransferStatus {
    QUEUED,
    RUNNING,
    WAITING_CONFLICT,
    COMPLETED,
    COMPLETED_WITH_ERRORS,
    FAILED,
    CANCELLED,
}

enum class ConflictResolution {
    OVERWRITE,
    RENAME,
    SKIP,
    CANCEL,
}

data class TransferConflictPrompt(
    val transferId: String,
    val fileName: String,
    val destinationPath: String,
    val existingSize: Long? = null,
    val incomingSize: Long? = null,
)

sealed class TransferRequest {
    abstract val operation: TransferOperation

    data class PhoneToUbuntu(
        val sources: List<PhoneFileEntry>,
        val destUbuntuDir: String,
        override val operation: TransferOperation,
    ) : TransferRequest()

    data class UbuntuToPhone(
        val sources: List<FileEntry>,
        val destPhoneDir: PhoneLocation,
        override val operation: TransferOperation,
    ) : TransferRequest()

    data class PhoneToPhone(
        val sources: List<PhoneFileEntry>,
        val destPhoneDir: PhoneLocation,
        override val operation: TransferOperation,
    ) : TransferRequest()
}

data class TransferTask(
    val id: String,
    val title: String,
    val direction: TransferDirection,
    val operation: TransferOperation,
    val sourceSummary: String,
    val destinationSummary: String,
    val status: TransferStatus = TransferStatus.QUEUED,
    val bytesDone: Long = 0L,
    val bytesTotal: Long = 0L,
    val itemsDone: Int = 0,
    val itemsTotal: Int = 0,
    val currentItem: String? = null,
    val bytesPerSecond: Long = 0L,
    val errorMessage: String? = null,
    val itemErrors: List<String> = emptyList(),
    val createdAtMs: Long = System.currentTimeMillis(),
    val finishedAtMs: Long? = null,
    val request: TransferRequest,
) {
    val isActive: Boolean
        get() = status == TransferStatus.QUEUED ||
            status == TransferStatus.RUNNING ||
            status == TransferStatus.WAITING_CONFLICT

    val isCompleted: Boolean
        get() = status == TransferStatus.COMPLETED || status == TransferStatus.COMPLETED_WITH_ERRORS

    val isFailedOrCancelled: Boolean
        get() = status == TransferStatus.FAILED || status == TransferStatus.CANCELLED

    val canRetry: Boolean
        get() = status == TransferStatus.FAILED ||
            status == TransferStatus.CANCELLED ||
            status == TransferStatus.COMPLETED_WITH_ERRORS

    val progressFraction: Float?
        get() = when {
            bytesTotal > 0L -> (bytesDone.toFloat() / bytesTotal.toFloat()).coerceIn(0f, 1f)
            itemsTotal > 0 -> (itemsDone.toFloat() / itemsTotal.toFloat()).coerceIn(0f, 1f)
            else -> null
        }
}

/**
 * Computes smoothed transfer speed (bytes/sec) from byte progress samples.
 */
class TransferSpeedTracker {
    private var lastSampleTimeMs: Long = 0L
    private var lastSampleBytes: Long = 0L
    private var smoothedBps: Double = 0.0

    fun record(bytesDone: Long, nowMs: Long): Long {
        if (lastSampleTimeMs == 0L) {
            lastSampleTimeMs = nowMs
            lastSampleBytes = bytesDone
            return 0L
        }
        val dtMs = nowMs - lastSampleTimeMs
        if (dtMs < 150L) {
            return smoothedBps.toLong()
        }
        val dBytes = (bytesDone - lastSampleBytes).coerceAtLeast(0L)
        val instantBps = (dBytes * 1000.0) / dtMs.toDouble()
        smoothedBps = if (smoothedBps <= 0.0) {
            instantBps
        } else {
            0.35 * instantBps + 0.65 * smoothedBps
        }
        lastSampleTimeMs = nowMs
        lastSampleBytes = bytesDone
        return smoothedBps.toLong()
    }
}
