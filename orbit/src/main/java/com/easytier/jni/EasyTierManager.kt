package com.easytier.jni

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.SystemClock
import com.easytier.AppLogger
import com.easytier.vpn.EasyTierVpnService
import com.easytier.vpn.TunEstablishError
import org.json.JSONObject

/** 解析 IPv4 int32 为字符串 */
internal fun ipv4IntToString(addr: Long): String {
    return "${(addr shr 24) and 0xFF}.${(addr shr 16) and 0xFF}.${(addr shr 8) and 0xFF}.${addr and 0xFF}"
}

/** 核心侧读到的一次网络信息快照（VIP + 代理 CIDR + peer 数）。 */
data class NetworkStatusSnapshot(
    val ipv4: String,
    val cidrs: List<String>,
    /** 当前实例已建立的 peer 数（0 = 还没握上手，用于 NODE_UNREACHABLE 判定）。 */
    val peerCount: Int = 0
)

/**
 * 一次核心状态探测的**完整**结果（比 [NetworkStatusSnapshot] 多了「核心在不在跑」）。
 * `readNetworkStatusBlocking()` 会把「读不到 VIP」和「核心根本没跑」混成 null，
 * 诊断要区分这两者（例如 DNS_FAIL 需要「核心 running 但没 VIP」），所以单独提供一个入口。
 */
data class NetworkProbe(
    /** 核心自报 running=true。 */
    val coreRunning: Boolean,
    /** 已分到 VIP 时的 `addr/len`，否则 null。 */
    val ipv4: String?,
    val cidrs: List<String>,
    val peerCount: Int,
    /** 核心自报的 error_msg（没报错时为 null）。 */
    val errorMsg: String?
)


/** WireGuard 门户的单个客户端运行状态（来自 RPC `VpnPortalRpc.GetVpnPortalInfo`）。 */
data class PortalClient(
    val name: String,
    val virtualIp: String,
    /** online / connecting / offline / error / unknown */
    val state: String,
    /** 客户端来源地址，离线时为空。 */
    val endpoint: String,
    /** 出错时的原因。 */
    val error: String,
    /** 完整的 WireGuard 客户端配置文本，可直接复制给用户在官方 App 里导入。 */
    val clientConfig: String
)

/** WireGuard 门户整体运行状态。 */
data class PortalInfo(
    val listener: String,
    val clients: List<PortalClient>
) {
    val onlineCount: Int get() = clients.count { it.state == "online" }
}

/** ACL 单条规则的命中统计。 */
data class AclRuleHit(
    val name: String,
    val action: String,
    val packets: Long,
    val bytes: Long
)

/** ACL 整体统计。 */
data class AclStats(
    val rules: List<AclRuleHit>,
    /** 全局计数器（key 由核心定义，如 total_dropped 之类）。 */
    val global: Map<String, Long>
) {
    val totalPackets: Long get() = rules.sumOf { it.packets }
}

/**
 * `ensureTunEstablished()` 的结果 —— 让调用方（网络状态机）知道下一步该做什么。
 *
 * 注意：这里的每个值都是**观测结论**，不是「意图」。
 * [STARTING] 表示「已经发起过 startService，等 `EasyTierVpnService.isTunUp()` 变 true」，
 * 绝不代表隧道已经可用。
 */
enum class TunEnsureResult {
    /** `establish()` 已成功，且就是这一组 ipv4 + CIDR。 */
    ALREADY_UP,
    /** 已（重新）发起 startService，正在等 TUN 起来。 */
    STARTING,
    /** 无 TUN 模式：核心本身就是隧道，不需要 VpnService。 */
    NO_TUN_MODE,
    /** 没有 VPN 授权：裸调 startService 会静默失败，必须先让用户授权。 */
    NEED_PERMISSION,
    /**
     * TUN 被**明确拒绝**：被其他 VPN 占用（`establish()` 返回 null 但 `prepare()` 为 null）、
     * 失去授权、或 `startService` 根本发不出去。
     *
     * 关键区别：这不是「还在起」。[STARTING] 会让上层等满 `TUN_ESTABLISH_TIMEOUT_MS`(10s)，
     * 而 [TUN_BLOCKED] 必须被立刻当成失败处理（否则 UI 永久停在「正在启动」）。
     */
    TUN_BLOCKED,
    /** 参数不合法 / 内部异常，本次没发起。 */
    FAILED
}

/**
 * EasyTier 管理类 — 单例，使用 applicationContext，不受 Activity 生命周期影响。
 *
 * 这是 后台保活 的核心：
 * - 单例通过 companion object 持有，Activity 被销毁后管理器继续运行
 * - 使用 applicationContext 启动/停止 VpnService，不依赖 Activity
 * - Activity 重新创建时通过 getInstance().isRunning 重建 UI 连接
 * - 只有用户主动点击"停止"或调 stop() 才会真正停止 VPN
 *
 * 线程约定（网络生命周期修复后）：
 * - [start] / [stop] / [readNetworkStatusBlocking] 都会做**同步 native 调用**，
 *   必须在 IO 线程调用。上层统一入口是 `com.easytier.net.NetworkLifecycleManager`
 *   （它负责串行化、超时和状态机），UI 层不要直接调这几个方法。
 * - 本类不再自带监控 Handler/定时器：原来的主线程监控循环已移交
 *   `NetworkLifecycleManager` 的协程循环（2s，IO 线程）。
 */
