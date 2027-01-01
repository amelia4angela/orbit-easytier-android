package com.easytier

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ConfigFilesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun preservesNames() {
        for (name in listOf("Office VPN", "中文 网络", "Home (Backup)", "test@home")) {
            assertEquals(name, sanitizeName(name))
        }
        assertEquals("a_________b", sanitizeName("a/\\:*?\"<>|b"))
        assertEquals("网".repeat(64), sanitizeName("网".repeat(70)))
    }

    @Test fun canonicalBackupBeatsLocalAlias() {
        val local = temp.newFolder()
        val backup = temp.newFolder()
        val files = ConfigFiles(local, backup)
        File(local, "Office_VPN.json").writeText("alias")
        assertEquals("alias", files.read("Office VPN"))
        File(backup, "Office VPN.json").writeText("backup")
        assertEquals("backup", files.read("Office VPN"))
        File(local, "Office VPN.json").writeText("local")
        assertEquals("local", files.read("Office VPN"))
        assertEquals("alias", files.read("Office_VPN"))
    }

    @Test fun longLegacyFileIsNeverRenamed() {
        val local = temp.newFolder()
        val files = ConfigFiles(local, temp.newFolder())
        val name = "a".repeat(70)
        val legacy = File(local, "$name.json").apply { writeText("legacy") }
        assertEquals(legacy, files.resolve(name))
        files.write(sanitizeName(name), "current")
        assertEquals("current", files.read(name))
        assertEquals("legacy", legacy.readText())
        assertNull(files.resolve("missing"))
    }
}
