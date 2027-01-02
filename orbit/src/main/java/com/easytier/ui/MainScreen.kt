package com.easytier.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material.icons.outlined.Notes
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Article
import androidx.compose.material.icons.rounded.Notes
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import android.graphics.Bitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.easytier.ui.glass.GlassRadius
import com.easytier.AppLogger
import com.easytier.ui.glass.GlassTheme
import com.easytier.ui.glass.LocalGlassBoost
import com.easytier.ui.glass.components.GlassSurface
import com.easytier.ui.glass.orbitGlassCard
import com.easytier.ui.glass.components.glassPress
import com.easytier.ui.glass.GlassMotion
import com.easytier.ui.glass.components.milkyGlass
import com.easytier.ui.glass.GlassSize
import com.easytier.ui.glass.effects.GlassSky
import com.easytier.ui.glass.effects.glassSurface
import com.easytier.ui.glass.glassColors
import com.easytier.ui.glass.rememberGlassLevel
import com.easytier.ui.glass.glassShape
import com.easytier.ui.theme.motionMs
import com.easytier.ui.theme.*
import com.easytier.jni.EasyTierManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.core.content.FileProvider
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import java.io.File
import com.easytier.ui.glass.GlassTier
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.compose.runtime.mutableIntStateOf

private enum class Tab { STATUS, CONFIG, LOGS, MORE }

/** Settings sub-pages, pushed onto a small back stack (never exits the app). */
private enum class SettingsPage { GENERAL, PERMISSIONS, THEME, ABOUT, PRIVACY, LICENSES }

// ═══════════════════════════════════════════════════
//  MainScreen — 3-tab layout with bottom navigation
// ═══════════════════════════════════════════════════

