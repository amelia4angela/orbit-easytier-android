package com.easytier

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.easytier.jni.EasyTierManager
import com.easytier.net.NetworkLifecycleManager
import com.easytier.net.VpnAuthState
import com.easytier.vpn.EasyTierVpnService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Quick Settings tile — one tap starts or stops the tunnel from the shade.
 *
 * 线程约定（第二批修正）：
 * - **停止不再直接调 `EasyTierManager.stop()`**。那条路径是同步 JNI，会把 TileService
 *   的 binder 线程卡住；现在统一经 [NetworkLifecycleManager]（内部串行 + 超时 + 代数防覆盖）。
 * - **启动同样走管理器**：[NetworkLifecycleManager.silentStart] 会在 VIP 就绪且 VPN 已授权时
 *   自己拉起 VpnService（TileService 没有 Activity，弹不了授权框）。
 * - TileService 的回调生命周期很短，因此所有实际工作都丢进 [scope] 协程并套 [withTimeoutOrNull]，
 *   **绝不在回调里同步等待 native / 文件 IO / 授权探测**。
 *
 * Start fallback: 没有可用配置、或需要一次性 VPN 授权时，仍然交给 [MainActivity]
 * （[MainActivity.EXTRA_QUICK_TOGGLE] → 复用正常启动链路）。
 */
// Quick Settings tiles only exist on Android 7.0+ (API 24); minSdk 23 devices
// never instantiate this service (the tile feature is absent), so gate it for lint.
@RequiresApi(Build.VERSION_CODES.N)
class QuickStartTile : TileService() {

    companion object {
        private const val PREFS_STATE = "easytier_state"
        private const val PREFS_LANG = "easytier_lang"
        private const val TAG = "QuickStartTile"

        /**
         * 主动请求系统重新回调 [onStartListening] → [refreshTile] 立即同步磁贴 UI。
         *
         * **这是必须的**：TileService 只在「通知栏被下拉」时自己刷新（`onStartListening`）。
         * App 内点连接成功后如果不主动请求，磁贴会一直保持上次看到的旧状态 ——
         * 表现就是「App 已经连上了，快捷开关还是灰的」，必须再下拉一次通知栏才亮。
         *
         * 由 [com.easytier.net.NetworkLifecycleManager.emit] 在每次隧道状态变更后调用。
         * API 24 以下没有快捷磁贴（minSdk 23），直接返回。
         */
        fun requestRefresh(context: android.content.Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
            runCatching {
                TileService.requestListeningState(
                    context,
                    android.content.ComponentName(context, QuickStartTile::class.java)
                )
            }
        }

        /** 停止路径的外层保险（内部 stop 自己还有 8s 预算）。 */
        private const val TILE_STOP_TIMEOUT_MS = 12_000L
        /** 启动路径的外层保险（内部 start 有 20s 启动超时）。 */
        private const val TILE_START_TIMEOUT_MS = 30_000L
    }

    /** TileService 生命周期内有效；所有耗时操作都在这里跑，onDestroy 统一取消。 */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val langZh: Boolean
        get() = getSharedPreferences(PREFS_LANG, MODE_PRIVATE).getBoolean("lang_zh", true)

    private val lcm: NetworkLifecycleManager
        get() = NetworkLifecycleManager.getInstance(this)

