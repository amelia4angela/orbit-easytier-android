package com.easytier

import com.easytier.ui.AclAction
import com.easytier.ui.AclChain
import com.easytier.ui.AclChainType
import com.easytier.ui.AclConfig
import com.easytier.ui.AclRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ACL 在配置读写链路里的行为（阶段 2）。
 *
 * 这一层的风险点不是格式，而是**数据丢失**：
 * 用户的旧配置（手写 TOML）如果解析不了，绝不能被一个新的空结构化配置覆盖掉。
 * 所以这里重点测 [TomlUtils.deriveAclToml] 的三态，以及 JSON 往返。
 */
class TomlUtilsAclTest {

    private fun cfg(
        aclToml: String = "",
        aclConfig: AclConfig = AclConfig(),
        aclParseFailed: Boolean = false,
    ) = com.easytier.ui.ConfigState(
        aclToml = aclToml,
        aclConfig = aclConfig,
        aclParseFailed = aclParseFailed,
    )

    private fun sampleAcl() = AclConfig(
        enabled = true,
        chains = listOf(
            AclChain(
                name = "protect",
                chainType = AclChainType.INBOUND,
                defaultAction = AclAction.DROP,
                rules = listOf(
                    AclRule(name = "allow-lan", sourceIps = listOf("10.144.144.0/24"))
                ),
            )
        ),
    )

    // ═════════════════════════════════════════
    //  deriveAclToml 三态
    // ═════════════════════════════════════════

    @Test
    fun `enabled config is serialized`() {
        val out = TomlUtils.deriveAclToml(cfg(aclConfig = sampleAcl()))
        assertTrue(out.contains("[[acl.acl_v1.chains]]"))
        assertTrue(out.contains("""name = "protect""""))
        assertTrue(out.contains("chain_type = 1"))
        assertTrue(out.contains("""source_ips = ["10.144.144.0/24"]"""))
    }

    @Test
    fun `disabled config produces nothing`() {
        val out = TomlUtils.deriveAclToml(cfg(aclConfig = sampleAcl().copy(enabled = false)))
        assertEquals("", out)
    }

    @Test
    fun `parse failure keeps the original text verbatim`() {
        // 关键安全属性：App 看不懂的旧配置必须原样留存，不能被清空
        val raw = "[[acl.acl_v1.chains]]\nname = \"weird\"\nunknown_syntax = ::bad::\n"
        val out = TomlUtils.deriveAclToml(
            cfg(aclToml = raw, aclParseFailed = true, aclConfig = AclConfig())
        )
        assertEquals("原文必须一字不改", raw, out)
    }

    @Test
    fun `parse failure wins over a non-empty structured config`() {
        // 即使结构化那边有内容，parseFailed 优先 —— 否则会覆盖用户原文
        val raw = "[acl.acl_v1.broken]\nx = 1\n"
        val out = TomlUtils.deriveAclToml(
            cfg(aclToml = raw, aclParseFailed = true, aclConfig = sampleAcl())
        )
        assertEquals(raw, out)
    }

    // ═════════════════════════════════════════
    //  JSON 往返
    // ═════════════════════════════════════════

    @Test
    fun `json round trip keeps structured acl`() {
        val original = cfg(aclConfig = sampleAcl())
        val json = TomlUtils.configStateToJson(original)
        val back = TomlUtils.jsonToConfigState(json)

        assertTrue("应启用", back.aclConfig.enabled)
        assertFalse("不该标记解析失败", back.aclParseFailed)
        assertEquals(1, back.aclConfig.chains.size)
        assertEquals("protect", back.aclConfig.chains[0].name)
        assertEquals(AclChainType.INBOUND, back.aclConfig.chains[0].chainType)
        assertEquals(AclAction.DROP, back.aclConfig.chains[0].defaultAction)
        assertEquals(1, back.aclConfig.chains[0].rules.size)
        assertEquals(
            listOf("10.144.144.0/24"),
            back.aclConfig.chains[0].rules[0].sourceIps,
        )
    }

    @Test
    fun `legacy handwritten toml is migrated into structured form`() {
        // 模拟老用户的配置文件：只有 aclToml，没有结构化字段
        val legacy = """
            [[acl.acl_v1.chains]]
            name = "old"
            chain_type = 2
            default_action = 1

            [[acl.acl_v1.chains.rules]]
            name = "r"
            action = 1
            protocol = 1
            ports = ["8080"]
        """.trimIndent()

        val json = org.json.JSONObject().put("networkName", "x").put("aclToml", legacy)
        val back = TomlUtils.jsonToConfigState(json)

        assertFalse("老配置应能解析，不该标失败", back.aclParseFailed)
        assertTrue("解析成功应视为启用", back.aclConfig.enabled)
        assertEquals(1, back.aclConfig.chains.size)
        assertEquals("old", back.aclConfig.chains[0].name)
        assertEquals(AclChainType.OUTBOUND, back.aclConfig.chains[0].chainType)
        assertEquals(1, back.aclConfig.chains[0].rules.size)
        assertEquals(listOf("8080"), back.aclConfig.chains[0].rules[0].ports)
    }

    @Test
    fun `unparseable legacy toml is flagged and preserved`() {
        val broken = "[acl.acl_v1.nonsense]\nweird = true\n"
        val json = org.json.JSONObject().put("networkName", "x").put("aclToml", broken)
        val back = TomlUtils.jsonToConfigState(json)

        assertTrue("坏配置必须被标记", back.aclParseFailed)
        assertEquals("原文必须保留", broken, back.aclToml)
        assertTrue("结构化应为空", back.aclConfig.chains.isEmpty())
        // 再存一次也不能丢
        val json2 = TomlUtils.configStateToJson(back)
        val back2 = TomlUtils.jsonToConfigState(json2)
        assertEquals(broken, back2.aclToml)
        assertTrue(back2.aclParseFailed)
    }
}
