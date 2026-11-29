package com.easytier.net

import com.easytier.AppLogger

/**
 * 诊断事件分类 —— 第一版只做「分类 + 结构化字段」，不做上传、不做持久化。
 * 命名对齐审计报告里的八类卡死/掉线场景。
 */
enum class DiagCategory {
    /** 被其他 VPN 接管（系统 onRevoke） */
    VPN_TAKEOVER,
    /** 设备无可用网络 */
    NETWORK_UNAVAILABLE,
    /** 自定义 DNS 下推失败 */
    DNS_FAIL,
    /** 代理 CIDR / 路由配置有问题 */
    PROXY_MISCONFIG,
    /** socket 建连失败 */
    SOCKET_FAIL,
    /** EasyTier 核心启动失败（JNI 返回非 0） */
    CORE_START_FAIL,
    /** 节点不可达 */
    NODE_UNREACHABLE,
    /** 连接信息陈旧 / 读不到 */
    STALE_CONNECTION,
    /** 重连与用户操作冲突 */
    RECONNECT_CONFLICT,
    /** Native 侧疑似卡死（超时 / 长时间无响应） */
    NATIVE_HANG
}

/**
 * 最小可用诊断日志：统一个格式 + **强制打码** + 走现有 [AppLogger]（不新造日志框架）。
 *
 * 用法：
 * ```
 * NetworkDiagnostics.log("start:timeout", DiagCategory.NATIVE_HANG,
 *     mapOf("generation" to gen, "afterMs" to START_TIMEOUT_MS))
 * ```
 *
 * 安全约束：detail 里凡是 key 命中 secret / password / passwd / token / key 的，
 * 值一律替换为 `***`；拼进字符串的 TOML 片段再过一遍 [maskSecrets]。
 */
object NetworkDiagnostics {

    private const val TAG = "NetDiag"
    private const val MAX_VALUE_LEN = 160

    /** 需要打码的 key（小写子串匹配）。 */
    private val SECRET_KEY_HINTS = listOf("secret", "password", "passwd", "token", "credential", "private_key", "apikey", "api_key")

    /**
     * TOML / JSON 里 `network_secret = "xxx"` / `"password":"xxx"` 这类赋值。
     * 只保留键名，值整体打码 —— 用于把配置片段写进日志前过一遍。
     */
    private val SECRET_ASSIGN = Regex(
        """(?i)(\b(?:network_secret|secret|password|passwd|token|credential|api_key|apikey)\b\s*[=:]\s*)("[^"]*"|'[^']*'|[^\s,}]+)"""
    )

    /** 分类 → 是否走 warn 级（真正的问题），其余走 info 级。 */
    private fun isProblem(category: DiagCategory): Boolean = when (category) {
        DiagCategory.VPN_TAKEOVER,
        DiagCategory.NETWORK_UNAVAILABLE,
        DiagCategory.CORE_START_FAIL,
        DiagCategory.RECONNECT_CONFLICT,
        DiagCategory.NATIVE_HANG -> true
        else -> false
    }

    /**
     * 记录一条诊断事件。
     * @param event 事件名，建议 `阶段:动作`，如 `start:timeout`、`monitor:native-hang`
     * @param category 问题分类（见 [DiagCategory]）
     * @param detail 结构化字段（会被打码 + 截断）
     */
    fun log(event: String, category: DiagCategory, detail: Map<String, Any?> = emptyMap()) {
        val line = "[${category.name}] $event${format(detail)}"
        if (isProblem(category)) AppLogger.w(TAG, line) else AppLogger.i(TAG, line)
    }

    /**
     * 记录一条**中性**流程记录（启动/停止的耗时、代数、网络类型等）。
     * 不带问题分类 —— 不想把正常信息硬塞进 [DiagCategory]。
     */
    fun trace(event: String, detail: Map<String, Any?> = emptyMap()) {
        AppLogger.i(TAG, "$event${format(detail)}")
    }

    /** 把 TOML / JSON 片段里的敏感赋值打码。 */
    fun maskSecrets(text: String): String =
        SECRET_ASSIGN.replace(text) { m -> m.groupValues[1] + "\"***\"" }

    private fun format(detail: Map<String, Any?>): String {
        if (detail.isEmpty()) return ""
        return detail.entries.joinToString(prefix = " {", postfix = "}") { (k, v) ->
            "$k=${render(k, v)}"
        }
    }

    private fun render(key: String, value: Any?): String {
        if (value == null) return "null"
        val k = key.lowercase()
        if (SECRET_KEY_HINTS.any { k.contains(it) }) return "***"
        val s = maskSecrets(value.toString())
        return if (s.length > MAX_VALUE_LEN) s.take(MAX_VALUE_LEN) + "…" else s
    }
}
