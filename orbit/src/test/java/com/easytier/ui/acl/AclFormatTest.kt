package com.easytier.ui.acl

import com.easytier.ui.AclAction
import com.easytier.ui.AclChain
import com.easytier.ui.AclChainType
import com.easytier.ui.AclProtocol
import com.easytier.ui.AclRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ACL 校验逻辑。
 *
 * 这些断言的意义：ACL 配错**不会报错**，只会静默不匹配。端口写成 "80-abc"、
 * 引用了不存在的组，核心照常运行，流量照常通过 —— 用户以为规则生效了。
 * 所以保存前的校验是唯一防线，必须锁住。
 */
class AclFormatTest {

    private fun rule(
        name: String = "r1",
        ports: List<String> = emptyList(),
        sourceIps: List<String> = emptyList(),
        destinationIps: List<String> = emptyList(),
        sourcePorts: List<String> = emptyList(),
        priority: Int = 0,
        rateLimit: Int = 0,
        burstLimit: Int = 0,
        sourceGroups: List<String> = emptyList(),
        destinationGroups: List<String> = emptyList(),
        action: Int = AclAction.ALLOW,
    ) = AclRule(
        name = name,
        ports = ports,
        sourceIps = sourceIps,
        destinationIps = destinationIps,
        sourcePorts = sourcePorts,
        priority = priority,
        rateLimit = rateLimit,
        burstLimit = burstLimit,
        sourceGroups = sourceGroups,
        destinationGroups = destinationGroups,
        action = action,
    )

    // ═════════ 通过的情况 ═════════

    @Test
    fun `plain rule passes`() {
        assertNull(validateAclRule(rule(), emptyList(), false))
    }

    @Test
    fun `valid ports pass`() {
        assertNull(validateAclRule(rule(ports = listOf("80", "443", "8000-8100")), emptyList(), false))
        assertNull(validateAclRule(rule(ports = listOf("0", "65535")), emptyList(), false))
        assertNull(validateAclRule(rule(sourcePorts = listOf("1024-65535")), emptyList(), false))
    }

    @Test
    fun `valid ipv4 passes`() {
        assertNull(validateAclRule(rule(sourceIps = listOf("10.0.0.1")), emptyList(), false))
        assertNull(validateAclRule(rule(sourceIps = listOf("10.144.144.0/24")), emptyList(), false))
        assertNull(validateAclRule(rule(destinationIps = listOf("192.168.0.0/16")), emptyList(), false))
        assertNull(validateAclRule(rule(sourceIps = listOf("0.0.0.0/0")), emptyList(), false))
    }

    @Test
    fun `declared groups pass`() {
        val r = rule(sourceGroups = listOf("admin"), destinationGroups = listOf("staff"))
        assertNull(validateAclRule(r, listOf("admin", "staff"), false))
    }

    // ═════════ 端口 ═════════

    @Test
    fun `non numeric port is rejected`() {
        assertNotNull(validateAclRule(rule(ports = listOf("http")), emptyList(), false))
    }

    @Test
    fun `port above 65535 is rejected`() {
        assertNotNull(validateAclRule(rule(ports = listOf("70000")), emptyList(), false))
    }

    @Test
    fun `reversed port range is rejected`() {
        // 8100-8000 这种反写核心不会匹配任何包，必须拦住
        val err = validateAclRule(rule(ports = listOf("8100-8000")), emptyList(), false)
        assertNotNull(err)
        assertTrue(err!!.contains("8100-8000"))
    }

    @Test
    fun `malformed range is rejected`() {
        assertNotNull(validateAclRule(rule(ports = listOf("80-abc")), emptyList(), false))
        assertNotNull(validateAclRule(rule(ports = listOf("80-")), emptyList(), false))
        assertNotNull(validateAclRule(rule(ports = listOf("-80")), emptyList(), false))
    }

    // ═════════ IP ═════════

    @Test
    fun `octet above 255 is rejected`() {
        assertNotNull(validateAclRule(rule(sourceIps = listOf("10.0.0.300")), emptyList(), false))
    }

    @Test
    fun `prefix above 32 is rejected`() {
        assertNotNull(validateAclRule(rule(sourceIps = listOf("10.0.0.0/33")), emptyList(), false))
    }

    @Test
    fun `garbage ip is rejected`() {
        assertNotNull(validateAclRule(rule(sourceIps = listOf("not-an-ip")), emptyList(), false))
        assertNotNull(validateAclRule(rule(destinationIps = listOf("10.0.0")), emptyList(), false))
    }

    // ═════════ 主机位必须为 0（核心会静默丢弃非零主机位的 CIDR）═════════

    @Test
    fun `cidr with non-zero host bits is rejected`() {
        // 核心用 cidr 0.3.2 的 IpCidr::from_str，对非零主机位返回 InvalidHostPart，
        // 而 ACL 编译是 filter_map —— 解析失败被静默丢弃，规则会变成「不限来源」。
        assertNotNull("192.168.1.5/24 会被核心丢弃，必须拦住",
            validateAclRule(rule(sourceIps = listOf("192.168.1.5/24")), emptyList(), false))
        assertNotNull(validateAclRule(rule(sourceIps = listOf("10.0.0.1/8")), emptyList(), false))
        assertNotNull(validateAclRule(rule(destinationIps = listOf("10.1.2.3/16")), emptyList(), false))
    }

