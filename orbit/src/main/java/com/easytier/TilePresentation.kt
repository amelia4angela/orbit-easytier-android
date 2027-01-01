package com.easytier

import com.easytier.net.NetState
import com.easytier.ui.T

internal enum class TileAction { START, STOP, AUTHORIZE }

internal data class TilePresentation(
    val status: String,
    val action: TileAction,
    val connected: Boolean,
    val description: String
)

internal fun NetState.tilePresentation(zh: Boolean, restricted: Boolean = false): TilePresentation {
    val (status, action) = when (this) {
        NetState.Idle, NetState.Stopped -> T("已断开", "Disconnected", zh) to TileAction.START
        NetState.NetworkUnavailable -> T("网络不可用", "Network unavailable", zh) to TileAction.START
        NetState.CheckingNetwork -> T("正在检查网络", "Checking network", zh) to TileAction.STOP
        is NetState.CheckingVpn -> T("正在检查授权", "Checking permission", zh) to TileAction.STOP
        NetState.StartingCore -> T("正在启动", "Starting", zh) to TileAction.STOP
        NetState.Connecting -> T("正在连接", "Connecting", zh) to TileAction.STOP
        NetState.EstablishingTun -> if (restricted) {
            T("后台启动受限", "Background start restricted", zh) to TileAction.START
        } else T("正在建立 VPN", "Establishing VPN", zh) to TileAction.STOP
        is NetState.WaitingNetwork -> T("等待网络", "Waiting for network", zh) to TileAction.STOP
        is NetState.Reconnecting -> T("正在重连", "Reconnecting", zh) to TileAction.STOP
        NetState.WaitingVpnPermission -> T("需要授权", "VPN permission required", zh) to TileAction.AUTHORIZE
        is NetState.Connected -> T("已连接", "Connected", zh) to TileAction.STOP
        NetState.VpnConflict -> T("VPN 冲突", "VPN conflict", zh) to TileAction.START
        is NetState.StartTimeout -> T("启动超时", "Start timed out", zh) to TileAction.START
        NetState.Stopping -> T("正在停止", "Stopping", zh) to TileAction.START
        is NetState.CoreFailed -> when {
            reason.startsWith("VPN service") -> T("VPN 服务启动失败", "VPN service start failed", zh)
            reason.contains("FOREGROUND_FAILED") -> T("VPN 前台化失败", "Foreground service failed", zh)
            reason.startsWith("TUN establish") -> T("VPN 建立失败", "VPN setup failed", zh)
            reason.startsWith("停止失败") -> T("停止失败", "Stop failed", zh)
            else -> T("连接失败", "Connection failed", zh)
        } to TileAction.START
    }
    val hint = when (action) {
        TileAction.STOP -> if (this is NetState.Connected) T("点按断开", "Tap to disconnect", zh)
            else T("点按取消", "Tap to cancel", zh)
        TileAction.AUTHORIZE -> T("点按继续 VPN 授权", "Tap to grant VPN permission", zh)
        TileAction.START -> when (this) {
            NetState.EstablishingTun -> T("点按打开 Orbit", "Tap to open Orbit", zh)
            is NetState.CoreFailed -> T("点按进入应用重试", "Tap to retry in Orbit", zh)
            NetState.VpnConflict, is NetState.StartTimeout -> T("点按重试", "Tap to retry", zh)
            else -> T("点按连接", "Tap to connect", zh)
        }
    }
    return TilePresentation(status, action, this is NetState.Connected,
        T("Orbit，$status，$hint", "Orbit, $status, $hint", zh))
}

internal fun nextTileAction(state: NetState, pending: TileAction?, restricted: Boolean = false): TileAction = when {
    state is NetState.WaitingVpnPermission -> TileAction.AUTHORIZE
    pending == TileAction.START -> TileAction.STOP
    pending == TileAction.STOP -> TileAction.START
    else -> state.tilePresentation(false, restricted).action
}
