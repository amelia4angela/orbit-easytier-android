package com.easytier.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.SystemClock
import com.easytier.AppLogger
import com.easytier.jni.EasyTierJNI
import com.easytier.jni.EasyTierManager
import com.easytier.vpn.EasyTierVpnService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

/**
 * 网络生命周期管理器 —— 在现有 [EasyTierManager] 外面包一层，负责「串行 + 超时 + 状态 + 监控」。
 *
 * 为什么需要它（对应审计报告 B1 / B2）：
 * - **B1**：[EasyTierManager.start] 内部是同步 JNI（`runNetworkInstance`），在按钮回调里直接调用
 *   会卡死主线程。这里把整个启动流程搬到 [scope]（Dispatchers.IO），并用 [START_TIMEOUT_MS] 兜底。
 * - **B2**：原监控循环挂在主线程 Handler 上、每 3s 做一次同步 JNI。
 *   这里改成 [scope] 上的协程循环（2s），JNI 永远在 IO 线程。
 *
 * 三条硬约束（改动前请先读）：
 * 1. **串行化**：start / stop 全部过 [gate]（Mutex），不会有两个 native 启动并发。
 * 2. **代数防覆盖**：[generation] 每次 start/stop 自增，任何旧任务的续体在写状态前
 *    必须过 [isCurrent]，旧任务永远不能覆盖新状态。
 * 3. **零主线程阻塞**：本类内部**没有** Handler，所有 JNI 都在 Dispatchers.IO。
 *
 * 注意：[EasyTierManager] 的内部逻辑（JNI 调用顺序、VpnService 生命周期、错误文案）一行没改，
 * 这里只改变「谁来调、在哪个线程调、失败/超时后怎么收尾」。
 */
class NetworkLifecycleManager private constructor(app: Context) {

    companion object {
        /** 启动超时：超过这个时间 `runNetworkInstance` 没返回就判定卡死并主动清理。 */
        const val START_TIMEOUT_MS = 20_000L
        /** 停止超时：关 fd / 停服务 / stopAllInstances 的总预算。 */
        const val STOP_TIMEOUT_MS = 8_000L
        /** 监控间隔：每 2s 读一次核心网络信息（原来 3s 在主线程）。 */
        const val MONITOR_INTERVAL_MS = 2_000L

        private const val TAG = "NetLifecycle"
        private const val NET_NONE = "none"
        /** 连续多少次监控读不到信息后记一条 STALE_CONNECTION。 */
        private const val STALE_AFTER_FAILS = 4
        /** 连续多少次读不到信息后记一条 NATIVE_HANG（4 × 2s ≈ 8s 之后开始累积）。 */
        private const val HANG_AFTER_FAILS = 30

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

    /** 代数：每次 start/stop 自增；旧任务的续体凭它判断自己是否已被取代。 */
    private val generation = AtomicLong(0L)

    private val _state = MutableStateFlow<NetState>(NetState.Idle)
    /** 对外状态流：UI 只订阅它。 */
    val state: StateFlow<NetState> = _state.asStateFlow()

    private var monitorJob: Job? = null

    /**
     * VIP 就绪回调 —— 只在**第一次**读到（或 VIP 变化时）触发。
     * 运行在 IO 线程，调用方负责切主线程（VpnService.prepare 需要 Activity）。
     */
    var onVipReady: ((ipv4: String, cidrs: List<String>) -> Unit)? = null

    /** 现有核心适配器：直接调 [EasyTierManager]，不改它内部。 */
    private val core: EasyTierManager get() = EasyTierManager.getInstance()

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
    ): Result<Unit> {
        val myGen = generation.incrementAndGet()
        val req = StartRequest(
            instanceName = instanceName,
            networkConfig = networkConfig,
            noTunMode = noTunMode,
            dnsServer = dnsServer?.trim()?.takeIf { it.isNotEmpty() }
        )
        val job = scope.async { runStart(myGen, req) }
        return try {
            job.await()
        } catch (e: CancellationException) {
            // 调用方被取消：启动流程继续在 manager scope 里跑，状态以 state 流为准。
            NetworkDiagnostics.trace("start:caller-cancelled", mapOf("generation" to myGen))
            Result.failure(e)
        }
    }

