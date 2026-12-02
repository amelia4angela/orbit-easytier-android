package com.easytier.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AclToml 的双向序列化校验。
 *
 * 这些测试的存在理由：ACL 写错不会报错，只会静默不生效。
 * 而 TOML 里的枚举是整数，字段名又必须和核心的 serde 严格对应 ——
 * 靠人眼核对不可靠，必须用 round-trip 断言锁住。
 */
class AclTomlTest {

    // ═════════════════════════════════════════
    //  生成
    // ═════════════════════════════════════════

    @Test
    fun `empty config produces empty output`() {
        assertEquals("", AclToml.toToml(AclConfig()))
        // enabled=true 但没有链，也算没内容
        assertEquals("", AclToml.toToml(AclConfig(enabled = true)))
    }

    @Test
    fun `disabled config produces empty output`() {
        val cfg = AclConfig(
            enabled = false,
            chains = listOf(AclChain(name = "protect")),
        )
        assertEquals("", AclToml.toToml(cfg))
    }

    @Test
    fun `enums are written as integers not strings`() {
        val cfg = AclConfig(
            enabled = true,
            chains = listOf(
                AclChain(
                    name = "protect",
                    chainType = AclChainType.FORWARD,
                    defaultAction = AclAction.DROP,
                    rules = listOf(
                        AclRule(name = "r1", protocol = AclProtocol.ANY, action = AclAction.ALLOW)
                    ),
                )
            ),
        )
        val toml = AclToml.toToml(cfg)

        // 关键：绝不能出现 "forward" / "drop" 这种字符串枚举，核心不认
        assertTrue("chain_type 必须是整数", toml.contains("chain_type = 3"))
        assertTrue("default_action 必须是整数", toml.contains("default_action = 2"))
        assertTrue("protocol 必须是整数", toml.contains("protocol = 5"))
        assertTrue("action 必须是整数", toml.contains("action = 1"))
        assertFalse(toml.contains("\"forward\""))
        assertFalse(toml.contains("\"drop\""))
        assertFalse(toml.contains("\"allow\""))
    }

    @Test
    fun `default values are omitted for brevity`() {
        val cfg = AclConfig(
            enabled = true,
            chains = listOf(
                AclChain(
                    name = "c1",
                    rules = listOf(AclRule(name = "r1", sourceIps = listOf("10.0.0.1/32"))),
                )
            ),
        )
        val toml = AclToml.toToml(cfg)

        // priority=0 / rate_limit=0 / burst_limit=0 / stateful=false 都是零值，不写
        assertFalse("priority 零值不该写出", toml.contains("priority"))
        assertFalse("rate_limit 零值不该写出", toml.contains("rate_limit"))
        assertFalse("burst_limit 零值不该写出", toml.contains("burst_limit"))
        assertFalse("stateful=false 不该写出", toml.contains("stateful"))
        // 但非空数组要写
        assertTrue(toml.contains("""source_ips = ["10.0.0.1/32"]"""))
    }

    @Test
    fun `blank rules and unnamed chains are skipped`() {
        val cfg = AclConfig(
            enabled = true,
            chains = listOf(
                AclChain(name = ""),                                         // 无名链跳过
                AclChain(name = "c1", rules = listOf(AclRule())),            // 空规则跳过
            ),
        )
        val toml = AclToml.toToml(cfg)

        assertEquals("只应剩一条链", 1, Regex("\\[\\[acl\\.acl_v1\\.chains]]").findAll(toml).count())
        assertFalse("空规则不该生成", toml.contains("[[acl.acl_v1.chains.rules]]"))
    }

