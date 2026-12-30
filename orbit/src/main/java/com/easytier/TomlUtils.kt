package com.easytier

import com.easytier.ui.AclConfig
import com.easytier.ui.AclToml
import com.easytier.ui.ConfigState
import com.easytier.ui.PeerNode
import org.json.JSONObject

/**
 * Shared utility for ConfigState ↔ JSON ↔ TOML conversion.
 *
 * Single source of truth — both [MainActivity] and [ConfigEditActivity]
 * delegate to these functions so adding a field to [ConfigState] only
 * needs updates here (plus the Compose form itself).
 */
object TomlUtils {

    // ═══════════════════════════════════════════════
    //  ConfigState ↔ JSON
    // ═══════════════════════════════════════════════

    /** Serialize [ConfigState] to JSONObject (for file persistence). */
    fun configStateToJson(s: ConfigState): JSONObject = JSONObject().also { j ->
        j.put("networkName", s.networkName)
        j.put("secret", s.secret)
        j.put("server", s.server)
        j.put("port", s.port)
        j.put("ip", s.ipAddress)
        j.put("prefix", s.ipPrefix)
        j.put("instanceName", s.instanceName)
        j.put("hostname", s.hostname)
        j.put("dhcp", s.dhcp)
        j.put("disableIpv6", s.disableIpv6)
        j.put("noTun", s.noTun)
        j.put("bindDevice", s.bindDevice)
        j.put("disableP2p", s.disableP2p)
        j.put("p2pOnly", s.p2pOnly)
        j.put("lazyP2p", s.lazyP2p)
        j.put("aggressiveP2p", s.aggressiveP2p)
        j.put("disableTcpHp", s.disableTcpHp)
        j.put("disableUdpHp", s.disableUdpHp)
        j.put("disableSymHp", s.disableSymHp)
        j.put("enableKcpProxy", s.enableKcpProxy)
        j.put("disableKcpInput", s.disableKcpInput)
        j.put("enableQuicProxy", s.enableQuicProxy)
        j.put("disableQuicInput", s.disableQuicInput)
        j.put("proxyForwardBySystem", s.proxyForwardBySystem)
        j.put("relayAllRpc", s.relayAllRpc)
        j.put("exitNode", s.exitNode)
        j.put("latencyFirst", s.latencyFirst)
        j.put("multiThread", s.multiThread)
        j.put("enableUdpFec", s.enableUdpFec)
        j.put("useSmoltcp", s.useSmoltcp)
        j.put("mtu", s.mtu)
        j.put("disableEncrypt", s.disableEncrypt)
        j.put("privateMode", s.privateMode)
        j.put("acceptDns", s.acceptDns)
        j.put("disableRelayData", s.disableRelayData)
        j.put("ipv6PublicAddrAuto", s.ipv6PublicAddrAuto)
        j.put("udpBroadcastRelay", s.udpBroadcastRelay)
        j.put("disableUpnp", s.disableUpnp)
        j.put("socks5", s.socks5)
        j.put("portForward", s.portForward)
        j.put("portForwards", org.json.JSONArray(s.portForwards))
        j.put("encryptAlgo", s.encryptAlgo)
        j.put("compression", s.compression)
        j.put("proxyNetworks", s.proxyNetworks)
        j.put("exitNodes", s.exitNodes)
        j.put("listeners", s.listeners)
        j.put("routes", s.routes)
        j.put("vpnPortalEnabled", s.vpnPortalEnabled)
        j.put("vpnPortalListen", s.vpnPortalListen)
        j.put("vpnPortalPrivateKey", s.vpnPortalPrivateKey)
        j.put("vpnPortalClients", s.vpnPortalClients)
        j.put("vpnPortalClientList", org.json.JSONArray(s.vpnPortalClientList))
        // ACL：结构化配置是唯一真源，这里输出序列化结果。
        // aclParseFailed 时保留原文 —— 不能因为 App 解析不了就丢掉用户的规则。
        j.put("aclToml", deriveAclToml(s))
        j.put("dnsServer", s.dnsServer)
        j.put("dnsEnabled", s.dnsEnabled)
        j.put("extraServers", org.json.JSONArray(s.extraServers))
        val arr = org.json.JSONArray()
        for (n in s.nodes) {
            val o = org.json.JSONObject()
            o.put("protocol", n.protocol); o.put("address", n.address); o.put("port", n.port)
            arr.put(o)
        }
        j.put("nodes", arr)
        j.put("powerSaving", s.powerSaving)
        j.put("memoryLimit", s.memoryLimit)
    }

    /**
     * Parse a peer URI ("tcp://host:port", v6 host may be bracketed) into a [PeerNode].
     * Returns null when the URI is malformed (no protocol / no host / no port).
     */
    fun parsePeerUri(uri: String): PeerNode? {
        val s = uri.trim()
        val sep = s.indexOf("://")
        if (sep <= 0) return null
        val protocol = s.substring(0, sep).lowercase()
        val rest = s.substring(sep + 3)
        if (rest.isEmpty()) return null
        return if (rest.startsWith("[")) {
            val close = rest.indexOf(']')
            if (close <= 1) null
            else {
                val host = rest.substring(0, close + 1)      // keep brackets
                val after = rest.substring(close + 1)
                val port = if (after.startsWith(":")) after.substring(1) else ""
                if (port.isEmpty()) null else PeerNode(protocol, host, port)
            }
        } else {
            val colon = rest.lastIndexOf(':')
            if (colon <= 0 || colon == rest.length - 1) null
            else PeerNode(protocol, rest.substring(0, colon), rest.substring(colon + 1))
        }
    }