    private suspend fun runStart(gen: Long, req: StartRequest): Result<Unit> = gate.withLock {
        val t0 = SystemClock.elapsedRealtime()
        if (!isCurrent(gen)) return@withLock superseded()

        // 1) 网络检测（只记录，不阻断 —— 保持原有「无网也照常启动核心」的行为）
        emit(gen, NetState.CheckingNetwork)
        val netType = networkType()
        if (netType == NET_NONE) {
            emit(gen, NetState.WaitingNetwork("no-active-network"))
            NetworkDiagnostics.log(
                "start:no-network", DiagCategory.NETWORK_UNAVAILABLE,
                mapOf("generation" to gen, "network" to netType)
            )
        }
        if (!isCurrent(gen)) return@withLock superseded()

        // 2) VPN 授权探测（只读）。真正弹授权框仍然由 MainActivity 在拿到 VIP 后发起。
        val authorized = if (req.noTunMode) true else probeVpnAuthorized()
        emit(gen, NetState.CheckingVpn(authorized))
        if (!authorized && !req.noTunMode) {
            // 核心照旧先启动，授权在 VIP 就绪后申请（原有顺序，未改动）
            emit(gen, NetState.WaitingVpnPermission)
        }
        NetworkDiagnostics.trace(
            "start:begin",
            mapOf(
                "generation" to gen,
                "instance" to req.instanceName,
                "network" to netType,
                "vpnAuthorized" to authorized,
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
            return@withLock Result.failure(e)
        }
        if (rc != 0) {
            val err = runCatching { EasyTierJNI.getLastError() }.getOrNull()
            NetworkDiagnostics.log(
                "start:core-failed", DiagCategory.CORE_START_FAIL,
                mapOf("generation" to gen, "code" to rc, "error" to err)
            )
            emit(gen, NetState.CoreFailed(err ?: "result=$rc"))
            return@withLock Result.failure(IllegalStateException(err ?: "runNetworkInstance failed: $rc"))
        }

        // 4) 核心已起：进入「等 VIP」，由监控循环决定何时 Connected
        emit(gen, NetState.Connecting)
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
        Result.success(Unit)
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
     * 由 [EasyTierVpnService.onRevoke] 在其原有逻辑之后**追加**调用。
     * 只在「本状态机认为隧道活着」时才判为被接管：用户主动 stop() 时状态已是 Stopping，
     * 不会误报 VpnConflict。
     */
    fun onVpnRevoked() {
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
            NetworkDiagnostics.log(
                "vpn:takeover", DiagCategory.VPN_TAKEOVER,
                mapOf("generation" to myGen, "prev" to current.toUiLabel(false))
            )
            if (isCurrent(myGen)) _state.value = NetState.VpnConflict
        }
    }

    // ── 监控循环（原 B2 的位置） ──

    private fun startMonitor(gen: Long): Job = scope.launch(Dispatchers.IO) {
        var lastVip: String? = null
        var failStreak = 0
        var hangLogged = false
        while (isActive) {
            if (!isCurrent(gen)) return@launch
            // 同步 JNI + JSON 解析：全在 IO 线程，主线程一个字节都不碰
            val snap = runCatching { core.readNetworkStatusBlocking() }.getOrNull()
            if (!isCurrent(gen)) return@launch
            if (snap == null) {
                failStreak++
                if (failStreak == STALE_AFTER_FAILS) {
                    NetworkDiagnostics.log(
                        "monitor:no-info", DiagCategory.STALE_CONNECTION,
                        mapOf("generation" to gen, "consecutive" to failStreak)
                    )
                }
                if (failStreak >= HANG_AFTER_FAILS && !hangLogged) {
                    hangLogged = true
                    NetworkDiagnostics.log(
                        "monitor:native-hang", DiagCategory.NATIVE_HANG,
                        mapOf("generation" to gen, "consecutive" to failStreak, "pollMs" to MONITOR_INTERVAL_MS)
                    )
                }
            } else {
                failStreak = 0
                hangLogged = false
                if (snap.ipv4 != lastVip) {
                    lastVip = snap.ipv4
                    // 只有真读到 VIP 才置 Connected —— 不允许「点了按钮就算连上」
                    emit(gen, NetState.Connected(snap.ipv4, SystemClock.elapsedRealtime()))
                    NetworkDiagnostics.trace(
                        "monitor:connected",
                        mapOf("generation" to gen, "ipv4" to snap.ipv4, "cidrs" to snap.cidrs.size)
                    )
                    try {
                        onVipReady?.invoke(snap.ipv4, snap.cidrs)
                    } catch (t: Throwable) {
                        AppLogger.e(TAG, "onVipReady callback failed", t)
                    }
                }
            }
            delay(MONITOR_INTERVAL_MS)
        }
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

    /**
     * 主动清理：关 TUN fd + 停 VpnService + 停掉所有 native 实例。
     * 用在超时 / 被取代之后 —— 不能让 Native 半死实例留着。串行执行，幂等。
     */
    @Synchronized
    private fun hardCleanup() {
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
    }

    /** 当前活动网络类型（wifi / cellular / ethernet / vpn / other / none）。 */
    private fun networkType(): String {
        return try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm == null) return "unknown"
            val net = cm.activeNetwork ?: return NET_NONE
            val cap = cm.getNetworkCapabilities(net) ?: return NET_NONE
            when {
                cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
                cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
                cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
                else -> "other"
            }
        } catch (t: Throwable) {
            AppLogger.w(TAG, "networkType probe failed: ${t.message}")
            "unknown"
        }
    }

    /**
     * 只读探测 VPN 授权：`prepare()` 返回 null = 已授权；返回 Intent = 还没授权。
     * **不会**弹任何界面（弹授权框需要 Activity，仍由 MainActivity 负责）。
     */
    private fun probeVpnAuthorized(): Boolean {
        if (EasyTierVpnService.self != null) return true
        return try {
            VpnService.prepare(appContext) == null
        } catch (t: Throwable) {
            AppLogger.w(TAG, "probeVpnAuthorized failed: ${t.message}")
            false
        }
    }
}

/** 启动超时异常 —— 携带超时时长，方便 UI 文案与日志对齐。 */
class StartTimeoutException(val afterMs: Long) :
    Exception("start timed out after ${afterMs}ms")
