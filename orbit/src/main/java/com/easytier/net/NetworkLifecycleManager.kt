package com.easytier.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import com.easytier.AppLogger
import com.easytier.jni.EasyTierJNI
import com.easytier.jni.EasyTierManager
import com.easytier.jni.NetworkProbe
import com.easytier.jni.TunEnsureResult
import com.easytier.ui.T
import com.easytier.vpn.EasyTierVpnService
import com.easytier.vpn.TunEstablishError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/**
 * 网络生命周期管理器 —— 在现有 [EasyTierManager] 外面包一层，负责「串行 + 超时 + 状态 + 监控 + 恢复」。
 *
 * 为什么需要它（对应审计报告 B1 / B2）：
 * - **B1**：[EasyTierManager.start] 内部是同步 JNI（`runNetworkInstance`），在按钮回调里直接调用
 *   会卡死主线程。这里把整个启动流程搬到 [scope]（Dispatchers.IO），并用 [START_TIMEOUT_MS] 兜底。
 * - **B2**：原监控循环挂在主线程 Handler 上、每 3s 做一次同步 JNI。
 *   这里改成 [scope] 上的协程循环（2s），JNI 永远在 IO 线程。
 *
 * 第二批新增（网络监听 / 断线降级 / 退避重连 / VPN 冲突真检测）：
 * - [NetworkMonitor] 的 500ms 去抖信号是**唯一**的网络变化输入，网络事件不再只影响 UI。
 * - 监控循环从「只测速率」变成**健康判定**：连续 [HEALTH_FAIL_STREAK] 次读不到 VIP
 *   （3 × 2s = 6s）就判定连接失效 → 降级 → 清理 → 恢复。
 * - 恢复流程走 [RecoveryPolicy]（1s→30s 指数退避 + ±20% 抖动 + 上 8 次），
 *   网络恢复时允许提前唤醒重试；VPN 冲突 / 等授权两类**不进**退避循环。
 *
 * 第三批（TUN 建立纳入状态机 —— 修「核心在跑但没有 TUN」）：
 * - 建 TUN 不再由 Activity 的回调触发。`onNetworkChanged` / `onVipReady` 只给 UI 用；
 *   真正拉起 VpnService 的是本类的 [ensureTunReady] → `EasyTierManager.ensureTunEstablished()`
 *   （带 `tunStartedFor` 幂等 + `VpnService.prepare` 授权前置检查）。
 * - 状态链固定为 `Connecting → EstablishingTun → Connected`，
 *   [NetState.Connected] 只在 `EasyTierVpnService.isTunUp()` 为 true 时才发。
 * - [runRecovery] 除了重建核心，还必须等到 TUN 建起来才算这次恢复成功（超时算失败）。
 *
 * 第四批（establish() 失败必须反馈 —— 修「一直在启动」）：
 * - 其他 VPN（Clash TUN 等）占着 VpnService 时 `establish()` 返回 null，但 `prepare()`
 *   仍是 null（系统认为我们有授权），第二批的 [VpnEnvMonitor] 拦不住这条路。
 *   现在失败原因由 `EasyTierVpnService.lastEstablishError` 暴露 →
 *   `EasyTierManager` 翻译成 [TunEnsureResult.TUN_BLOCKED] → 本类 [TunReadiness.BLOCKED]
 *   → [onTunBlocked] 立刻归因到 [NetState.VpnConflict] / [NetState.CoreFailed]，
 *   **不再**傻等 `TUN_ESTABLISH_TIMEOUT_MS`(10s) 然后 5 次白等 + 无限重试。
 *
 * 四条硬约束（改动前请先读）：
 * 1. **串行化**：start / stop 全部过 [gate]（Mutex），不会有两个 native 启动并发。
 * 2. **代数防覆盖**：[generation] 每次 start/stop/恢复自增，任何旧任务的续体在写状态前
 *    必须过 [isCurrent]，旧任务永远不能覆盖新状态。
 * 3. **零主线程阻塞**：本类内部**没有** Handler，所有 JNI 都在 Dispatchers.IO。
 * 4. **网络回调里零阻塞**：网络事件只从 [NetworkMonitor] 的 `Settled` 信号进来，
 *    回调线程不碰本类的任何逻辑。
 *
 * 注意：[EasyTierManager] 的内部逻辑（JNI 调用顺序、VpnService 生命周期、错误文案）没有重写，
 * 只新增了两个只读/收尾入口（`probeNetworkStatusBlocking` / `markStoppedAfterHardCleanup`）。
 */
class NetworkLifecycleManager private constructor(app: Context) {

    companion object {
        /** 启动超时：超过这个时间 `runNetworkInstance` 没返回就判定卡死并主动清理。 */
        const val START_TIMEOUT_MS = 20_000L
        /** 停止超时：关 fd / 停服务 / stopAllInstances 的总预算。 */
        const val STOP_TIMEOUT_MS = 8_000L
        /** 监控间隔：每 2s 读一次核心网络信息（原来 3s 在主线程）。 */
        const val MONITOR_INTERVAL_MS = 2_000L

        /**
         * 断线判定阈值：**连续 3 次**读不到 VIP / running=false → 判定失效。
         * 单次抖动（例如核心正在重握）不至于被误判。
         */
        const val HEALTH_FAIL_STREAK = 3

        /**
         * 过渡态（Connecting / EstablishingTun）的断线判定窗口 = 3 × 2s = 6s。
         *
         * **有意保守**：Wi-Fi ↔ 蜂窝切换、核心重握、DHCP 重分配这类抖动通常 1~4s 内恢复，
         * 6s 窗口内恢复就完全不重建隧道。
         *
         * 注意：Connected **稳态**的监控间隔已降频到 [MONITOR_INTERVAL_STEADY_MS]（10s），
         * 所以稳态下实际窗口是 3 × 10s = 30s，不是这个值。给日志上报实际生效的窗口，
         * 别让排查的人按 6s 去对时间线。
         */
        const val HEALTH_FAIL_WINDOW_MS = HEALTH_FAIL_STREAK * MONITOR_INTERVAL_MS

        /** 稳态（Connected）下连续失败多少次判失效后对应的实际窗口。 */
        private fun steadyFailWindowMs(): Long = HEALTH_FAIL_STREAK * MONITOR_INTERVAL_STEADY_MS

        /** 核心已启动但迟迟没分到 VIP 的上限（DHCP / 握手需要时间，给足 30s）。 */
        const val CONNECT_TIMEOUT_MS = 30_000L

        /**
         * TUN 建立等待上限：`establish()` 本身是同步的，但 `startService → onStartCommand`
         * 之间有调度延迟（主线程繁忙 / 省电模式）。超过这个时间 `isTunUp()` 仍为 false
         * 就算本次建 TUN 失败，由状态机重试或进退避。
         */
        const val TUN_ESTABLISH_TIMEOUT_MS = 10_000L

        /** 等 TUN 时的轮询间隔（只读一个 @Volatile 标志，几乎零开销）。 */
        private const val TUN_POLL_INTERVAL_MS = 200L

        /**
         * 健康探针（`probeNetworkStatusBlocking`，同步 JNI + JSON 解析）的超时。
         * native 卡死时它永远不会返回，也没有取消点 —— 不设超时会让监控协程永久阻塞，
         * 连 NATIVE_HANG 检测都跑不到（最需要它的时候反而失效）。
         */
        private const val PROBE_TIMEOUT_MS = 3_000L

        /** 连续几次探针超时就认定 native 卡死、直接走恢复（超时不计入 failStreak）。 */
        private const val PROBE_TIMEOUT_STREAK_TO_RECOVER = 3

        /** 探针 executor 最多替换多少次（超过就只记诊断，避免线程无限累积）。 */
        private const val MAX_PROBE_EXECUTOR_REPLACEMENTS = 6

        /** 隧道稳定 Connected 后的监控降频间隔（2s 常驻同步 JNI 纯耗电）。 */
        private const val MONITOR_INTERVAL_STEADY_MS = 10_000L

        /**
         * 进程级自动重试总预算。单会话 8 次 × 无上限会话 = 永远重试；
         * 这里封顶，只有真正连上或用户手动启动才清零。
         */
        private const val MAX_TOTAL_AUTO_RETRIES = 24

        /**
         * 「网络恢复 → 立即重试」信号的最小间隔。
         * 没有它会形成：WiFi 弱信号每几秒抖动 → 每个 500ms 去抖窗口都触发一次
         * hardCleanup + 重建，「指数退避」形同虚设。
         */
        private const val URGENT_RETRY_MIN_GAP_MS = 10_000L

        /** 建 TUN 失败后的冷却时间：避免每 2s 轮询都打一遍 startService（日志/系统调用风暴）。 */
        private const val TUN_RETRY_COOLDOWN_MS = 5_000L

        /** 连续失败多少次建 TUN 就判定「核心活着但隧道起不来」，进退避恢复。 */
        private const val TUN_MAX_FAILED_ATTEMPTS = 5

        /** 等网络「降频」后的复评间隔：超时后不再退出协程，改为每 30s 重新评估一次。 */
        private const val NETWORK_RECHECK_MS = 30_000L

        /**
         * 已连上但 peer 数为 0 持续超过这个时间 → 记一条 NODE_UNREACHABLE **诊断日志**
         * （不参与任何状态判定）。
         */
        const val NODE_UNREACHABLE_MS = 20_000L

        /** 连续多少次读不到信息后记一条 NATIVE_HANG（30 × 2s ≈ 1min 无人响应）。 */
        private const val HANG_AFTER_FAILS = 30

        /**
         * 「等网络」多少轮之后**降频**（150 × 2s ≈ 5min）。
         *
         * 第三批修正：超时后不再 `return` 退出恢复协程 —— 退出会让状态机卡在
         * [NetState.WaitingNetwork] 且没有任何人接手（只能等下一次网络事件），
         * 现在改为每 [NETWORK_RECHECK_MS] 重评估一次，直到网络回来 / 用户停止 / 环境变化。
         */
        private const val MAX_NETWORK_WAIT_ROUNDS = 150

        private const val TAG = "NetLifecycle"
        private const val NET_NONE = "none"

        @Volatile
        private var instance: NetworkLifecycleManager? = null

        fun getInstance(app: Context): NetworkLifecycleManager {
            return instance ?: synchronized(this) {
                instance ?: NetworkLifecycleManager(app.applicationContext).also { instance = it }
            }
        }
    }

