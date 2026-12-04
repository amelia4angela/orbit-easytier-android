package com.easytier.vpn

import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.OsConstants
import com.easytier.AppLogger
import com.easytier.NotificationHelper
import com.easytier.jni.EasyTierJNI
import com.easytier.jni.EasyTierManager
import com.easytier.net.NetworkLifecycleManager

/**
 * `builder.establish()` 的失败原因 —— 跨组件可见的可观测点（第四批）。
 *
 * 为什么需要它：其他 VPN（Clash TUN / Chrome 内建 VPN 之类）占着 VpnService 时
 * `establish()` 会返回 null，但 `VpnService.prepare()` 依然返回 null（系统认为我们有授权）。
 * 旧代码只打一行日志就 `return START_NOT_STICKY`，失败信息没有传出去，状态机只能干等
 * `TUN_ESTABLISH_TIMEOUT_MS`(10s) 超时并反复重试 —— 用户看到的就是永久「正在启动」。
 */
enum class TunEstablishError {
    /** 从没失败过 / 上一次 establish 成功。 */
    NONE,
    /** `establish()` 返回 null：被其他 VPN 占用，或系统拒绝建立接口。 */
    ESTABLISH_NULL,
    /** 失败同时 `VpnService.prepare()` 不为 null：授权丢了，需要重新授权。 */
    PERMISSION_MISSING,
    /** onStartCommand 抛异常（参数非法等）。 */
    UNKNOWN
}

/**
 * EasyTier VPN Service — exactly matching v66 working APK architecture.
 *
 * Key design decisions (from decompiled v66):
 * - Static volatile `self` for cross-component access (MainActivity checks self != null)
 * - onDestroy does NOT close vpnInterface — Android's VpnService.super.onDestroy() handles TUN teardown
 * - onRevoke closes fd + clears self (user manually disconnects in system settings)
 * - No isRunning flag, no cleanup() method — the system manages the lifecycle
 * - Returns START_STICKY on success (backwards compatible — original returns START_NOT_STICKY on error only)
 *
 * Notification (our addition):
 * - A persistent foreground notification is shown while the VPN tunnel is active
 * - Updated every 5s with current IP and running duration
 * - Cancelled onDestroy / onRevoke
 */
class EasyTierVpnService : VpnService() {

    companion object {
        private const val TAG = "VpnService"
        @Volatile var self: EasyTierVpnService? = null
        @Volatile var currentIp: String? = null
        /** Timestamp when the service was started (for duration calculation) */
        @Volatile var serviceStartedAt: Long = 0L
        /** Language flag — set by MainActivity before starting the service */
        @Volatile var langZh: Boolean = true

        // ── 第三批追加的静态可观测点（不改动任何 TUN 参数）──
        /** `builder.establish()` 是否成功过。onRevoke / onDestroy 复位。 */
        @Volatile
        var lastEstablished: Boolean = false

        /** `establish()` 成功那一刻绑定的 `addr/len`；未建立时为 null。 */
        @Volatile
        var establishedIpv4: String? = null

        /**
         * TUN 真的建起来了？**状态机判定 Connected 的唯一依据**。
         * service 实例已销毁（`self == null`）时必然为 false —— 即使标志没来得及复位，
         * 也不允许把「服务已经没了」当成隧道还在。
         */
        fun isTunUp(): Boolean = lastEstablished && self != null

        // ── 第四批追加：establish() 失败原因的静态可观测点（不改动任何 TUN 参数）──
        /**
         * 最近一次 `establish()` 的结果。**只有 establish 成功才会清成 [TunEstablishError.NONE]**，
         * `onDestroy` / `onRevoke` 刻意不清 —— 状态机要读到「上一次到底为什么失败」。
         */
        @Volatile
        var lastEstablishError: TunEstablishError = TunEstablishError.NONE

        /** 上面那个失败发生的时刻（`SystemClock.elapsedRealtime()`），调用方用它判断是不是「本次调用产生的」。 */
        @Volatile
        var lastEstablishErrorAt: Long = 0L
    }

    @Volatile private var vpnInterface: ParcelFileDescriptor? = null
    private var notificationHelper: NotificationHelper? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    /** Refresh the persistent notification (5s normally, 60s in power-saving mode). */
    private val notificationUpdateRunnable = object : Runnable {
        override fun run() {
            updateNotification()
            mainHandler.postDelayed(this, com.easytier.RuntimeTuning.notificationIntervalMs)
        }
    }

