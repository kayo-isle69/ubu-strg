package com.ubuntufiles.app.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class HealthResponse(
    val ok: Boolean = false,
    val name: String = "",
    val version: String = "",
    @SerialName("api_version") val apiVersion: Int = 1,
)

@Serializable
data class StorageInfo(
    val path: String = "/",
    val total: Long = 0L,
    val used: Long = 0L,
    val free: Long = 0L,
)

@Serializable
data class LimitsInfo(
    @SerialName("max_read_bytes") val maxReadBytes: Long = 4L * 1024 * 1024,
    @SerialName("max_upload_bytes") val maxUploadBytes: Long = 0L,
    @SerialName("search_max_results") val searchMaxResults: Int = 1000,
)

@Serializable
data class InfoResponse(
    val name: String = "",
    val version: String = "",
    @SerialName("api_version") val apiVersion: Int = 1,
    val mode: String = "",
    val root: String = "/",
    val os: String? = null,
    val hostname: String = "",
    val user: String? = null,
    val uid: Int = 0,
    val home: String = "/root",
    val python: String = "",
    val started: Double = 0.0,
    val time: Double = 0.0,
    val storage: StorageInfo? = null,
    val limits: LimitsInfo = LimitsInfo(),
)

@Serializable
data class FileEntry(
    val name: String,
    val path: String,
    val type: String, // "file" | "dir" | "symlink" | "other"
    val size: Long = 0L,
    val mtime: Double = 0.0,
    @SerialName("mtime_ns") val mtimeNs: String = "0",
    val mode: String = "",
    val permissions: String = "",
    val uid: Int = 0,
    val gid: Int = 0,
    val owner: String? = null,
    val group: String? = null,
    val hidden: Boolean = false,
    val extension: String = "",
    val special: String? = null,
    @SerialName("link_target") val linkTarget: String? = null,
    @SerialName("target_type") val targetType: String? = null,
    @SerialName("target_path") val targetPath: String? = null,
    val error: String? = null,
) {
    val isDirectory: Boolean
        get() = type == "dir" || (type == "symlink" && targetType == "dir")

    val isSymlink: Boolean
        get() = type == "symlink"

    val isBrokenSymlink: Boolean
        get() = type == "symlink" && targetType == "broken"

    val isRegularFile: Boolean
        get() = type == "file" || (type == "symlink" && targetType == "file")
}

@Serializable
data class ListResponse(
    val path: String,
    val parent: String? = null,
    val total: Int = 0,
    val offset: Int = 0,
    val limit: Int = 500,
    val writable: Boolean = false,
    val entries: List<FileEntry> = emptyList(),
)

@Serializable
data class ReadResponse(
    val path: String,
    val offset: Long = 0L,
    val length: Long = 0L,
    @SerialName("next_offset") val nextOffset: Long = 0L,
    val size: Long = 0L,
    val eof: Boolean = true,
    val binary: Boolean = false,
    val encoding: String = "utf-8",
    @SerialName("mtime_ns") val mtimeNs: String = "0",
    val text: String = "",
)

@Serializable
data class SearchResponse(
    val path: String,
    val query: String,
    val results: List<FileEntry> = emptyList(),
    val scanned: Int = 0,
    val truncated: Boolean = false,
    @SerialName("timed_out") val timedOut: Boolean = false,
)

@Serializable
data class GrepMatch(
    val line: Int,
    val offset: Long,
    val column: Int,
    val preview: String,
    @SerialName("preview_start") val previewStart: Int = 0,
)

@Serializable
data class GrepResponse(
    val path: String,
    val query: String,
    val matches: List<GrepMatch> = emptyList(),
    val truncated: Boolean = false,
    @SerialName("timed_out") val timedOut: Boolean = false,
)

@Serializable
data class DirSizeResponse(
    val path: String,
    val size: Long = 0L,
    val files: Int = 0,
    val dirs: Int = 0,
    val complete: Boolean = true,
)

@Serializable
data class WalkEntry(
    @SerialName("rel_path") val relPath: String,
    val path: String,
    val type: String, // "file" | "dir"
    val size: Long = 0L,
) {
    val isDirectory: Boolean get() = type == "dir"
}

@Serializable
data class WalkResponse(
    val path: String,
    val entries: List<WalkEntry> = emptyList(),
    @SerialName("total_bytes") val totalBytes: Long = 0L,
    @SerialName("total_files") val totalFiles: Int = 0,
    @SerialName("total_dirs") val totalDirs: Int = 0,
    val truncated: Boolean = false,
    @SerialName("timed_out") val timedOut: Boolean = false,
)

@Serializable
data class JobProgress(
    @SerialName("bytes_done") val bytesDone: Long = 0L,
    @SerialName("bytes_total") val bytesTotal: Long = 0L,
    @SerialName("items_done") val itemsDone: Int = 0,
    @SerialName("items_total") val itemsTotal: Int = 0,
    val current: String? = null,
)

@Serializable
data class JobItemError(
    val path: String = "",
    val code: String = "",
    val message: String = "",
)

@Serializable
data class JobInfo(
    val id: String,
    val kind: String,
    val description: String = "",
    val status: String, // queued|running|completed|completed_with_errors|failed|cancelled
    val phase: String = "",
    val progress: JobProgress = JobProgress(),
    val errors: List<JobItemError> = emptyList(),
    val error: JobItemError? = null,
    val created: Double = 0.0,
    val finished: Double? = null,
) {
    val isActive: Boolean
        get() = status == "queued" || status == "running"
}

@Serializable
data class JobResponse(val job: JobInfo)

@Serializable
data class JobsListResponse(val jobs: List<JobInfo> = emptyList())

@Serializable
data class ApiErrorBody(
    val code: String = "UNKNOWN",
    val message: String = "Unknown bridge error",
    val path: String? = null,
)

@Serializable
data class ApiErrorEnvelope(
    val error: ApiErrorBody = ApiErrorBody(),
)

@Serializable
internal data class MkdirRequest(
    val path: String,
    val parents: Boolean = false,
    @SerialName("exist_ok") val existOk: Boolean = false,
)

@Serializable
internal data class TouchRequest(val path: String)

@Serializable
internal data class RenameRequest(
    val path: String,
    @SerialName("new_name") val newName: String,
)

@Serializable
internal data class CopyMoveRequest(
    val sources: List<String>,
    val destination: String,
    @SerialName("on_conflict") val onConflict: String = "fail",
    @SerialName("wait_ms") val waitMs: Int = 1500,
)

@Serializable
internal data class DeleteRequest(
    val paths: List<String>,
    val confirm: Boolean = true,
    @SerialName("wait_ms") val waitMs: Int = 1500,
)

class BridgeApiException(
    val statusCode: Int,
    val code: String,
    override val message: String,
    val path: String? = null,
) : Exception(message) {
    val isAuthError: Boolean get() = statusCode == 401 || code == "UNAUTHORIZED"
    val isConflict: Boolean get() = statusCode == 409
    val isModifiedConflict: Boolean get() = code == "MODIFIED"
    val isNetworkError: Boolean get() = statusCode == 0
}