    private val appContext: Context = app.applicationContext

    /**
     * manager 自己的协程域：**不绑定任何 Activity 生命周期**。
     * 启动/停止流程一旦开始就跑完（Activity 被销毁只是取消它的 await，不会打断 native 调用）。
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 串行闸门：start 与 stop 互斥。 */
    private val gate = Mutex()

    /** 代数：每次 start/stop/恢复自增；旧任务的续体凭它判断自己是否已被取代。 */
    private val generation = AtomicLong(0L)
    // 与 hardCleanup 的 JNI 锁隔离，服务销毁时主线程只等待状态提交。
    private val stateLock = Any()
    private fun advanceGeneration() = synchronized(stateLock) { generation.incrementAndGet() }
    internal val requestGeneration: Long get() = generation.get()

    private val _state = MutableStateFlow<NetState>(NetState.Idle)
    /** 对外状态流：UI 只订阅它。 */
    val state: StateFlow<NetState> = _state.asStateFlow()

    private val _backgroundRestricted = MutableStateFlow(false)
    internal val backgroundRestricted = _backgroundRestricted.asStateFlow()

    // ── 第二批新增的组件 ──

    /** 网络监听：API 21+ 的 registerNetworkCallback，500ms 去抖。 */
    private val networkMonitor = NetworkMonitor(appContext)

    /** VPN 授权 / 占用真检测（对外只给 VpnAuthState）。 */
    private val vpnEnv = VpnEnvMonitor(appContext, networkMonitor)

    /** 第四批：TUN 失败归因要用「默认网络是不是 VPN」，直接问 ConnectivityManager。 */
    private val connectivityManager: ConnectivityManager? =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    /** 指数退避策略：1s→30s，±20% 抖动，上限 8 次。 */
    private val policy = RecoveryPolicy()

    /** 网络恢复信号：唤醒正在退避的恢复任务（CONFLATED，不阻塞任何回调线程）。 */
    private val urgentRetry = Channel<Unit>(Channel.CONFLATED)

    private var monitorJob: Job? = null
    private var recoveryJob: Job? = null

    /** 当前恢复任务持有的代数（防重入分支里判断「那个任务还算不算当代」）。 */
    @Volatile
    private var recoveryGen = -1L

    /** 最近一次启动参数 —— 自动恢复要靠它重建（不清 TOML、不改用户配置）。 */
    @Volatile
    private var lastRequest: StartRequest? = null

    /**
     * 上一次「建 TUN 失败」的时刻（elapsedRealtime）。
     * 用来给失败重试加冷却，避免监控循环每 2s 都打一遍 startService。
     */
    @Volatile
    private var lastTunFailAt = 0L

    /** 断网日志去重（一次断网只记一条 NETWORK_UNAVAILABLE）。 */
    @Volatile
    private var outageLogged = false

    /**
     * 是否正有一次 start 流程在 [gate] 里跑。
     * 网络事件（Settled）在这期间不许抢方向盘 —— 否则会把用户刚点的启动判成「需要恢复」。
     */
    @Volatile
    private var startPhaseActive = false

    /**
     * VIP 就绪回调 —— 只在**第一次**读到（或 VIP 变化时）触发。
     * 运行在 IO 线程，调用方负责切主线程（VpnService.prepare 需要 Activity）。
     */
    var onVipReady: ((ipv4: String, cidrs: List<String>) -> Unit)? = null

    /** 现有核心适配器：直接调 [EasyTierManager]，不改它内部。 */
    private val core: EasyTierManager get() = EasyTierManager.getInstance()

    private val statePrefs = appContext.getSharedPreferences("easytier_state", Context.MODE_PRIVATE)

    init {
        statePrefs.edit().putBoolean("is_running", false).apply()
        networkMonitor.start()
        // 网络事件 → 决策链路（只消费去抖后的 Settled，避免一次切网打好几轮决策）
        scope.launch {
            networkMonitor.changes.collect { change ->
                if (change is NetworkChange.Settled) onNetworkSettled(change.snapshot)
            }
        }

        // 连接 / 停止的底部提示。
        // 放在状态机这一层发，是因为 App 内点击和通知栏磁贴（QuickStartTile）都汇到这台
        // 状态机 —— 只在这里发一次，两条入口就都能覆盖，不必在两个地方各写一遍。
        // 用 prev 去重：重连期间 Connected 可能反复出现，不能每次都弹。
        scope.launch {
            var prev: NetState = NetState.Idle
            state.collect { s ->
                when {
                    // 连上（含首次与恢复重连）
                    s is NetState.Connected && prev !is NetState.Connected ->
                        toastOnMain("喵ฅ •ﻌ•♡")
                    s is NetState.CoreFailed && (s.reason.startsWith("VPN service") ||
                        s.reason.startsWith("TUN establish") || s.reason.startsWith("停止失败")) -> {
                        val zh = appContext.getSharedPreferences("easytier_lang", Context.MODE_PRIVATE)
                            .getBoolean("lang_zh", true)
                        toastOnMain(T("操作失败，请打开 Orbit 重试", "Action failed. Open Orbit to retry.", zh))
                    }
                    // 停止：冷启动时的初始 Stopped 不弹（prev 还是 Idle）
                    s is NetState.Stopped && prev !is NetState.Stopped && prev !is NetState.Idle ->
                        toastOnMain("哼(σ｀д′)σ")
                }
                prev = s
            }
        }
    }

    /** 状态机跑在 IO 线程，Toast 必须回主线程。 */
    private fun toastOnMain(msg: String) {
        Handler(Looper.getMainLooper()).post {
            runCatching { Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show() }
        }
    }

    // ── 对外只读查询 ──

    /**
     * 隧道是否「活着或正在起来」。QS Tile / 外部组件用它决定按钮语义，
     * 不要直接看 `EasyTierManager.isRunning`（那个标志在硬清理后会滞后）。
     */
    val isTunnelActive: Boolean
        get() {
            if (EasyTierManager.isRunning) return true
            return when (_state.value) {
                is NetState.Connected,
                is NetState.EstablishingTun,
                is NetState.Connecting,
                is NetState.StartingCore,
                is NetState.Reconnecting,
                is NetState.CheckingNetwork,
                is NetState.CheckingVpn,
                is NetState.WaitingNetwork,
                is NetState.WaitingVpnPermission -> true
                else -> false
            }
        }

    /** 给 QS Tile 用：当前 VPN 授权 / 占用状态（内部会做 VpnService.prepare，别在主线程循环里调）。 */
    fun authState(): VpnAuthState = vpnEnv.authorizationState()

    /** 当前网络快照（调试 / Tile 文案用）。 */
    fun networkSnapshot(): NetworkSnapshot = networkMonitor.snapshot()

    // ── 启动 ──

    /**
     * 启动隧道。返回 Result 只表示「核心是否起来」，**不表示已连接** ——
     * Connected 只由监控循环在真读到 VIP 之后发出。
     *
     * 调用方应在 lifecycleScope 里调用；即使 Activity 中途销毁，启动流程也会在 manager 的
     * scope 里跑完（代数/状态仍然正确）。
     */
    suspend fun start(
        instanceName: String,
        networkConfig: String,
        noTunMode: Boolean = false,
        dnsServer: String? = null
    ): Result<Unit> = startInternal(instanceName, networkConfig, noTunMode, dnsServer)

    /**
     * QS Tile 的静默启动。
     *
     * 第三批之后它与 [start] **完全等价**：建 TUN 已下沉到状态机（[ensureTunReady]），
     * 不再有「静默启动才由管理器拉服务」的分叉。保留这个入口只为兼容 TileService 的调用点
     * 与语义可读性（Tile 没有 Activity，缺授权时仍然只能回落到界面去弹框）。
     */
    suspend fun silentStart(
        instanceName: String,
        networkConfig: String,
        noTunMode: Boolean = false,
        dnsServer: String? = null
    ): Result<Unit> = startInternal(instanceName, networkConfig, noTunMode, dnsServer)

    private suspend fun startInternal(
        instanceName: String,
        networkConfig: String,
        noTunMode: Boolean,
        dnsServer: String?
    ): Result<Unit> {
        // 用户手动启动优先于任何自动恢复：推进代数 → 旧恢复任务的续体全部作废
        val myGen = advanceGeneration()
        recoveryJob?.cancel()
        recoveryJob = null
        drainUrgent()
        val req = StartRequest(
            instanceName = instanceName,
            networkConfig = networkConfig,
            noTunMode = noTunMode,
            dnsServer = dnsServer?.trim()?.takeIf { it.isNotEmpty() }
        )
        lastRequest = req
        policy.reset()
        // 用户手动启动：清空进程级自动重试预算（否则一旦耗尽，之后每次点击都被拒）
        totalAutoRetries = 0
        lastUrgentAt = 0L
        lastTunFailAt = 0L
        val job = scope.async { runStart(myGen, req) }
        return try {
            job.await()
        } catch (e: CancellationException) {
            // 调用方被取消：启动流程继续在 manager scope 里跑，状态以 state 流为准。
            NetworkDiagnostics.trace("start:caller-cancelled", mapOf("generation" to myGen))
            Result.failure(e)
        }
    }

    private suspend fun runStart(gen: Long, req: StartRequest): Result<Unit> {
        startPhaseActive = true
        return try {
            runStartLocked(gen, req)
        } finally {
            startPhaseActive = false
        }
    }