@Composable
fun MainScreen(
    connectionState: ConnectionButtonState,
    onToggleConnection: () -> Unit,
    config: ConfigState,
    onConfigChange: (ConfigState) -> Unit,
    currentConfigName: String,
    langZh: Boolean,
    onConfigNameClick: () -> Unit,
    onSaveConfig: () -> Unit,
    onAutoSaveConfig: () -> Unit = {},
    onManageConfigs: () -> Unit,
    onImportToml: () -> Unit,
    onExportToml: () -> Unit,
    onDeleteConfig: () -> Unit,
    myNodeItem: PeerInfoItem?,
    peerItems: List<PeerInfoItem>,
    traffic: State<FloatArray>,
    onConfigServer: () -> Unit,
    onToggleLanguage: () -> Unit,
    onLaunchConfigEditor: () -> Unit,
    // Kept for caller compatibility: the log entry now lives in Settings → View Logs,
    // which switches to the Logs tab instead of opening a dialog.
    @Suppress("UNUSED_PARAMETER") onViewLogs: () -> Unit,
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit,
    dynamicColor: Boolean,
    onToggleDynamic: () -> Unit,
    connectionStartTime: Long = 0L,
    modifier: Modifier = Modifier
) {
    val colors = currentColors()

    // ── Update check state（提升到 MainScreen，启动检查与关于页手动检查共用）──
    // 之前 updateInfo / updateDialogVisible 住在 AboutPage 内部：一进关于页就重置，
    // 启动时的静默检查也没地方放。现在两者都归这里，弹窗也只在 MainScreen 渲染一次。
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentVersion = remember { appVersionName(ctx) }
    var updateInfo by remember { mutableStateOf<UpdateInfo?>(null) }
    var updateDialogVisible by remember { mutableStateOf(false) }
    var autoCheckUpdate by remember { mutableStateOf(autoCheckUpdateEnabled(ctx)) }

    // ── 隐私政策在线版本：启动后比对内容 hash，变了才提示 ──
    var privacyUpdateVisible by remember { mutableStateOf(false) }
    /** true = 政策页是从「隐私政策已更新」弹窗进来的，底部多一个「已阅读并同意」 */
    var privacyAgreeMode by remember { mutableStateOf(false) }

    // 启动后 5s 静默检查一次：开关关闭就跳过；网络/解析失败一律静默忽略。
    LaunchedEffect(Unit) {
        delay(5_000)
        if (!autoCheckUpdateEnabled(ctx)) return@LaunchedEffect
        try {
            val info = withContext(Dispatchers.IO) { fetchLatestRelease(readUpdateChannel(ctx)) }
            if (isNewerVersion(info.tag, currentVersion)) {
                updateInfo = info
                updateDialogVisible = true
            }
        } catch (_: Exception) {
            // 静默：启动检查不因为网络问题打扰用户
        }
    }

    // 启动后 8s 拉一次 PRIVACY.md（与上面的 5s 更新检查错开），
    // hash 与「已同意版本」不同 → 弹「隐私政策已更新」；拉取失败静默。
    LaunchedEffect(Unit) {
        delay(8_000)
        if (!PrivacyMd.markCompared()) return@LaunchedEffect   // 本进程已比对过（Activity 重建）
        val fresh = withContext(Dispatchers.IO) { PrivacyMd.fetch() } ?: return@LaunchedEffect
        PrivacyMd.saveCache(ctx, fresh)
        if (PrivacyMd.acceptedHash(ctx) != PrivacyMd.hashOf(fresh)) {
            privacyUpdateVisible = true
        }
    }

    // ── 在线二次元背景（阶段 8）──────────────────────────────────────────────
    // 模式持久化在 easytier_theme/bg_mode；图片走 BgImageRepository（HttpURLConnection +
    // 磁盘缓存 + 降采样），这里只管「什么时候加载、什么时候换」：
    //   模式变化 / 手动换一张 → 先用缓存最新一张上屏，再后台换新；失败保持现状。
    // 解码只在 IO 线程、只在 模式|换图|尺寸 变化时发生 —— 绘制阶段永远只画已有的 Bitmap。
    val bgTargetPx = remember(ctx) { bgTargetWidthPx(ctx) }
    var bgMode by remember { mutableStateOf(BgImageRepository.readMode(ctx)) }
    var bgBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var bgLoading by remember { mutableStateOf(false) }
    var bgRefreshKey by remember { mutableIntStateOf(0) }

    fun setBgMode(mode: BgMode) {
        if (mode == bgMode) return
        bgMode = mode
        BgImageRepository.writeMode(ctx, mode)
    }

    LaunchedEffect(bgMode, bgRefreshKey) {
        if (bgMode != BgMode.ONLINE) {
            val old = bgBitmap
            bgBitmap = null
            if (old != null) {
                delay(400)                        // 等玻璃采样层重绘完再释放
                runCatching { old.recycle() }
            }
            return@LaunchedEffect
        }
        // 1) 缓存先行：断网 / 端点全挂也有图，绝不留白
        if (bgBitmap == null) {
            withContext(Dispatchers.IO) { BgImageRepository.loadNewestCached(ctx, bgTargetPx) }
                ?.let { bgBitmap = it }
        }
        // 2) 后台换新（同样一张不重复落盘；失败就保留缓存图，没缓存就回退渐变）
        bgLoading = true
        val fresh = try {
            withContext(Dispatchers.IO) { BgImageRepository.downloadAndDecode(ctx, bgTargetPx) }
        } finally {
            bgLoading = false
        }
        if (fresh != null) {
            val old = bgBitmap
            if (old !== fresh) {
                bgBitmap = fresh
                if (old != null) {
                    delay(400)
                    runCatching { old.recycle() }
                }
            }
        }
    }

    var currentTab by remember { mutableStateOf(Tab.STATUS) }
    // Haze 背景采样状态：页面内容作为源，悬浮导航栏采样后模糊 —— iOS 26 液态玻璃的核心观感。
    val hazeState = rememberHazeState()
    // Sub-page stack: Settings → General → Permissions, About → Privacy Policy.
    val pageStack = remember { mutableStateListOf<SettingsPage>() }
    val subPage = pageStack.lastOrNull()
    // Direction of the last pageStack change: drives the enter/exit transition.
    var navForward by remember { mutableStateOf(true) }
    fun openPage(page: SettingsPage) {
        navForward = true
        pageStack.add(page)
    }
    fun closePage() {
        navForward = false
        if (pageStack.isNotEmpty()) pageStack.removeAt(pageStack.lastIndex)
    }

    // System back pops the settings stack (back to Settings / General), never exits.
    // Kept outside the animated content so a mid-transition press can't double-pop.
    BackHandler(enabled = pageStack.isNotEmpty()) { closePage() }

    // ── 液态玻璃上下文 ──
    // 只影响渲染层：质量档位沿用「设置 → Glass Showcase」里选过的值（没选过就按设备能力自动分级）。
    // GlassSky 画的东西就是玻璃采样源，所以在线图片也必须在**这个 Canvas 里**画（不能另起
    // 一层图片 Composable，否则玻璃采到的是渐变、屏幕上却是一张照片）。
    // 业务状态 / 网络 / 页面栈全部还在下面这个 Box 里，一行没动。
    val glassLevel = rememberGlassLevel()
    // 过渡时长：UNIVERSAL 自动压到 60%（≤200ms）。AnimatedContent 的 transitionSpec 不是
    // @Composable 作用域，所以在这里先取值、再在闭包里引用。
    val motion = LocalOrbitMotion.current
    val motionPageIn = motionMs(GlassMotion.Settings)
    val motionPageFade = motionMs(GlassMotion.Detail)
    val motionPageOut = motionMs(GlassMotion.Icon)
    val motionTabIn = motionMs(GlassMotion.Tab)
    val motionTabOut = motionMs(GlassMotion.Color)
    val density = androidx.compose.ui.platform.LocalDensity.current
    val pageLimit = with(density) { 64.dp.roundToPx() }
    val tabLimit = with(density) { 36.dp.roundToPx() }
    val darkBg = LocalIsDarkTheme.current

    // ── 底栏数据：顺序 = 视觉顺序，图标成对（未选中线性 / 选中填充），文案走原有 T() ──
    // navTabs 只做「下标 ↔ Tab 枚举」映射，pageStack / BackHandler / tab 过渡逻辑一行没动。
    val navTabs = remember { listOf(Tab.STATUS, Tab.CONFIG, Tab.LOGS, Tab.MORE) }
    val navItems = remember(langZh) {
        listOf(
            LiquidGlassNavItem(
                icon = Icons.Outlined.Dashboard,
                selectedIcon = Icons.Rounded.Dashboard,
                label = T("仪表盘", "Dashboard", langZh)
            ),
            LiquidGlassNavItem(
                icon = Icons.Outlined.Article,
                selectedIcon = Icons.Rounded.Article,
                label = T("配置", "Config", langZh)
            ),
            LiquidGlassNavItem(
                icon = Icons.Outlined.Notes,
                selectedIcon = Icons.Rounded.Notes,
                label = T("日志", "Logs", langZh)
            ),
            LiquidGlassNavItem(
                icon = Icons.Outlined.Settings,
                selectedIcon = Icons.Rounded.Settings,
                label = T("设置", "Settings", langZh)
            )
        )
    }
    val waves = if (motion == OrbitMotionMode.Full) {
        remember { mutableStateOf<LaunchWave?>(null) }
    } else null
    GlassTheme(level = glassLevel.value) {
        // 图片背景：填充更实 + 模糊更强（LocalGlassBoost），二级页底色按 LocalBgSurface 走。
        CompositionLocalProvider(
            LocalLaunchWave provides waves,
            LocalGlassBoost provides if (bgMode == BgMode.ONLINE) 1.55f else 1f,
            LocalBgSurface provides when {
                bgMode == BgMode.OFF -> BgSurface.FLAT
                bgMode == BgMode.ONLINE && bgBitmap != null -> BgSurface.IMAGE
                else -> BgSurface.GRADIENT
            }
        ) {
        GlassSky(
            modifier = Modifier.fillMaxSize(),
            colors = glassColors(),
            backdrop = { canvasSize ->
                // draw scope 里读 state：模式/换图时 Compose 会自动重绘这一层，
                // 玻璃采样（GlassBackdropSlice）跟着一起换，图片本身不参与逐帧动画。
                val bmp = bgBitmap
                when {
                    bgMode == BgMode.ONLINE && bmp != null ->
                        drawImageBackdrop(bmp, canvasSize, dark = darkBg)
                    bgMode == BgMode.OFF ->
                        drawRect(colors.bgMid, size = canvasSize)
                    else -> drawOrbitBackdrop(colors, canvasSize)
                }
            }
        ) {
            Box(
                // 背景继续铺满窗口。内容和悬浮栏共同避让系统栏、刘海及键盘，重叠区域只算一次。
                modifier = modifier.fillMaxSize().safeDrawingPadding()
            ) {
                Box(
                    modifier = Modifier
                        // 大屏收窄并居中：手机（<600dp）下 adaptiveContentWidth 原样返回，
                        // 表现与改动前完全一致；平板下宽度上限 1280dp（实测左右各留 252dp），
                        // 避免内容被拉成 1600dp 长行。
                        .adaptiveContentWidth()
                        .fillMaxSize()
                        .align(Alignment.TopCenter)
                        // Haze 采样源：导航栏的 hazeBlur 会把这一层（页面内容）模糊后铺在胶囊里。
                        // 只有玻璃模式下的导航栏会读它；UNIVERSAL 模式完全不碰。
                        .hazeSource(hazeState)
                        .padding(
                            start = 16.dp,
                            end = 16.dp,
                            top = 16.dp,
                            // 底部留白从「整块 padding」改成「内容内部留白」：
                            // 悬浮导航栏要采样到**真实内容**才能在胶囊里透出模糊，
                            // 如果这里整块 pad 掉，导航栏位置就是空白 → hazeBlur 采样到空气。
                            // 由各 Tab 的滚动容器自己加 bottom padding 避免最后一项被遮挡。
                            bottom = 0.dp
                        )
                ) {
                    // 二三级页进出转场：进入 = 新页从右滑入 + 淡入（it/4，260ms）；
                    // 返回 = 当前页向右滑出 + 淡出。同一套 HarmonyEasing，pageStack 逻辑不变。
                    AnimatedContent(
                        targetState = subPage,
                        transitionSpec = spec@{
                            if (motion == OrbitMotionMode.Off) {
                                return@spec (EnterTransition.None togetherWith ExitTransition.None).using(null)
                            }
                            if (motion == OrbitMotionMode.Reduced) {
                                return@spec (fadeIn(tween(120)) togetherWith fadeOut(tween(100))).using(null)
                            }
                            // 时长走 motionMs()：UNIVERSAL 下自动缩短到 60%（260 → 156ms）。
                            if (navForward) {
                                (slideInHorizontally(tween(motionPageIn, easing = HarmonyEasing)) { minOf(it / 4, pageLimit) } +
                                    fadeIn(tween(motionPageIn, easing = HarmonyEasing)))
                                    .togetherWith(fadeOut(tween(motionPageOut, easing = HarmonyEasing)))
                            } else {
                                fadeIn(tween(motionPageFade, easing = HarmonyEasing))
                                    .togetherWith(
                                        slideOutHorizontally(tween(motionTabIn, easing = HarmonyEasing)) { minOf(it / 4, pageLimit) } +
                                            fadeOut(tween(motionTabIn, easing = HarmonyEasing))
                                    )
                            }
                        },
                        label = "settingsPageTransition"
                    ) { page ->
                        if (page != null) {
                            when (page) {
                                SettingsPage.GENERAL -> GeneralPage(
                                    langZh = langZh,
                                    config = config,
                                    onConfigChange = onConfigChange,
                                    onConfigServer = onConfigServer,
                                    onRestartCore = onToggleConnection,
                                    onOpenPermissions = { openPage(SettingsPage.PERMISSIONS) },
                                    onBack = { closePage() }
                                )
                                SettingsPage.PERMISSIONS -> PermissionsPage(
                                    langZh = langZh,
                                    onBack = { closePage() }
                                )
                                SettingsPage.THEME -> ThemePage(
                                    langZh = langZh,
                                    isDarkTheme = isDarkTheme,
                                    dynamicColor = dynamicColor,
                                    onToggleTheme = onToggleTheme,
                                    onToggleDynamic = onToggleDynamic,
                                    bgMode = bgMode,
                                    onBgModeChange = { setBgMode(it) },
                                    bgBusy = bgLoading,
                                    onRefreshBg = { bgRefreshKey++ },
                                    onBack = { closePage() }
                                )
                                SettingsPage.ABOUT -> AboutPage(
                                    langZh = langZh,
                                    isConnected = connectionState.status == ConnectionStatus.RUNNING
                                            || connectionState.status == ConnectionStatus.NO_TUN,
                                    connectionStartTime = connectionStartTime,
                                    autoCheckUpdate = autoCheckUpdate,
                                    onAutoCheckUpdateChange = { enabled ->
                                        autoCheckUpdate = enabled
                                        setAutoCheckUpdateEnabled(ctx, enabled)
                                    },
                                    // 手动检查到新版本 → 同一条状态 + 同一个弹窗
                                    onNewVersionFound = { info ->
                                        updateInfo = info
                                        updateDialogVisible = true
                                    },
                                    onBack = { closePage() },
                                    onOpenPrivacy = { openPage(SettingsPage.PRIVACY) }
                                    , onOpenLicenses = { openPage(SettingsPage.LICENSES) }
                                )
                                SettingsPage.PRIVACY -> PrivacyDocPage(
                                    langZh = langZh,
                                    forced = false,
                                    // 从「隐私政策已更新」弹窗进来时底部才给「已阅读并同意」
                                    showAgree = privacyAgreeMode,
                                    onAccept = {
                                        privacyAgreeMode = false
                                        closePage()
                                    },
                                    onDecline = {
                                        privacyAgreeMode = false
                                        closePage()
                                    },
                                    onBack = {
                                        privacyAgreeMode = false
                                        closePage()
                                    }
                                )
                                SettingsPage.LICENSES -> LicensesPage(
                                    langZh = langZh,
                                    onBack = { closePage() }
                                )
                            }
                        } else {
                            AnimatedContent(
                                targetState = currentTab,
                                transitionSpec = spec@{
                                    if (motion == OrbitMotionMode.Off) {
                                        return@spec (EnterTransition.None togetherWith ExitTransition.None).using(null)
                                    }
                                    if (motion == OrbitMotionMode.Reduced) {
                                        return@spec (fadeIn(tween(120)) togetherWith fadeOut(tween(100))).using(null)
                                    }
                                    // tab 间切换：轻微淡入 + 位移，220ms / HarmonyEasing（≤260ms）。
                                    // 方向随 tab 序号：往右的 tab 从右侧进、向左退出，反之镜像。
                                    val forward = targetState.ordinal >= initialState.ordinal
                                    val dir = if (forward) 1 else -1
                                    (
                                        fadeIn(tween(motionTabIn, easing = HarmonyEasing)) +
                                            slideInHorizontally(tween(motionTabIn, easing = HarmonyEasing)) { minOf(it / 8, tabLimit) * dir }
                                        ).togetherWith(
                                        fadeOut(tween(motionTabOut, easing = HarmonyEasing)) +
                                            slideOutHorizontally(tween(motionTabOut, easing = HarmonyEasing)) { -minOf(it / 12, tabLimit / 2) * dir }
                                    )
                                },
                                label = "tabTransition"
                            ) { tab ->
                            when (tab) {
                                Tab.STATUS -> StatusTab(
                                traffic = traffic,
                                connectionState = connectionState,
                                onToggleConnection = onToggleConnection,
                                myNodeItem = myNodeItem,
                                peerItems = peerItems,
                                langZh = langZh,
                                connectionStartTime = connectionStartTime,
                                networkName = config.networkName.ifBlank { currentConfigName }
                            )
                            Tab.CONFIG -> ConfigTab(
                                config = config,
                                onConfigChange = onConfigChange,
                                currentConfigName = currentConfigName,
                                langZh = langZh,
                                connectionStatus = connectionState.status,
                                onConfigNameClick = onConfigNameClick,
                                onSaveConfig = onSaveConfig,
                                onAutoSaveConfig = onAutoSaveConfig,
                                onManageConfigs = onManageConfigs,
                                onImportToml = onImportToml,
                                onExportToml = onExportToml,
                                onDeleteConfig = onDeleteConfig,
                                onLaunchConfigEditor = onLaunchConfigEditor,
                                onApplyConfig = {
                                    onToggleConnection()
                                    currentTab = Tab.STATUS
                                },
                                onStopService = onToggleConnection
                            )
                            Tab.MORE -> MoreTab(
                                langZh = langZh,
                                onToggleLanguage = onToggleLanguage,
                                isDarkTheme = isDarkTheme,
                                dynamicColor = dynamicColor,
                                onNavigateToGeneral = { openPage(SettingsPage.GENERAL) },
                                onNavigateToTheme = { openPage(SettingsPage.THEME) },
                                onNavigateToAbout = { openPage(SettingsPage.ABOUT) },
                                onConfigServer = onConfigServer,
                                onToggleConnection = onToggleConnection,
                                onOpenLogs = { currentTab = Tab.LOGS },
                                isConnected = connectionState.status == ConnectionStatus.RUNNING
                                        || connectionState.status == ConnectionStatus.NO_TUN,
                                connectionStartTime = connectionStartTime
                            )
                            Tab.LOGS -> LogsTab(langZh = langZh)
                            }
                            }
                        }
                    }
                }

                // Bottom Navigation（iOS 26 液态玻璃悬浮胶囊，组件见 LiquidGlassNavigationBar.kt）
                // Tab 数量 / 名称 / 顺序 / 点击语义 / pageStack 全部不变：这里只是把枚举映射成下标。
                if (subPage == null) {
                    LiquidGlassNavigationBar(
                        items = navItems,
                        selectedIndex = navTabs.indexOf(currentTab).coerceAtLeast(0),
                        onSelect = { index -> navTabs.getOrNull(index)?.let { currentTab = it } },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            // 大屏收窄：手机上 adaptiveNavBarWidth 返回 null，作用域不变；
                            // 平板/折叠屏收进 640dp 并靠 BottomCenter 居中。
                            .then(
                                adaptiveNavBarWidth()?.let { Modifier.widthIn(max = it) } ?: Modifier
                            ),
                        hazeState = hazeState
                    )
                }

                // ── 更新弹窗（唯一实例）──
                // 启动静默检查与关于页手动检查都写同一份 updateInfo/updateDialogVisible，
                // 所以弹窗放在最外层：不管用户当前在哪个 Tab / 二级页都能弹出来。
                UpdateDialog(
                    visible = updateDialogVisible,
                    info = updateInfo,
                    currentVersion = currentVersion,
                    langZh = langZh,
                    onDownloadApk = {
                        val info = updateInfo
                        val apkUrl = info?.apkUrl
                        if (info == null || apkUrl.isNullOrBlank()) {
                            Toast.makeText(
                                ctx,
                                T("该版本未提供 APK 资源", "No APK asset in this release", langZh),
                                Toast.LENGTH_LONG
                            ).show()
                        } else {
                            startApkDownload(ctx, apkUrl, info.tag, scope, langZh)
                        }
                    },
                    onOpenBrowser = {
                        val url = updateInfo?.htmlUrl
                        if (!url.isNullOrBlank()) {
                            try {
                                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            } catch (_: Exception) {
                                Toast.makeText(
                                    ctx,
                                    T("无法打开浏览器", "Cannot open browser", langZh),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    },
                    onDismiss = { updateDialogVisible = false }
                )

                // ── 隐私政策更新提示 ──
                // 启动 8s 拉取后 hash 与已同意版本不同才弹；「稍后」不写 hash，下次启动再提示。
                HmDialog(
                    visible = privacyUpdateVisible,
                    onDismiss = { privacyUpdateVisible = false },
                    title = T("隐私政策已更新", "Privacy Policy Updated", langZh),
                    maxWidth = 340.dp,
                    horizontalPadding = 20.dp
                ) {
                    Text(
                        text = T(
                            "我们更新了隐私政策，请查看最新内容。",
                            "We updated our privacy policy. Please review the latest version.",
                            langZh
                        ),
                        color = colors.textSecondary,
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )

                    HmDialogActionRow {
                        HmDialogPrimaryButton(
                            text = T("查看并同意", "Review & Agree", langZh),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                privacyUpdateVisible = false
                                privacyAgreeMode = true          // 政策页底部才会出现「已阅读并同意」
                                openPage(SettingsPage.PRIVACY)
                            }
                        )
                        HmDialogSecondaryButton(
                            text = T("稍后", "Later", langZh),
                            modifier = Modifier.weight(1f),
                            onClick = { privacyUpdateVisible = false }
                        )
                    }
                }
            }
            if (waves != null) LaunchWaveOverlay(waves)
        }
        } // end CompositionLocalProvider(LocalGlassBoost / LocalBgSurface)
    }
}

// ═══════════════════════════════════════════════════
//  Glass backdrop — 屏幕底色（同时也是悬浮玻璃的采样源）
// ═══════════════════════════════════════════════════

/**
 * APP 背景底图：竖直主题渐变 + 两团柔光。
 *
 * 与改造前那三个装饰 Box 完全等价（280/220dp 圆角方块 = 半径 140/110dp 的圆），
 * 改由 [GlassSky] 绘制 —— 这样悬浮玻璃采样/模糊到的就是屏幕上真实看到的那层背景，
 * 而且背景只画一次，不会每个玻璃件再叠一层模糊。
 */
/** 见上：`ConfigEditActivity` 复用同一套页面底色（internal 共享，行为不变）。 */
internal fun DrawScope.drawOrbitBackdrop(colors: AppColors, canvasSize: Size) {
    drawRect(
        brush = Brush.verticalGradient(
            listOf(colors.bgStart, colors.bgMid, colors.bgEnd),
            startY = 0f,
            endY = canvasSize.height
        ),
        size = canvasSize
    )
    // 右上柔光（原 TopEnd 280dp 圆角块 + offset(60, -80)）
    drawCircle(
        color = colors.glowColor,
        radius = 140.dp.toPx(),
        center = Offset(canvasSize.width - 80.dp.toPx(), 60.dp.toPx())
    )
    // 左下柔光（原 BottomStart 220dp 圆角块 + offset(-80, 160)）
    drawCircle(
        color = colors.glowColorDark,
        radius = 110.dp.toPx(),
        center = Offset(30.dp.toPx(), canvasSize.height + 50.dp.toPx())
    )
}

/**
 * 在线二次元图片背景：等效 `ContentScale.Crop` 的居中裁剪 + 一层主题蒙版。
 *
 * 为什么蒙版是必需项：随机二次元图色彩不可控（大面积白/亮粉），白字和白玻璃直接糊在
 * 一起。深色主题压暗 35%（默认值），浅色主题提亮 30% —— 前者保住白字与玻璃对比，
 * 后者把照片推亮好让深色文字站得住。
 *
 * 画在 [GlassSky] 的 Canvas 里（不是另开一层图片 Composable），所以玻璃采样源、
 * 屏幕上看到的像素是同一张图；这个函数只在模式/换图/size 变化时被调用，不参与逐帧动画。
 */
internal fun DrawScope.drawImageBackdrop(bmp: Bitmap, canvasSize: Size, dark: Boolean) {
    if (canvasSize.width <= 0f || canvasSize.height <= 0f) return
    val iw = bmp.width.toFloat()
    val ih = bmp.height.toFloat()
    if (iw <= 0f || ih <= 0f) return

    val scale = max(canvasSize.width / iw, canvasSize.height / ih)
    val dstW = (iw * scale).roundToInt()
    val dstH = (ih * scale).roundToInt()
    val dstX = ((canvasSize.width - dstW) / 2f).roundToInt()
    val dstY = ((canvasSize.height - dstH) / 2f).roundToInt()

    drawImage(
        image = bmp.asImageBitmap(),
        srcOffset = IntOffset.Zero,
        srcSize = IntSize(bmp.width, bmp.height),
        dstOffset = IntOffset(dstX, dstY),
        dstSize = IntSize(dstW, dstH),
        filterQuality = FilterQuality.Medium
    )
    drawRect(
        color = if (dark) Color.Black.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.30f),
        size = canvasSize
    )
}

// ═══════════════════════════════════════════════════
//  Logs Tab — live scrolling log view
// ═══════════════════════════════════════════════════

// ═══════════════════════════════════════════════════
//  Status Tab
// ═══════════════════════════════════════════════════

// ═══════════════════════════════════════════════════
//  Config Tab
// ═══════════════════════════════════════════════════

// ═══════════════════════════════════════════════════
//  Settings Tab (previously "More") — features, prefs & about
// ═══════════════════════════════════════════════════

/**
 * 设置列表统一的图标位：24dp 固定宽度的居中容器 + 12dp 间距。
 *
 * 为什么不用裸 Text(icon) 直接排：emoji / 符号的字形宽度各不相同（☁ 窄、🔋 宽、
 * 🛡 带变体选择符），裸 Text 会让每行图标宽度不一，右侧文字列随之错位。固定
 * 24dp 后所有行的 title / label 都从同一个 x 开始。
 */
val SettingsIconBoxSize = 24.dp
val SettingsIconGap = 12.dp

/**
 * 设置行左侧图标位（24dp 固定容器，保证所有行的文字起点精确对齐）。
 *
 * **接收 ImageVector 而不是字符串**：此前签名是 `icon: String?` + `Text(fontSize = 18.sp)`，
 * 于是 ☁ / ⚙ / A / ○ / ◇ / ▤ / ✦ 这些字符被当图标用 —— 字宽不一、描边无法统一、
 * 深浅色下粗细也不稳，是「图标看起来像拼凑」的主要来源。
 * 改成矢量图标后：尺寸固定 20dp（[AppIconSize.Row]）、线性风格统一、随主题自动取色。
 */
@Composable
fun SettingsRowIcon(
    icon: ImageVector,
    contentDescription: String? = null,
    tint: Color? = null
) {
    Box(
        modifier = Modifier.size(SettingsIconBoxSize),
        contentAlignment = Alignment.Center
    ) {
        AppIcon(
            icon = icon,
            contentDescription = contentDescription,
            size = AppIconSize.Row,
            tint = tint
        )
    }
}

/**
 * Settings list row: icon + title (+ optional subtitle) on the left,
 * current value and a chevron on the right.
 */
@Composable
fun SettingsNavRow(
    icon: ImageVector,
    title: String,
    colors: AppColors,
    subtitle: String? = null,
    value: String? = null,
    showChevron: Boolean = true,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            // 设置行卡：内容卡玻璃材质（高不透明填充 + 低强度薄雾/描边，无背景模糊）
            .orbitGlassCard(tier = GlassTier.SECONDARY)
            .glassPress(pressScale = GlassMotion.RowScale) { onClick() }
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SettingsRowIcon(icon)
            Spacer(Modifier.width(SettingsIconGap))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    title,
                    color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium
                )
                if (subtitle != null) {
                    Text(subtitle, color = colors.textTertiary, fontSize = 12.sp)
                }
            }
            if (value != null) {
                Text(value, color = colors.textSecondary, fontSize = 13.sp)
                Spacer(Modifier.width(6.dp))
            }
            if (showChevron) {
                // chevron 也用矢量图标：字符 "›" 在不同字体/字号下粗细与基线都不稳，
                // 和矢量图标并排时会露馅。
                AppIcon(
                    icon = Icons.Outlined.ChevronRight,
                    size = AppIconSize.Inline,
                    tint = colors.textTertiary
                )
            }
        }
    }
}

