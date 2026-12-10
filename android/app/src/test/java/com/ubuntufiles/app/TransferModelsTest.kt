package com.ubuntufiles.app

import com.ubuntufiles.app.data.WalkResponse
import com.ubuntufiles.app.data.transfer.TransferManager
import com.ubuntufiles.app.data.transfer.TransferSpeedTracker
import com.ubuntufiles.app.ui.components.Formatters
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferModelsTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun speedTrackerComputesPositiveRate() {
        val tracker = TransferSpeedTracker()
        assertEquals(0L, tracker.record(0L, 1_000L))
        val rate = tracker.record(1_048_576L, 2_000L) // 1 MB in 1s
        assertEquals(1_048_576L, rate)
        assertEquals("1.0 MB/s", Formatters.formatSpeed(rate))
        assertEquals("—", Formatters.formatSpeed(0L))
    }

    @Test
    fun summarizesTransferNames() {
        assertEquals("Transfer", TransferManager.summarizeNames(emptyList()))
        assertEquals("archive.zip", TransferManager.summarizeNames(listOf("archive.zip")))
        assertEquals("a.txt + 2 more", TransferManager.summarizeNames(listOf("a.txt", "b.txt", "c.txt")))
    }

    @Test
    fun decodesWalkResponse() {
        val raw = """
            {
              "path": "/root/project",
              "entries": [
                {"rel_path": "src", "path": "/root/project/src", "type": "dir", "size": 0},
                {"rel_path": "src/main.py", "path": "/root/project/src/main.py", "type": "file", "size": 420}
              ],
              "total_bytes": 420,
              "total_files": 1,
              "total_dirs": 1,
              "truncated": false,
              "timed_out": false
            }
        """.trimIndent()
        val walk = json.decodeFromString<WalkResponse>(raw)
        assertEquals("/root/project", walk.path)
        assertEquals(420L, walk.totalBytes)
        assertEquals(2, walk.entries.size)
        assertTrue(walk.entries[0].isDirectory)
        assertFalse(walk.entries[1].isDirectory)
    }
}
