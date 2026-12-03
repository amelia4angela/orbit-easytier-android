package com.easytier

import com.easytier.ui.ConfigState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `[flags] enable_udp_fec`（UDP 前向纠错）在配置读写链路上的行为。
 *
 * 这个开关的风险和 ACL 不同：写错不会报错，只会**静默不生效** ——
 * 名字拼错、被激进 P2P 过滤、JSON 往返丢掉，表现都是「打开了但没作用」。
 * 所以这里逐条锁定：
 *
 * 1. true 时 TOML 必须出现 `enable_udp_fec = true`
 * 2. false 时不能出现该键（核心默认 false，写 false 是多余的）
 * 3. TOML 往返（build → parse → ConfigState）不能丢
 * 4. JSON 往返（configStateToJson → jsonToConfigState）不能丢
 * 5. 开「激进 P2P」时不能被 P2P_SOFT_KEYS 过滤掉
 */
class TomlUtilsFlagTest {

    private fun cfg(
        enableUdpFec: Boolean = false,
        aggressiveP2p: Boolean = false,
    ) = ConfigState(
        networkName = "nas-net",
        enableUdpFec = enableUdpFec,
        aggressiveP2p = aggressiveP2p,
    )

    @Test
    fun `udpFec true writes enable_udp_fec true into toml`() {
        val toml = TomlUtils.buildToml(cfg(enableUdpFec = true))
        assertTrue(
            "开启时 TOML 应含 enable_udp_fec = true，实际:\n$toml",
            toml.contains("enable_udp_fec = true")
        )
    }

    @Test
    fun `udpFec false omits the key entirely`() {
        val toml = TomlUtils.buildToml(cfg(enableUdpFec = false))
        assertFalse(
            "关闭时不应写 enable_udp_fec（核心默认 false），实际:\n$toml",
            toml.contains("enable_udp_fec")
        )
    }

    @Test
    fun `udpFec survives toml round trip when enabled`() {
        val original = cfg(enableUdpFec = true)
        val toml = TomlUtils.buildToml(original)
        val back = TomlUtils.jsonToConfigState(TomlUtils.parseTomlToJson(toml))
        assertTrue("TOML 往返后 enableUdpFec 丢了:\n$toml", back.enableUdpFec)
    }

    @Test
    fun `udpFec stays false after round trip when disabled`() {
        val toml = TomlUtils.buildToml(cfg(enableUdpFec = false))
        val back = TomlUtils.jsonToConfigState(TomlUtils.parseTomlToJson(toml))
        assertFalse("未开启却被解析成 true:\n$toml", back.enableUdpFec)
    }

    @Test
    fun `udpFec parsed from hand written toml`() {
        // 模拟用户手写 / 从 PC 端核心配置抄来的 TOML
        val toml = """
            instance_name = "default"
            hostname = "phone"
            network_name = "nas-net"
            network_secret = "secret"

            [flags]
            enable_udp_fec = true
            latency_first = true
        """.trimIndent()
        val back = TomlUtils.jsonToConfigState(TomlUtils.parseTomlToJson(toml))
        assertTrue("手写 TOML 里的 enable_udp_fec 没被识别", back.enableUdpFec)
        assertTrue("同时应保留 latency_first", back.latencyFirst)
    }

    @Test
    fun `udpFec json round trip`() {
        val original = cfg(enableUdpFec = true)
        val json = TomlUtils.configStateToJson(original)
        val back = TomlUtils.jsonToConfigState(json)
        assertTrue("JSON 往返后 enableUdpFec 丢了", back.enableUdpFec)
        assertEquals(original.enableUdpFec, back.enableUdpFec)
    }

    @Test
    fun `udpFec not filtered out by aggressive p2p`() {
        // P2P_SOFT_KEYS 只含 lazy_p2p / disable_*_hole_punching，
        // enable_udp_fec 必须在激进 P2P 开启时照常写出。
        val toml = TomlUtils.buildToml(cfg(enableUdpFec = true, aggressiveP2p = true))
        assertTrue("激进 P2P 把 enable_udp_fec 过滤掉了:\n$toml", toml.contains("enable_udp_fec = true"))
        assertTrue("激进 P2P 应同时写 need_p2p", toml.contains("need_p2p = true"))
    }
}