// ═══════════════════════════════════════════════════
//  AboutPage — full-screen about screen
// ═══════════════════════════════════════════════════

@Composable
fun AboutPage(
    langZh: Boolean,
    isConnected: Boolean = false,
    connectionStartTime: Long = 0L,
    autoCheckUpdate: Boolean = true,
    onAutoCheckUpdateChange: (Boolean) -> Unit = {},
    onNewVersionFound: (UpdateInfo) -> Unit = {},
    onBack: () -> Unit,
    onOpenPrivacy: () -> Unit = {},
    onOpenLicenses: () -> Unit = {}
) {
    val ctx = LocalContext.current
    val version: String = remember { appVersionName(ctx) }
    // 从运行中实例的 MyNodeInfo.version 读取真实核心版本，避免升级后显示旧值。
    // 实例没起来时拿不到，显示「未运行」而不是编一个数出来。
    var coreVersion by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        // 用 collectNetworkInfos 的 my_node_info.version，不依赖 RPC 服务就绪。
        // 不再用 isRunning 前置判断：那个标志在部分路径下会滞后，导致实例明明在跑
        // 却显示「核心未运行」。直接读，读不到才算没跑。
        // 最多试 3 次，覆盖「刚启动还没写进 collectNetworkInfos」的窗口。
        repeat(3) { attempt ->
            val v = withContext(Dispatchers.IO) {
                runCatching { EasyTierManager.getInstance().readCoreVersionBlocking() }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
            }
            if (v != null) {
                coreVersion = v
                return@LaunchedEffect
            }
            if (attempt < 2) kotlinx.coroutines.delay(700)
        }
    }
    val colors = currentColors()
    val glass = glassColors()
    val scrollState = rememberScrollState()

    // 手动检查的按钮状态留在本页；updateInfo / 弹窗状态在 MainScreen（启动检查共用）。
    var updateStatus by remember { mutableStateOf<String?>(null) }
    // 更新通道（开发版 / 稳定版）：本页选择、立即持久化，检查更新时按通道拉取。
    var updateChannel by remember { mutableStateOf(readUpdateChannel(ctx)) }
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // Live uptime ticker
    var uptimeText by remember { mutableStateOf("") }
    LaunchedEffect(isConnected, connectionStartTime) {
        if (!isConnected || connectionStartTime <= 0L) {
            uptimeText = ""
            return@LaunchedEffect
        }
        while (true) {
            val elapsed = System.currentTimeMillis() - connectionStartTime
            val secs = (elapsed / 1000) % 60
            val mins = (elapsed / 60000) % 60
            val hours = elapsed / 3600000
            uptimeText = if (hours > 0)
                String.format("%dh %dm %ds", hours, mins, secs)
            else
                String.format("%dm %ds", mins, secs)
            kotlinx.coroutines.delay(1000)
        }
    }

    // 顶栏是 overlay：内容 Column 占满整屏并在顶部让出 topBarHeight，
    // 滚动时内容从玻璃顶栏下面穿过。页面底色与二级设置页同一个 helper
    // （渐变背景时不透明，图片背景下半透明让壁纸透出）。返回/标题逻辑完全不变。
    val topBarHeight = 56.dp
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(settingsPageBackdrop(colors))
    ) {
        // Content
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp)
                .padding(top = topBarHeight + 8.dp, bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // About card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    // 关于页主卡片：内容卡玻璃材质（大圆角，低强度薄雾，无可读性损失）
                    .orbitGlassCard(tier = GlassTier.SECONDARY)
                    .padding(20.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Orbit",
                        color = colors.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        text = if (coreVersion != null) {
                            T("EasyTier 核心：$coreVersion", "EasyTier core: $coreVersion", langZh)
                        } else {
                            T("版本：核心未运行", "Version: core not running", langZh)
                        },
                        color = colors.textSecondary,
                        fontSize = 13.sp
                    )

                    Spacer(Modifier.height(16.dp))

                    Text(
                        text = T(
                            "Orbit 是 EasyTier 的独立第三方 Android 客户端，与 EasyTier 官方无隶属关系，也未获官方背书。",
                            "Orbit is an independent third-party Android client for EasyTier. It is neither affiliated with nor endorsed by EasyTier.",
                            langZh
                        ),
                        color = colors.textTertiary,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )

                    Spacer(Modifier.height(12.dp))

                    Text(
                        text = T(
                            "联系维护者或咨询隐私问题，请使用下方 Orbit 源码仓库的公开 Issues。未公布隐私邮箱或已确认的私密安全渠道。安全问题请先请求私下联系，切勿公开漏洞细节、配置或日志。",
                            "Contact maintainers about Orbit or privacy via public Issues in the source repository below. No privacy email or verified private security channel is listed. Ask for private contact before sharing details. Keep vulnerabilities, configurations and logs out of public posts.",
                            langZh
                        ),
                        color = colors.textTertiary,
                        fontSize = 13.sp
                    )

                    Spacer(Modifier.height(12.dp))

                    // Official EasyTier link
                    val linkShape = remember { glassShape(GlassRadius.sm) }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            // 品牌色底 + 玻璃薄雾/描边（与弹窗主按钮同一手法）。
                            // 底与描边共用同一个 shape，避免两者圆角不一致露边。
                            .background(colors.accentContainer.copy(alpha = 0.5f), linkShape)
                            .glassSurface(radius = GlassRadius.sm, shape = linkShape, intensity = 0.3f, paintFill = false)
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("◎ ", color = colors.accentLight, fontSize = 12.sp)
                            Text(
                                "github.com/EasyTier/EasyTier",
                                color = colors.accentLight,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    // User's fork link
                    val context = LocalContext.current
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            // 可点链接块：内容卡玻璃材质（与上面品牌链接块同一圆角/强度档）
                            .orbitGlassCard(tier = GlassTier.SUBTLE)
                            .glassPress(pressScale = GlassMotion.RowScale) {
                                val intent = android.content.Intent(
                                    android.content.Intent.ACTION_VIEW,
                                    android.net.Uri.parse("https://github.com/amelia4angela/orbit-easytier-android")
                                )
                                context.startActivity(intent)
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("◇ ", color = colors.accentLight, fontSize = 12.sp)
                            Text(
                                T("Orbit 源码 · amelia4angela/orbit-easytier-android", "Orbit source · amelia4angela/orbit-easytier-android", langZh),
                                color = colors.accentLight,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                textDecoration = TextDecoration.Underline
                            )
                        }
                    }

                    // 检查更新 + 自动检查更新 —— 合并成一张卡片：
                    // 点卡片主体 = 立即检查（checking / latest / error 反馈都在副行里），
                    // 右侧 HmSwitch = 自动检查（状态在 MainScreen，落盘 auto_check_update）。
                    Spacer(Modifier.height(10.dp))

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            // 检查更新行：内容卡玻璃材质（内嵌 HmSwitch，交互不变）
                            .orbitGlassCard(tier = GlassTier.SUBTLE)
                            .glassPress(!checking, GlassMotion.RowScale) {
                                checking = true
                                updateStatus = null
                                scope.launch {
                                    try {
                                        val info = withContext(Dispatchers.IO) { fetchLatestRelease(readUpdateChannel(ctx)) }
                                        if (isNewerVersion(info.tag, version)) {
                                            // 新版本 → 交给 MainScreen 的统一弹窗（release notes + 下载）
                                            onNewVersionFound(info)
                                        } else {
                                            updateStatus = "latest"
                                        }
                                    } catch (_: Exception) {
                                        // 稳定版通道在「还没有正式发布」时必然失败，给可操作的提示。
                                        updateStatus =
                                            if (readUpdateChannel(ctx) == CHANNEL_STABLE) "error_stable" else "error"
                                    }
                                    checking = false
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = T("检查更新", "Check Update", langZh),
                                    color = colors.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = when {
                                        checking -> T("正在检查更新…", "Checking…", langZh)
                                        updateStatus == "latest" ->
                                            T("✔ 已是最新版本 v$version", "✔ Latest version v$version", langZh)
                                        updateStatus == "error_stable" ->
                                            T("稳定版暂无正式发布，可切换到开发版", "No stable release yet — switch to Dev", langZh)
                                        updateStatus == "error" ->
                                            T("检查失败，请稍后重试（需可访问 GitHub）", "Check failed — retry later (GitHub must be reachable)", langZh)
                                        else -> T("当前版本 v$version · 点击检查", "Current v$version · tap to check", langZh)
                                    },
                                    color = when {
                                        updateStatus == "latest" && !checking -> colors.statusGood
                                        updateStatus == "error" && !checking -> colors.statusBad
                                        updateStatus == "error_stable" && !checking -> colors.textTertiary
                                        else -> colors.textTertiary
                                    },
                                    fontSize = 11.sp
                                )
                            }

                            Spacer(Modifier.width(10.dp))

                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                HmSwitch(
                                    checked = autoCheckUpdate,
                                    onCheckedChange = onAutoCheckUpdateChange,
                                    colors = colors
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = T("自动检查", "Auto", langZh),
                                    color = colors.textTertiary,
                                    fontSize = 10.sp
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(20.dp))

                    // ── 更新通道：开发版（含 prerelease）/ 稳定版（只认正式发布）──
                    HmDropdownField(
                        label = T("更新通道", "Update channel", langZh),
                        icon = Icons.Outlined.SwapVert,
                        options = listOf(
                            HmDropdownOption(
                                label = T("开发版", "Dev", langZh),
                                value = CHANNEL_DEV,
                                hint = T("接收全部构建，含 [开发版] 标记者", "Every build, incl. [dev] tagged", langZh)
                            ),
                            HmDropdownOption(
                                label = T("稳定版", "Stable", langZh),
                                value = CHANNEL_STABLE,
                                hint = T("只接收正式发布的版本", "Released versions only", langZh)
                            )
                        ),
                        selectedIndex = if (updateChannel == CHANNEL_STABLE) 1 else 0,
                        onSelect = { idx ->
                            updateChannel = if (idx == 1) CHANNEL_STABLE else CHANNEL_DEV
                            writeUpdateChannel(ctx, updateChannel)
                            updateStatus = null   // 切通道后旧结果作废
                        },
                        hint = T(
                            "开发版跟进每次构建；稳定版只在正式发布时提示更新",
                            "Dev follows every build; Stable only on official releases",
                            langZh
                        ),
                        card = true
                    )

                    if (isConnected && uptimeText.isNotEmpty()) {
                        AboutRow(
                            T("运行时长", "Uptime", langZh),
                            uptimeText, colors
                        )

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(GlassSize.hairline)
                                .background(glass.border)
                        )

                        Spacer(Modifier.height(8.dp))
                    }
                }
            }

            // 隐私政策入口 —— 关于页最下面的一行蓝字（版本号等内容之后、页尾）
            val privacyLinkShape = remember { glassShape(GlassRadius.sm) }
            Text(
                text = T("《隐私政策》", "Privacy Policy", langZh),
                color = colors.accentLight,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier
                    .clip(privacyLinkShape)
                    .glassPress(pressScale = GlassMotion.RowScale) { onOpenPrivacy() }
                    // 无障碍最小触控高度
                    .heightIn(min = 44.dp)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            )

            // 开源许可证入口（EasyTier Next 阶段 E）
            Text(
                text = T("GPL-3.0-only · 开源软件声明", "GPL-3.0-only · Open Source Software Notice", langZh),
                color = colors.accentLight,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier
                    .clip(privacyLinkShape)
                    .glassPress(pressScale = GlassMotion.RowScale) { onOpenLicenses() }
                    .heightIn(min = 44.dp)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            )
        }

        // Floating glass top bar (overlay layer) — same back glyph + title as before.
        GlassSurface(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            radius = GlassRadius.md,
            shadowElevation = 8.dp,
            contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(topBarHeight - 8.dp)
            ) {
                HmBackGlyph(
                    onBack = onBack,
                    colors = colors,
                    modifier = Modifier.align(Alignment.CenterStart)
                )
                Text(
                    T("关于 Orbit", "About Orbit", langZh),
                    color = colors.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.Center)
                )
            }
        }
    }
}

