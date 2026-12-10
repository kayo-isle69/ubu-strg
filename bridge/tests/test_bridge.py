"""Integration tests: a real bridge server on an ephemeral port with a temp root.

Run with:  cd bridge && python3 -m unittest discover -s tests -v
"""

from __future__ import annotations

import http.client
import json
import os
import shutil
import sys
import tempfile
import time
import unittest
from urllib.parse import quote, urlencode

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

from ubuntu_files_bridge.config import Config  # noqa: E402
from ubuntu_files_bridge.paths import PathResolver  # noqa: E402
from ubuntu_files_bridge.server import BridgeHTTPServer, serve_in_thread  # noqa: E402

TOKEN = "t" * 43


class BridgeTestCase(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.tmp = tempfile.mkdtemp(prefix="ubf-test-")
        cls.root = os.path.join(cls.tmp, "rootfs")
        cls.outside = os.path.join(cls.tmp, "outside")
        os.makedirs(cls.root)
        os.makedirs(cls.outside)
        with open(os.path.join(cls.outside, "secret.txt"), "w") as fh:
            fh.write("top secret")
        cfg = Config(root=cls.root, port=0, token_file=os.path.join(cls.tmp, "token"),
                     log_file="")
        cls.server = BridgeHTTPServer(cfg, TOKEN)
        cls.port = cls.server.server_address[1]
        serve_in_thread(cls.server)

    @classmethod
    def tearDownClass(cls) -> None:
        cls.server.shutdown()
        cls.server.server_close()
        shutil.rmtree(cls.tmp, ignore_errors=True)

    def setUp(self) -> None:
        for name in os.listdir(self.root):
            p = os.path.join(self.root, name)
            if os.path.isdir(p) and not os.path.islink(p):
                shutil.rmtree(p)
            else:
                os.unlink(p)
        os.makedirs(os.path.join(self.root, "etc"))
        os.makedirs(os.path.join(self.root, "home", "user"))
        with open(os.path.join(self.root, "etc", "hosts"), "w") as fh:
            fh.write("127.0.0.1 localhost\n")
        self.server.list_cache.clear()

    # helpers -----------------------------------------------------------------
    def request(self, method: str, path: str, params: dict | None = None, body=None,
                headers: dict | None = None, token: str | None = TOKEN):
        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=30)
        url = path + ("?" + urlencode(params) if params else "")
        hdrs = {"Host": f"127.0.0.1:{self.port}"}
        if token is not None:
            hdrs["Authorization"] = f"Bearer {token}"
        if isinstance(body, (dict, list)):
            body = json.dumps(body).encode()
            hdrs["Content-Type"] = "application/json"
        hdrs.update(headers or {})
        conn.request(method, url, body=body, headers=hdrs)
        resp = conn.getresponse()
        data = resp.read()
        conn.close()
        return resp, data

    def json(self, method: str, path: str, params=None, body=None, expect: int = 200, **kw):
        resp, data = self.request(method, path, params, body, **kw)
        self.assertEqual(resp.status, expect, data)
        return json.loads(data)

    def wait_job(self, job: dict) -> dict:
        deadline = time.time() + 20
        while job["status"] in ("queued", "running") and time.time() < deadline:
            job = self.json("GET", f"/api/v1/jobs/{job['id']}", {"wait_ms": 500})["job"]
        return job


class AuthTests(BridgeTestCase):
    def test_missing_token(self):
        resp, data = self.request("GET", "/api/v1/health", token=None)
        self.assertEqual(resp.status, 401)
        self.assertEqual(json.loads(data)["error"]["code"], "UNAUTHORIZED")

    def test_wrong_token(self):
        resp, _ = self.request("GET", "/api/v1/health", token="x" * 43)
        self.assertEqual(resp.status, 401)

    def test_valid_token(self):
        data = self.json("GET", "/api/v1/health")
        self.assertTrue(data["ok"])

    def test_foreign_host_header_rejected(self):
        resp, data = self.request("GET", "/api/v1/health", headers={"Host": "evil.example:8765"})
        self.assertEqual(resp.status, 403)
        self.assertEqual(json.loads(data)["error"]["code"], "HOST_NOT_ALLOWED")

    def test_unknown_endpoint(self):
        resp, _ = self.request("GET", "/api/v1/nope")
        self.assertEqual(resp.status, 404)

    def test_info(self):
        info = self.json("GET", "/api/v1/info")
        self.assertEqual(info["api_version"], 1)
        self.assertIn("storage", info)


