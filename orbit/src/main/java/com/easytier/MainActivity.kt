package com.easytier

import android.Manifest
import android.app.AlertDialog
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.easytier.ui.setOrbitContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.easytier.ui.theme.DialogNavigationBars
import androidx.activity.viewModels
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.easytier.AppLogger
import com.easytier.jni.EasyTierJNI
import com.easytier.jni.EasyTierManager
import com.easytier.jni.ipv4IntToString
import com.easytier.jni.myNodeInfo
import com.easytier.jni.networkLength
import com.easytier.jni.peerId
import com.easytier.jni.statLong
import com.easytier.jni.stunInfo
import com.easytier.jni.tunnelType
import com.easytier.jni.virtualIpv4
import com.easytier.net.NetState
import com.easytier.net.NetworkLifecycleManager
import com.easytier.net.toUiLabel
import com.easytier.vpn.EasyTierVpnService
import com.easytier.ui.*
import com.easytier.ui.glass.GlassRadius
import com.easytier.ui.glass.GlassSpace
import com.easytier.glass.GlassMaterialConfig
import com.easytier.ui.theme.ThemePreferencesRepository
import com.easytier.ui.glass.GlassTheme
import com.easytier.ui.glass.components.GlassButton
import com.easytier.ui.glass.components.GlassButtonTone
import com.easytier.ui.glass.components.GlassDialog
import com.easytier.ui.glass.orbitGlassCard
import com.easytier.ui.glass.glassColors
import com.easytier.ui.glass.glassShape
import com.easytier.ui.glass.rememberGlassLevel
import com.easytier.ui.theme.EasyTierTheme
import com.easytier.ui.theme.configureOrbitInsets
import com.easytier.ui.theme.LocalIsDarkTheme
import com.easytier.ui.theme.ProvideThemeMode
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import androidx.compose.runtime.mutableLongStateOf

/**
 * Main activity using Jetpack Compose UI.
 * All business logic (start/stop VPN, config management, peer info)
 * is preserved unchanged. Only the UI rendering layer is migrated.
 */
class MainActivity : ComponentActivity() {

    companion object {
        private const val PREFS_NAME = "easytier_prefs"
        private const val PREFS_STATE = "easytier_state"
        private const val PREFS_LANG = "easytier_lang"
        private const val PREFS_THEME = "easytier_theme"
        private const val REQUEST_IMPORT_TOML = 1001
        private const val REQUEST_EDIT_CONFIG = 1003
        /** 导出 .toml：ACTION_CREATE_DOCUMENT 的返回 */
        private const val REQUEST_EXPORT_TOML = 1004
        private const val REQUEST_NOTIFICATION = 2001

        /** Shared prefs key — user accepted the privacy policy (first-launch gate). */
        private const val PREFS_PRIVACY_ACCEPTED = "privacy_accepted"

        /** Intent extra sent by [QuickStartTile]: toggle the tunnel after launch. */
        const val EXTRA_QUICK_TOGGLE = "quick_toggle"

        /** Sentinel value meaning "user hasn't filled this field yet" */
    }

    // ── Core State ──
    private var isRunning = false
    /** 最近一次启动是否无 TUN 模式 —— 状态机回调区分 RUNNING / NO_TUN 用 */
    private var activeNoTun = false
    /** 网络生命周期统一入口（串行 + 超时 + 状态机，JNI 全在 IO 协程里跑） */
    private val netLifecycle: NetworkLifecycleManager
        get() = NetworkLifecycleManager.getInstance(this)
    private var startedAt by mutableLongStateOf(0L)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var notificationHelper: NotificationHelper? = null
    internal class TrafficViewModel : ViewModel() {
        val history = TrafficHistory()
        val bars = mutableStateOf(TrafficHistory.EMPTY)
    }

    private val trafficModel by viewModels<TrafficViewModel>()
    private val traffic get() = trafficModel.bars

    // A cancelled poll can still be parsing when its replacement starts.
    private class PeerPoll {
        var counters: Map<Int, Pair<Long, Long>> = emptyMap()
        var peerStatsTime = 0L
        val prevPeerStats = HashMap<Int, Pair<Long, Long>>()
        val smoothedSpeeds = HashMap<Int, Pair<Float, Float>>()
        var smoothedTotalRx = 0f
        var smoothedTotalTx = 0f
    }

    // ── Compose-Observed State ──
    private var langZh by mutableStateOf(true)
    private var isDarkTheme by mutableStateOf(false)
    private var dynamicColor by mutableStateOf(false)
    private var configState by mutableStateOf(ConfigState())
    private var connectionState by mutableStateOf(ConnectionButtonState())
    private var myNodeItem by mutableStateOf<PeerInfoItem?>(null)
    private var peerItems by mutableStateOf(listOf<PeerInfoItem>())
    /** Activity 是否在前台（省电模式只在后台/熄屏降频） */
    private var appForeground = false
    /** 上次同步到 RuntimeTuning 的档位，避免每次配置改动都重排轮询 */
    private var appliedPowerSaving = false
    private var appliedMemoryLimit = RuntimeTuning.MEMORY_STANDARD
    // Log dialog state
    private var showLogDialogState by mutableStateOf(false)
    /** 配置管理器弹窗（Compose 版）：非 null 表示打开，值为打开时的配置名列表 */
    private var configManagerNames by mutableStateOf<List<String>?>(null)
    /** 配置服务器弹窗（Compose 版） */
    private var configServerVisible by mutableStateOf(false)
    /** 新建配置弹窗（Compose HmDialog 版，替代 AlertDialog + EditText） */
    private var newConfigVisible by mutableStateOf(false)
    /** 打开新建弹窗时快照的配置名列表（用于同名覆盖提示；不在 Compose 里每次都读磁盘） */
    private var newConfigExistingNames by mutableStateOf<List<String>>(emptyList())
    /** 删除确认弹窗：非 null 表示「要删这个配置」，只删当前选中的那个 */
    private var deleteConfirmName by mutableStateOf<String?>(null)
    /** 待写入的 .toml 内容（SAF 选完位置后才写） */
    private var pendingExportToml by mutableStateOf<String?>(null)
    /**
     * 导入提示弹窗（原来用 `android.app.AlertDialog.Builder` 弹平台 Material 弹窗）。
     * 非 null 表示打开；内容/文案由导入流程决定，玻璃壳见 setContent 里的 NoticeDialog。
     */
    private var importNotice by mutableStateOf<ImportNotice?>(null)
    /**
     * 权限说明弹窗是否显示。原来这里是 `AlertDialog.Builder` 弹的平台原生框，
     * 在平板上字小、按钮是系统蓝、和玻璃拟态完全不搭；现在改成 setContent 里的
     * GlassDialog（外观走应用主题），显隐用这个 Compose 状态控制。
     */
    private var permissionIntroVisible by mutableStateOf(false)
    private var currentConfigName by mutableStateOf("default")
    private var configChanged by mutableStateOf(false)   // tracks unsaved changes
    private var appVersion by mutableStateOf("0.1.3")    // read from PackageManager

    // ── Privacy policy gate (first launch must accept before anything else) ──
    private var privacyAccepted by mutableStateOf(false)

    // ── Permission Launchers (modern ActivityResult, works all API levels) ──
    private lateinit var vpnPermissionLauncher: androidx.activity.result.ActivityResultLauncher<Intent>
    private lateinit var batteryOptimizationLauncher: androidx.activity.result.ActivityResultLauncher<Intent>

    // ═══════════════════════════════════════════════
    //  Lifecycle
    // ═══════════════════════════════════════════════

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.configureOrbitInsets()

        langZh = getSharedPreferences(PREFS_LANG, MODE_PRIVATE).getBoolean("lang_zh", true)
        isDarkTheme = getSharedPreferences(PREFS_THEME, MODE_PRIVATE).getBoolean("dark_theme", false)
        dynamicColor = getSharedPreferences(PREFS_THEME, MODE_PRIVATE).getBoolean("dynamic_color", false)
        privacyAccepted = getSharedPreferences(PREFS_STATE, MODE_PRIVATE)
            .getBoolean(PREFS_PRIVACY_ACCEPTED, false)

        // 省电模式 / 内存限制档位（AppLogger 上限、轮询节奏从这里读）
        RuntimeTuning.load(this)
        appliedPowerSaving = RuntimeTuning.powerSaving
        appliedMemoryLimit = RuntimeTuning.memoryLimit

        // 全局材质引擎：**首帧之前**同步加载（Compose 之外）。
        // 放在这里而不是 composable 的 remember 里，有两个原因：
        //  1. remember 不能返回 Unit（lint RememberReturnType 是 error）；
        //  2. 组合期做副作用不安全，且在 remember 里 apply 会让第一帧先用默认倍率画一遍
        //     → 用户自定义过材质时会看到一次闪烁。
        GlassMaterialConfig.apply(ThemePreferencesRepository.readGlassMaterial(this))

        // ➕ 恢复上次使用的配置名，启动时自动加载对应的配置
        val statePrefs = getSharedPreferences(PREFS_STATE, MODE_PRIVATE)
        val savedName = statePrefs.getString("last_config_name", "default") ?: "default"
        currentConfigName = savedName

        // ➕ 从 PackageManager 读取真实版本号
        try {
            val pkgInfo = packageManager.getPackageInfo(packageName, 0)
            appVersion = pkgInfo.versionName ?: "0.1.3"
        } catch (_: Exception) { }

        // Initialize singleton manager — survives activity destroy (后台保活)
        EasyTierManager.init(this)
        // 订阅统一状态机（UI 只做「状态 → updateConnectionState」）
        observeNetState()

        migrateOldConfigs()
        restoreState()