// ═══════════════════════════════════════════════════
//  Small helpers
// ═══════════════════════════════════════════════════

@Composable
private fun AboutRow(label: String, value: String?, colors: AppColors) {
    val glass = glassColors()
    if (value != null) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, color = colors.textSecondary, fontSize = 14.sp)
            Text(value, color = colors.textPrimary, fontSize = 14.sp)
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(GlassSize.hairline)
                .background(glass.border)
        )
    }
}

// ═══════════════════════════════════════════════════
//  Update check — API, version compare, download
// ═══════════════════════════════════════════════════

/**
 * 更新检查的端点顺序：GitHub 直连 → ghfast 代理 → kkgithub 镜像。
 * 国内直连 api.github.com 经常超时（用户报「连接不到网络」），必须像 PRIVACY.md 那样带镜像链。
 */
/**
 * 开发版通道端点。
 *
 * 关键：**不能用 `/releases/latest`** —— 该端点会跳过所有 prerelease，
 * 而开发版通道要的正是 prerelease，用它必然 404。
 *
 * 也不能用 `per_page=1`：那个只取「发布时间最新的一条」，**不看 prerelease 标志**。
 * 以前所有版本都是 prerelease，恰好等价于「最新开发版」所以没暴露；一旦有了正式版
 * （v1.0.0），首项就变成正式版，开发版通道会拿到稳定版，两个通道彻底重合。
 * 现在拉 30 条回来由客户端筛 prerelease（GitHub API 没有服务端过滤参数）。
 */
