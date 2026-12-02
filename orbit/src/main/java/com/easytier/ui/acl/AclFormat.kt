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
private val IPV4_RE = Regex("""^\d{1,3}(\.\d{1,3}){3}(/\d{1,2})?$""")
private val IPV6ISH_RE = Regex("""^[0-9a-fA-F:]+(/\d{1,3})?$""")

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

private fun isValidIp(s: String): Boolean {
    if (IPV4_RE.matches(s)) {
        val addr = s.substringBefore('/')
        if (addr.split('.').any { (it.toIntOrNull() ?: 999) > 255 }) return false
        val prefix = s.substringAfter('/', "32").toIntOrNull() ?: return false
        return prefix in 0..32
    }
    // IPv6：只做宽松形态检查（核心会用 cidr 库严格解析）
    return IPV6ISH_RE.matches(s) && s.contains(':')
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
        return T("源 IP 格式不对：$it", "Invalid source IP: $it", langZh)
    }
    rule.destinationIps.firstOrNull { !isValidIp(it) }?.let {
        return T("目标 IP 格式不对：$it", "Invalid destination IP: $it", langZh)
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