class PathSecurityTests(BridgeTestCase):
    def test_dotdot_is_clamped_to_root(self):
        data = self.json("GET", "/api/v1/list", {"path": "/../../.."})
        self.assertEqual(data["path"], "/")
        names = {e["name"] for e in data["entries"]}
        self.assertEqual(names, {"etc", "home"})

    def test_relative_path_rejected(self):
        resp, data = self.request("GET", "/api/v1/list", {"path": "etc"})
        self.assertEqual(resp.status, 400)

    def test_nul_rejected(self):
        resp, _ = self.request("GET", "/api/v1/stat", {"path": "/etc/\x00hosts"})
        self.assertEqual(resp.status, 400)

    def test_absolute_symlink_is_chrooted(self):
        os.symlink(self.outside, os.path.join(self.root, "escape"))
        # The absolute target is re-interpreted inside the root, so it does not exist.
        resp, _ = self.request("GET", "/api/v1/read", {"path": "/escape/secret.txt"})
        self.assertEqual(resp.status, 404)

    def test_relative_symlink_escape_is_clamped(self):
        os.symlink("../../../../outside", os.path.join(self.root, "home", "rel"))
        resp, data = self.request("GET", "/api/v1/read", {"path": "/home/rel/secret.txt"})
        self.assertEqual(resp.status, 404, data)

    def test_symlink_inside_root_works(self):
        os.symlink("/etc/hosts", os.path.join(self.root, "home", "hosts-link"))
        data = self.json("GET", "/api/v1/read", {"path": "/home/hosts-link", "length": 100})
        self.assertIn("localhost", data["text"])
        st = self.json("GET", "/api/v1/stat", {"path": "/home/hosts-link"})
        self.assertEqual(st["type"], "symlink")
        self.assertEqual(st["target_type"], "file")
        self.assertEqual(st["target_path"], "/etc/hosts")

    def test_host_absolute_link_into_rootfs(self):
        # proot link2symlink style: absolute host path pointing inside the rootfs
        os.symlink(os.path.join(self.root, "etc", "hosts"), os.path.join(self.root, "l2s"))
        data = self.json("GET", "/api/v1/read", {"path": "/l2s"})
        self.assertIn("localhost", data["text"])

    def test_symlink_loop(self):
        os.symlink("/b", os.path.join(self.root, "a"))
        os.symlink("/a", os.path.join(self.root, "b"))
        resp, data = self.request("GET", "/api/v1/read", {"path": "/a"})
        self.assertEqual(resp.status, 400)
        self.assertEqual(json.loads(data)["error"]["code"], "SYMLINK_LOOP")

    def test_resolver_unit(self):
        r = PathResolver(self.root)
        self.assertEqual(r.resolve("/etc/../etc/./hosts").virtual, "/etc/hosts")
        self.assertEqual(r.resolve("/etc/hosts").real, os.path.join(os.path.realpath(self.root), "etc", "hosts"))

    def test_delete_root_refused(self):
        resp, data = self.request("POST", "/api/v1/delete", body={"paths": ["/"], "confirm": True})
        self.assertEqual(resp.status, 403)

    def test_delete_symlink_does_not_touch_target(self):
        os.symlink("/etc", os.path.join(self.root, "etc-link"))
        job = self.json("POST", "/api/v1/delete", body={"paths": ["/etc-link"], "confirm": True},
                        expect=202)["job"]
        job = self.wait_job(job)
        self.assertEqual(job["status"], "completed")
        self.assertTrue(os.path.exists(os.path.join(self.root, "etc", "hosts")))
        self.assertFalse(os.path.lexists(os.path.join(self.root, "etc-link")))