private const val UPDATE_API =
    "https://api.github.com/repos/amelia4angela/orbit-easytier-android/releases?per_page=30"

/** 稳定版端点：只返回正式发布（prerelease 被跳过；没有正式版时 404）。 */
private const val UPDATE_API_STABLE =
    "https://api.github.com/repos/amelia4angela/orbit-easytier-android/releases/latest"

/** 更新通道：开发版（含 prerelease，默认）/ 稳定版（只认正式发布）。 */
internal const val CHANNEL_DEV = "dev"
internal const val CHANNEL_STABLE = "stable"

/**
 * 本包的默认更新通道 —— 由 `build.gradle.kts` 的 `buildConfigField` 决定。
 *
 * 稳定版包默认 "stable"、开发版包默认 "dev"，这样用户装上什么性质的包，
 * 「检查更新」默认就提示同一性质的版本。用户手动切换后以用户选择为准。
 */
internal val DEFAULT_CHANNEL: String = com.easytier.BuildConfig.DEFAULT_UPDATE_CHANNEL

/** 「自动检查更新」偏好：与 MainActivity 的其他状态放同一个 SharedPreferences 文件。 */
private const val UPDATE_PREFS = "easytier_state"
private const val KEY_AUTO_CHECK_UPDATE = "auto_check_update"
/** 更新通道偏好（dev / stable）。 */
private const val KEY_UPDATE_CHANNEL = "update_channel"

