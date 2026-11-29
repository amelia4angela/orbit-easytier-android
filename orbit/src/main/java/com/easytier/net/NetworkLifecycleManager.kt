package com.easytier.net

import android.content.Context
import android.os.SystemClock
import com.easytier.AppLogger
import com.easytier.jni.EasyTierJNI
import com.easytier.jni.EasyTierManager
import com.easytier.jni.NetworkProbe
import com.easytier.vpn.EasyTierVpnService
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
         * 断线判定阈值：**连续 3 次**（3 × 2s = 6s）读不到 VIP / running=false → 判定失效。
         * 单次抖动（例如核心正在重握）不至于被误判。
         */
        const val HEALTH_FAIL_STREAK = 3

        /** 核心已启动但迟迟没分到 VIP 的上限（DHCP / 握手需要时间，给足 30s）。 */
        const val CONNECT_TIMEOUT_MS = 30_000L

        /** 已连上但 peer 数为 0 持续超过这个时间 → NODE_UNREACHABLE。 */
        const val NODE_UNREACHABLE_MS = 20_000L

        /** 连续多少次读不到信息后记一条 NATIVE_HANG（30 × 2s ≈ 1min 无人响应）。 */
        private const val HANG_AFTER_FAILS = 30

        /** 「等网络」最多等多少轮（150 × 2s ≈ 5min），之后退出恢复协程，由网络事件重新拉起。 */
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

    private val _state = MutableStateFlow<NetState>(NetState.Idle)
    /** 对外状态流：UI 只订阅它。 */
    val state: StateFlow<NetState> = _state.asStateFlow()

    // ── 第二批新增的组件 ──

    /** 网络监听：API 21+ 的 registerNetworkCallback，500ms 去抖。 */
    private val networkMonitor = NetworkMonitor(appContext)

    /** VPN 授权 / 占用真检测（对外只给 VpnAuthState）。 */
    private val vpnEnv = VpnEnvMonitor(appContext, networkMonitor)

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
     * QS Tile 静默启动：VIP 就绪且已授权时，由管理器自己拉 VpnService（不依赖 Activity）。
     * 普通启动恒为 false（授权框仍由 MainActivity 弹）。
     */
    @Volatile
    private var autoStartTun = false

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

    init {
        networkMonitor.start()
        // 网络事件 → 决策链路（只消费去抖后的 Settled，避免一次切网打好几轮决策）
        scope.launch {
            networkMonitor.changes.collect { change ->
                if (change is NetworkChange.Settled) onNetworkSettled(change.snapshot)
            }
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
    ): Result<Unit> = startInternal(instanceName, networkConfig, noTunMode, dnsServer, autoTun = false)

    /**
     * QS Tile 的静默启动：与 [start] 唯一的区别是 VIP 就绪且 VPN 已授权时，
     * 由管理器**自己**把 VpnService 拉起来（TileService 没有 Activity 可弹授权框）。
     */
    suspend fun silentStart(
        instanceName: String,
        networkConfig: String,
        noTunMode: Boolean = false,
        dnsServer: String? = null
    ): Result<Unit> = startInternal(instanceName, networkConfig, noTunMode, dnsServer, autoTun = true)

    private suspend fun startInternal(
        instanceName: String,
        networkConfig: String,
        noTunMode: Boolean,
        dnsServer: String?,
        autoTun: Boolean
    ): Result<Unit> {
        // 用户手动启动优先于任何自动恢复：推进代数 → 旧恢复任务的续体全部作废
        val myGen = generation.incrementAndGet()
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
        autoStartTun = autoTun
        policy.reset()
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
            val rc = runCatching { core.start(req.instanceName, req.networkConfig, req.noTunMode, req.dnsServer) }
            if (!isCurrent(gen)) {
                // 已被 stop() / 新 start() / 超时取代：核心若真起来了必须清掉，不能留半死实例
                NetworkDiagnostics.log(
                    "start:superseded-cleanup", DiagCategory.STALE_CONNECTION,
                    mapOf("generation" to gen, "rc" to rc.getOrNull())
                )
                hardCleanup()
            }
            rc
        }
        val started: Result<Int>? = withTimeoutOrNull(START_TIMEOUT_MS) { startDeferred.await() }

        if (started == null) {
            // 超时：先推进代数让迟到的 native 返回失效，再置状态 + 主动清理
            val expiredGen = generation.incrementAndGet()
            NetworkDiagnostics.log(
                "start:timeout", DiagCategory.NATIVE_HANG,
                mapOf(
                    "generation" to gen,
                    "afterMs" to START_TIMEOUT_MS,
                    "elapsedMs" to (SystemClock.elapsedRealtime() - t0),
                    "network" to netType
                )
            )
            // 清理放独立协程：不占着 gate，也不再依赖调用方是否还活着
            scope.launch { hardCleanup() }
            if (expiredGen != gen + 1) {
                // 期间已有新的 start/stop 接手 —— 不覆盖它的状态，也不报「超时」给 UI
                return@withLock superseded()
            }
            _state.value = NetState.StartTimeout(START_TIMEOUT_MS)
            return@withLock Result.failure(StartTimeoutException(START_TIMEOUT_MS))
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
        val myGen = generation.incrementAndGet()
        monitorJob?.cancel()
        monitorJob = null
        // 停止优先级最高：任何恢复任务立即作废
        recoveryJob?.cancel()
        recoveryJob = null
        policy.reset()
        drainUrgent()
        val t0 = SystemClock.elapsedRealtime()
        val job = scope.async(Dispatchers.IO) { runStop(myGen, t0) }
        withContext(NonCancellable) { runCatching { job.await() } }
    }

    private suspend fun runStop(gen: Long, t0: Long) = gate.withLock {
        if (!isCurrent(gen)) {
            // 排队期间又有更新的 start/stop 进来了 —— 以最新的为准
            NetworkDiagnostics.trace("stop:superseded", mapOf("generation" to gen))
            return@withLock
        }
        emit(gen, NetState.Stopping)
        val stopDeferred = scope.async(Dispatchers.IO) { runCatching { core.stop() } }
        val done = withTimeoutOrNull(STOP_TIMEOUT_MS) { stopDeferred.await() }
        if (done == null) {
            NetworkDiagnostics.log(
                "stop:timeout", DiagCategory.NATIVE_HANG,
                mapOf("generation" to gen, "afterMs" to STOP_TIMEOUT_MS)
            )
            scope.launch { hardCleanup() }
        }
        if (isCurrent(gen)) _state.value = NetState.Stopped
        NetworkDiagnostics.trace(
            "stop:done",
            mapOf(
                "generation" to gen,
                "elapsedMs" to (SystemClock.elapsedRealtime() - t0),
                "timedOut" to (done == null)
            )
        )
    }

    // ── 外部事件 ──

    /**
     * 我们自己触发的 `onRevoke()`（hardCleanup 里关 TUN fd 的那一步）是**清理动作**，
     * 不是「被别的 VPN 顶掉」。用这个标志把 [onVpnRevoked] 里的误判挡掉：
     * 清理发生在恢复流程中间时，若把它当成 VPN 冲突，会把刚重建起来的隧道再杀掉一次。
     */
    @Volatile
    private var selfCleanupInProgress = false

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
            current is NetState.Connecting ||
            current is NetState.StartingCore
        if (!tunnelActive) {
            AppLogger.d(TAG, "onVpnRevoked ignored in state ${current.toUiLabel(true)}")
            return
        }
        scope.launch {
            val myGen = generation.incrementAndGet()
            monitorJob?.cancel()
            monitorJob = null
            recoveryJob?.cancel()
            recoveryJob = null
            NetworkDiagnostics.log(
                "vpn:takeover", DiagCategory.VPN_TAKEOVER,
                mapOf("generation" to myGen, "prev" to current.toUiLabel(false))
            )
            if (isCurrent(myGen)) _state.value = NetState.VpnConflict
        }
    }

    /**
     * 用户在系统弹窗里刚刚授权了 VPN —— 由 MainActivity 的授权回调调用。
     *
     * 只有「因为缺授权停住」的状态才重新进恢复流程；其它状态一律不动，
     * 避免和用户刚点的启动/停止抢方向盘（权限对话框回来时最常见的就是这两种）。
     */
    fun onVpnPermissionGranted() {
        val cur = _state.value
        if (cur !is NetState.WaitingVpnPermission) {
            AppLogger.d(TAG, "onVpnPermissionGranted ignored in state ${cur.toUiLabel(true)}")
            return
        }
        NetworkDiagnostics.trace("vpn:permission-granted", mapOf("state" to cur.toUiLabel(false)))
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
            cur is NetState.StartingCore || cur is NetState.Reconnecting || cur is NetState.WaitingNetwork

        if (!tunnelActive) {
            // 被冲突 / 等授权停住时，只有 VPN 环境变化才重新评估（不自动重试）
            if (cur is NetState.VpnConflict || cur is NetState.WaitingVpnPermission) reevaluateVpnEnv()
            return
        }

        if (snap.hasInternet) {
            outageLogged = false
            if (cur is NetState.Reconnecting || cur is NetState.WaitingNetwork) {
                // 网络恢复：允许立即触发一次恢复尝试（不等退避）
                urgentRetry.trySend(Unit)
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
                        _state.value = NetState.VpnConflict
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
                        _state.value = NetState.Stopped
                    }
                }
            }
        }
    }

    // ── 监控循环（健康判定） ──

    private fun startMonitor(gen: Long): Job = scope.launch(Dispatchers.IO) {
        var lastVip: String? = null
        var failStreak = 0
        var hangLogged = false
        var connectingSince = SystemClock.elapsedRealtime()
        var noPeerSince = 0L
        var nodeUnreachableLogged = false

        while (isActive) {
            if (!isCurrent(gen)) return@launch
            // 同步 JNI + JSON 解析：全在 IO 线程，主线程一个字节都不碰
            val probe: NetworkProbe? = runCatching { core.probeNetworkStatusBlocking() }.getOrNull()
            if (!isCurrent(gen)) return@launch
            val now = SystemClock.elapsedRealtime()

            if (probe != null && probe.ipv4 != null) {
                val vip = probe.ipv4
                failStreak = 0
                hangLogged = false
                if (vip != lastVip) {
                    lastVip = vip
                    // 只有真读到 VIP 才置 Connected —— 不允许「点了按钮就算连上」
                    emit(gen, NetState.Connected(vip, now))
                    NetworkDiagnostics.trace(
                        "monitor:connected",
                        mapOf(
                            "generation" to gen,
                            "ipv4" to vip,
                            "cidrs" to probe.cidrs.size,
                            "peers" to probe.peerCount
                        )
                    )
                    runCatching { onVipReady?.invoke(vip, probe.cidrs) }
                        .onFailure { AppLogger.e(TAG, "onVipReady callback failed", it) }
                    if (autoStartTun) startTunIfAuthorized(gen, vip, probe.cidrs)
                } else if (_state.value !is NetState.Connected) {
                    // 状态被降级过（例如等待网络），但这里又真读到 VIP → 恢复 Connected
                    emit(gen, NetState.Connected(vip, now))
                }
                // NODE_UNREACHABLE：连上了（有 VIP）但长时间一个 peer 都没有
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
                                "network" to networkMonitor.snapshot().label()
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
            delay(MONITOR_INTERVAL_MS)
        }
    }

    /** 静默启动（QS Tile）路径：VIP 就绪 + 已授权 → 自己把 VpnService 拉起来。 */
    private fun startTunIfAuthorized(gen: Long, ipv4: String, cidrs: List<String>) {
        if (gen != generation.get()) return
        when (vpnEnv.authorizationState()) {
            VpnAuthState.AUTHORIZED -> {
                runCatching { core.restartVpnService(ipv4, cidrs) }
                    .onSuccess {
                        NetworkDiagnostics.trace(
                            "vip:auto-tun",
                            mapOf("generation" to gen, "ipv4" to ipv4, "cidrs" to cidrs.size)
                        )
                    }
                    .onFailure { AppLogger.w(TAG, "auto-tun (silent start) failed: ${it.message}") }
            }
            else -> NetworkDiagnostics.trace(
                "vip:auto-tun-skipped",
                mapOf("generation" to gen, "reason" to "vpn-not-authorized")
            )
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
                _state.value = if (hasNet) NetState.Reconnecting(1, firstDelay)
                else NetState.WaitingNetwork("network-lost")
            }
            urgentRetry.trySend(Unit)
            return
        }

        // 取消过期任务：新恢复任务推进代数，旧监控/旧尝试的续体全部作废
        val myGen = generation.incrementAndGet()
        monitorJob?.cancel()
        monitorJob = null
        val enterDetail = detail + mapOf("reason" to reason, "generation" to myGen, "network" to hasNet)
        if (category != null) {
            NetworkDiagnostics.log("recovery:enter", category, enterDetail)
        } else {
            NetworkDiagnostics.trace("recovery:enter", enterDetail)
        }
        // 1) 状态降级
        _state.value = if (hasNet) NetState.Reconnecting(1, firstDelay)
        else NetState.WaitingNetwork("network-lost")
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
            if (policy.exceeded(attempt)) {
                // 5) 达上限：转 CoreFailed，停止自动重试（手动启动入口仍可用）
                NetworkDiagnostics.log(
                    "recovery:exhausted", DiagCategory.STALE_CONNECTION,
                    mapOf("generation" to gen, "attempts" to (attempt - 1))
                )
                emit(gen, NetState.CoreFailed("reconnect attempts exhausted (${attempt - 1})"))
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
                netWaitRounds++
                emit(gen, NetState.WaitingNetwork("network-lost"))
                NetworkDiagnostics.log(
                    "recovery:wait-network", DiagCategory.NETWORK_UNAVAILABLE,
                    mapOf("generation" to gen, "round" to netWaitRounds)
                )
                if (netWaitRounds > MAX_NETWORK_WAIT_ROUNDS) {
                    // 等太久：退出协程，状态留在 WaitingNetwork；网络回来时由 Settled 重新拉起
                    NetworkDiagnostics.log(
                        "recovery:wait-network-giveup", DiagCategory.NETWORK_UNAVAILABLE,
                        mapOf("generation" to gen, "rounds" to netWaitRounds)
                    )
                    return
                }
                withTimeoutOrNull(policy.maxDelay) { urgentRetry.receive() }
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
    private fun emit(gen: Long, s: NetState) {
        if (gen != generation.get()) return
        _state.value = s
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
