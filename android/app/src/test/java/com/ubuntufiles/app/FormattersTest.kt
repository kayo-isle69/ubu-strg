package com.ubuntufiles.app

import com.ubuntufiles.app.ui.components.Formatters
import org.junit.Assert.assertEquals
import org.junit.Test

class FormattersTest {

    @Test
    fun formatBytesHandlesRanges() {
        assertEquals("0 B", Formatters.formatBytes(0))
        assertEquals("512 B", Formatters.formatBytes(512))
        assertEquals("1.0 KB", Formatters.formatBytes(1024))
        assertEquals("1.5 MB", Formatters.formatBytes(1572864))
    }

    @Test
    fun joinAndParentPaths() {
        assertEquals("/etc", Formatters.joinPath("/", "etc"))
        assertEquals("/etc/hosts", Formatters.joinPath("/etc", "hosts"))
        assertEquals("/etc/hosts", Formatters.joinPath("/etc/", "/hosts"))
        assertEquals("/etc", Formatters.parentPath("/etc/hosts"))
        assertEquals("/", Formatters.parentPath("/etc"))
        assertEquals("/", Formatters.parentPath("/"))
    }

    @Test
    fun breadcrumbsBuildsHierarchy() {
        assertEquals(listOf("/" to "/"), Formatters.breadcrumbs("/"))
        assertEquals(
            listOf("/" to "/", "home" to "/home", "user" to "/home/user"),
            Formatters.breadcrumbs("/home/user"),
        )
    }
}
