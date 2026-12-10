# Ubuntu Files Bridge — HTTP API Protocol (`v1`)

Base URL: `http://127.0.0.1:<port>/api/v1` (default port `8765`).

The bridge binds **exclusively** to loopback (`127.0.0.1` or `::1`), validates the `Host` header against loopback/allowed hosts (prevents DNS rebinding), and authenticates **every** request using a Bearer token.

---

## Authentication & Security

Every endpoint requires:

```http
Authorization: Bearer <token>
```

- Missing or invalid tokens return `401 Unauthorized` with `WWW-Authenticate: Bearer realm="ubuntu-files"` after a 250ms throttle delay.
- Non-loopback `Host` headers return `403 HOST_NOT_ALLOWED`.
- All virtual paths must start with `/`, must not contain NUL bytes, and are canonicalized and chrooted inside the configured `root` directory (`PathResolver`). Symlinks cannot escape `root`.
- No shell commands are ever executed by the bridge.

---

## Common Error Format

All errors return JSON:

```json
{
  "error": {
    "code": "NOT_FOUND",
    "message": "No such file or directory",
    "path": "/etc/does-not-exist",
    "details": { "errno": 2 }
  }
}
```

Common error codes: `UNAUTHORIZED` (401), `HOST_NOT_ALLOWED` (403), `PERMISSION_DENIED` (403), `READ_ONLY_FS` (403), `NOT_FOUND` (404), `NO_SUCH_ENDPOINT` (404), `JOB_NOT_FOUND` (404), `METHOD_NOT_ALLOWED` (405), `ALREADY_EXISTS` (409), `MODIFIED` (409), `FILE_GONE` (409), `NOT_EMPTY` (409), `IS_A_DIRECTORY` (400/409), `NOT_A_DIRECTORY` (400), `NOT_A_REGULAR_FILE` (400), `BAD_REQUEST` (400), `CONFIRMATION_REQUIRED` (400), `TOO_LARGE` (413), `RANGE_NOT_SATISFIABLE` (416), `NO_SPACE` (507), `NOT_SUPPORTED` (501).

---

## Common Object: `Entry`

```json
{
  "name": "hosts",
  "path": "/etc/hosts",
  "type": "file",
  "size": 174,
  "mtime": 1765200000.123,
  "mtime_ns": "1765200000123456789",
  "mode": "0644",
  "permissions": "-rw-r--r--",
  "uid": 0,
  "gid": 0,
  "owner": "root",
  "group": "root",
  "hidden": false,
  "extension": ""
}
```

- `type`: `"file" | "dir" | "symlink" | "other"`
- For symlinks, optional fields: `link_target`, `target_type` (`"file" | "dir" | "broken" | ...`), `target_path`.
- For special files, optional `special`: `"fifo" | "socket" | "char_device" | "block_device"`.

---

## Endpoints

### System & Status

#### `GET /api/v1/health`
Quick connectivity and auth check.
```json
{ "ok": true, "name": "ubuntu-files-bridge", "version": "0.1.0", "api_version": 1 }
```

#### `GET /api/v1/info`
Server metadata, OS info, rootfs storage usage, and configured limits.
```json
{
  "name": "ubuntu-files-bridge",
  "version": "0.1.0",
  "api_version": 1,
  "mode": "proot",
  "root": "/",
  "os": "Ubuntu 24.04 LTS",
  "hostname": "localhost",
  "user": "root",
  "uid": 0,
  "home": "/root",
  "python": "3.14.0",
  "started": 1765300000.0,
  "time": 1765300100.0,
  "storage": { "path": "/", "total": 128000000000, "used": 64000000000, "free": 64000000000 },
  "limits": { "max_read_bytes": 4194304, "max_upload_bytes": 0, "search_max_results": 1000 }
}
```

#### `GET /api/v1/storage?path=/`
Returns disk usage (`total`, `used`, `free` in bytes) for the filesystem containing `path`.

#### `GET /api/v1/dirsize?path=/var/log&timeout_s=10`
Computes recursive directory size (`size`, `files`, `dirs`, `complete`).

#### `GET /api/v1/walk?path=/home/user/project&max_entries=50000&timeout_s=30`
Returns a pre-order manifest of subdirectories and regular files under `path` without following symlinks. Used by Ubuntu-to-Android folder transfers to compute total byte/item counts upfront and preserve empty subdirectories.
```json
{
  "path": "/home/user/project",
  "entries": [
    { "rel_path": "src", "path": "/home/user/project/src", "type": "dir", "size": 0 },
    { "rel_path": "src/main.py", "path": "/home/user/project/src/main.py", "type": "file", "size": 420 }
  ],
  "total_bytes": 420,
  "total_files": 1,
  "total_dirs": 1,
  "truncated": false,
  "timed_out": false
}
```

---

### Browsing & Metadata

#### `GET /api/v1/list`
Query parameters:
- `path` (default `/`)
- `sort`: `name | size | mtime | type` (default `name`)
- `order`: `asc | desc` (default `asc`)
- `hidden`: `1|0|true|false` (default `true`)
- `dirs_first`: `1|0|true|false` (default `true`)
- `offset`: integer `>= 0` (default `0`)
- `limit`: integer `1..5000` (default `500`)
- `filter`: optional case-insensitive substring filter on entry name

