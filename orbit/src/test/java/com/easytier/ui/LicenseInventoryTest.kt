package com.easytier.ui

import com.easytier.BuildConfig
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseInventoryTest {
    private val assets = File(requireNotNull(System.getProperty("licenseAssets")))

    @Test
    fun bundledNoticesMatchAppVersion() {
        val version = BuildConfig.VERSION_NAME
        assertTrue(assets.resolve(MAVEN_NOTICE).readText().startsWith("# Orbit $version "))
        assertTrue("## v$version 源码树的原生组件" in assets.resolve("SOURCE_AVAILABILITY.md").readLines())
        for (file in assets.walkTopDown().filter { it.isFile }) {
            assertTrue(file.name, "{{VERSION}}" !in file.readText())
        }
    }

    @Test
    fun bundledInventoryCoversReleaseAndAdaptations() {
        val notice = assets.resolve(MAVEN_NOTICE).readText()
        val entries = licenseInventory(notice)
        val coordinates = entries.mapNotNull { it.coordinate }
        assertEquals(161, coordinates.distinct().size)
        assertEquals(168, entries.size)
        assertEquals(0, entries.count { "search.maven.org" in it.homepage })
        assertEquals(null, licenseUrl("unknown"))
        assertEquals(licenseUrl("GPL-3.0"), licenseUrl("GPL-3.0-only"))
        assertEquals(entries.size, entries.map { it.name }.distinct().size)
        assertEquals(7, entries.count { it.modified })
        assertTrue(entries.all { it.modified == (it.coordinate == null) })
        assertTrue(entries.all { it.homepage.startsWith("https://") })
        assertTrue(entries.filterNot { it.modified }.all { it.license == "Apache-2.0" })
        assertTrue(entries.any { it.name.startsWith("EasyTier") && it.license == "LGPL-3.0" })
        val glassNotice = assets.resolve("glass-NOTICE.txt").readLines()
        val adaptations = entries.filter { it.glass != null }
        assertEquals(6, adaptations.size)
        for (entry in adaptations) {
            val glass = requireNotNull(entry.glass)
            val url = entry.homepage
            assertTrue(glass.useZh.isNotBlank() && glass.useEn.isNotBlank())
            assertTrue(glass.snapshot.matches(Regex("[0-9a-f]{40}")))
            assertTrue(url in glassNotice && "/${glass.snapshot}" in url)
        }
        for (id in entries.map { it.license }.toSet() + "GPL-3.0") {
            assertTrue(licenseUrl(id)?.startsWith("https://") == true)
            assertTrue(assets.resolve("$id.txt").length() > 0)
        }
    }
}