        // ── Permission Launchers ──
        vpnPermissionLauncher = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            if (result.resultCode == RESULT_OK) {
                AppLogger.i("MainActivity", "VPN permission granted (launcher)")
                vpnPermissionDialogPending = false
                EasyTierVpnService.langZh = this@MainActivity.langZh
                // 第三批：**不再由这里启动 VpnService**。建 TUN 是
                // NetworkLifecycleManager 的职责；这里只通知它「授权已给」，
                // 核心若还活着，下一轮监控（≤2s）会自动把 TUN 建起来。
                netLifecycle.onVpnPermissionGranted()
                startPolling()
                val ip = EasyTierManager.getInstance().getStatus().currentIpv4
                if (ip != null) {
                    updateConnectionState(
                        ConnectionStatus.RUNNING,
                        subLabel = tr("正在建立 VPN 接口…", "Establishing VPN interface…")
                    )
                }
            } else {
                AppLogger.w("MainActivity", "VPN permission denied (launcher)")
                vpnPermissionDialogPending = false
                updateConnectionState(ConnectionStatus.ERROR,
                    subLabel = tr("VPN 权限被拒绝", "VPN permission denied"))
                isRunning = false
                getSharedPreferences(PREFS_STATE, MODE_PRIVATE).edit()
                    .putBoolean("is_running", false).apply()
                lifecycleScope.launch { netLifecycle.stop() }   // 停止同样走 IO 协程
                notificationHelper?.showEventNotification(
                    tr("Orbit 启动失败", "Orbit Failed"),
                    tr("VPN 权限被拒绝", "VPN permission denied")
                )
            }
        }

        // Launcher for battery optimization exemption (后台保活)
        batteryOptimizationLauncher = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) {
            // User returned from system settings — check if now exempted
            if (isIgnoringBatteryOptimizations()) {
                AppLogger.i("MainActivity", "Battery optimization exemption granted")
                getSharedPreferences(PREFS_STATE, MODE_PRIVATE).edit()
                    .putBoolean("battery_opt_exempted", true).apply()
                Toast.makeText(this,
                    tr("已获得后台运行权限", "Background running permission granted"),
                    Toast.LENGTH_SHORT).show()
            } else {
                AppLogger.w("MainActivity", "Battery optimization exemption NOT granted")
            }
        }

        // ➕ 权限引导：首次启动解释各权限用途，用户同意后才请求
        // （隐私政策未同意前不弹：首次启动先过隐私政策门）
        if (privacyAccepted) showPermissionIntroDialogIfNeeded()

        notificationHelper = NotificationHelper(this)
        notificationHelper?.createChannels()

        // QS tile tap while the process was dead → run the pending toggle
        handleQuickToggle()

        setOrbitContent {
            // ── 主题模式（玻璃 / Universal）──
            // 状态提升到 setContent 顶层：设置页开关只改这个 state，重组成全局即时生效，
            // **不重建 Activity** —— pageStack / subPage / 连接状态一行都不会丢。
            ProvideThemeMode {
            EasyTierTheme(darkTheme = if (dynamicColor) isSystemInDarkTheme() else isDarkTheme, dynamicColor = dynamicColor) {
            // ── 液态玻璃作用域（阶段 6 第二批）──────────────────────────────
            // 只提供调色板 + 质量档位：MainActivity 直接渲染的弹窗（配置管理 / 新建 /
            // 删除确认 / 配置服务器 / 日志）从此也进入 Glass 作用域，随档位变化。
            // 主题层级、业务逻辑、弹窗显隐条件一行未动。
            GlassTheme(level = rememberGlassLevel().value) {
                if (!privacyAccepted) {
                    // First launch (or policy not yet accepted): full-screen blocking gate.
                    // 正文是在线拉取的 PRIVACY.md（缓存 → GitHub raw → 镜像 → 内置离线副本）。
                    // No back button, BackHandler consumes the system back — the only ways
                    // out are "accept" or finish(). Re-checked on every process start.
                    PrivacyDocPage(
                        langZh = langZh,
                        forced = true,
                        onAccept = { acceptPrivacy() },
                        onDecline = { finish() },
                        onBack = { finish() }
                    )
                } else {
                MainScreen(
                    connectionState = connectionState,
                    onToggleConnection = {
                        try {
                            if (connectionState.status == ConnectionStatus.REVOKED) {
                                startEasyTier()
                            } else if (isRunning) {
                                stopEasyTier()
                            } else {
                                startEasyTier()
                            }
                        } catch (t: Throwable) {
                            Toast.makeText(this@MainActivity,
                                if (langZh) "操作失败: ${t.message}" else "Failed: ${t.message}",
                                Toast.LENGTH_LONG).show()
                        }
                    },
                    config = configState,
                    onConfigChange = {
                        configState = it
                        configChanged = true
                        syncRuntimeTuning()
                    },
                    currentConfigName = currentConfigName,
                    langZh = langZh,
                    onConfigNameClick = { showConfigManagerDialog() },
                    onSaveConfig = { promptSaveAs() },
                    onAutoSaveConfig = { autoSaveCurrentConfig() },
                    onManageConfigs = { showConfigManagerDialog() },
                    onImportToml = { launchImportToml() },
                    onExportToml = { exportConfigAsToml() },
                    onDeleteConfig = { showDeleteConfigDialog() },
                    myNodeItem = myNodeItem,
                    peerItems = peerItems,
                    traffic = traffic,
                    onConfigServer = { promptConfigServer() },
                    onToggleLanguage = { toggleLanguage() },
                    onLaunchConfigEditor = { launchConfigEditor() },
                    onViewLogs = { showLogDialogState = true },
                    isDarkTheme = isDarkTheme,
                    onToggleTheme = { toggleTheme() },
                    dynamicColor = dynamicColor,
                    onToggleDynamic = {
                        dynamicColor = !dynamicColor
                        getSharedPreferences(PREFS_THEME, MODE_PRIVATE).edit()
                            .putBoolean("dynamic_color", dynamicColor).apply()
                    },
                    connectionStartTime = startedAt
                )

                // 配置管理器 / 配置服务器 —— 统一 HmDialog 外观（逻辑仍在 MainActivity）
                val managerNames = configManagerNames
                ConfigManagerDialog(
                    names = managerNames,
                    currentName = currentConfigName,
                    langZh = langZh,
                    onSelect = { idx ->
                        configManagerNames = null
                        managerNames?.getOrNull(idx)?.let { loadConfig(it) }
                    },
                    onNew = {
                        configManagerNames = null
                        promptSaveAs()
                    },
                    onDelete = {
                        configManagerNames = null
                        showDeleteConfigDialog()
                    },
                    onDismiss = { configManagerNames = null }
                )

                // 删除确认（只针对当前配置）+ 新建配置：都是 HmDialog 外观，
                // 点空白处 / 返回键即取消。
                DeleteConfigConfirmDialog(
                    name = deleteConfirmName,
                    langZh = langZh,
                    onConfirm = { name ->
                        deleteConfirmName = null
                        deleteConfig(name)
                    },
                    onDismiss = { deleteConfirmName = null }
                )

                NewConfigDialog(
                    visible = newConfigVisible,
                    langZh = langZh,
                    existingNames = newConfigExistingNames,
                    onSave = { name ->
                        newConfigVisible = false
                        saveConfig(name)
                    },
                    onDismiss = { newConfigVisible = false }
                )

                ConfigServerDialog(
                    visible = configServerVisible,
                    langZh = langZh,
                    onFetch = { url ->
                        configServerVisible = false
                        val target = url.trim()
                        if (target.isNotEmpty()) fetchConfigFromServer(target)
                    },
                    onDismiss = { configServerVisible = false }
                )

                // ── 导入结果 / 无法识别：玻璃提示弹窗（原 android.app.AlertDialog）──
                // 退出动画期间 importNotice 已被清空，所以正文/标题取「最后一次非空值」。
                run {
                    val noticeNow = importNotice
                    var lastNotice by remember { mutableStateOf<ImportNotice?>(null) }
                    LaunchedEffect(noticeNow) { if (noticeNow != null) lastNotice = noticeNow }
                    val notice = noticeNow ?: lastNotice
                    val noticeGlass = glassColors()
                    GlassDialog(
                        visible = noticeNow != null,
                        onDismiss = { importNotice = null },
                        title = notice?.title
                    ) {
                        Text(
                            text = notice?.message ?: "",
                            color = noticeGlass.textSecondary,
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                        GlassButton(
                            text = tr("好的", "OK"),
                            modifier = Modifier.fillMaxWidth(),
                            rounded = GlassRadius.md,
                            minHeight = 44.dp,
                            onClick = { importNotice = null }
                        )
                    }
                }

                // ── 权限说明：玻璃弹窗（原 android.app.AlertDialog，平板上密密麻麻一大段文字）──
                // 外观和导入提示走同一套组件；文案按条目拆开，一权限一行，不再是一坨换行文本。
                run {
                    val permItems = if (langZh) listOf(
                        Triple("🔒", "VPN 权限", "创建虚拟网卡 (TUN)，所有 VPN 应用都需要"),
                        Triple("💾", "存储权限", "读写配置文件；拒绝则配置保存在应用内部存储区"),
                        Triple("🔔", "通知权限", "显示连接状态与事件通知；拒绝则没有通知"),
                        Triple("🔋", "电池优化豁免", "后台持续运行；拒绝则退出应用后可能中断")
                    ) else listOf(
                        Triple("🔒", "VPN", "Create the virtual TUN adapter — required by all VPN apps"),
                        Triple("💾", "Storage", "Read/write config files; falls back to internal storage"),
                        Triple("🔔", "Notifications", "Show connection state and events"),
                        Triple("🔋", "Battery exemption", "Keep running in background; otherwise it may stop")
                    )
                    // Dialog 是独立子组合，这里显式把深浅色 Context 传进去，
                    // 否则 glassColors() 取不到应用主题的深色值 → 弹窗会变成浅色白卡，
                    // 和深色玻璃主界面割裂。
                    CompositionLocalProvider(
                        LocalIsDarkTheme provides (if (dynamicColor) isSystemInDarkTheme() else isDarkTheme)
                    ) {
                    val permGlass = glassColors()   // 在 provider 内取，和弹窗内部同一套颜色
                    GlassDialog(
                        visible = permissionIntroVisible,
                        onDismiss = { },
                        title = tr("权限说明", "Permissions Required"),
                        maxWidth = if (LocalConfiguration.current.screenWidthDp >= 840) 460.dp else 340.dp,
                        dismissOnOutsideTap = false
                    ) {
                        Column(
                            modifier = Modifier.verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(GlassSpace.md)
                        ) {
                            Text(
                                text = tr(
                                    "Orbit 需要以下权限才能正常工作",
                                    "Orbit needs the following permissions"
                                ),
                                color = permGlass.textTertiary,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                            permItems.forEach { (icon, name, desc) ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(text = icon, fontSize = 16.sp)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = name,
                                            color = permGlass.textPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            text = desc,
                                            color = permGlass.textSecondary,
                                            fontSize = 11.5.sp,
                                            lineHeight = 16.sp
                                        )
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                GlassButton(
                                    text = tr("跳过", "Skip"),
                                    modifier = Modifier.weight(1f),
                                    tone = GlassButtonTone.SECONDARY,
                                    rounded = GlassRadius.md,
                                    minHeight = 44.dp,
                                    onClick = { onPermissionIntroSkip() }
                                )
                                GlassButton(
                                    text = tr("同意并继续", "Agree & Continue"),
                                    modifier = Modifier.weight(1f),
                                    tone = GlassButtonTone.PRIMARY,
                                    rounded = GlassRadius.md,
                                    minHeight = 44.dp,
                                    onClick = { onPermissionIntroAccept() }
                                )
                            }
                        }
                    }
                    }   // end CompositionLocalProvider(LocalIsDarkTheme)
                }

                // Log dialog — Compose version with auto-scroll + pause
                val logOverlay = rememberOverlay(showLogDialogState)
                if (logOverlay.mounted) {
                    val glass = glassColors()
                    var logContent by remember { mutableStateOf(AppLogger.getLatestLines(120)) }
                    val scrollState = rememberScrollState()
                    val coroutineScope = rememberCoroutineScope()
                    var paused by remember { mutableStateOf(false) }

                    // Auto-scroll to bottom on open, then auto-refresh every 2s
                    LaunchedEffect(showLogDialogState) {
                        if (!showLogDialogState) return@LaunchedEffect
                        // Small delay to let layout settle, then scroll to bottom
                        delay(100)
                        scrollState.scrollTo(scrollState.maxValue)
                        // Auto-refresh loop
                        while (isActive) {
                            delay(2000)
                            val newLog = AppLogger.getLatestLines(120)
                            if (newLog != logContent) {
                                logContent = newLog
                                if (!paused) {
                                    // Scroll to bottom to follow latest
                                    scrollState.scrollTo(scrollState.maxValue)
                                }
                            }
                        }
                    }

                    Dialog(
                        onDismissRequest = { showLogDialogState = false },
                        properties = DialogProperties(usePlatformDefaultWidth = false)
                    ) {
                        DialogNavigationBars()
                        OrbitOverlay(logOverlay) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth(0.92f)
                                // 乳白玻璃面板（与 ProxyLaunchCard 同一套填充）：Dialog 没有可采样的
                                // GlassSky，所以只上材质不模糊 —— milkyGlass = 阴影 + 乳白底 + 高光/描边。
                                .orbitGlassCard(
                                    radius = GlassRadius.lg,
                                    intensity = if (glass.isDark) 1.15f else 1.0f,
                                    shadowElevation = 24.dp
                                )
                                .padding(GlassSpace.lg),
                            verticalArrangement = Arrangement.spacedBy(GlassSpace.md)
                        ) {
                            // Title row: icon + title + pause indicator
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "≡ ${tr("日志", "Log")}",
                                    color = glass.textPrimary,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (paused) {
                                    Text(
                                        "⏸ ${tr("已暂停", "Paused")}",
                                        color = glass.textTertiary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }

                            // Log content —— 玻璃面板内嵌一块 stableFill 不透明区：
                            // 等宽正文永远压在不透光材质上，对比度不受背景影响。
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(400.dp)
                                    .clip(glassShape(GlassRadius.sm))
                                    .background(glass.stableFill, glassShape(GlassRadius.sm))
                                    .verticalScroll(scrollState)
                                    .padding(GlassSpace.md)
                            ) {
                                Text(
                                    logContent,
                                    color = glass.textSecondary,
                                    fontSize = 11.sp,
                                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                                )
                            }

                            // Action buttons: Pause/Resume | Clear | Close
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(GlassSpace.sm)
                            ) {
                                // Pause / Resume —— 暂停时「继续」是主操作
                                GlassButton(
                                    text = if (paused) "▶ ${tr("继续", "Resume")}"
                                    else "⏸ ${tr("暂停", "Pause")}",
                                    tone = if (paused) GlassButtonTone.PRIMARY
                                    else GlassButtonTone.SECONDARY,
                                    rounded = GlassRadius.md,
                                    minHeight = 44.dp,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        paused = !paused
                                        if (!paused) {
                                            // Resumed: refresh + scroll to bottom immediately
                                            logContent = AppLogger.getLatestLines(120)
                                            coroutineScope.launch {
                                                scrollState.scrollTo(scrollState.maxValue)
                                            }
                                        }
                                    }
                                )
                                // Clear
                                GlassButton(
                                    text = "✕ ${tr("清除", "Clear")}",
                                    tone = GlassButtonTone.DANGER,
                                    rounded = GlassRadius.md,
                                    minHeight = 44.dp,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        AppLogger.clear()
                                        logContent = ""
                                        coroutineScope.launch {
                                            scrollState.scrollTo(0)
                                        }
                                    }
                                )
                                // Close
                                GlassButton(
                                    text = tr("关闭", "Close"),
                                    tone = GlassButtonTone.PRIMARY,
                                    rounded = GlassRadius.md,
                                    minHeight = 44.dp,
                                    modifier = Modifier.weight(1f),
                                    onClick = { showLogDialogState = false }
                                )
                            }
                        }
                        }
                    }
                }
                } // end else (privacyAccepted)
            } // end GlassTheme
            } // end EasyTierTheme
            } // end ProvideThemeMode
        }
    }

    /** Restore running state — check singleton first (后台保活) */
    private fun restoreState() {
        val statePrefs = getSharedPreferences(PREFS_STATE, MODE_PRIVATE)

        // If singleton manager is still running (survived Activity destroy), reconnect UI
        if (EasyTierManager.isRunning) {
            AppLogger.i("MainActivity", "Manager singleton is running — reconnecting UI")
            isRunning = true
            startedAt = System.currentTimeMillis()
            // Load config so the config tab shows correct values
            loadConfig(currentConfigName)
            val status = EasyTierManager.getInstance().getStatus()
            if (status.currentIpv4 != null) {
                updateConnectionState(ConnectionStatus.RUNNING,
                    subLabel = tr("运行中", "Running"))
                startPolling()
                notificationHelper?.showEventNotification(
                    tr("Orbit 已连接", "Orbit Connected"),
                    tr("IPv4: ${status.currentIpv4} | 正在运行", "IPv4: ${status.currentIpv4} | Running")
                )
            } else {
                updateConnectionState(ConnectionStatus.STARTING,
                    subLabel = tr("正在启动…", "Starting…"))
            }
            statePrefs.edit().putBoolean("is_running", true).apply()
            return
        }

        val wasRunning = statePrefs.getBoolean("is_running", false)
        if (wasRunning) {
            AppLogger.i("MainActivity", "State says was running but manager gone → clean up")
            statePrefs.edit().putBoolean("is_running", false).apply()
        }
        // Restore configs from external if internal got wiped
        restoreFromExternalIfMissing()
        loadConfig(currentConfigName)
        syncConfigsToExternal()
    }

    private fun requestNotificationPermission() {
        // Android 13+ (API 33+): POST_NOTIFICATIONS needed for foreground service notification
        if (Build.VERSION.SDK_INT >= 33) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    REQUEST_NOTIFICATION
                )
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_NOTIFICATION) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                AppLogger.i("MainActivity", "POST_NOTIFICATIONS granted")
            } else {
                AppLogger.w("MainActivity", "POST_NOTIFICATIONS denied — foreground service notification hidden")
            }
        }
    }

    // ═══════════════════════════════════════════════
    //  Battery Optimization Exemption (后台保活)
    // ═══════════════════════════════════════════════

    private fun isIgnoringBatteryOptimizations(): Boolean {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    /**
     * Request exemption from battery optimization so the VPN service
     * is not killed by Doze / standby when the app is in the background.
     *
     * On Android 6–9 (API 23–28), this opens a system dialog asking the user
     * to allow background running. On API 29+, the dialog only shows for
     * specific app categories — we still attempt it silently.
     *
     * If already exempted, this is a no-op.
     */
    private fun requestBatteryOptimizationExemption() {
        if (Build.VERSION.SDK_INT < 23) return

        // Check if already exempted
        if (isIgnoringBatteryOptimizations()) return

        // Check if we already asked this launch
        val prefs = getSharedPreferences(PREFS_STATE, MODE_PRIVATE)
        if (prefs.getBoolean("battery_opt_exempted", false)) return

        AppLogger.i("MainActivity", "Requesting battery optimization exemption…")
        try {
            val intent = Intent(
                android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:$packageName")
            )
            batteryOptimizationLauncher.launch(intent)
        } catch (e: Exception) {
            AppLogger.w("MainActivity", "Cannot request battery opt exemption: ${e.message}")
        }
    }

    // ═══════════════════════════════════════════════
    //  Permission Intro Dialog (首次启动引导)
    // ═══════════════════════════════════════════════

    /**
     * Show a one-time dialog explaining what each permission is used for,
     * then — if the user agrees — request them. If skipped, show a warning.
     */
    private fun showPermissionIntroDialogIfNeeded() {
        val prefs = getSharedPreferences(PREFS_STATE, MODE_PRIVATE)
        if (prefs.getBoolean("permissions_intro_shown", false)) {
            // Already shown, silently request (only needed ones)
            requestAllPermissions()
            return
        }
        // 文案与按钮逻辑不变，只是把「平台 AlertDialog」换成 setContent 里的玻璃弹窗：
        // 显示由 permissionIntroVisible 驱动，按钮回调走下面两个方法。
        permissionIntroVisible = true
    }

    /** 权限说明弹窗：用户点「同意并继续」 */
    private fun onPermissionIntroAccept() {
        getSharedPreferences(PREFS_STATE, MODE_PRIVATE)
            .edit().putBoolean("permissions_intro_shown", true).apply()
        permissionIntroVisible = false
        requestAllPermissions()
    }

    /** 权限说明弹窗：用户点「跳过」 */
    private fun onPermissionIntroSkip() {
        getSharedPreferences(PREFS_STATE, MODE_PRIVATE)
            .edit().putBoolean("permissions_intro_shown", true).apply()
        permissionIntroVisible = false
        val warning = if (langZh)
            "部分功能可能无法正常使用 — 可在「设置」页面随时开启权限"
        else
            "Some features may not work — you can enable permissions later in Settings"
        Toast.makeText(this@MainActivity, warning, Toast.LENGTH_LONG).show()
    }

    /** Request all runtime permissions in sequence (silent, no intro) */
    private fun requestAllPermissions() {
        requestNotificationPermission()
        requestBatteryOptimizationExemption()
    }

    // ═══════════════════════════════════════════════
    //  Connection State Helpers
    // ═══════════════════════════════════════════════

    private fun updateConnectionState(
        status: ConnectionStatus,
        label: String? = null,
        subLabel: String? = null,
        protectionLevel: Int? = null
    ) {
        if (status != ConnectionStatus.RUNNING && status != ConnectionStatus.NO_TUN) {
            if (status == ConnectionStatus.STOPPED || status == ConnectionStatus.ERROR) {
                trafficModel.history.sample(android.os.SystemClock.elapsedRealtime(), emptyMap())
            }
            traffic.value = TrafficHistory.EMPTY
        }
        connectionState = connectionState.copy(
            status = status,
            label = label ?: tr(
                if (isRunning) "停止 VPN" else "启动 VPN",
                if (isRunning) "Stop VPN" else "Start VPN"
            ),
            subLabel = subLabel ?: when (status) {
                ConnectionStatus.READY -> tr("已停止", "Stopped")
                ConnectionStatus.RUNNING -> tr("运行中", "Running")
                ConnectionStatus.NO_TUN -> tr("运行中", "Running")
                ConnectionStatus.STOPPED -> tr("已停止", "Stopped")
                ConnectionStatus.STARTING -> tr("正在启动…", "Starting…")
                ConnectionStatus.ERROR -> tr("错误", "Error")
                ConnectionStatus.REVOKED -> tr("VPN 被中断", "VPN Interrupted")
            },
            protectionLevel = protectionLevel ?: connectionState.protectionLevel
        )
    }

    // ═══════════════════════════════════════════════
    //  Config Management (file-based)
    // ═══════════════════════════════════════════════

    private fun getConfigsDir(): File = File(filesDir, "configs").also { it.mkdirs() }

    /** External shared storage (/EasyTier/configs/) — survives uninstall */
    /**
     * 配置的「外部」副本目录 —— 现在指向 **app-specific 外部目录**。
     *
     * 原来的实现用 `getExternalStoragePublicDirectory(DIRECTORY_DOWNLOADS).parentFile`，
     * 也就是 `/sdcard/`，最终落地在 `/sdcard/EasyTier/configs/`：那是**公共存储**，
     * 任何持有 READ_EXTERNAL_STORAGE 的 App 都能读到 —— 而配置 JSON 里含网络密钥和节点密码。
     * 改成 `getExternalFilesDir()` 后：
     *  - 其他 App 读不到（Android 4.4+ 的 app-specific 目录本来就不对外）
     *  - 不再需要 MANAGE_EXTERNAL_STORAGE 就能写
     *  - 代价：卸载应用时会一并删除（原来注释里写的是 "survives uninstall"）
     */
    private fun getExternalConfigsDir(): File {
        getExternalFilesDir("configs")?.let { return it }
        return getConfigsDir()
    }


    /** Copy all configs from internal to external storage */
    private fun syncConfigsToExternal() {
        try {
            val extDir = getExternalConfigsDir()
            getConfigsDir().listFiles()?.forEach { f ->
                if (f.extension == "json") {
                    val dest = File(extDir, f.name)
                    if (!dest.exists()) f.copyTo(dest, overwrite = true)
                }
            }
        } catch (t: Throwable) {
            AppLogger.w("MainActivity", "syncConfigsToExternal failed: ${t.message}")
        }
    }

    /** Restore configs from external storage if internal is empty */
    private fun restoreFromExternalIfMissing() {
        try {
            val intDir = getConfigsDir()
            if (intDir.listFiles()?.any { it.extension == "json" } == true) return
            val extDir = getExternalConfigsDir()
            val copied = extDir.listFiles()?.filter { it.extension == "json" }?.map { f ->
                f.copyTo(File(intDir, f.name), overwrite = true)
                f.name
            } ?: emptyList()
            if (copied.isNotEmpty()) {
                AppLogger.i("MainActivity", "Restored configs from external: ${copied.joinToString()}")
            }
        } catch (t: Throwable) {
            AppLogger.w("MainActivity", "restoreFromExternalIfMissing failed: ${t.message}")
        }
    }

    private fun listConfigFiles(): List<String> =
        getConfigsDir().listFiles()
            ?.filter { it.extension == "json" }
            ?.map { it.nameWithoutExtension }
            ?.sorted() ?: emptyList()

    private fun sanitizeName(name: String): String =
        name.replace(Regex("[/\\\\:*?\"<>|]"), "_").take(64)

    /** Migrate old SharedPreferences configs to file storage */
    private fun migrateOldConfigs() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val configsDir = getConfigsDir()
        if (configsDir.listFiles()?.any { it.extension == "json" } == true) return

        var migrated = false
        for ((key, value) in prefs.all) {
            if (value is String && value.trimStart().startsWith("{")) {
                File(configsDir, "${sanitizeName(key)}.json").writeText(value)
                migrated = true
            }
        }
        if (migrated) {
            prefs.edit().clear().apply()
            AppLogger.i("MainActivity", "Configs migrated from SharedPreferences to files")
        }
    }

    private fun saveConfig(name: String) {
        val file = File(getConfigsDir(), "${sanitizeName(name)}.json")
        val json = TomlUtils.configStateToJson(configState).toString()
        file.writeText(json)
        // Also save to external storage (survives uninstall)
        try {
            val extFile = File(getExternalConfigsDir(), "${sanitizeName(name)}.json")
            extFile.writeText(json)
        } catch (t: Throwable) {
            AppLogger.w("MainActivity", "External config save failed: ${t.message}")
        }
        currentConfigName = name
        configChanged = false
        // Persist last config name so it auto-loads on next startup
        getSharedPreferences(PREFS_STATE, MODE_PRIVATE).edit()
            .putString("last_config_name", name).apply()
        Toast.makeText(this, tr("已保存: $name", "Saved: $name"), Toast.LENGTH_SHORT).show()
        AppLogger.i("MainActivity", "Config saved: $name (file)")
    }

    private fun loadConfig(name: String) {
        var file = File(getConfigsDir(), "${sanitizeName(name)}.json")
        // If internal is missing, try external and copy back
        if (!file.exists()) {
            val extFile = File(getExternalConfigsDir(), "${sanitizeName(name)}.json")
            if (extFile.exists()) {
                try {
                    extFile.copyTo(file, overwrite = true)
                    AppLogger.i("MainActivity", "Config restored from external: $name")
                } catch (_: Throwable) {}
            }
        }
        if (file.exists()) {
            try {
                configState = TomlUtils.jsonToConfigState(JSONObject(file.readText()))
                currentConfigName = name
                // 配置里带着省电 / 内存档位 → 同步到运行时调节
                appliedPowerSaving = configState.powerSaving
                appliedMemoryLimit = configState.memoryLimit.ifEmpty { RuntimeTuning.MEMORY_STANDARD }
                RuntimeTuning.setPowerSaving(this, appliedPowerSaving)
                RuntimeTuning.setMemoryLimit(this, appliedMemoryLimit)
                // Persist last config name so it survives app restart
                getSharedPreferences(PREFS_STATE, MODE_PRIVATE).edit()
                    .putString("last_config_name", name).apply()
                AppLogger.i("MainActivity", "Config loaded: $name")
            } catch (t: Throwable) {
                Toast.makeText(this,
                    tr("加载失败: ${t.message}", "Load error: ${t.message}"),
                    Toast.LENGTH_LONG).show()
                return
            }
        } else {
            resetToDefaults()
            currentConfigName = "default"
        }
    }

    private fun deleteConfig(name: String) {
        File(getConfigsDir(), "${sanitizeName(name)}.json").delete()
        // Also delete external copy
        try {
            File(getExternalConfigsDir(), "${sanitizeName(name)}.json").delete()
        } catch (_: Throwable) {}
        if (currentConfigName == name) {
            currentConfigName = "default"
            loadConfig("default")
        }
        Toast.makeText(this, tr("已删除: $name", "Deleted: $name"), Toast.LENGTH_SHORT).show()
    }

    private fun resetToDefaults() {
        configState = ConfigState(ipPrefix = "24")
        appliedPowerSaving = configState.powerSaving
        appliedMemoryLimit = configState.memoryLimit
        RuntimeTuning.setPowerSaving(this, appliedPowerSaving)
        RuntimeTuning.setMemoryLimit(this, appliedMemoryLimit)
    }

    // ── Dialogs ──

    private fun showConfigManagerDialog() {
        val names = listConfigFiles()

        if (names.isEmpty()) {
            Toast.makeText(this, tr("暂无配置，请输入参数后保存", "No configs yet"), Toast.LENGTH_SHORT).show()
            return
        }

        // 外观统一走 Compose 的 ConfigManagerDialog（HmDialog 外壳），逻辑不变：
        // 列表点选 = 切换配置，底部「新建…」「删除」；点空白处关闭（没有取消按钮）。
        configManagerNames = names
    }

    /**
     * 删除：不再弹「选择要删哪个」，只对**当前选中的配置**弹一次确认。
     * 确认框本身是 Compose 的 DeleteConfigConfirmDialog（HmDialog 外观），
     * 状态挂在 deleteConfirmName 上。
     */
    private fun showDeleteConfigDialog() {
        val name = currentConfigName
        if (name.isBlank()) return
        if (name == "default") {
            Toast.makeText(this, tr("默认配置不可删除", "Cannot delete default"),
                Toast.LENGTH_SHORT).show()
            return
        }
        deleteConfirmName = name
    }

    /** 新建配置：Compose 的 NewConfigDialog（输入名字 → 同名再确认覆盖）。 */
    private fun promptSaveAs() {
        newConfigExistingNames = listConfigFiles()
        newConfigVisible = true
    }

    /** Auto-save the current config with its existing name (no prompt) */
    private fun autoSaveCurrentConfig() {
        if (currentConfigName.isNotEmpty()) {
            saveConfig(currentConfigName)
        } else {
            promptSaveAs()
        }
    }

    /**
     * 导出配置 → 真正的 .toml 文件（SAF，ACTION_CREATE_DOCUMENT）。
     *
     * 之前是 ACTION_SEND 把 TOML 文本当正文分享；现在先把内容存进 pendingExportToml，
     * 用户在系统文件器里选好位置后，onActivityResult 里写到返回的 uri。
     */
    private fun exportConfigAsToml() {
        pendingExportToml = TomlUtils.buildToml(configState)
        val fileName = TomlFileExport.fileName(currentConfigName)
        try {
            startActivityForResult(
                TomlFileExport.createDocumentIntent(fileName),
                REQUEST_EXPORT_TOML
            )
        } catch (t: Throwable) {
            pendingExportToml = null
            AppLogger.e("MainActivity", "Cannot launch document picker", t)
            Toast.makeText(
                this,
                tr("无法打开文件保存器: ${t.message}", "Cannot open file picker: ${t.message}"),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun launchConfigEditor() {
        val intent = Intent(this, ConfigEditActivity::class.java).apply {
            putExtra(ConfigEditActivity.EXTRA_CURRENT_CONFIG, currentConfigName)
        }
        startActivityForResult(intent, REQUEST_EDIT_CONFIG)
    }

    private fun launchImportToml() {
        val intent = Intent(Intent.ACTION_GET_CONTENT)
        intent.type = "*/*"
        intent.putExtra(Intent.EXTRA_TITLE,
            tr("选择配置文件 (TOML)", "Select config file (TOML)"))
        startActivityForResult(intent, REQUEST_IMPORT_TOML)
    }

    // ═══════════════════════════════════════════════
    //  Start / Stop — EasyTierManager
    // ═══════════════════════════════════════════════

    private fun startEasyTier() {
        try {
            AppLogger.i("MainActivity", "--- startEasyTier ---")

            // Validate required fields — don't leak private defaults
            val c = configState
            if (c.networkName.isBlank() || c.secret.isBlank() || c.server.isBlank() || c.port.isBlank()) {
                runOnUiThread {
                    Toast.makeText(this,
                        tr("请先填写完整的网络配置（网络名/密钥/服务器/端口）", "Fill in network name/secret/server/port first"),
                        Toast.LENGTH_LONG).show()
                }
                return
            }

            // Request battery optimization exemption for background keep-alive（后台保活）
            requestBatteryOptimizationExemption()

            // 兜底：门户开着但私钥为空 —— 旧配置的典型状态（旧版本把私钥输入框删了，
            // 以为核心会自动生成，实际核心在 portal_master_and_server_key() 里强制要求）。
            // 不补就会启动失败，真机表现是实例反复报
            //   error_msg = "WireGuard portal requires a dedicated private key"
            // 然后 UI 一直卡在「正在启动…」。这里生成一次并立刻落盘，
            // 因为客户端密钥都是用它派生的，每次启动换 key 会让已发出去的 .conf 全失效。
            if (configState.vpnPortalEnabled && !WireGuardKey.isValid(configState.vpnPortalPrivateKey)) {
                configState = configState.copy(
                    vpnPortalPrivateKey = WireGuardKey.generatePrivateKey()
                )
                saveConfig(currentConfigName)
                AppLogger.i(
                    "MainActivity",
                    "Portal was enabled without a private key → generated and saved one"
                )
            }

            val config = TomlUtils.buildToml(configState)
            val noTun = configState.noTun
            val startInstanceName = configState.instanceName.ifEmpty { "default" }
            val dnsServer = configState.dnsServer.takeIf { configState.dnsEnabled }
            activeNoTun = noTun

            val lcm = netLifecycle
            // 第三批：VIP 就绪回调**只用于 UI**（刷新持久通知里的 IP）。
            // 不再在这里调 `VpnService.prepare` / 拉起 VpnService —— 建 TUN 是
            // NetworkLifecycleManager 的职责，Activity 有没有创建过都不影响隧道建立。
            // 缺授权时状态机会置 WaitingVpnPermission，由 onNetState 去弹系统授权框。
            lcm.onVipReady = { ip, _ ->
                runOnUiThread {
                    EasyTierVpnService.langZh = this@MainActivity.langZh
                    EasyTierVpnService.self?.updateIp(ip)
                }
            }

            startedAt = System.currentTimeMillis()
            isRunning = true
            getSharedPreferences(PREFS_STATE, MODE_PRIVATE).edit()
                .putBoolean("is_running", true).apply()

            updateConnectionState(ConnectionStatus.STARTING,
                label = tr("停止 VPN", "Stop VPN"),
                subLabel = if (noTun) tr("运行中（无 TUN）", "Running (no TUN)")
                    else tr("正在启动…", "Starting…"))

            // B1 修复：JNI 启动不再在主线程同步执行 —— 交给 NetworkLifecycleManager 的
            // IO 协程（串行化 + 20s 超时 + 代数防覆盖）；这里只等结果并给失败反馈。
            lifecycleScope.launch {
                if (EasyTierManager.isRunning) lcm.stop()   // 旧实例先停（同样在 IO，不再阻塞主线程）
                val result = lcm.start(startInstanceName, config, noTun, dnsServer)
                val err = result.exceptionOrNull()
                if (err != null) {
                    if (err is CancellationException) return@launch
                    val reason = err.message ?: err.javaClass.simpleName
                    AppLogger.e("MainActivity", "Start failed: $reason", err)
                    isRunning = false
                    getSharedPreferences(PREFS_STATE, MODE_PRIVATE).edit()
                        .putBoolean("is_running", false).apply()
                    // 超时/异常必须有明确 UI 反馈，不能静默
                    updateConnectionState(ConnectionStatus.ERROR,
                        subLabel = tr("启动失败: $reason", "Start failed: $reason"))
                    Toast.makeText(this@MainActivity,
                        tr("启动失败: $reason", "Start failed: $reason"),
                        Toast.LENGTH_LONG).show()
                }
            }
        } catch (t: Throwable) {
            updateConnectionState(ConnectionStatus.ERROR,
                subLabel = tr("错误: ${t.message}", "Error: ${t.message}"))
            AppLogger.e("MainActivity", "Exception in startEasyTier", t)
            try {
                Toast.makeText(this,
                    tr("启动失败: ${t.message}", "Start failed: ${t.message}"),
                    Toast.LENGTH_LONG).show()
            } catch (_: Throwable) { }
        }
    }

    private fun stopEasyTier() {
        AppLogger.i("MainActivity", "--- stopEasyTier ---")
        isRunning = false
        mainHandler.removeCallbacksAndMessages(null)
        // B1 同源修复：停止流程（关 fd + 停 VpnService + stopAllInstances）也搬到 IO 协程，
        // 主线程不再同步等 native 释放
        lifecycleScope.launch { netLifecycle.stop() }
        getSharedPreferences(PREFS_STATE, MODE_PRIVATE).edit()
            .putBoolean("is_running", false).apply()
        myNodeItem = null
        peerItems = emptyList()
        updateConnectionState(ConnectionStatus.STOPPED)
        notificationHelper?.showEventNotification(
            tr("Orbit 已断开", "Orbit Disconnected"),
            tr("VPN 服务已停止", "VPN service stopped")
        )
    }

    // ═══════════════════════════════════════════════
    //  Unified network state → UI
    // ═══════════════════════════════════════════════

    /** 系统 VPN 授权框是否正在显示 —— 防止状态机重复置位时连弹多个对话框。 */
    private var vpnPermissionDialogPending = false

    /**
     * 弹系统 VPN 授权框（Activity 唯一还保留的「VPN 动作」，因为对话框只能由界面启动）。
     *
     * **建 TUN 不在这里**：授权回来后调 [NetworkLifecycleManager.onVpnPermissionGranted]，
     * 由状态机自己（重新）调 `ensureTunEstablished()`。
     */
    private fun requestVpnPermissionIfNeeded() {
        if (vpnPermissionDialogPending || activeNoTun) return
        if (!::vpnPermissionLauncher.isInitialized) return
        val intent = try {
            VpnService.prepare(this)
        } catch (t: Throwable) {
            AppLogger.w("MainActivity", "VpnService.prepare failed: ${t.message}")
            null
        }
        if (intent == null) {
            // 其实已经有授权（别的路径给过了）→ 通知状态机立刻重试建 TUN
            netLifecycle.onVpnPermissionGranted()
            return
        }
        vpnPermissionDialogPending = true
        AppLogger.i("MainActivity", "Requesting VPN permission…")
        vpnPermissionLauncher.launch(intent)
    }

    /** 订阅 NetworkLifecycleManager 的状态流（Activity 存活期间有效）。 */
    private fun observeNetState() {
        lifecycleScope.launch {
            netLifecycle.state.collect { s -> onNetState(s) }
        }
    }

    /**
     * 状态机 → UI。UI 只做映射，不做任何 JNI / 阻塞操作。
     * 失败与超时的 Toast 由 startEasyTier 的协程统一处理（这里不重复弹）。
     */
    private fun onNetState(s: NetState) {
        when (s) {
            is NetState.Idle -> Unit
            is NetState.Stopping -> if (isRunning) updateConnectionState(
                ConnectionStatus.STARTING,
                subLabel = s.toUiLabel(langZh)
            )
            is NetState.Stopped -> {
                if (isRunning) {
                    // 状态机侧停止（不是本 Activity 点停止按钮触发的）→ 收尾
                    isRunning = false
                    myNodeItem = null
                    peerItems = emptyList()
                    stopPolling()
                    getSharedPreferences(PREFS_STATE, MODE_PRIVATE).edit()
                        .putBoolean("is_running", false).apply()
                }
                // 终态一律落到「已停止」，避免「正在停止…」卡在界面上
                updateConnectionState(ConnectionStatus.STOPPED)
            }
            is NetState.Connected -> {
                isRunning = true
                startPolling()
                if (activeNoTun) {
                    updateConnectionState(ConnectionStatus.NO_TUN,
                        subLabel = tr("运行中（无 TUN）", "Running (no TUN)"))
                } else {
                    updateConnectionState(ConnectionStatus.RUNNING,
                        subLabel = tr("运行中", "Running"))
                    // 第三批：这条通知的触发点从「VIP 就绪」移到「TUN 真建好」——
                    // 以前 VIP 一到就报「已连接」，实际 TUN 可能还没建（甚至永远没建）。
                    notificationHelper?.showEventNotification(
                        tr("Orbit 已连接", "Orbit Connected"),
                        tr("IPv4: ${s.ipv4} | 正在运行", "IPv4: ${s.ipv4} | Running")
                    )
                }
            }
            is NetState.VpnConflict -> {
                AppLogger.w("MainActivity", "VPN conflict: another VPN holds VpnService (establish failed)")
                isRunning = true
                stopPolling()
                val reason = s.toUiLabel(langZh)
                updateConnectionState(
                    ConnectionStatus.REVOKED,
                    subLabel = reason
                )
                // 第四批：冲突现在也可能来自「establish() 失败」而不是系统 onRevoke，
                // 卡片状态位只显示「已中断」，所以原因必须再用 Toast 明确说一次
                // （`ConnectionButton.subLabel` 那条渲染路径当前无调用点）。
                Toast.makeText(this@MainActivity, reason, Toast.LENGTH_LONG).show()
            }
            // 断线自动恢复：按钮仍是「停止 VPN」，子标签说明正在第几次重试
            is NetState.Reconnecting -> {
                isRunning = true
                updateConnectionState(
                    ConnectionStatus.STARTING,
                    subLabel = s.toUiLabel(langZh)
                )
            }
            is NetState.WaitingNetwork -> {
                isRunning = true
                updateConnectionState(
                    ConnectionStatus.STARTING,
                    subLabel = s.toUiLabel(langZh)
                )
            }
            is NetState.WaitingVpnPermission -> {
                isRunning = true
                updateConnectionState(
                    ConnectionStatus.STARTING,
                    subLabel = s.toUiLabel(langZh)
                )
                // 系统授权框只能由 Activity 弹：状态机只负责「说它需要授权」。
                requestVpnPermissionIfNeeded()
            }
            // 自动重连次数用尽 / 核心起不来 → 回到「可再次启动」的终态
            is NetState.CoreFailed -> {
                isRunning = false
                stopPolling()
                myNodeItem = null
                peerItems = emptyList()
                getSharedPreferences(PREFS_STATE, MODE_PRIVATE).edit()
                    .putBoolean("is_running", false).apply()
                val reason = s.toUiLabel(langZh)
                updateConnectionState(
                    ConnectionStatus.ERROR,
                    subLabel = reason
                )
                // 第四批：establish 失败（非 VPN 占用）也走这里，原因要能看见
                Toast.makeText(this@MainActivity, reason, Toast.LENGTH_LONG).show()
            }
            // 其余（检测网络 / 启动核心 / 连接中 / 超时…）：只刷子标签，按钮仍是「停止 VPN」
            else -> updateConnectionState(
                ConnectionStatus.STARTING,
                subLabel = s.toUiLabel(langZh)
            )
        }
    }

    private var pollingJob: kotlinx.coroutines.Job? = null

    // ═══════════════════════════════════════════════
    //  Privacy gate + Quick Settings tile bridge
    // ═══════════════════════════════════════════════

    /** Persist consent, leave the gate, then run anything that was waiting for it.
     *  「同意」的那一版正文 hash 由 [PrivacyDocPage] 写进 privacy_md_hash。 */
    private fun acceptPrivacy() {
        getSharedPreferences(PREFS_STATE, MODE_PRIVATE).edit()
            .putBoolean(PREFS_PRIVACY_ACCEPTED, true).apply()
        privacyAccepted = true
        AppLogger.i("MainActivity", "Privacy policy accepted")
        // The one-time permission explainer only makes sense after consent.
        showPermissionIntroDialogIfNeeded()
        // A tile tap that arrived before consent is still pending on the intent.
        handleQuickToggle()
    }

    /**
     * Quick Settings tile bridge — [QuickStartTile] cannot validate the config nor
     * show the system VPN consent dialog, so it launches this activity with
     * [EXTRA_QUICK_TOGGLE] and we reuse the normal start/stop chains here.
     * The extra is consumed (removed) so a config-change relaunch won't re-toggle.
     */
    private fun handleQuickToggle() {
        val pending = intent?.getBooleanExtra(EXTRA_QUICK_TOGGLE, false) ?: false
        if (!pending) return
        if (!privacyAccepted) return          // stay pending until the user consents
        intent?.removeExtra(EXTRA_QUICK_TOGGLE)
        AppLogger.i("MainActivity", "Quick tile toggle: running=${EasyTierManager.isRunning}")
        if (EasyTierManager.isRunning || isRunning) stopEasyTier() else startEasyTier()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleQuickToggle()
    }

    override fun onResume() {
        super.onResume()
        appForeground = true
        // The QS tile can stop the tunnel while this activity is paused — resync on return
        // so the status card does not keep showing "Running" for a dead tunnel.
        // 启动还在半路（核心 JNI 未返回）时不能误判成「已停止」：那是异步启动的正常中间态。
        val startingUp = when (netLifecycle.state.value) {
            is NetState.CheckingNetwork,
            is NetState.WaitingNetwork,
            is NetState.CheckingVpn,
            is NetState.WaitingVpnPermission,
            is NetState.StartingCore,
            is NetState.Connecting,
            is NetState.EstablishingTun -> true
            else -> false
        }
        if (isRunning && !startingUp && !EasyTierManager.isRunning) {
            isRunning = false
            stopPolling()
            myNodeItem = null
            peerItems = emptyList()
            updateConnectionState(ConnectionStatus.STOPPED)
        } else if (isRunning) {
            // 回到前台：立即刷新一次，并让轮询恢复前台节奏（省电模式下也如此）
            startPolling()
        }
    }

    override fun onPause() {
        super.onPause()
        // 省电模式只在后台/熄屏时降频到 60s；循环继续跑，只是节奏变慢
        appForeground = false
    }

    private fun startPolling() {
        pollingJob?.cancel()
        pollingJob = lifecycleScope.launch(Dispatchers.Main) {
            val poll = PeerPoll()
            while (isActive && this@MainActivity.isRunning) {
                // Tunnel stopped from outside (QS tile / system) — fold the UI to STOPPED.
                if (!EasyTierManager.isRunning) {
                    this@MainActivity.isRunning = false
                    myNodeItem = null
                    peerItems = emptyList()
                    updateConnectionState(ConnectionStatus.STOPPED)
                    break
                }
                val start = android.os.SystemClock.elapsedRealtime()
                poll.refreshPeerInfo()
                // 1s（严格档 2s）；省电模式 + 后台/熄屏时 60s，回到前台立刻恢复
                val interval = RuntimeTuning.pollIntervalMs(appForeground)
                val work = android.os.SystemClock.elapsedRealtime() - start
                delay(if (interval == 1000L) (interval - work).coerceAtLeast(100L) else interval)
            }
        }
    }

    /**
     * ConfigState 里的省电 / 内存档位 → 运行时调节。
     * 只在档位真正变化时重排轮询，避免每次输入都重启循环。
     */
    private fun syncRuntimeTuning() {
        val ps = configState.powerSaving
        val ml = configState.memoryLimit.ifEmpty { RuntimeTuning.MEMORY_STANDARD }
        if (ps == appliedPowerSaving && ml == appliedMemoryLimit) return
        appliedPowerSaving = ps
        appliedMemoryLimit = ml
        RuntimeTuning.setPowerSaving(this, ps)
        RuntimeTuning.setMemoryLimit(this, ml)   // 同时把日志条数/保留时长写进 AppLogger
        if (isRunning) startPolling()
        AppLogger.i("MainActivity", "RuntimeTuning: powerSaving=$ps memoryLimit=$ml")
    }

    private fun stopPolling() {
        pollingJob?.cancel()
        pollingJob = null
    }

    // ═══════════════════════════════════════════════
    //  Ping-based Real-Time Latency
    // ═══════════════════════════════════════════════

    /** Ping a virtual IP and return RTT in microseconds, or -1 on failure. */
    private fun pingPeer(ipCidr: String): Long {
        if (!EasyTierVpnService.isTunUp()) return -1L
        val cleanIp = ipCidr.split("/")[0]
        return try {
            val process = Runtime.getRuntime().exec("ping -c 1 -W 2 $cleanIp")
            val reader = BufferedReader(InputStreamReader(process.inputStream))
            val output = reader.readText()
            reader.close()
            val exitCode = process.waitFor()
            if (exitCode != 0) return -1L
            // Parse "time=XX.X ms" or "time=XX ms"
            val matcher = Regex("""time=([\d.]+)\s*ms""").find(output)
            if (matcher != null) {
                val ms = matcher.groupValues[1].toDouble()
                (ms * 1000).toLong() // microseconds
            } else -1L
        } catch (_: Exception) {
            -1L
        }
    }

    // ═══════════════════════════════════════════════
    //  Peer Info → Compose State
    // ═══════════════════════════════════════════════

    private suspend fun PeerPoll.refreshPeerInfo() {
        try {
            val infosJson = withContext(Dispatchers.IO) { EasyTierJNI.collectNetworkInfos(30) }
            val (local, newPeers) = withContext(Dispatchers.Default) {
                parsePeers(infosJson)
            }
            if (connectionState.status == ConnectionStatus.RUNNING || connectionState.status == ConnectionStatus.NO_TUN) {
                traffic.value = trafficModel.history.sample(android.os.SystemClock.elapsedRealtime(), counters)
            }
            myNodeItem = local
            // ── Ping all peers in parallel for real-time RTT ──
            // Replaces daemon's slow path_latency (5-10s update) with 1s-precision ping
            if (connectionState.status != ConnectionStatus.RUNNING || activeNoTun ||
                !EasyTierVpnService.isTunUp()
            ) {
                for (i in newPeers.indices) newPeers[i] = newPeers[i].copy(latencyUs = -1L)
            } else if (newPeers.isNotEmpty()) {
                try {
                    val pingResults = withContext(Dispatchers.IO) {
                        newPeers.map { peer -> async { peer.ip to pingPeer(peer.ip) } }
                            .awaitAll()
                            .toMap()
                    }
                    // Use indexed loop, not replaceAll { } — Java 8 List.replaceAll is a
                    // member method, which D8 desugars into ExternalSyntheticLambda.
                    // During incremental builds that class may not be in dex → crash.
                    // Indexed loop: no lambda, no desugaring, no crash.
                    for (i in newPeers.indices) {
                        val peer = newPeers[i]
                        val pingUs = pingResults[peer.ip] ?: -1L
                        if (pingUs > 0) newPeers[i] = peer.copy(latencyUs = pingUs)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    AppLogger.e("PingLatency", "ping failed, falling back to daemon latency", e)
                }
            }

            peerItems = newPeers
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            traffic.value = trafficModel.history.sample(android.os.SystemClock.elapsedRealtime(), emptyMap())
            AppLogger.e("MainActivity", "refreshPeerInfo error", t)
        }
    }

    private fun PeerPoll.parsePeers(json: String?): Pair<PeerInfoItem?, MutableList<PeerInfoItem>> {
        val map = json?.takeIf { it.isNotEmpty() }?.let { JSONObject(it).optJSONObject("map") }
        val now = android.os.SystemClock.elapsedRealtime()
        if (map == null || map.length() == 0) {
            counters = emptyMap()
            return null to mutableListOf()
        }
        val counters = HashMap<Int, Pair<Long, Long>>()
        return run {
            val dt = if (peerStatsTime > 0) (now - peerStatsTime).toDouble() / 1000.0 else 0.0
            val natNames = arrayOf("Unknown", "OpenInternet", "NoPAT", "FullCone", "Restricted",
                "PortRestricted", "Symmetric", "SymUdpFirewall", "SymEasyInc", "SymEasyDec")

            var newMyNode: PeerInfoItem? = null
            val newPeers = mutableListOf<PeerInfoItem>()
            val names = map.names()

            // Build peer_id → instance_name mapping from outer map keys
            // route.hostname is the system hostname (="localhost" on Android),
            // so we use the config's instance_name instead.
            val peerIdToName = mutableMapOf<Int, String>()
            if (names != null) {
                for (ni in 0 until names.length()) {
                    val k = names.getString(ni)
                    val n = map.getJSONObject(k)
                    val ni2 = n.myNodeInfo()
                    if (ni2 != null) {
                        val pid = ni2.peerId()
                        if (pid != 0) peerIdToName[pid] = k
                    }
                }
            }

            if (names != null) {
                for (ni in 0 until names.length()) {
                    val key = names.getString(ni)
                    val node = map.getJSONObject(key)
                    val nodeInfo = node.myNodeInfo()

                    // ── My Node Info ──
                    if (nodeInfo != null) {
                        newMyNode = buildMyNodePeerInfo(nodeInfo, node, natNames, dt)
                    }

                    // ── Peers ──
                    val routes = node.optJSONArray("routes")
                    val peers = node.optJSONArray("peers")
                    if (routes == null && peers == null) continue

                    val peerMap = HashMap<Int, JSONObject>()
                    if (peers != null) {
                        for (pi in 0 until peers.length()) {
                            val p = peers.getJSONObject(pi)
                            peerMap[p.peerId()] = p
                        }
                    }

                    val myIps = mutableSetOf<String>()
                    if (nodeInfo != null) {
                        val vip = nodeInfo.virtualIpv4()
                        val addrObj = vip?.optJSONObject("address")
                        val addrLong = addrObj?.optLong("addr", 0) ?: 0L
                        if (addrLong > 0) myIps.add(ipv4IntToString(addrLong))
                    }

                    if (routes != null) {
                        for (ri in 0 until routes.length()) {
                            val route = routes.getJSONObject(ri)
                            var hasCounters = false
                            val peerId = route.peerId()
                            val ipv4Obj = route.optJSONObject("ipv4_addr") ?: route.optJSONObject("ipv4Addr")

                            var peerIp = ""
                            if (ipv4Obj != null) {
                                val addrObj = ipv4Obj.optJSONObject("address")
                                val addrLong = addrObj?.optLong("addr", 0) ?: 0L
                                if (addrLong > 0) {
                                    val ip = ipv4IntToString(addrLong)
                                    if (myIps.contains(ip)) continue
                                    peerIp = "$ip/${ipv4Obj.networkLength()}"
                                }
                            }

                            val hostname = peerIdToName[peerId] ?: route.optString("hostname", "?")
                            val version = route.optString("version", "?")
                            val pathLatencyUs = route.optLong("path_latency", route.optLong("pathLatency", 0L)) * 1000L

                            val peerObj = peerMap[peerId]
                            var protocol = "?"
                            var latencyUs = pathLatencyUs  // fallback when no conn stats
                            var lossRate = 0.0
                            var rx = 0L; var tx = 0L
                            var hasDirectTunnel = false
                            var p2pProtocol = ""

                            if (peerObj != null) {
                                val conns = peerObj.optJSONArray("conns")
                                if (conns != null && conns.length() > 0) {
                                    for (ci in 0 until conns.length()) {
                                        val conn = conns.getJSONObject(ci)
                                        val tunnel = conn.optJSONObject("tunnel")
                                        if (ci == 0) {
                                            // tunnel_type 是**字符串**字段（common.proto:239），
                                            // 核心填 "udp"/"tcp"，不是枚举，直接读没问题
                                            protocol = tunnel?.tunnelType().orEmpty().ifEmpty { "?" }
                                        }
                                        // 丢包率：取所有连接里的最大值。只读第 0 条时，那条连接
                                        // 若已关闭或非活跃，loss_rate 恒为 0，界面上丢包永远 0.0%
                                        val thisLoss = conn.optDouble("loss_rate", conn.optDouble("lossRate", 0.0))
                                        if (thisLoss > lossRate) lossRate = thisLoss
                                        // Detect direct tunnels during first pass — avoids re-scanning conns
                                        // Only UDP is P2P; TCP is relay (EasyTier convention)
                                        if (tunnel != null) {
                                            val tt = tunnel.tunnelType()
                                            if (tt == "udp") {
                                                hasDirectTunnel = true
                                                p2pProtocol = "UDP"
                                            } else if (tt == "tcp" && p2pProtocol.isEmpty()) {
                                                p2pProtocol = "TCP"
                                            }
                                        }
                                        val stats = conn.optJSONObject("stats")
                                        if (stats != null) {
                                            // First conn's latency overrides route path_latency
                                            // Try multiple field names across different nesting levels
                                            if (ci == 0) {
                                                var slat = stats.statLong("latency_us", "latencyUs")
                                                if (slat <= 0L) slat = stats.statLong("rtt_us", "rttUs")
                                                if (slat <= 0L) slat = stats.statLong("latest_rtt_us", "latestRttUs")
                                                if (slat <= 0L) slat = stats.statLong("avg_rtt_us", "avgRttUs")
                                                if (slat <= 0L) slat = conn.optLong("rtt", 0L) * 1000L
                                                if (slat <= 0L) slat = conn.optLong("latency", 0L) * 1000L
                                                if (slat <= 0L) slat = conn.statLong("latest_rtt_us", "latestRttUs")
                                                if (slat <= 0L && tunnel != null) {
                                                    slat = tunnel.statLong("rtt_us", "rttUs")
                                                    if (slat <= 0L) slat = tunnel.optLong("rtt", 0L) * 1000L
                                                }
                                                if (slat > 0L) latencyUs = slat
                                            }
                                            hasCounters = hasCounters || stats.has("rx_bytes") || stats.has("rxBytes") ||
                                                stats.has("tx_bytes") || stats.has("txBytes")
                                            rx += stats.statLong("rx_bytes", "rxBytes")
                                            tx += stats.statLong("tx_bytes", "txBytes")
                                        }
                                    }
                                }
                                // Override protocol with P2P-specific label when direct tunnel found
                                if (p2pProtocol.isNotEmpty()) protocol = p2pProtocol
                            }

                            var downSpeed = ""; var upSpeed = ""
                            if (dt > 0.25) {
                                val prev = prevPeerStats[peerId]
                                if (prev != null) {
                                    val rxDelta = rx - prev.first
                                    val txDelta = tx - prev.second
                                    if (rxDelta >= 0 && txDelta >= 0) {
                                        // Exponential moving average: alpha=0.25 — smooths jumps
                                        // while still being responsive within ~2s
                                        val rawRx = (rxDelta / dt).toFloat()
                                        val rawTx = (txDelta / dt).toFloat()
                                        val sm = smoothedSpeeds[peerId] ?: Pair(rawRx, rawTx)
                                        val sr = sm.first * 0.75f + rawRx * 0.25f
                                        val st = sm.second * 0.75f + rawTx * 0.25f
                                        smoothedSpeeds[peerId] = Pair(sr, st)
                                        downSpeed = formatSpeed(sr.toLong())
                                        upSpeed = formatSpeed(st.toLong())
                                    }
                                } else {
                                    // First sample — initialize smoothed value directly
                                    // so first display isn't 0
                                    val rawRx = rx / dt
                                    val rawTx = tx / dt
                                    smoothedSpeeds[peerId] = Pair(rawRx.toFloat(), rawTx.toFloat())
                                    downSpeed = formatSpeed(rawRx.toLong())
                                    upSpeed = formatSpeed(rawTx.toLong())
                                }
                            }
                            val totals = Pair(rx, tx)
                            prevPeerStats[peerId] = totals
                            if (hasCounters) counters[peerId] = totals

                            val cost = route.optInt("cost", 0)

                            // ── Detect P2P ──
                            // Primary: directly_connected_conns (authoritative, set by PeerManager)
                            val directlyConnected = peerObj?.optJSONArray("directly_connected_conns")
                                ?: peerObj?.optJSONArray("directlyConnectedConns")
                            var peerHasDirectP2P = directlyConnected != null && directlyConnected.length() > 0
                            // Fallback: any UDP/TCP tunnel = direct connection (already scanned above)
                            if (!peerHasDirectP2P && hasDirectTunnel && cost > 0) {
                                peerHasDirectP2P = true
                            }

                            val isRelayed = !peerHasDirectP2P && cost > 0

                            val routeCostLabel = when {
                                cost == 0 -> tr("本机", "Local")
                                peerHasDirectP2P -> ""
                                else -> "relay"
                            }

                            // NAT 类型来自 route.stun_info.udp_nat_type（枚举 → 字符串）
                            val natType = parseNatType(route.stunInfo(), natNames)

                            newPeers.add(PeerInfoItem(
                                isSelf = false,
                                ip = peerIp,
                                hostname = hostname,
                                version = version,
                                protocol = if (routeCostLabel.isEmpty()) protocol else routeCostLabel,
                                latencyUs = latencyUs,
                                lossRate = lossRate * 100.0,
                                rxBytes = rx,
                                txBytes = tx,
                                rxSpeed = downSpeed,
                                txSpeed = upSpeed,
                                natType = natType,
                                peerId = peerId,
                                isRelayed = isRelayed
                            ))
                        }
                    }
                }
            }

            // Clean up stale peer stats for disconnected peers
            val currentPeerIds = newPeers.map { it.peerId }.toSet()
            prevPeerStats.keys.removeAll { it !in currentPeerIds }
            smoothedSpeeds.keys.removeAll { it !in currentPeerIds }

            this.counters = counters
            peerStatsTime = now
            newMyNode to newPeers
        }
    }

    /**
     * 解析 NAT 类型。
     *
     * proto 里 `StunInfo.udp_nat_type` 是 **NatType 枚举**，pbjson 把它序列化成
     * **字符串**（"OpenInternet"/"FullCone"/"PortRestricted"/"Symmetric"…，
     * 见生成的 common.serde.rs）。早先这里按 `optInt` 读整数 → 永远拿到默认 0
     * → 界面 NAT 列恒为 "Unknown"（用户报的「NAT 不显示」就是这个）。
     *
     * 兼容当前核心的枚举名和旧数据中的整数。
     */
    private fun parseNatType(stunInfo: JSONObject?, natNames: Array<String>): String {
        if (stunInfo == null) return ""
        val raw = stunInfo.opt("udp_nat_type") ?: stunInfo.opt("udpNatType") ?: return ""
        if (raw is String) {
            val name = raw.trim()
            if (name.isEmpty()) return ""
            // 枚举名与本地显示表同名，大小写不敏感匹配后统一用本地写法
            return natNames.firstOrNull { it.equals(name, ignoreCase = true) } ?: name
        }
        val idx = (raw as? Number)?.toInt() ?: return ""
        return natNames.getOrNull(idx) ?: ""
    }

    /** Build PeerInfoItem for "my node" from JSON */
    private fun PeerPoll.buildMyNodePeerInfo(
        nodeInfo: JSONObject, node: JSONObject, natNames: Array<String>, dt: Double
    ): PeerInfoItem {
        val vip = nodeInfo.virtualIpv4()
        var vipStr = "?"
        if (vip != null) {
            val addrObj = vip.optJSONObject("address")
            val addrLong = addrObj?.optLong("addr", 0) ?: 0L
            if (addrLong > 0) vipStr = "${ipv4IntToString(addrLong)}/${vip.networkLength()}"
        }

        val peerId = nodeInfo.peerId()
        val hostname = nodeInfo.optString("hostname", "?")
        val version = nodeInfo.optString("version", "?")
        val stunInfo = nodeInfo.stunInfo()
        val natStr = parseNatType(stunInfo, natNames)

        var totalTx = 0L; var totalRx = 0L
        for ((_, v) in prevPeerStats) { totalTx += v.second; totalRx += v.first }
        val txRaw = totalTx / dt
        val rxRaw = totalRx / dt
        smoothedTotalTx = smoothedTotalTx * 0.75f + txRaw.toFloat() * 0.25f
        smoothedTotalRx = smoothedTotalRx * 0.75f + rxRaw.toFloat() * 0.25f
        val txRate = if (dt > 0.25) formatSpeed(smoothedTotalTx.toLong()) else ""
        val rxRate = if (dt > 0.25) formatSpeed(smoothedTotalRx.toLong()) else ""

        return PeerInfoItem(
            isSelf = true,
            ip = vipStr,
            hostname = hostname,
            version = version,
            protocol = "",
            latencyUs = 0,
            lossRate = 0.0,
            rxBytes = totalRx,
            txBytes = totalTx,
            rxSpeed = rxRate,
            txSpeed = txRate,
            natType = natStr,
            peerId = peerId,
            isRelayed = false
        )
    }

    // ═══════════════════════════════════════════════
    //  Activity Result
    // ═══════════════════════════════════════════════

    @Deprecated("Deprecated for API 34, keeping for minSdk 23 compat")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQUEST_EDIT_CONFIG) {
            if (resultCode == RESULT_OK && data != null) {
                val selected = data.getStringExtra(ConfigEditActivity.EXTRA_CONFIG_NAME)
                if (selected != null) {
                    loadConfig(selected)
                }
            }
            return
        }

        if (requestCode == REQUEST_IMPORT_TOML && resultCode == RESULT_OK && data?.data != null) {
            handleTomlImport(data.data!!)
            return
        }

        if (requestCode == REQUEST_EXPORT_TOML) {
            val toml = pendingExportToml
            pendingExportToml = null
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null && toml != null) {
                val err = TomlFileExport.write(this, uri, toml)
                if (err == null) {
                    AppLogger.i("MainActivity", "Config exported: $uri")
                    Toast.makeText(
                        this,
                        tr("已导出 .toml 文件", ".toml file exported"),
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    Toast.makeText(
                        this,
                        tr("导出失败: $err", "Export failed: $err"),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            return
        }

        super.onActivityResult(requestCode, resultCode, data)
    }

    // ═══════════════════════════════════════════════
    //  TOML Import
    // ═══════════════════════════════════════════════

    private fun handleTomlImport(uri: Uri) {
        try {
            val cursor = contentResolver.query(uri, null, null, null, null)
            val fileName = cursor?.use {
                val nameIdx = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIdx >= 0 && it.moveToFirst()) it.getString(nameIdx) else "unknown.toml"
            } ?: "unknown.toml"

            val inputStream = contentResolver.openInputStream(uri) ?: run {
                Toast.makeText(this, tr("无法打开文件", "Cannot open file"), Toast.LENGTH_SHORT).show()
                return
            }
            val text = inputStream.bufferedReader().use { it.readText() }

            // Lenient parse: any text that contains *something* usable imports fine.
            val result = TomlUtils.parseLenient(text)
            if (!result.recognized) {
                AppLogger.w("MainActivity", "TOML import: nothing recognized in $fileName")
                // 玻璃提示弹窗（原来 android.app.AlertDialog）；「好的」= 关掉弹窗。
                importNotice = ImportNotice(
                    title = tr("无法识别的格式", "Unrecognized format"),
                    message = importFailureMessage(fileName, result)
                )
                return
            }

            configState = result.state
            val autoName = fileName.removeSuffix(".toml").removeSuffix(".TOML")
                .removeSuffix(".json").removeSuffix(".txt")
                .replace(Regex("[/\\\\:*?\"<>|]"), "_").take(64)
            saveConfig(autoName)
            AppLogger.i("MainActivity",
                "TOML import OK: $fileName nodes=${result.nodesFound} fields=${result.fieldsFound.size}")
            showImportReportDialog(fileName, autoName, result)
        } catch (t: Throwable) {
            AppLogger.e("MainActivity", "TOML import error", t)
            Toast.makeText(this, tr("导入错误: ${t.message}", "Import error: ${t.message}"),
                Toast.LENGTH_LONG).show()
        }
    }

    /** Result dialog: what was recognized, plus any warnings. */
    private fun showImportReportDialog(fileName: String, savedAs: String, r: ImportResult) {
        val sb = StringBuilder()
        sb.append(if (langZh) "已导入并保存: $savedAs\n\n" else "Imported & saved: $savedAs\n\n")
        sb.append(if (langZh)
            "识别到 ${r.nodesFound} 个节点、${r.fieldsFound.size} 个字段\n"
        else
            "Found ${r.nodesFound} node(s) and ${r.fieldsFound.size} field(s)\n")
        if (r.fieldsFound.isNotEmpty()) {
            sb.append(if (langZh) "字段: " else "Fields: ")
            sb.append(r.fieldsFound.joinToString(if (langZh) "、" else ", "))
            sb.append('\n')
        }
        if (r.warnings.isNotEmpty()) {
            sb.append(if (langZh) "\n提示:\n" else "\nNotes:\n")
            r.warnings.forEach { sb.append("• ").append(it).append('\n') }
        }
        importNotice = ImportNotice(
            title = tr("导入结果", "Import result"),
            message = sb.toString().trim()
        )
    }

    private fun importFailureMessage(fileName: String, r: ImportResult): String {
        val sb = StringBuilder()
        sb.append(if (langZh)
            "没能从「$fileName」中提取到任何配置信息。\n"
        else
            "Could not extract any config from \"$fileName\".\n")
        if (r.warnings.isNotEmpty()) {
            sb.append(if (langZh) "\n提示:\n" else "\nNotes:\n")
            r.warnings.forEach { sb.append("• ").append(it).append('\n') }
        }
        return sb.toString().trim()
    }

    private fun tr(zh: String, en: String): String = if (langZh) zh else en

    private fun toggleLanguage() {
        langZh = !langZh
        getSharedPreferences(PREFS_LANG, MODE_PRIVATE).edit().putBoolean("lang_zh", langZh).apply()
        Toast.makeText(this, if (langZh) "\u5df2\u5207\u6362\u4e3a\u4e2d\u6587" else "Switched to English",
            Toast.LENGTH_SHORT).show()
        AppLogger.i("MainActivity", "Language switched: ${if (langZh) "zh" else "en"}")
    }

    private fun toggleTheme() {
        isDarkTheme = !isDarkTheme
        dynamicColor = false
        getSharedPreferences(PREFS_THEME, MODE_PRIVATE).edit()
            .putBoolean("dark_theme", isDarkTheme)
            .putBoolean("dynamic_color", false).apply()
        AppLogger.i("MainActivity", "Theme switched: ${if (isDarkTheme) "dark" else "light"}")
    }

    // ═══════════════════════════════════════════════
    //  Config Server (from remote URL)
    // ═══════════════════════════════════════════════

    private fun promptConfigServer() {
        // 外观统一走 Compose 的 ConfigServerDialog（HmDialog 外壳），
        // 输入框 + 「获取」「取消」的行为与原 AlertDialog 一致。
        configServerVisible = true
    }

    private fun fetchConfigFromServer(url: String) {
        // ── 加固 1：只接受 https ──
        // 配置里有网络密钥和节点密码，明文 HTTP 可被中间人整包替换，把人导向自己的中继。
        // 也顺手挡掉 file:// / jar:// 这类非 HTTP schema。
        if (!url.startsWith("https://")) {
            Toast.makeText(
                this,
                tr("请使用 https:// 开头的地址", "URL must start with https://"),
                Toast.LENGTH_LONG
            ).show()
            return
        }
        Toast.makeText(this, tr("正在获取…", "Fetching…"), Toast.LENGTH_SHORT).show()
        lifecycleScope.launch(Dispatchers.IO) {
            var active: java.net.HttpURLConnection? = null
            try {
                // ── 加固 2：手动跟重定向，最多 3 跳，每跳都必须仍是 https ──
                // 不用可空 var 做主体：Kotlin 的智能转换对可空 var 字段不生效，
                // 全程用局部非空引用。
                var current = url
                var hop = 0
                while (true) {
                    active?.disconnect()
                    val conn = (java.net.URL(current).openConnection() as java.net.HttpURLConnection).apply {
                        connectTimeout = 10_000
                        readTimeout = 10_000
                        instanceFollowRedirects = false
                    }
                    active = conn

                    val code = conn.responseCode
                    if (code in 300..399) {
                        val loc = conn.getHeaderField("Location").orEmpty()
                        if (loc.isBlank()) throw java.io.IOException("redirect without Location")
                        val next = when {
                            loc.startsWith("https://") -> loc
                            loc.startsWith("http://") ->
                                throw java.io.IOException("refused https->http downgrade")
                            else -> java.net.URL(java.net.URL(current), loc).toString()
                        }
                        if (!next.startsWith("https://")) {
                            throw java.io.IOException("non-https redirect target")
                        }
                        current = next
                        hop++
                        if (hop > 3) throw java.io.IOException("too many redirects")
                        continue
                    }
                    if (code !in 200..299) throw java.io.IOException("HTTP $code")

                    // ── 加固 3：响应体上限 2MB，流式累计 ──
                    // 原来 readText() 无上限，恶意/异常服务器返回超大响应会直接 OOM。
                    val maxBytes = 2 * 1024 * 1024
                    val text = conn.inputStream.use { input ->
                        val out = java.io.ByteArrayOutputStream(16 * 1024)
                        val buf = ByteArray(8 * 1024)
                        var total = 0
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > maxBytes) throw java.io.IOException("response exceeds 2MB")
                            out.write(buf, 0, n)
                        }
                        out.toByteArray().toString(Charsets.UTF_8)
                    }
                    // 成功分支：解析 + 落盘 + 提示（日志里 URL 截断，避免 query 里的 token 外泄）
                    withContext(Dispatchers.Main) {
                        configState = TomlUtils.jsonToConfigState(TomlUtils.parseTomlToJson(text))
                        saveConfig(currentConfigName)
                        Toast.makeText(
                            this@MainActivity,
                            tr("配置已加载", "Config loaded"),
                            Toast.LENGTH_SHORT
                        ).show()
                        // ── 加固 4：URL 截断后再入日志 ──
                        AppLogger.i("MainActivity", "Config loaded from server: ${url.take(48)}")
                    }
                    break
                }
            } catch (t: Throwable) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        this@MainActivity,
                        tr("获取失败: ${t.message}", "Failed: ${t.message}"),
                        Toast.LENGTH_LONG
                    ).show()
                    AppLogger.e("MainActivity", "Config server fetch error", t)
                }
            } finally {
                runCatching { active?.disconnect() }
            }
        }
    }

    // ═══════════════════════════════════════════════
    //  Dialogs
    //  配置管理器 / 新建 / 删除确认 / 配置服务器 → ui/ConfigDialogs.kt（玻璃壳）
    //  日志 → setContent 内的乳白玻璃面板
    //  导入结果 / 无法识别 → importNotice + 玻璃提示弹窗
    // ═══════════════════════════════════════════════

    // ═══════════════════════════════════════════════
    //  Helpers
    // ═══════════════════════════════════════════════

    private fun formatSpeed(bytesPerSec: Long): String = when {
        bytesPerSec >= 1_000_000_000 -> "%.2f GB".format(bytesPerSec / 1_000_000_000.0)
        bytesPerSec >= 1_000_000 -> "%.1f MB".format(bytesPerSec / 1_000_000.0)
        bytesPerSec >= 1_000 -> "%.1f KB".format(bytesPerSec / 1_000.0)
        bytesPerSec >= 0 -> "${bytesPerSec} B"
        else -> "?"
    }
}

/**
 * 导入提示弹窗内容（玻璃提示框的数据）：标题 + 正文。
 * 只是把原来 `AlertDialog.Builder(...).setTitle().setMessage()` 的两段文案搬到状态里，
 * 显隐与回调整体由 MainActivity 控制。
 */
private data class ImportNotice(val title: String, val message: String)