class ListingTests(BridgeTestCase):
    def test_list_sorting_and_hidden(self):
        base = os.path.join(self.root, "home", "user")
        for name, size in (("b.txt", 30), ("a10.txt", 10), ("a2.txt", 20), (".hidden", 5)):
            with open(os.path.join(base, name), "wb") as fh:
                fh.write(b"x" * size)
        os.mkdir(os.path.join(base, "zdir"))
        data = self.json("GET", "/api/v1/list", {"path": "/home/user"})
        self.assertEqual([e["name"] for e in data["entries"]],
                         ["zdir", ".hidden", "a2.txt", "a10.txt", "b.txt"])
        data = self.json("GET", "/api/v1/list", {"path": "/home/user", "hidden": "0"})
        self.assertNotIn(".hidden", [e["name"] for e in data["entries"]])
        data = self.json("GET", "/api/v1/list", {"path": "/home/user", "sort": "size",
                                                 "order": "desc", "dirs_first": "0"})
        self.assertEqual(data["entries"][0]["name"], "b.txt")
        entry = data["entries"][0]
        for key in ("size", "mtime", "mtime_ns", "permissions", "extension", "owner"):
            self.assertIn(key, entry)
        self.assertEqual(entry["extension"], "txt")

    def test_large_directory_pagination(self):
        big = os.path.join(self.root, "big")
        os.mkdir(big)
        for i in range(3000):
            open(os.path.join(big, f"f{i:05d}"), "w").close()
        page1 = self.json("GET", "/api/v1/list", {"path": "/big", "limit": 1000})
        self.assertEqual(page1["total"], 3000)
        self.assertEqual(len(page1["entries"]), 1000)
        page3 = self.json("GET", "/api/v1/list", {"path": "/big", "offset": 2000, "limit": 1000})
        self.assertEqual(page3["entries"][-1]["name"], "f02999")

    def test_filter(self):
        data = self.json("GET", "/api/v1/list", {"path": "/etc", "filter": "HOS"})
        self.assertEqual([e["name"] for e in data["entries"]], ["hosts"])

    def test_list_file_is_error(self):
        resp, data = self.request("GET", "/api/v1/list", {"path": "/etc/hosts"})
        self.assertEqual(resp.status, 400)
        self.assertEqual(json.loads(data)["error"]["code"], "NOT_A_DIRECTORY")

    def test_search(self):
        os.makedirs(os.path.join(self.root, "home", "user", "proj", "src"))
        open(os.path.join(self.root, "home", "user", "proj", "src", "Main.kt"), "w").close()
        data = self.json("GET", "/api/v1/search", {"path": "/", "q": "main"})
        self.assertEqual([r["path"] for r in data["results"]], ["/home/user/proj/src/Main.kt"])
        data = self.json("GET", "/api/v1/search", {"path": "/", "q": "*.kt"})
        self.assertEqual(len(data["results"]), 1)

    def test_dirsize_and_storage(self):
        data = self.json("GET", "/api/v1/dirsize", {"path": "/etc"})
        self.assertEqual(data["files"], 1)
        data = self.json("GET", "/api/v1/storage")
        self.assertGreater(data["total"], 0)


