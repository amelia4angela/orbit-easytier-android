package com.easytier.net

/**
 * 网络生命周期统一状态机 —— 全 App 唯一的「隧道到底处于哪一步」真相来源。
 *
 * 设计要点：
 * - 纯数据，无 Android 依赖，UI / 日志 / 测试都可以直接读。
 * - 每个状态都必须能被一次真实观测验证（例如 [Connected] 只在
 *   `collectNetworkInfos` 真读到 VIP 之后才进入），不允许「点了按钮就算连接成功」。
 * - 由 [NetworkLifecycleManager] 独占写入，其它组件只订阅。
 */
sealed interface NetState {

    /** 初始态：本次进程还没发起过任何启动/停止。 */
    data object Idle : NetState

    /** 正在检测当前网络（Wi-Fi / 蜂窝 / 无网）。 */
    data object CheckingNetwork : NetState

    /** 等待网络恢复。[lastReason] 记录最后一次判定原因（如 no-active-network）。 */
    data class WaitingNetwork(val lastReason: String) : NetState

    /** 正在检测 VPN 授权状态。[authorized] = 已授权。 */
    data class CheckingVpn(val authorized: Boolean) : NetState

    /** 等待用户在系统弹窗里授权 VPN。 */
    data object WaitingVpnPermission : NetState

    /** 正在启动 EasyTier 核心（JNI runNetworkInstance 进行中）。 */
    data object StartingCore : NetState

    /** 核心已启动，正在等核心分配 VIP / 建立连接。 */
    data object Connecting : NetState

    /**
     * 核心已就绪（已读到 VIP），正在建 TUN 接口（VpnService.establish()）。
     *
     * 为什么单独一个状态：VIP 到手 ≠ 能用。TUN 没建起来时流量根本进不了核心，
     * 这条链路上任何一环失败都必须停在这里，绝不能报 Connected。
     */
    data object EstablishingTun : NetState

    /** 已连接：真读到 VIP **且** TUN 已建立成功。[sinceMs] 是进入本状态的 elapsedRealtime 时间戳。 */
    data class Connected(val ipv4: String, val sinceMs: Long) : NetState

    /** 重连中。[attempt] 第几次，[nextDelayMs] 下次重试前的等待。 */
    data class Reconnecting(val attempt: Int, val nextDelayMs: Long) : NetState

    /** 设备当前没有可用网络。 */
    data object NetworkUnavailable : NetState

    /** 被其他 VPN 接管（系统 onRevoke）。 */
    data object VpnConflict : NetState

    /** 核心启动失败。[reason] 来自 JNI 错误码 / getLastError()。 */
    data class CoreFailed(val reason: String) : NetState

    /** 启动超时（超过 [afterMs] 未返回），已主动清理半死实例。 */
    data class StartTimeout(val afterMs: Long) : NetState

    /** 正在停止（关 fd + 停 VpnService + stopAllInstances）。 */
    data object Stopping : NetState

    /** 已停止。 */
    data object Stopped : NetState
}

/**
 * 状态的短文案（中文 / 英文），给 UI 直接当 subLabel 用。
 * 只做标签，不参与任何逻辑判断。
 */
fun NetState.toUiLabel(langZh: Boolean): String = when (this) {
    NetState.Idle -> if (langZh) "空闲" else "Idle"
    NetState.CheckingNetwork -> if (langZh) "检测网络…" else "Checking network…"
    is NetState.WaitingNetwork -> if (langZh) "等待网络" else "Waiting for network"
    is NetState.CheckingVpn ->
        if (langZh) (if (authorized) "VPN 已授权…" else "检测 VPN 授权…")
        else (if (authorized) "VPN authorized…" else "Checking VPN permission…")
    NetState.WaitingVpnPermission -> if (langZh) "等待 VPN 授权" else "Waiting for VPN permission"
    NetState.StartingCore -> if (langZh) "启动核心…" else "Starting core…"
    NetState.Connecting -> if (langZh) "连接节点…" else "Connecting…"
    NetState.EstablishingTun -> if (langZh) "正在建立 VPN 接口…" else "Establishing VPN interface…"
    is NetState.Connected -> if (langZh) "已连接 $ipv4" else "Connected $ipv4"
    is NetState.Reconnecting ->
        if (langZh) "重连中（第 $attempt 次）" else "Reconnecting (attempt $attempt)"
    NetState.NetworkUnavailable -> if (langZh) "网络不可用" else "Network unavailable"
    NetState.VpnConflict ->
        if (langZh) "被其他 VPN 占用，请先关闭其他 VPN"
        else "Another VPN is active — turn it off first"
    is NetState.CoreFailed -> if (langZh) "启动失败: $reason" else "Start failed: $reason"
    is NetState.StartTimeout ->
        if (langZh) "启动超时（${afterMs / 1000}s）" else "Start timed out (${afterMs / 1000}s)"
    NetState.Stopping -> if (langZh) "正在停止…" else "Stopping…"
    NetState.Stopped -> if (langZh) "已停止" else "Stopped"
}

/** null 表示尚未确认停止，保留上一次确认值。 */
internal fun NetState.runningMarker(): Boolean? = when {
    this is NetState.Stopping -> null
    this is NetState.CoreFailed && reason.startsWith("停止失败") -> null
    else -> this is NetState.Connected
}

internal fun NetState.shouldRecheckTun(noTun: Boolean?, servicePresent: Boolean): Boolean =
    this is NetState.Connected && noTun == false && !servicePresent