    private suspend fun runStartLocked(gen: Long, req: StartRequest): Result<Unit> = gate.withLock {
        val t0 = SystemClock.elapsedRealtime()
        if (!isCurrent(gen)) return@withLock superseded()

        // 1) 网络检测（只记录 + 状态提示，不阻断 —— 保持原有「无网也照常启动核心」的行为）
        emit(gen, NetState.CheckingNetwork)
        val netType = networkType()
        val snap = networkMonitor.snapshot()
        if (netType == NET_NONE || !snap.hasInternet) {
            emit(gen, NetState.WaitingNetwork("no-active-network"))
            NetworkDiagnostics.log(
                "start:no-network", DiagCategory.NETWORK_UNAVAILABLE,
                mapOf("generation" to gen, "network" to netType, "internet" to snap.hasInternet)
            )
        }
        if (!isCurrent(gen)) return@withLock superseded()

        // 2) VPN 授权 / 占用真检测（只读；真正的授权框仍由 MainActivity 弹）
        val authState = if (req.noTunMode) VpnAuthState.AUTHORIZED else vpnEnv.authorizationState()
        emit(gen, NetState.CheckingVpn(authState == VpnAuthState.AUTHORIZED))
        when (authState) {
            VpnAuthState.TAKEN_BY_OTHER -> {
                // 别的 VPN 占着：不启动核心，也不自动重试（等 VPN 环境变化）
                NetworkDiagnostics.log(
                    "start:vpn-conflict", DiagCategory.VPN_TAKEOVER,
                    mapOf("generation" to gen, "network" to netType)
                )
                emit(gen, NetState.VpnConflict)
                return@withLock Result.failure(VpnConflictException())
            }
            VpnAuthState.NEEDS_PERMISSION -> {
                // 核心照旧先启动，授权在 VIP 就绪后申请（原有顺序，未改动）
                emit(gen, NetState.WaitingVpnPermission)
            }
            VpnAuthState.AUTHORIZED -> Unit
        }
        NetworkDiagnostics.trace(
            "start:begin",
            mapOf(
                "generation" to gen,
                "instance" to req.instanceName,
                "network" to netType,
                "vpnAuth" to authState,
                "noTun" to req.noTunMode,
                "hasDns" to (req.dnsServer != null),
                "ts" to System.currentTimeMillis()
            )
        )
        if (!isCurrent(gen)) return@withLock superseded()

        // 3) 启动核心：同步 JNI 放 Dispatchers.IO，外层 20s 超时
        emit(gen, NetState.StartingCore)
        val startDeferred = scope.async(Dispatchers.IO) {
            // 迟到的任务不能全局清理，停止由持有 gate 的生命周期操作负责。
            runCatching {
                core.startIfCurrent(req.instanceName, req.networkConfig, req.noTunMode, req.dnsServer) { isCurrent(gen) }
            }
        }
        val started: Result<Int>? = withTimeoutOrNull(START_TIMEOUT_MS) { startDeferred.await() }

        if (started == null) {
            // 超时：先推进代数让迟到的 native 返回失效，再置状态 + 主动清理
            val expiredGen = gen + 1
            val expired = synchronized(stateLock) { generation.compareAndSet(gen, expiredGen) }
            NetworkDiagnostics.log(
                "start:timeout", DiagCategory.NATIVE_HANG,
                mapOf(
                    "generation" to gen,
                    "afterMs" to START_TIMEOUT_MS,
                    "elapsedMs" to (SystemClock.elapsedRealtime() - t0),
                    "network" to netType
                )
            )
            // 在释放 gate 前标记停止，后台只处理该代，不延长启动超时。
            core.beginStop()?.let { op -> scope.launch { stopCoreWithTimeout(op) } }
            if (!expired || !isCurrent(expiredGen)) {
                // 期间已有新的 start/stop 接手 —— 不覆盖它的状态，也不报「超时」给 UI
                return@withLock superseded()
            }
            emit(expiredGen, NetState.StartTimeout(START_TIMEOUT_MS))
            return@withLock Result.failure(StartTimeoutException(START_TIMEOUT_MS))
        }

        if (!isCurrent(gen)) {
            // 新请求还在等 gate，此时才能安全收回刚启动的旧配置。
            if (started.getOrNull() == 0) core.beginStop()?.let { stopCoreWithTimeout(it) }
            return@withLock superseded()
        }
        val rc = started.getOrNull()
        if (rc == null) {
            val e = started.exceptionOrNull() ?: IllegalStateException("unknown start error")
            NetworkDiagnostics.log(
                "start:exception", DiagCategory.CORE_START_FAIL,
                mapOf("generation" to gen, "error" to (e.message ?: e.javaClass.simpleName))
            )
            emit(gen, NetState.CoreFailed(e.message ?: e.javaClass.simpleName))
            logProxyHint("start:exception-proxy-hint")
            return@withLock Result.failure(e)
        }
        if (rc != 0) {
            // 这两种是 EasyTierManager 自己拒绝的（根本没调 JNI），getLastError() 里是上一轮的
            // 陈旧错误串，直接用它会让用户看到完全无关的报错。给出准确文案。
            // 被取代（stop/接管发生在启动返回之前）：不是失败，交给 superseded() 收敛，
            // 绝不能报错也不能当成功。
            if (rc == EasyTierManager.START_SUPERSEDED) {
                NetworkDiagnostics.log(
                    "start:superseded", DiagCategory.CORE_START_FAIL,
                    mapOf("generation" to gen, "code" to rc)
                )
                return@withLock superseded()
            }
            // 启动已在进行中：这是**暂时性**状态（比如上一轮的 native 还没返回），
            // 不能进 CoreFailed 终态（那会让自动恢复彻底停手），交回上层稍后重试。
            if (rc == EasyTierManager.START_ALREADY_IN_FLIGHT) {
                NetworkDiagnostics.log(
                    "start:already-in-flight", DiagCategory.CORE_START_FAIL,
                    mapOf("generation" to gen, "code" to rc)
                )
                return@withLock Result.failure(IllegalStateException("上一次启动还在进行中"))
            }
            val ownReason = when (rc) {
                EasyTierManager.START_CONFIG_MISMATCH -> "核心正以其他配置运行，请先停止再启动"
                else -> null
            }
            if (ownReason != null) {
                NetworkDiagnostics.log(
                    "start:refused", DiagCategory.CORE_START_FAIL,
                    mapOf("generation" to gen, "code" to rc, "reason" to ownReason)
                )
                emit(gen, NetState.CoreFailed(ownReason))
                return@withLock Result.failure(IllegalStateException(ownReason))
            }
            val err = runCatching { EasyTierJNI.getLastError() }.getOrNull()
            NetworkDiagnostics.log(
                "start:core-failed", DiagCategory.CORE_START_FAIL,
                mapOf("generation" to gen, "code" to rc, "error" to err)
            )
            // 错误串里带 socket / connect 关键词 → 归类为 SOCKET_FAIL（更具体的问题域）
            if (looksLikeSocketFailure(err)) {
                NetworkDiagnostics.log(
                    "start:socket-fail", DiagCategory.SOCKET_FAIL,
                    mapOf("generation" to gen, "code" to rc, "error" to err)
                )
                logProxyHint("start:socket-fail-proxy-hint")
            }
            emit(gen, NetState.CoreFailed(err ?: "result=$rc"))
            return@withLock Result.failure(IllegalStateException(err ?: "runNetworkInstance failed: $rc"))
        }

        // 4) 核心已起：进入「等 VIP」，由监控循环决定何时 Connected
        emit(gen, NetState.Connecting)
        startMonitorAndLog(gen, req, t0)
        Result.success(Unit)
    }

    private fun startMonitorAndLog(gen: Long, req: StartRequest, t0: Long) {
        // 过期的代不要顶掉当前活着的监控（否则会装入一个立刻退出、且 stop() 也取消不掉的死 job）
        if (!isCurrent(gen)) {
            NetworkDiagnostics.trace("start:skip-monitor-stale-gen", mapOf("generation" to gen))
            return
        }
        monitorJob?.cancel()
        monitorJob = startMonitor(gen)
        NetworkDiagnostics.trace(
            "start:core-ok",
            mapOf(
                "generation" to gen,
                "elapsedMs" to (SystemClock.elapsedRealtime() - t0),
                "instance" to req.instanceName
            )
        )
    }

    // ── 停止 ──

    /**
     * 停止隧道。若此刻 [start] 还在跑：先递增代数让它的续体自行放弃，再排队等 [gate] 释放。
     * 用 NonCancellable 等自己的停止流程跑完 —— 调用方（Activity）被销毁不会把停一半的服务留下。
     */
    suspend fun stop() {
        stopWithResult()
    }

    internal enum class StopResult { STOPPED, FAILED, TIMEOUT, SUPERSEDED }

    internal suspend fun stopWithResult(): StopResult {
        val myGen = advanceGeneration()
        monitorJob?.cancel()
        monitorJob = null
        // 停止优先级最高：任何恢复任务立即作废
        recoveryJob?.cancel()
        recoveryJob = null
        policy.reset()
        drainUrgent()
        val t0 = SystemClock.elapsedRealtime()
        val job = scope.async(Dispatchers.IO) { runStop(myGen, t0) }
        return withContext(NonCancellable) {
            runCatching { job.await() }.getOrElse {
                AppLogger.e(TAG, "Stop failed", it)
                emit(myGen, NetState.CoreFailed("停止失败：${it.message}"))
                StopResult.FAILED
            }
        }
    }

    private suspend fun stopCoreWithTimeout(op: EasyTierManager.StopOperation): StopResult {
        scope.launch(Dispatchers.IO) { core.finishStop(op) }
        withTimeoutOrNull(STOP_TIMEOUT_MS) { op.completed.await() }?.let {
            return if (it) StopResult.STOPPED else StopResult.FAILED
        }
        core.forceResetAfterStopTimeout(op)
        return StopResult.TIMEOUT
    }

    private suspend fun runStop(gen: Long, t0: Long) = gate.withLock {
        if (!isCurrent(gen)) {
            // 排队期间又有更新的 start/stop 进来了 —— 以最新的为准
            NetworkDiagnostics.trace("stop:superseded", mapOf("generation" to gen))
            return@withLock StopResult.SUPERSEDED
        }
        emit(gen, NetState.Stopping)
        val op = core.beginStop()
        val result = op?.let { stopCoreWithTimeout(it) } ?: StopResult.STOPPED
        if (!isCurrent(gen)) return@withLock StopResult.SUPERSEDED
        if (result == StopResult.FAILED) {
            releaseProbeExecutor()
            emit(gen, NetState.CoreFailed("停止失败：核心未确认停止"))
            return@withLock result
        }
        if (result == StopResult.TIMEOUT) {
            NetworkDiagnostics.log(
                "stop:timeout", DiagCategory.NATIVE_HANG,
                mapOf("generation" to gen, "afterMs" to STOP_TIMEOUT_MS)
            )
            // 超时后**绝不能**报 Stopped：核心可能还活着，UI 却显示已断开，
            // 流量会继续被一条没有核心在服务的 TUN 收走（全黑洞），这是 VPN 应用最坏的失败模式。
            releaseProbeExecutor()
            if (isCurrent(gen)) {
                emit(gen, NetState.CoreFailed("停止失败：核心无响应（${STOP_TIMEOUT_MS}ms 未返回）"))
            }
            NetworkDiagnostics.trace(
                "stop:done",
                mapOf(
                    "generation" to gen,
                    "elapsedMs" to (SystemClock.elapsedRealtime() - t0),
                    "timedOut" to true
                )
            )
            return@withLock result
        }
        // 只有确认停止流程真的跑完，才允许报 Stopped
        emit(gen, NetState.Stopped)
        // 隧道已停：回收探针线程，别让一条闲置线程常驻
        releaseProbeExecutor()
        NetworkDiagnostics.trace(
            "stop:done",
            mapOf(
                "generation" to gen,
                "elapsedMs" to (SystemClock.elapsedRealtime() - t0),
                "timedOut" to false
            )
        )
        if (isCurrent(gen)) StopResult.STOPPED else StopResult.SUPERSEDED
    }

