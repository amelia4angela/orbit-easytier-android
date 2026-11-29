package com.easytier.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import com.easytier.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

/** 当前默认网络的传输类型（只做展示 / 决策，不参与路由）。 */
enum class Transport {
    WIFI, CELLULAR, ETHERNET, VPN, OTHER, NONE;

    val label: String get() = name.lowercase()
}

/**
 * 一次网络环境快照 —— **纯数据**，可以在任何线程读。
 *
 * @param transport 主传输类型（有 VPN 时为 [Transport.VPN]）
 * @param isVpn 当前是否存在 VPN 网络（可能是别人的 VPN，见 [VpnEnvMonitor]）
 * @param hasInternet 默认网络是否声明了 `NET_CAPABILITY_INTERNET`
 * @param networkHandle 默认网络的 handle（`Network.getNetworkHandle()`，API 23+）
 */
data class NetworkSnapshot(
    val transport: Transport,
    val isVpn: Boolean,
    val hasInternet: Boolean,
    val networkHandle: Long?
) {
    companion object {
        val NONE = NetworkSnapshot(Transport.NONE, false, false, null)
    }
}

/**
 * 网络事件。**原始事件**（Available/Lost/CapabilitiesChanged/LinkPropsChanged）由
 * [ConnectivityManager.NetworkCallback] 直接发出；[Settled] 是去抖 500ms 之后才发的
 * 「网络环境已稳定」信号 —— 决策链路（[NetworkLifecycleManager]）只订阅 [Settled]。
 */
sealed interface NetworkChange {
    data class Available(val networkHandle: Long) : NetworkChange
    data class Lost(val networkHandle: Long) : NetworkChange
    data class CapabilitiesChanged(
        val networkHandle: Long,
        val hasInternet: Boolean,
        val isVpn: Boolean
    ) : NetworkChange

    data class LinkPropsChanged(
        val networkHandle: Long,
        val dnsServers: List<String>,
        val mtu: Int
    ) : NetworkChange

    /** 去抖窗口结束后的稳定快照。 */
    data class Settled(val snapshot: NetworkSnapshot) : NetworkChange
}

/**
 * 网络监听器 —— 把 `ConnectivityManager` 回调翻译成一条「网络变了」的信号流。
 *
 * 三条硬约束（改之前先读）：
 * 1. **只在 API 21+ 的 `registerNetworkCallback(NetworkRequest, cb)` 上实现**。
 *    `registerDefaultNetworkCallback` 是 API 24，本工程 minSdk 23，禁止使用。
 * 2. **回调里只做三件事**：更新内部快照引用、往 Channel/SharedFlow 丢信号、打一行日志。
 *    绝不做 DNS / Socket / 启动核心 / `getNetworkCapabilities()` 这类 IPC。
 * 3. **`onLost()` 里不查那张已丢失网络**（此时它的属性是空的或会抛异常），
 *    真正的快照重算放到去抖协程里做（那时系统已经选出新的默认网络）。
 *
 * 去抖：切网时系统会连发 onAvailable / onCapabilitiesChanged / onLinkPropertiesChanged，
 * 这里用 500ms 的重置窗口把它们合并成一次 [NetworkChange.Settled]。
 */
class NetworkMonitor(context: Context) {

    companion object {
        private const val TAG = "NetworkMonitor"

        /** 去抖窗口：一串连发事件合并成一次决策信号。 */
        const val DEBOUNCE_MS = 500L

        /** 窗口最多重置这么多次（2s），避免事件持续不断时永远不发 Settled。 */
        private const val MAX_DEBOUNCE_WINDOWS = 4
    }

    private val appContext: Context = context.applicationContext
    private val cm: ConnectivityManager? = runCatching {
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    }.getOrNull()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** 原始事件 + Settled 共用一个流；订阅方过滤自己关心的类型。 */
    private val _changes = MutableSharedFlow<NetworkChange>(
        replay = 0,
        extraBufferCapacity = 32,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val changes: SharedFlow<NetworkChange> = _changes.asSharedFlow()

    private val lastSnapshot = AtomicReference<NetworkSnapshot?>(null)

    /** 当前默认网络的 capabilities 缓存（VpnEnvMonitor 读 VpnTransportInfo 用）。 */
    @Volatile
    private var currentCaps: NetworkCapabilities? = null

    /** 是否存在 VPN 网络（可能是别人的）。onLost 里只清引用，不查属性。 */
    private val vpnNetworkRef = AtomicReference<Network?>(null)

    /** 去抖触发信号（CONFLATED：密集事件只保留一个待处理信号）。 */
    private val signals = Channel<Unit>(Channel.CONFLATED)

    private var worker: Job? = null

    @Volatile
    private var registered = false

    // ── 回调：body 里只有「存引用 + 发信号 + 日志」，没有阻塞调用 ──

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            emitRaw(NetworkChange.Available(network.networkHandle))
        }

