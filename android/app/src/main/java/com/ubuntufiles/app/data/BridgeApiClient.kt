package com.ubuntufiles.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

class BridgeApiClient(
    private val settingsProvider: suspend () -> AppSettings,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val octetStreamType = "application/octet-stream".toMediaType()

    private suspend fun buildUrl(
        endpoint: String,
        params: Map<String, String> = emptyMap(),
        overrideSettings: AppSettings? = null,
    ): Pair<HttpUrl, AppSettings> {
        val cfg = overrideSettings ?: settingsProvider()
        val hostLower = cfg.host.trim().lowercase()
        if (hostLower !in setOf("127.0.0.1", "localhost", "::1", "[::1]")) {
            throw BridgeApiException(
                statusCode = 0,
                code = "NON_LOOPBACK_HOST",
                message = "For security, the bridge host must be localhost (127.0.0.1 or ::1).",
            )
        }
        val base = "${cfg.baseUrl}/api/v1$endpoint".toHttpUrlOrNull()
            ?: throw BridgeApiException(0, "INVALID_URL", "Invalid bridge address: ${cfg.baseUrl}")
        val builder = base.newBuilder()
        for ((k, v) in params) {
            builder.addQueryParameter(k, v)
        }
        return builder.build() to cfg
    }

    private fun Request.Builder.withAuth(cfg: AppSettings): Request.Builder =
        header("Authorization", "Bearer ${cfg.token}")

    private suspend inline fun <reified T> executeJson(
        request: Request,
    ): T = withContext(Dispatchers.IO) {
        val response = try {
            httpClient.newCall(request).execute()
        } catch (e: ConnectException) {
            throw BridgeApiException(
                0,
                "CONNECTION_REFUSED",
                "Cannot reach Ubuntu Files Bridge. Ensure the bridge is running in Termux/Ubuntu.",
            )
        } catch (e: SocketTimeoutException) {
            throw BridgeApiException(
                0,
                "TIMEOUT",
                "Connection to Ubuntu Files Bridge timed out.",
            )
        } catch (e: IOException) {
            throw BridgeApiException(
                0,
                "NETWORK_ERROR",
                e.message ?: "Network error communicating with bridge.",
            )
        }

        response.use { resp ->
            val bodyText = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw parseError(resp.code, bodyText)
            }
            try {
                json.decodeFromString<T>(bodyText)
            } catch (e: Exception) {
                throw BridgeApiException(
                    resp.code,
                    "PARSE_ERROR",
                    "Unexpected response from bridge: ${e.message}",
                )
            }
        }
    }

    private fun parseError(statusCode: Int, bodyText: String): BridgeApiException {
        val parsed = runCatching {
            json.decodeFromString<ApiErrorEnvelope>(bodyText).error
        }.getOrNull()
        if (parsed != null) {
            return BridgeApiException(
                statusCode = statusCode,
                code = parsed.code,
                message = parsed.message,
                path = parsed.path,
            )
        }
        return BridgeApiException(
            statusCode = statusCode,
            code = "HTTP_$statusCode",
            message = bodyText.ifBlank { "Bridge returned HTTP $statusCode" },
        )
    }

    // ---- System ----

    suspend fun health(overrideSettings: AppSettings? = null): HealthResponse {
        val (url, cfg) = buildUrl("/health", overrideSettings = overrideSettings)
        val req = Request.Builder().url(url).get().withAuth(cfg).build()
        return executeJson(req)
    }

    suspend fun info(overrideSettings: AppSettings? = null): InfoResponse {
        val (url, cfg) = buildUrl("/info", overrideSettings = overrideSettings)
        val req = Request.Builder().url(url).get().withAuth(cfg).build()
        return executeJson(req)
    }

    suspend fun storage(path: String = "/"): StorageInfo {
        val (url, cfg) = buildUrl("/storage", mapOf("path" to path))
        val req = Request.Builder().url(url).get().withAuth(cfg).build()
        return executeJson(req)
    }

    suspend fun dirSize(path: String, timeoutSeconds: Int = 10): DirSizeResponse {
        val (url, cfg) = buildUrl(
            "/dirsize",
            mapOf("path" to path, "timeout_s" to timeoutSeconds.toString()),
        )
        val req = Request.Builder().url(url).get().withAuth(cfg).build()
        return executeJson(req)
    }

    // ---- Browsing ----

    suspend fun listDir(
        path: String,
        sort: SortField = SortField.NAME,
        order: SortOrder = SortOrder.ASC,
        hidden: Boolean = true,
        dirsFirst: Boolean = true,
        offset: Int = 0,
        limit: Int = 500,
        filter: String = "",
    ): ListResponse {
        val params = buildMap {
            put("path", path)
            put("sort", sort.apiValue)
            put("order", order.apiValue)
            put("hidden", if (hidden) "1" else "0")
            put("dirs_first", if (dirsFirst) "1" else "0")
            put("offset", offset.toString())
            put("limit", limit.toString())
            if (filter.isNotBlank()) put("filter", filter)
        }
        val (url, cfg) = buildUrl("/list", params)
        val req = Request.Builder().url(url).get().withAuth(cfg).build()
        return executeJson(req)
    }

    suspend fun stat(path: String): FileEntry {
        val (url, cfg) = buildUrl("/stat", mapOf("path" to path))
        val req = Request.Builder().url(url).get().withAuth(cfg).build()
        return executeJson(req)
    }

    suspend fun walk(
        path: String,
        maxEntries: Int = 50_000,
        timeoutSeconds: Int = 30,
    ): WalkResponse {
        val (url, cfg) = buildUrl(
            "/walk",
            mapOf(
                "path" to path,
                "max_entries" to maxEntries.toString(),
                "timeout_s" to timeoutSeconds.toString(),
            ),
        )
        val req = Request.Builder().url(url).get().withAuth(cfg).build()
        return executeJson(req)
    }

    suspend fun exists(path: String): FileEntry? = try {
        stat(path)
    } catch (e: BridgeApiException) {
        if (e.statusCode == 404 || e.code == "NOT_FOUND") null else throw e
    }

    // ---- Reading & Searching ----

    suspend fun readRange(
        path: String,
        offset: Long = 0L,
        length: Long = 256L * 1024L,
        alignLines: Boolean = true,
        format: String = "text",
    ): ReadResponse {
        val (url, cfg) = buildUrl(
            "/read",
            mapOf(
                "path" to path,
                "offset" to offset.toString(),
                "length" to length.toString(),
                "align_lines" to if (alignLines) "1" else "0",
                "format" to format,
            ),
        )
        val req = Request.Builder().url(url).get().withAuth(cfg).build()
        return executeJson(req)
    }

    suspend fun search(
        path: String,
        query: String,
        hidden: Boolean = true,
        includeSystem: Boolean = false,
        maxResults: Int = 200,
    ): SearchResponse {
        val (url, cfg) = buildUrl(
            "/search",
            mapOf(
                "path" to path,
                "q" to query,
                "hidden" to if (hidden) "1" else "0",
                "include_system" to if (includeSystem) "1" else "0",
                "max_results" to maxResults.toString(),
            ),
        )
        val req = Request.Builder().url(url).get().withAuth(cfg).build()
        return executeJson(req)
    }

    suspend fun grep(
        path: String,
        query: String,
        caseSensitive: Boolean = false,
        maxResults: Int = 500,
    ): GrepResponse {
        val (url, cfg) = buildUrl(
            "/grep",
            mapOf(
                "path" to path,
                "q" to query,
                "case" to if (caseSensitive) "1" else "0",
                "max_results" to maxResults.toString(),
            ),
        )
        val req = Request.Builder().url(url).get().withAuth(cfg).build()
        return executeJson(req)
    }

    // ---- Upload / Save / Download ----

    suspend fun saveTextFile(
        path: String,
        content: String,
        expectedMtimeNs: String? = null,
        onConflict: String = "fail",
    ): FileEntry {
        val params = buildMap {
            put("path", path)
            put("on_conflict", onConflict)
            if (expectedMtimeNs != null) put("expected_mtime_ns", expectedMtimeNs)
        }
        val (url, cfg) = buildUrl("/file", params)
        val body = content.toByteArray(Charsets.UTF_8).toRequestBody(octetStreamType)
        val req = Request.Builder().url(url).put(body).withAuth(cfg).build()
        return executeJson(req)
    }

    suspend fun uploadStream(
        path: String,
        inputStreamProvider: () -> InputStream,
        contentLength: Long = -1L,
        onConflict: String = "fail",
        isCancelled: () -> Boolean = { false },
        onProgress: (Long) -> Unit = {},
    ): FileEntry {
        val (url, cfg) = buildUrl(
            "/file",
            mapOf("path" to path, "on_conflict" to onConflict),
        )
        val body = object : RequestBody() {
            override fun contentType() = octetStreamType
            override fun contentLength(): Long = contentLength
            override fun isOneShot(): Boolean = true
            override fun writeTo(sink: BufferedSink) {
                inputStreamProvider().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var written = 0L
                    while (true) {
                        if (isCancelled()) throw java.util.concurrent.CancellationException("Transfer cancelled")
                        val read = input.read(buffer)
                        if (read <= 0) break
                        sink.write(buffer, 0, read)
                        written += read
                        onProgress(written)
                    }
                }
            }
        }
        val req = Request.Builder().url(url).put(body).withAuth(cfg).build()
        return executeJson(req)
    }

    suspend fun downloadToStream(
        path: String,
        outputStream: OutputStream,
        isCancelled: () -> Boolean = { false },
        onProgress: (bytesDone: Long, bytesTotal: Long) -> Unit = { _, _ -> },
    ): Long = withContext(Dispatchers.IO) {
        val (url, cfg) = buildUrl("/download", mapOf("path" to path))
        val req = Request.Builder().url(url).get().withAuth(cfg).build()
        val call = httpClient.newCall(req)
        val response = try {
            call.execute()
        } catch (e: IOException) {
            throw BridgeApiException(0, "NETWORK_ERROR", e.message ?: "Download failed")
        }
        response.use { resp ->
            if (!resp.isSuccessful) {
                throw parseError(resp.code, resp.body?.string().orEmpty())
            }
            val body = resp.body ?: throw BridgeApiException(resp.code, "EMPTY_BODY", "Empty download body")
            val total = body.contentLength()
            var copied = 0L
            val buffer = ByteArray(64 * 1024)
            body.byteStream().use { input ->
                while (true) {
                    if (isCancelled()) {
                        call.cancel()
                        throw java.util.concurrent.CancellationException("Transfer cancelled")
                    }
                    val read = input.read(buffer)
                    if (read <= 0) break
                    outputStream.write(buffer, 0, read)
                    copied += read
                    onProgress(copied, total)
                }
                outputStream.flush()
            }
            copied
        }
    }

    // ---- Mutations & Jobs ----

    suspend fun mkdir(path: String, parents: Boolean = false, existOk: Boolean = false): FileEntry {
        val (url, cfg) = buildUrl("/mkdir")
        val body = json.encodeToString(MkdirRequest(path, parents, existOk)).toRequestBody(jsonMediaType)
        val req = Request.Builder().url(url).post(body).withAuth(cfg).build()
        return executeJson(req)
    }

    suspend fun touch(path: String): FileEntry {
        val (url, cfg) = buildUrl("/touch")
        val body = json.encodeToString(TouchRequest(path)).toRequestBody(jsonMediaType)
        val req = Request.Builder().url(url).post(body).withAuth(cfg).build()
        return executeJson(req)
    }

    suspend fun rename(path: String, newName: String): FileEntry {
        val (url, cfg) = buildUrl("/rename")
        val body = json.encodeToString(RenameRequest(path, newName)).toRequestBody(jsonMediaType)
        val req = Request.Builder().url(url).post(body).withAuth(cfg).build()
        return executeJson(req)
    }

    suspend fun copy(
        sources: List<String>,
        destination: String,
        onConflict: String = "fail",
        waitMs: Int = 1500,
    ): JobInfo {
        val (url, cfg) = buildUrl("/copy")
        val body = json.encodeToString(CopyMoveRequest(sources, destination, onConflict, waitMs))
            .toRequestBody(jsonMediaType)
        val req = Request.Builder().url(url).post(body).withAuth(cfg).build()
        return executeJson<JobResponse>(req).job
    }

    suspend fun move(
        sources: List<String>,
        destination: String,
        onConflict: String = "fail",
        waitMs: Int = 1500,
    ): JobInfo {
        val (url, cfg) = buildUrl("/move")
        val body = json.encodeToString(CopyMoveRequest(sources, destination, onConflict, waitMs))
            .toRequestBody(jsonMediaType)
        val req = Request.Builder().url(url).post(body).withAuth(cfg).build()
        return executeJson<JobResponse>(req).job
    }

    suspend fun delete(paths: List<String>, waitMs: Int = 1500): JobInfo {
        val (url, cfg) = buildUrl("/delete")
        val body = json.encodeToString(DeleteRequest(paths, confirm = true, waitMs = waitMs))
            .toRequestBody(jsonMediaType)
        val req = Request.Builder().url(url).post(body).withAuth(cfg).build()
        return executeJson<JobResponse>(req).job
    }

    suspend fun listJobs(): List<JobInfo> {
        val (url, cfg) = buildUrl("/jobs")
        val req = Request.Builder().url(url).get().withAuth(cfg).build()
        return executeJson<JobsListResponse>(req).jobs
    }

    suspend fun getJob(jobId: String, waitMs: Int = 1000): JobInfo {
        val (url, cfg) = buildUrl("/jobs/$jobId", mapOf("wait_ms" to waitMs.toString()))
        val req = Request.Builder().url(url).get().withAuth(cfg).build()
        return executeJson<JobResponse>(req).job
    }

    suspend fun cancelJob(jobId: String): JobInfo {
        val (url, cfg) = buildUrl("/jobs/$jobId")
        val req = Request.Builder().url(url).delete().withAuth(cfg).build()
        return executeJson<JobResponse>(req).job
    }
}
