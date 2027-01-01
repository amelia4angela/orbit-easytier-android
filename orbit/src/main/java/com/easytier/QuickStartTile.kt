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

import android.content.SharedPreferences
import kotlinx.coroutines.Job

@RequiresApi(Build.VERSION_CODES.N)
class QuickStartTile : TileService() {
    companion object {
        private const val PREFS_STATE = "easytier_state"
        private const val PREFS_LANG = "easytier_lang"
        private const val TAG = "QuickStartTile"
        private const val TILE_STOP_TIMEOUT_MS = 12_000L
        private const val TILE_START_TIMEOUT_MS = 30_000L
    }

    private val listeningScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var subscription: Job? = null
    private var listening = false
    private val language = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "lang_zh" && listening) refreshTile()
    }

    private val langZh: Boolean
        get() = getSharedPreferences(PREFS_LANG, MODE_PRIVATE).getBoolean("lang_zh", true)

    private val lcm: NetworkLifecycleManager
        get() = NetworkLifecycleManager.getInstance(this)

    override fun onStartListening() {
        super.onStartListening()
        if (listening) return
        listening = true
        EasyTierManager.init(applicationContext)
        getSharedPreferences(PREFS_LANG, MODE_PRIVATE).registerOnSharedPreferenceChangeListener(language)
        subscription = listeningScope.launch { lcm.state.collect { refreshTile() } }
    }

    private fun unsubscribe() {
        listening = false
        subscription?.cancel()
        subscription = null
        getSharedPreferences(PREFS_LANG, MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(language)
    }

    override fun onStopListening() {
        unsubscribe()
        super.onStopListening()
    }

    override fun onDestroy() {
        unsubscribe()
        listeningScope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        EasyTierManager.init(this)
        listeningScope.launch {
            val active = lcm.isTunnelActive || EasyTierManager.isRunning
            if (active) {
                AppLogger.i(TAG, "Tile tap → stop (via NetworkLifecycleManager)")
                withTimeoutOrNull(TILE_STOP_TIMEOUT_MS) { lcm.stop() }
                setRunningPref(false)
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
            val fixed = ConfigRepository.prepare(this, name) ?: return null
            if (fixed.networkName.isBlank() || fixed.secret.isBlank() ||
                fixed.server.isBlank() || fixed.port.isBlank()
            ) return null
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
        if (!listening) return
        val tile = qsTile ?: return
        val ui = lcm.state.value.tilePresentation(langZh)
        tile.state = if (ui.connected) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Orbit"
        tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_orbit)
        tile.contentDescription = ui.description
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = ui.status
        tile.updateTile()
    }
}