class ReadWriteTests(BridgeTestCase):
    def test_read_text_and_binary(self):
        data = self.json("GET", "/api/v1/read", {"path": "/etc/hosts"})
        self.assertFalse(data["binary"])
        self.assertTrue(data["eof"])
        with open(os.path.join(self.root, "bin.dat"), "wb") as fh:
            fh.write(bytes(range(256)))
        data = self.json("GET", "/api/v1/read", {"path": "/bin.dat"})
        self.assertTrue(data["binary"])
        hexd = self.json("GET", "/api/v1/read", {"path": "/bin.dat", "format": "hex", "length": 32})
        self.assertTrue(hexd["text"].startswith("00000000  00 01 02"))

    def test_read_aligned_chunks_and_utf8_boundary(self):
        content = ("héllo wörld ✓\n" * 2000).encode()
        with open(os.path.join(self.root, "big.txt"), "wb") as fh:
            fh.write(content)
        offset, parts = 0, []
        while True:
            d = self.json("GET", "/api/v1/read", {"path": "/big.txt", "offset": offset,
                                                  "length": 1000, "align_lines": "1"})
            parts.append(d["text"])
            self.assertTrue(d["eof"] or d["text"].endswith("\n"))
            offset = d["next_offset"]
            if d["eof"]:
                break
        self.assertEqual("".join(parts).encode(), content)
        # unaligned chunks must never split a multibyte character
        offset, parts = 0, []
        while True:
            d = self.json("GET", "/api/v1/read", {"path": "/big.txt", "offset": offset, "length": 999})
            self.assertEqual(d["encoding"], "utf-8")
            parts.append(d["text"])
            offset = d["next_offset"]
            if d["eof"]:
                break
        self.assertEqual("".join(parts).encode(), content)

    def test_upload_never_silently_overwrites(self):
        resp, data = self.request("PUT", "/api/v1/file", {"path": "/etc/hosts"}, body=b"new")
        self.assertEqual(resp.status, 409)
        with open(os.path.join(self.root, "etc", "hosts")) as fh:
            self.assertIn("localhost", fh.read())
        entry = self.json("PUT", "/api/v1/file", {"path": "/etc/hosts", "on_conflict": "rename"},
                          body=b"new", expect=201)
        self.assertEqual(entry["name"], "hosts (1)")
        entry = self.json("PUT", "/api/v1/file", {"path": "/etc/hosts", "on_conflict": "overwrite"},
                          body=b"over", expect=201)
        with open(os.path.join(self.root, "etc", "hosts")) as fh:
            self.assertEqual(fh.read(), "over")

    def test_upload_new_and_chunked(self):
        payload = os.urandom(3 * 1024 * 1024 + 7)
        entry = self.json("PUT", "/api/v1/file", {"path": "/home/user/blob.bin"}, body=payload,
                          expect=201)
        self.assertEqual(entry["size"], len(payload))

        def gen():
            for i in range(0, len(payload), 100_000):
                yield payload[i:i + 100_000]
        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=30)
        try:
            conn.request("PUT", "/api/v1/file?" + urlencode({"path": "/home/user/chunked.bin"}),
                         body=gen(), headers={"Authorization": f"Bearer {TOKEN}",
                                              "Transfer-Encoding": "chunked"},
                         encode_chunked=True)
            resp = conn.getresponse()
            body = resp.read()
            self.assertEqual(resp.status, 201, body)
        finally:
            conn.close()
        with open(os.path.join(self.root, "home", "user", "chunked.bin"), "rb") as fh:
            self.assertEqual(fh.read(), payload)

    def test_save_with_mtime_check(self):
        st = self.json("GET", "/api/v1/read", {"path": "/etc/hosts"})
        mtime = st["mtime_ns"]
        os.chmod(os.path.join(self.root, "etc", "hosts"), 0o640)
        entry = self.json("PUT", "/api/v1/file", {"path": "/etc/hosts", "expected_mtime_ns": mtime},
                          body=b"saved\n")
        self.assertEqual(entry["mode"], "0640")
        # Saving again with the stale mtime must conflict.
        time.sleep(0.01)
        resp, data = self.request("PUT", "/api/v1/file", {"path": "/etc/hosts",
                                                          "expected_mtime_ns": mtime}, body=b"x")
        self.assertEqual(resp.status, 409)
        self.assertEqual(json.loads(data)["error"]["code"], "MODIFIED")
        self.assertFalse([n for n in os.listdir(os.path.join(self.root, "etc")) if n.endswith(".tmp")])

    def test_download_and_range(self):
        payload = bytes(range(256)) * 100
        with open(os.path.join(self.root, "d.bin"), "wb") as fh:
            fh.write(payload)
        resp, data = self.request("GET", "/api/v1/download", {"path": "/d.bin"})
        self.assertEqual(resp.status, 200)
        self.assertEqual(data, payload)
        self.assertIn("attachment", resp.getheader("Content-Disposition"))
        resp, data = self.request("GET", "/api/v1/download", {"path": "/d.bin"},
                                  headers={"Range": "bytes=100-199"})
        self.assertEqual(resp.status, 206)
        self.assertEqual(data, payload[100:200])
        resp, data = self.request("GET", "/api/v1/download", {"path": "/d.bin"},
                                  headers={"Range": "bytes=-10"})
        self.assertEqual(data, payload[-10:])
        resp, _ = self.request("GET", "/api/v1/download", {"path": "/d.bin"},
                               headers={"Range": "bytes=999999-"})
        self.assertEqual(resp.status, 416)

    def test_unicode_and_non_utf8_names(self):
        name = "ملف ✓.txt"
        self.json("PUT", "/api/v1/file", {"path": f"/home/{name}"}, body=b"hi", expect=201)
        data = self.json("GET", "/api/v1/list", {"path": "/home"})
        self.assertIn(name, [e["name"] for e in data["entries"]])
        raw = os.path.join(os.fsencode(self.root), b"home", b"bad\xffname")
        open(raw, "w").close()
        data = self.json("GET", "/api/v1/list", {"path": "/home"})
        bad = [e for e in data["entries"] if e["name"].startswith("bad")][0]
        # Round trip: the client percent-encodes the original byte (surrogateescape).
        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=10)
        try:
            conn.request("GET", "/api/v1/stat?path=" + quote("/home/bad") + "%FF" + quote("name"),
                         headers={"Authorization": f"Bearer {TOKEN}"})
            resp = conn.getresponse()
            body = resp.read()
            self.assertEqual(resp.status, 200, body)
        finally:
            conn.close()
        self.assertEqual(bad["name"], "bad\udcffname")

    def test_grep(self):
        with open(os.path.join(self.root, "g.txt"), "w") as fh:
            fh.write("alpha\nBeta\ngamma beta\n")
        data = self.json("GET", "/api/v1/grep", {"path": "/g.txt", "q": "beta"})
        self.assertEqual([m["line"] for m in data["matches"]], [2, 3])
        self.assertEqual(data["matches"][1]["offset"], len("alpha\nBeta\n"))


