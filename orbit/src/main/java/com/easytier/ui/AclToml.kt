/*
 * ACL 的 TOML 双向序列化。
 *
 * 为什么手写而不是引第三方 TOML 库：
 *  - 只需要解析我们自己生成的格式 + 官方示例那几种写法，范围可控
 *  - 项目 minSdk 23，不想为了一个配置片段引入新的运行时依赖
 *  - 解析失败必须能明确返回 null（上层据此保留原文、提示用户），
 *    而不是抛异常或静默返回空配置
 *
 * TOML 里 ACL 的枚举是整数（已核对 easytier-core/src/config/toml.rs 的测试），
 * 所以这里生成的是 chain_type = 1 而不是 chain_type = "inbound"。
 */
package com.easytier.ui

object AclToml {

    // ═══════════════════════════════════════════════
    //  AclConfig → TOML
    // ═══════════════════════════════════════════════

    /**
     * 生成可直接嵌入主配置的 ACL 片段（不含 [acl] 外层，因为 TomlUtils
     * 是原样把这段拼进去的）。
     *
     * 只写非默认值：和 proto3 的语义一致，省略的字段核心会填零值/空值，
     * 输出越短越好读。
     */
    fun toToml(config: AclConfig): String {
        if (!config.hasContent) return ""
        val sb = StringBuilder()

        for (chain in config.chains) {
            // 名字为空的链会被核心当成匿名链，没有意义，跳过
            if (chain.name.isBlank()) continue

            sb.append("[[acl.acl_v1.chains]]\n")
            sb.append("name = ${quote(chain.name)}\n")
            sb.append("chain_type = ${chain.chainType}\n")
            sb.append("enabled = ${chain.enabled}\n")
            sb.append("default_action = ${chain.defaultAction}\n")
            if (chain.description.isNotBlank()) {
                sb.append("description = ${quote(chain.description)}\n")
            }

            for (rule in chain.rules) {
                // 空规则不生成，避免产出一堆永不匹配的废条目
                if (rule.isBlank) continue

                sb.append("\n[[acl.acl_v1.chains.rules]]\n")
                if (rule.name.isNotBlank()) sb.append("name = ${quote(rule.name)}\n")
                sb.append("action = ${rule.action}\n")
                sb.append("protocol = ${rule.protocol}\n")
                sb.append("enabled = ${rule.enabled}\n")
                if (rule.priority != 0) sb.append("priority = ${rule.priority}\n")
                if (rule.description.isNotBlank()) {
                    sb.append("description = ${quote(rule.description)}\n")
                }
                appendStringArray(sb, "ports", rule.ports)
                appendStringArray(sb, "source_ips", rule.sourceIps)
                appendStringArray(sb, "destination_ips", rule.destinationIps)
                appendStringArray(sb, "source_ports", rule.sourcePorts)
                appendStringArray(sb, "source_groups", rule.sourceGroups)
                appendStringArray(sb, "destination_groups", rule.destinationGroups)
                if (rule.rateLimit != 0) sb.append("rate_limit = ${rule.rateLimit}\n")
                if (rule.burstLimit != 0) sb.append("burst_limit = ${rule.burstLimit}\n")
                if (rule.stateful) sb.append("stateful = true\n")
            }
            sb.append("\n")
        }

        // 组：成员和声明任一非空才写
        if (!config.group.isEmpty) {
            sb.append("[acl.acl_v1.group]\n")
            appendStringArray(sb, "members", config.group.members)
            for (d in config.group.declares) {
                if (d.groupName.isBlank()) continue
                sb.append("\n[[acl.acl_v1.group.declares]]\n")
                sb.append("group_name = ${quote(d.groupName)}\n")
                if (d.groupSecret.isNotBlank()) {
                    sb.append("group_secret = ${quote(d.groupSecret)}\n")
                }
            }
            sb.append("\n")
        }

        return sb.toString().trim().let { if (it.isEmpty()) "" else it + "\n" }
    }

    private fun appendStringArray(sb: StringBuilder, key: String, values: List<String>) {
        val clean = values.map { it.trim() }.filter { it.isNotEmpty() }
        if (clean.isEmpty()) return
        sb.append("$key = [")
        sb.append(clean.joinToString(", ") { quote(it) })
        sb.append("]\n")
    }

    /** TOML 基本字符串：转义反斜杠和双引号。 */
    private fun quote(s: String): String =
        "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    // ═══════════════════════════════════════════════
    //  TOML → AclConfig
    // ═══════════════════════════════════════════════

