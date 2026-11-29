package com.easytier.jni

import android.content.Context
import android.content.Intent
import com.easytier.AppLogger
import com.easytier.vpn.EasyTierVpnService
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
    private var currentInstanceName: String = ""
    private var currentNoTunMode: Boolean = false
    /** Custom DNS to push into the TUN interface (null = keep system DNS) */
    private var currentDnsServer: String? = null

    @Volatile
    private var _isRunning = false
    val isRunningInternal: Boolean get() = _isRunning

    private var currentIpv4: String? = null
        private set
    private var currentProxyCidrs: List<String> = emptyList()
        private set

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
     * @return JNI 结果码，0 = 成功；-1 = 抛异常；其它为 native 错误码
     */
    fun start(instanceName: String, networkConfig: String, noTunMode: Boolean = false, dnsServer: String? = null): Int {
        if (_isRunning) {
            AppLogger.w(TAG, "EasyTier is already running")
            return 0
        }

        currentInstanceName = instanceName
        currentNoTunMode = noTunMode
        currentDnsServer = dnsServer?.trim()?.takeIf { it.isNotEmpty() }
        if (currentDnsServer != null) {
            AppLogger.i(TAG, "Custom DNS will be pushed to TUN: $currentDnsServer")
        }

        return try {
            val result = EasyTierJNI.runNetworkInstance(networkConfig)
            if (result == 0) {
                _isRunning = true
                AppLogger.i(TAG, "EasyTier instance started: $instanceName")
                onStatusUpdate?.invoke("Starting...")
            } else {
                val error = EasyTierJNI.getLastError()
                AppLogger.e(TAG, "runNetworkInstance failed: result=$result error=$error")
                onStatusUpdate?.invoke("Start failed: $error")
            }
            result
        } catch (e: Exception) {
            AppLogger.e(TAG, "Exception in start", e)
            onStatusUpdate?.invoke("Error: ${e.message}")
            -1
        }
    }

    /**
     * 停止 EasyTier 实例（**同步 JNI，必须在 IO 线程调用**）
     * 这是停止 VPN 的唯一途径 — Activity 销毁不会调用此方法
     */
    fun stop() {
        if (!_isRunning) {
            AppLogger.w(TAG, "EasyTier is not running")
            return
        }

        _isRunning = false

        try {
            // 1. 关闭 TUN fd 先于 stopService（v66 官方顺序）
            try { EasyTierVpnService.self?.onRevoke() } catch (_: Exception) { }

            // 2. 停止 VpnService
            stopVpnService()

            // 3. 停止 Rust 实例
            EasyTierJNI.stopAllInstances()
            AppLogger.i(TAG, "EasyTier instance stopped: $currentInstanceName")

            // 4. 重置状态
            currentIpv4 = null
            currentProxyCidrs = emptyList()
        } catch (e: Exception) {
            AppLogger.e(TAG, "Exception in stop", e)
        }

        onStopped?.invoke()
    }

    // ── VpnService 生命周期 ──

    /** 重启 VpnService（IP/CIDR 变化时） */
    fun restartVpnService(ipv4: String, proxyCidrs: List<String>) {
        try {
            if (currentNoTunMode) {
                AppLogger.i(TAG, "No-TUN mode, skipping VpnService restart")
                return
            }
            stopVpnService()
            startVpnService(ipv4, proxyCidrs)
        } catch (e: Exception) {
            AppLogger.e(TAG, "Exception in restartVpnService", e)
        }
    }

    /** 启动 VpnService — 使用 applicationContext */
    @Synchronized
    fun startVpnService(ipv4: String, proxyCidrs: List<String>) {
        try {
            val intent = Intent(appContext, EasyTierVpnService::class.java)
            intent.putExtra("ipv4_address", ipv4)
            intent.putStringArrayListExtra("proxy_cidrs", ArrayList(proxyCidrs))
            intent.putExtra("instance_name", currentInstanceName)
            currentDnsServer?.let { intent.putExtra("dns_server", it) }
            appContext.startService(intent)
            AppLogger.i(TAG, "VpnService started - IPv4: $ipv4, CIDRs: $proxyCidrs, DNS: $currentDnsServer")
        } catch (e: Exception) {
            AppLogger.e(TAG, "Exception in startVpnService", e)
        }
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

            AppLogger.d(TAG, "Network info: $node")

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
    fun notifyExternalRevoke() {
        if (_isRunning) {
            AppLogger.w(TAG, "External VPN revoke detected — another app took over")
            _isRunning = false

            // Clean up the Rust instance and VPN service completely
            // so the next start() is a fresh, clean launch
            try { EasyTierVpnService.self?.onRevoke() } catch (_: Exception) { }
            stopVpnService()
            EasyTierJNI.stopAllInstances()

            currentIpv4 = null
            currentProxyCidrs = emptyList()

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
