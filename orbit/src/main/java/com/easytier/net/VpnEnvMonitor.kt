package com.easytier.net

import android.content.Context
import android.content.Intent
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import androidx.annotation.RequiresApi
import com.easytier.AppLogger
import com.easytier.vpn.EasyTierVpnService

/**
 * VPN 环境判定结果 —— **对外唯一暴露的形态**。
 * UI / 状态机都不要自己写 `Build.VERSION.SDK_INT` 或 `VpnService.prepare()` 判断。
 */
enum class VpnAuthState {
    /** 已授权且没有冲突：`VpnService.prepare()` 返回 null。 */
    AUTHORIZED,

    /** 需要用户授权（从没授过 / 授权被收回）。**不自动重试**，等用户操作。 */
    NEEDS_PERMISSION,

    /** 默认网络是别人的 VPN，`prepare()` 也返回非 null。**不自动重试**，等 VPN 环境变化。 */
    TAKEN_BY_OTHER
}

/**
 * 真检测（不是猜）当前 VPN 授权 / 占用情况。
 *
 * 判定链路：
 * 1. `VpnService.prepare(ctx) == null` → [VpnAuthState.AUTHORIZED]（已授权、无冲突）。
 * 2. `prepare()` 抛异常（系统异常/被策略阻断）→ 按 [VpnAuthState.NEEDS_PERMISSION] 处理，
 *    保守不自动重试。
 * 3. `prepare()` 返回非 null：
 *    - 当前没有 VPN 网络（[NetworkSnapshot.isVpn] == false）→ [VpnAuthState.NEEDS_PERMISSION]；
 *    - 有 VPN 网络 → 再看「是不是我们自己的 TUN」：
 *      * **API 29+**：能拿到 `NetworkCapabilities.transportInfo as? VpnTransportInfo`
 *        （带 `sessionId` / `type`）。但 **VpnService 不对外暴露自己的 sessionId**，
 *        没有可比的锚点，所以 sessionId/type 只写进日志供人工核对，
 *        「是不是自己的」仍以我们自己的 VpnService 实例是否活着为准。
 *      * **API 23~28**：没有 `VpnTransportInfo`（API 29 才加），
 *        只能近似判断 = 「[EasyTierVpnService.self] != null（自己的 VpnService 活着）
 *        + VPN 网络存在」。**这是近似**：如果系统里同时存在别人的 VPN、
 *        而我们自己的 VpnService 又恰好活着（例如正在被 revoke 的竞态窗口），
 *        会被误判成 [VpnAuthState.NEEDS_PERMISSION] 而不是 TAKEN_BY_OTHER；
 *        反过来我们被别的 VPN 顶掉后 `self` 已在 onRevoke 里清空，所以最常见的
 *        「被占用」场景仍然判得准。
 */
class VpnEnvMonitor(
    context: Context,
    private val monitor: NetworkMonitor
) {

    companion object {
        private const val TAG = "VpnEnv"
    }

    private val appContext: Context = context.applicationContext

    /** 检测一次当前 VPN 授权 / 占用状态（`prepare()` 是一次轻量 binder 调用，别放主线程循环里）。 */
    fun authorizationState(): VpnAuthState {
        val prepare: Intent? = try {
            VpnService.prepare(appContext)
        } catch (t: Throwable) {
            AppLogger.w(TAG, "VpnService.prepare failed: ${t.message}")
            return VpnAuthState.NEEDS_PERMISSION
        }
        // 1) 已授权且没有任何冲突
        if (prepare == null) {
            AppLogger.d(TAG, "state=AUTHORIZED (prepare returned null)")
            return VpnAuthState.AUTHORIZED
        }
        // 2) 未授权：只有在「已经有一张别人的 VPN 在跑」时才算冲突
        val snap = monitor.snapshot()
        if (!snap.isVpn) {
            AppLogger.d(TAG, "state=NEEDS_PERMISSION (no vpn network, prepare!=null)")
            return VpnAuthState.NEEDS_PERMISSION
        }
        // 不能只看「service 实例还在」：establish/setTunFd 失败后 self 可能残留成僵尸实例，
        // 那样会把「真被别的 VPN 占用」误判成「需要授权」，让用户在错的方向上无限重试。
        val ownAlive = EasyTierVpnService.self != null && EasyTierVpnService.isTunUp()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            logVpnTransportInfo(monitor.vpnCapabilities() ?: monitor.currentCapabilities())
        }
        val state = if (ownAlive) VpnAuthState.NEEDS_PERMISSION else VpnAuthState.TAKEN_BY_OTHER
        AppLogger.d(
            TAG,
            "state=$state (vpn network present, ownVpnServiceAlive=$ownAlive, " +
                "sdk=${Build.VERSION.SDK_INT}, approximation=${Build.VERSION.SDK_INT < Build.VERSION_CODES.Q})"
        )
        return state
    }

    /**
     * API 29+：把当前 VPN 网络的 `transportInfo` 记进日志。
     *
     * 注意实现细节：`VpnTransportInfo` 在 **public SDK 里不可见**（`getTransportInfo()`
     * 只声明返回 `TransportInfo` 标记接口），所以 `sessionId` / `type` 只能反射读，
     * 且**仅用于日志**——见类注释，它没有和「我们自己」比对的锚点。
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun logVpnTransportInfo(caps: NetworkCapabilities?) {
        try {
            val info: android.net.TransportInfo? = caps?.transportInfo
            if (info == null) {
                AppLogger.d(TAG, "vpnTransport info=null")
                return
            }
            val cls = info.javaClass
            val sessionId = runCatching { cls.getMethod("getSessionId").invoke(info) }.getOrNull()
            val type = runCatching { cls.getMethod("getType").invoke(info) }.getOrNull()
            AppLogger.d(
                TAG,
                "vpnTransport class=${cls.simpleName} sessionId=$sessionId type=$type"
            )
        } catch (t: Throwable) {
            AppLogger.w(TAG, "read transportInfo failed: ${t.message}")
        }
    }
}