    @Test
    fun `group is emitted only when non-empty`() {
        val withGroup = AclConfig(
            enabled = true,
            chains = listOf(AclChain(name = "c1", rules = listOf(AclRule(name = "r")))),
            group = AclGroup(
                members = listOf("admin"),
                declares = listOf(AclGroupDeclare("staff", "secret")),
            ),
        )
        val toml = AclToml.toToml(withGroup)
        assertTrue(toml.contains("[acl.acl_v1.group]"))
        assertTrue(toml.contains("""members = ["admin"]"""))
        assertTrue(toml.contains("[[acl.acl_v1.group.declares]]"))
        assertTrue(toml.contains("""group_name = "staff""""))

        // 空组不写
        val noGroup = AclConfig(
            enabled = true,
            chains = listOf(AclChain(name = "c1", rules = listOf(AclRule(name = "r")))),
        )
        assertFalse(AclToml.toToml(noGroup).contains("[acl.acl_v1.group]"))
    }

    @Test
    fun `quotes in values are escaped`() {
        val cfg = AclConfig(
            enabled = true,
            chains = listOf(
                AclChain(name = """has"quote""", rules = listOf(AclRule(name = """back\slash""")))
            ),
        )
        val toml = AclToml.toToml(cfg)
        assertTrue("双引号要转义", toml.contains("""has\"quote"""))
        assertTrue("反斜杠要转义", toml.contains("""back\\slash"""))
    }

    // ═════════════════════════════════════════
    //  解析
    // ═════════════════════════════════════════

    @Test
    fun `parses the official core test fixture`() {
        // 这段直接抄自 easytier-core/src/config/toml.rs 的
        // test_acl_toml_rule_uses_defaults_for_omitted_fields
        val raw = """
            [[acl.acl_v1.chains]]
            name = "subnet_proxy_protect"
            chain_type = 3
            enabled = true
            default_action = 2

            [[acl.acl_v1.chains.rules]]
            name = "allow_my_devices"
            priority = 1000
            action = 1
            source_ips = ["10.172.192.2/32"]
            protocol = 5
            enabled = true
        """.trimIndent()

        val cfg = AclToml.parse(raw)
        assertNotNull("官方格式必须能解析", cfg)
        cfg!!

        assertEquals(1, cfg.chains.size)
        val chain = cfg.chains[0]
        assertEquals("subnet_proxy_protect", chain.name)
        assertEquals(AclChainType.FORWARD, chain.chainType)
        assertEquals(AclAction.DROP, chain.defaultAction)
        assertTrue(chain.enabled)

        assertEquals(1, chain.rules.size)
        val rule = chain.rules[0]
        assertEquals("allow_my_devices", rule.name)
        assertEquals(1000, rule.priority)
        assertEquals(AclAction.ALLOW, rule.action)
        assertEquals(AclProtocol.ANY, rule.protocol)
        assertEquals(listOf("10.172.192.2/32"), rule.sourceIps)
        // 省略的字段取零值
        assertTrue(rule.ports.isEmpty())
        assertEquals(0, rule.rateLimit)
        assertFalse(rule.stateful)
    }

    @Test
    fun `parses group declares and members separately`() {
        val declaresOnly = """
            [acl.acl_v1.group]

            [[acl.acl_v1.group.declares]]
            group_name = "admin"
            group_secret = "admin-pw"
        """.trimIndent()
        val d = AclToml.parse(declaresOnly)!!
        assertEquals(1, d.group.declares.size)
        assertEquals("admin", d.group.declares[0].groupName)
        assertTrue(d.group.members.isEmpty())

        val membersOnly = """
            [acl.acl_v1.group]
            members = ["admin"]
        """.trimIndent()
        val m = AclToml.parse(membersOnly)!!
        assertEquals(listOf("admin"), m.group.members)
        assertTrue(m.group.declares.isEmpty())
    }

    @Test
    fun `returns null for unparseable input so caller keeps the original`() {
        // 这不是 ACL 片段
        assertNull(AclToml.parse("network_name = \"x\"\n"))
        // 提到 acl 但语法坏掉
        assertNull(AclToml.parse("[acl.acl_v1.chains]\nname = broken\n"))
        // 未知段落
        assertNull(AclToml.parse("[acl.acl_v1.weird]\nfoo = 1\n"))
        // 数组里出现裸值（未加引号）——必须落在已知识字段上才能触发校验，
        // 放到链层级的话会被「忽略未知字段」的逻辑吞掉（那是为了前向兼容核心新增字段）
        assertNull(
            AclToml.parse(
                "[[acl.acl_v1.chains]]\nname = \"c\"\n" +
                    "[[acl.acl_v1.chains.rules]]\nports = [1, 2]\n"
            )
        )
    }

    @Test
    fun `unknown keys are ignored for forward compatibility`() {
        // 核心以后给 Rule/Chain 加新字段时，老版本 App 不能因此判定解析失败
        val raw = """
            [[acl.acl_v1.chains]]
            name = "c1"
            some_future_field = 42

            [[acl.acl_v1.chains.rules]]
            name = "r1"
            action = 1
            another_new_field = "x"
        """.trimIndent()

        val cfg = AclToml.parse(raw)
        assertNotNull("未知字段不该导致解析失败", cfg)
        assertEquals(1, cfg!!.chains.size)
        assertEquals("c1", cfg.chains[0].name)
        assertEquals(1, cfg.chains[0].rules.size)
        assertEquals("r1", cfg.chains[0].rules[0].name)
    }

    @Test
    fun `blank input gives empty config not null`() {
        val cfg = AclToml.parse("")
        assertNotNull(cfg)
        assertTrue(cfg!!.chains.isEmpty())
    }

    // ═════════════════════════════════════════
    //  round-trip
    // ═════════════════════════════════════════

    @Test
    fun `group-only config is serialized not dropped`() {
        // 回归测试：只声明组、还没有任何链时，组必须写进 TOML。
        // 早先 hasContent 只判 chains.isNotEmpty()，这种配置会被整段丢弃。
        val cfg = AclConfig(
            enabled = true,
            chains = emptyList(),
            group = AclGroup(
                members = listOf("staff"),
                declares = listOf(AclGroupDeclare("staff", "s3cr3t")),
            ),
        )
        val toml = AclToml.toToml(cfg)
        assertTrue("组必须出现在输出里", toml.contains("[acl.acl_v1.group]"))
        assertTrue(toml.contains("""members = ["staff"]"""))
        assertTrue(toml.contains("""group_name = "staff"""))

        // 而且必须能解析回来，组信息不丢
        val back = AclToml.parse(toml)
        assertNotNull(back)
        assertEquals(1, back!!.group.declares.size)
        assertEquals("staff", back.group.declares[0].groupName)
        assertEquals(listOf("staff"), back.group.members)
    }

    @Test
    fun `disabled config still produces nothing even with groups`() {
        val cfg = AclConfig(
            enabled = false,
            group = AclGroup(declares = listOf(AclGroupDeclare("x", "y"))),
        )
        assertEquals("关闭 ACL 时不该写任何内容", "", AclToml.toToml(cfg))
    }

    @Test
    fun `round trip preserves all fields`() {
        val original = AclConfig(
            enabled = true,
            chains = listOf(
                AclChain(
                    name = "protect",
                    description = "全量字段测试",
                    chainType = AclChainType.FORWARD,
                    defaultAction = AclAction.DROP,
                    enabled = true,
                    rules = listOf(
                        AclRule(
                            name = "full",
                            description = "所有字段都填",
                            enabled = true,
                            priority = 65535,
                            protocol = AclProtocol.TCP,
                            ports = listOf("80", "443", "8000-8100"),
                            sourceIps = listOf("10.0.0.0/24", "192.168.1.5/32"),
                            destinationIps = listOf("10.144.144.1/32"),
                            sourcePorts = listOf("1024-65535"),
                            sourceGroups = listOf("staff"),
                            destinationGroups = listOf("admin"),
                            action = AclAction.DROP,
                            rateLimit = 1000,
                            burstLimit = 200,
                            stateful = true,
                        )
                    ),
                )
            ),
            group = AclGroup(
                members = listOf("admin", "staff"),
                declares = listOf(AclGroupDeclare("staff", "s3cr3t")),
            ),
        )

        val toml = AclToml.toToml(original)
        val parsed = AclToml.parse(toml)
        assertNotNull("自己生成的 TOML 必须能解析回来", parsed)
        parsed!!

        assertEquals("链数量", original.chains.size, parsed.chains.size)
        val a = original.chains[0]
        val b = parsed.chains[0]
        assertEquals("链名", a.name, b.name)
        assertEquals("链描述", a.description, b.description)
        assertEquals("链类型", a.chainType, b.chainType)
        assertEquals("默认动作", a.defaultAction, b.defaultAction)
        assertEquals("链启用", a.enabled, b.enabled)

        assertEquals("规则数量", 1, b.rules.size)
        val ra = a.rules[0]
        val rb = b.rules[0]
        assertEquals("规则名", ra.name, rb.name)
        assertEquals("规则描述", ra.description, rb.description)
        assertEquals("优先级", ra.priority, rb.priority)
        assertEquals("协议", ra.protocol, rb.protocol)
        assertEquals("动作", ra.action, rb.action)
        assertEquals("端口", ra.ports, rb.ports)
        assertEquals("源IP", ra.sourceIps, rb.sourceIps)
        assertEquals("目标IP", ra.destinationIps, rb.destinationIps)
        assertEquals("源端口", ra.sourcePorts, rb.sourcePorts)
        assertEquals("源组", ra.sourceGroups, rb.sourceGroups)
        assertEquals("目标组", ra.destinationGroups, rb.destinationGroups)
        assertEquals("限速", ra.rateLimit, rb.rateLimit)
        assertEquals("突发", ra.burstLimit, rb.burstLimit)
        assertEquals("状态跟踪", ra.stateful, rb.stateful)

        assertEquals("组成员", original.group.members, parsed.group.members)
        assertEquals("组声明", original.group.declares, parsed.group.declares)
    }

    @Test
    fun `round trip is stable on second pass`() {
        // 第一次转换后应该收敛，第二次产物完全一致（避免每次保存都变）
        val cfg = AclConfig(
            enabled = true,
            chains = listOf(
                AclChain(
                    name = "c",
                    defaultAction = AclAction.ALLOW,
                    rules = listOf(AclRule(name = "r", action = AclAction.ALLOW)),
                )
            ),
        )
        val once = AclToml.toToml(cfg)
        val twice = AclToml.toToml(AclToml.parse(once)!!)
        assertEquals("二次序列化必须一致", once, twice)
    }

    // ═════════════════════════════════════════
    //  安全判定
    // ═════════════════════════════════════════

    @Test
    fun `dangerous chain is detected when drop without allow rule`() {
        val dangerous = AclChain(
            name = "lockout",
            defaultAction = AclAction.DROP,
            rules = listOf(AclRule(name = "r", action = AclAction.DROP)),
        )
        assertTrue("默认拒绝且无放行规则 = 危险", dangerous.isDangerous)

        val safe = AclChain(
            name = "ok",
            defaultAction = AclAction.DROP,
            rules = listOf(AclRule(name = "r", action = AclAction.ALLOW)),
        )
        assertFalse("有放行规则就不算危险", safe.isDangerous)

        val defaultAllow = AclChain(name = "fine", defaultAction = AclAction.ALLOW)
        assertFalse("默认允许不危险", defaultAllow.isDangerous)

        val cfg = AclConfig(enabled = true, chains = listOf(dangerous, safe))
        assertEquals(listOf("lockout"), cfg.dangerousChains)
    }

    @Test
    fun `disabled allow rule does not count as protection`() {
        val chain = AclChain(
            name = "c",
            defaultAction = AclAction.DROP,
            rules = listOf(AclRule(name = "r", action = AclAction.ALLOW, enabled = false)),
        )
        assertTrue("被禁用的放行规则不能算数", chain.isDangerous)
    }
}