    @Test
    fun `network address cidr is accepted`() {
        assertNull(validateAclRule(rule(sourceIps = listOf("192.168.1.0/24")), emptyList(), false))
        assertNull(validateAclRule(rule(sourceIps = listOf("10.0.0.0/8")), emptyList(), false))
        assertNull(validateAclRule(rule(sourceIps = listOf("0.0.0.0/0")), emptyList(), false))
    }

    @Test
    fun `bare ip equals slash 32 and is accepted`() {
        assertNull(validateAclRule(rule(sourceIps = listOf("192.168.1.5")), emptyList(), false))
        assertNull(validateAclRule(rule(sourceIps = listOf("192.168.1.5/32")), emptyList(), false))
    }

    @Test
    fun `ipv6 cidr host bits are checked too`() {
        // fd00::/64 合法；fd00::1/64 主机位非零 → 核心会丢弃
        assertNull(validateAclRule(rule(sourceIps = listOf("fd00::/64")), emptyList(), false))
        assertNull(validateAclRule(rule(sourceIps = listOf("::1/128")), emptyList(), false))
        assertNull(validateAclRule(rule(sourceIps = listOf("fe80::1")), emptyList(), false))
        assertNotNull("fd00::1/64 会被核心丢弃",
            validateAclRule(rule(sourceIps = listOf("fd00::1/64")), emptyList(), false))
        assertNotNull(validateAclRule(rule(sourceIps = listOf("2607:8700::5/48")), emptyList(), false))
    }

    @Test
    fun `ipv6 compression forms are parsed`() {
        assertNull(validateAclRule(rule(sourceIps = listOf("::/0")), emptyList(), false))
        assertNull(validateAclRule(rule(sourceIps = listOf("2607:8700:3400:da5a::/64")), emptyList(), false))
        assertNull(validateAclRule(rule(sourceIps = listOf("2607:8700:3400:da5a::2/128")), emptyList(), false))
        // 多个 :: 非法
        assertNotNull(validateAclRule(rule(sourceIps = listOf("1::2::3")), emptyList(), false))
    }

    // ═════════ 组引用 ═════════

    @Test
    fun `undeclared source group is rejected`() {
        val err = validateAclRule(rule(sourceGroups = listOf("nope")), listOf("admin"), false)
        assertNotNull("未声明的组必须拦住 —— 核心会静默忽略", err)
        assertTrue(err!!.contains("nope"))
    }

    @Test
    fun `undeclared destination group is rejected`() {
        assertNotNull(
            validateAclRule(rule(destinationGroups = listOf("ghost")), listOf("admin"), false)
        )
    }

    @Test
    fun `group reference rejected when no groups declared at all`() {
        assertNotNull(validateAclRule(rule(sourceGroups = listOf("admin")), emptyList(), false))
    }

    // ═════════ 其它字段 ═════════

    @Test
    fun `blank name is rejected`() {
        assertNotNull(validateAclRule(rule(name = ""), emptyList(), false))
        assertNotNull(validateAclRule(rule(name = "   "), emptyList(), false))
    }

    @Test
    fun `priority out of range is rejected`() {
        assertNotNull(validateAclRule(rule(priority = -1), emptyList(), false))
        assertNotNull(validateAclRule(rule(priority = 70000), emptyList(), false))
        assertNull(validateAclRule(rule(priority = 65535), emptyList(), false))
    }

    @Test
    fun `negative rate limit is rejected`() {
        assertNotNull(validateAclRule(rule(rateLimit = -1), emptyList(), false))
        assertNotNull(validateAclRule(rule(burstLimit = -5), emptyList(), false))
    }

    // ═════════ 链 ═════════

    @Test
    fun `valid chain passes`() {
        val c = AclChain(name = "protect", chainType = AclChainType.FORWARD)
        assertNull(validateAclChain(c, false))
    }

    @Test
    fun `chain without name is rejected`() {
        assertNotNull(validateAclChain(AclChain(name = ""), false))
    }

    @Test
    fun `chain with invalid type is rejected`() {
        assertNotNull(validateAclChain(AclChain(name = "c", chainType = 99), false))
    }

    // ═════════ CSV 工具 ═════════

    @Test
    fun `csv splits on ascii comma cjk comma and newline`() {
        assertEquals(listOf("a", "b", "c", "d"), splitCsv("a, b，c\nd"))
    }

    @Test
    fun `csv trims and drops blanks`() {
        assertEquals(listOf("80", "443"), splitCsv("  80 ,, 443 , "))
        assertEquals(emptyList<String>(), splitCsv("   "))
    }

    @Test
    fun `csv joins with comma space`() {
        assertEquals("80, 443", joinCsv(listOf("80", "443")))
        assertEquals("", joinCsv(emptyList()))
    }

    // ═════════ 危险链判定 ═════════

    @Test
    fun `drop without allow rule needs confirmation`() {
        val chain = AclChain(
            name = "c",
            defaultAction = AclAction.DROP,
            rules = listOf(AclRule(name = "r", action = AclAction.DROP)),
        )
        assertTrue(chainNeedsConfirm(chain))

        val safe = chain.copy(rules = listOf(AclRule(name = "r", action = AclAction.ALLOW)))
        assertTrue(!chainNeedsConfirm(safe))
    }

    @Test
    fun `protocol any is the default and passes validation`() {
        assertNull(validateAclRule(rule().copy(protocol = AclProtocol.ANY), emptyList(), false))
    }
}
