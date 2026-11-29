package com.easytier.ui.logs

import com.easytier.net.DiagCategory

/**
 * 日志等级 —— 与 [com.easytier.AppLogger] 实际写入的单字母一一对应。
 *
 * AppLogger 的 d/i/w/e 分别写 "D"/"I"/"W"/"E"，本枚举不做任何「推断」，
 * 只做映射。解析不出来的一律算 [UNKNOWN]，绝不猜。
 */
enum class LogLevel(val letter: String, val labelZh: String, val labelEn: String) {
    DEBUG("D", "调试", "Debug"),
    INFO("I", "信息", "Info"),
    WARN("W", "警告", "Warn"),
    ERROR("E", "错误", "Error"),
    UNKNOWN("?", "未知", "Unknown");

    companion object {
        fun fromLetter(l: String): LogLevel =
            entries.firstOrNull { it.letter == l } ?: UNKNOWN
    }
}

/**
 * 一条结构化日志。
 *
 * 来源：`AppLogger.getLogs()` 返回的纯文本，格式固定为
 * `HH:mm:ss.SSS L/TAG: message`（见 AppLogger.append）。
 *
 * **为什么不改 AppLogger**：它是全 App 的日志汇聚点，改成结构化返回会波及所有
 * 调用方；而现有文本格式信息完备，正则解析即可拿到时间/等级/标签/消息，
 * 多行堆栈也能正确归属到上一条。零改动 = 零风险。
 */
data class LogEntry(
    /** 原始行（复制/导出用，保证不丢信息）。 */
    val raw: String,
    /** HH:mm:ss.SSS */
    val time: String,
    val level: LogLevel,
    val tag: String,
    /** 消息正文（可能含多行堆栈）。 */
    val message: String
) {
    /** 是否属于诊断事件（由 NetworkDiagnostics 写入，带 [CATEGORY] 标记）。 */
    val diagCategory: DiagCategory? = DiagCategoryParser.match(message)

    companion object {
        /**
         * `14:23:45.123 E/NetLifecycle: start failed`
         * 时间可缺（防御脏数据），等级单字母，标签到第一个冒号为止。
         */
        private val LINE_RE = Regex(
            """^(?:(\d{2}:\d{2}:\d{2}\.\d{3})\s+)?([DIWE])/([^:\r\n]+):\s?(.*)$""",
            RegexOption.DOT_MATCHES_ALL
        )

        /**
         * 把 AppLogger 的多行文本解析成条目列表（时间从旧到新）。
         *
         * 处理规则：
         *  - 匹配 [LINE_RE] 的行 → 新条目
         *  - 不匹配的行（堆栈、续行）→ 追加到上一条的 message，raw 也拼上
         *  - 首行就不匹配 → 生成 LEVEL=UNKNOWN 的条目（不丢弃）
         */
        fun parse(text: String): List<LogEntry> {
            if (text.isBlank()) return emptyList()
            val out = mutableListOf<LogEntry>()
            for (line in text.split("\n")) {
                val m = LINE_RE.matchEntire(line)
                if (m != null) {
                    val time = m.groupValues[1].ifEmpty { "" }
                    val level = LogLevel.fromLetter(m.groupValues[2])
                    val tag = m.groupValues[3].trim()
                    val msg = m.groupValues[4]
                    out += LogEntry(raw = line, time = time, level = level, tag = tag, message = msg)
                } else if (line.isBlank()) {
                    // 空行忽略（不制造空条目）
                    continue
                } else if (out.isNotEmpty()) {
                    val last = out.removeAt(out.size - 1)
                    out += last.copy(
                        raw = last.raw + "\n" + line,
                        message = last.message + "\n" + line
                    )
                } else {
                    // 首行无法解析：保留原文，等级记 UNKNOWN（不伪造）
                    out += LogEntry(raw = line, time = "", level = LogLevel.UNKNOWN, tag = "", message = line)
                }
            }
            return out
        }
    }
}

/**
 * 从日志正文里识别 `NetworkDiagnostics` 写入的分类标记。
 *
 * [com.easytier.net.NetworkDiagnostics.log] 的格式是 `[CATEGORY] event k=v`，
 * 该前缀会被 AppLogger 原样保存，所以直接匹配 `[枚举名]` 即可 ——
 * 这是**读取真实诊断标记**，不是根据关键字猜测分类。
 */
object DiagCategoryParser {

    fun match(message: String): DiagCategory? {
        val idx = message.indexOf('[')
        if (idx < 0) return null
        val end = message.indexOf(']', idx + 1)
        if (end < 0) return null
        val name = message.substring(idx + 1, end)
        return DiagCategory.entries.firstOrNull { it.name == name }
    }
}

/** 诊断分类的中英文标题（展示用；与枚举一一对应，不新增分类）。 */
fun DiagCategory.titleZh(): String = when (this) {
    DiagCategory.VPN_TAKEOVER -> "VPN 被接管"
    DiagCategory.NETWORK_UNAVAILABLE -> "无可用网络"
    DiagCategory.DNS_FAIL -> "DNS 下推失败"
    DiagCategory.PROXY_MISCONFIG -> "代理配置异常"
    DiagCategory.SOCKET_FAIL -> "Socket 建连失败"
    DiagCategory.CORE_START_FAIL -> "核心启动失败"
    DiagCategory.NODE_UNREACHABLE -> "节点不可达"
    DiagCategory.STALE_CONNECTION -> "连接信息陈旧"
    DiagCategory.RECONNECT_CONFLICT -> "重连冲突"
    DiagCategory.NATIVE_HANG -> "核心疑似卡死"
}

fun DiagCategory.titleEn(): String = when (this) {
    DiagCategory.VPN_TAKEOVER -> "VPN taken over"
    DiagCategory.NETWORK_UNAVAILABLE -> "No network"
    DiagCategory.DNS_FAIL -> "DNS push failed"
    DiagCategory.PROXY_MISCONFIG -> "Proxy misconfig"
    DiagCategory.SOCKET_FAIL -> "Socket failed"
    DiagCategory.CORE_START_FAIL -> "Core start failed"
    DiagCategory.NODE_UNREACHABLE -> "Node unreachable"
    DiagCategory.STALE_CONNECTION -> "Stale connection"
    DiagCategory.RECONNECT_CONFLICT -> "Reconnect conflict"
    DiagCategory.NATIVE_HANG -> "Native hang"
}

/**
 * 诊断严重度 —— **照抄** `NetworkDiagnostics.isProblem` 的既有判定口径：
 *
 * ```
 * VPN_TAKEOVER, NETWORK_UNAVAILABLE, CORE_START_FAIL, RECONNECT_CONFLICT, NATIVE_HANG -> true
 * else -> false
 * ```
 *
 * 那边是 private，这里复现一份用于 UI 分组；**口径若变更必须同步**。
 * 附带一个事实：`NetworkDiagnostics.log()` 正是用这个判定决定走 `AppLogger.w`
 * 还是 `AppLogger.i` —— 所以「W 等级」本身就是问题事件的信号，两处口径天然一致。
 */
val PROBLEM_CATEGORIES: Set<DiagCategory> = setOf(
    DiagCategory.VPN_TAKEOVER,
    DiagCategory.NETWORK_UNAVAILABLE,
    DiagCategory.CORE_START_FAIL,
    DiagCategory.RECONNECT_CONFLICT,
    DiagCategory.NATIVE_HANG
)

fun DiagCategory.isProblemCategory(): Boolean = this in PROBLEM_CATEGORIES