    // ── 外部事件 ──

    /**
     * 我们自己触发的 `onRevoke()`（hardCleanup 里关 TUN fd 的那一步）是**清理动作**，
     * 不是「被别的 VPN 顶掉」。用这个标志把 [onVpnRevoked] 里的误判挡掉：
     * 清理发生在恢复流程中间时，若把它当成 VPN 冲突，会把刚重建起来的隧道再杀掉一次。
     */
    @Volatile
    private var selfCleanupInProgress = false

    /** 上一次「网络恢复 → 立即重试」信号的时刻（用于最小间隔去重）。 */
    @Volatile
    private var lastUrgentAt = 0L

    /** 探针专用单线程执行器（超时后会被整体替换，见 [probeWithTimeout]）。 */
    @Volatile
    private var probeExecutor: java.util.concurrent.ExecutorService = newProbeExecutor()

    /** 累计泄漏的探针线程数（只增不清；隧道完全停止时才随 executor 归零）。 */
    private var probeExecutorLeaks = 0

    /**
     * **进程级**自动重试总预算。
     *
     * 为什么需要：`RecoveryPolicy` 的 8 次上限是「单会话」预算（每次进 runRecovery 都
     * `policy.reset()`），而监控协程在 CoreFailed 之后仍然存活，几分钟后又会 enterRecovery
     * 开一轮**全新的 8 次** —— 底层故障持续时就是无上限的「硬杀核心 + 关 TUN → 重建 → 再失败」
     * 循环。这里再压一层总预算，只有**真正连上**或**用户手动启动**才清零。
     */
    @Volatile
    private var totalAutoRetries = 0

    /**
     * 由 [EasyTierVpnService.onRevoke] 在其原有逻辑之后**追加**调用。
     * 只在「本状态机认为隧道活着」时才判为被接管：用户主动 stop() 时状态已是 Stopping，
     * 不会误报 VpnConflict。
     */
    fun onVpnRevoked() {
        if (selfCleanupInProgress) {
            AppLogger.d(TAG, "onVpnRevoked ignored — triggered by our own hardCleanup")
            return
        }
        val current = _state.value
        val tunnelActive = current is NetState.Connected ||
            current is NetState.EstablishingTun ||
            current is NetState.Connecting ||
            current is NetState.StartingCore
        if (!tunnelActive) {
            AppLogger.d(TAG, "onVpnRevoked ignored in state ${current.toUiLabel(true)}")
            return
        }
        val myGen = synchronized(stateLock) {
            if (_state.value !== current || EasyTierVpnService.self != null) return
            advanceGeneration()
        }
        scope.launch {
            if (!isCurrent(myGen)) return@launch
            stopMonitor()
            recoveryJob?.cancel()
            recoveryJob = null
            // 区分两种 revoke：
            // ① 没有别的 VPN 占着默认网络 → 是用户从系统设置里自己断开的（或我们的 TUN 被系统收走）。
            //    旧实现一律判 VpnConflict，UI 停在「被其他 VPN 占用」且**核心继续空跑**、不自动重试。
            // ② 默认网络已被别的 VPN 占住 → 真的被接管。
            val userDisconnected = !vpnHoldsDefaultNetwork()
            if (userDisconnected) {
                NetworkDiagnostics.log(
                    "vpn:user-disconnect", DiagCategory.VPN_TAKEOVER,
                    mapOf("generation" to myGen, "prev" to current.toUiLabel(false))
                )
                // 隧道没了核心不该继续跑：否则 native 实例带着 socket 空转、还挡着下次启动
                runCatching { EasyTierManager.getInstance().stop() }
                    .onFailure { AppLogger.w(TAG, "stop after revoke failed: ${it.message}") }
                emit(myGen, NetState.Stopped)
            } else {
                NetworkDiagnostics.log(
                    "vpn:takeover", DiagCategory.VPN_TAKEOVER,
                    mapOf("generation" to myGen, "prev" to current.toUiLabel(false))
                )
                emit(myGen, NetState.VpnConflict)
            }
        }
    }

    /**
     * 用户在系统弹窗里刚刚授权了 VPN —— 由 MainActivity 的授权回调调用。
     *
     * 只有「因为缺授权停住」的状态才重新进恢复流程；其它状态一律不动，
     * 避免和用户刚点的启动/停止抢方向盘（权限对话框回来时最常见的就是这两种）。
     *
     * 第三批细化：如果**核心还在跑**（VIP 已读到、只是 TUN 没建），不需要「清理 → 重建」，
     * 监控循环的下一次 tick 会自己重新 `ensureTunEstablished()` 接上 —— 这里只记日志。
     */
    fun onVpnPermissionGranted() {
        val cur = _state.value
        if (cur !is NetState.WaitingVpnPermission) {
            AppLogger.d(TAG, "onVpnPermissionGranted ignored in state ${cur.toUiLabel(true)}")
            return
        }
        NetworkDiagnostics.trace("vpn:permission-granted", mapOf("state" to cur.toUiLabel(false)))
        if (EasyTierManager.isRunning || startPhaseActive) {
            // 核心健在 / 正在启动：只为 TUN 补一次授权。
            // 启动流程结束后监控循环会自己重试（≤2s），这里清理重建只会白折腾一次核心。
            NetworkDiagnostics.trace(
                "vpn:permission-granted-retry-tun",
                mapOf(
                    "coreRunning" to EasyTierManager.isRunning,
                    "startPhase" to startPhaseActive,
                    "note" to "monitor loop will retry TUN"
                )
            )
            return
        }
        enterRecovery("vpn-permission-granted", category = null)
    }

    /**
     * 网络环境（去抖 500ms 后）变了 → 决策链路重评估。
     * 只处理两类事：网络恢复时给恢复任务一个「立即重试」信号；VPN 环境变化时重判冲突。
     * **不做**清理 / 重启（那是健康检查 + 恢复流程的职责）。
     */
    private fun onNetworkSettled(snap: NetworkSnapshot) {
        val cur = _state.value
        NetworkDiagnostics.trace(
            "net:settled",
            mapOf("snapshot" to snap.label(), "state" to cur.toUiLabel(false))
        )
        val tunnelActive = cur is NetState.Connected || cur is NetState.Connecting ||
            cur is NetState.EstablishingTun ||
            cur is NetState.StartingCore || cur is NetState.Reconnecting || cur is NetState.WaitingNetwork

        if (!tunnelActive) {
            // 被冲突 / 等授权停住时，只有 VPN 环境变化才重新评估（不自动重试）
            if (cur is NetState.VpnConflict || cur is NetState.WaitingVpnPermission) reevaluateVpnEnv()
            return
        }

        if (snap.hasInternet) {
            outageLogged = false
            if (cur is NetState.Reconnecting || cur is NetState.WaitingNetwork) {
                // 网络恢复：允许立即触发一次恢复尝试（不等退避）。
                // 但必须限频：WiFi 弱信号 / 门户认证这类几秒抖动一次的场景，否则每个
                // 500ms 去抖窗口都会立刻打断退避，等于「清理 → 重建」死循环。
                val nowMs = SystemClock.elapsedRealtime()
                if (nowMs - lastUrgentAt >= URGENT_RETRY_MIN_GAP_MS) {
                    lastUrgentAt = nowMs
                    urgentRetry.trySend(Unit)
                }
                // 恢复协程已经退出（等网络等过头）→ 重新拉起，否则状态会卡在 WaitingNetwork。
                // 正在跑 start 流程时不抢方向盘（那是用户的启动，不是恢复）。
                if (!startPhaseActive && recoveryJob?.isActive != true) {
                    enterRecovery("network-back", category = null)
                }
            }
        } else {
            if (!outageLogged) {
                outageLogged = true
                NetworkDiagnostics.log(
                    "net:lost", DiagCategory.NETWORK_UNAVAILABLE,
                    mapOf("state" to cur.toUiLabel(false), "snapshot" to snap.label())
                )
            }
            // 断网不立刻拆核心：交给监控循环的连续 3 次健康判定（6s），
            // 短暂 Wi-Fi ↔ 蜂窝切换不至于误杀隧道。
        }

        if (snap.isVpn || cur is NetState.VpnConflict) reevaluateVpnEnv()
    }

    /**
     * 重新判定 VPN 授权 / 占用（只在「VPN 环境变化」或「被冲突停住」时调用）。
     * - 变成 TAKEN_BY_OTHER → 直接 VpnConflict（停监控、停恢复，不自动重试）
     * - 冲突解除 / 授权已给 → 隧道已不在的话回落到 Stopped，把决定权交回用户
     */
    private fun reevaluateVpnEnv() {
        if (lastRequest?.noTunMode == true) return
        scope.launch {
            val gen = generation.get()
            val before = _state.value
            val auth = vpnEnv.authorizationState()
            if (gen != generation.get()) return@launch
            when (auth) {
                VpnAuthState.TAKEN_BY_OTHER -> {
                    if (_state.value !is NetState.VpnConflict) {
                        monitorJob?.cancel()
                        monitorJob = null
                        recoveryJob?.cancel()
                        recoveryJob = null
                        NetworkDiagnostics.log(
                            "vpn:conflict", DiagCategory.VPN_TAKEOVER,
                            mapOf("generation" to gen, "prev" to before.toUiLabel(false))
                        )
                        emitState(NetState.VpnConflict)
                    }
                }
                VpnAuthState.AUTHORIZED, VpnAuthState.NEEDS_PERMISSION -> {
                    val now = _state.value
                    if ((now is NetState.VpnConflict || now is NetState.WaitingVpnPermission) &&
                        !EasyTierManager.isRunning
                    ) {
                        NetworkDiagnostics.trace(
                            "vpn:env-cleared",
                            mapOf("generation" to gen, "auth" to auth, "prev" to now.toUiLabel(false))
                        )
                        emitState(NetState.Stopped)
                    }
                }
            }
        }
    }

