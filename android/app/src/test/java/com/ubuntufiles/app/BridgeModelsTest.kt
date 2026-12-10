package com.ubuntufiles.app

import com.ubuntufiles.app.data.ApiErrorEnvelope
import com.ubuntufiles.app.data.InfoResponse
import com.ubuntufiles.app.data.ListResponse
import com.ubuntufiles.app.data.ReadResponse
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeModelsTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun decodesListResponse() {
        val raw = """
            {
              "path": "/etc",
              "parent": "/",
              "total": 1,
              "offset": 0,
              "limit": 500,
              "writable": true,
              "entries": [
                {
                  "name": "hosts",
                  "path": "/etc/hosts",
                  "type": "file",
                  "size": 174,
                  "mtime": 1700000000.0,
                  "mtime_ns": "1700000000000000000",
                  "mode": "0644",
                  "permissions": "-rw-r--r--",
                  "uid": 0,
                  "gid": 0,
                  "owner": "root",
                  "group": "root",
                  "hidden": false,
                  "extension": ""
                }
              ]
            }
        """.trimIndent()

        val resp = json.decodeFromString<ListResponse>(raw)
        assertEquals("/etc", resp.path)
        assertEquals(1, resp.entries.size)
        assertTrue(resp.entries[0].isRegularFile)
        assertFalse(resp.entries[0].isDirectory)
    }

    @Test
    fun decodesReadAndErrorResponses() {
        val readRaw = """
            {"path":"/etc/hosts","offset":0,"length":5,"next_offset":5,"size":5,"eof":true,"binary":false,"encoding":"utf-8","mtime_ns":"123","text":"hello"}
        """.trimIndent()
        val read = json.decodeFromString<ReadResponse>(readRaw)
        assertEquals("hello", read.text)
        assertTrue(read.eof)

        val errRaw = """{"error":{"code":"MODIFIED","message":"Changed externally","path":"/etc/hosts"}}"""
        val err = json.decodeFromString<ApiErrorEnvelope>(errRaw)
        assertEquals("MODIFIED", err.error.code)

        val infoRaw = """{"name":"ubuntu-files-bridge","version":"0.1.0","api_version":1,"mode":"proot","root":"/","os":"Ubuntu 24.04","storage":{"path":"/","total":1000,"used":400,"free":600}}"""
        val info = json.decodeFromString<InfoResponse>(infoRaw)
        assertEquals("proot", info.mode)
        assertEquals(600L, info.storage?.free)
    }
}
