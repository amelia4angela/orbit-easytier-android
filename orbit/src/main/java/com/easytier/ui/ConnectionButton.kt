package com.easytier.ui

/**
 * 连接状态机 —— 业务状态与 UI 解耦的唯一来源。
 *
 * 为什么这个文件看起来「名不副实」：它原本承载 `ControlFAB` / `ConnectionBanner`
 * 两个 Composable，EasyTier Next 重构后两者都被 `ProxyLaunchCard` 取代（零调用），
 * 已删除。但这两个**类型**被 MainActivity / MainScreen / StatusTab /
 * ProxyLaunchCard / DashboardCards 广泛引用，所以文件保留、只留类型定义。
 */
enum class ConnectionStatus {
    READY, RUNNING, NO_TUN, STOPPED, STARTING, ERROR, REVOKED
}

data class ConnectionButtonState(
    val status: ConnectionStatus = ConnectionStatus.READY,
    val label: String = "启动 VPN",
    val subLabel: String = "就绪",
    val protectionLevel: Int = 0
)
