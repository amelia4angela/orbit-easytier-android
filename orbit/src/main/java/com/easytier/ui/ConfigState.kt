package com.easytier.ui

/**
 * A single server node (peer) entry edited in the config form.
 * [protocol] is "tcp" or "udp"; [address] keeps IPv6 brackets as typed.
 */
data class PeerNode(
    val protocol: String = "tcp",   // tcp | udp
    val address: String = "",
    val port: String = ""
)

/**
 * UI state for all config form fields.
 * Mirrors the fields in MainActivity's existing XML layout.
 * Used by Compose to read/write values without touching Android Views.
 */
data class ConfigState(
    // Primary fields
    val networkName: String = "",
    val secret: String = "",
    val server: String = "",
    val port: String = "",
    val ipAddress: String = "",
    val ipPrefix: String = "",

    // Instance identity
    val instanceName: String = "",
    val hostname: String = "",

    // Network
    val dhcp: Boolean = false,
    val disableIpv6: Boolean = false,
    val noTun: Boolean = false,

    /**
     * 自动获取公网 IPv6 地址。
     *
     * 对应官方 **顶层** key `ipv6_public_addr_auto`（不是 `[flags]` —— 见
     * easytier-core/src/config/toml.rs:424，它和 ipv4/ipv6/dhcp 同级）。
     * 开了以后核心自己探测本机公网 IPv6 并作为 P2P 直连地址，不用手填。
     */
    val ipv6PublicAddrAuto: Boolean = false,

    // P2P
    val disableP2p: Boolean = false,
    val p2pOnly: Boolean = false,
    val lazyP2p: Boolean = false,
    /**
     * 激进 P2P（默认开启）：生成 `[flags] need_p2p = true`，且不输出
     * `lazy_p2p` / `disable_*_hole_punching` —— 即立即并发打洞，
     * 宁可直连失败也不默默走中继。
     *
     * 原来的独立「需要 P2P」开关已合并到这里（两者映射的都是 need_p2p）。
     */
    val aggressiveP2p: Boolean = true,

    // NAT / Hole Punch
    val disableTcpHp: Boolean = false,
    val disableUdpHp: Boolean = false,
    val disableSymHp: Boolean = false,
    /**
     * 禁用 UPnP。核心字段 `[flags] disable_upnp`（默认 false）。
     * 省电模式过去会顺带注入这个开关，现在拆成独立项：两者任一开启都会输出，
     * 但用户能在不牺牲省电的情况下单独控制它。
     */
    val disableUpnp: Boolean = false,

    // Proxy / KCP / QUIC
    val enableKcpProxy: Boolean = false,
    val disableKcpInput: Boolean = false,
    val enableQuicProxy: Boolean = false,
    val disableQuicInput: Boolean = false,
    val proxyForwardBySystem: Boolean = false,
    val relayAllRpc: Boolean = false,
    /** UDP 广播中继。核心字段 `[flags] enable_udp_broadcast_relay`（默认 false）。 */
    val udpBroadcastRelay: Boolean = false,
    val exitNode: Boolean = false,

    // Performance
    val latencyFirst: Boolean = false,
    // 默认 true = 与核心默认一致。改成显式写 multi_thread=false 之后，这个默认值
    // 决定了「从没碰过开关的用户」是单线程还是多线程 —— 必须是 true，否则所有历史
    // 配置在下次保存时都会被静默降级成单线程核心。
    val multiThread: Boolean = true,
    /**
     * UDP 前向纠错 —— 官方 `[flags] enable_udp_fec`（默认 false）。
     *
     * 在 UDP 对等连接上双向启用纠错，**仅需一端开启**。
     * 丢包链路上冗余包可当场恢复丢失数据，明显降低有效丢包（实测 25-35% → 3-10%）。
     * 代价是上行流量增加（冗余包）。
     */
    val enableUdpFec: Boolean = false,
    val useSmoltcp: Boolean = false,

    // Security
    val disableEncrypt: Boolean = false,
    val privateMode: Boolean = false,
    val acceptDns: Boolean = false,

    /**
     * 不转发数据 —— 官方 `[flags] disable_relay_data`（common.proto field 41）。
     *
     * 关掉后本节点不再替其他节点中继数据包，只收发自己的流量。
     * 用在流量受限的链路上（手机热点、按量计费的卡），避免被当成公共中继节点。
     */
    val disableRelayData: Boolean = false,

    // Extra text fields
    /**
     * 仅使用物理网卡 → 核心 `[flags] bind_device`（proto 第 17 行，**默认 true**）。
     *
     * 旧实现把它当字符串，用哨兵 `"auto"` 表示开、空串表示关；但输出侧只在"开"时写
     * `bind_device = "true"`，关的时候什么都不写 —— 核心于是仍用默认 true，**根本关不掉**。
     * 改成布尔后如实反映核心默认值，且关的时候显式写 false。
     */
    val bindDevice: Boolean = true,
    val mtu: String = "",
    val socks5: String = "",
    /** 旧的单条端口转发（`proto://bind/dst`）。仅用于读取老配置，新数据走 [portForwards]。 */
    val portForward: String = "",
    /**
     * 端口转发列表，每条 `proto://bind/dst`。
     * 官方 TOML 支持多个 `[[port_forward]]` 段，所以这里用列表；
     * 旧配置的 [portForward] 会在读取时迁移进本字段的第一条。
     */
    val portForwards: List<String> = emptyList(),
    val encryptAlgo: String = "",
    val compression: String = "",
    val proxyNetworks: String = "",
    val exitNodes: String = "",
    /**
     * 监听地址，逗号/换行分隔，例如 `tcp://0.0.0.0:11010, udp://0.0.0.0:11010`。
     *
     * 对应官方 TOML 顶层 `listeners`（`Option<Vec<url::Url>>`）。留空 = 用核心默认
     * （自动选端口监听全部网卡）。填了之后核心只监听这里列出的地址。
     */
    val listeners: String = "",
    /**
     * WireGuard 门户（官方 TOML `vpn_portal_config`）—— 让不支持 EasyTier 的设备
     * （手机、路由、电脑）用标准 WireGuard 客户端接入本网络。
     *
     * 开启后本机变成 WireGuard 服务端，客户端连上来就能访问整个虚拟网络。
     */
    val vpnPortalEnabled: Boolean = false,
    /** WireGuard 监听地址，必须 host:port。默认 11013 避开 EasyTier 自己的 11010-11012。 */
    val vpnPortalListen: String = "0.0.0.0:11013",
    /**
     * WireGuard 服务端私钥（base64，44 字符）。
     *
     * 与 network_secret 同理：官方 TOML 就是明文，脱敏会破坏互操作性，所以这里也不打码。
     * 留空时核心会自己生成一对密钥。
     */
    val vpnPortalPrivateKey: String = "",
    /**
     * 旧的多行客户端文本（每行 `名称, 虚拟IP/前缀`）。仅用于读取老配置，
     * 新数据走 [vpnPortalClientList]。
     */
    val vpnPortalClients: String = "",
    /**
     * WireGuard 客户端列表，每项 `名称, 虚拟IP/前缀`，例如 `my-phone, 10.14.14.10/24`。
     *
     * 对应官方 `[[vpn_portal_config.clients]]`（name / virtual_ip / groups）。
     *
     * **前缀长度就是门户的子网网段**：官方 2.7.1 已废弃单独的
     * `vpn_portal_client_network_addr` / `_len`（api_manage.proto 标 deprecated），
     * 改成把掩码写进每个客户端的 CIDR 里，且不带 `/` 会被核心直接拒绝：
     * `expected NAME=CIDR, for example alice=10.144.0.5/16`。
     */
    val vpnPortalClientList: List<String> = emptyList(),
    /**
     * ACL 的 TOML 片段 —— 现在只作为**持久化载体**，不再由用户直接编辑。
     *
     * 真源是下面的 [aclConfig]（结构化模型），保存时由 AclToml.toToml() 生成
     * 这个字段；加载时由 AclToml.parse() 反向填充 aclConfig。
     *
     * 保留这个字段而不是直接序列化 aclConfig 进 JSON，原因有二：
     *  1. 老配置（此版本之前用户手写的 TOML）必须能原样读出来
     *  2. 万一解析失败，原文要能完整保存在磁盘上 —— 绝不能因为 App 看不懂
     *     就把用户的规则清空
     *
     * 格式（枚举值用数字，这是核心的 serde 要求，不是字符串）：
     * ```
     * [[acl.acl_v1.chains]]
     * name = "protect"
     * chain_type = 1        # Inbound
     * enabled = true
     * default_action = 2    # Drop
     *
     * [[acl.acl_v1.chains.rules]]
     * name = "allow-lan"
     * action = 1            # Allow
     * protocol = 5          # Any
     * source_ips = ["10.144.144.0/24"]
     * enabled = true
     * ```
     */
    val aclToml: String = "",
    /**
     * ACL 的结构化配置 —— 这是**唯一真源**，UI 直接编辑它。
     *
     * 加载时从 [aclToml] 解析得到；保存时序列化回 [aclToml]，
     * 于是 TomlUtils.buildToml 的嵌入逻辑一行都不用改。
     */
    val aclConfig: AclConfig = AclConfig(),
    /**
     * [aclToml] 里有内容但解析失败。
     *
     * 为 true 时 UI 必须提示用户「检测到无法解析的旧配置」，
     * 且保存时**原样保留 aclToml**，不允许用具空的结构化配置覆盖掉它。
     * 这是防止数据丢失的最后一道闸。
     */
    val aclParseFailed: Boolean = false,
    /**
     * 静态路由，逗号/换行分隔的 IPv4 CIDR，例如 `192.168.100.0/24, 10.20.0.0/16`。
     *
     * 对应官方 TOML 顶层 `routes`（`Option<Vec<cidr::Ipv4Cidr>>`）。这些网段会被
     * 通告进虚拟网络，其他节点能通过本机访问到。
     */
    val routes: String = "",
    // Custom DNS server pushed to the TUN interface (empty = system DNS).
    // Pre-filled with the usual EasyTier gateway; stored configs keep their own value.
    val dnsServer: String = "10.144.144.1",
    val dnsEnabled: Boolean = false,
    // Additional peer URIs (e.g. tcp://host:port), beyond the main server+port
    val extraServers: List<String> = emptyList(),
    // Structured server node list (primary UI). Legacy server/port/extraServers
    // above are kept in sync for older code paths.
    val nodes: List<PeerNode> = emptyList(),

    // ── 运行时调节（随配置持久化，MainActivity 会镜像到 SharedPreferences）──
    /** 省电模式：后台/熄屏时降低状态轮询与通知刷新频率，并给 EasyTier 注入省电 flags。 */
    val powerSaving: Boolean = false,
    /** 内存限制档位："standard" | "strict" | "off"（见 RuntimeTuning）。 */
    val memoryLimit: String = "standard"
)