    // ── 监控循环（健康判定） ──

    /**
     * 停止监控循环的统一入口。
     *
     * 为什么要封装：旧代码在 `onTunBlocked` 里只写 `monitorJob = null` 而**没有 cancel**，
     * 那个协程其实还在跑（代数未变，`isCurrent` 仍为真）。于是「新启动的监控 + 孤儿监控」
     * 会同时 probe / ensureTunEstablished / 互相覆盖状态，而 `stop()` 拿到 null 也取消不掉它。
     */
    /**
     * 带超时的探针调用。
     *
     * 为什么要专属 executor：`core.probeNetworkStatusBlocking()` 是**同步 JNI**，native 卡死时
     * 既不返回也没有取消点。`withTimeoutOrNull` 只能取消协程，救不了卡住的调用；
     * 而共享的 Dispatchers.Default（CPU 池）被卡住会连带拖停其他组件。
     * 这里用单线程守护 executor + `future.get(timeout)`：超时就**弃用这条线程**换一条新的，
     * 最多泄漏一个线程，不会污染共享池，也不会让后续探针排在一个死线程后面。
     */
    @Synchronized
    private fun probeWithTimeout(): ProbeResult = try {
        probeExecutor
            .submit<NetworkProbe?> { runCatching { core.probeNetworkStatusBlocking() }.getOrNull() }
            .get(PROBE_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            .let { ProbeResult(it, timedOut = false) }
    } catch (e: java.util.concurrent.TimeoutException) {
        replaceProbeExecutor("timeout")
        ProbeResult(probe = null, timedOut = true)
    } catch (e: java.util.concurrent.RejectedExecutionException) {
        // 另一个调用方刚把 executor 换掉了（monitor 与 awaitTunnelReady 会并发探针）。
        // 这**不是**「核心没有 VIP」，必须按超时语义处理，否则会被算进 failStreak 触发误判重建。
        NetworkDiagnostics.log(
            "probe:rejected", DiagCategory.NATIVE_HANG,
            mapOf("note" to "executor was replaced concurrently")
        )
        replaceProbeExecutor("rejected")
        ProbeResult(probe = null, timedOut = true)
    } catch (t: Throwable) {
        ProbeResult(probe = null, timedOut = false)
    }

    /**
     * 换掉卡死的探针 executor。
     *
     * `shutdownNow()` 的 interrupt 对阻塞在 JNI 里的线程是无效的，那条线程会一直活着 ——
     * 所以每次超时都会泄漏一个线程，必须计数并设上限，避免长时间运行后线程无限累积。
     */
    private fun replaceProbeExecutor(why: String) {
        // 累计泄漏数：**只增不清**（只有隧道真正停止时才随 executor 一起归零），
        // 否则「中途成功一次」就把计数清零，长时间 native 卡死时永远触发不到上限。
        if (probeExecutorLeaks >= MAX_PROBE_EXECUTOR_REPLACEMENTS) {
            // 到这里说明 native 反复卡死，再换新线程只会无限堆线程 —— 不再新建，
            // 后续探针会排在卡死的线程后面并一律超时，由 NATIVE_HANG 恢复流程处理。
            NetworkDiagnostics.log(
                "probe:executor-exhausted", DiagCategory.NATIVE_HANG,
                mapOf("leaks" to probeExecutorLeaks, "why" to why, "action" to "stop-replacing")
            )
            return
        }
        probeExecutorLeaks++
        runCatching { probeExecutor.shutdownNow() }
        probeExecutor = newProbeExecutor()
    }

    private fun newProbeExecutor(): java.util.concurrent.ExecutorService =
        java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "easytier-probe").apply { isDaemon = true }
        }

    /** 探针结果：区分「拿不到数据」与「超时」——后者不能算成核心没 VIP。 */
    private data class ProbeResult(val probe: NetworkProbe?, val timedOut: Boolean)

    private fun stopMonitor() {
        monitorJob?.cancel()
        monitorJob = null
    }

    /**
     * 隧道彻底停止时回收探针线程（长时间不连网不该留一条常驻线程）。
     *
     * **必须换新实例**：只 shutdown 不换的话，字段里留着一个已终止的 executor，
     * 下一次启动的第一个探针 submit 必然抛 RejectedExecutionException →
     * 被当成「超时」→ 每次 stop→start 都往诊断里塞一条假的 NATIVE_HANG。
     */
    @Synchronized
    private fun releaseProbeExecutor() {
        runCatching { probeExecutor.shutdown() }
        probeExecutor = newProbeExecutor()
        probeExecutorLeaks = 0
    }

    private fun startMonitor(gen: Long): Job = scope.launch(Dispatchers.IO) {
        var lastVip: String? = null
        var failStreak = 0
        var hangLogged = false
        var connectingSince = SystemClock.elapsedRealtime()
        var noPeerSince = 0L
        var nodeUnreachableLogged = false
        var tunFailStreak = 0
        var probeTimeoutStreak = 0

        while (isActive) {
            if (!isCurrent(gen)) return@launch
            // 同步 JNI + JSON 解析：全在 IO 线程，主线程一个字节都不碰。
            // 用专属 executor + future.get(timeout)：`withTimeoutOrNull` 对**阻塞型**任务是无效的
            // （实测：withContext 会等子任务真正结束，native 卡死时照样永久挂住），
            // 而 Dispatchers.Default 是 CPU 池（= 核数个线程），几个卡死的探针就能把它占死，
            // 连带拖停 NetworkMonitor / 日志页。
            val probeRes = probeWithTimeout()
            if (probeRes.timedOut) {
                probeTimeoutStreak++
                NetworkDiagnostics.log(
                    "monitor:probe-timeout", DiagCategory.NATIVE_HANG,
                    mapOf("generation" to gen, "consecutive" to probeTimeoutStreak)
                )
                if (probeTimeoutStreak >= PROBE_TIMEOUT_STREAK_TO_RECOVER) {
                    stopMonitor()
                    enterRecovery(
                        reason = "native-hang",
                        category = DiagCategory.NATIVE_HANG,
                        detail = mapOf("generation" to gen, "consecutive" to probeTimeoutStreak)
                    )
                    return@launch
                }
                delay(MONITOR_INTERVAL_MS)
                continue
            }
            probeTimeoutStreak = 0
            val probe: NetworkProbe? = probeRes.probe
            if (!isCurrent(gen)) return@launch
            val now = SystemClock.elapsedRealtime()

            if (probe != null && probe.ipv4 != null) {
                val vip = probe.ipv4
                failStreak = 0
                hangLogged = false

                if (vip != lastVip) {
                    lastVip = vip
                    // VIP 变化（首次分配 / 地址变了）→ 通知 UI 侧（UI 只做展示与弹授权框，
                    // **不再**由它启动 TUN；第三批把这件事收回到本类）
                    runCatching { onVipReady?.invoke(vip, probe.cidrs) }
                        .onFailure { AppLogger.e(TAG, "onVipReady callback failed", it) }
                }

                // ── TUN：状态机自己的职责（第三批）──
                // 读到 VIP 只是「核心准备好」，流量还得靠 TUN；不建 TUN 就绝不能报 Connected。
                when (ensureTunReady(gen, vip, probe.cidrs)) {
                    TunReadiness.READY -> {
                        tunFailStreak = 0
                        // **Connected 的唯一发源地**：VIP 已读到 且 isTunUp() 为 true
                        if (_state.value !is NetState.Connected) {
                            // 真正连上了：下次故障重新获得完整预算
                            totalAutoRetries = 0
                            emit(gen, NetState.Connected(vip, now))
                            NetworkDiagnostics.trace(
                                "monitor:connected",
                                mapOf(
                                    "generation" to gen,
                                    "ipv4" to vip,
                                    "cidrs" to probe.cidrs.size,
                                    "peers" to probe.peerCount,
                                    "tunUp" to EasyTierVpnService.isTunUp()
                                )
                            )
                        }
                    }
                    TunReadiness.WAITING_PERMISSION -> {
                        // 缺授权：状态已在 ensureTunReady 里置成 WaitingVpnPermission，
                        // 授权回来后下一次 tick 会自动接上，不需要清理重建。
                        tunFailStreak = 0
                    }
                    TunReadiness.COOLDOWN -> {
                        // 冷却中：本轮什么都没做，不计数（否则 5s 冷却会被算成 2~3 次失败）
                    }
                    // 第四批：TUN 被明确拒绝 —— 状态已在 ensureTunReady/onTunBlocked 里
                    // 置成 VpnConflict / CoreFailed，这里只负责退出循环，**不进退避、不重试**。
                    TunReadiness.BLOCKED -> {
                        NetworkDiagnostics.trace(
                            "monitor:stop-tun-blocked",
                            mapOf("generation" to gen, "state" to _state.value.toUiLabel(false))
                        )
                        monitorJob = null
                        return@launch
                    }
                    TunReadiness.RETRY -> {
                        if (++tunFailStreak >= TUN_MAX_FAILED_ATTEMPTS) {
                            monitorJob = null
                            NetworkDiagnostics.log(
                                "monitor:tun-unavailable", DiagCategory.STALE_CONNECTION,
                                mapOf(
                                    "generation" to gen,
                                    "attempts" to tunFailStreak,
                                    "ipv4" to vip,
                                    "tunUp" to EasyTierVpnService.isTunUp()
                                )
                            )
                            enterRecovery(
                                reason = "tun-not-established",
                                category = DiagCategory.STALE_CONNECTION,
                                detail = mapOf(
                                    "generation" to gen,
                                    "prev" to _state.value.toUiLabel(false),
                                    "attempts" to tunFailStreak
                                )
                            )
                            return@launch
                        }
                    }
                }

                // NODE_UNREACHABLE：连上了（有 VIP）但长时间一个 peer 都没有。
                // **只写诊断日志，不参与状态判定** —— 该阈值未经真机校准，
                // 空网络 / 只有自身节点的合法场景也会命中，不能据此降级或重连。
                if (probe.peerCount == 0) {
                    if (noPeerSince == 0L) {
                        noPeerSince = now
                    } else if (!nodeUnreachableLogged && now - noPeerSince >= NODE_UNREACHABLE_MS) {
                        nodeUnreachableLogged = true
                        NetworkDiagnostics.log(
                            "monitor:no-peer", DiagCategory.NODE_UNREACHABLE,
                            mapOf(
                                "generation" to gen,
                                "afterMs" to (now - noPeerSince),
                                "ipv4" to vip,
                                "network" to networkMonitor.snapshot().label(),
                                "note" to "阈值未经真机校准，仅记录日志"
                            )
                        )
                    }
                } else {
                    noPeerSince = 0L
                    nodeUnreachableLogged = false
                }
            } else {
                failStreak++
                val cur = _state.value
                if (failStreak == HEALTH_FAIL_STREAK) {
                    NetworkDiagnostics.log(
                        "monitor:no-vip", DiagCategory.STALE_CONNECTION,
                        mapOf(
                            "generation" to gen,
                            "consecutive" to failStreak,
                            "windowMs" to if (_state.value is NetState.Connected) {
                                steadyFailWindowMs()
                            } else {
                                HEALTH_FAIL_WINDOW_MS
                            },
                            "state" to cur.toUiLabel(false),
                            "coreRunning" to (probe?.coreRunning ?: false)
                        )
                    )
                    // DNS_FAIL：核心 running、网络有 INTERNET，却读不到 VIP → 疑似 DNS / 路由问题
                    if (probe?.coreRunning == true && networkMonitor.snapshot().hasInternet) {
                        NetworkDiagnostics.log(
                            "monitor:no-vip-with-internet", DiagCategory.DNS_FAIL,
                            mapOf(
                                "generation" to gen,
                                "consecutive" to failStreak,
                                "error" to probe.errorMsg
                            )
                        )
                        logProxyHint("monitor:dns-fail-proxy-hint")
                    }
                }
                if (failStreak >= HANG_AFTER_FAILS && !hangLogged) {
                    hangLogged = true
                    NetworkDiagnostics.log(
                        "monitor:native-hang", DiagCategory.NATIVE_HANG,
                        mapOf(
                            "generation" to gen,
                            "consecutive" to failStreak,
                            "pollMs" to MONITOR_INTERVAL_MS
                        )
                    )
                }

                // 判定失效：Connected 看连续失败次数；Connecting 看「核心起来后多久还没 VIP」
                val failed = when (cur) {
                    is NetState.Connected -> failStreak >= HEALTH_FAIL_STREAK
                    // EstablishingTun 期间 VIP 又读不到了：TUN 大概率也没建起来，同样算失效
                    is NetState.EstablishingTun -> failStreak >= HEALTH_FAIL_STREAK
                    is NetState.Connecting ->
                        failStreak >= HEALTH_FAIL_STREAK && now - connectingSince >= CONNECT_TIMEOUT_MS
                    else -> false
                }
                if (failed) {
                    monitorJob = null
                    val reason = if (cur is NetState.Connecting) "connect-timeout" else "stale-vip"
                    if (probe == null) {
                        // collectNetworkInfos 连续拿不到任何返回 —— native 侧疑似卡死
                        NetworkDiagnostics.log(
                            "monitor:native-hang-degrade", DiagCategory.NATIVE_HANG,
                            mapOf("generation" to gen, "consecutive" to failStreak, "reason" to reason)
                        )
                    }
                    enterRecovery(
                        reason = reason,
                        category = DiagCategory.STALE_CONNECTION,
                        detail = mapOf(
                            "generation" to gen,
                            "consecutive" to failStreak,
                            "prev" to cur.toUiLabel(false),
                            "elapsedMs" to (now - connectingSince),
                            "error" to probe?.errorMsg
                        )
                    )
                    return@launch
                }
            }
            // 稳定 Connected 期间降频到 10s：2s 一轮的同步 JNI 是持续的耗电来源，
            // 而稳定期不需要 2s 粒度；过渡/异常状态仍保持 2s。
            delay(
                if (_state.value is NetState.Connected) MONITOR_INTERVAL_STEADY_MS
                else MONITOR_INTERVAL_MS
            )
        }
    }

    /** [ensureTunReady] 的结论：能不能置 Connected。 */
    private enum class TunReadiness {
        /** TUN 已建立（或本来就在），可以置 [NetState.Connected]。 */
        READY,
        /** 缺 VPN 授权：状态停在 [NetState.WaitingVpnPermission]，等用户授权后重试。 */
        WAITING_PERMISSION,
        /** 上一次刚失败，冷却中 —— 本轮没发起任何动作，**不算一次失败**。 */
        COOLDOWN,
        /** 本次真的失败了（超时 / 异常 / 参数非法）—— 不能报 Connected，计入失败次数。 */
        RETRY,
        /**
         * `establish()` 被**明确拒绝**（被其他 VPN 占用 / 失去授权 / startService 发不出去）。
         *
         * 与 [RETRY] 的区别是不重试：状态已经在 [onTunBlocked] 里置成
         * [NetState.VpnConflict] 或 [NetState.CoreFailed]，监控/恢复循环都必须退出，
         * 否则就会变成「5 次白等 + 无限重试 + UI 永久正在启动」。
         */
        BLOCKED
    }

    /**
     * **建 TUN 的唯一实现**（第三批的核心改动）。
     *
     * 链路：读到 VIP → [NetState.EstablishingTun] → `EasyTierManager.ensureTunEstablished()`
     * → 轮询 [EasyTierVpnService.isTunUp] → READY。
     *
     * 为什么不能用「回调 Activity 去 startService」：Activity 可能从未创建 / 已被系统回收，
     * 那时回调是 null，核心在跑、VIP 也有，但永远没人建 TUN。现在这条路与本进程有没有界面
     * 完全无关。
     *
     * @return [TunReadiness]；调用方**必须**按它的结论决定状态
     */
    private suspend fun ensureTunReady(gen: Long, ipv4: String, cidrs: List<String>): TunReadiness {
        // 无 TUN 模式：核心自己就是隧道（与第二批行为一致）
        if (lastRequest?.noTunMode == true) return TunReadiness.READY
        // 快路径：TUN 活着且就是这一组参数 —— 什么都不做
        // core 是 getInstance()：未初始化时会抛 IllegalStateException。这里跑在无
        // CoroutineExceptionHandler 的 scope 里，裸调会直接崩进程。
        if (EasyTierVpnService.isTunUp() &&
            runCatching { core.isTunTrackedFor(ipv4, cidrs) }.getOrDefault(false)
        ) return TunReadiness.READY
        // 上一次刚失败：冷却中，本轮不折腾（避免 2s 一次的 startService 风暴）
        if (SystemClock.elapsedRealtime() - lastTunFailAt < TUN_RETRY_COOLDOWN_MS) return TunReadiness.COOLDOWN

        emit(gen, NetState.EstablishingTun)
        // 第四批：以本次调用为界，只认这条界之后新产生的 establish 失败
        val tunCallStartedAt = SystemClock.elapsedRealtime()
        val result = runCatching { core.ensureTunEstablished(ipv4, cidrs) }
            .onFailure { AppLogger.w(TAG, "ensureTun failed: ${it.message}") }
            .getOrNull() ?: TunEnsureResult.FAILED

        when (result) {
            TunEnsureResult.NO_TUN_MODE -> return TunReadiness.READY
            TunEnsureResult.NEED_PERMISSION -> {
                NetworkDiagnostics.trace(
                    "tun:need-permission",
                    mapOf("generation" to gen, "ipv4" to ipv4)
                )
                emit(gen, NetState.WaitingVpnPermission)
                return TunReadiness.WAITING_PERMISSION
            }
            // 第四批：establish 已被明确拒绝 —— 立刻给终态，不做任何等待
            TunEnsureResult.SERVICE_FAILED -> {
                stopMonitor()
                emit(gen, NetState.CoreFailed("VPN service start failed"))
                return TunReadiness.BLOCKED
            }
            TunEnsureResult.BACKGROUND_RESTRICTED -> {
                if (!isCurrent(gen)) return TunReadiness.RETRY
                if (!_backgroundRestricted.value) {
                    _backgroundRestricted.value = true
                    val zh = appContext.getSharedPreferences("easytier_lang", Context.MODE_PRIVATE)
                        .getBoolean("lang_zh", true)
                    toastOnMain(T("后台启动受限，请打开 Orbit",
                        "Background start restricted. Open Orbit to continue.", zh))
                }
                lastTunFailAt = SystemClock.elapsedRealtime()
                return TunReadiness.RETRY
            }
            TunEnsureResult.TUN_BLOCKED -> return onTunBlocked(gen, ipv4, "ensureTunEstablished")
            TunEnsureResult.FAILED -> {
                lastTunFailAt = SystemClock.elapsedRealtime()
                return TunReadiness.RETRY
            }
            TunEnsureResult.ALREADY_UP, TunEnsureResult.STARTING -> Unit
        }

        // 等 TUN 真的建起来（establish() 在 service 的主线程执行，有调度延迟）
        val deadline = SystemClock.elapsedRealtime() + TUN_ESTABLISH_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            if (!isCurrent(gen)) return TunReadiness.RETRY
            if (EasyTierVpnService.isTunUp()) {
                NetworkDiagnostics.trace(
                    "tun:up",
                    mapOf(
                        "generation" to gen,
                        "ipv4" to ipv4,
                        "ensure" to result.name,
                        "waitMs" to (TUN_ESTABLISH_TIMEOUT_MS - (deadline - SystemClock.elapsedRealtime()))
                    )
                )
                return TunReadiness.READY
            }
            // 第四批（修「一直在启动」）：establish 已经明确失败 → **立刻**结束等待。
            // 旧实现只能等满 TUN_ESTABLISH_TIMEOUT_MS(10s) 再进冷却/重试，5 次之后
            // 监控协程自己退出但状态仍停在 EstablishingTun —— UI 于是永久「正在启动」。
            val establishError = core.establishErrorSince(tunCallStartedAt)
            if (establishError != null) {
                return onTunBlocked(gen, ipv4, "establishError=$establishError")
            }
            delay(TUN_POLL_INTERVAL_MS)
        }

        lastTunFailAt = SystemClock.elapsedRealtime()
        NetworkDiagnostics.log(
            "tun:establish-timeout", DiagCategory.STALE_CONNECTION,
            mapOf(
                "generation" to gen,
                "ipv4" to ipv4,
                "afterMs" to TUN_ESTABLISH_TIMEOUT_MS,
                "serviceAlive" to (EasyTierVpnService.self != null)
            )
        )
        return TunReadiness.RETRY
    }

    /**
     * TUN 被**明确拒绝**之后的统一收尾（第四批）：归因 → 诊断 → 终态，然后**停止**监控/恢复。
     *
     * 归因规则（顺序不能反）：
     * 1. 默认网络带 `TRANSPORT_VPN` 且我们自己的 TUN 没起来
     *    （`EasyTierVpnService.self == null || !isTunUp()`）→ [NetState.VpnConflict]
     *    （别人的 VPN 占着 VpnService，`establish()` 必然失败）。
     * 2. 其它情况 → [NetState.CoreFailed]，原因带上 VpnService 报的 establish 错误码。
     *
     * 为什么不能转身进 [enterRecovery]：VPN 占用是**环境问题**，只能等环境变化
     * （第二批规则：这一类不进指数退避），无脑重试只会让 UI 在「正在启动」和「正在重连」之间抖。
     */
    private fun onTunBlocked(gen: Long, ipv4: String, why: String): TunReadiness {
        val vpnNetworkHeld = vpnHoldsDefaultNetwork()
        val ownTunUp = EasyTierVpnService.isTunUp()
        val establishError: TunEstablishError = EasyTierVpnService.lastEstablishError
        if (establishError == TunEstablishError.PERMISSION_MISSING) {
            emit(gen, NetState.WaitingVpnPermission)
            return TunReadiness.WAITING_PERMISSION
        }
        val takenByOtherVpn = vpnNetworkHeld && !ownTunUp &&
            establishError != TunEstablishError.FOREGROUND_FAILED
        NetworkDiagnostics.log(
            "tun:blocked", DiagCategory.VPN_TAKEOVER,
            mapOf(
                "generation" to gen,
                "ipv4" to ipv4,
                "why" to why,
                "establishError" to establishError.name,
                "vpnNetworkHeld" to vpnNetworkHeld,
                "ownTunUp" to ownTunUp,
                "ownServiceAlive" to (EasyTierVpnService.self != null),
                "verdict" to if (takenByOtherVpn) "vpn-takeover" else "establish-failed"
            )
        )
        // 建 TUN 已确定失败：监控循环不该再跑（下一次用户启动会重建）
        // 注意必须 cancel，不能只把字段置 null（否则协程继续跑成孤儿）
        stopMonitor()
        if (takenByOtherVpn) {
            emit(gen, NetState.VpnConflict)
        } else {
            emit(gen, NetState.CoreFailed("TUN establish failed (${establishError.name})"))
        }
        return TunReadiness.BLOCKED
    }

    /**
     * 默认网络是否是 VPN（**不判断是不是我们自己的**，调用点再用 `isTunUp()` 排除）。
     * 取不到时回落到 [NetworkMonitor] 的 `TRANSPORT_VPN` 跟踪结果。
     */
    @Suppress("DEPRECATION") // activeNetwork：minSdk 23 上这是可用入口（默认网络回调要 API 24）
    private fun vpnHoldsDefaultNetwork(): Boolean {
        return try {
            val cm = connectivityManager ?: return networkMonitor.snapshot().isVpn
            // activeNetwork 已废弃但仍返回「当前默认网络」，minSdk 23 上没有 API 24 的替代
            val net = cm.activeNetwork ?: return networkMonitor.snapshot().isVpn
            val caps = cm.getNetworkCapabilities(net) ?: return networkMonitor.snapshot().isVpn
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        } catch (t: Throwable) {
            AppLogger.w(TAG, "vpnHoldsDefaultNetwork probe failed: ${t.message}")
            networkMonitor.snapshot().isVpn
        }
    }

    // ── 恢复流程（指数退避） ──

    /**
     * **唯一**的恢复入口：降级状态 → 记录诊断 → 起恢复协程。
     *
     * 防重入：已有恢复任务在跑时**只更新目标状态**（不新建、不推进代数），
     * 并给正在退避的任务一个「立刻重评估」的信号。
     */
    private fun enterRecovery(
        reason: String,
        category: DiagCategory?,
        detail: Map<String, Any?> = emptyMap()
    ) {
        val hasNet = networkMonitor.snapshot().hasInternet
        val firstDelay = policy.nextDelay(1)

        if (recoveryJob?.isActive == true) {
            // 去抖：网络事件密集 / 监控重复上报时，不重复起恢复任务
            NetworkDiagnostics.log(
                "recovery:dedup", DiagCategory.RECONNECT_CONFLICT,
                detail + mapOf("reason" to reason, "state" to _state.value.toUiLabel(false))
            )
            val cur = _state.value
            if (isCurrent(recoveryGen) && cur !is NetState.Reconnecting && cur !is NetState.WaitingNetwork) {
                emitState(
                    if (hasNet) NetState.Reconnecting(1, firstDelay)
                    else NetState.WaitingNetwork("network-lost")
                )
            }
            urgentRetry.trySend(Unit)
            return
        }

        // 取消过期任务：新恢复任务推进代数，旧监控/旧尝试的续体全部作废
        val myGen = advanceGeneration()
        monitorJob?.cancel()
        monitorJob = null
        val enterDetail = detail + mapOf("reason" to reason, "generation" to myGen, "network" to hasNet)
        if (category != null) {
            NetworkDiagnostics.log("recovery:enter", category, enterDetail)
        } else {
            NetworkDiagnostics.trace("recovery:enter", enterDetail)
        }
        // 1) 状态降级
        emitState(
            if (hasNet) NetState.Reconnecting(1, firstDelay)
            else NetState.WaitingNetwork("network-lost")
        )
        // 2) 诊断补充：用户配了 socks5 时给一条如实的提示
        logProxyHint("recovery:proxy-hint")
        // 3) 进恢复流程（清理在恢复流程里做：先清理再重建）
        recoveryGen = myGen
        recoveryJob = scope.launch { runRecovery(myGen, reason) }
    }

    /**
     * 恢复循环。每次尝试都是「先清理再重建」，绝不只调 reconnect 而不看内部状态。
     *
     * 顺序固定：等待（退避 / 去抖）→ VPN 环境检查 → 等网络检查 → 清理 → 重建 → 失败则下一轮。
     */
    private suspend fun runRecovery(gen: Long, reason: String) {
        policy.reset()
        var attempt = 0
        var netWaitRounds = 0
        NetworkDiagnostics.trace("recovery:begin", mapOf("generation" to gen, "reason" to reason))
        // 取消（stop / 新 start / 新一代恢复）时 delay/receive 会抛 CancellationException 退出
        while (true) {
            if (!isCurrent(gen)) {
                recoveryAborted(gen, "new-generation")
                return
            }
            // 去抖 500ms：网络事件密集时不重复触发
            delay(RecoveryPolicy.DEBOUNCE_MS)
            if (!isCurrent(gen)) {
                recoveryAborted(gen, "new-generation")
                return
            }
            val req = lastRequest
            if (req == null) {
                emit(gen, NetState.CoreFailed("no pending start request"))
                return
            }
            attempt++
            totalAutoRetries++
            if (policy.exceeded(attempt) || totalAutoRetries > MAX_TOTAL_AUTO_RETRIES) {
                // 5) 达上限：转 CoreFailed，停止自动重试（手动启动入口仍可用）
                NetworkDiagnostics.log(
                    "recovery:exhausted", DiagCategory.STALE_CONNECTION,
                    mapOf(
                        "generation" to gen,
                        "attempts" to (attempt - 1),
                        "totalAttempts" to totalAutoRetries,
                        "budget" to MAX_TOTAL_AUTO_RETRIES
                    )
                )
                // 必须显式停掉监控：否则它会在 CoreFailed 后继续跑，并再次 enterRecovery
                stopMonitor()
                recoveryJob = null
                emit(
                    gen,
                    NetState.CoreFailed(
                        "reconnect attempts exhausted (${attempt - 1}, total $totalAutoRetries)"
                    )
                )
                return
            }

            // 6) VPN 冲突 / 等授权：不进退避循环，也不无限请求授权
            if (!req.noTunMode) {
                when (vpnEnv.authorizationState()) {
                    VpnAuthState.TAKEN_BY_OTHER -> {
                        NetworkDiagnostics.log(
                            "recovery:vpn-conflict", DiagCategory.VPN_TAKEOVER,
                            mapOf("generation" to gen, "attempt" to attempt)
                        )
                        emit(gen, NetState.VpnConflict)
                        return
                    }
                    VpnAuthState.NEEDS_PERMISSION -> {
                        NetworkDiagnostics.trace(
                            "recovery:wait-permission",
                            mapOf("generation" to gen, "attempt" to attempt)
                        )
                        emit(gen, NetState.WaitingVpnPermission)
                        return
                    }
                    VpnAuthState.AUTHORIZED -> Unit
                }
            }

            // 退避等待；网络恢复信号可以提前唤醒（4)
            val delayMs = policy.nextDelay(attempt)
            emit(gen, NetState.Reconnecting(attempt, delayMs))
            NetworkDiagnostics.trace(
                "recovery:attempt", mapOf("generation" to gen, "attempt" to attempt, "delayMs" to delayMs)
            )
            val wokeEarly = withTimeoutOrNull(delayMs) { urgentRetry.receive() } != null
            if (!isCurrent(gen)) {
                recoveryAborted(gen, "new-generation")
                return
            }
            if (!networkMonitor.snapshot().hasInternet) {
                // 没有网络：等网络，不消耗重试次数（等回来会由 urgentRetry 唤醒）
                attempt--
                // 进程级预算同样要退回来：断网时每轮等 30s，若不退还，24 次预算
                // ≈12 分钟无网就会被判终态 CoreFailed，网络恢复后也不再自愈。
                totalAutoRetries--
                netWaitRounds++
                emit(gen, NetState.WaitingNetwork("network-lost"))
                val slowed = netWaitRounds > MAX_NETWORK_WAIT_ROUNDS
                if (slowed && netWaitRounds == MAX_NETWORK_WAIT_ROUNDS + 1) {
                    // Third batch: 等太久不再退出协程（退出会让状态卡在 WaitingNetwork 且无人接手），
                    // 改为低频（每 NETWORK_RECHECK_MS）重新评估，直到网络回来 / 用户停止。
                    NetworkDiagnostics.log(
                        "recovery:wait-network-slowdown", DiagCategory.NETWORK_UNAVAILABLE,
                        mapOf(
                            "generation" to gen,
                            "rounds" to netWaitRounds,
                            "recheckMs" to NETWORK_RECHECK_MS
                        )
                    )
                } else if (!slowed) {
                    NetworkDiagnostics.log(
                        "recovery:wait-network", DiagCategory.NETWORK_UNAVAILABLE,
                        mapOf("generation" to gen, "round" to netWaitRounds)
                    )
                }
                // 低频段：只等 NETWORK_RECHECK_MS 就回来重判一次；正常段：等满退避上限
                val waitMs = if (slowed) NETWORK_RECHECK_MS else policy.maxDelay
                withTimeoutOrNull(waitMs) { urgentRetry.receive() }
                if (!isCurrent(gen)) {
                    recoveryAborted(gen, "new-generation")
                    return
                }
                continue
            }
            netWaitRounds = 0

            // 2) 先清理再重建（关 fd → 停 VpnService → stopAllInstances → 复位内部标志）
            hardCleanup()
            if (!isCurrent(gen)) {
                recoveryAborted(gen, "new-generation")
                return
            }
            val res = runStart(gen, req)
            if (res.isSuccess) {
                // 第三批：核心起来 ≠ 隧道可用。必须等 VIP **且** TUN 真的建起来，
                // 否则不允许把这次恢复算作成功（「核心起来了但 TUN 没建」是本次修的主缺陷）。
                if (awaitTunnelReady(gen, req)) {
                    NetworkDiagnostics.trace(
                        "recovery:ok",
                        mapOf("generation" to gen, "attempt" to attempt, "wokeEarly" to wokeEarly)
                    )
                    policy.reset()
                    return
                }
                if (!isCurrent(gen)) {
                    recoveryAborted(gen, "new-generation")
                    return
                }
                // 第四批：TUN 被明确拒绝（其他 VPN 占用 / establish 失败）时终态已经给出，
                // 恢复流程必须收手 —— 否则下一轮会把终态覆盖成 Reconnecting，
                // UI 就永远在「正在重连」里打转。
                val terminal = _state.value
                if (terminal is NetState.VpnConflict || terminal is NetState.CoreFailed) {
                    NetworkDiagnostics.log(
                        "recovery:stop-tun-blocked", DiagCategory.VPN_TAKEOVER,
                        mapOf(
                            "generation" to gen,
                            "attempt" to attempt,
                            "state" to terminal.toUiLabel(false),
                            "establishError" to EasyTierVpnService.lastEstablishError.name
                        )
                    )
                    return
                }
                // 超时算一次失败：继续下一轮（不清 policy / 不跳号）
                NetworkDiagnostics.log(
                    "recovery:tun-not-ready", DiagCategory.STALE_CONNECTION,
                    mapOf(
                        "generation" to gen,
                        "attempt" to attempt,
                        "afterMs" to (CONNECT_TIMEOUT_MS + TUN_ESTABLISH_TIMEOUT_MS),
                        "tunUp" to EasyTierVpnService.isTunUp()
                    )
                )
                continue
            }
            if (!isCurrent(gen)) {
                recoveryAborted(gen, "new-generation")
                return
            }
            val err = res.exceptionOrNull()
            if (err is CancellationException) {
                // runStart 自己发现代数过期（用户 stop / 新 start 抢在前面）
                recoveryAborted(gen, "start-superseded")
                return
            }
            NetworkDiagnostics.trace(
                "recovery:fail",
                mapOf("generation" to gen, "attempt" to attempt, "error" to (err?.message ?: "unknown"))
            )
            // 7) 单次失败不终止恢复机制 —— 继续下一轮（除上面两条退出条件）
        }
    }

    /**
     * 恢复流程专用：等「读到 VIP **且** TUN 已建立」。
     *
     * 与监控循环共用 [ensureTunReady]（内部幂等，两个协程并发调用也只会发起一次 startService）。
     * 返回 false 表示这次恢复没达成「隧道可用」，runRecovery 会把它算作一次失败并进退避。
     */
    private suspend fun awaitTunnelReady(gen: Long, req: StartRequest): Boolean {
        val deadline = SystemClock.elapsedRealtime() +
            CONNECT_TIMEOUT_MS + TUN_ESTABLISH_TIMEOUT_MS
        while (isCurrent(gen) && SystemClock.elapsedRealtime() < deadline) {
            // 与监控循环共用同一套超时封装：恢复路径以前是裸调，native 卡死时会被永久阻塞
            val probe = probeWithTimeout().probe
            if (probe?.ipv4 != null) {
                if (req.noTunMode) return true          // 无 TUN 模式：VIP 到手即隧道可用
                when (ensureTunReady(gen, probe.ipv4, probe.cidrs)) {
                    TunReadiness.READY -> return true
                    // 缺授权：不在这里空转，交回 runRecovery 走 WaitingVpnPermission 分支
                    TunReadiness.WAITING_PERMISSION -> return false
                    // 第四批：TUN 被明确拒绝，终态已由 onTunBlocked 给出 → 让 runRecovery 收手
                    TunReadiness.BLOCKED -> return false
                    TunReadiness.COOLDOWN, TunReadiness.RETRY -> Unit
                }
            }
            delay(MONITOR_INTERVAL_MS)
        }
        return false
    }

    private fun recoveryAborted(gen: Long, why: String) {
        NetworkDiagnostics.log(
            "recovery:aborted", DiagCategory.RECONNECT_CONFLICT,
            mapOf(
                "generation" to gen,
                "currentGeneration" to generation.get(),
                "why" to why,
                "state" to _state.value.toUiLabel(false)
            )
        )
    }

    // ── 内部工具 ──

    private class StartRequest(
        val instanceName: String,
        val networkConfig: String,
        val noTunMode: Boolean,
        val dnsServer: String?
    )

    private fun isCurrent(gen: Long): Boolean = gen == generation.get()

    /** 只有当代任务可以写状态，旧任务一律作废（代数防覆盖的唯一入口）。 */
    private fun emit(gen: Long, s: NetState) = synchronized(stateLock) {
        if (isCurrent(gen)) emitState(s)
    }

    // 只校正当前已连接的 VPN。正常停止、旧实例迟到的回调和 noTun 均不受影响。
    internal fun onTunDestroyed() = synchronized(stateLock) {
        if (_state.value.shouldRecheckTun(lastRequest?.noTunMode, EasyTierVpnService.self != null)) {
            emitState(NetState.EstablishingTun)
        }
    }

    private fun emitState(s: NetState) = synchronized(stateLock) {
        if (s is NetState.Connected && lastRequest?.noTunMode == false &&
            !EasyTierVpnService.isTunUp()
        ) return@synchronized
        // 只记录确认连接。停止中及停止失败保留上一次确认值。
        s.runningMarker()?.let { running ->
            if (statePrefs.getBoolean("is_running", false) != running) {
                statePrefs.edit().putBoolean("is_running", running).apply()
            }
        }
        _state.value = s
        if (s !is NetState.EstablishingTun) _backgroundRestricted.value = false
    }

    private fun superseded(): Result<Unit> {
        NetworkDiagnostics.trace("start:superseded", mapOf("generation" to generation.get()))
        return Result.failure(CancellationException("start superseded by a newer start/stop"))
    }

    private fun drainUrgent() {
        while (urgentRetry.tryReceive().isSuccess) { /* 清掉过期信号 */ }
    }

    /**
     * 主动清理：关 TUN fd + 停 VpnService + 停掉所有 native 实例 + 复位 [EasyTierManager] 标志。
     * 用在超时 / 被取代 / 断线恢复之前 —— 不能让 Native 半死实例留着，也不能让
     * `_isRunning` 停在 true（否则下一次 start() 会假装成功）。串行执行，幂等。
     */
    @Synchronized
    private fun hardCleanup() {
        selfCleanupInProgress = true
        try {
            try {
                core.stop()
            } catch (t: Throwable) {
                AppLogger.w(TAG, "hardCleanup core.stop failed: ${t.message}")
            }
            try {
                EasyTierVpnService.self?.onRevoke()
            } catch (t: Throwable) {
                AppLogger.w(TAG, "hardCleanup onRevoke failed: ${t.message}")
            }
            try {
                EasyTierJNI.stopAllInstances()
            } catch (t: Throwable) {
                AppLogger.w(TAG, "hardCleanup stopAllInstances failed: ${t.message}")
            }
            try {
                core.markStoppedAfterHardCleanup()
            } catch (t: Throwable) {
                AppLogger.w(TAG, "hardCleanup reset flags failed: ${t.message}")
            }
        } finally {
            selfCleanupInProgress = false
        }
    }

    /** 当前活动网络类型（wifi / cellular / ethernet / vpn / other / none）。 */
    private fun networkType(): String {
        val snap = networkMonitor.snapshot()
        if (snap.transport == Transport.NONE) return NET_NONE
        return snap.transport.label
    }

    /** 错误串里是否带 socket / connect 类关键词（SOCKET_FAIL 归类用）。 */
    private fun looksLikeSocketFailure(error: String?): Boolean {
        if (error.isNullOrEmpty()) return false
        return SOCKET_FAIL_HINTS.any { error.contains(it, ignoreCase = true) }
    }

    /**
     * PROXY_MISCONFIG 提示：**只在用户 TOML 里配了 `socks5_proxy` 时**记录，
     * 而且必须如实说明 —— EasyTier 核心走 native socket 直连，不读系统 / Android 代理，
     * 这条提示只反映配置本身，不代表代理真的被使用过。
     */
    private fun logProxyHint(event: String) {
        val req = lastRequest ?: return
        if (!req.networkConfig.contains("socks5_proxy")) return
        NetworkDiagnostics.log(
            event, DiagCategory.PROXY_MISCONFIG,
            mapOf(
                "generation" to generation.get(),
                "note" to ("EasyTier 核心走 native socket 直连，不读系统/Android 代理设置；" +
                    "此提示只表示 TOML 里配了 socks5_proxy，不代表代理被使用")
            )
        )
    }
}

/** 启动被别的 VPN 占着时抛出的异常（恢复流程据此不进退避循环）。 */
class VpnConflictException : Exception("another VPN is active — VPN permission unavailable")

/** 启动超时异常 —— 携带超时时长，方便 UI 文案与日志对齐。 */
class StartTimeoutException(val afterMs: Long) :
    Exception("start timed out after ${afterMs}ms")

/** SOCKET_FAIL 关键词表。 */
private val SOCKET_FAIL_HINTS = listOf(
    "socket", "connect", "connection refused", "connection reset",
    "network is unreachable", "no route to host", "timed out", "timedout", "eof"
)
