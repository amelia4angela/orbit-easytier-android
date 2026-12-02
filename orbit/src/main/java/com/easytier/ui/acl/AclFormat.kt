/*
 * ACL 的格式化与校验工具（纯 Kotlin，可单测）。
 *
 * 校验放在这里而不是散在 UI 里，原因：ACL 配错的后果是「静默不生效」——
 * 端口写成 "80-abc"、引用了不存在的组，核心都只是不匹配，不报错。
 * 用户会以为规则起作用了，实际流量照常通过。所以保存前必须拦住。
 */
package com.easytier.ui.acl

import com.easytier.ui.AclAction
import com.easytier.ui.AclChain
import com.easytier.ui.AclChainType
import com.easytier.ui.AclRule
import com.easytier.ui.T

/** 逗号/中文逗号/换行分隔 → 列表。 */
internal fun splitCsv(raw: String): List<String> =
    raw.split(',', '，', '\n').map { it.trim() }.filter { it.isNotEmpty() }

/** 列表 → 逗号分隔文本。 */
internal fun joinCsv(values: List<String>): String = values.joinToString(", ")

private val PORT_RE = Regex("""^\d{1,5}(-\d{1,5})?$""")
private val IPV4_RE = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
private val IPV6ISH_RE = Regex("""^[0-9a-fA-F:]+$""")

private fun isValidPort(s: String): Boolean {
    if (!PORT_RE.matches(s)) return false
    // 范围要保证 start <= end，且都在 0-65535
    val parts = s.split('-')
    val nums = parts.mapNotNull { it.toIntOrNull() }
    if (nums.size != parts.size) return false
    if (nums.any { it !in 0..65535 }) return false
    if (nums.size == 2 && nums[0] > nums[1]) return false
    return true
}

/**
 * 校验 IP / CIDR。
 *
 * **必须校验主机位为 0**：核心用 `cidr` 0.3.2 的 `IpCidr::from_str` 解析
 * （`processor.rs:862`），它对非零主机位返回 `InvalidHostPart`。而 ACL 编译时
 * 用的是 `filter_map`（`processor.rs:802`）—— 解析失败就被**静默丢弃**：
 *
 *     let src_ip_ranges = rule.source_ips.iter()
 *         .filter_map(|x| convert_ip_inet_to_cidr(x))
 *         .collect();
 *
 * 而匹配逻辑是 `if !rule.src_ip_ranges.is_empty() { ... }`，所以一旦全部条目
 * 都被丢弃，这条规则就**不再限制来源，匹配所有流量**。
 *
 * 也就是说用户写 `192.168.1.5/24`（很自然的笔误，想表达「这个子网」）会被核心
 * 当成「不限来源」：action=Allow 时放行了所有来源，action=Drop 时直接断网，
 * 而且 `--check-config` 与 `PatchConfig` 的 `acl.build()` **都不会报错**
 * （build() 只校验白名单端口，见 config/peers.rs:196）。
 *
 * 所以这道校验是唯一防线，必须拦住主机位非零的写法，并提示改成网络地址或 /32。
 */
private fun isValidIp(s: String): Boolean {
    val addr = s.substringBefore('/')
    val hasPrefix = s.contains('/')
    val prefix = if (hasPrefix) s.substringAfter('/').toIntOrNull() ?: return false else null

    if (addr.contains(':')) {
        // IPv6
        val bytes = ipv6ToBytes(addr) ?: return false
        if (prefix == null) return true
        if (prefix !in 0..128) return false
        return hostBitsZero(bytes, prefix)
    }

    // IPv4
    if (!IPV4_RE.matches(addr)) return false
    val octets = addr.split('.').map { it.toIntOrNull() ?: return false }
    if (octets.any { it > 255 }) return false
    if (prefix == null) return true          // 裸 IP 等价 /32
    if (prefix !in 0..32) return false
    return hostBitsZero(octets.map { it.toByte() }.toByteArray(), prefix)
}

/** 前缀之后（主机部分）的位是否全为 0。 */
private fun hostBitsZero(bytes: ByteArray, prefix: Int): Boolean {
    val totalBits = bytes.size * 8
    for (i in 0 until totalBits) {
        if (i < prefix) continue
        val byteIndex = i / 8
        val bitIndex = 7 - (i % 8)
        val bit = (bytes[byteIndex].toInt() shr bitIndex) and 1
        if (bit != 0) return false
    }
    return true
}

/**
 * 最小 IPv6 字面量解析（不做 DNS 查询，不像 InetAddress.getByName 那样可能阻塞）。
 * 支持 `::` 压缩与标准 8 组十六进制。失败返回 null。
 */
