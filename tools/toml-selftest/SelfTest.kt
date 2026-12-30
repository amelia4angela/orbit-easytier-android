import com.easytier.TomlUtils
import com.easytier.ui.ConfigState
import com.easytier.ui.PeerNode
import com.easytier.jni.myNodeInfo
import com.easytier.jni.networkLength
import com.easytier.jni.peerId
import com.easytier.jni.statLong
import com.easytier.jni.virtualIpv4
import org.json.JSONObject
import org.tomlj.Toml

/**
 * 自测：直接编译仓库里的 TomlUtils.kt + ConfigState.kt（不复制逻辑），
 * 用 tomlj 解析生成的 TOML，逐项确认字段落到了正确的段。
 */
var failures = 0

fun check(cond: Boolean, msg: String) {
    if (cond) println("ok   $msg") else { failures++; println("FAIL $msg") }
}

/** 官方 2.7.2 Config 顶层字段（easytier-core/src/config/toml.rs）。 */
val OFFICIAL_TOP = setOf(
    "netns", "hostname", "dns", "instance_name", "instance_id", "ipv4", "ipv6",
    "ipv6_public_addr_provider", "ipv6_public_addr_auto", "ipv6_public_addr_prefix",
    "dhcp", "dhcpv6", "network_identity", "listeners", "mapped_listeners", "exit_nodes",
    "peer", "proxy_network", "vpn_portal_config", "routes", "socks5_proxy",
    "port_forward", "secure_mode", "flags", "acl", "tcp_whitelist", "udp_whitelist",
    "stun_servers", "tcp_stun_servers", "stun_servers_v6", "credential_file", "managed_credentials", "source"
)

fun fullConfig() = ConfigState(
    networkName = "nas-net",
    secret = "s3cret",
    ipAddress = "10.144.144.5",
    ipPrefix = "24",
    instanceName = "orbit",
    hostname = "iqoo",
    dhcp = false,
    disableIpv6 = true,
    noTun = true,
    bindDevice = true,
    p2pOnly = true,
    lazyP2p = true,               // 激进 P2P 打开时不该输出
    aggressiveP2p = true,
    disableTcpHp = true,          // 同上
    disableUdpHp = true,
    disableSymHp = true,
    enableKcpProxy = true,
    disableKcpInput = true,
    enableQuicProxy = true,
    disableQuicInput = true,
    proxyForwardBySystem = true,
    relayAllRpc = true,
    exitNode = true,
    latencyFirst = true,
    multiThread = true,
    useSmoltcp = true,
    disableEncrypt = true,
    privateMode = true,
    acceptDns = true,
    mtu = "1300",
    socks5 = "1080",
    portForward = "udp://0.0.0.0:12345/10.126.126.1:23456",
    encryptAlgo = "aes-256-gcm",
    compression = "zstd",
    proxyNetworks = "192.168.1.0/24, 10.0.0.0/8->172.0.0.0/8",
    exitNodes = "10.144.144.6",
    nodes = listOf(
        PeerNode("tcp", "2001:db8::1", "11010"),
        PeerNode("udp", "peer.example.com", "11010")
    ),
    powerSaving = true
)

