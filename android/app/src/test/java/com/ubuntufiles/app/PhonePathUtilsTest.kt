package com.ubuntufiles.app

import com.ubuntufiles.app.data.SortField
import com.ubuntufiles.app.data.SortOrder
import com.ubuntufiles.app.data.phone.PhoneBackend
import com.ubuntufiles.app.data.phone.PhoneFileEntry
import com.ubuntufiles.app.data.phone.PhonePathUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhonePathUtilsTest {

    @Test
    fun blocksPrivateAppAndSystemPaths() {
        assertTrue(PhonePathUtils.isRestrictedAndroidPath("/storage/emulated/0/Android/data"))
        assertTrue(PhonePathUtils.isRestrictedAndroidPath("/storage/emulated/0/Android/data/com.termux/files"))
        assertTrue(PhonePathUtils.isRestrictedAndroidPath("/storage/emulated/0/Android/obb/com.game"))
        assertTrue(PhonePathUtils.isRestrictedAndroidPath("/data/data/com.termux"))
        assertTrue(PhonePathUtils.isRestrictedAndroidPath("/system/priv-app"))

        assertFalse(PhonePathUtils.isRestrictedAndroidPath("/storage/emulated/0"))
        assertFalse(PhonePathUtils.isRestrictedAndroidPath("/storage/emulated/0/Download"))
        assertFalse(PhonePathUtils.isRestrictedAndroidPath("/storage/emulated/0/Documents/notes.txt"))
        assertFalse(PhonePathUtils.isRestrictedAndroidPath("/storage/emulated/0/Pictures/photo.jpg"))
        assertFalse(PhonePathUtils.isRestrictedAndroidPath("/storage/emulated/0/Android/media/my-app"))
    }

    @Test
    fun generatesUniqueFileNamesPreservingExtensions() {
        val existing = setOf("report.pdf", "report (1).pdf", "archive.tar.gz", ".bashrc")
        assertEquals("report (2).pdf", PhonePathUtils.uniqueFileName(existing, "report.pdf"))
        assertEquals("archive (1).tar.gz", PhonePathUtils.uniqueFileName(existing, "archive.tar.gz"))
        assertEquals(".bashrc (1)", PhonePathUtils.uniqueFileName(existing, ".bashrc"))
        assertEquals("new.txt", PhonePathUtils.uniqueFileName(existing, "new.txt"))
    }

    @Test
    fun extractsExtensionsCorrectly() {
        assertEquals("kt", PhonePathUtils.extensionOf("Main.KT", false))
        assertEquals("", PhonePathUtils.extensionOf(".gitignore", false))
        assertEquals("", PhonePathUtils.extensionOf("folder.d", true))
        assertEquals("gz", PhonePathUtils.extensionOf("backup.tar.gz", false))
    }

    @Test
    fun formatsSharedDisplayPaths() {
        assertEquals(
            "Internal Storage",
            PhonePathUtils.formatSharedDisplayPath("/storage/emulated/0", "/storage/emulated/0"),
        )
        assertEquals(
            "Internal Storage/Download/ubuntu",
            PhonePathUtils.formatSharedDisplayPath("/storage/emulated/0", "/storage/emulated/0/Download/ubuntu"),
        )
    }

    @Test
    fun sortsEntriesNaturallyWithDirsFirst() {
        val entries = listOf(
            PhoneFileEntry("1", "file10.txt", false, 100, 1000, "", "txt", false, true, PhoneBackend.DIRECT_SHARED),
            PhoneFileEntry("2", "file2.txt", false, 200, 2000, "", "txt", false, true, PhoneBackend.DIRECT_SHARED),
            PhoneFileEntry("3", "Docs", true, 0, 500, "", "", false, true, PhoneBackend.DIRECT_SHARED),
        )
        val sorted = PhonePathUtils.sortPhoneEntries(entries, SortField.NAME, SortOrder.ASC, dirsFirst = true)
        assertEquals(listOf("Docs", "file2.txt", "file10.txt"), sorted.map { it.name })

        val bySizeDesc = PhonePathUtils.sortPhoneEntries(entries, SortField.SIZE, SortOrder.DESC, dirsFirst = false)
        assertEquals(listOf("file2.txt", "file10.txt", "Docs"), bySizeDesc.map { it.name })
    }
}