/** 当前安装包的 versionName；读不到时使用构建版本。 */
internal fun appVersionName(ctx: Context): String = try {
    ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: com.easytier.BuildConfig.VERSION_NAME
} catch (_: Exception) {
    com.easytier.BuildConfig.VERSION_NAME
}

/** 自动检查更新开关，默认开。 */
private fun autoCheckUpdateEnabled(ctx: Context): Boolean =
    ctx.getSharedPreferences(UPDATE_PREFS, Context.MODE_PRIVATE)
        .getBoolean(KEY_AUTO_CHECK_UPDATE, true)

private fun setAutoCheckUpdateEnabled(ctx: Context, enabled: Boolean) {
    ctx.getSharedPreferences(UPDATE_PREFS, Context.MODE_PRIVATE).edit()
        .putBoolean(KEY_AUTO_CHECK_UPDATE, enabled).apply()
}

data class UpdateInfo(
    val tag: String,
    val body: String,
    val htmlUrl: String,
    val apkUrl: String?
)

/** Blocking GET of the latest release. Always call from Dispatchers.IO. */
/** 更新通道选择，默认开发版（当前所有发布都是开发版，稳定版会是空的）。 */
internal fun readUpdateChannel(ctx: Context): String =
    ctx.getSharedPreferences(UPDATE_PREFS, Context.MODE_PRIVATE)
        .getString(KEY_UPDATE_CHANNEL, DEFAULT_CHANNEL) ?: DEFAULT_CHANNEL

