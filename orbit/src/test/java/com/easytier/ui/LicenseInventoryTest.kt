package com.easytier.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseInventoryTest {
    @Test
    fun bundledInventoryCoversReleaseAndAdaptations() {
        val assets = File("src/main/assets/licenses")
        val notice = assets.resolve(MAVEN_NOTICE).readText()
        val entries = licenseInventory(notice)
        val coordinates = entries.mapNotNull { it.coordinate }
        assertEquals(161, coordinates.distinct().size)
        assertEquals(168, entries.size)
        assertEquals(entries.size, entries.map { it.name }.distinct().size)
        assertEquals(7, entries.count { it.modified })
        assertTrue(entries.all { it.modified == (it.coordinate == null) })
        assertTrue(entries.filter { it.modified }.all { it.homepage?.startsWith("https://") == true })
        assertTrue(entries.filterNot { it.modified }.all { it.license == "Apache-2.0" })
        assertTrue(entries.any { it.name.startsWith("EasyTier") && it.license == "LGPL-3.0" })
        for (id in entries.map { it.license }.toSet() + "GPL-3.0") {
            assertTrue(assets.resolve("$id.txt").length() > 0)
        }
    }
}
