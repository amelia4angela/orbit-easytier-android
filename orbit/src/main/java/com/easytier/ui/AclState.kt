/*
 * 访问控制（ACL）的结构化数据模型 —— 与 easytier-proto/proto/acl.proto 一一对应。
 *
 * 为什么要有这套模型：ACL 原来是一个原始 TOML 文本框，用户要手写
 *
 *     [[acl.acl_v1.chains]]
 *     chain_type = 1
 *     default_action = 2
 *     [[acl.acl_v1.chains.rules]]
 *     action = 1
 *     protocol = 5
 *
 * 而 TOML 里的枚举是**整数**（见 easytier-core/src/config/toml.rs 的
 * test_acl_toml_rule_uses_defaults_for_omitted_fields 断言）。写错一个数字
 * 不会报错，只是静默不生效 —— 这种地方必须用下拉框而不是文本框。
 *
 * 默认值的选择依据：
 *  - proto 的零值（Protocol.Unspecified=0 / Action.Noop=0）在语义上是"没设置"，
 *    当默认值会让规则看起来存在但永不匹配，所以默认取有意义的值：
 *    protocol = Any(5)、action = Allow(1)。
 *  - chainType 默认 Inbound(1)：最常用的场景是"谁能访问我"。
 *  - defaultAction 默认 Allow(1) 而非 Drop(2)：ACL 在内核层 DROP，
 *    默认拒绝且没写允许规则会让设备直接断网，且症状和"节点连不上"一模一样，
 *    用户根本猜不到是 ACL 干的。想收紧时显式改 Drop，改的时候给红字警告。
 */
package com.easytier.ui

/** ACL 协议（acl.proto 的 `enum Protocol`）。值必须与 proto 一致。 */
object AclProtocol {
    const val UNSPECIFIED = 0
    const val TCP = 1
    const val UDP = 2
    const val ICMP = 3
    const val ICMPV6 = 4
    const val ANY = 5

    /** 下拉框选项顺序：把常用的放前面，Unspecified 不暴露给用户。 */
    val selectable = listOf(ANY, TCP, UDP, ICMP, ICMPV6)
}

/** ACL 动作（acl.proto 的 `enum Action`）。 */
object AclAction {
    const val NOOP = 0
    const val ALLOW = 1
    const val DROP = 2

    /**
     * 规则和链的默认动作可选项。
     * Noop 不暴露 —— 它等价于"这条规则什么也不做"，在 UI 里出现只会让人困惑。
     */
    val selectable = listOf(ALLOW, DROP)
}

/** 链类型（acl.proto 的 `enum ChainType`）。 */
object AclChainType {
    const val UNSPECIFIED = 0
    const val INBOUND = 1   // 发往本机
    const val OUTBOUND = 2  // 从本机发出
    const val FORWARD = 3   // 子网代理转发

    val selectable = listOf(INBOUND, OUTBOUND, FORWARD)
}

/**
 * 单条 ACL 规则（acl.proto 的 `message Rule`，15 个字段）。
 *
 * 列表型字段（ports / sourceIps / ...）在 TOML 里是字符串数组，
 * 元素可以是单个值也可以带范围（如 "80"、"8000-8100"、"10.0.0.0/24"）。
 */
data class AclRule(
    val name: String = "",
    val description: String = "",
    val enabled: Boolean = true,
    /** 0-65535，数值越大优先级越高。 */
    val priority: Int = 0,
    val protocol: Int = AclProtocol.ANY,
    val ports: List<String> = emptyList(),
    val sourceIps: List<String> = emptyList(),
    val destinationIps: List<String> = emptyList(),
    val sourcePorts: List<String> = emptyList(),
    val sourceGroups: List<String> = emptyList(),
    val destinationGroups: List<String> = emptyList(),
    val action: Int = AclAction.ALLOW,
    /** 每秒包数上限，0 = 不限速。 */
    val rateLimit: Int = 0,
    /** 突发允许量，0 = 不限制。 */
    val burstLimit: Int = 0,
    /** 连接跟踪：开启后已建立的连接不再逐包匹配规则。 */
    val stateful: Boolean = false,
) {
    /** 是不是"什么都没填"的空规则 —— 用于跳过生成，避免产出无效 TOML。 */
    val isBlank: Boolean
        get() = name.isBlank() && sourceIps.isEmpty() && destinationIps.isEmpty() &&
            ports.isEmpty() && sourcePorts.isEmpty() &&
            sourceGroups.isEmpty() && destinationGroups.isEmpty()
}

/** 一条链（acl.proto 的 `message Chain`）。 */
data class AclChain(
    val name: String = "",
    val description: String = "",
    val enabled: Boolean = true,
    val chainType: Int = AclChainType.INBOUND,
    /**
     * 链内所有规则都不匹配时的动作。
     * 默认 Allow —— 见文件头注释，默认 Drop 会让设备断网且难以归因。
     */
    val defaultAction: Int = AclAction.ALLOW,
    val rules: List<AclRule> = emptyList(),
) {
    /** 有规则时，链内是否至少有一条 Allow —— 用于 defaultAction=Drop 的安全检查。 */
    val hasAllowRule: Boolean
        get() = rules.any { it.enabled && it.action == AclAction.ALLOW }

    /**
     * 危险配置：默认拒绝但没有任何放行规则。
     * 这种情况下链会拦掉所有流量，设备直接断网。
     */
    val isDangerous: Boolean
        get() = defaultAction == AclAction.DROP && !hasAllowRule
}

/** 组声明（acl.proto 的 `message GroupIdentity`）。 */
data class AclGroupDeclare(
    val groupName: String = "",
    val groupSecret: String = "",
)

/** 组信息（acl.proto 的 `message GroupInfo`）。 */
data class AclGroup(
    val members: List<String> = emptyList(),
    val declares: List<AclGroupDeclare> = emptyList(),
) {
    val isEmpty: Boolean
        get() = members.isEmpty() && declares.all { it.groupName.isBlank() }
}

/**
 * 整个 ACL 配置（acl.proto 的 `message Acl` → `AclV1`）。
 *
 * 注意：这个类**不直接持有** ConfigState.aclToml。持久化仍然由 aclToml 承担，
 * 保存时由 AclToml.toToml() 生成片段填回去，TomlUtils.buildToml 一行都不用改。
 */
data class AclConfig(
    val enabled: Boolean = false,
    val chains: List<AclChain> = emptyList(),
    val group: AclGroup = AclGroup(),
) {
    val isEmpty: Boolean
        get() = chains.isEmpty() && group.isEmpty

    /**
     * 生成 TOML 时是否需要输出内容。
     *
     * **必须把 group 也算进来**：GroupInfo 可以独立于 chains 存在（先声明组、后写规则是
     * 常见顺序）。早先这里只判 chains.isNotEmpty()，导致「只声明了组还没建链」时
     * toToml() 直接返回空串，组被静默丢弃 —— 已经踩过一次，由 AclCoreSampleWriterTest
     * 生成的 05-group-only 样例发现（那个文件里 ACL 段是空的）。
     */
    val hasContent: Boolean
        get() = enabled && (chains.isNotEmpty() || !group.isEmpty)

    /** 所有链里所有"危险配置"的链名，保存前用来弹二次确认。 */
    val dangerousChains: List<String>
        get() = chains.filter { it.enabled && it.isDangerous }.map { it.name }
}