    /** Deserialize JSONObject → [ConfigState] (from file load). */
    fun jsonToConfigState(j: JSONObject): ConfigState {
        val legacyExtra = j.optJSONArray("extraServers")?.let { arr ->
            (0 until arr.length()).map { arr.getString(it) }
        } ?: emptyList()

        // ── 本地 IP 兜底（关键）──
        // 分享出来的配置经常是 `"ip":""` + `"dhcp":false`。这种组合下 EasyTier 核心拿不到
        // virtual_ipv4（日志里是 null），TUN 就永远没有地址可配 → 界面卡在「正在启动」。
        // 这里统一处理：没写 IP 就直接开 DHCP，让核心自己分配。
        // 注意：这条兜底必须和 parseLenient() 里那条保持一致，否则「导入」和「加载配置」
        // 两条路径的行为会不一样（之前就是只有导入那侧有兜底）。
        val rawIp = j.optString("ip").trim()
        // 旧数据可能把掩码写在 ip 里（"10.0.0.2/24"）。UI 现在拆成 IP + 前缀两栏，
        // 这里必须把尾巴剥掉，否则 buildToml 会再拼一次 → "10.0.0.2/24/24"。
        val rawIpOnly = rawIp.substringBefore('/').trim()
        val rawIpPrefix = rawIp.substringAfter('/', "").trim()
        val effIp = if (isIpv6Only(rawIpOnly)) "" else rawIpOnly
        val effDhcp = if (effIp.isEmpty()) true else j.optBoolean("dhcp")

        // Structured nodes (new format)
        val parsed = mutableListOf<PeerNode>()
        j.optJSONArray("nodes")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val address = o.optString("address").trim()
                if (address.isEmpty()) continue
                parsed.add(
                    PeerNode(
                        protocol = o.optString("protocol").ifEmpty { "tcp" },
                        address = address,
                        port = o.optString("port").trim()
                    )
                )
            }
        }

        // Migration: no nodes yet → derive from legacy server/port + extraServers.
        // Also re-derive when the legacy fields were edited elsewhere (the XML
        // config editor writes server/port but knows nothing about `nodes`),
        // otherwise stale nodes would silently win over the user's edit.
        val legacyServer = j.optString("server").trim()
        val legacyPort = j.optString("port").trim()
        val nodesStale = parsed.isNotEmpty() && legacyServer.isNotEmpty() &&
                (parsed.first().address != legacyServer || parsed.first().port != legacyPort)

        val nodes: List<PeerNode> = if (parsed.isNotEmpty() && !nodesStale) {
            parsed
        } else {
            val migrated = mutableListOf<PeerNode>()
            if (legacyServer.isNotEmpty()) {
                migrated.add(PeerNode("tcp", legacyServer, legacyPort))
            }
            for (extra in legacyExtra) {
                parsePeerUri(extra)?.let { migrated.add(it) }
            }
            migrated
        }

        // 老配置迁移：aclToml 是用户手写的 TOML，尝试解析成结构化模型。
        // 注意 parse() 对空输入返回空配置、对坏输入返回 null，两者要区分开。
        val rawAclToml = j.optString("aclToml")
        val parsedAcl = if (rawAclToml.isBlank()) null else AclToml.parse(rawAclToml)

        return ConfigState(
            networkName = j.optString("networkName"),
            secret = j.optString("secret"),
            server = j.optString("server"),
            port = j.optString("port"),
            ipAddress = effIp,
            ipPrefix = rawIpPrefix.ifEmpty { j.optString("prefix").ifEmpty { "24" } },
            instanceName = j.optString("instanceName"),
            hostname = j.optString("hostname"),
            dhcp = effDhcp,
            disableIpv6 = j.optBoolean("disableIpv6"),
            noTun = j.optBoolean("noTun"),
            // 兼容三种历史形态：布尔（新）/ "auto"（旧开）/ ""（旧"关"，但当年实际没生效
            // —— 因为输出侧不写 false，核心仍是默认 true，所以这里也归 true）
            bindDevice = when (val bv = j.opt("bindDevice")) {
                is Boolean -> bv
                is String -> true
                else -> true
            },
            disableP2p = j.optBoolean("disableP2p"),
            p2pOnly = j.optBoolean("p2pOnly"),
            lazyP2p = j.optBoolean("lazyP2p"),
            // 旧配置：只有 needP2p（激进开关上线前导出的）时沿用它；两者都没有则默认激进。
            // 字段已合并，needP2p 只在读旧 JSON 时兼容，不再写出。
            aggressiveP2p = if (j.has("aggressiveP2p")) j.optBoolean("aggressiveP2p", true)
                            else j.optBoolean("needP2p", true),
            disableTcpHp = j.optBoolean("disableTcpHp"),
            disableUdpHp = j.optBoolean("disableUdpHp"),
            disableSymHp = j.optBoolean("disableSymHp"),
            enableKcpProxy = j.optBoolean("enableKcpProxy"),
            disableKcpInput = j.optBoolean("disableKcpInput"),
            enableQuicProxy = j.optBoolean("enableQuicProxy"),
            disableQuicInput = j.optBoolean("disableQuicInput"),
            proxyForwardBySystem = j.optBoolean("proxyForwardBySystem"),
            relayAllRpc = j.optBoolean("relayAllRpc"),
            // 旧配置只有 powerSaving 写 disable_upnp，没有独立字段 → 用省电值兜底
            udpBroadcastRelay = j.optBoolean("udpBroadcastRelay"),
            disableUpnp = if (j.has("disableUpnp")) j.optBoolean("disableUpnp")
                          else j.optBoolean("powerSaving"),
            exitNode = j.optBoolean("exitNode"),
            latencyFirst = j.optBoolean("latencyFirst"),
            multiThread = j.optBoolean("multiThread"),
            enableUdpFec = j.optBoolean("enableUdpFec"),
            useSmoltcp = j.optBoolean("useSmoltcp"),
            mtu = j.optString("mtu"),
            disableEncrypt = j.optBoolean("disableEncrypt"),
            privateMode = j.optBoolean("privateMode"),
            acceptDns = j.optBoolean("acceptDns"),
            disableRelayData = j.optBoolean("disableRelayData"),
            ipv6PublicAddrAuto = j.optBoolean("ipv6PublicAddrAuto"),
            socks5 = j.optString("socks5"),
            portForward = j.optString("portForward"),
            portForwards = run {
                val arr = j.optJSONArray("portForwards")
                if (arr != null && arr.length() > 0) {
                    (0 until arr.length()).mapNotNull { arr.optString(it).ifBlank { null } }
                } else {
                    // 旧配置只有单条字符串 → 迁移成一条
                    j.optString("portForward").ifBlank { null }?.let { listOf(it) } ?: emptyList()
                }
            },
            encryptAlgo = j.optString("encryptAlgo"),
            compression = j.optString("compression"),
            proxyNetworks = j.optString("proxyNetworks"),
            exitNodes = j.optString("exitNodes"),
            listeners = j.optString("listeners"),
            routes = j.optString("routes"),
            vpnPortalEnabled = j.optBoolean("vpnPortalEnabled", false),
            vpnPortalListen = j.optString("vpnPortalListen").ifEmpty { "0.0.0.0:11013" },
            vpnPortalPrivateKey = j.optString("vpnPortalPrivateKey"),
            vpnPortalClients = j.optString("vpnPortalClients"),
            vpnPortalClientList = j.optJSONArray("vpnPortalClientList")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it)?.takeIf { v -> v.isNotBlank() } }
            }?.takeIf { it.isNotEmpty() }
                // 老配置迁移：把多行文本拆成列表
                ?: j.optString("vpnPortalClients")
                    .split("\n").map { it.trim() }.filter { it.isNotEmpty() },
            // ACL：老配置（用户手写的 TOML）走解析迁移；解析不了就标记失败、保留原文
            aclToml = rawAclToml,
            aclConfig = parsedAcl ?: AclConfig(),
            aclParseFailed = rawAclToml.isNotBlank() && parsedAcl == null,
            dnsServer = j.optString("dnsServer"),
            dnsEnabled = j.optBoolean("dnsEnabled", false),
            extraServers = legacyExtra,
            nodes = nodes,
            powerSaving = j.optBoolean("powerSaving", false),
            memoryLimit = j.optString("memoryLimit").ifEmpty { "standard" }
        )
    }

    // ═══════════════════════════════════════════════
    //  ConfigState → TOML (export + daemon start)
    // ═══════════════════════════════════════════════

    /** Escape a string value for TOML double-quoted string. */
    /**
     * TOML basic string 转义。
     *
     * 旧实现只转义 `\` 和 `"`，而 TOML 的 basic string **不允许裸控制字符**：
     * 从 JSON 导入的 secret / 网络名里带 `\n`、`\r`、`\t`、`0x00-0x1F` 就会生成非法 TOML，
     * 核心解析失败 → 实例起不来（症状只是「连不上」）。
     */
    private fun escapeToml(s: String): String {
        val sb = StringBuilder(s.length + 8)
        for (ch in s) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                // TOML 1.0：basic string 里除 tab 外的控制字符 **以及 U+007F(DEL)** 都必须转义。
                // 旧条件只覆盖 0x00-0x1F，实测 DEL 原样输出会让 tomlj / 核心报
                // `Unexpected '\u007f', expected " or a character`。
                else -> if (ch < ' ' || ch == '\u007F') {
                    sb.append(String.format(java.util.Locale.ROOT, "\\u%04X", ch.code))
                } else sb.append(ch)
            }
        }
        return sb.toString()
    }

    /**
     * 是否 IP 字面量（IPv4 点分 / 含冒号的 IPv6）。**不做 DNS 解析**：
     * `InetAddress.parseNumericAddress` 是隐藏 API 不可用，`getByName` 对纯字面量不会查 DNS。
     */
    private fun isIpLiteral(raw: String): Boolean {
        val t = raw.trim()
        if (isIpv4(t)) return true
        if (!t.contains(':')) return false
        return runCatching { java.net.InetAddress.getByName(t) }.isSuccess
    }

    /**
     * 合法 IPv4 点分十进制（四段 0–255）。
     *
     * 只认 ASCII 数字：`Char.isDigit()` 是 Unicode 语义，全角「１.2.3.4」也能过。
     * **拒绝前导零**：Rust 的 `Ipv4Addr::from_str` 不接受 `010.0.0.1`，原样写进
     * `exit_nodes` 会让核心报 `invalid IP address syntax`、整份配置解析失败。
     */
    private fun isIpv4(s: String): Boolean {
        val parts = s.trim().split('.')
        if (parts.size != 4) return false
        return parts.all { p ->
            p.isNotEmpty() && p.length <= 3 &&
                p.all { it in '0'..'9' } &&
                !(p.length > 1 && p[0] == '0') &&
                p.toInt() in 0..255
        }
    }

    /** 把合法 IPv4 重新格式化成规范十进制（去掉前导零等非规范写法）。 */
    private fun normalizeIpv4(s: String): String =
        s.trim().split('.').joinToString(".") { it.toIntOrNull()?.toString() ?: it }

    /**
     * IPv4 CIDR 规范化。
     *
     * 核心用 `cidr::Ipv4Cidr` 解析 routes / [[proxy_network]]，**主机位非零会直接报错**
     * （"host part of address was not zero"），整份配置随之解析失败、实例根本起不来。
     * 用户把网关地址当网段填（192.168.1.5/24）是极常见的输入，这里归一化成 192.168.1.0/24；
     * 无法解析的返回 null，由调用方跳过并记日志，绝不把垃圾写进配置。
     */
    private fun sanitizeCidr(raw: String): String? {
        val t = raw.trim()
        val addr = t.substringBefore('/').trim()
        if (!isIpv4(addr)) return null
        val lenRaw = t.substringAfter('/', "").trim()
        if (lenRaw.isEmpty() || lenRaw.length > 2 || !lenRaw.all { it in '0'..'9' }) return null
        val len = lenRaw.toInt()
        if (len !in 0..32) return null
        val n = addr.split('.').fold(0L) { acc, p -> (acc shl 8) or p.toLong() }
        val mask = if (len == 0) 0L else (0xFFFFFFFFL shl (32 - len)) and 0xFFFFFFFFL
        val net = n and mask
        val out = (3 downTo 0).joinToString(".") { (((net shr (it * 8)) and 0xFF)).toString() }
        return "$out/$len"
    }

    /** Bracket a bare IPv6 host; already-bracketed (or IPv4/hostname) values pass through. */
    private fun formatHost(addr: String): String =
        if (addr.contains(':') && !addr.startsWith("[")) "[$addr]" else addr

    /**
     * 1:1 布尔开关：ConfigState 字段 ↔ EasyTier `[flags]` 键。
     *
     * EasyTier 2.7.2 从 easytier-proto/proto/common.proto 的 Flags 生成 FlagsPatch。
     * easytier-core/src/config/toml.rs 的 Config.flags 只读取 [flags] 段。
     * 默认开启的选项需要在关闭时显式写 false，见 buildFlags。
     */
    private class BoolFlag(
        val key: String,
        val name: String,
        val read: (ConfigState) -> Boolean,
        val write: (ConfigState, Boolean) -> ConfigState
    )

    private val BOOL_FLAGS: List<BoolFlag> = listOf(
        BoolFlag("no_tun", "noTun", read = { it.noTun }, write = { c, b -> c.copy(noTun = b) }),
        BoolFlag("disable_p2p", "disableP2p", read = { it.disableP2p }, write = { c, b -> c.copy(disableP2p = b) }),
        BoolFlag("p2p_only", "p2pOnly", read = { it.p2pOnly }, write = { c, b -> c.copy(p2pOnly = b) }),
        BoolFlag("lazy_p2p", "lazyP2p", read = { it.lazyP2p }, write = { c, b -> c.copy(lazyP2p = b) }),
        BoolFlag("disable_tcp_hole_punching", "disableTcpHp", read = { it.disableTcpHp }, write = { c, b -> c.copy(disableTcpHp = b) }),
        BoolFlag("disable_udp_hole_punching", "disableUdpHp", read = { it.disableUdpHp }, write = { c, b -> c.copy(disableUdpHp = b) }),
        BoolFlag("disable_sym_hole_punching", "disableSymHp", read = { it.disableSymHp }, write = { c, b -> c.copy(disableSymHp = b) }),
        BoolFlag("enable_kcp_proxy", "enableKcpProxy", read = { it.enableKcpProxy }, write = { c, b -> c.copy(enableKcpProxy = b) }),
        BoolFlag("disable_kcp_input", "disableKcpInput", read = { it.disableKcpInput }, write = { c, b -> c.copy(disableKcpInput = b) }),
        BoolFlag("enable_quic_proxy", "enableQuicProxy", read = { it.enableQuicProxy }, write = { c, b -> c.copy(enableQuicProxy = b) }),
        BoolFlag("disable_quic_input", "disableQuicInput", read = { it.disableQuicInput }, write = { c, b -> c.copy(disableQuicInput = b) }),
        BoolFlag("proxy_forward_by_system", "proxyForwardBySystem", read = { it.proxyForwardBySystem }, write = { c, b -> c.copy(proxyForwardBySystem = b) }),
        BoolFlag("relay_all_peer_rpc", "relayAllRpc", read = { it.relayAllRpc }, write = { c, b -> c.copy(relayAllRpc = b) }),
        BoolFlag("enable_exit_node", "exitNode", read = { it.exitNode }, write = { c, b -> c.copy(exitNode = b) }),
        BoolFlag("latency_first", "latencyFirst", read = { it.latencyFirst }, write = { c, b -> c.copy(latencyFirst = b) }),
        // 核心默认 multi_thread = true，关闭时由 buildFlags 显式写 false
        BoolFlag("multi_thread", "multiThread", read = { it.multiThread }, write = { c, b -> c.copy(multiThread = b) }),
        // UDP 前向纠错：一端开启即双向生效，丢包链路上明显降低有效丢包
        BoolFlag("enable_udp_fec", "enableUdpFec", read = { it.enableUdpFec }, write = { c, b -> c.copy(enableUdpFec = b) }),
        BoolFlag("use_smoltcp", "useSmoltcp", read = { it.useSmoltcp }, write = { c, b -> c.copy(useSmoltcp = b) }),
        BoolFlag("private_mode", "privateMode", read = { it.privateMode }, write = { c, b -> c.copy(privateMode = b) }),
        BoolFlag("accept_dns", "acceptDns", read = { it.acceptDns }, write = { c, b -> c.copy(acceptDns = b) }),
        BoolFlag("disable_relay_data", "disableRelayData", read = { it.disableRelayData }, write = { c, b -> c.copy(disableRelayData = b) }),
        BoolFlag(
            "enable_udp_broadcast_relay", "udpBroadcastRelay",
            read = { it.udpBroadcastRelay }, write = { c, b -> c.copy(udpBroadcastRelay = b) }
        )
    )

    /** ConfigState / JSON 字段名 → 开关定义（导入时用）。 */
    private val BOOL_FLAG_BY_NAME: Map<String, BoolFlag> = BOOL_FLAGS.associateBy { it.name }

    /** 激进 P2P 打开时要压掉的「软」P2P 开关（不输出，交给核心默认）。 */
    private val P2P_SOFT_KEYS = setOf(
        "lazy_p2p", "disable_tcp_hole_punching", "disable_udp_hole_punching", "disable_sym_hole_punching"
    )

    /** `a, b ,c` → `[a, b, c]`（丢掉空项）。 */
    /**
     * 数组型输入的统一拆分：逗号或换行都算分隔符。
     *
     * 只按逗号分的话，用户从别处粘贴多行列表会整段当一个值 —— 直接写进 TOML 会让核心
     * 解析失败。换行在这里等价于逗号，多行粘贴和单行逗号写法都能用。
     */
    private fun splitList(v: String): List<String> =
        v.split(",", "\n", "\r\n").map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * TOML 值的宽容清洗：导入别人的配置时，值经常夹带引号、行内注释、多余空格。
     * - 行内注释只在「空白 + #」时才算（`secret = "a#b"` 里的 # 不会被砍）
     * - 双引号 / 单引号统一剥离
     */
    private fun cleanTomlValue(raw: String): String {
        var v = raw.trim()
        val hashIdx = v.indexOf('#')
        if (hashIdx > 0 && v[hashIdx - 1].isWhitespace()) v = v.substring(0, hashIdx).trim()
        v = v.removeSurrounding("\"").removeSurrounding("'").trim()
        return v
    }

    /** 纯 IPv6（含冒号且不含点）—— `ipv6 = "fd00::5/64"` 不该被当成 ipv4 填进 IP 栏。 */
    private fun isIpv6Only(addr: String): Boolean =
        addr.contains(':') && !addr.contains('.')

    /** 官方顶层 `socks5_proxy` 是 URL；UI 里填的是端口（如 1080）。 */
    private fun socks5ProxyUrl(v: String): String? {
        val t = v.trim()
        if (t.isEmpty()) return null
        if (t.contains("://")) return t
        // ① UI 只填端口（最常见）
        t.toIntOrNull()?.let { p ->
            if (p in 1..65535) return "socks5://0.0.0.0:$p"
            AppLogger.w("TomlUtils", "忽略非法 SOCKS5 端口(\"$v\")：$p 不在 1..65535")
            return null
        }
        // ② 用户直接粘 host:port —— 旧实现把所有数字拼成端口（192.168.1.5:1080 → 12341080），
        //    越界后整条被丢掉，用户静默失去代理。
        val host = t.substringBeforeLast(':', "")
        val port = t.substringAfterLast(':', "").toIntOrNull()
        if (host.isNotBlank() && port != null && port in 1..65535) {
            return "socks5://$host:$port"
        }
        AppLogger.w("TomlUtils", "忽略非法 SOCKS5 配置(\"$v\")：既不是端口也不是 host:port")
        return null
    }

    /** 反向：`socks5://0.0.0.0:1080` → `1080`（UI 只编辑端口）。 */
    private fun socks5PortValue(v: String): String {
        val t = v.trim()
        if (!t.contains("://")) return t
        return t.substringAfterLast(':').filter { it.isDigit() }
    }

    /**
     * UI 里是 CLI 写法 `proto://bind/dst`（例：`udp://0.0.0.0:12345/10.126.126.1:23456`），
     * 官方 toml 是 `[[port_forward]] bind_addr / dst_addr / proto` 三个字段。
     */
    private fun parsePortForward(v: String): Triple<String, String, String>? {
        val t = v.trim()
        val sep = t.indexOf("://")
        if (sep <= 0) return null
        val proto = t.substring(0, sep).lowercase()
        if (proto != "tcp" && proto != "udp") return null
        val rest = t.substring(sep + 3)
        val slash = rest.lastIndexOf('/')
        if (slash <= 0 || slash == rest.length - 1) return null
        val bind = rest.substring(0, slash).trim()
        val dst = rest.substring(slash + 1).trim()
        if (bind.isEmpty() || dst.isEmpty()) return null
        return Triple(proto, bind, dst)
    }

    /**
     * 压缩算法 → 官方 `[flags] data_compress_algo` 的枚举值。
     *
     * ## 枚举定义（`easytier-proto/proto/common.proto`）
     * ```
     * enum CompressionAlgoPb {
     *   Invalid = 0;   // 占位，不可配置
     *   None    = 1;   // 不压缩（核心默认值）
     *   Zstd    = 2;
     *   Lzo     = 3;   // 2.7.x 新增
     * }
     * ```
     *
     * ## 为什么写整数
     * EasyTier 2.7.2 的 FlagsPatch 使用 protobuf 枚举。保持旧配置的整数编码，
     * 导入时也接受核心 dump 输出的枚举名（如 "Zstd"）。
     *
     * ## 两种算法
     * - **Zstd**：压缩率高，CPU 开销略大。链路带宽紧张（移动网络 / 跨省）优先。
     * - **Lzo**：压缩/解压更快，压缩率略低。低端设备或 CPU 受限时更合适。
     *
     * Lzo 由 feature `lzo` 门控（`easytier-core/Cargo.toml: lzo = ["dep:lzokay-native"]`），
     * 而 `lzo` 在 `easytier` crate 的 **default features** 列表里 → 我们编进 APK 的
     * `.so` 已包含该实现（`strings libeasytier_android_jni.so | grep lzokay` 有命中）。
     * 若将来用 `--no-default-features` 构建，选项要同步去掉，否则用户选了不生效。
     *
     * @return null = 不写这个 flag，让核心用默认的 None
     */
    private fun compressionFlag(v: String): Int? = when (v.trim().lowercase()) {
        "zstd" -> 2
        "lzo" -> 3
        // "" / "none" / 无法识别 → 不写，用核心默认（None = 1）
        else -> null
    }

    /** 有效 peer 列表：结构化节点优先，否则回退 server/port + extraServers。空 uri 不输出。 */
    private fun peerUris(s: ConfigState): List<String> {
        val out = mutableListOf<String>()
        if (s.nodes.isNotEmpty()) {
            for (n in s.nodes) {
                val addr = n.address.trim()
                val p = n.port.trim()
                if (addr.isEmpty() || p.isEmpty()) continue
                out.add("${n.protocol.ifEmpty { "tcp" }}://${formatHost(addr)}:$p")
            }
        } else {
            val server = s.server.trim()
            val port = s.port.trim()
            if (server.isNotEmpty() && port.isNotEmpty())
                out.add("tcp://${formatHost(server)}:$port")
            for (extra in s.extraServers) {
                val uri = extra.trim()
                if (uri.isNotEmpty()) out.add(uri)
            }
        }
        return out
    }

    /**
     * `[flags]` 段内容（官方 FlagsPatch）。返回 键 → 已格式化的 TOML 右值。
     *
     * 顺序敏感的三个特殊项：
     *  - `enable_ipv6` / `enable_encryption` 是正向开关，UI 存的是「禁用」，需要取反；
     *  - `bind_device` 是布尔（把 socket 绑到物理网卡），没有网卡名参数；
     *  - `need_p2p` 只由 aggressiveP2p 生成（原「需要 P2P」开关已合并，见 P2P_SOFT_KEYS）。
     */
    private fun buildFlags(s: ConfigState): Map<String, String> {
        val f = linkedMapOf<String, String>()

        if (s.disableIpv6) f["enable_ipv6"] = "false"
        if (s.disableEncrypt) f["enable_encryption"] = "false"
        // 核心默认 bind_device = true，所以只有"关闭"才需要显式写出来。
        // 旧实现反过来（只有开时写 true），导致关掉开关后核心仍按默认 true 运行。
        if (!s.bindDevice) f["bind_device"] = "false"
        // 核心默认 multi_thread = true，所以"关闭"必须显式写 false，
        // 否则这个开关形同虚设（旧实现只能写 true）。
        if (!s.multiThread) f["multi_thread"] = "false"

        // 激进 P2P：唯一决定 need_p2p；开启时不输出 lazy_p2p / disable_*_hole_punching
        if (s.aggressiveP2p) f["need_p2p"] = "true"

        for (spec in BOOL_FLAGS) {
            if (s.aggressiveP2p && spec.key in P2P_SOFT_KEYS) continue
            if (!spec.read(s)) continue
            f[spec.key] = "true"
        }

        // mtu 必须是整数（写字符串会让核心 panic），0 = 自动，不输出
        s.mtu.trim().toIntOrNull()?.let { if (it > 0) f["mtu"] = it.toString() }
        if (s.encryptAlgo.isNotBlank())
            f["encryption_algorithm"] = "\"${escapeToml(s.encryptAlgo.trim())}\""
        compressionFlag(s.compression)?.let { f["data_compress_algo"] = it.toString() }

        // ── 省电模式（EasyTier 层）──
        // EasyTier 核心没有可配置的心跳 / peer 轮询间隔（`easytier-core --help` 与
        // config.rs 里都没有 interval 类字段），能用且安全的是关掉 UPnP：
        // 否则核心会周期性做 SSDP 组播和 WANIPConnection 端口映射探测，每次都会
        // 唤醒无线电。stun_servers / lazy_p2p 会削弱 NAT 探测与打洞，这里刻意不动。
        // 省电模式与「禁用 UPnP」独立开关：任一开启都要关掉 UPnP
        if (s.powerSaving || s.disableUpnp) f["disable_upnp"] = "true"

        return f
    }

    /**
     * Build TOML string from [ConfigState] for the EasyTier daemon.
     *
     * 结构对齐 EasyTier `Config`（easytier-core/src/config/toml.rs）：
     * 顶层标量必须在任何表头之前，否则 TOML 会把它们并入上一个表；
     * 所有 flag 类开关进 `[flags]`。
     */
    /**
     * 生成 TOML 文本。
     *
     * 关于 `network_secret`：**明文写出，不做脱敏**。
     * EasyTier 的 network_secret 是网络共享密钥（性质等同 Wi-Fi 密码），
     * 官方 TOML 就是明文，导出的配置要能被其他节点直接用，脱敏会破坏互操作性。
     * 密钥保护应由「不要随便分享配置文件」这层约定承担，不由序列化层做手脚。
     */
    /**
     * 决定最终要落盘的 ACL TOML 片段。
     *
     * 三态：
     *  - 解析失败的旧配置 → 原样返回 [ConfigState.aclToml]，保住用户数据
     *  - 启用且有链       → AclToml.toToml(aclConfig)
     *  - 其它（未启用/清空）→ 空串，等于不配置 ACL
     */
    internal fun deriveAclToml(s: ConfigState): String = when {
        s.aclParseFailed -> s.aclToml
        s.aclConfig.enabled -> AclToml.toToml(s.aclConfig)
        else -> ""
    }

    private val dnsEnabledComment = Regex("dns_enabled=(\\w+)")
    private val dnsServerComment = Regex("dns_server=(\\S+)")

    fun buildToml(s: ConfigState): String {
        val sb = StringBuilder()

        // Android VPN 的 DNS 单独传给 VpnService，与核心的 [dns] 和 accept_dns 独立。
        val dns = s.dnsServer.trim()
        if (s.dnsEnabled && isIpLiteral(dns)) {
            sb.append("# orbit-app: dns_enabled=true dns_server=$dns\n")
        }
        // ── 顶层标量 ──
        sb.append("instance_name = \"${escapeToml(s.instanceName.ifEmpty { "default" })}\"\n")
        if (s.hostname.isNotBlank()) sb.append("hostname = \"${escapeToml(s.hostname.trim())}\"\n")
        // 防御性剥离：jsonToConfigState 已经在读入时把 /前缀 拆到 ipPrefix 了，
        // 但分享配置 / 手改文件 / 第三方工具写入都可能把 "10.0.0.2/24" 留在 ip 里。
        // 不剥就会拼成 "10.0.0.2/24/24"，核心解析直接失败（表现为「启动不了」）。
        val ipOnly = s.ipAddress.substringBefore('/').trim()
        // 2.7.2 的 instance/config.rs 在 DHCP 开启时忽略静态地址。
        if (!s.dhcp && ipOnly.isNotBlank()) {
            val prefix = s.ipPrefix.ifBlank { "24" }
            sb.append("ipv4 = \"${escapeToml(ipOnly)}/$prefix\"\n")
        }
        if (s.dhcp) sb.append("dhcp = true\n")
        // 顶层 key，和 ipv4/dhcp 同级（toml.rs Config.ipv6_public_addr_auto）
        if (s.ipv6PublicAddrAuto) sb.append("ipv6_public_addr_auto = true\n")
        socks5ProxyUrl(s.socks5)?.let { sb.append("socks5_proxy = \"${escapeToml(it)}\"\n") }

        // 官方顶层 exit_nodes 是「虚拟 IP 数组」，不是表
        val exitVips = splitList(s.exitNodes).mapNotNull { raw ->
            // 核心类型是 Vec<IpAddr>，解析失败会让整份配置解析失败。
            // 这里顺便规范化 IPv4（去前导零），别把用户原文直接写进核心。
            val t = raw.trim()
            when {
                isIpv4(t) -> normalizeIpv4(t)
                isIpLiteral(t) -> t
                else -> {
                    AppLogger.w("TomlUtils", "忽略非法 exit_nodes 地址(\"$raw\")")
                    null
                }
            }
        }
        if (exitVips.isNotEmpty())
            sb.append("exit_nodes = [${exitVips.joinToString(", ") { "\"${escapeToml(it)}\"" }}]\n")

        // ── 顶层 listeners / routes（都是字符串数组，留空则整行省略 = 用核心默认）──
        // listeners: Option<Vec<url::Url>>，必须是合法 URL（tcp://host:port / udp://...）
        val listenerList = splitList(s.listeners).filter { raw ->
            // 核心类型是 Vec<url::Url>，非法 URL 会让整份配置解析失败
            val ok = runCatching {
                val u = java.net.URI(raw.trim())
                u.scheme != null && u.host != null && u.port in 1..65535
            }.getOrDefault(false)
            if (!ok) AppLogger.w("TomlUtils", "忽略非法 listeners 地址(\"$raw\")")
            ok
        }
        if (listenerList.isNotEmpty())
            sb.append("listeners = [${listenerList.joinToString(", ") { "\"${escapeToml(it)}\"" }}]\n")

        // routes: Option<Vec<cidr::Ipv4Cidr>>，只接受带 / 的 IPv4 CIDR，避免把垃圾写进核心
        val routeList = splitList(s.routes).mapNotNull { raw ->
            sanitizeCidr(raw) ?: run {
                AppLogger.w("TomlUtils", "忽略非法 routes CIDR(\"$raw\")：不是合法 IPv4 网段")
                null
            }
        }
        if (routeList.isNotEmpty())
            sb.append("routes = [${routeList.joinToString(", ") { "\"${escapeToml(it)}\"" }}]\n")

        sb.append("\n[network_identity]\n")
        sb.append("network_name = \"${escapeToml(s.networkName)}\"\n")
        sb.append("network_secret = \"${escapeToml(s.secret)}\"\n")

        // ── [[peer]] ── uri 必须是合法 URL，没有有效节点时整段省略
        for (uri in peerUris(s)) {
            sb.append("\n[[peer]]\n")
            sb.append("uri = \"${escapeToml(uri)}\"\n")
        }

        // ── [[proxy_network]] ── 官方字段是 cidr / mapped_cidr（旧代码的
        //    [[proxy_networks]] + proxy_network_cidr 是错的，核心不认识）
        for (entry in splitList(s.proxyNetworks)) {
            val parts = entry.split("->")
            val real = sanitizeCidr(parts[0])
            if (real == null) {
                AppLogger.w(
                    "TomlUtils",
                    "忽略非法 [[proxy_network]] CIDR(\"${parts[0]}\")：核心会拒绝整份配置"
                )
                continue
            }
            sb.append("\n[[proxy_network]]\n")
            sb.append("cidr = \"${escapeToml(real)}\"\n")
            val mappedRaw = parts.getOrNull(1)?.trim().orEmpty()
            if (mappedRaw.isNotEmpty()) {
                val mapped = sanitizeCidr(mappedRaw)
                when {
                    mapped == null ->
                        AppLogger.w("TomlUtils", "忽略非法 mapped_cidr(\"$mappedRaw\")")
                    // 核心 add_proxy_cidr 要求两侧前缀长度相等
                    // （Mapped CIDR must have the same network length as the original CIDR）
                    mapped.substringAfter('/') != real.substringAfter('/') ->
                        AppLogger.w(
                            "TomlUtils",
                            "忽略 mapped_cidr(\"$mapped\")：前缀长度必须与 cidr(\"$real\") 相同"
                        )
                    else -> sb.append("mapped_cidr = \"${escapeToml(mapped)}\"\n")
                }
            }
        }

        // ── [[port_forward]] ── 官方字段 bind_addr / dst_addr / proto
        // 官方允许任意多个 [[port_forward]] 段，逐条输出。
        // 旧配置只有单条 portForward，这里作为兜底并在前面优先。
        val pfSources = buildList {
            if (s.portForwards.isNotEmpty()) addAll(s.portForwards)
            else if (s.portForward.isNotBlank()) add(s.portForward)
        }
        for (raw in pfSources) {
            parsePortForward(raw)?.let { (proto, bind, dst) ->
                sb.append("\n[[port_forward]]\n")
                sb.append("bind_addr = \"${escapeToml(bind)}\"\n")
                sb.append("dst_addr = \"${escapeToml(dst)}\"\n")
                sb.append("proto = \"${escapeToml(proto)}\"\n")
            }
        }

        // ── [vpn_portal_config] ── WireGuard 门户：让标准 WireGuard 客户端接入本网络
        //    只在启用且至少有监听地址时才输出，避免空表让核心以为要启动门户
        // 校验必须是完整的 IP:PORT —— 核心侧 wireguard_listen 类型是 SocketAddr，
        // 只判「有没有冒号」会放过 "0.0.0.0"（缺端口 / 或 "abc:def"）这种输入，
        // 写进去核心解析就失败，整个实例起不来。
        val portalListen = s.vpnPortalListen.trim()
        val portalPort = portalListen.substringAfterLast(':', "").toIntOrNull()
        val portalListenOk = portalListen.contains(":") &&
            portalPort != null && portalPort in 1..65535 &&
            portalListen.substringBeforeLast(':').isNotBlank()
        // 私钥是核心的硬性要求（portal_master_and_server_key 里 filter 掉空串后直接 bail）。
        // **不能在序列化函数里生成密钥**：buildToml 一次会话里会被保存预览 / 分享 / 启动 /
        // 磁贴各调一次，每次生成不同的 key —— 导出的 WireGuard 客户端配置与运行中的实例
        // 永远不是同一把，全部握手失败。缺 key 时由调用方准备（UI 启用门户时生成并落盘），
        // 这里只如实报告并**跳过整个门户段**。
        val portalKey = s.vpnPortalPrivateKey.trim()
        val portalReady = s.vpnPortalEnabled && portalListenOk && portalKey.isNotEmpty()
        if (s.vpnPortalEnabled && !portalReady) {
            AppLogger.w(
                "TomlUtils",
                "跳过 [vpn_portal_config]：listen=\"$portalListen\" key=" +
                    (if (portalKey.isEmpty()) "缺失" else "已设置") + "（需合法 IP:PORT 且已有私钥）"
            )
        }
        if (portalReady) {
            sb.append("\n[vpn_portal_config]\n")
            sb.append("enabled = true\n")
            sb.append("wireguard_listen = \"${escapeToml(portalListen)}\"\n")
            sb.append("wireguard_private_key = \"${escapeToml(portalKey)}\"\n")

            // 列表优先（新 UI 走这个），回退到旧的多行文本。
            // 每个客户端必须是 `名称, 虚拟IP/前缀` —— 不带 `/前缀` 会被核心直接拒绝
            // （core.rs: expected NAME=CIDR, for example alice=10.144.0.5/16），
            // 前缀长度就是门户的子网掩码。
            val clientLines = s.vpnPortalClientList.ifEmpty {
                s.vpnPortalClients.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
            }
            for (line in clientLines) {
                val parts = line.split(",", "，").map { it.trim() }.filter { it.isNotEmpty() }
                if (parts.size < 2) continue
                val cname = parts[0]
                val vip = parts[1]
                // 校验必须严：UI 允许「只填名字没填 IP」的中间态（存成 "name, /24"），
                // 光判 contains("/") 会放它过去，写出 virtual_ip = "/24" 让核心解析失败
                // （core.rs 要求 NAME=CIDR，且 CIDR 主体不能为空）。
                val ipPart = vip.substringBefore('/').trim()
                val pfxPart = vip.substringAfter('/', "").trim().toIntOrNull()
                if (ipPart.isEmpty() || !isIpv4(ipPart)) continue
                if (!vip.contains("/")) continue
                if (pfxPart == null || pfxPart !in 0..32) continue
                sb.append("\n[[vpn_portal_config.clients]]\n")
                sb.append("name = \"${escapeToml(cname)}\"\n")
                sb.append("virtual_ip = \"${escapeToml(vip)}\"\n")
            }
        }

        // ── ACL ── 用户手写的 TOML 片段原样嵌入。
        //    只做最基本的形态检查（必须含 [[acl. 或 [acl.），避免把无关内容塞进来
        //    导致整个配置解析失败。
        // ACL 片段：优先用结构化配置生成；解析失败的旧配置原样嵌入
        val aclSection = deriveAclToml(s).trim()
        if (aclSection.isNotEmpty() && aclSection.contains("[acl")) {
            sb.append("\n")
            sb.append(aclSection)
            sb.append("\n")
        }

        // ── [flags] ── 只能写在这里；顶层裸 flag 会被 serde 静默忽略
        val flags = buildFlags(s)
        if (flags.isNotEmpty()) {
            sb.append("\n[flags]\n")
            for ((k, v) in flags) sb.append("$k = $v\n")
        }

        return sb.toString()
    }

    // ═══════════════════════════════════════════════
    //  TOML → JSON (import)
    // ═══════════════════════════════════════════════

    /**
     * Parse raw TOML text into a JSONObject with the same keys as [configStateToJson].
     *
     * 同时吃两种格式：
     *  - EasyTier 官方：开关在 `[flags]`，网段是 `[[proxy_network]] cidr`，
     *    端口转发是 `[[port_forward]] bind_addr/dst_addr/proto`，`socks5_proxy` 是 URL；
     *  - 旧版 orbit 导出的「顶层裸 flag」格式 —— 迁移读取，不丢字段。
     */
    fun parseTomlToJson(text: String): JSONObject {
        val j = JSONObject()
        var section = ""

        // [[port_forward]] 的字段可能任意顺序出现，攒齐再落盘
        var pfProto = ""
        var pfBind = ""
        var pfDst = ""
        // ACL 是用户手写的整段 TOML，这里原样收集（含注释），不尝试结构化解析
        var aclBuf: StringBuilder? = null

        // [[vpn_portal_config.clients]] 的 name / virtual_ip 也可能任意顺序，攒齐再落
        var vpName = ""
        var vpVip = ""
        val vpLines = mutableListOf<String>()
        fun flushVpnClient() {
            if (vpName.isNotEmpty() && vpVip.isNotEmpty()) vpLines.add("$vpName, $vpVip")
            vpName = ""; vpVip = ""
        }

        // 支持多个 [[port_forward]]：每遇到新 section 或结尾就把攒齐的一条 push 进来
        val pfArr = org.json.JSONArray()
        fun flushPortForward() {
            if (pfBind.isNotEmpty() && pfDst.isNotEmpty()) {
                val proto = pfProto.ifEmpty { "tcp" }
                pfArr.put("$proto://$pfBind/$pfDst")
            }
            pfProto = ""; pfBind = ""; pfDst = ""
        }

        for (line in text.lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            if (trimmed.startsWith("# orbit-app:")) {
                dnsEnabledComment.find(trimmed)?.let { j.put("dnsEnabled", it.groupValues[1] == "true") }
                dnsServerComment.find(trimmed)?.let { j.put("dnsServer", it.groupValues[1].trim('"')) }
                continue
            }
            // ACL 段：从 [acl 开头收集到下一个非 acl 的 section 之前，注释也保留
            if (trimmed.startsWith("[acl")) {
                if (aclBuf == null) aclBuf = StringBuilder()
                aclBuf.append(trimmed).append("\n")
                continue
            }
            if (aclBuf != null && !trimmed.startsWith("[")) {
                aclBuf.append(trimmed).append("\n")
                continue
            }
            if (aclBuf != null && trimmed.startsWith("[")) {
                j.put("aclToml", aclBuf.toString().trim())
                aclBuf = null
            }

            if (trimmed.startsWith("#")) continue

            if (trimmed.startsWith("[")) {
                if (section == "port_forward") flushPortForward()
                if (section == "vpn_portal_config.clients") flushVpnClient()
                // "[flags]" / "[[peer]]" → "flags" / "peer"
                section = trimmed.trimStart('[').trimEnd(']').trim()
                continue
            }

            val eqIdx = trimmed.indexOf('=')
            if (eqIdx < 0) continue
            val key = trimmed.substring(0, eqIdx).trim()
            val rawValue = trimmed.substring(eqIdx + 1).trim()
            // 宽容清洗：先去行内注释（只有「空白 + #」才算注释，避免误伤 secret 里的 #），
            // 再剥引号/单引号。导入别人的配置时最常见的坑就是 `ipv4 = "1.2.3.4/24" # 备注`。
            val value = cleanTomlValue(rawValue)

            when {
                section == "peer" && key == "uri" -> putPeerUri(j, value)
                section == "proxy_network" && key == "cidr" -> appendCsv(j, "proxyNetworks", value)
                // 映射网段（cidr->mapped）在 ConfigState 里是同一项的后半段
                section == "proxy_network" && key == "mapped_cidr" -> {
                    val existing = j.optString("proxyNetworks")
                    if (existing.isNotEmpty()) {
                        val parts = existing.split(",").map { it.trim() }.toMutableList()
                        parts[parts.lastIndex] = "${parts.last()}->$value"
                        j.put("proxyNetworks", parts.joinToString(","))
                    }
                }
                section == "port_forward" -> when (key) {
                    // 官方字段
                    "bind_addr", "port_forward_local" -> pfBind = value
                    "dst_addr", "port_forward_remote" -> pfDst = value
                    "proto", "port_forward_protocol" -> pfProto = value.lowercase()
                }
                // ── WireGuard 门户 ──
                section == "vpn_portal_config" -> when (key) {
                    "enabled" -> j.put("vpnPortalEnabled", parseBool(value))
                    "wireguard_listen" -> j.put("vpnPortalListen", value)
                    "wireguard_private_key" -> j.put("vpnPortalPrivateKey", value)
                }
                section == "vpn_portal_config.clients" -> when (key) {
                    "name" -> vpName = value
                    "virtual_ip" -> vpVip = value
                }
                // 顶层与 [flags]、[network_identity] 用同一套键表（宽容迁移）
                else -> applyTomlKey(j, key, rawValue, value)
            }
        }
        flushPortForward()
        flushVpnClient()
        aclBuf?.let { if (it.isNotBlank()) j.put("aclToml", it.toString().trim()) }
        if (vpLines.isNotEmpty()) j.put("vpnPortalClients", vpLines.joinToString("\n"))
        // 多条 [[port_forward]] 落到 JSON 数组；单条老格式仍写 portForward 兼容旧版本
        if (pfArr.length() > 0) {
            j.put("portForwards", pfArr)
            if (pfArr.length() == 1) j.put("portForward", pfArr.getString(0))
        }
        return j
    }

    /** 单个 `key = value` → JSON 字段；官方键优先，旧版顶层裸 flag 也认。 */
    private fun applyTomlKey(j: JSONObject, key: String, rawValue: String, value: String) {
        // 反向开关 / 特殊类型：官方写正向 enable_*，ConfigState 存的是「禁用」
        when (key) {
            "enable_ipv6" -> { j.put("disableIpv6", !parseBool(rawValue)); return }
            "enable_encryption" -> { j.put("disableEncrypt", !parseBool(rawValue)); return }
            "need_p2p" -> { j.put("aggressiveP2p", parseBool(rawValue)); return }
            "bind_device" -> { j.put("bindDevice", parseBool(rawValue)); return }
            "data_compress_algo" -> {
                j.put("compression", if (value.filter { it.isDigit() } == "2") "zstd" else "none")
                return
            }
            "disable_upnp" -> {
                // 过去只有省电模式会写这个键；现在独立开关也写，导入时两个都置上，
                // 保证旧配置（省电）和新配置（显式禁用 UPnP）都不会丢语义。
                val on = parseBool(rawValue)
                j.put("powerSaving", on)
                j.put("disableUpnp", on)
                return
            }
        }
        BOOL_KEYS[key]?.let { j.put(it, parseBool(rawValue)); return }

        when (key) {
            "instance_name" -> j.put("instanceName", value)
            "hostname" -> j.put("hostname", value)
            // IP 地址：宽容匹配多种键名（ipv4 / ip / ipv4_addr / address …）。
            // 值也宽容：`1.2.3.4/24`、`1.2.3.4 /24`、`1.2.3.4`、多地址逗号/空格分隔取第一个、
            // 前缀不是数字（例如残留注释）则回落到 24。
            "ipv4", "ip", "ipv4_addr", "ipv4_address", "ip_address", "ipaddr", "address" -> {
                val first = value.trim()
                    .substringBefore(',')
                    .substringBefore(' ')
                    .substringBefore('\t')
                    .trim()
                if (first.isNotEmpty() && !isIpv6Only(first)) {
                    val slashIdx = first.indexOf('/')
                    if (slashIdx > 0) {
                        j.put("ip", first.substring(0, slashIdx).trim())
                        val p = first.substring(slashIdx + 1).trim().filter { it.isDigit() }
                        j.put("prefix", p.ifEmpty { "24" })
                    } else {
                        j.put("ip", first)
                        j.put("prefix", "24")
                    }
                }
            }
            "dhcp" -> j.put("dhcp", parseBool(rawValue))
            "network_name" -> j.put("networkName", value)
            "network_secret" -> j.put("secret", value)
            "uri" -> putPeerUri(j, value)
            // 旧版 orbit 顶层裸 flag
            "disable_ipv6" -> j.put("disableIpv6", parseBool(rawValue))
            "disable_encryption" -> j.put("disableEncrypt", parseBool(rawValue))
            "mtu" -> j.put("mtu", value)
            "socks5" -> j.put("socks5", value)
            "socks5_proxy" -> j.put("socks5", socks5PortValue(value))
            "encryption_algorithm" -> j.put("encryptAlgo", value)
            "compression" -> j.put("compression", value)
            "proxy_network_cidr" -> appendCsv(j, "proxyNetworks", value)
            "node" -> appendCsv(j, "exitNodes", value)
            "exit_nodes" -> for (ip in parseTomlArray(rawValue)) appendCsv(j, "exitNodes", ip)
            "listeners" -> for (u in parseTomlArray(rawValue)) appendCsv(j, "listeners", u)
            "routes" -> for (r in parseTomlArray(rawValue)) appendCsv(j, "routes", r)
        }
    }

    /** `[[peer]] uri = ...` → nodes 数组（保留 IPv6 方括号）+ 首个节点回填 server/port。 */
    private fun putPeerUri(j: JSONObject, uri: String) {
        val node = parsePeerUri(uri) ?: return
        val arr = j.optJSONArray("nodes") ?: org.json.JSONArray().also { j.put("nodes", it) }
        val o = JSONObject()
        o.put("protocol", node.protocol)
        o.put("address", node.address)
        o.put("port", node.port)
        arr.put(o)
        if (!j.has("server")) {
            j.put("server", node.address)
            j.put("port", node.port)
        }
    }

    /** 逗号串追加（去重）。 */
    private fun appendCsv(j: JSONObject, key: String, value: String) {
        val v = value.trim().removeSurrounding("[")
        if (v.isEmpty()) return
        val existing = j.optString(key)
        val parts = if (existing.isEmpty()) emptyList() else existing.split(",").map { it.trim() }
        if (v in parts) return
        j.put(key, if (existing.isEmpty()) v else "$existing,$v")
    }

    /** `["a", "b"]` → `[a, b]`；非数组返回空。 */
    private fun parseTomlArray(raw: String): List<String> {
        val t = raw.trim()
        if (!t.startsWith("[") || !t.endsWith("]")) return emptyList()
        return t.substring(1, t.length - 1)
            .split(",")
            .map { it.trim().removeSurrounding("\"").removeSurrounding("'").trim() }
            .filter { it.isNotEmpty() }
    }

    /** Derive a human-friendly config name from parsed TOML content. */
    /** Derive a config name from a parsed [ConfigState] (lenient import path). */
    fun deriveNameFromState(s: ConfigState): String =
        s.networkName.ifEmpty { s.instanceName }.ifEmpty { "imported" }

    /** Parse a TOML boolean value string. */
    fun parseBool(s: String): Boolean =
        cleanTomlValue(s).lowercase() in listOf("true", "yes", "1", "on")

    // ═══════════════════════════════════════════════
    //  Lenient import — any text → ConfigState
    // ═══════════════════════════════════════════════

    const val DEFAULT_PEER_PORT = "11010"

    private val PEER_PROTOCOLS = setOf("tcp", "udp", "ws", "wss", "quic", "grpc")

    /** Any peer URI in free text, structure irrelevant. */
    private val URI_REGEX =
        Regex("(?i)\\b(?:tcp|udp|ws|wss|quic|grpc)://[^\\s\"'<>\\\\]+")

    /** `key = value`, `key: value`, `key="value"` — key may use -, ., or nothing. */
    private val KV_REGEX = Regex(
        "([A-Za-z_][A-Za-z0-9_.\\-]*)\\s*[:=]\\s*(\"(?:[^\"\\\\]|\\\\.)*\"|'[^']*'|[^\\s,;]+)"
    )

    /** `--key value` CLI style (EasyTier command line pasted into a file). */
    private val CLI_REGEX = Regex(
        "--([A-Za-z_][A-Za-z0-9_.\\-]*)[ \\t]+(\"(?:[^\"\\\\]|\\\\.)*\"|'[^']*'|[^\\s]+)"
    )

    private val IPV4_REGEX = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
    private val IPV6_LOOSE_REGEX = Regex("^[0-9a-fA-F:]+$")

    /**
     * Boolean-ish config keys (normalized) → ConfigState slot name.
     * 1:1 的官方 `[flags]` 键直接从 [BOOL_FLAGS] 派生，别名（旧版 / CLI 写法）另外补。
     */
    private val BOOL_KEYS: Map<String, String> = buildMap {
        for (f in BOOL_FLAGS) put(f.key, f.name)
        put("dhcp", "dhcp")
        put("ipv6_public_addr_auto", "ipv6PublicAddrAuto")   // 顶层 key，不在 [flags]
        put("notun", "noTun")                        // 旧版 --notun 写法
        put("disable_ipv6", "disableIpv6")           // 旧版 orbit 顶层裸 flag
        put("disable_encryption", "disableEncrypt")
        put("need_p2p", "aggressiveP2p")             // 已与激进 P2P 合并
        put("aggressive_p2p", "aggressiveP2p")
    }

    /**
     * Import arbitrary text (TOML / JSON / mixed / commented / unordered).
     *
     * Never throws and never fails because a field is missing — only a document
     * with zero recognizable content yields [ImportResult.recognized] == false.
     */
    fun parseLenient(text: String): ImportResult {
        val warnings = mutableListOf<String>()
        val raw = text.removePrefix("\uFEFF").trim()
        if (raw.isEmpty()) {
            return ImportResult(ConfigState(), 0, emptyList(), listOf("文件内容为空"))
        }

        // 1) Whole document parses as JSON → reuse the structured reader.
        var base: ConfigState? = null
        if (raw.startsWith("{") || raw.startsWith("[")) {
            val obj = runCatching { JSONObject(raw) }.getOrNull()
            if (obj != null) {
                val st = jsonToConfigState(obj)
                if (hasAnyValue(st)) base = st
                else warnings.add("JSON 里没有已知字段，已改用宽松文本扫描")
            } else {
                warnings.add("JSON 解析失败，已改用宽松文本扫描")
            }
        }

        // 2) Lenient scan always runs — it also fills gaps the JSON path left empty.
        val scan = scanFreeText(raw, warnings)
        val cfg = if (base != null) mergeStates(base, scan.state) else scan.state

        // "unrecognized lines" only matters when we had to read the text as text.
        if (base == null && scan.unknownLines > 0)
            warnings.add("有 ${scan.unknownLines} 行内容未识别，已忽略")
        if (cfg.nodes.isEmpty()) warnings.add("没有找到服务器节点")

        // 兜底：本地 IP 为空且没开 DHCP。
        // 场景：别人分享的 JSON / 精简 TOML 里 `"ip":""` 或整个 ipv4 字段缺失——
        // 这种情况核心启动时 TUN 没有地址，导入后用户在「本地 IP」栏看到空白，以为没识别成功。
        // 处理：直接开启 DHCP，让核心自己分配地址（比硬塞一个固定 IP 更安全，不会和组网内其他设备撞）。
        var finalCfg = cfg
        if (finalCfg.ipAddress.isBlank()) {
            // 只要本地 IP 为空就打开 DHCP，并且**一定**给提示：
            // 旧实现只在 dhcp 原本为 false 时才提示，而宽松扫描自己也会把 dhcp 置 true，
            // 于是「IP 空 + DHCP 被自动开」这条路一条提示都没有，用户不知道发生了什么。
            if (!finalCfg.dhcp) finalCfg = finalCfg.copy(dhcp = true)
            warnings.add("文件里没写本地 IP，已自动开启 DHCP（由 EasyTier 核心自动分配地址）")
        } else if (finalCfg.ipPrefix.isBlank()) {
            finalCfg = finalCfg.copy(ipPrefix = "24")
        }

        return ImportResult(finalCfg, finalCfg.nodes.size, describeFields(finalCfg), warnings)
    }

    private class ScanOut(val state: ConfigState, val unknownLines: Int)

    private fun scanFreeText(text: String, warnings: MutableList<String>): ScanOut {
        var cfg = ConfigState()
        val nodes = mutableListOf<PeerNode>()
        val peerValues = mutableListOf<String>()
        var lastPort = ""
        var unknownLines = 0
        var section = ""
        var pfProto = ""
        var pfBind = ""
        var pfDst = ""
        // 支持多个 [[port_forward]]
        val pfList = mutableListOf<String>()
        fun flushPf() {
            if (pfBind.isNotEmpty() && pfDst.isNotEmpty()) {
                pfList.add("${pfProto.ifEmpty { "tcp" }}://$pfBind/$pfDst")
            }
            pfProto = ""; pfBind = ""; pfDst = ""
        }

        // Peers first: every URI in the whole text counts, structure ignored.
        for (m in URI_REGEX.findAll(text)) {
            val node = nodeFromUri(m.value, warnings) ?: continue
            addNode(nodes, node)
        }

        for (rawLine in text.lines()) {
            if (rawLine.trimStart().startsWith("# orbit-app:")) {
                dnsEnabledComment.find(rawLine)?.let { cfg = cfg.copy(dnsEnabled = it.groupValues[1] == "true") }
                dnsServerComment.find(rawLine)?.let { cfg = cfg.copy(dnsServer = it.groupValues[1].trim('"')) }
                continue
            }
            val line = stripInlineComment(rawLine).trim()
            if (line.isEmpty() || line.startsWith("//")) continue
            if (line.startsWith("[") && line.endsWith("]")) {          // [section] / [[peer]]
                // 离开 [[port_forward]] 段时把攒齐的一条入栈，下一段重新开始
                if (section == "port_forward") flushPf()
                section = line.trimStart('[').trimEnd(']').trim()
                continue
            }
            if (line == "{" || line == "}" || line == "[" || line == "]") continue

            val pairs = keyValues(line)
            if (pairs.isEmpty()) {
                if (!URI_REGEX.containsMatchIn(line)) unknownLines++
                continue
            }

            var consumed = false
            for ((rawKey, rawValue) in pairs) {
                val key = normalizeKey(rawKey)
                val value = cleanValue(rawValue)
                if (value.isEmpty()) continue
                when (key) {
                    "network_name", "networkname", "net_name" -> {
                        cfg = cfg.copy(networkName = value); consumed = true
                    }
                    "network_secret", "networksecret", "secret", "password", "passwd", "network_key" -> {
                        cfg = cfg.copy(secret = value); consumed = true
                    }
                    "ipv4", "ip", "ip_address", "ip_addr", "ipv4_addr", "ipv4_address",
                    "tun_ip", "tun_address", "ipaddress", "ipaddr" -> {
                        cfg = applyIp(cfg, value, warnings); consumed = true
                    }
                    "ip_prefix", "ipv4_prefix", "prefix", "netmask", "subnet" -> {
                        cfg = cfg.copy(ipPrefix = value.trimStart('/')); consumed = true
                    }
                    // 官方 [[proxy_network]] cidr 是网段；其它上下文里的 cidr 是 TUN 前缀
                    "cidr" -> {
                        cfg = if (section == "proxy_network")
                            cfg.copy(proxyNetworks = appendCsv(cfg.proxyNetworks, value))
                        else
                            cfg.copy(ipPrefix = value.trimStart('/'))
                        consumed = true
                    }
                    "instance_name", "instancename", "instance" -> {
                        cfg = cfg.copy(instanceName = value); consumed = true
                    }
                    "hostname", "host_name" -> {
                        cfg = cfg.copy(hostname = value); consumed = true
                    }
                    "port", "peer_port", "server_port" -> {
                        val digits = value.filter { it.isDigit() }
                        if (digits.isNotEmpty()) lastPort = digits
                        else warnings.add("端口无法解析: $value")
                        consumed = true
                    }
                    "server", "host", "peer", "peers", "peer_uri", "uri", "uris",
                    "addr", "address", "server_addr", "server_address", "remote" -> {
                        peerValues.add(value); consumed = true
                    }
                    "mtu" -> {
                        cfg = cfg.copy(mtu = value.filter { it.isDigit() }); consumed = true
                    }
                    // 官方是布尔开关；旧版是网卡名字符串
                    "bind_device" -> {
                        val b = lenientBool(value)
                        cfg = cfg.copy(
                            bindDevice = b ?: true
                        )
                        consumed = true
                    }
                    // 官方 socks5_proxy 是 URL，UI 里只存端口
                    "socks5", "socks5_proxy" -> {
                        cfg = cfg.copy(socks5 = socks5PortValue(value)); consumed = true
                    }
                    "encryption_algorithm", "encrypt_algo", "encrypt", "cipher" -> {
                        cfg = cfg.copy(encryptAlgo = value); consumed = true
                    }
                    // 官方是正向开关，ConfigState 存「禁用」
                    "enable_ipv6" -> {
                        lenientBool(value)?.let { cfg = cfg.copy(disableIpv6 = !it) }
                        consumed = true
                    }
                    "enable_encryption" -> {
                        lenientBool(value)?.let { cfg = cfg.copy(disableEncrypt = !it) }
                        consumed = true
                    }
                    "compression", "compress" -> {
                        cfg = cfg.copy(compression = value); consumed = true
                    }
                    // 官方是 CompressionAlgoPb 整数（None=1, Zstd=2）
                    "data_compress_algo" -> {
                        cfg = cfg.copy(compression = if (value.filter { it.isDigit() } == "2") "zstd" else "none")
                        consumed = true
                    }
                    // disable_upnp：省电模式与独立开关都会写这个键，导入时两个都置上
                    "disable_upnp" -> {
                        lenientBool(value)?.let { cfg = cfg.copy(powerSaving = it, disableUpnp = it) }
                        consumed = true
                    }
                    "dns", "dns_server", "dns_servers", "dns_server_list" -> {
                        cfg = cfg.copy(dnsServer = value); consumed = true
                    }
                    "proxy_network", "proxy_networks", "proxy_network_cidr" -> {
                        cfg = cfg.copy(proxyNetworks = appendCsv(cfg.proxyNetworks, value)); consumed = true
                    }
                    // [[proxy_network]] mapped_cidr 属于上一项的映射（cidr->mapped）
                    "mapped_cidr" -> {
                        if (cfg.proxyNetworks.isNotEmpty()) {
                            val parts = cfg.proxyNetworks.split(",").map { it.trim() }.toMutableList()
                            parts[parts.lastIndex] = "${parts.last()}->$value"
                            cfg = cfg.copy(proxyNetworks = parts.joinToString(","))
                        }
                        consumed = true
                    }
                    "exit_nodes", "exit_node", "exit_node_vip" -> {
                        for (ip in csvValues(value))
                            cfg = cfg.copy(exitNodes = appendCsv(cfg.exitNodes, ip))
                        consumed = true
                    }
                    // 官方 [[port_forward]] 的三个字段（顺序任意，循环结束后拼装）
                    "bind_addr", "port_forward_local" -> { pfBind = value; consumed = true }
                    "dst_addr", "port_forward_remote" -> { pfDst = value; consumed = true }
                    "proto", "port_forward_protocol" -> { pfProto = value.lowercase(); consumed = true }
                    else -> {
                        val slot = BOOL_KEYS[key]
                        if (slot != null) {
                            consumed = true
                            val b = lenientBool(value)
                            if (b == null) warnings.add("「$rawKey」的布尔值无法解析: $value")
                            else cfg = setBool(cfg, slot, b)
                        }
                    }
                }
            }
            if (!consumed && !URI_REGEX.containsMatchIn(line)) unknownLines++
        }

        flushPf()
        if (pfList.isNotEmpty() && cfg.portForward.isEmpty()) {
            cfg = cfg.copy(
                portForwards = pfList,
                // 首条也写回旧字段，保持向后兼容
                portForward = pfList.first()
            )
        }

        // Fallback: no URI anywhere → build nodes from server/host (+port) values.
        if (nodes.isEmpty()) {
            for (v in peerValues) {
                for (n in nodesFromValue(v, lastPort, warnings)) addNode(nodes, n)
            }
        }

        if (nodes.isNotEmpty()) {
            cfg = cfg.copy(
                server = cfg.server.ifEmpty { nodes.first().address },
                port = cfg.port.ifEmpty { nodes.first().port },
                nodes = nodes,
                extraServers = nodes.drop(1).map {
                    "${it.protocol}://${formatHost(it.address)}:${it.port}"
                }
            )
        }
        return ScanOut(cfg, unknownLines)
    }

    private fun addNode(list: MutableList<PeerNode>, n: PeerNode) {
        if (list.none { it.protocol == n.protocol && it.address == n.address && it.port == n.port })
            list.add(n)
    }

    /** Lenient URI → PeerNode: tolerates missing port (defaults), keeps v6 brackets. */
    private fun nodeFromUri(token: String, warnings: MutableList<String>): PeerNode? {
        val clean = token.trim()
            .substringBefore('#')
            .trim()
            .trimEnd('/', ',', ';', ')', '，', '；', '。')
        val sep = clean.indexOf("://")
        if (sep <= 0) return null
        val protocol = clean.substring(0, sep).lowercase()
        if (protocol !in PEER_PROTOCOLS) return null
        var rest = clean.substring(sep + 3)
        rest = rest.substringBefore('/').substringBefore('?')
        if (rest.isEmpty()) return null

        var host: String
        var port: String
        if (rest.startsWith("[")) {
            val close = rest.indexOf(']')
            if (close <= 1) {
                warnings.add("IPv6 节点地址不完整: $clean")
                return null
            }
            host = rest.substring(0, close + 1)
            val tail = rest.substring(close + 1)
            port = if (tail.startsWith(":")) tail.substring(1) else ""
        } else {
            when (rest.count { it == ':' }) {
                0 -> { host = rest; port = "" }
                1 -> { host = rest.substringBefore(':'); port = rest.substringAfter(':') }
                else -> {   // bare IPv6, no brackets
                    host = rest; port = ""
                    warnings.add("IPv6 地址未加方括号: $clean")
                }
            }
        }
        if (host.isEmpty()) return null
        if (port.isEmpty()) {
            port = DEFAULT_PEER_PORT
            warnings.add("节点 $host 缺少端口，已按 $DEFAULT_PEER_PORT 处理")
        } else if (port.any { !it.isDigit() }) {
            warnings.add("节点端口可疑: $clean")
        }
        return PeerNode(protocol, host, port)
    }

    /** Build nodes from a server/host value that may itself be a URI, host:port or bare host. */
    private fun nodesFromValue(
        value: String,
        fallbackPort: String,
        warnings: MutableList<String>
    ): List<PeerNode> {
        val out = mutableListOf<PeerNode>()
        for (rawPart in value.split(Regex("[\\s,]+"))) {
            val part = rawPart.trim().trim(',', ';')
            if (part.isEmpty()) continue
            if (part.contains("://")) {
                nodeFromUri(part, warnings)?.let { out.add(it) }
                continue
            }
            var host = part
            var port = fallbackPort
            if (part.count { it == ':' } == 1) {
                val tail = part.substringAfter(':')
                if (tail.isNotEmpty() && tail.all { it.isDigit() }) {
                    host = part.substringBefore(':')
                    port = tail
                }
            }
            if (host.isEmpty()) continue
            if (port.isEmpty()) {
                port = DEFAULT_PEER_PORT
                warnings.add("服务器 $host 缺少端口，已按 $DEFAULT_PEER_PORT 处理")
            }
            out.add(PeerNode("tcp", host, port))
        }
        return out
    }

    /** Cut an inline `# comment` while respecting quoted strings. */
    private fun stripInlineComment(line: String): String {
        var quote: Char? = null
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                quote != null -> if (c == quote) quote = null
                c == '"' || c == '\'' -> quote = c
                c == '#' -> return line.substring(0, i)
            }
            i++
        }
        return line
    }

    /** All key/value pairs on one line (TOML-ish `k = v`, YAML-ish `k: v`, `--k v`). */
    private fun keyValues(line: String): List<Pair<String, String>> {
        val hits = mutableListOf<Pair<Int, Pair<String, String>>>()
        for (m in KV_REGEX.findAll(line)) {
            hits.add(m.range.first to (m.groupValues[1] to m.groupValues[2]))
        }
        if (line.contains("--")) {
            for (m in CLI_REGEX.findAll(line)) {
                hits.add(m.range.first to (m.groupValues[1] to m.groupValues[2]))
            }
        }
        return hits.sortedBy { it.first }.distinctBy { it.first }.map { it.second }
    }

    /** Lowercase, unify separators: `Network-Name` → `network_name`. */
    private fun normalizeKey(raw: String): String =
        raw.trim().lowercase().replace('-', '_').replace('.', '_').trim('_')

    /** Strip quotes / inline comment / trailing punctuation from a raw value. */
    private fun cleanValue(raw: String): String {
        var v = raw.trim()
        if (v.isEmpty()) return v
        val q = v.first()
        if (q == '"' || q == '\'') {
            val end = v.indexOf(q, 1)
            if (end > 1) v = v.substring(1, end)
            return v.trim()
        }
        val hash = v.indexOf('#')
        if (hash >= 0) v = v.substring(0, hash)
        return v.trim().trimEnd(',', ';')
    }

    private fun applyIp(cfg: ConfigState, rawValue: String, warnings: MutableList<String>): ConfigState {
        // 宽容解析（导入别人的配置时格式千奇百怪）：
        //  - 多地址 `1.2.3.4/24,1.2.3.5/24` → 只取第一个
        //  - `1.2.3.4 /24`、`1.2.3.4/ 24` 之类的空格 → 容忍
        //  - 没写 /prefix → 用已有的 prefix，再没有就回落 24（不再留空）
        //  - 纯 IPv6 落到这里 → 忽略，不污染 IPv4 栏
        val first = rawValue.trim()
            .substringBefore(',')
            .substringBefore(' ')
            .substringBefore('\t')
            .trim()
        if (first.isEmpty()) return cfg
        if (first.contains(':') && !first.contains('.')) return cfg

        val ip = first.substringBefore('/').trim()
        if (ip.isEmpty()) return cfg
        val explicit = if (first.contains('/'))
            first.substringAfter('/').trim().filter { it.isDigit() }
        else ""
        val prefix = explicit.ifEmpty { cfg.ipPrefix.ifEmpty { "24" } }
        if (!looksLikeIp(ip)) warnings.add("IP 字段格式可疑: $rawValue")
        return cfg.copy(ipAddress = ip, ipPrefix = prefix)
    }

    private fun looksLikeIp(s: String): Boolean =
        IPV4_REGEX.matches(s) || (s.contains(':') && IPV6_LOOSE_REGEX.matches(s))

    private fun appendCsv(existing: String, v: String): String =
        if (existing.isBlank()) v else "$existing,$v"

    /** `["a","b"]` / `a, b` → [a, b]（宽松导入用）。 */
    private fun csvValues(v: String): List<String> =
        v.trim().removeSurrounding("[", "]")
            .split(",")
            .map { it.trim().removeSurrounding("\"").removeSurrounding("'").trim() }
            .filter { it.isNotEmpty() }

    /** true/false/1/0/yes/no/on/off/是/否 … null when unparseable. */
    private fun lenientBool(v: String): Boolean? =
        when (v.trim().lowercase()) {
            "true", "1", "yes", "on", "enable", "enabled", "是", "开" -> true
            "false", "0", "no", "off", "disable", "disabled", "否", "关" -> false
            else -> null
        }

    private fun setBool(c: ConfigState, slot: String, b: Boolean): ConfigState {
        val spec = BOOL_FLAG_BY_NAME[slot]
        if (spec != null) return spec.write(c, b)
        return when (slot) {
            "dhcp" -> c.copy(dhcp = b)
            "ipv6PublicAddrAuto" -> c.copy(ipv6PublicAddrAuto = b)
            "disableIpv6" -> c.copy(disableIpv6 = b)
            "disableEncrypt" -> c.copy(disableEncrypt = b)
            "aggressiveP2p" -> c.copy(aggressiveP2p = b)
            else -> c
        }
    }

    /** Did the structured JSON path actually read anything? */
    private fun hasAnyValue(s: ConfigState): Boolean =
        s.copy(ipPrefix = "24") != ConfigState(ipPrefix = "24")

    /** JSON state wins; the scan only fills what JSON left empty. */
    private fun mergeStates(json: ConfigState, scan: ConfigState): ConfigState = json.copy(
        networkName = json.networkName.ifEmpty { scan.networkName },
        secret = json.secret.ifEmpty { scan.secret },
        server = json.server.ifEmpty { scan.server },
        port = json.port.ifEmpty { scan.port },
        ipAddress = json.ipAddress.ifEmpty { scan.ipAddress },
        ipPrefix = if (json.ipPrefix.isEmpty() || json.ipPrefix == "24") scan.ipPrefix.ifEmpty { json.ipPrefix } else json.ipPrefix,
        instanceName = json.instanceName.ifEmpty { scan.instanceName },
        hostname = json.hostname.ifEmpty { scan.hostname },
        bindDevice = json.bindDevice,
        mtu = json.mtu.ifEmpty { scan.mtu },
        socks5 = json.socks5.ifEmpty { scan.socks5 },
        portForward = json.portForward.ifEmpty { scan.portForward },
        encryptAlgo = json.encryptAlgo.ifEmpty { scan.encryptAlgo },
        compression = json.compression.ifEmpty { scan.compression },
        proxyNetworks = json.proxyNetworks.ifEmpty { scan.proxyNetworks },
        exitNodes = json.exitNodes.ifEmpty { scan.exitNodes },
        dnsServer = json.dnsServer.ifEmpty { scan.dnsServer },
        extraServers = if (json.extraServers.isNotEmpty()) json.extraServers else scan.extraServers,
        nodes = if (json.nodes.isNotEmpty()) {
            (json.nodes + scan.nodes).distinctBy { "${it.protocol}|${it.address}|${it.port}" }
        } else scan.nodes
    )

    /** Chinese labels for every field that ended up with a non-default value. */
    private fun describeFields(s: ConfigState): List<String> {
        val out = mutableListOf<String>()
        if (s.nodes.isNotEmpty()) out.add("服务器节点")
        if (s.networkName.isNotEmpty()) out.add("网络名称")
        if (s.secret.isNotEmpty()) out.add("密钥")
        if (s.ipAddress.isNotEmpty()) out.add("本机 IP")
        if (s.ipPrefix.isNotEmpty() && s.ipPrefix != "24") out.add("子网前缀")
        if (s.instanceName.isNotEmpty()) out.add("实例名")
        if (s.hostname.isNotEmpty()) out.add("主机名")
        if (s.dhcp) out.add("DHCP")
        if (s.disableIpv6) out.add("禁用 IPv6")
        if (s.noTun) out.add("无 TUN")
        if (!s.bindDevice) out.add("仅使用物理网卡（已关闭绑定）")
        if (s.mtu.isNotEmpty()) out.add("MTU")
        if (s.disableP2p) out.add("禁用 P2P")
        if (s.p2pOnly) out.add("仅 P2P")
        if (s.lazyP2p) out.add("延迟 P2P")
        if (s.aggressiveP2p) out.add("激进 P2P")
        if (s.disableTcpHp) out.add("禁用 TCP 打洞")
        if (s.disableUdpHp) out.add("禁用 UDP 打洞")
        if (s.disableSymHp) out.add("禁用 Sym 打洞")
        if (s.enableKcpProxy) out.add("KCP Proxy")
        if (s.disableKcpInput) out.add("禁用 KCP 入站")
        if (s.enableQuicProxy) out.add("QUIC Proxy")
        if (s.disableQuicInput) out.add("禁用 QUIC 入站")
        if (s.proxyForwardBySystem) out.add("系统代理转发")
        if (s.relayAllRpc) out.add("中继所有 RPC")
        if (s.exitNode) out.add("出口节点")
        if (s.latencyFirst) out.add("延迟优先")
        if (s.multiThread) out.add("多线程")
        if (s.enableUdpFec) out.add("UDP 纠错")
        if (s.useSmoltcp) out.add("smoltcp")
        if (s.disableEncrypt) out.add("禁用加密")
        if (s.privateMode) out.add("私有模式")
        if (s.acceptDns) out.add("魔法 DNS")
        if (s.disableRelayData) out.add("不转发数据")
        if (s.ipv6PublicAddrAuto) out.add("自动 IPv6")
        if (s.socks5.isNotEmpty()) out.add("SOCKS5")
        if (s.portForward.isNotEmpty()) out.add("端口转发")
        if (s.encryptAlgo.isNotEmpty()) out.add("加密算法")
        if (s.compression.isNotEmpty()) out.add("压缩")
        if (s.proxyNetworks.isNotEmpty()) out.add("代理网段")
        if (s.exitNodes.isNotEmpty()) out.add("出口节点 VIP")
        if (s.dnsEnabled && s.dnsServer.isNotEmpty()) out.add("DNS")
        return out
    }
}

/**
 * Report produced by [TomlUtils.parseLenient].
 *
 * [recognized] is false only when the text contained nothing usable at all —
 * missing optional fields never make an import fail.
 */
data class ImportResult(
    val state: ConfigState,
    val nodesFound: Int,
    val fieldsFound: List<String>,
    val warnings: List<String> = emptyList()
) {
    val recognized: Boolean get() = nodesFound > 0 || fieldsFound.isNotEmpty()
}