private fun ipv6ToBytes(input: String): ByteArray? {
    if (input.isEmpty()) return null
    // 不允许内嵌 IPv4（ACL 里几乎用不到，且会让实现复杂化）
    if (input.contains('.')) return null

    val doubleColon = input.indexOf("::")
    val headPart: List<String>
    val tailPart: List<String>
    if (doubleColon >= 0) {
        if (input.indexOf("::", doubleColon + 1) >= 0) return null   // 多个 ::
        val head = input.substring(0, doubleColon)
        val tail = input.substring(doubleColon + 2)
        headPart = if (head.isEmpty()) emptyList() else head.split(':')
        tailPart = if (tail.isEmpty()) emptyList() else tail.split(':')
        if (headPart.size + tailPart.size > 7) return null
    } else {
        headPart = input.split(':')
        tailPart = emptyList()
        if (headPart.size != 8) return null
    }

    val groups = mutableListOf<String>()
    groups.addAll(headPart)
    if (doubleColon >= 0) {
        val fill = 8 - (headPart.size + tailPart.size)
        repeat(fill) { groups.add("0") }
        groups.addAll(tailPart)
    }
    if (groups.size != 8) return null

    val out = ByteArray(16)
    groups.forEachIndexed { i, g ->
        if (g.isEmpty() || g.length > 4) return null
        if (!g.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }) return null
        val v = g.toIntOrNull(16) ?: return null
        out[i * 2] = ((v shr 8) and 0xFF).toByte()
        out[i * 2 + 1] = (v and 0xFF).toByte()
    }
    return out
}

/**
 * 校验一条规则。返回 null 表示通过，否则返回给用户看的中文/英文错误。
 *
 * [availableGroups] 是本机**已声明**的组名。引用未声明的组时核心会静默忽略
 * （`peer_acl_groups` 只保留 `members` 里且存在于 `declares` 的名字），
 * 所以这里必须拦住。
 */
internal fun validateAclRule(
    rule: AclRule,
    availableGroups: List<String>,
    langZh: Boolean,
): String? {
    if (rule.name.isBlank() && rule.isBlank) {
        return T("规则名称为空，且没有任何匹配条件", "Rule has no name and no match conditions", langZh)
    }
    if (rule.name.isBlank()) {
        return T("请填写规则名称", "Rule name is required", langZh)
    }
    rule.ports.firstOrNull { !isValidPort(it) }?.let {
        return T("端口格式不对：$it", "Invalid port: $it", langZh)
    }
    rule.sourcePorts.firstOrNull { !isValidPort(it) }?.let {
        return T("源端口格式不对：$it", "Invalid source port: $it", langZh)
    }
    rule.sourceIps.firstOrNull { !isValidIp(it) }?.let {
        return T(
            "源 IP 无效：$it —— 网段的主机位必须为 0（如 10.0.0.0/24；单机请写 10.0.0.5/32）",
            "Invalid source IP: $it — host bits must be zero (use 10.0.0.0/24, or 10.0.0.5/32 for a single host)",
            langZh
        )
    }
    rule.destinationIps.firstOrNull { !isValidIp(it) }?.let {
        return T(
            "目标 IP 无效：$it —— 网段的主机位必须为 0（如 10.0.0.0/24；单机请写 10.0.0.5/32）",
            "Invalid destination IP: $it — host bits must be zero (use 10.0.0.0/24, or 10.0.0.5/32 for a single host)",
            langZh
        )
    }
    if (rule.priority !in 0..65535) {
        return T("优先级需在 0-65535", "Priority must be 0-65535", langZh)
    }
    if (rule.rateLimit < 0 || rule.burstLimit < 0) {
        return T("限速不能为负数", "Rate limits cannot be negative", langZh)
    }
    rule.sourceGroups.firstOrNull { it !in availableGroups }?.let {
        return T("源组「$it」未声明，请先在组管理里添加", "Source group \"$it\" is not declared", langZh)
    }
    rule.destinationGroups.firstOrNull { it !in availableGroups }?.let {
        return T("目标组「$it」未声明，请先在组管理里添加", "Destination group \"$it\" is not declared", langZh)
    }
    return null
}

/** 校验一条链。 */
internal fun validateAclChain(chain: AclChain, langZh: Boolean): String? {
    if (chain.name.isBlank()) {
        return T("请填写链名称", "Chain name is required", langZh)
    }
    if (chain.chainType !in AclChainType.selectable) {
        return T("链类型无效", "Invalid chain type", langZh)
    }
    if (chain.defaultAction !in AclAction.selectable) {
        return T("默认动作无效", "Invalid default action", langZh)
    }
    return null
}

/** 危险配置需要二次确认（默认拒绝 + 无启用的放行规则 = 断网）。 */
internal fun chainNeedsConfirm(chain: AclChain): Boolean = chain.isDangerous