internal fun writeUpdateChannel(ctx: Context, channel: String) {
    ctx.getSharedPreferences(UPDATE_PREFS, Context.MODE_PRIVATE).edit()
        .putString(KEY_UPDATE_CHANNEL, channel).apply()
}

/**
 * 按通道拉取最新版本：
 *  - [CHANNEL_DEV]    → `/releases?per_page=1`（列表首项，含 prerelease）
 *  - [CHANNEL_STABLE] → `/releases/latest`（仅正式发布；无正式版则 404）
 */
internal fun fetchLatestRelease(channel: String = DEFAULT_CHANNEL): UpdateInfo =
    if (channel == CHANNEL_STABLE) {
        fetchLatestReleaseFrom(UPDATE_API_STABLE, isList = false)
    } else {
        fetchLatestReleaseFrom(UPDATE_API, isList = true)
    }

/** Single-endpoint fetch; throws on HTTP/parse failure so the caller can try the next mirror. */
private fun fetchLatestReleaseFrom(apiUrl: String, isList: Boolean): UpdateInfo {
    val conn = URL(apiUrl).openConnection() as HttpURLConnection
    conn.requestMethod = "GET"
    conn.setRequestProperty("Accept", "application/vnd.github+json")
    conn.setRequestProperty("User-Agent", "Orbit-Android")
    conn.connectTimeout = 10_000
    conn.readTimeout = 10_000
    try {
        val code = conn.responseCode
        if (code != HttpURLConnection.HTTP_OK) throw IllegalStateException("HTTP $code")
        val text = conn.inputStream.bufferedReader().use { it.readText() }
        // 开发版通道：/releases 返回数组（按发布时间倒序），必须**筛出 prerelease 再取第一条**。
        // 直接取 [0] 是错的 —— 那是「发布时间最新」，不是「最新开发版」。
        // 稳定版通道：/releases/latest 返回单个对象，由 GitHub 保证是正式发布。
        val root = if (isList) {
            val releases = org.json.JSONArray(text)
            if (releases.length() == 0) throw IllegalStateException("no releases published")
            (0 until releases.length())
                .mapNotNull { releases.optJSONObject(it) }
                .firstOrNull { it.optBoolean("prerelease", false) }
                ?: throw IllegalStateException("no dev release published")
        } else {
            JSONObject(text)
        }
        var apkUrl: String? = null
        val assets = root.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                if (asset.optString("name", "").endsWith(".apk", ignoreCase = true)) {
                    val url = asset.optString("browser_download_url", "")
                    if (url.isNotEmpty()) {
                        apkUrl = url
                        break
                    }
                }
            }
        }
        return UpdateInfo(
            tag = root.optString("tag_name", "").trim(),
            body = if (root.isNull("body")) "" else root.optString("body", ""),
            htmlUrl = root.optString("html_url", ""),
            apkUrl = apkUrl
        )
    } finally {
        conn.disconnect()
    }
}

/** "v0.1.8" / "0.1.8-beta" → [0, 1, 8]; non-numeric segments are skipped. */
private fun versionParts(v: String): List<Int> =
    v.trim().removePrefix("v").removePrefix("V")
        .split('.', '-', '+', '_', ' ')
        .mapNotNull { seg ->
            val digits = seg.takeWhile { it.isDigit() }
            if (digits.isEmpty()) null else digits.toIntOrNull()
        }

/** Numeric segment-wise comparison; true only when [latest] is strictly newer. */
private fun isNewerVersion(latest: String, current: String): Boolean {
    val a = versionParts(latest)
    val b = versionParts(current)
    if (a.isEmpty() || b.isEmpty()) return latest.trim() != current.trim()
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrElse(i) { 0 }
        val y = b.getOrElse(i) { 0 }
        if (x != y) return x > y
    }
    return false
}