class OperationTests(BridgeTestCase):
    def test_mkdir_touch_rename(self):
        self.json("POST", "/api/v1/mkdir", body={"path": "/home/user/new"}, expect=201)
        resp, _ = self.request("POST", "/api/v1/mkdir", body={"path": "/home/user/new"})
        self.assertEqual(resp.status, 409)
        self.json("POST", "/api/v1/touch", body={"path": "/home/user/new/a.txt"}, expect=201)
        resp, _ = self.request("POST", "/api/v1/touch", body={"path": "/home/user/new/a.txt"})
        self.assertEqual(resp.status, 409)
        entry = self.json("POST", "/api/v1/rename", body={"path": "/home/user/new/a.txt",
                                                          "new_name": "b.txt"})
        self.assertEqual(entry["path"], "/home/user/new/b.txt")
        resp, data = self.request("POST", "/api/v1/rename", body={"path": "/home/user/new/b.txt",
                                                                  "new_name": "../x"})
        self.assertEqual(resp.status, 400)
        self.json("POST", "/api/v1/touch", body={"path": "/home/user/new/c.txt"}, expect=201)
        resp, _ = self.request("POST", "/api/v1/rename", body={"path": "/home/user/new/c.txt",
                                                               "new_name": "b.txt"})
        self.assertEqual(resp.status, 409)

    def test_copy_move_delete(self):
        src = os.path.join(self.root, "home", "user", "proj")
        os.makedirs(os.path.join(src, "sub"))
        with open(os.path.join(src, "sub", "f.txt"), "w") as fh:
            fh.write("data")
        os.symlink("sub/f.txt", os.path.join(src, "link"))

        job = self.json("POST", "/api/v1/copy", body={"sources": ["/home/user/proj"],
                                                      "destination": "/etc"}, expect=202)["job"]
        job = self.wait_job(job)
        self.assertEqual(job["status"], "completed", job)
        self.assertTrue(os.path.islink(os.path.join(self.root, "etc", "proj", "link")))
        with open(os.path.join(self.root, "etc", "proj", "sub", "f.txt")) as fh:
            self.assertEqual(fh.read(), "data")

        # Conflict detection before anything happens
        resp, data = self.request("POST", "/api/v1/copy", body={"sources": ["/home/user/proj"],
                                                                "destination": "/etc"})
        self.assertEqual(resp.status, 409)
        self.assertEqual(json.loads(data)["error"]["details"]["conflicts"], ["proj"])

        job = self.wait_job(self.json("POST", "/api/v1/copy", body={
            "sources": ["/home/user/proj"], "destination": "/etc", "on_conflict": "rename"},
            expect=202)["job"])
        self.assertEqual(job["result"]["created"], ["/etc/proj (1)"])

        # Copy into itself is refused
        resp, data = self.request("POST", "/api/v1/copy", body={
            "sources": ["/home/user/proj"], "destination": "/home/user/proj/sub"})
        self.assertEqual(resp.status, 400)

        job = self.wait_job(self.json("POST", "/api/v1/move", body={
            "sources": ["/home/user/proj"], "destination": "/home"}, expect=202)["job"])
        self.assertEqual(job["status"], "completed", job)
        self.assertTrue(os.path.isdir(os.path.join(self.root, "home", "proj")))
        self.assertFalse(os.path.exists(src))

        resp, data = self.request("POST", "/api/v1/delete", body={"paths": ["/home/proj"]})
        self.assertEqual(resp.status, 400)
        self.assertEqual(json.loads(data)["error"]["code"], "CONFIRMATION_REQUIRED")
        job = self.wait_job(self.json("POST", "/api/v1/delete", body={
            "paths": ["/home/proj", "/etc/proj (1)"], "confirm": True}, expect=202)["job"])
        self.assertEqual(job["status"], "completed", job)
        self.assertFalse(os.path.exists(os.path.join(self.root, "home", "proj")))

    def test_overwrite_policy(self):
        os.makedirs(os.path.join(self.root, "a"))
        with open(os.path.join(self.root, "a", "hosts"), "w") as fh:
            fh.write("other")
        job = self.wait_job(self.json("POST", "/api/v1/copy", body={
            "sources": ["/a/hosts"], "destination": "/etc", "on_conflict": "overwrite"},
            expect=202)["job"])
        self.assertEqual(job["status"], "completed")
        with open(os.path.join(self.root, "etc", "hosts")) as fh:
            self.assertEqual(fh.read(), "other")
        job = self.wait_job(self.json("POST", "/api/v1/copy", body={
            "sources": ["/a/hosts"], "destination": "/etc", "on_conflict": "skip"},
            expect=202)["job"])
        self.assertEqual(job["result"].get("skipped"), 1)

    def test_jobs_list_and_cancel_unknown(self):
        self.json("GET", "/api/v1/jobs")
        resp, _ = self.request("DELETE", "/api/v1/jobs/0123456789abcdef")
        self.assertEqual(resp.status, 404)

    def test_bad_json(self):
        resp, data = self.request("POST", "/api/v1/mkdir", body=b"{nope",
                                  headers={"Content-Type": "application/json"})
        self.assertEqual(resp.status, 400)

    def test_mkdir_exist_ok(self):
        self.json("POST", "/api/v1/mkdir", body={"path": "/home/user/dupdir"}, expect=201)
        resp, _ = self.request("POST", "/api/v1/mkdir", body={"path": "/home/user/dupdir"})
        self.assertEqual(resp.status, 409)
        entry = self.json("POST", "/api/v1/mkdir",
                          body={"path": "/home/user/dupdir", "parents": True, "exist_ok": True},
                          expect=201)
        self.assertEqual(entry["path"], "/home/user/dupdir")

    def test_walk_tree(self):
        base = os.path.join(self.root, "home", "user", "tree")
        os.makedirs(os.path.join(base, "sub", "empty"))
        with open(os.path.join(base, "a.txt"), "wb") as fh:
            fh.write(b"12345")
        with open(os.path.join(base, "sub", "b.bin"), "wb") as fh:
            fh.write(b"0123456789")
        os.symlink("/etc/hosts", os.path.join(base, "escape_link"))

        data = self.json("GET", "/api/v1/walk?path=/home/user/tree")
        self.assertEqual(data["path"], "/home/user/tree")
        self.assertEqual(data["total_files"], 2)
        self.assertEqual(data["total_dirs"], 2)
        self.assertEqual(data["total_bytes"], 15)
        self.assertFalse(data["truncated"])
        self.assertFalse(data["timed_out"])
        rels = [(e["rel_path"], e["type"], e["size"]) for e in data["entries"]]
        self.assertIn(("a.txt", "file", 5), rels)
        self.assertIn(("sub", "dir", 0), rels)
        self.assertIn(("sub/b.bin", "file", 10), rels)
        self.assertIn(("sub/empty", "dir", 0), rels)
        # Symlink is not followed or emitted as regular file
        self.assertTrue(all(r[0] != "escape_link" for r in rels))


class ConfigTests(unittest.TestCase):
    def test_refuses_public_bind(self):
        from ubuntu_files_bridge.config import ConfigError, load_config
        with self.assertRaises(ConfigError):
            load_config(None, {"host": "0.0.0.0", "token_file": "/tmp/x"})
        with self.assertRaises(ConfigError):
            load_config(None, {"host": "192.168.1.5", "token_file": "/tmp/x"})

    def test_token_created_private(self):
        from ubuntu_files_bridge.config import load_or_create_token
        d = tempfile.mkdtemp()
        try:
            path = os.path.join(d, "sub", "token")
            token, created = load_or_create_token(path)
            self.assertTrue(created)
            self.assertGreaterEqual(len(token), 32)
            self.assertEqual(os.stat(path).st_mode & 0o077, 0)
            again, created2 = load_or_create_token(path)
            self.assertEqual(token, again)
            self.assertFalse(created2)
        finally:
            shutil.rmtree(d)


if __name__ == "__main__":
    unittest.main()