        override fun onLost(network: Network) {
            // 注意：不在这里读 network 的属性 —— 已丢失网络的 caps/linkProperties 可能为空。
            emitRaw(NetworkChange.Lost(network.networkHandle))
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            // 全部是从入参对象读字段，没有 IPC。
            emitRaw(
                NetworkChange.CapabilitiesChanged(
                    networkHandle = network.networkHandle,
                    hasInternet = networkCapabilities
                        .hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
                    isVpn = networkCapabilities
                        .hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                )
            )
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            val dns = linkProperties.dnsServers.mapNotNull { it.hostAddress }
            // LinkProperties.getMtu() 是 API 29；低了就不带 MTU（纯诊断字段）
            val mtu = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) linkProperties.mtu else 0
            emitRaw(NetworkChange.LinkPropsChanged(network.networkHandle, dns, mtu))
        }
    }

    /**
     * 单独盯 VPN 网络的回调：`activeNetwork` 在「只路由部分网段的 VPN」下仍可能报物理网，
     * 所以 VPN 是否存在必须靠 `TRANSPORT_VPN` 的请求单独跟踪。
     */
    private val vpnCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            vpnNetworkRef.set(network)
            emitRaw(NetworkChange.Available(network.networkHandle))
        }

        override fun onLost(network: Network) {
            vpnNetworkRef.compareAndSet(network, null)
            emitRaw(NetworkChange.Lost(network.networkHandle))
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            emitRaw(
                NetworkChange.CapabilitiesChanged(
                    networkHandle = network.networkHandle,
                    hasInternet = networkCapabilities
                        .hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
                    isVpn = true
                )
            )
        }
    }

    /** 当前网络快照（首次调用时会现场探测一次）。 */
    fun snapshot(): NetworkSnapshot =
        lastSnapshot.get() ?: computeSnapshot().also { lastSnapshot.set(it) }

    /** 当前默认网络的 capabilities（只给 net/ 内部用）。 */
    fun currentCapabilities(): NetworkCapabilities? = currentCaps

    /** VPN 网络的 capabilities（没有 VPN 时返回 null）。 */
    fun vpnCapabilities(): NetworkCapabilities? {
        val net = vpnNetworkRef.get() ?: return null
        return runCatching { cm?.getNetworkCapabilities(net) }.getOrNull()
    }

    @Synchronized
    fun start() {
        if (registered) return
        val manager = cm
        if (manager == null) {
            AppLogger.w(TAG, "ConnectivityManager unavailable — network monitoring disabled")
            return
        }
        // API 21+ 的注册方式（registerDefaultNetworkCallback 是 API 24，minSdk 23 不能用）。
        val internetRequest = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val vpnRequest = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
            .build()
        val ok = runCatching { manager.registerNetworkCallback(internetRequest, callback) }
            .onFailure { AppLogger.w(TAG, "registerNetworkCallback(internet) failed: ${it.message}") }
            .isSuccess
        val vpnOk = runCatching { manager.registerNetworkCallback(vpnRequest, vpnCallback) }
            .onFailure { AppLogger.w(TAG, "registerNetworkCallback(vpn) failed: ${it.message}") }
            .isSuccess
        registered = ok || vpnOk
        // 初值当场算一次 —— 不依赖回调先来（回调是异步的，决策链路可能立刻就要读）。
        lastSnapshot.set(computeSnapshot())
        ensureWorker()
        NetworkDiagnostics.trace(
            "monitor:start",
            mapOf("internetCallback" to ok, "vpnCallback" to vpnOk, "snapshot" to snapshot().label())
        )
    }

    @Synchronized
    fun stop() {
        val manager = cm
        if (manager != null && registered) {
            runCatching { manager.unregisterNetworkCallback(callback) }
            runCatching { manager.unregisterNetworkCallback(vpnCallback) }
        }
        registered = false
        worker?.cancel()
        worker = null
        vpnNetworkRef.set(null)
        NetworkDiagnostics.trace("monitor:stop")
    }

    // ── 内部 ──

    /** 回调线程只走这里：无锁投递 + 唤醒去抖协程。 */
    private fun emitRaw(change: NetworkChange) {
        _changes.tryEmit(change)
        signals.trySend(Unit)
    }

    private fun ensureWorker() {
        if (worker?.isActive == true) return
        val job = scope.launch {
            while (isActive) {
                // 1) 等第一个事件
                signals.receive()
                // 2) 重置式去抖：窗口内还有事件就再等一个窗口
                var windows = 0
                while (true) {
                    delay(DEBOUNCE_MS)
                    var more = false
                    while (signals.tryReceive().isSuccess) more = true
                    windows++
                    if (!more || windows >= MAX_DEBOUNCE_WINDOWS) break
                }
                // 3) 现在才做 IPC，算一份稳定快照
                val snap = computeSnapshot()
                lastSnapshot.set(snap)
                AppLogger.d(TAG, "settled: ${snap.label()}")
                _changes.emit(NetworkChange.Settled(snap))
            }
        }
        worker = job
        // 协程退出（stop() 取消 / 异常）后允许重新 start()
        job.invokeOnCompletion { if (worker === job) worker = null }
    }

    /**
     * 现场探测默认网络（**有 IPC，只能在非回调线程调用**）。
     */
    private fun computeSnapshot(): NetworkSnapshot {
        val manager = cm ?: return NetworkSnapshot.NONE
        val vpnActive = vpnNetworkRef.get() != null
        val net = runCatching { manager.activeNetwork }.getOrNull()
        if (net == null) {
            currentCaps = null
            return NetworkSnapshot(Transport.NONE, vpnActive, false, vpnNetworkRef.get()?.networkHandle)
        }
        val caps = runCatching { manager.getNetworkCapabilities(net) }.getOrNull()
        currentCaps = caps
        val transport = when {
            caps == null -> Transport.OTHER
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> Transport.VPN
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Transport.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Transport.CELLULAR
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Transport.ETHERNET
            else -> Transport.OTHER
        }
        val hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        return NetworkSnapshot(
            transport = transport,
            isVpn = transport == Transport.VPN || vpnActive,
            hasInternet = hasInternet,
            networkHandle = net.networkHandle
        )
    }
}

/** 日志用的紧凑描述。 */
internal fun NetworkSnapshot.label(): String =
    "transport=${transport.label} vpn=$isVpn internet=$hasInternet handle=$networkHandle"