class EasyTierManager private constructor(
    private val appContext: Context
) {
    companion object {
        private const val TAG = "EasyTierManager"

        /** start() 返回码：已有一次启动在进行中（不是成功，别再等 VIP）。 */
        const val START_ALREADY_IN_FLIGHT = -2

        /** start() 返回码：核心正以**不同配置**在运行，必须先停止（不是成功）。 */
        const val START_CONFIG_MISMATCH = -3

        /** start() 返回码：本次启动被 stop()/外部接管作废（实例已收回，不是成功）。 */
        const val START_SUPERSEDED = -4

        @Volatile
        private var instance: EasyTierManager? = null

        /** 初始化单例 — 建议在 Application.onCreate() 或 Activity.onCreate() 调用一次 */
        fun init(context: Context) {
            if (instance == null) {
                synchronized(this) {
                    if (instance == null) {
                        val appCtx = context.applicationContext
                        instance = EasyTierManager(appCtx)
                        AppLogger.i(TAG, "EasyTierManager singleton initialized")
                    }
                }
            }
        }

        /** 获取单例 — 未初始化时抛出异常 */
        fun getInstance(): EasyTierManager {
            return instance ?: throw IllegalStateException("EasyTierManager not initialized. Call init() first.")
        }

        /** 是否正在运行 — 可被 Activity 静态检查 */
        @JvmStatic
        val isRunning: Boolean
            get() = instance?.isRunningInternal ?: false
    }

    // ── 实例状态 ──
    // 这几个字段跨线程读写（start 在调用方 IO 线程写，probe/tunKey 在监控协程读，
    // getStatus 在主线程读），缺 @Volatile 会读到陈旧实例名 → 误判 stale-vip / 无谓重建 TUN。
    @Volatile private var currentInstanceName: String = ""
    @Volatile private var currentNoTunMode: Boolean = false
    /** Custom DNS to push into the TUN interface (null = keep system DNS) */
    @Volatile private var currentDnsServer: String? = null
    /** 最近一次成功启动用的 TOML（用于取用户配置的 MTU 等） */
    @Volatile private var currentNetworkConfig: String = ""
    /**
     * 配置里的手动路由（顶层 `routes`）—— 必须加入 Android VpnService 路由表。
     *
     * 注意：这些路由之前只写进了 TOML 交给 EasyTier 核心，`VpnService.Builder`
     * 完全没用到；而核心在 Android 上不负责设置系统路由，所以填了也不生效。
     */
    @Volatile private var currentManualRoutes: List<String> = emptyList()
    /**
     * 配置里是否选择了出口节点（顶层 `exit_nodes` 非空）。
     *
     * 出口模式下需要自动给 VpnService 加 IPv4 默认路由 `0.0.0.0/0`；
     * EasyTier 2.6.4 的 exit node 不会在路由 `proxy_cidrs` 里通告默认路由，
     * 不加的话公网流量永远走手机本地网络，根本到不了出口节点。IPv6 不接管，
     * 因为没有 IPv6 出口支持，保持直连。
     */
    @Volatile private var currentExitMode: Boolean = false
    /** startService 抛出的异常（用于区分「暂时性后台限制」与「终态失败」） */
    @Volatile private var lastStartServiceError: Throwable? = null

    /**
     * 「用户/我们自己正在主动停止」标志。
     *
     * 为什么需要：`stop()` 现在把 `_isRunning` 放到 finally 才置 false（修并发 start 的竞态），
     * 而 `onRevoke()` 内部会回调 [notifyExternalRevoke]，那条路径靠 `if (_isRunning)` 区分
     * 「用户主动停止」与「被别的 VPN 顶掉」。`_isRunning` 不再提前置 false 之后，这个判别就失效了：
     * 每次正常停止都会被误当成「被接管」，产生假告警 + 重复 close/stopAllInstances + 误触发回调。
     */
    @Volatile private var stopping = false

    /**
     * 「有一次启动正在进行」，值是那次启动所属的 [stopEpoch]（0 = 没有进行中的启动）。
     *
     * 为什么不用布尔：native 可能永久卡住，若标志只能由 start() 自己的 finally 清除，
     * 一旦卡死就永久拒绝启动（返回 -2），应用再也起不来核心。带上代数后，
     * stop() / 外部接管 / 停止超时兜底都能把它作废（写 0），下一次启动才能继续。
     */
    @Volatile private var startInFlightEpoch = 0L

    /**
     * 停止代数：每次 stop() 完成后 +1。
     *
     * 为什么要它：`stopping` 只在 stop() 执行**期间**为 true。若一次启动的同步 JNI
     * 恰好在 stop() 结束之后才返回 0，`stopping` 已经复位，启动方就会把 `_isRunning`
     * 置回 true —— 核心其实刚被杀掉，于是又回到「标志在跑、核心已死」的老问题。
     * 所以启动方在发起前记下代数，返回时对比，变了就作废本次启动。
     */
    @Volatile private var stopEpoch = 0L

    @Volatile
    private var _isRunning = false
    val isRunningInternal: Boolean get() = _isRunning

    @Volatile
    private var currentIpv4: String? = null
        private set
    @Volatile
    private var currentProxyCidrs: List<String> = emptyList()
        private set

    /**
     * TUN 幂等标记：「已经为哪一组 `实例名|ipv4|CIDR` 建过 TUN」。
     *
     * 为什么需要它：监控循环每 2s 读一次 VIP，以前只要 `onNetworkChanged` 被触发就
     * 无条件 `startVpnService` —— VIP 没变时也会反复 startService，重复 `establish()`
     * 会顶掉上一次的 fd。现在只有下面三种情况才会（重）建：
     * 1. 还没建过（`tunStartedFor` 为空）；
     * 2. 参数变了（实例名 / ipv4 / CIDR 集合任一不同）→ `restartVpnService`；
     * 3. 参数没变但 TUN 已经没了（service 被系统回收 / establish 失败）→ 重新 startService。
     * 参数没变且 TUN 活着 → 什么都不做。
     */
    @Volatile
    private var tunStartedFor: String = ""

    // ── Activity 回调（Activity 在 onResume/onPause 时设置/清除） ──
    /** 当监控到 IP/CIDR 变化时回调 —— 由 NetworkLifecycleManager 的监控协程在 IO 线程调用 */
    var onNetworkChanged: ((ipv4: String, cidrs: List<String>) -> Unit)? = null
    /** 状态更新回调 — 给 Activity 实时更新 UI */
    var onStatusUpdate: ((status: String) -> Unit)? = null
    /** 停止回调 — Activity 清理 UI */
    var onStopped: (() -> Unit)? = null
    /** VPN 被外部中断回调（其他 VPN 应用启动时触发） */
    var onVpnRevoked: (() -> Unit)? = null

    // ── 公开 API ──

    /**
     * 启动 EasyTier 实例（**同步 JNI，必须在 IO 线程调用**）
     *
     * 原来这里还会 post 一个主线程监控循环；现在监控由
     * `com.easytier.net.NetworkLifecycleManager` 的协程循环负责，本方法只负责启动核心。
     *
     * @return `0` = 成功（含「同配置已在运行」的幂等）；
     *         `-1` = 抛异常；`-2` = 已有启动在进行中；`-3` = 核心正以其他配置运行；
     *         `-4` = 本次启动被停止/接管作废；其它负数为 native 错误码。
     */
    /**
     * 启动 EasyTier 实例（**同步 JNI，必须在 IO 线程调用**）
     *
     * **刻意不在方法上 @Synchronized**：`runNetworkInstance` 是同步 JNI，可能长时间不返回。
     * 而 stop() / startVpnService() / ensureTunEstablished() 都要同一把实例监视器 ——
     * 一旦把这段 JNI 放进锁里，native 卡住时用户点「停止」会永久阻塞（界面完全没反应），
     * 而且每次重试都会再占掉一个 Dispatchers.IO 线程。所以：
     * - 「启动」之间的串行化改用 [startInFlightEpoch] 标志（见 [beginStart]）；
     * - 停止路径永远能立刻进锁执行，不被 native 拖住。
     */
    fun start(instanceName: String, networkConfig: String, noTunMode: Boolean = false, dnsServer: String? = null): Int {
        val dns = dnsServer?.trim()?.takeIf { it.isNotEmpty() }
        when (val gate = beginStart(instanceName, networkConfig)) {
            StartGate.OK -> Unit
            // 已经以**完全相同的配置**在运行：幂等，算成功
            StartGate.ALREADY_SAME -> return 0
            // 其它情况一律如实报错。这里绝不能 return 0 —— 0 在调用方等价于「启动成功」，
            // 会让状态机去等一个根本不存在的实例（「假装成功」）。
            StartGate.IN_FLIGHT -> return START_ALREADY_IN_FLIGHT
            StartGate.CONFIG_MISMATCH -> return START_CONFIG_MISMATCH
        }
        if (dns != null) AppLogger.i(TAG, "Custom DNS will be pushed to TUN: $dns")

        // 记下启动开始时的「代数」：若这期间 stop() 跑过（代数变化），本次启动的结果必须作废。
        val epochAtStart = stopEpoch
        try {
            val result = EasyTierJNI.runNetworkInstance(networkConfig)
            if (result == 0) {
                if (stopping || stopEpoch != epochAtStart) {
                    // 启动期间用户已经点了停止 / 被外部接管：绝不能把状态翻回「运行中」，
                    // 也**不能返回 0** —— 0 在调用方等价于「启动成功」，会让状态机去等一个
                    // 已经被我们收回的实例（又是假成功）。这里返回独立的「已被取代」码。
                    AppLogger.w(TAG, "start superseded by stop (epoch $epochAtStart -> $stopEpoch)")
                    runCatching { EasyTierJNI.stopAllInstances() }
                    return START_SUPERSEDED
                }
                // 参数只在**真正启动成功**后才落库：否则失败时 currentInstanceName 会变成
                // 一个并不存在的实例名，后续 tunKey / RPC / probe 全部基于错误身份。
                currentInstanceName = instanceName
                currentNoTunMode = noTunMode
                currentDnsServer = dns
                currentNetworkConfig = networkConfig
                currentManualRoutes = tomlStringArray(networkConfig, "routes")
                currentExitMode = tomlStringArray(networkConfig, "exit_nodes").isNotEmpty()
                // 新的一次启动：上一轮 TUN 的参数记忆作废（实例名可能变了）
                tunStartedFor = ""
                _isRunning = true
                AppLogger.i(TAG, "EasyTier instance started: $instanceName")
                onStatusUpdate?.invoke("Starting...")
            } else {
                val error = EasyTierJNI.getLastError()
                AppLogger.e(TAG, "runNetworkInstance failed: result=$result error=$error")
                onStatusUpdate?.invoke("Start failed: $error")
            }
            return result
        } catch (e: Exception) {
            AppLogger.e(TAG, "Exception in start", e)
            onStatusUpdate?.invoke("Error: ${e.message}")
            return -1
        } finally {
            // 只清「属于本次启动」的标记：期间可能已被 stop() 换代，别把新一代的标志清掉
            if (startInFlightEpoch == epochAtStart + 1 || startInFlightEpoch == epochAtStart) {
                startInFlightEpoch = 0L
            }
        }
    }

    /**
     * 「可以开始一次新启动吗」的原子判定。
     *
     * - 已在运行：如果**参数和上次一致**，直接当成功（幂等）；
     *   参数不一致说明上一次停止没真正完成，必须如实报错，不能假成功 ——
     *   否则用户改完配置点启动，会在旧 mesh 里「连上」，UI 显示新配置已生效。
     * - 已有启动在进行中：也返回 false（避免并发启动出两个 native 实例）。
     */
    @Synchronized
    private fun beginStart(instanceName: String, networkConfig: String): StartGate {
        if (startInFlightEpoch != 0L) {
            // 只有「属于当前这一代」的启动才算真的在飞；代数已经变了说明那次启动
            // 已被 stop()/接管作废（native 可能永远不返回），此时必须放行新启动，
            // 否则会永久 -2、应用再也起不来核心。
            if (startInFlightEpoch > stopEpoch) {
                AppLogger.w(TAG, "EasyTier start already in flight — ignoring duplicate start")
                return StartGate.IN_FLIGHT
            }
            AppLogger.w(TAG, "startInFlight epoch $startInFlightEpoch is stale (stopEpoch=$stopEpoch) — reclaiming")
            startInFlightEpoch = 0L
        }
        if (_isRunning) {
            val same = currentInstanceName == instanceName && currentNetworkConfig == networkConfig
            if (same) {
                AppLogger.w(TAG, "EasyTier is already running with identical config")
                return StartGate.ALREADY_SAME
            }
            AppLogger.e(
                TAG,
                "EasyTier is still running with a DIFFERENT config " +
                    "(running=$currentInstanceName, requested=$instanceName) — refusing to fake success"
            )
            onStatusUpdate?.invoke("Stop the running instance first (config changed)")
            return StartGate.CONFIG_MISMATCH
        }
        startInFlightEpoch = stopEpoch
        return StartGate.OK
    }

    /** [beginStart] 的判定结果。 */
    private enum class StartGate { OK, ALREADY_SAME, IN_FLIGHT, CONFIG_MISMATCH }

    /**
     * 停止 EasyTier 实例（**同步 JNI，必须在 IO 线程调用**）
     * 这是停止 VPN 的唯一途径 — Activity 销毁不会调用此方法
     */
    @Synchronized
    fun stop() {
        // 注意：`startInFlightEpoch` 也要进来清理 —— 启动正在进行（同步 JNI 还没返回）时
        // 用户点停止，`_isRunning` 还是 false，但 native 实例可能已经起来了。
        if (!_isRunning && startInFlightEpoch == 0L) {
            AppLogger.w(TAG, "EasyTier is not running")
            tunStartedFor = ""
            return
        }

        // 顺序与锁都很关键：
        // ① 先停 Rust 实例，让它不再持有这个 fd 读包 —— 旧实现先 close(fd) 再 stopAllInstances，
        //    核心可能在已关闭（甚至已被复用的）fd 号上继续 read/write。
        // ② `_isRunning` 必须**最后**才置 false。旧实现先置 false 再清理，中间窗口进来的
        //    start() 会看到 false 直接启动，随后被这一轮 in-flight 的 stopAllInstances() 杀掉，
        //    _isRunning 却留在 true，之后所有 start() 都 return 0「假装成功」。
        stopping = true
        try {
            runCatching { EasyTierJNI.stopAllInstances() }
                .onFailure { AppLogger.e(TAG, "stopAllInstances failed", it) }
            runCatching { EasyTierVpnService.self?.onRevoke() }
                .onFailure { AppLogger.w(TAG, "onRevoke failed: ${it.message}") }
            runCatching { stopVpnService() }
                .onFailure { AppLogger.w(TAG, "stopVpnService failed: ${it.message}") }
            AppLogger.i(TAG, "EasyTier instance stopped: $currentInstanceName")
        } finally {
            // 无论上面哪一步失败，状态都必须复位（否则 UI 显示已停止、内部还以为在跑）
            currentIpv4 = null
            currentProxyCidrs = emptyList()
            currentManualRoutes = emptyList()
            currentExitMode = false
            tunStartedFor = ""
            _isRunning = false
            stopping = false
            // 作废任何在飞的启动，再推进代数（顺序：先清标志再换代）
            startInFlightEpoch = 0L
            stopEpoch++
        }

        onStopped?.invoke()
    }

    // ── VpnService 生命周期 ──

    /** 重启 VpnService（IP/CIDR 变化时）。@return false = startService 没发出去 */
    @Synchronized
    fun restartVpnService(ipv4: String, proxyCidrs: List<String>): Boolean {
        try {
            if (currentNoTunMode) {
                AppLogger.i(TAG, "No-TUN mode, skipping VpnService restart")
                return true
            }
            stopVpnService()
            return startVpnService(ipv4, proxyCidrs)
        } catch (e: Exception) {
            AppLogger.e(TAG, "Exception in restartVpnService", e)
            return false
        }
    }

    /**
     * 启动 VpnService — 使用 applicationContext
     *
     * @return false = `startService` 本身失败（后台启动限制 / SecurityException 等）——
     * 这种情况不会有 `onStartCommand`，必须让调用方立刻知道，不能白等 establish 超时。
     */
    @Synchronized
    fun startVpnService(ipv4: String, proxyCidrs: List<String>): Boolean {
        return try {
            val intent = Intent(appContext, EasyTierVpnService::class.java)
            intent.putExtra("ipv4_address", ipv4)
            intent.putStringArrayListExtra("proxy_cidrs", ArrayList(proxyCidrs))
            intent.putExtra("instance_name", currentInstanceName)
            intent.putStringArrayListExtra("manual_routes", ArrayList(currentManualRoutes))
            intent.putExtra("exit_mode", currentExitMode)
            currentDnsServer?.let { intent.putExtra("dns_server", it) }
            tunMtuFrom(currentNetworkConfig)?.let { intent.putExtra("mtu", it) }
            lastStartServiceError = null
            appContext.startService(intent)
            AppLogger.i(
                TAG,
                "VpnService started - IPv4: $ipv4, CIDRs: $proxyCidrs, " +
                    "manualRoutes: $currentManualRoutes, exitMode: $currentExitMode, DNS: $currentDnsServer"
            )
            true
        } catch (e: Exception) {
            // 记录异常类型：Android 12+ 后台启动限制抛 IllegalStateException 属**暂时性**失败，
            // 不能和 SecurityException 一样被判成终态 TUN_BLOCKED。
            lastStartServiceError = e
            AppLogger.e(TAG, "Exception in startVpnService", e)
            false
        }
    }

    /** 从生成的 TOML 里取用户配置的 MTU（`[flags] mtu = N`）；没有或越界返回 null。 */
    private fun tunMtuFrom(toml: String): Int? =
        Regex("(?m)^\\s*mtu\\s*=\\s*(\\d{3,4})\\s*$").find(toml)
            ?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1024..1500 }

    /**
     * **确保 VIP 对应的 TUN 已经建立** —— 这是「谁建 TUN」的唯一入口。
     *
     * 设计要点（第三批）：建 TUN 不再依赖 Activity。任何持有核心的流程
     * （用户点击启动 / QS Tile / 断线恢复）都只需调本方法，然后在
     * [EasyTierVpnService.isTunUp] 变为 true 之后才允许把状态置为 Connected。
     *
     * 幂等（见 [tunStartedFor]）：
     * - 参数没变 + TUN 活着        → [TunEnsureResult.ALREADY_UP]，不动服务
     * - 参数没变 + 已发起但还没起来 → [TunEnsureResult.STARTING]，**不重复 startService**
     * - 参数变了（IP/CIDR/实例）    → `restartVpnService`（先 stop 再 start）
     * - 参数没变但服务已不在        → 重新 `startVpnService`
     * - establish 已明确失败         → [TunEnsureResult.TUN_BLOCKED]（**立刻**报失败，绝不白等超时）
     *
     * 授权前置检查：[VpnService.prepare] 不为 null 时**绝不**裸调 startService
     * （那会静默失败或抛 SecurityException），改为返回 [TunEnsureResult.NEED_PERMISSION]，
     * 由状态机置 `WaitingVpnPermission` 并让 UI 弹系统授权框。
     *
     * @return 见 [TunEnsureResult]，调用方必须据此决定状态，不能假定「已发起 = 已连上」
     */
    @Synchronized
    fun ensureTunEstablished(ipv4: String, proxyCidrs: List<String>): TunEnsureResult {
        if (currentNoTunMode) {
            AppLogger.d(TAG, "ensureTun: no-TUN mode, core itself is the tunnel")
            return TunEnsureResult.NO_TUN_MODE
        }
        if (ipv4.isBlank()) return TunEnsureResult.FAILED

        // 授权前置检查（读系统状态，不弹框；弹框只能由 Activity 做）
        val needsPermission = try {
            VpnService.prepare(appContext) != null
        } catch (t: Throwable) {
            AppLogger.w(TAG, "ensureTun: VpnService.prepare failed: ${t.message}")
            true
        }
        if (needsPermission) {
            AppLogger.i(TAG, "ensureTun: VPN permission missing — not starting service")
            return TunEnsureResult.NEED_PERMISSION
        }

        val key = tunKey(ipv4, proxyCidrs)
        val serviceAlive = EasyTierVpnService.self != null
        if (key == tunStartedFor && serviceAlive) {
            if (EasyTierVpnService.isTunUp()) {
                AppLogger.d(TAG, "ensureTun: already up for $ipv4")
                return TunEnsureResult.ALREADY_UP
            }
            // 第四批：这一组参数此前 establish() **明确失败过**（lastEstablishError 只在成功时清 NONE）
            // → 不能再走 STARTING 让上层白等 10s，直接报 TUN_BLOCKED，并作废参数记忆，
            //   否则下一轮还会因为 key == tunStartedFor && serviceAlive 落回这个分支。
            blockedError()?.let { err ->
                tunStartedFor = ""
                AppLogger.w(TAG, "ensureTun: establish already failed ($err) for $ipv4 — blocked")
                return TunEnsureResult.TUN_BLOCKED
            }
            // 已经发起过、establish 还没完成：不能再发一次 startService（会重复 establish 顶掉 fd）
            AppLogger.d(TAG, "ensureTun: already starting for $ipv4")
            return TunEnsureResult.STARTING
        }

        val callStartedAt = SystemClock.elapsedRealtime()
        val hadPrevious = tunStartedFor.isNotEmpty()
        return try {
            val startedOk = if (hadPrevious) {
                AppLogger.i(TAG, "ensureTun: params changed ($tunStartedFor -> $key), restarting service")
                restartVpnService(ipv4, proxyCidrs)
            } else {
                AppLogger.i(TAG, "ensureTun: first start for $ipv4")
                startVpnService(ipv4, proxyCidrs)
            }
            if (!startedOk) {
                // startService 自己就失败了：不会有 onStartCommand，也不会有 establish。
                tunStartedFor = ""
                val err = lastStartServiceError
                // 后台启动限制是**暂时性**的（回到前台/拿到豁免后可能成功），
                // 判成终态 TUN_BLOCKED 会让自动恢复彻底放弃。
                if (err is IllegalStateException) {
                    AppLogger.w(TAG, "ensureTun: startService blocked by background limits — retryable")
                    return TunEnsureResult.FAILED
                }
                AppLogger.e(TAG, "ensureTun: startService failed for $ipv4 — blocked", err)
                return TunEnsureResult.TUN_BLOCKED
            }
            tunStartedFor = key
            // 第四批：startService 之后**立即**看一眼 establish 是否已经失败（同进程里
            // onStartCommand 跑在服务线程，可能在返回前就完成了 establish）。
            // 命中就马上返回 TUN_BLOCKED，把「失败原因」送到状态机，而不是留给它 10s 超时。
            val freshErr = establishErrorSince(callStartedAt)
            if (freshErr != null) {
                tunStartedFor = ""
                AppLogger.w(TAG, "ensureTun: establish failed right away ($freshErr) — blocked")
                return TunEnsureResult.TUN_BLOCKED
            }
            TunEnsureResult.STARTING
        } catch (e: Exception) {
            // 只捕 Exception：Error（OOM / StackOverflow / UnsatisfiedLinkError）应当传播，
            // 不该被重试逻辑吞成「可重试的 TUN 失败」（与本文件 callInstanceRpc 的策略一致）。
            AppLogger.e(TAG, "ensureTun: failed", e)
            TunEnsureResult.FAILED
        }
    }

    /**
     * 最近一次 establish 失败（NONE → null）。
     * **只在 establish 成功后才被清空**，所以「非 null」= 这一组 TUN 的最后一次尝试是失败的。
     */
    private fun blockedError(): TunEstablishError? =
        EasyTierVpnService.lastEstablishError.takeIf { it != TunEstablishError.NONE }

    /**
     * 供状态机轮询：`sinceMs`（`SystemClock.elapsedRealtime()`）之后是否出现过新的 establish 失败。
     *
     * 为什么需要它：`startService` 是异步的，失败可能在本调用返回之后才发生。状态机在等
     * `isTunUp()` 的循环里用这个方法**提前跳出**，从而把 10s 的超时白等压缩到 ≤200ms。
     * 只读静态字段，不发起任何动作，可在任意线程调用。
     */
    fun establishErrorSince(sinceMs: Long): TunEstablishError? =
        blockedError()?.takeIf { EasyTierVpnService.lastEstablishErrorAt >= sinceMs }

    /** 当前 TUN 是否为「这一组 ipv4 + CIDR」而建（供状态机做快路径判断）。 */
    fun isTunTrackedFor(ipv4: String, proxyCidrs: List<String>): Boolean {
        val key = tunStartedFor
        return key.isNotEmpty() && key == tunKey(ipv4, proxyCidrs)
    }

    // key 必须覆盖所有影响 Builder 的参数：只改自定义 DNS 而 key 不变时，
    // ensureTunEstablished 会返回 ALREADY_UP，新 DNS 永远不会被 push 进 TUN。
    private fun tunKey(ipv4: String, proxyCidrs: List<String>): String =
        "$currentInstanceName|$ipv4|${currentDnsServer ?: ""}|${tunMtuFrom(currentNetworkConfig) ?: ""}|" +
            "exit=$currentExitMode|routes=${currentManualRoutes.sorted().joinToString(",")}|" +
            "${proxyCidrs.sorted().joinToString(",")}"

    /**
     * 从 [TomlUtils.buildToml] 生成的 TOML 中读取顶层字符串数组（`exit_nodes`、`routes`）。
     *
     * buildToml 固定把数组写成单行 `key = ["a", "b"]`，且值（IP/CIDR）不含 `]` 与转义符，
     * 用正则足够；读不到返回空列表。后续若改成多行数组需改为完整 TOML 解析。
     */
    private fun tomlStringArray(toml: String, key: String): List<String> {
        val line = Regex("(?m)^\\s*${Regex.escape(key)}\\s*=\\s*\\[([^\\]]*)]\\s*$")
            .find(toml) ?: return emptyList()
        return Regex("\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(line.groupValues[1]).map { m ->
            m.groupValues[1].replace("\\\"", "\"").replace("\\\\", "\\")
        }.toList()
    }

    /** 停止 VpnService — 使用 applicationContext */
    @Synchronized
    private fun stopVpnService() {
        try {
            val intent = Intent(appContext, EasyTierVpnService::class.java)
            appContext.stopService(intent)
            AppLogger.i(TAG, "VpnService stopped")
        } catch (e: Exception) {
            AppLogger.e(TAG, "Exception in stopVpnService", e)
        }
    }

    // ── 监控 ──

    /**
     * 读一次核心网络信息并解析出 VIP / 代理 CIDR。
     *
     * **同步 JNI（`collectNetworkInfos`）+ JSON 解析，必须在 IO 线程调用。**
     * 原实现挂在主线程 Handler 上每 3s 调一次，是启动卡死的根因之一（审计 B2）；
     * 现在由 `NetworkLifecycleManager` 的协程循环（2s、Dispatchers.IO）驱动。
     *
     * @return null = 核心还没就绪 / info 里没有本实例 / 还没读到 VIP
     */
    fun readNetworkStatusBlocking(): NetworkStatusSnapshot? {
        val probe = probeNetworkStatusBlocking() ?: return null
        val vip = probe.ipv4 ?: return null
        return NetworkStatusSnapshot(vip, probe.cidrs, probe.peerCount)
    }


    /**
     * 查 WireGuard 门户的运行状态 —— 谁在线、从哪连的、有没有出错。
     *
     * 只写配置看不到效果，这个接口让「配了」变成「能看见在跑」。
     * 顺带返回每个客户端的完整 WireGuard 配置文本（`clientConfig`），
     * 可以直接复制到官方 WireGuard App 导入，省掉手工拼配置。
     *
     * 门户未开启时核心会抛异常，这里吞掉返回 null（不打扰 UI）。
     */
    fun requestPortalInfo(): PortalInfo? {
        val inst = currentInstanceName
        if (inst.isEmpty()) {
            // 每个提前返回都要留痕 —— 之前全靠 `?: return null`，UI 上只看到「不可用」，
            // 完全没法判断卡在哪一步（实例没起？RPC 失败？字段名不对？）。
            AppLogger.w(TAG, "requestPortalInfo: instance name is empty (not started yet)")
            return null
        }
        return try {
            val req = instanceSelectorJson(inst)
            // 服务名必须带 `Service` 后缀 —— 核心白名单在
            // easytier-core/src/management/instance_rpc/full.rs 里按字面量匹配：
            //   "api.instance.VpnPortalRpcService" => VpnPortalRpc::json_call_method(...)
            //   _ => Err(InvalidServiceKey)
            // 少这个后缀会直接落到 `_` 分支被拒，UI 上就只看到「门户状态不可用」，
            // 而核心侧门户其实一直在正常跑（VpnPortalStarted）。
            val resp = callInstanceRpc("api.instance.VpnPortalRpc", "GetVpnPortalInfo", req)
            if (resp == null) {
                AppLogger.w(TAG, "requestPortalInfo: JNI callJsonRpc returned null (inst=$inst, req=$req)")
                return null
            }
            // 不要把响应体打进日志 —— VpnPortalClientInfo.client_config (field 8)
            // 是完整的 WireGuard 客户端配置，含客户端私钥。日志页会被截图外传，
            // 只记录结构摘要（字段名 + 客户端数量），足够定位问题又不泄露密钥。
            val root = JSONObject(resp)
            AppLogger.d(
                TAG,
                "requestPortalInfo ok(${resp.length}B): keys=${root.keys().asSequence().toList()} " +
                    "clients=${root.optJSONObject("vpn_portal_info")
                        ?.optJSONArray("clients")?.length() ?: root.optJSONObject("vpnPortalInfo")
                        ?.optJSONArray("clients")?.length()}"
            )
            val info = root.optJSONObject("vpn_portal_info")
                ?: root.optJSONObject("vpnPortalInfo")
            if (info == null) {
                AppLogger.w(
                    TAG,
                    "requestPortalInfo: response has no vpn_portal_info / vpnPortalInfo; keys=" +
                        root.keys().asSequence().toList() +
                        " form=${resp.take(120).replace(Regex("[A-Za-z0-9+/=]{40,}"), "<redacted>")}"
                )
                return null
            }

            val clients = mutableListOf<PortalClient>()
            (info.optJSONArray("clients"))?.let { arr ->
                for (i in 0 until arr.length()) {
                    val c = arr.optJSONObject(i) ?: continue
                    clients.add(
                        PortalClient(
                            name = c.optStrAny("name"),
                            virtualIp = c.optStrAny("virtual_ip", "virtualIp"),
                            // 枚举是字符串（VPN_PORTAL_CLIENT_STATE_*），按 optInt 读会恒 0，
                            // 之前在线数因此永远是 0
                            state = parsePortalClientState(c),
                            endpoint = c.optStrAny("endpoint"),
                            error = c.optStrAny("error"),
                            clientConfig = c.optStrAny("client_config", "clientConfig")
                        )
                    )
                }
            }
            PortalInfo(
                listener = info.optStrAny("listener"),
                clients = clients
            )
        } catch (t: Throwable) {
            AppLogger.w(TAG, "requestPortalInfo failed: ${t.javaClass.simpleName}: ${t.message}", t)
            null
        }
    }

    /**
     * 查 ACL 规则的命中统计 —— 哪条规则生效了、拦了多少包。
     *
     * ACL 配了不代表规则写对了。这里能直接看到每条规则的 packet/byte 计数，
     * 配错了（比如 default_action 写反）一眼就能发现。
     */
    fun requestAclStats(): AclStats? {
        val inst = currentInstanceName
        if (inst.isEmpty()) return null
        return try {
            val req = instanceSelectorJson(inst)
            // 同样必须带 Service 后缀（AclManageRpcService），理由见 requestPortalInfo
            val resp = callInstanceRpc("api.instance.AclManageRpc", "GetAclStats", req)
            if (resp == null) {
                AppLogger.w(TAG, "requestAclStats: JNI callJsonRpc returned null (inst=$inst)")
                return null
            }
            val root = JSONObject(resp)
            AppLogger.d(TAG, "requestAclStats ok(${resp.length}B): keys=${root.keys().asSequence().toList()}")
            val stats = root.optJSONObject("acl_stats")
                ?: root.optJSONObject("aclStats")
            if (stats == null) {
                AppLogger.w(TAG, "requestAclStats: no acl_stats in response, keys=" + root.keys().asSequence().toList())
                return null
            }

            val rules = mutableListOf<AclRuleHit>()
            stats.optJSONArray("rules")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val rs = arr.optJSONObject(i) ?: continue
                    val rule = rs.optJSONObject("rule")
                    val stat = rs.optJSONObject("stat")
                    rules.add(
                        AclRuleHit(
                            name = rule?.optStrAny("name").orEmpty().ifEmpty { "#${i + 1}" },
                            // 同上：Action 枚举序列化成 "Allow"/"Drop" 字符串
                            action = parseAclAction(rule),
                            // uint64 在 protobuf JSON 里是字符串
                            packets = stat?.optLongAny("packet_count", "packetCount") ?: 0L,
                            bytes = stat?.optLongAny("byte_count", "byteCount") ?: 0L
                        )
                    )
                }
            }

            val global = mutableMapOf<String, Long>()
            stats.optJSONObject("global")?.let { g ->
                for (k in g.keys()) global[k] = g.optString(k, "0").toLongOrNull() ?: 0L
            }

            AclStats(rules = rules, global = global)
        } catch (t: Throwable) {
            AppLogger.d(TAG, "requestAclStats unavailable: ${t.message}")
            null
        }
    }

    /** 构造 InstanceIdentifier 的 protobuf JSON（oneof 按名字选实例）。 */
    /**
     * 调用实例级 RPC，服务名兼容两种写法。
     *
     * 核心的白名单（easytier-core/src/management/instance_rpc/full.rs）按字面量匹配
     * `api.instance.XxxRpcService`（**带 Service 后缀**），不匹配就落到
     * `_ => Err(InvalidServiceKey)`。但 easytier-proto 里的 `service` 声明是不带后缀的
     * （`service VpnPortalRpc`），两者不一致 —— 所以这里按「带后缀 → 不带」的顺序各试一次，
     * 哪个核心版本用哪种都能work。
     */
    private fun callInstanceRpc(baseService: String, method: String, payloadJson: String): String? {
        for (name in listOf("${baseService}Service", baseService)) {
            try {
                val resp = EasyTierJNI.callJsonRpc(name, method, payloadJson)
                if (resp != null) {
                    AppLogger.d(TAG, "RPC ok: $name.$method (${resp.length}B)")
                    return resp
                }
                AppLogger.d(TAG, "RPC $name.$method → null response, trying next")
            } catch (e: Exception) {
                // 只捕 Exception：JNI 失败抛的是 RuntimeException。
                // Error（OOM / StackOverflow）应当传播，不该被这里的重试逻辑吞掉。
                AppLogger.d(TAG, "RPC $name.$method failed: ${e.message}, trying next")
            }
        }
        AppLogger.w(TAG, "RPC $baseService.$method failed on both name forms")
        return null
    }

    /** 当前实例名（供 ACL 等业务层构造 RPC 用）。 */
    val currentInstanceNameInternal: String get() = currentInstanceName

    /**
     * 用 PatchConfig 把整份 ACL 推到运行中的实例 —— 立即生效，不需要重启。
     *
     * 核心侧链路：patch_acl() → config.set_acl() → 检测到 services.acl 变化
     * → peer_manager.reload_acl() → acl_filter.reload_rules()。
     *
     * 返回 null 表示成功；否则返回给用户看的错误原文（核心的 anyhow 消息）。
     * 注意核心的 AclPatch 是**整份替换**，payload 必须带全量 ACL。
     */
    fun patchAcl(payloadJson: String): String? {
        if (currentInstanceName.isEmpty()) return "instance not running"
        var lastError: String? = null
        for (name in listOf("api.config.ConfigRpcService", "api.config.ConfigRpc")) {
            try {
                val resp = EasyTierJNI.callJsonRpc(name, "PatchConfig", payloadJson)
                if (resp != null) {
                    AppLogger.i(TAG, "PatchConfig ok via $name (${resp.length}B)")
                    return null
                }
                lastError = "core returned no response"
            } catch (e: Exception) {
                // JNI 失败抛 RuntimeException，message 里带核心的拒绝原因，
                // 原样传给 UI —— ACL 配错时这是唯一能看到的线索
                lastError = e.message ?: e.toString()
                AppLogger.w(TAG, "PatchConfig via $name failed: $lastError")
            }
        }
        return lastError
    }

    /**
     * 读回核心当前的完整 TOML 配置（GetConfigResponse.toml_config）。
     *
     * 用它而不是读 NetworkConfig.acl 的原因：toml 文本可以直接喂给现有的
     * TomlUtils.parseTomlToJson → jsonToConfigState 导入链路，省掉再写一套
     * proto JSON → AclConfig 的反序列化。
     */
    fun fetchConfigToml(): String? {
        if (currentInstanceName.isEmpty()) return null
        val req = buildString {
            append("{\"instance\":{\"instance_selector\":{\"name\":\"")
            append(currentInstanceName.replace("\\", "\\\\").replace("\"", "\\\""))
            append("\"}}}")
        }
        val resp = callInstanceRpc("api.config.ConfigRpc", "GetConfig", req) ?: return null
        return try {
            val root = JSONObject(resp)
            root.optString("toml_config").ifEmpty { root.optString("tomlConfig") }.ifEmpty { null }
        } catch (e: Exception) {
            AppLogger.w(TAG, "fetchConfigToml parse failed: ${e.message}")
            null
        }
    }

    // ═══════════════════════════════════════════════
    //  proto 枚举字段解析
    // ═══════════════════════════════════════════════
    //
    // pbjson 把 proto 枚举序列化成**字符串**，不是整数：
    //   NatType            → "PortRestricted" / "Symmetric" …
    //   Action             → "Noop" / "Allow" / "Drop"
    //   VpnPortalClientState → "VPN_PORTAL_CLIENT_STATE_ONLINE" …（proto 里的常量全名）
    //
    // 早先这些地方都按 optInt 读，只会拿到默认 0：NAT 恒 Unknown、ACL 统计恒 Noop、
    // 门户状态显示成一长串常量名且在线数恒 0。以下 helper 统一处理两种形态。

    /** 取字符串形态的枚举值（当前核心的格式）。 */
    private fun JSONObject.enumText(key: String): String? =
        (opt(key) as? String)?.trim()?.takeIf { it.isNotEmpty() }

    /** 取整数形态的枚举值（兜底：万一关掉 preserve_proto_field_names / 老格式）。 */
    private fun JSONObject.enumNumber(key: String): Int? =
        (opt(key) as? Number)?.toInt()

    /**
     * 门户客户端状态 → 内部小写标识（online / offline / connecting / error）。
     *
     * 枚举常量名是 `VPN_PORTAL_CLIENT_STATE_ONLINE` 这种全名，按后缀匹配更稳，
     * 也兼容将来改名。内部统一用小写，[PortalInfo.onlineCount] 依赖这个值。
     */
    private fun parsePortalClientState(c: JSONObject): String {
        c.enumText("state")?.let { raw ->
            val upper = raw.uppercase()
            return when {
                upper.endsWith("_ONLINE") -> "online"
                upper.endsWith("_OFFLINE") -> "offline"
                upper.endsWith("_CONNECTING") -> "connecting"
                upper.endsWith("_ERROR") -> "error"
                upper.endsWith("_UNSPECIFIED") -> "unknown"
                else -> raw.lowercase()
            }
        }
        return when (c.enumNumber("state")) {
            1 -> "offline"; 2 -> "connecting"; 3 -> "online"; 4 -> "error"
            else -> "unknown"
        }
    }

    /** ACL 规则动作 → "Allow" / "Drop" / "Noop"。 */
    private fun parseAclAction(rule: JSONObject?): String {
        if (rule == null) return "Noop"
        rule.enumText("action")?.let { raw ->
            return when (raw.lowercase()) {
                "allow" -> "Allow"
                "drop" -> "Drop"
                "noop" -> "Noop"
                else -> raw
            }
        }
        return when (rule.enumNumber("action")) {
            1 -> "Allow"; 2 -> "Drop"; else -> "Noop"
        }
    }

    private fun instanceSelectorJson(inst: String): String {
        val escaped = inst.replace("\\", "\\\\").replace("\"", "\\\"")
        return """{"instance":{"instance_selector":{"name":"$escaped"}}}"""
    }

    /**
     * protobuf JSON 的字段名可能是 camelCase 或 snake_case（取决于核心的序列化配置），
     * 这里按顺序试多个候选名，返回第一个非空值。
     */
    private fun JSONObject.optStrAny(vararg keys: String): String {
        for (k in keys) {
            val v = optString(k)
            if (v.isNotEmpty() && v != "null") return v
        }
        return ""
    }

    /** 同上，但取整数。uint64 在 JSON 里是字符串，所以先按字符串再 toLongOrNull。 */
    private fun JSONObject.optLongAny(vararg keys: String): Long {
        for (k in keys) {
            optString(k).toLongOrNull()?.let { if (it >= 0) return it }
            val n = optLong(k, -1L)
            if (n >= 0) return n
        }
        return 0L
    }

    /**
     * 读核心版本号 —— 走 `collectNetworkInfos`（同步 JNI），**不依赖 RPC**。
     *
     * 为什么不走 RPC：`PeerManageRpc.ListPeer` 那条路依赖 RPC 服务已就绪、实例名精确匹配，
     * 任一不满足就返回 null，界面上只能显示「未运行」，用户看不出是没启动还是读失败。
     *
     * `collectNetworkInfos` 返回的 JSON 里每个实例都带 `my_node_info.version`
     * （proto `api_instance.NodeInfo.version`，核心自报的 `2.x.y-<commit>`），
     * 只要实例在跑就有值。
     *
     * **同步 JNI，必须在 IO 线程调用。**
     *
     * @return null = 实例没跑 / JNI 异常 / 字段为空
     */
    fun readCoreVersionBlocking(): String? = try {
        val infosJson = EasyTierJNI.collectNetworkInfos(10)
        if (infosJson.isNullOrEmpty()) {
            null
        } else {
            JSONObject(infosJson)
                .optJSONObject("map")
                ?.optJSONObject(currentInstanceName)
                ?.optJSONObject("my_node_info")
                ?.optString("version")
                ?.takeIf { it.isNotBlank() }
        }
    } catch (t: Throwable) {
        AppLogger.w(TAG, "readCoreVersion failed: ${t.message}")
        null
    }

    /**
     * 读一次**完整**的核心状态（running / VIP / CIDR / peer 数 / error_msg）。
     *
     * **同步 JNI（`collectNetworkInfos`）+ JSON 解析，必须在 IO 线程调用。**
     * 与 [readNetworkStatusBlocking] 的区别：读不到 VIP 时不再一律返回 null，
     * 会如实告诉调用方「核心还在跑，只是没分到地址」—— 断线健康检查与 DNS_FAIL
     * 诊断都依赖这个区分。
     *
     * @return null = 读不到信息（JNI 异常 / 没有本实例）
     */
    fun probeNetworkStatusBlocking(): NetworkProbe? {
        try {
            val infosJson = EasyTierJNI.collectNetworkInfos(10)
            if (infosJson.isNullOrEmpty()) {
                AppLogger.d(TAG, "No network info yet")
                return null
            }

            val root = JSONObject(infosJson)
            val map = root.optJSONObject("map") ?: run {
                AppLogger.d(TAG, "No 'map' in network info")
                return null
            }
            val node = map.optJSONObject(currentInstanceName) ?: run {
                AppLogger.d(TAG, "Instance $currentInstanceName not found in network info")
                return null
            }

            // 不要每轮打完整 JSON：监控 2s 一轮，日志环形缓冲默认只有 100 条，
            // 200 秒就会把真正的诊断现场冲干净。只留一行摘要。
            AppLogger.d(
                TAG,
                "Network info: ipv4=${node.optString("ipv4")} " +
                    "peers=${node.optJSONArray("peers")?.length() ?: 0} len=${node.length()}"
            )

            val errMsg = node.optString("error_msg", "").takeIf { it.isNotEmpty() }
            // peer 数：peers 与 routes 里出现的 peer_id 去重（客户端连上服务器通常只有 routes 有记录）
            val peerIds = mutableSetOf<Int>()
            node.optJSONArray("peers")?.let { arr ->
                for (i in 0 until arr.length()) peerIds.add(arr.getJSONObject(i).optInt("peer_id", 0))
            }
            node.optJSONArray("routes")?.let { arr ->
                for (i in 0 until arr.length()) peerIds.add(arr.getJSONObject(i).optInt("peer_id", 0))
            }
            peerIds.remove(0)
            val peerCount = peerIds.size
            if (!node.optBoolean("running", false)) {
                AppLogger.w(TAG, "Instance not running: ${errMsg ?: ""}")
                return NetworkProbe(
                    coreRunning = false,
                    ipv4 = null,
                    cidrs = emptyList(),
                    peerCount = peerCount,
                    errorMsg = errMsg
                )
            }

            val myNodeInfo = node.optJSONObject("my_node_info")
            val vip = myNodeInfo?.optJSONObject("virtual_ipv4")
            val addrObj = vip?.optJSONObject("address")
            val addrLong = addrObj?.optLong("addr", 0) ?: 0L
            if (addrLong == 0L) {
                // 核心在跑但还没分到 VIP（DHCP 未完成 / 握手未成功）—— 不是 null，如实上报
                return NetworkProbe(true, null, emptyList(), peerCount, errMsg)
            }
            val ipv4Addr = ipv4IntToString(addrLong)
            val netLen = vip?.optInt("network_length", 24) ?: 24
            val newIpv4 = "$ipv4Addr/$netLen"

            val newProxyCidrs = mutableListOf<String>()
            val routes = node.optJSONArray("routes")
            if (routes != null) {
                for (i in 0 until routes.length()) {
                    val route = routes.getJSONObject(i)
                    val cidrArr = route.optJSONArray("proxy_cidrs")
                    if (cidrArr != null) {
                        for (j in 0 until cidrArr.length()) {
                            newProxyCidrs.add(cidrArr.getString(j))
                        }
                    }
                }
            }

            val ipv4Changed = newIpv4 != currentIpv4
            val cidrsChanged = newProxyCidrs != currentProxyCidrs

            if (ipv4Changed || cidrsChanged) {
                AppLogger.i(TAG, "Network status changed:")
                AppLogger.i(TAG, "  IPv4: $currentIpv4 -> $newIpv4")
                AppLogger.i(TAG, "  Proxy CIDRs: ${currentProxyCidrs.size} -> ${newProxyCidrs.size}")

                currentIpv4 = newIpv4
                currentProxyCidrs = newProxyCidrs.toList()

                onNetworkChanged?.invoke(newIpv4, newProxyCidrs)
            } else {
                AppLogger.d(TAG, "No network change - IPv4: $currentIpv4, CIDRs: ${currentProxyCidrs.size}")
            }

            return NetworkProbe(
                coreRunning = true,
                ipv4 = newIpv4,
                cidrs = newProxyCidrs.toList(),
                peerCount = peerCount,
                errorMsg = errMsg
            )
        } catch (e: Exception) {
            AppLogger.e(TAG, "Exception in monitorNetworkStatus", e)
            return null
        }
    }

    /**
     * 供 `NetworkLifecycleManager.hardCleanup()` 调用：native 实例已被强制停掉之后，
     * 把本类的「运行中」标志一起复位。否则后续 `start()` 会因 `_isRunning == true`
     * 直接返回 0（假装启动成功），恢复流程就永远连不上。
     */
    fun markStoppedAfterHardCleanup() {
        _isRunning = false
        currentIpv4 = null
        currentProxyCidrs = emptyList()
        // TUN 已被硬清理关掉：参数记忆一起作废，下一轮必须重新建
        tunStartedFor = ""
        // 显式作废在飞启动并推进代数：以前这一步靠「hardCleanup 里先调了 core.stop()」隐式完成，
        // 但 core.stop() 卡死或走别的路径时就漏了，导致 flag 永远为真、启动永久被拒。
        stopping = false
        startInFlightEpoch = 0L
        stopEpoch++
    }

    /**
     * **停止超时兜底**：native 的 stop 永不返回时，`stop()` 的 finally 永远不执行，
     * `_isRunning` / `stopping` / `startInFlightEpoch` 会停在脏值上，用户再点停止/启动都不对。
     * 这里只复位**纯软件状态**，不碰 native（反正也碰不到），让「再点一次」能真正生效。
     *
     * 由 NetworkLifecycleManager 在 STOP_TIMEOUT_MS 超时后调用。
     */
    @Synchronized
    fun forceResetAfterStopTimeout() {
        AppLogger.w(TAG, "forceResetAfterStopTimeout: native stop timed out — resetting software state")
        _isRunning = false
        stopping = false
        currentIpv4 = null
        currentProxyCidrs = emptyList()
        tunStartedFor = ""
        startInFlightEpoch = 0L
        stopEpoch++
    }

    /** 获取当前状态 */
    fun getStatus(): EasyTierStatus {
        return EasyTierStatus(
            isRunning = _isRunning,
            instanceName = currentInstanceName,
            currentIpv4 = currentIpv4,
            currentProxyCidrs = currentProxyCidrs.toList()
        )
    }

    /**
     * Called by EasyTierVpnService.onRevoke() when another VPN app takes over.
     * Only fires the onVpnRevoked callback if _isRunning is still true
     * (the user did NOT intentionally stop via stop()).
     */
    @Synchronized
    fun notifyExternalRevoke() {
        if (stopping) {
            // 这是我们自己 stop() 触发的 revoke，不是「被别的 VPN 顶掉」，什么都不用做
            AppLogger.d(TAG, "notifyExternalRevoke skipped — our own stop() is in progress")
            return
        }
        // 这个方法会被系统在**主线程**的 onRevoke 里直接调用，而下面要做同步 JNI
        // （stopAllInstances）与 stopService。持锁 + 主线程 = ANR 风险，先挪到后台线程。
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            AppLogger.w(TAG, "notifyExternalRevoke called on main thread — dispatching to background")
            Thread({ runCatching { notifyExternalRevoke() } }, "easytier-revoke").start()
            return
        }
        // 注意也要覆盖 `startInFlightEpoch != 0`：启动进行中 _isRunning 还是 false，
        // 但 native 实例可能已经起来了。旧判断只看 _isRunning，会把「启动途中被别的 VPN 顶掉」
        // 当成「用户主动停止」直接跳过，随后那次启动返回 0 → 标志变成「在跑」而环境已丢。
        if (_isRunning || startInFlightEpoch != 0L) {
            AppLogger.w(TAG, "External VPN revoke detected — another app took over")
            _isRunning = false

            // 清理顺序与 stop() 保持一致：**先停核心**（让它交出 fd），再关 fd、再停服务。
            // 顺序反了会让核心在已关闭（甚至已被复用）的 fd 号上继续 read/write。
            try { EasyTierJNI.stopAllInstances() } catch (_: Exception) { }
            try { EasyTierVpnService.self?.onRevoke() } catch (_: Exception) { }
            stopVpnService()

            currentIpv4 = null
            currentProxyCidrs = emptyList()
            tunStartedFor = ""
            // 作废在飞的启动 + 推进代数（让那次启动返回时能发现结果已失效）
            startInFlightEpoch = 0L
            stopEpoch++

            onVpnRevoked?.invoke()
        } else {
            AppLogger.d(TAG, "notifyExternalRevoke skipped — user stopped intentionally")
        }
    }
}

/** 状态数据类 */
data class EasyTierStatus(
    val isRunning: Boolean,
    val instanceName: String,
    val currentIpv4: String?,
    val currentProxyCidrs: List<String>
)
