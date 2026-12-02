package com.easytier.ui.acl

import com.easytier.ui.AclAction
import com.easytier.ui.AclChain
import com.easytier.ui.AclChainType
import com.easytier.ui.AclConfig
import com.easytier.ui.AclGroup
import com.easytier.ui.AclGroupDeclare
import com.easytier.ui.AclProtocol
import com.easytier.ui.AclRule
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PatchConfig 的请求体构造。
 *
 * 这里的断言对应核心的真实结构（已核对 pbjson 生成代码）：
 *  - 层级必须是 patch.acl.acl.acl_v1（InstanceConfigPatch.acl → AclPatch.acl → Acl.acl_v1）
 *  - 键名用 snake_case（pbjson 的 deserializer 接受 snake_case，序列化输出才是 camelCase）
 *  - 枚举用整数（visit_i64 / visit_u64 分支接受整数）
 *
 * 写错任意一层，核心会静默忽略或报 InvalidServiceKey，UI 上只看到「应用失败」。
 */
class AclRepositoryTest {

    private fun sampleAcl() = AclConfig(
        enabled = true,
        chains = listOf(
            AclChain(
                name = "protect",
                description = "desc",
                chainType = AclChainType.FORWARD,
                enabled = true,
                defaultAction = AclAction.DROP,
                rules = listOf(
                    AclRule(
                        name = "allow-lan",
                        description = "r-desc",
                        enabled = true,
                        priority = 1000,
                        protocol = AclProtocol.TCP,
                        ports = listOf("80", "8000-8100"),
                        sourceIps = listOf("10.144.144.0/24"),
                        destinationIps = listOf("10.144.144.1/32"),
                        sourcePorts = listOf("1024-65535"),
                        sourceGroups = listOf("staff"),
                        destinationGroups = listOf("admin"),
                        action = AclAction.ALLOW,
                        rateLimit = 100,
                        burstLimit = 20,
                        stateful = true,
                    )
                ),
            )
        ),
        group = AclGroup(
            members = listOf("staff"),
            declares = listOf(AclGroupDeclare("staff", "s3cr3t")),
        ),
    )

    // ═════════ 层级结构 ═════════

    @Test
    fun `payload nests acl under patch acl acl`() {
        val root = JSONObject(AclRepository.buildPatchRequest(sampleAcl(), "myinst"))

        // 核心结构：PatchConfigRequest.patch → InstanceConfigPatch.acl
        //          → AclPatch.acl → Acl.acl_v1
        val patch = root.getJSONObject("patch")
        val aclPatch = patch.getJSONObject("acl")
        val aclMessage = aclPatch.getJSONObject("acl")
        val aclV1 = aclMessage.getJSONObject("acl_v1")

        assertTrue("chains 必须在 acl_v1 下", aclV1.has("chains"))
        assertTrue("group 必须在 acl_v1 下", aclV1.has("group"))
    }

    @Test
    fun `instance selector carries the instance name`() {
        val root = JSONObject(AclRepository.buildPatchRequest(sampleAcl(), "iqoo"))
        val name = root.getJSONObject("instance")
            .getJSONObject("instance_selector")
            .getString("name")
        assertEquals("iqoo", name)
    }

    @Test
    fun `instance name with quotes is escaped not broken`() {
        val weird = """ins"with\quote"""
        val root = JSONObject(AclRepository.buildPatchRequest(sampleAcl(), weird))
        assertEquals(
            weird,
            root.getJSONObject("instance").getJSONObject("instance_selector").getString("name")
        )
    }

    // ═════════ 字段名与枚举 ═════════

    @Test
    fun `chain uses snake_case keys and integer enums`() {
        val root = JSONObject(AclRepository.buildPatchRequest(sampleAcl(), "i"))
        val chain = root.getJSONObject("patch").getJSONObject("acl").getJSONObject("acl")
            .getJSONObject("acl_v1").getJSONArray("chains").getJSONObject(0)

        assertEquals("protect", chain.getString("name"))
        assertEquals("desc", chain.getString("description"))
        assertTrue(chain.getBoolean("enabled"))
        // 整数枚举，不是 "Forward"/"Drop"
        assertEquals(AclChainType.FORWARD, chain.getInt("chain_type"))
        assertEquals(AclAction.DROP, chain.getInt("default_action"))
        assertFalse("不该出现 camelCase 的 chainType", chain.has("chainType"))
    }