    override fun onCreate() {
        super.onCreate()
        self = this
        // 追加（原有顺序不变）：service 自己保证 EasyTierManager 单例存在 ——
        // 进程被系统重建、Activity 从未创建过时，仍能安全地调 getInstance()。
        runCatching { EasyTierManager.init(this) }
        notificationHelper = NotificationHelper(this)
        notificationHelper?.createChannels()
        AppLogger.d(TAG, "Service created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val ipv4Address = intent?.getStringExtra("ipv4_address") ?: run {
            AppLogger.e(TAG, "Missing ipv4_address")
            return START_NOT_STICKY
        }
        val proxyCidrs = intent?.getStringArrayListExtra("proxy_cidrs") ?: arrayListOf()
        val name = intent?.getStringExtra("instance_name") ?: "default"

        AppLogger.i(TAG, "onStartCommand: ipv4=$ipv4Address, instance=$name")

        try {
            val builder = Builder()
            builder.setMtu(1400)

            val parts = ipv4Address.split("/")
            builder.addAddress(parts[0], if (parts.size > 1) parts[1].toInt() else 24)

            for (cidr in proxyCidrs) {
                val c = parseCidr(cidr) ?: continue
                builder.addRoute(c.first, c.second)
            }
            builder.addRoute("10.0.0.0", 8)
            builder.addRoute("172.16.0.0", 12)
            builder.addRoute("192.168.0.0", 16)
            builder.setSession(name)

            // Custom DNS pushed into the TUN interface (empty = keep system DNS)
            intent.getStringExtra("dns_server")?.trim()?.takeIf { it.isNotEmpty() }?.let { dns ->
                builder.addDnsServer(dns)
                AppLogger.i(TAG, "TUN DNS server set to $dns")
            }

            // ── 网络层修复（对齐官方 APK 的 VpnService 配置）─────────────────────
            //
            // ① 本 App 自身的流量绕过 VPN。
            //    缺这一条时：TUN 一建立、默认网络被接管，核心自己的出站 socket
            //    （pingpong 心跳 / peer 重连）会被自己的 tun 收走，对面看到的是
            //    「握手成功 → 约 12 秒后对端静默关闭」，而本 App 日志完全空白。
            runCatching { builder.addDisallowedApplication(packageName) }
                .onFailure { AppLogger.e(TAG, "addDisallowedApplication failed", it) }

            // ② IPv6 绕过 VPN。
            //    本 TUN 只声明了 IPv4 路由（proxyCidrs + 三条私有段）；若不显式放行
            //    IPv6，Android 会把 IPv6 黑洞化，而连接公网 peer（比如
            //    chao.hsh-chao.top → 240e:…）走的正是 IPv6。allowFamily 需要 API 33+。
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                runCatching { builder.allowFamily(OsConstants.AF_INET6) }
                    .onFailure { AppLogger.e(TAG, "allowFamily(AF_INET6) failed", it) }
            } else {
                AppLogger.i(TAG, "API ${Build.VERSION.SDK_INT} < 33，跳过 allowFamily(AF_INET6)")
            }

            // ③ 阻塞模式：与官方 APK 对齐，setTunFd 之后核心按阻塞方式读包。
            runCatching { builder.setBlocking(true) }
                .onFailure { AppLogger.e(TAG, "setBlocking failed", it) }

            AppLogger.i(
                TAG,
                "TUN 配置: mtu=1400 routes=${proxyCidrs + listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16")} " +
                    "disallowSelf=true allowFamilyV6=${Build.VERSION.SDK_INT >= 33} blocking=true"
            )

            vpnInterface = builder.establish()
            if (vpnInterface == null) {
                // 第四批：把失败原因留在静态字段上（TUN 参数一行未改），
                // 由 EasyTierManager.ensureTunEstablished() 立刻读走 → 状态机不再傻等 10s。
                lastEstablishError = if (vpnPermissionLost()) {
                    TunEstablishError.PERMISSION_MISSING
                } else {
                    TunEstablishError.ESTABLISH_NULL
                }
                lastEstablishErrorAt = SystemClock.elapsedRealtime()
                AppLogger.e(TAG, "VPN establish returned null (error=$lastEstablishError)")
                return START_NOT_STICKY
            }

            // 用局部快照：字段是 var，stopVpn 路径会置空，跨线程时 !! 可能直接 NPE。
            val iface = vpnInterface ?: run {
                AppLogger.e(TAG, "vpnInterface became null after establish() — abort")
                return START_NOT_STICKY
            }
            val fd = iface.fd
            AppLogger.i(TAG, "setTunFd name=$name fd=$fd")
            // 追加（不改参数）：establish() 成功即证明 TUN 真的建起来了，供状态机判定 Connected
            lastEstablished = true
            establishedIpv4 = ipv4Address
            // 第四批：**只有成功才清错误**，让「上一次失败原因」能被状态机读到
            lastEstablishError = TunEstablishError.NONE
            AppLogger.i(TAG, "TUN established: $ipv4Address")
            val result = EasyTierJNI.setTunFd(name, fd)
            if (result == 0) {
                AppLogger.i(TAG, "TUN fd set: fd=$fd")
            } else {
                val err = EasyTierJNI.getLastError()
                AppLogger.e(TAG, "setTunFd failed: result=$result error=$err")
            }

            // ── Foreground notification ──
            currentIp = parts[0]
            serviceStartedAt = System.currentTimeMillis()
            // Drop any leftover row (old event / stale status) before re-posting, then
            // startForeground with the single shared id so the shade always holds one entry.
            // 上一行用 ?. 就说明它可能为 null，这里却用 !! —— null 时会 NPE，
            // 而且会被外层 catch(Throwable) 吞掉，表现为「服务起不来但用户只看到连不上」。
            val helper = notificationHelper
            if (helper != null) {
                helper.cancel()
                startForeground(
                    NotificationHelper.NOTIFY_ID_VPN,
                    helper.buildVpnNotification(
                        currentIp, "0s", isRunning = true, langZh = langZh
                    )
                )
            } else {
                AppLogger.w(TAG, "notificationHelper is null — foreground notification skipped")
            }
            // Start periodic notification update
            mainHandler.post(notificationUpdateRunnable)

        } catch (t: Throwable) {
            AppLogger.e(TAG, "onStartCommand exception", t)
            // 第四批：异常同样是「establish 失败」，必须让状态机看见
            lastEstablishError = TunEstablishError.UNKNOWN
            lastEstablishErrorAt = SystemClock.elapsedRealtime()
        }
        return START_STICKY
    }

    /**
     * establish() 失败时做一次只读复核：`prepare()` 不为 null 说明是**授权丢了**，
     * 否则是「被占用 / 系统拒绝」（Clash TUN 这类场景下 prepare() 通常仍返回 null）。
     */
    private fun vpnPermissionLost(): Boolean = try {
        VpnService.prepare(this) != null
    } catch (t: Throwable) {
        AppLogger.w(TAG, "prepare() probe failed: ${t.message}")
        false
    }

    override fun onDestroy() {
        AppLogger.d(TAG, "onDestroy")
        // 追加（原有行为不变）：TUN 已随 service 一起没了。
        // 第四批：这里**刻意不清 lastEstablishError** —— 状态机要靠它解释「为什么没连上」。
        lastEstablished = false
        establishedIpv4 = null
        // Stop notification updates
        mainHandler.removeCallbacks(notificationUpdateRunnable)
        // Cancel the notification so nothing lingers in the shade after disconnect
        notificationHelper?.cancel()
        self = null
        // Android VpnService.super.onDestroy() tears down the TUN internally.
        // Do NOT manually close vpnInterface here — that's what onRevoke is for.
        super.onDestroy()
    }

    override fun onRevoke() {
        AppLogger.d(TAG, "onRevoke: closing fd")
        // 追加（原有行为不变）：fd 已关闭，TUN 不再算「起来了」。
        // 第四批：同 onDestroy —— 不清 lastEstablishError，保留最后一次失败原因。
        lastEstablished = false
        establishedIpv4 = null
        mainHandler.removeCallbacks(notificationUpdateRunnable)
        notificationHelper?.cancel()
        try { vpnInterface?.close() } catch (_: Exception) { }
        vpnInterface = null
        self = null

        // Notify EasyTierManager about external revoke (another VPN app took over).
        // If the user intentionally stopped, _isRunning is already false,
        // so notifyExternalRevoke() won't trigger the interrupted callback.
        try {
            EasyTierManager.getInstance().notifyExternalRevoke()
        } catch (_: Exception) { }

        // 追加（不改变上面的原有行为）：让统一状态机知道隧道被外部接管。
        // 用户主动 stop() 时状态已是 Stopping/Stopped，状态机内部会忽略。
        try {
            NetworkLifecycleManager.getInstance(this).onVpnRevoked()
        } catch (_: Exception) { }

        super.onRevoke()
    }

    /** Update the persistent notification with current IP and duration. */
    private fun updateNotification() {
        try {
            val elapsed = if (serviceStartedAt > 0) {
                val ms = System.currentTimeMillis() - serviceStartedAt
                val sec = ms / 1000
                if (sec < 60) "${sec}s"
                else "${sec / 60}m ${sec % 60}s"
            } else "…"

            notificationHelper?.showVpnNotification(
                ip = currentIp,
                durationText = elapsed,
                isRunning = true,
                langZh = langZh
            )
        } catch (_: Exception) { }
    }

    /** Called by MainActivity to update the IP shown in the notification. */
    fun updateIp(newIp: String?) {
        currentIp = newIp
    }

    private fun parseCidr(cidr: String): Pair<String, Int>? {
        try {
            val p = cidr.split("/")
            return if (p.size == 2) Pair(p[0], p[1].toInt()) else null
        } catch (_: Exception) { return null }
    }
}