/**
 * 下载更新 APK —— **刻意不用 DownloadManager**。
 *
 * DownloadManager 是系统服务，跑在自己的网络栈上：App 侧配置的 HTTP 代理
 * （`http.proxyHost` / `ProxySelector`）它根本不读，只有 VPN / TUN 模式的全局代理
 * 才拦得住它。所以「明明挂了代理，进度一直卡 0%」不是代理没生效，而是这个请求
 * 压根没经过代理。
 *
 * 改成进程内 HttpURLConnection：
 *  - 走系统 ProxySelector，HTTP 代理生效；
 *  - VPN 模式本来就是内核层转发，照常有效；
 *  - 能拿到真实进度（通知栏）；
 *  - 失败能给出具体原因（HTTP 码 / 异常），不再是一声不吭地卡着。
 */
private fun startApkDownload(
    ctx: Context,
    apkUrl: String,
    tag: String,
    scope: kotlinx.coroutines.CoroutineScope,
    langZh: Boolean
) {
    val fileName = run {
        val fromUrl = apkUrl.substringAfterLast('/').substringBefore('?')
        val base = if (fromUrl.endsWith(".apk", ignoreCase = true)) fromUrl
        else "Orbit-${tag.trim().removePrefix("v")}.apk"
        base.replace(Regex("[^A-Za-z0-9._-]"), "_")
    }
    val dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
    val file = File(dir, fileName)
    // 残留的旧文件会让"已下完"的判断失真
    if (file.exists()) file.delete()

    Toast.makeText(ctx, T("开始下载…", "Downloading…", langZh), Toast.LENGTH_SHORT).show()

    scope.launch(kotlinx.coroutines.Dispatchers.IO) {
        updateDownloadNotification(ctx, 0, T("准备下载…", "Preparing…", langZh), langZh)
        val failure = try {
            downloadApkToFile(apkUrl, file) { pct ->
                updateDownloadNotification(
                    ctx, pct,
                    T("正在下载更新", "Downloading update", langZh),
                    langZh
                )
            }
            null
        } catch (e: Exception) {
            // 删掉半截文件，否则下次会误判为已完成
            runCatching { if (file.exists()) file.delete() }
            "${e.javaClass.simpleName}: ${e.message ?: "unknown"}"
        }

        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            if (failure == null && file.length() > 0L) {
                cancelDownloadNotification(ctx)
                Toast.makeText(
                    ctx,
                    T("下载完成，准备安装…", "Downloaded, installing…", langZh),
                    Toast.LENGTH_SHORT
                ).show()
                installApk(ctx, file, langZh)
            } else {
                cancelDownloadNotification(ctx)
                Toast.makeText(
                    ctx,
                    T("下载失败：${failure ?: "空文件"}", "Download failed: ${failure ?: "empty file"}", langZh),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }
}

private const val DL_CHANNEL_ID = "orbit_update_download"
private const val DL_NOTIFICATION_ID = 0x4F52

/** 通知栏进度。没有通知权限时静默跳过 —— 不影响下载本身。 */
private fun updateDownloadNotification(ctx: Context, percent: Int, title: String, langZh: Boolean) {
    try {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (nm.getNotificationChannel(DL_CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        DL_CHANNEL_ID,
                        T("更新下载", "Update download", langZh),
                        NotificationManager.IMPORTANCE_LOW
                    )
                )
            }
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(ctx, DL_CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(ctx)
        }
        builder.setContentTitle(title)
            .setContentText("$percent%")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .setProgress(100, percent.coerceIn(0, 100), false)
        nm.notify(DL_NOTIFICATION_ID, builder.build())
    } catch (_: Throwable) {
        // 通知只是锦上添花，任何失败都不该影响下载
    }
}

private fun cancelDownloadNotification(ctx: Context) {
    try {
        (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
            ?.cancel(DL_NOTIFICATION_ID)
    } catch (_: Throwable) {
    }
}

/**
 * 实际下载。HttpURLConnection 默认使用 [java.net.ProxySelector.getDefault]，
 * 也就是系统代理设置 —— 这正是 DownloadManager 缺失的那一环。
 */
private fun downloadApkToFile(url: String, dest: File, onProgress: (Int) -> Unit) {
    var conn: HttpURLConnection? = null
    try {
        conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 60_000
            instanceFollowRedirects = true          // GitHub release 会 302 到 CDN
            setRequestProperty("User-Agent", "Orbit-Updater")
            setRequestProperty("Accept", "application/octet-stream")
        }
        val code = conn.responseCode
        if (code !in 200..299) throw IllegalStateException("HTTP $code")

        val total = conn.contentLength.toLong()      // contentLengthLong 要 API 24
        var downloaded = 0L
        var lastPct = -1
        conn.inputStream.use { input ->
            dest.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    downloaded += n
                    if (total > 0) {
                        val pct = (downloaded * 100 / total).toInt()
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress(pct)
                        }
                    }
                }
            }
        }
    } finally {
        conn?.disconnect()
    }
}

/** Fire the system package installer for an already-downloaded APK. */
private fun installApk(ctx: Context, file: File, langZh: Boolean) {
    if (!file.exists()) return
    try {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(intent)
    } catch (e: Exception) {
        Toast.makeText(
            ctx,
            T(
                "无法启动安装器，请手动安装：${file.absolutePath}",
                "Cannot launch installer, install manually: ${file.absolutePath}",
                langZh
            ),
            Toast.LENGTH_LONG
        ).show()
    }
}

/** Update dialog: release notes + "download APK" / "open in browser" / "close". */
@Composable
private fun UpdateDialog(
    visible: Boolean,
    info: UpdateInfo?,
    currentVersion: String,
    langZh: Boolean,
    onDownloadApk: () -> Unit,
    onOpenBrowser: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = currentColors()
    val glass = glassColors()
    if (info == null) return

    HmDialog(
        visible = visible,
        onDismiss = onDismiss,
        title = T("发现新版本 ${info.tag}", "New version ${info.tag}", langZh),
        maxWidth = 340.dp,
        horizontalPadding = 20.dp
    ) {
        Text(
            text = T("当前版本 v$currentVersion", "Current v$currentVersion", langZh),
            color = colors.textTertiary,
            fontSize = 11.sp
        )

        if (info.body.isNotBlank()) {
            val notesShape = remember { glassShape(GlassRadius.sm) }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp)
                    // 更新说明：弹窗玻璃面板里的内嵌 stableFill 块（长文本必须够实）
                    .clip(notesShape)
                    .background(glass.stableFill, notesShape)
                    .padding(10.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                // 更新说明是 GitHub Release 的 Markdown 原文（含 ## / **bold** / - 列表），
                // 不能直接当纯文本塞进 Text —— 那样会把 ## 和 ** 原样显示出来。
                // 复用隐私政策页那套轻量 Markdown 渲染。
                MarkdownBody(md = info.body.trim(), colors = colors)
            }
        } else {
            Text(
                text = T("（该版本没有更新说明）", "(No release notes for this version)", langZh),
                color = colors.textTertiary,
                fontSize = 12.sp
            )
        }

        HmDialogActionRow {
            HmDialogPrimaryButton(
                text = T("直接下载", "Download APK", langZh),
                modifier = Modifier.weight(1f),
                onClick = onDownloadApk
            )
            HmDialogSecondaryButton(
                text = T("浏览器下载", "Open in Browser", langZh),
                modifier = Modifier.weight(1f),
                onClick = onOpenBrowser
            )
        }

        // 不再放「关闭」按钮：点空白处 / 返回键即可退出，弹窗里只留真正的动作
    }
}