    @Test
    fun `rule carries all fifteen fields`() {
        val root = JSONObject(AclRepository.buildPatchRequest(sampleAcl(), "i"))
        val rule = root.getJSONObject("patch").getJSONObject("acl").getJSONObject("acl")
            .getJSONObject("acl_v1").getJSONArray("chains").getJSONObject(0)
            .getJSONArray("rules").getJSONObject(0)

        assertEquals("allow-lan", rule.getString("name"))
        assertEquals("r-desc", rule.getString("description"))
        assertEquals(1000, rule.getInt("priority"))
        assertTrue(rule.getBoolean("enabled"))
        assertEquals(AclProtocol.TCP, rule.getInt("protocol"))
        assertEquals(AclAction.ALLOW, rule.getInt("action"))
        assertEquals(100, rule.getInt("rate_limit"))
        assertEquals(20, rule.getInt("burst_limit"))
        assertTrue(rule.getBoolean("stateful"))

        assertEquals("80", rule.getJSONArray("ports").getString(0))
        assertEquals("8000-8100", rule.getJSONArray("ports").getString(1))
        assertEquals("10.144.144.0/24", rule.getJSONArray("source_ips").getString(0))
        assertEquals("10.144.144.1/32", rule.getJSONArray("destination_ips").getString(0))
        assertEquals("1024-65535", rule.getJSONArray("source_ports").getString(0))
        assertEquals("staff", rule.getJSONArray("source_groups").getString(0))
        assertEquals("admin", rule.getJSONArray("destination_groups").getString(0))
    }

    @Test
    fun `group declares and members are serialized`() {
        val root = JSONObject(AclRepository.buildPatchRequest(sampleAcl(), "i"))
        val group = root.getJSONObject("patch").getJSONObject("acl").getJSONObject("acl")
            .getJSONObject("acl_v1").getJSONObject("group")

        assertEquals("staff", group.getJSONArray("members").getString(0))

        val declare = group.getJSONArray("declares").getJSONObject(0)
        assertEquals("staff", declare.getString("group_name"))
        assertEquals("s3cr3t", declare.getString("group_secret"))
    }

    @Test
    fun `empty config still produces a valid acl_v1 with empty chains`() {
        val root = JSONObject(AclRepository.buildPatchRequest(AclConfig(enabled = true), "i"))
        val aclV1 = root.getJSONObject("patch").getJSONObject("acl").getJSONObject("acl")
            .getJSONObject("acl_v1")
        assertEquals(0, aclV1.getJSONArray("chains").length())
        assertEquals(0, aclV1.getJSONObject("group").getJSONArray("members").length())
        assertEquals(0, aclV1.getJSONObject("group").getJSONArray("declares").length())
    }

    @Test
    fun `multiple chains of same type are all included`() {
        // 后端整份替换，绝不能只发第一条 —— 否则另一条链的规则被静默删掉
        val acl = AclConfig(
            enabled = true,
            chains = listOf(
                AclChain(name = "a", chainType = AclChainType.INBOUND),
                AclChain(name = "b", chainType = AclChainType.INBOUND),
            ),
        )
        val chains = JSONObject(AclRepository.buildPatchRequest(acl, "i"))
            .getJSONObject("patch").getJSONObject("acl").getJSONObject("acl")
            .getJSONObject("acl_v1").getJSONArray("chains")
        assertEquals(2, chains.length())
        assertEquals("a", chains.getJSONObject(0).getString("name"))
        assertEquals("b", chains.getJSONObject(1).getString("name"))
    }

    // ═════════ enabled 语义 ═════════

    @Test
    fun `disabled config serializes to empty chains so core gets cleared`() {
        // apply() 在 enabled=false 时会构造 AclConfig(enabled=true) 的空配置。
        // 这里验证那个空配置确实产出零条链、零个组 —— 即推给核心后规则被清空。
        val emptied = AclConfig(enabled = true)
        val root = JSONObject(AclRepository.buildPatchRequest(emptied, "i"))
        val aclV1 = root.getJSONObject("patch").getJSONObject("acl").getJSONObject("acl")
            .getJSONObject("acl_v1")
        assertEquals("停用后推给核心的必须是空链", 0, aclV1.getJSONArray("chains").length())
        assertEquals(0, aclV1.getJSONObject("group").getJSONArray("declares").length())
        assertEquals(0, aclV1.getJSONObject("group").getJSONArray("members").length())
    }

    // ═════════ GetConfig 请求 ═════════

    @Test
    fun `get config request only carries the selector`() {
        val root = JSONObject(AclRepository.buildGetConfigRequest("myinst"))
        assertEquals(
            "myinst",
            root.getJSONObject("instance").getJSONObject("instance_selector").getString("name")
        )
        assertFalse("GetConfig 不需要 patch", root.has("patch"))
    }
}