    /**
     * 解析 ACL 片段。
     *
     * 返回 null 表示"无法解析" —— 调用方必须保留原始文本、提示用户，
     * 绝不能当成空配置处理（那等于悄悄删掉用户手写的规则）。
     */
    fun parse(raw: String): AclConfig? {
        if (raw.isBlank()) return AclConfig()
        // 至少得提到 acl，否则不是 ACL 片段
        if (!raw.contains("[acl")) return null

        val chains = mutableListOf<AclChain>()
        val groupMembers = mutableListOf<String>()
        val declares = mutableListOf<AclGroupDeclare>()

        // 当前正在填的对象
        var curChain: AclChain? = null
        var curRules = mutableListOf<AclRule>()
        var curRule: AclRule? = null
        var curDeclare: AclGroupDeclare? = null
        var inGroup = false

        fun flushRule() {
            curRule?.let { curRules.add(it) }
            curRule = null
        }

        fun flushChain() {
            flushRule()
            curChain?.let { chains.add(it.copy(rules = curRules.toList())) }
            curChain = null
            curRules = mutableListOf()
        }

        fun flushDeclare() {
            curDeclare?.let { declares.add(it) }
            curDeclare = null
        }

        for (rawLine in raw.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue

            // ── 段落标记 ──
            if (line.startsWith("[")) {
                when {
                    line.startsWith("[[acl.acl_v1.chains.rules]]") -> {
                        flushRule()
                        curRule = AclRule()
                    }
                    line.startsWith("[[acl.acl_v1.chains]]") -> {
                        flushChain()
                        curChain = AclChain()
                    }
                    line.startsWith("[[acl.acl_v1.group.declares]]") -> {
                        flushChain(); flushDeclare()
                        inGroup = true
                        curDeclare = AclGroupDeclare()
                    }
                    line.startsWith("[acl.acl_v1.group]") -> {
                        flushChain(); flushDeclare()
                        inGroup = true
                    }
                    else -> {
                        // 不认识的段落：可能是别的 acl 子表，保守起见判定解析失败
                        return null
                    }
                }
                continue
            }

            // ── key = value ──
            val eq = line.indexOf('=')
            if (eq <= 0) return null
            val key = line.substring(0, eq).trim()
            val value = line.substring(eq + 1).trim()

            when {
                // 规则字段
                curRule != null -> {
                    val r = curRule!!
                    curRule = when (key) {
                        "name" -> r.copy(name = parseString(value) ?: return null)
                        "description" -> r.copy(description = parseString(value) ?: return null)
                        "enabled" -> r.copy(enabled = parseBool(value) ?: return null)
                        "priority" -> r.copy(priority = parseInt(value) ?: return null)
                        "protocol" -> r.copy(protocol = parseInt(value) ?: return null)
                        "action" -> r.copy(action = parseInt(value) ?: return null)
                        "ports" -> r.copy(ports = parseArray(value) ?: return null)
                        "source_ips" -> r.copy(sourceIps = parseArray(value) ?: return null)
                        "destination_ips" -> r.copy(destinationIps = parseArray(value) ?: return null)
                        "source_ports" -> r.copy(sourcePorts = parseArray(value) ?: return null)
                        "source_groups" -> r.copy(sourceGroups = parseArray(value) ?: return null)
                        "destination_groups" ->
                            r.copy(destinationGroups = parseArray(value) ?: return null)
                        "rate_limit" -> r.copy(rateLimit = parseInt(value) ?: return null)
                        "burst_limit" -> r.copy(burstLimit = parseInt(value) ?: return null)
                        "stateful" -> r.copy(stateful = parseBool(value) ?: return null)
                        else -> r  // 未知字段忽略（向前兼容核心新增字段）
                    }
                }
                // 链字段
                curChain != null -> {
                    val c = curChain!!
                    curChain = when (key) {
                        "name" -> c.copy(name = parseString(value) ?: return null)
                        "description" -> c.copy(description = parseString(value) ?: return null)
                        "enabled" -> c.copy(enabled = parseBool(value) ?: return null)
                        "chain_type" -> c.copy(chainType = parseInt(value) ?: return null)
                        "default_action" -> c.copy(defaultAction = parseInt(value) ?: return null)
                        else -> c
                    }
                }
                // 组声明
                curDeclare != null && inGroup -> {
                    val d = curDeclare!!
                    curDeclare = when (key) {
                        "group_name" -> d.copy(groupName = parseString(value) ?: return null)
                        "group_secret" -> d.copy(groupSecret = parseString(value) ?: return null)
                        else -> d
                    }
                }
                // 组本身
                inGroup -> {
                    if (key == "members") {
                        groupMembers.addAll(parseArray(value) ?: return null)
                    }
                    // 其它未知 key 忽略
                }
                else -> return null  // 不属于任何已知段落
            }
        }

        flushChain()
        flushDeclare()

        if (chains.isEmpty() && groupMembers.isEmpty() && declares.isEmpty()) return null

        return AclConfig(
            enabled = true,   // raw 里有内容就当启用，具体由 UI 开关覆盖
            chains = chains,
            group = AclGroup(members = groupMembers, declares = declares),
        )
    }

    // ── 标量解析 ──

    private fun parseString(v: String): String? {
        val s = v.trim()
        if (s.length < 2) return null
        if (!s.startsWith("\"") || !s.endsWith("\"")) return null
        return s.substring(1, s.length - 1)
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
    }

    private fun parseInt(v: String): Int? =
        v.trim().removeSuffix(",").toIntOrNull()

    private fun parseBool(v: String): Boolean? = when (v.trim()) {
        "true" -> true
        "false" -> false
        else -> null
    }

    private fun parseArray(v: String): List<String>? {
        val s = v.trim()
        if (!s.startsWith("[") || !s.endsWith("]")) return null
        val inner = s.substring(1, s.length - 1).trim()
        if (inner.isEmpty()) return emptyList()
        val out = mutableListOf<String>()
        var i = 0
        while (i < inner.length) {
            when {
                inner[i] == '"' -> {
                    val end = inner.indexOf('"', i + 1)
                    if (end < 0) return null
                    out.add(inner.substring(i + 1, end))
                    i = end + 1
                }
                inner[i] == ',' || inner[i].isWhitespace() -> i++
                else -> return null   // 数组里出现未加引号的裸值
            }
        }
        return out
    }
}