fun main() {
    // collectNetworkInfos 的 pbjson 字段及标准 camelCase 别名。
    for (sample in listOf(
        """{"my_node_info":{"peer_id":4294967295,"virtual_ipv4":{"network_length":20}}}""",
        """{"myNodeInfo":{"peerId":4294967295,"virtualIpv4":{"networkLength":20}}}"""
    )) {
        val node = JSONObject(sample).myNodeInfo()
        check(node?.peerId() == -1 && node.virtualIpv4()?.networkLength() == 20,
            "保留 uint32 peer_id 位模式与 IPv4 前缀 $sample")
    }
    val stats = JSONObject("""{"rx_bytes":"9007199254740993","txBytes":123,"latency_us":"4567"}""")
    check(stats.statLong("rx_bytes", "rxBytes") == 9007199254740993L &&
        stats.statLong("tx_bytes", "txBytes") == 123L, "精确读取字符串和数字流量计数")
    check(stats.statLong("latency_us", "latencyUs") == 4567L, "latency_us 保持微秒")


    // ── 1) 全开配置 ──
    val text = TomlUtils.buildToml(fullConfig())
    println("══════ generated toml ══════")
    println(text)
    println("════════════════════════════")

    val toml = Toml.parse(text)
    check(!toml.hasErrors(), "TOML 语法合法 ${toml.errors()}")
    if (toml.hasErrors()) { println("ABORT"); return }

    val top = toml.keySet().sorted()
    check(OFFICIAL_TOP.containsAll(top), "顶层只有官方 Config 字段: $top")

    val flags = toml.getTable("flags")
    check(flags != null, "存在 [flags] 段")

    if (flags != null) {
        fun b(k: String) = flags.getBoolean(k)
        fun s(k: String) = flags.get(k)
        check(b("enable_ipv6") == false, "disableIpv6 → flags.enable_ipv6 = false")
        check(b("enable_encryption") == false, "disableEncrypt → flags.enable_encryption = false")
        // 核心默认 bind_device = true，所以开启时不输出该键；只有"关闭"才写 false
        // （旧实现反过来，导致关掉开关后核心仍按默认 true 运行）。
        check(b("bind_device") == null, "bindDevice=true → 不输出 bind_device（核心默认 true）")
        check(b("need_p2p") == true, "aggressiveP2p → flags.need_p2p = true")
        check(!flags.contains("lazy_p2p"), "激进 P2P 时不输出 lazy_p2p")
        check(!flags.contains("disable_tcp_hole_punching"), "激进 P2P 时不输出 disable_tcp_*")
        check(b("no_tun") == true, "noTun → flags.no_tun")
        check(b("p2p_only") == true, "p2pOnly → flags.p2p_only")
        check(b("enable_kcp_proxy") == true, "enableKcpProxy → flags.enable_kcp_proxy")
        check(b("disable_kcp_input") == true, "disableKcpInput → flags.disable_kcp_input")
        check(b("enable_quic_proxy") == true, "enableQuicProxy → flags.enable_quic_proxy")
        check(b("disable_quic_input") == true, "disableQuicInput → flags.disable_quic_input")
        check(b("proxy_forward_by_system") == true, "proxyForwardBySystem → flags.proxy_forward_by_system")
        check(b("relay_all_peer_rpc") == true, "relayAllRpc → flags.relay_all_peer_rpc")
        check(b("enable_exit_node") == true, "exitNode → flags.enable_exit_node")
        check(b("latency_first") == true, "latencyFirst → flags.latency_first")
        check(b("multi_thread") == true, "multiThread → flags.multi_thread")
        check(b("use_smoltcp") == true, "useSmoltcp → flags.use_smoltcp")
        check(b("private_mode") == true, "privateMode → flags.private_mode")
        check(b("accept_dns") == true, "acceptDns → flags.accept_dns")
        check(b("disable_upnp") == true, "powerSaving → flags.disable_upnp")
        check(flags.getLong("mtu") == 1300L, "mtu 是整数 1300")
        check(s("encryption_algorithm") == "aes-256-gcm", "encryptAlgo → flags.encryption_algorithm")
        check(flags.getLong("data_compress_algo") == 2L, "compression=zstd → data_compress_algo = 2 (整数)")

        // 核心会 panic 的类型错误：所有 flags 值只能是 bool / long / string
        for (k in flags.keySet()) {
            val v = flags.get(k)
            check(v is Boolean || v is Long || v is String, "flags.$k 类型合法 (${v?.javaClass?.simpleName})")
        }
    }

    // 顶层不能有裸 flag
    val bareFlag = top.filter { it in flags?.keySet().orEmpty() }
    check(bareFlag.isEmpty(), "顶层没有裸 flag: $bareFlag")

    // 其它段
    check(toml.getString("instance_name") == "orbit", "instance_name")
    check(toml.getString("hostname") == "iqoo", "hostname")
    check(toml.getString("ipv4") == "10.144.144.5/24", "ipv4 带前缀")
    check(toml.getString("socks5_proxy") == "socks5://0.0.0.0:1080", "socks5 端口 → socks5_proxy URL")
    check(toml.getArray("exit_nodes")?.toList() == listOf("10.144.144.6"), "exitNodes → 顶层 exit_nodes 数组")

    val ident = toml.getTable("network_identity")
    check(ident?.getString("network_name") == "nas-net", "[network_identity] network_name")
    check(ident?.getString("network_secret") == "s3cret", "[network_identity] network_secret")

    val peers = toml.getArray("peer")
    check(peers?.size() == 2, "[[peer]] 两个节点")
    check(toml.getArray("peer")?.getTable(0)?.getString("uri") == "tcp://[2001:db8::1]:11010",
        "IPv6 peer 自动加方括号")
    check(toml.getArray("peer")?.getTable(1)?.getString("uri") == "udp://peer.example.com:11010",
        "第二个 peer 协议/端口正确")

    val proxies = toml.getArray("proxy_network")
    check(proxies?.size() == 2, "[[proxy_network]] 两条")
    check(proxies?.getTable(0)?.getString("cidr") == "192.168.1.0/24", "proxy_network.cidr")
    // 核心要求两侧前缀长度相等（Mapped CIDR must have the same network length as the original CIDR），
    // 所以样例用 /8 -> /8；前缀不等长会被生成器丢弃。
    check(proxies?.getTable(1)?.getString("mapped_cidr") == "172.0.0.0/8", "proxy_network.mapped_cidr (a->b)")

    val pf = toml.getArray("port_forward")?.getTable(0)
    check(pf?.getString("bind_addr") == "0.0.0.0:12345", "port_forward.bind_addr")
    check(pf?.getString("dst_addr") == "10.126.126.1:23456", "port_forward.dst_addr")
    check(pf?.getString("proto") == "udp", "port_forward.proto")

    // ── 2) 回读（官方格式 → ConfigState）──
    val back = TomlUtils.jsonToConfigState(TomlUtils.parseTomlToJson(text))
    check(back.disableIpv6, "回读 enable_ipv6=false → disableIpv6")
    check(back.disableEncrypt, "回读 enable_encryption=false → disableEncrypt")
    check(back.noTun, "回读 no_tun")
    check(back.bindDevice, "回读 bind_device=true → 开启")
    check(back.aggressiveP2p, "回读 need_p2p → aggressiveP2p")
    check(back.mtu == "1300", "回读 mtu")
    check(back.compression == "zstd", "回读 data_compress_algo=2 → zstd")
    check(back.socks5 == "1080", "回读 socks5_proxy → 端口")
    check(back.portForward == "udp://0.0.0.0:12345/10.126.126.1:23456", "回读 [[port_forward]] 三字段 → CLI 串")
    check(back.proxyNetworks == "192.168.1.0/24,10.0.0.0/8->172.0.0.0/8", "回读 [[proxy_network]] (${back.proxyNetworks})")
    check(back.exitNodes == "10.144.144.6", "回读 exit_nodes 数组")
    check(back.nodes.size == 2 && back.nodes[0].address == "[2001:db8::1]", "回读 peer 节点(${back.nodes})")

    // ── 3) 空服务器：不能生成 tcp:// 这种非法 URI ──
    val minimalText = TomlUtils.buildToml(
        ConfigState(networkName = "n", secret = "s", ipAddress = "10.144.144.5")
    )
    val minimal = Toml.parse(minimalText)
    check(!minimal.hasErrors(), "最小配置 TOML 合法")
    check(minimal.getArray("peer") == null, "无服务器时不生成 [[peer]]")
    check(!minimalText.contains("tcp://\""), "无空 uri")
    check(!minimalText.contains("ipv4 = \"/24\""), "无非法 ipv4 \"/24\"")

    val auto = TomlUtils.buildToml(fullConfig().copy(
        dhcp = true, dnsEnabled = true, dnsServer = "10.0.0.53", acceptDns = false
    ))
    val parsed = Toml.parse(auto)
    check(!parsed.hasErrors() && parsed.getBoolean("dhcp") == true && !parsed.contains("ipv4"),
        "DHCP 开启时忽略保留的静态 IP")
    check(!parsed.contains("dns") && !parsed.contains("flags.accept_dns"), "Android DNS 不写入核心 DNS 配置")
    val imported = TomlUtils.parseLenient(auto).state
    val restored = TomlUtils.jsonToConfigState(TomlUtils.parseTomlToJson(auto))
    check(listOf(imported, restored).all { it.dhcp && it.dnsEnabled && it.dnsServer == "10.0.0.53" },
        "两条导入路径都能恢复 DHCP 和 Orbit DNS 注释")
    val mixed = TomlUtils.parseLenient("ipv4 = \"10.0.0.1/24\"\ndhcp = true").state
    check(mixed.dhcp && mixed.ipAddress == "10.0.0.1", "仍能读取同时含 ipv4 和 dhcp 的旧配置")

    // ── 4) 旧格式（顶层裸 flag）仍能读 ──
    val legacy = """
        instance_name = "old"
        ipv4 = "10.144.144.5/24"
        disable_ipv6 = true
        no_tun = true
        need_p2p = true
        mtu = "1380"
        socks5 = "1080"

        [network_identity]
        network_name = "nas-net"
        network_secret = "s"

        [[peer]]
        uri = "tcp://1.2.3.4:11010"
    """.trimIndent()
    val old = TomlUtils.parseLenient(legacy)
    check(old.state.disableIpv6, "旧格式 disable_ipv6")
    check(old.state.noTun, "旧格式 no_tun")
    check(old.state.aggressiveP2p, "旧格式 need_p2p → aggressiveP2p")
    check(old.state.mtu == "1380", "旧格式 mtu")
    check(old.state.socks5 == "1080", "旧格式 socks5")
    check(old.state.nodes.size == 1, "旧格式 peer")

    // ── 5) 「需要 P2P」合并后 need_p2p 只出现一次 ──
    check(text.lines().count { it.trim().startsWith("need_p2p") } == 1, "need_p2p 只输出一次")

    // ── 6) 非激进 + 打洞开关：进 flags 且不被抑制 ──
    val relaxed = TomlUtils.buildToml(
        ConfigState(networkName = "n", secret = "s", aggressiveP2p = false,
            lazyP2p = true, disableTcpHp = true, disableUdpHp = true, disableSymHp = true)
    )
    val rt = Toml.parse(relaxed)
    val rf = rt.getTable("flags")
    check(rf?.getBoolean("lazy_p2p") == true, "非激进 → flags.lazy_p2p")
    check(rf?.getBoolean("disable_tcp_hole_punching") == true, "非激进 → flags.disable_tcp_hole_punching")
    check(rf?.getBoolean("disable_udp_hole_punching") == true, "非激进 → flags.disable_udp_hole_punching")
    check(rf?.getBoolean("disable_sym_hole_punching") == true, "非激进 → flags.disable_sym_hole_punching")
    check(rf?.contains("need_p2p") == false, "非激进 → 不输出 need_p2p")

    // ── 7) 官方格式经宽松导入（主导入路径 parseLenient）也要保住开关 ──
    val ls = TomlUtils.parseLenient(text).state
    check(ls.disableIpv6, "parseLenient: enable_ipv6=false → disableIpv6")
    check(ls.disableEncrypt, "parseLenient: enable_encryption=false → disableEncrypt")
    check(ls.noTun, "parseLenient: no_tun")
    check(ls.bindDevice, "parseLenient: bind_device")
    check(ls.aggressiveP2p, "parseLenient: need_p2p → aggressiveP2p")
    check(ls.p2pOnly, "parseLenient: p2p_only")
    check(ls.enableKcpProxy && ls.disableKcpInput && ls.enableQuicProxy && ls.disableQuicInput,
        "parseLenient: kcp/quic")
    check(ls.proxyForwardBySystem && ls.relayAllRpc && ls.exitNode, "parseLenient: proxy/rpc/exit")
    check(ls.latencyFirst && ls.multiThread && ls.useSmoltcp, "parseLenient: perf")
    check(ls.privateMode && ls.acceptDns, "parseLenient: security")
    check(ls.mtu == "1300", "parseLenient: mtu")
    check(ls.compression == "zstd", "parseLenient: data_compress_algo → zstd")
    check(ls.socks5 == "1080", "parseLenient: socks5_proxy → 端口")
    check(ls.portForward == "udp://0.0.0.0:12345/10.126.126.1:23456", "parseLenient: port_forward")
    check(ls.proxyNetworks == "192.168.1.0/24,10.0.0.0/8->172.0.0.0/8", "parseLenient: proxy_network (${ls.proxyNetworks})")
    check(ls.exitNodes == "10.144.144.6", "parseLenient: exit_nodes (${ls.exitNodes})")
    check(ls.powerSaving, "parseLenient: disable_upnp → powerSaving")
    check(ls.nodes.size == 2, "parseLenient: peers")

    // ── 8) 导入宽容化：IP 字段的各种「脏」写法都要认出来 ──
    // 背景：导入别人的配置时，最常见的是值后面跟 # 注释、键名不叫 ipv4、缺 /prefix。
    fun ipOf(toml: String): Pair<String, String> {
        val st = TomlUtils.parseLenient(toml).state
        return st.ipAddress to st.ipPrefix
    }
    run {
        val (ip1, p1) = ipOf(
            """
            [network_identity]
            network_name = "n"
            network_secret = "s"
            ipv4 = "10.144.144.5/24" # 家里这台
            """.trimIndent()
        )
        check(ip1 == "10.144.144.5" && p1 == "24", "lenient ipv4 + 行内注释 (${ip1}/${p1})")
    }
    run {
        val (ip2, p2) = ipOf("[network_identity]\nip = 10.144.144.6")
        check(ip2 == "10.144.144.6" && p2 == "24", "lenient 键名 ip + 无前缀回落 (${ip2}/${p2})")
    }
    run {
        val (ip3, p3) = ipOf("[network_identity]\nipv4_address = '10.0.0.5/16'")
        check(ip3 == "10.0.0.5" && p3 == "16", "lenient ipv4_address + 单引号 (${ip3}/${p3})")
    }
    run {
        val (ip4, p4) = ipOf("ipv4 = \"10.1.1.1/24,10.1.1.2/24\"")
        check(ip4 == "10.1.1.1" && p4 == "24", "lenient 多地址取首个 (${ip4}/${p4})")
    }
    run {
        val (ip5, p5) = ipOf("ipv4 = 192.168.9.9")
        check(ip5 == "192.168.9.9" && p5 == "24", "lenient 裸值无引号 (${ip5}/${p5})")
    }
    run {
        val (ip6, _) = ipOf("ipv6 = \"fd00::5/64\"")
        // 兜底逻辑会给空 IP 填默认值，所以这里判定的重点是「IPv6 地址没被塞进 IPv4 栏」，
        // 而不是「IP 栏必须为空」。
        check(!ip6.contains("::") && ip6 != "fd00::5", "lenient 纯 IPv6 不污染 IP 栏 (${ip6})")
    }
    run {
        val st = TomlUtils.parseLenient("dhcp = true # 自动").state
        check(st.dhcp, "lenient 布尔值带注释 → true")
    }

    // ── 9) 真实样本：用户分享的「不标准」JSON（ip / prefix 都是空串）——
    //        要求：字段全部要能进，本地 IP 用兜底值补上并给出提示。
    run {
        val userJson = """
            {"networkName":"nas-net","secret":"0e8f6dd53780c5fbe801165b3c9f6484","server":"74.82.201.241","port":"11011","ip":"","prefix":"","instanceName":"iqoo","hostname":"","dhcp":false,"disableIpv6":false,"noTun":false,"bindDevice":"","disableP2p":false,"p2pOnly":false,"lazyP2p":false,"aggressiveP2p":true,"disableTcpHp":false,"disableUdpHp":false,"disableSymHp":false,"enableKcpProxy":false,"disableKcpInput":false,"enableQuicProxy":false,"disableQuicInput":false,"proxyForwardBySystem":false,"relayAllRpc":false,"exitNode":false,"latencyFirst":false,"multiThread":false,"useSmoltcp":false,"mtu":"","disableEncrypt":false,"privateMode":false,"acceptDns":false,"socks5":"","portForward":"","encryptAlgo":"","compression":"","proxyNetworks":"","exitNodes":"","dnsServer":"10.144.144.1","dnsEnabled":false,"extraServers":["tcp://[2607:8700:3400:da5a::2]:11011"],"nodes":[{"protocol":"tcp","address":"74.82.201.241","port":"11011"},{"protocol":"tcp","address":"[2607:8700:3400:da5a::2]","port":"11011"}],"powerSaving":false,"memoryLimit":"standard"}
        """.trimIndent()
        val res = TomlUtils.parseLenient(userJson)
        check(res.state.networkName == "nas-net", "user JSON: networkName (${res.state.networkName})")
        check(res.state.secret.isNotEmpty(), "user JSON: secret")
        check(res.state.server == "74.82.201.241", "user JSON: server (${res.state.server})")
        check(res.state.port == "11011", "user JSON: port (${res.state.port})")
        check(res.state.nodes.size == 2, "user JSON: nodes 两个地址 (${res.state.nodes.size})")
        check(res.state.instanceName == "iqoo", "user JSON: instanceName")
        check(res.state.dnsServer == "10.144.144.1", "user JSON: dnsServer (${res.state.dnsServer})")
        check(res.state.aggressiveP2p, "user JSON: aggressiveP2p")
        check(res.state.dhcp, "user JSON: 空 IP → 自动开启 DHCP")
        check(res.state.ipAddress.isBlank(), "user JSON: IP 留空交给 DHCP (${res.state.ipAddress})")
        check(
            res.warnings.any { it.contains("DHCP") },
            "user JSON: 兜底要有提示（实际 warnings=${res.warnings}）"
        )
    }

    // ── 10) 配置生成的健壮性（本次审查新增）──
    run {
        // 主机位非零的 CIDR：核心 cidr::Ipv4Cidr 会拒绝整份配置，必须归一化
        val st = ConfigState(proxyNetworks = "192.168.1.5/24", routes = "10.1.2.3/8")
        val toml = TomlUtils.buildToml(st)
        val doc = Toml.parse(toml)
        check(!doc.hasErrors(), "CIDR 归一化后 TOML 合法")
        val pn = doc.getArray("proxy_network")
        val cidr = pn?.getTable(0)?.getString("cidr") ?: ""
        check(cidr == "192.168.1.0/24", "主机位清零: 192.168.1.5/24 -> $cidr")
        check(toml.contains("10.0.0.0/8"), "routes 主机位清零: 10.1.2.3/8 -> 10.0.0.0/8")

        // 非法 CIDR 必须被丢掉而不是原样写进配置
        val st2 = ConfigState(proxyNetworks = "999.1.1.1/24", routes = "not-a-cidr")
        val toml2 = TomlUtils.buildToml(st2)
        check(!toml2.contains("999.1.1.1"), "非法 proxy_network 被丢弃")
        check(!toml2.contains("not-a-cidr"), "非法 routes 被丢弃")

        // 含换行/制表/控制字符的 secret：TOML basic string 不允许裸控制字符
        val st3 = ConfigState(secret = "a\nb\tc\u0001d\"e\\\\f")
        val toml3 = TomlUtils.buildToml(st3)
        check(!Toml.parse(toml3).hasErrors(), "控制字符已转义，TOML 仍合法")
        val back = Toml.parse(toml3).getTable("network_identity")?.getString("network_secret")
        check(back == "a\nb\tc\u0001d\"e\\\\f", "控制字符往返一致")

        // socks5：纯端口 → 0.0.0.0:port；host:port 保留 host；越界丢弃
        check(
            TomlUtils.buildToml(ConfigState(socks5 = "1080")).contains("socks5://0.0.0.0:1080"),
            "socks5 纯端口 1080"
        )
        check(
            TomlUtils.buildToml(ConfigState(socks5 = "192.168.1.5:1080"))
                .contains("socks5://192.168.1.5:1080"),
            "socks5 host:port 保留 host"
        )
        check(
            !TomlUtils.buildToml(ConfigState(socks5 = "192.168.1.5:1080")).contains("12341080"),
            "socks5 不再把所有数字拼成端口"
        )
        check(
            !TomlUtils.buildToml(ConfigState(socks5 = "65536")).contains("socks5_proxy"),
            "socks5 越界端口被丢弃"
        )

        // U+007F(DEL) 也必须转义：旧条件只覆盖 0x00-0x1F
        val tomlDel = TomlUtils.buildToml(ConfigState(secret = "del\u007fchar"))
        check(!Toml.parse(tomlDel).hasErrors(), "DEL(U+007F) 已转义")

        // exit_nodes 前导零：核心 IpAddr 拒绝 010.0.0.1，必须丢弃而不是原样写出
        val tomlExit = TomlUtils.buildToml(ConfigState(exitNodes = "010.0.0.1, 10.1.1.1"))
        check(!tomlExit.contains("010.0.0.1"), "exit_nodes 前导零被丢弃")
        check(tomlExit.contains("10.1.1.1"), "exit_nodes 合法地址保留")

        // multi_thread 关闭必须显式写 false（核心默认 true）
        val st5 = ConfigState(multiThread = false)
        check(TomlUtils.buildToml(st5).contains("multi_thread = false"), "multi_thread=false 会写进 flags")

        // 门户启用但没有私钥 -> 整个 [vpn_portal_config] 段不输出（不再偷偷生成随机 key）
        val st6 = ConfigState(vpnPortalEnabled = true, vpnPortalPrivateKey = "", vpnPortalListen = "0.0.0.0:51820")
        check(!TomlUtils.buildToml(st6).contains("[vpn_portal_config]"), "缺私钥时不输出门户段")
    }

    println()
    if (failures == 0) println("ALL CHECKS PASSED") else println("FAILURES: $failures")
}
