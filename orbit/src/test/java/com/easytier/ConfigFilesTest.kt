package com.easytier

import com.easytier.ui.ConfigState
import org.json.JSONObject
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
        assertNull(files.read("Office VPN"))
        File(backup, "Office VPN.json").writeText("backup")
        assertEquals("backup", files.read("Office VPN"))
        File(local, "Office VPN.json").writeText("local")
        assertEquals("local", files.read("Office VPN"))
        assertEquals("alias", files.read("Office_VPN"))
    }

    @Test fun collapsedNamesCannotIdentifyAProfile() {
        val files = ConfigFiles(temp.newFolder(), temp.newFolder())
        files.write("__", "other")
        assertNull(files.resolve("中文"))
        assertNull(files.resolve("办公"))
        assertEquals("other", files.read("__"))
    }

    @Test fun staleDraftKeepsTileKeyButExplicitRotationWins() {
        val local = temp.newFolder()
        val backup = temp.newFolder()
        val files = ConfigFiles(local, backup)
        val draft = ConfigState(networkName = "edited")
        files.write("office", JSONObject().put("vpnPortalPrivateKey", "tile").toString())
        for (key in listOf("", "invalid", "new")) {
            ConfigRepository.save(files, "office", draft.copy(vpnPortalPrivateKey = key)) {
                it == "tile" || it == "new"
            }
            for (dir in listOf(local, backup)) {
                val saved = JSONObject(File(dir, "office.json").readText())
                assertEquals("edited", saved.getString("networkName"))
                assertEquals(if (key == "new") "new" else "tile", saved.getString("vpnPortalPrivateKey"))
            }
        }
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

    @Test fun saveUpdatesBothCopiesWithoutChangingOtherProfiles() {
        val local = temp.newFolder()
        val backup = temp.newFolder()
        val files = ConfigFiles(local, backup)
        for (dir in listOf(local, backup)) {
            File(dir, "中文 (VPN).json").writeText("old")
            File(dir, "中文__VPN_.json").writeText("other")
        }
        assertNull(files.write("中文 (VPN)", "new"))
        for (dir in listOf(local, backup)) {
            assertEquals("new", File(dir, "中文 (VPN).json").readText())
            assertEquals("other", File(dir, "中文__VPN_.json").readText())
            assertEquals(2, dir.listFiles()!!.size)
        }
    }

    @Test fun unavailableBackupDoesNotLoseLocalSave() {
        val local = temp.newFolder()
        val files = ConfigFiles(local, temp.newFile())
        assertNotNull(files.write("Office VPN", "local"))
        assertEquals("local", files.read("Office VPN"))
    }
}