Response:
```json
{
  "path": "/etc",
  "parent": "/",
  "total": 142,
  "offset": 0,
  "limit": 500,
  "writable": true,
  "entries": [ /* Entry[] */ ]
}
```

#### `GET /api/v1/stat?path=/etc/hosts`
Returns a single `Entry` object (does not follow the final symlink).

---

### Reading, Searching, Downloading, Uploading

#### `GET /api/v1/read`
Reads a byte window of a regular file (designed for editing and viewing large files without loading them fully into memory).
Query parameters:
- `path` (required)
- `offset`: byte offset (default `0`)
- `length`: byte length (default `65536`, max `max_read_bytes`)
- `align_lines`: `true|false` (default `false`) — trims chunk at last `\n` when not at EOF
- `format`: `text | hex` (default `text`)

Response:
```json
{
  "path": "/etc/hosts",
  "offset": 0,
  "length": 174,
  "next_offset": 174,
  "size": 174,
  "eof": true,
  "binary": false,
  "encoding": "utf-8",
  "mtime_ns": "1765200000123456789",
  "text": "127.0.0.1 localhost\n"
}
```

#### `GET /api/v1/download?path=/path/to/file` (also `HEAD`)
Streams raw file bytes. Supports `Range: bytes=start-end` and `Range: bytes=-suffix` (`206 Partial Content`). Returns `Content-Disposition`, `Accept-Ranges: bytes`, and `X-File-Mtime-Ns`.

#### `PUT /api/v1/file?path=/path/to/file`
Streams request body (`Content-Length` or `Transfer-Encoding: chunked`) into a file.
Query parameters:
- `path` (required)
- `on_conflict`: `fail | rename | overwrite` (default `fail` — never silently overwrites)
- `expected_mtime_ns`: optional optimistic-concurrency guard for saving edited files. Returns `409 MODIFIED` if changed on disk since open, or `409 FILE_GONE` if deleted. Replaces atomically preserving mode/owner.

Response: `201 Created` (new upload) or `200 OK` (save with `expected_mtime_ns`) with the resulting `Entry`.

#### `GET /api/v1/search`
Recursive filename search (supports `*`, `?`, `[...]` wildcards or substring match).
Query parameters: `path` (default `/`), `q` (required), `hidden` (default `true`), `include_system` (default `false`, skips `/proc`, `/sys`, `/dev`), `max_results` (default `200`), `timeout_s` (default `20`).
Response: `{ "path", "query", "results": Entry[], "scanned", "truncated", "timed_out" }`.

#### `GET /api/v1/grep`
Line-by-line text search inside a single file (works on huge files without loading into memory).
Query parameters: `path` (required), `q` (required), `case` (`true|false`, default `false`), `max_results` (default `500`).
Response: `{ "path", "query", "matches": [{ "line", "offset", "column", "preview", "preview_start" }], "truncated", "timed_out" }`.

---

### File & Folder Mutations

#### `POST /api/v1/mkdir`
Body: `{ "path": "/home/user/newdir", "parents": false, "exist_ok": false }` -> `201` `Entry`.
When `exist_ok` is `true`, an existing directory at `path` returns `201` with its `Entry` instead of `409 ALREADY_EXISTS` (used by Android-to-Ubuntu folder transfers).

#### `POST /api/v1/touch`
Body: `{ "path": "/home/user/newfile.txt" }` -> `201` `Entry` (fails with `409 ALREADY_EXISTS` if it exists).

#### `POST /api/v1/rename`
Body: `{ "path": "/home/user/old.txt", "new_name": "new.txt" }` -> `200` `Entry`.

---

### Background Jobs (Copy, Move, Delete)

#### `POST /api/v1/copy`
Body: `{ "sources": ["/a"], "destination": "/dest", "on_conflict": "fail|skip|rename|overwrite", "wait_ms": 1500 }` -> `202` `{ "job": Job }`.

#### `POST /api/v1/move`
Body: `{ "sources": ["/a"], "destination": "/dest", "on_conflict": "fail|skip|rename|overwrite", "wait_ms": 1500 }` -> `202` `{ "job": Job }`.

#### `POST /api/v1/delete`
Body: `{ "paths": ["/a"], "confirm": true, "wait_ms": 1500 }` -> `202` `{ "job": Job }`.
- `"confirm": true` is **mandatory** (`400 CONFIRMATION_REQUIRED` otherwise).
- Deleting `/` is always refused (`403`).
- Deleting a symlink removes only the link, never its target.

#### `GET /api/v1/jobs`
Lists recent and active jobs: `{ "jobs": Job[] }`.

#### `GET /api/v1/jobs/{id}?wait_ms=0`
Returns `{ "job": Job }`. Optional `wait_ms` (`0..10000`) enables long-polling.

#### `DELETE /api/v1/jobs/{id}`
Requests cancellation of a running job: `{ "job": Job }`.
