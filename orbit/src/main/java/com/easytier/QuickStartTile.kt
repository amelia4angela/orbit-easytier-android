package com.easytier

import android.app.PendingIntent
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.annotation.RequiresApi
import com.easytier.jni.EasyTierManager
import com.easytier.net.NetworkLifecycleManager
import com.easytier.ui.T
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

@RequiresApi(Build.VERSION_CODES.N)
class QuickStartTile : TileService() {
    companion object {
        private const val PREFS_LANG = "easytier_lang"
        private const val TAG = "QuickStartTile"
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
        subscription = listeningScope.launch {
            combine(lcm.state, lcm.backgroundRestricted) { _, _ -> Unit }.collect { refreshTile() }
        }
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
        TileCommands.click(applicationContext, ::handOffToActivity)
    }

    private fun handOffToActivity(action: TileCommands.Handoff?) {
        val launch = Intent(this, MainActivity::class.java).apply {
            if (action != null) putExtra(MainActivity.EXTRA_TILE_ACTION, action.id)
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
            action?.let { TileCommands.consume(it.id) }
            AppLogger.w(TAG, "startActivityAndCollapse failed: ${t.message}")
            Toast.makeText(applicationContext, T("请手动打开 Orbit", "Please open Orbit manually", langZh),
                Toast.LENGTH_LONG).show()
        }
    }

    /** Sync label / state / icon with the real tunnel state. */
    private fun refreshTile() {
        if (!listening) return
        val tile = qsTile ?: return
        val ui = lcm.state.value.tilePresentation(langZh, lcm.backgroundRestricted.value)
        tile.state = if (ui.connected) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Orbit"
        tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_orbit)
        tile.contentDescription = ui.description
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = ui.status
        tile.updateTile()
    }
}