    override fun onTileAdded() {
        super.onTileAdded()
        refreshTile()
    }

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        EasyTierManager.init(this)
        scope.launch {
            val active = lcm.isTunnelActive || EasyTierManager.isRunning
            if (active) {
                AppLogger.i(TAG, "Tile tap → stop (via NetworkLifecycleManager)")
                withTimeoutOrNull(TILE_STOP_TIMEOUT_MS) { lcm.stop() }
                setRunningPref(false)
                refreshTile()
                return@launch
            }
            val cfg = withContext(Dispatchers.IO) { loadSavedConfig() }
            if (cfg == null) {
                AppLogger.i(TAG, "Tile tap → no usable config, handing off to MainActivity")
                handOffToActivity()
                return@launch
            }
            // 需要一次性 VPN 授权时不能静默启动（没有 Activity 可弹框）→ 交给界面
            if (!cfg.noTun) {
                val auth = withContext(Dispatchers.IO) { lcm.authState() }
                if (auth != VpnAuthState.AUTHORIZED) {
                    AppLogger.i(TAG, "Tile tap → vpn auth state=$auth, handing off to MainActivity")
                    handOffToActivity()
                    return@launch
                }
            }
            AppLogger.i(TAG, "Tile tap → silent start")
            EasyTierVpnService.langZh = langZh
            setRunningPref(true)
            val result = withTimeoutOrNull(TILE_START_TIMEOUT_MS) {
                lcm.silentStart(cfg.name, cfg.toml, cfg.noTun, cfg.dns)
            }
            if (result?.isSuccess == false) {
                AppLogger.w(TAG, "silent start failed: ${result.exceptionOrNull()?.message}")
                setRunningPref(false)
            }
            refreshTile()
        }
    }

    // ── 内部 ──

    private class SilentConfig(
        val name: String,
        val toml: String,
        val noTun: Boolean,
        val dns: String?
    )

    /** 读上次使用的配置；不可用（文件缺失 / 关键字段为空）时返回 null。 */
    private fun loadSavedConfig(): SilentConfig? {
        return try {
            val prefs = getSharedPreferences(PREFS_STATE, MODE_PRIVATE)
            val name = prefs.getString("last_config_name", "default") ?: "default"
            val safe = name.replace(Regex("[^\\w.-]"), "_")
            var json = java.io.File(filesDir, "configs/$safe.json")
            if (!json.exists()) {
                val ext = java.io.File(getExternalFilesDir(null) ?: filesDir, "configs/$safe.json")
                if (ext.exists()) json = ext else return null
            }
            val cfg = com.easytier.TomlUtils.jsonToConfigState(
                org.json.JSONObject(json.readText())
            )
            if (cfg.networkName.isBlank() || cfg.secret.isBlank() ||
                cfg.server.isBlank() || cfg.port.isBlank()
            ) return null
            // 门户启用但没有私钥：必须在这里补一个并落盘。否则 buildToml 会整段跳过
            // [vpn_portal_config]，磁贴启动的实例没有 WireGuard 门户，而 UI 完全看不出来
            // （MainActivity 的启动链路有同样的兜底，磁贴这条路以前漏了）。
            var fixed = cfg
            if (cfg.vpnPortalEnabled &&
                !com.easytier.WireGuardKey.isValid(cfg.vpnPortalPrivateKey)
            ) {
                fixed = cfg.copy(
                    vpnPortalPrivateKey = com.easytier.WireGuardKey.generatePrivateKey()
                )
                runCatching {
                    json.writeText(com.easytier.TomlUtils.configStateToJson(fixed).toString())
                }.onFailure { AppLogger.w(TAG, "portal key 落盘失败: ${it.message}") }
            }
            SilentConfig(
                name = fixed.instanceName.ifEmpty { "default" },
                toml = com.easytier.TomlUtils.buildToml(fixed),
                noTun = fixed.noTun,
                dns = fixed.dnsServer.takeIf { fixed.dnsEnabled }
            )
        } catch (e: Exception) {
            AppLogger.w(TAG, "loadSavedConfig failed: ${e.message}")
            null
        }
    }

    private fun setRunningPref(running: Boolean) {
        getSharedPreferences(PREFS_STATE, MODE_PRIVATE).edit()
            .putBoolean("is_running", running).apply()
    }

    /** 拉起 MainActivity 并让它复用正常启动链路（[MainActivity.EXTRA_QUICK_TOGGLE]）。 */
    private fun handOffToActivity() {
        val launch = Intent(this, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_QUICK_TOGGLE, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                // API 34+ requires a PendingIntent for the activity launch
                startActivityAndCollapse(
                    PendingIntent.getActivity(
                        this, 0, launch,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                )
            } else {
                // API < 34 走旧 API；34+ 已经在上面走 PendingIntent 分支，
                // 这里保留旧调用只是为了兼容 Android 6~13（minSdk 23）。
                @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
                startActivityAndCollapse(launch)
            }
        } catch (t: Throwable) {
            AppLogger.w(TAG, "startActivityAndCollapse failed: ${t.message}")
        }
    }

    /** Sync label / state / icon with the real tunnel state. */
    private fun refreshTile() {
        val tile = qsTile ?: return
        EasyTierManager.init(this)
        val running = lcm.isTunnelActive || EasyTierManager.isRunning
        val zh = langZh
        tile.state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = if (zh) "快速启动" else "Quick Start"
        tile.icon = Icon.createWithResource(this, android.R.drawable.ic_menu_manage)
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = when {
                running -> if (zh) "已连接" else "Connected"
                else -> if (zh) "已断开" else "Disconnected"
            }
        }
        tile.updateTile()
    }
}
