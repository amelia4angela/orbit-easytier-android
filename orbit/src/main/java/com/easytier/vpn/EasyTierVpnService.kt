package com.easytier.vpn

import android.content.Intent
import android.net.VpnService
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
    /** 核心拒绝接住 TUN fd（`setTunFd` 返回非 0）—— TUN 建起来了但没人在读包。 */
    SET_FD_FAILED,
    FOREGROUND_FAILED,
    /** onStartCommand 抛异常（参数非法等）。 */
    UNKNOWN
}

/**
 * EasyTier VPN Service — exactly matching v66 working APK architecture.
 *
 * Key design decisions:
 * - Static volatile `self` for cross-component access (state machine checks self != null)
 * - **onDestroy 显式 close vpnInterface**：`android.net.VpnService` 并没有重写 onDestroy，
 *   `super.onDestroy()` 走的只是 `Service.onDestroy()`，不会关这个 ParcelFileDescriptor；
 *   不关就只能等 GC，重建 TUN 时会持续漏 fd。
 * - onRevoke 关 fd + 清 self，并且**幂等**（tornDown）：它既可能被系统回调，也可能被
 *   EasyTierManager 当普通方法直接调用。
 * - establish/setTunFd 都成功才置 `lastEstablished = true`（状态机判定 Connected 的唯一依据），
 *   失败路径会回滚并拆掉刚建的 TUN。
 * - No automatic restart without a fresh tunnel request.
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

        /** 已建立 TUN 时使用的**完整参数签名**（ipv4/dns/mtu/cidrs），用于幂等判断。 */
        @Volatile
        var establishedSig: String = ""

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
    /**
     * teardown 幂等：onRevoke 既可能由系统回调（主线程），也可能被 EasyTierManager 直接调用（IO 线程）。
     * 必须用原子 CAS —— `if (tornDown) return; tornDown = true` 是 check-then-set，两个线程会同时通过。
     */
    private val tornDown = java.util.concurrent.atomic.AtomicBoolean(false)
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
        lastEstablished = false
        self = this
        // 追加（原有顺序不变）：service 自己保证 EasyTierManager 单例存在 ——
        // 进程被系统重建、Activity 从未创建过时，仍能安全地调 getInstance()。
        runCatching { EasyTierManager.init(this) }
        // 磁贴启动 / 进程被系统重建时 Activity 从未创建过，RuntimeTuning 的档位会是默认值
        // （通知 5s 一刷、日志按 standard）。这里补一次加载，保证任何入口都生效。
        runCatching { com.easytier.RuntimeTuning.load(this) }
        notificationHelper = NotificationHelper(this)
        AppLogger.d(TAG, "Service created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val ipv4Address = intent?.getStringExtra("ipv4_address") ?: run {
            AppLogger.e(TAG, "Missing ipv4_address")
            if (vpnInterface == null) {
                stopSelf(startId)
                NetworkLifecycleManager.getInstance(this) // 冷启动时初始化 Idle 和运行标记
            }
            return START_NOT_STICKY
        }
        val proxyCidrs = intent.getStringArrayListExtra("proxy_cidrs") ?: arrayListOf()
        val name = intent.getStringExtra("instance_name") ?: "default"

        // 默认 1400（与官方一致）；用户若在配置里设了 MTU 且值合法，则用它，
        // 避免「UI 上的 MTU 设置空转」。DNS 同理（空 = 保留系统 DNS）。
        val mtu = intent.getIntExtra("mtu", 0).takeIf { it in 1024..1500 } ?: 1400
        val dnsExtra = intent.getStringExtra("dns_server")?.trim().orEmpty()
        // 参数签名：**所有**会影响 Builder 的输入都要参与，否则「只改了 DNS/MTU」
        // 会被幂等守卫误判成「参数没变」而跳过重建，新参数永远不生效。
        val sig = "$ipv4Address|$dnsExtra|$mtu|${proxyCidrs.sorted()}"

        AppLogger.i(TAG, "onStartCommand: ipv4=$ipv4Address, instance=$name, mtu=$mtu, dns=$dnsExtra")

        // 幂等：参数完全一致且 TUN 仍然健在时直接返回，绝不重复 establish。
        // 重复 establish 会覆盖 vpnInterface 字段（旧 fd 只能等 GC），
        // 并让核心收到第二次 setTunFd。
        if (lastEstablished && self != null && vpnInterface != null && establishedSig == sig) {
            AppLogger.i(TAG, "onStartCommand: TUN already established for $sig — skip")
            return START_NOT_STICKY
        }

        // 先前台化，再进行路由构建、establish 和 JNI 调用。
        try {
            val helper = checkNotNull(notificationHelper)
            helper.createChannels()
            startForeground(NotificationHelper.NOTIFY_ID_VPN,
                helper.buildVpnNotification(null, "0s", isRunning = true, langZh = langZh))
        } catch (t: Throwable) {
            AppLogger.e(TAG, "startForeground failed", t)
            lastEstablishError = TunEstablishError.FOREGROUND_FAILED
            lastEstablishErrorAt = SystemClock.elapsedRealtime()
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val previousIface = vpnInterface
        try {
            val builder = Builder()
            builder.setMtu(mtu)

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

            // Custom DNS pushed into the TUN interface (empty = keep system DNS)。
            // addDnsServer 对非法地址抛 IllegalArgumentException，早前它会把整条 TUN 建立
            // 拖进 catch(Throwable) 并被记成 UNKNOWN；现在先校验，非法就降级为系统 DNS。
            dnsExtra.takeIf { it.isNotEmpty() }?.let { dns ->
                // 只接受 IP 字面量（IPv4 点分 / 含冒号的 IPv6），不做 DNS 解析
                // （`InetAddress.parseNumericAddress` 是隐藏 API，编译期不可见）
                val ok = isIpv4Literal(dns) ||
                    (dns.contains(':') && runCatching { java.net.InetAddress.getByName(dns) }.isSuccess)
                if (ok) {
                    runCatching { builder.addDnsServer(dns) }
                        .onSuccess { AppLogger.i(TAG, "TUN DNS server set to $dns") }
                        .onFailure { AppLogger.w(TAG, "addDnsServer(\"$dns\") 失败，回退系统 DNS：${it.message}") }
                }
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
            // `allowFamily(int)` 自 **API 21** 起可用（官方文档 "Added in API level 21"），
            // minSdk = 23 已完全覆盖，因此无条件调用。
            // 早前误写成 `>= TIRAMISU(33)`，导致 Android 5.1–12L 上 IPv6 一直被系统黑洞，
            // IPv6 peer（如 chao.hsh-chao.top → 240e:…）根本连不上。
            runCatching { builder.allowFamily(OsConstants.AF_INET6) }
                .onFailure { AppLogger.e(TAG, "allowFamily(AF_INET6) failed", it) }

            // ③ 阻塞模式：与官方 APK 对齐，setTunFd 之后核心按阻塞方式读包。
            runCatching { builder.setBlocking(true) }
                .onFailure { AppLogger.e(TAG, "setBlocking failed", it) }

            AppLogger.i(
                TAG,
                "TUN 配置: mtu=$mtu routes=${proxyCidrs + listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16")} " +
                    "disallowSelf=true allowFamilyV6=true blocking=true"
            )

            // 重建前先作废「已建立」状态：此刻旧 fd 即将关闭，isTunUp() 必须立刻变 false，
            // 否则后面的 catch 分支会因 lastEstablished 仍为 true 而吞掉真失败，
            // 让状态机误判 Connected（假连接）。
            lastEstablished = false
            establishedIpv4 = null
            establishedSig = ""
            vpnInterface = null

            vpnInterface = builder.establish()
            if (vpnInterface == null) {
                // establish 失败：旧接口也不能留（它后面会被关掉，隧道已不可用）
                runCatching { previousIface?.close() }
                // 第四批：把失败原因留在静态字段上（TUN 参数一行未改），
                // 由 EasyTierManager.ensureTunEstablished() 立刻读走 → 状态机不再傻等 10s。
                lastEstablishError = if (vpnPermissionLost()) {
                    TunEstablishError.PERMISSION_MISSING
                } else {
                    TunEstablishError.ESTABLISH_NULL
                }
                lastEstablishErrorAt = SystemClock.elapsedRealtime()
                stopSelf(startId)
                AppLogger.e(TAG, "VPN establish returned null (error=$lastEstablishError)")
                return START_NOT_STICKY
            }

            // 用局部快照：字段是 var，stopVpn 路径会置空，跨线程时 !! 可能直接 NPE。
            val iface = vpnInterface ?: run {
                AppLogger.e(TAG, "vpnInterface became null after establish() — abort")
                runCatching { previousIface?.close() }
                stopSelf(startId)
                return START_NOT_STICKY
            }
            val fd = iface.fd
            AppLogger.i(TAG, "setTunFd name=$name fd=$fd")
            val result = EasyTierJNI.setTunFd(name, fd)
            if (result != 0) {
                // 核心没接住这个 fd：TUN 建起来了但没人在读包。
                // **绝不能**把 lastEstablished 置 true —— isTunUp() 是状态机判定 Connected 的
                // 唯一依据，置错会让 UI 报「已连接」，而 10/8 等被劫持的流量全变黑洞，
                // 且重连逻辑永远不会触发。这里直接拆掉这个 TUN 并让上层立刻看到失败。
                val err = EasyTierJNI.getLastError()
                lastEstablished = false
                establishedIpv4 = null
                lastEstablishError = TunEstablishError.SET_FD_FAILED
                lastEstablishErrorAt = SystemClock.elapsedRealtime()
                AppLogger.e(TAG, "setTunFd failed: result=$result error=$err — tearing down TUN")
                runCatching { vpnInterface?.close() }
                vpnInterface = null
                // 旧的 PFD 也不能留着（这条路径以前漏了，配合 5s 冷却反复重建会持续漏 fd）
                runCatching { previousIface?.close() }
                // 服务不该继续活着：此时既没有可用的 TUN，也没走 startForeground，
                // 留着只会让通知/状态显示出「已连接」的假象。
                runCatching { notificationHelper?.cancel() }
                runCatching { stopSelf() }
                return START_NOT_STICKY
            }
            // 新 fd 已经交给核心了，这时才关旧接口：立刻 close 会让刚释放的 fd 号被
            // establish() 重新用掉，而核心可能还在读旧 fd 号（读到的其实是新 TUN）。
            runCatching { previousIface?.close() }
            // 只有核心确实接住 fd 之后才算 TUN 可用（供状态机判定 Connected）
            lastEstablished = true
            establishedIpv4 = ipv4Address
            establishedSig = sig
            tornDown.set(false)
            // 第四批：**只有成功才清错误**，让「上一次失败原因」能被状态机读到
            lastEstablishError = TunEstablishError.NONE
            AppLogger.i(TAG, "TUN established: $ipv4Address (fd=$fd)")

            // ── Foreground notification ──
            currentIp = parts[0]
            serviceStartedAt = System.currentTimeMillis()
            mainHandler.removeCallbacks(notificationUpdateRunnable)
            // Start periodic notification update
            mainHandler.post(notificationUpdateRunnable)

        } catch (t: Throwable) {
            AppLogger.e(TAG, "onStartCommand exception", t)
            if (vpnInterface !== previousIface) runCatching { previousIface?.close() }
            lastEstablishError = TunEstablishError.UNKNOWN
            lastEstablishErrorAt = SystemClock.elapsedRealtime()
            stopSelf(startId)
        }
        return START_NOT_STICKY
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
        // 只有「当前 self 还是我」时才复位静态状态：stop→start 快速交错时，
        // 旧实例的 onDestroy 可能在新实例创建之后才跑，无条件清会把新实例的状态抹掉。
        if (self === this) {
            val unexpected = !tornDown.get()
            lastEstablished = false
            establishedIpv4 = null
            establishedSig = ""
            self = null
            notificationHelper?.cancel()
            if (unexpected) NetworkLifecycleManager.getInstance(this).onTunDestroyed()
        }
        // Stop notification updates
        mainHandler.removeCallbacks(notificationUpdateRunnable)
        // 显式关闭：android.net.VpnService 的方法表里没有重写 onDestroy，
        // super.onDestroy() 走的只是 Service.onDestroy()，不会关这个 ParcelFileDescriptor。
        // 不关就只能等 GC，重建 TUN 时会持续漏 fd。
        runCatching { vpnInterface?.close() }
        vpnInterface = null
        super.onDestroy()
    }

    override fun onRevoke() {
        // 幂等：EasyTierManager.stop() / notifyExternalRevoke() 会把 onRevoke 当普通方法直接调，
        // 而 onRevoke 自己又会回调它们，可能走两遍清理（两次 super.onRevoke、重复诊断事件）。
        if (!tornDown.compareAndSet(false, true)) {
            AppLogger.d(TAG, "onRevoke: already torn down — skip")
            return
        }
        if (self !== this) {
            mainHandler.removeCallbacks(notificationUpdateRunnable)
            runCatching { vpnInterface?.close() }
            vpnInterface = null
            return
        }
        AppLogger.d(TAG, "onRevoke: closing fd")
        // 追加（原有行为不变）：fd 已关闭，TUN 不再算「起来了」。
        // 第四批：同 onDestroy —— 不清 lastEstablishError，保留最后一次失败原因。
        if (self === this) {
            lastEstablished = false
            establishedIpv4 = null
            establishedSig = ""
            self = null
        }
        mainHandler.removeCallbacks(notificationUpdateRunnable)
        notificationHelper?.cancel()
        try { vpnInterface?.close() } catch (_: Exception) { }
        vpnInterface = null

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

        // 隧道已被撤销：服务不该继续以 started 状态挂着（否则 self 残留一个没有 TUN 的实例，
        // 会让 EasyTierManager 的 serviceAlive 判断误认为「正在起」）。
        runCatching { stopSelf() }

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

    /** IPv4 点分十进制字面量校验（不做 DNS 解析）。 */
    private fun isIpv4Literal(s: String): Boolean {
        val parts = s.trim().split('.')
        if (parts.size != 4) return false
        return parts.all { p ->
            p.isNotEmpty() && p.length <= 3 && p.all { it.isDigit() } && p.toInt() in 0..255
        }
    }

    private fun parseCidr(cidr: String): Pair<String, Int>? {
        try {
            val p = cidr.split("/")
            return if (p.size == 2) Pair(p[0], p[1].toInt()) else null
        } catch (_: Exception) { return null }
    }
}
