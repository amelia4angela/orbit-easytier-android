package com.easytier.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import com.easytier.ui.glass.components.glassPress
import com.easytier.ui.glass.GlassMotion
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Animation
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.BatteryFull
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.easytier.AppLogger
import com.easytier.glass.GlassMaterial
import com.easytier.glass.GlassSwitch
import com.easytier.glass.OrbitGlassSurface
import com.easytier.ui.glass.GlassRadius
import com.easytier.ui.glass.GlassShapes
import com.easytier.ui.glass.OrbitGlassSetting
import com.easytier.ui.glass.components.GlassSurface
import com.easytier.ui.glass.effects.glassSurface
import com.easytier.ui.glass.glassColors
import com.easytier.ui.glass.glassShape
import com.easytier.ui.glass.orbitGlassCard
import com.easytier.ui.glass.rememberOrbitGlassActive
import com.easytier.ui.theme.AppColors
import com.easytier.ui.theme.AppThemeManager
import com.easytier.ui.theme.PerformanceMode
import com.easytier.ui.theme.ThemePreferencesRepository
import com.easytier.ui.theme.LocalIsDarkTheme
import com.easytier.ui.theme.LocalSetThemeMode
import com.easytier.ui.theme.LocalThemeMode
import com.easytier.ui.theme.ThemeMode
import com.easytier.ui.theme.currentColors
import androidx.compose.ui.graphics.Color as ComposeColor
import com.easytier.ui.glass.GlassTier
import com.easytier.ui.glass.GlassSize
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.runtime.mutableIntStateOf

/**
 * 二级页（常规/主题/权限/关于）的底色，跟随 [LocalBgSurface]：
 *
 * - GRADIENT：主题渐变，**完全不透明** —— 进出转场两张页面同时在场，半透明会互相透出来。
 * - IMAGE：同一组渐变压到 72–78% 不透明度，让壁纸透出来（否则设了壁纸一进设置页就
 *   看不到，用户会以为背景没生效）；玻璃采样源仍是 GlassSky 那张图，顶栏模糊不受影响。
 * - FLAT：「关闭」模式，纯色，跟着主界面走。
 */
@Composable
fun settingsPageBackdrop(colors: AppColors): Brush = when (LocalBgSurface.current) {
    // 图片壁纸：整页底色必须完全透明 —— 二级页只保留独立玻璃卡片悬浮在壁纸上，
    // 不再有「一整块半透明白板」盖住壁纸（与 release/0.1.x 的白板修复保持一致）。
    BgSurface.IMAGE -> androidx.compose.ui.graphics.SolidColor(androidx.compose.ui.graphics.Color.Transparent)
    BgSurface.FLAT -> androidx.compose.ui.graphics.SolidColor(colors.bgMid)
    BgSurface.GRADIENT -> Brush.verticalGradient(
        listOf(colors.bgStart, colors.bgMid, colors.bgEnd)
    )
}

// ═══════════════════════════════════════════════════
//  Shared shell for settings sub-pages
// ═══════════════════════════════════════════════════

/**
 * 二三级页统一的返回控件：一个 `<` 字符 + 44dp 点击区，不再是按钮外观
 * （无底色、无描边）。点击行为仍由调用方传入的 [onBack] 决定（pageStack pop）。
 */
@Composable
fun HmBackGlyph(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    colors: AppColors = currentColors()
) {
    Box(
        modifier = modifier
            .size(44.dp)
            .clip(glassShape(GlassRadius.sm))
            .glassPress(pressScale = GlassMotion.IconScale) { onBack() },
        contentAlignment = Alignment.Center
    ) {
        Text("<", color = colors.accentLight, fontSize = 22.sp, fontWeight = FontWeight.Medium)
    }
}

/**
 * Full-screen settings sub-page: floating glass top bar over a scrollable body.
 * Same visual language as [AboutPage].
 *
 * The top bar is an overlay: the body column fills the screen and reserves the bar's height
 * at the top, so content scrolls *under* the glass pane. The pane samples the screen backdrop
 * via [com.easytier.ui.glass.effects.GlassSky] (HIGH/BALANCED blur it, LITE stays translucent),
 * which is why the pane itself carries no hand-written blur — the material comes from
 * [com.easytier.ui.glass.components.GlassSurface] alone.
 *
 * The caller owns the back stack (it registers the BackHandler), so [onBack] is
 * the only navigation hook here.
 */
@Composable
fun SettingsSubPage(
    title: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = currentColors()
    val topBarHeight = 56.dp
    Box(
        modifier = Modifier
            .fillMaxSize()
            // 页面底色（与 MainScreen 的 GlassSky 同一组渐变；图片背景下半透明让壁纸透出）：
            // 二级页进出转场时两张页面同时在场，渐变模式下不透明才不会互相透出来。
            .background(settingsPageBackdrop(colors))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = topBarHeight + 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content
        )

        // Floating glass top bar (overlay layer) — back glyph + centered title, unchanged.
        // 阶段四：材质改由新玻璃体系绘制（同一块面板：同样的圆角、内边距、高度、按钮位置），
        // 关掉「使用新版玻璃」调试开关即逐字回退到旧的 GlassSurface（含背景模糊）。
        val topBarModifier = Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
        val topBarPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp)
        val topBarContent: @Composable BoxScope.() -> Unit = {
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
                    title,
                    color = colors.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.Center)
                )
            }
        }
        if (rememberOrbitGlassActive()) {
            // 用与设置页卡片**完全相同**的入口（orbitGlassCard + GlassTier.SECONDARY）。
            //
            // 原来这里走的是 glass 模块的 OrbitGlassSurface：它内部是
            //   `val spec = material.spec`  —— 直接用原始 spec
            //   `shadowColor = Black.copy(alpha = 0.16f/0.55f)`  —— 阴影硬编码
            // 而 orbitGlassCard 走 `GlassMaterialConfig.resolve(material.spec)`。
            // 结果：用户拖「材质」页的滑块时，设置页卡片会跟着变、这个标题栏不变，
            // 看起来就不是同一套材质。统一到 orbitGlassCard 后两端同源。
            Box(
                modifier = topBarModifier
                    .orbitGlassCard(tier = GlassTier.SECONDARY)
                    .padding(topBarPadding),
                content = topBarContent
            )
        } else {
            GlassSurface(
                modifier = topBarModifier,
                radius = GlassRadius.md,
                shadowElevation = 8.dp,
                contentPadding = topBarPadding,
                content = topBarContent
            )
        }
    }
}

// ═══════════════════════════════════════════════════
//  General — server / core / logs / permissions
// ═══════════════════════════════════════════════════

@Composable
fun GeneralPage(
    langZh: Boolean,
    config: ConfigState,
    onConfigChange: (ConfigState) -> Unit,
    onConfigServer: () -> Unit,
    onRestartCore: () -> Unit,
    onOpenPermissions: () -> Unit,
    onBack: () -> Unit
) {
    val colors = currentColors()
    val restartShape = remember { glassShape(GlassRadius.sm) }
    var logEnabled by remember { mutableStateOf(com.easytier.AppLogger.enabled) }

    val memoryLevel = config.memoryLimit.ifEmpty { com.easytier.RuntimeTuning.MEMORY_STANDARD }

    SettingsSubPage(title = T("常规", "General", langZh), onBack = onBack) {
        // 1. 权限管理 — top of General
        SettingsNavRow(
            icon = Icons.Outlined.Shield,
            title = T("权限管理", "Permissions", langZh),
            subtitle = T("通知、VPN、电池优化与安装", "Notifications, VPN, battery & install", langZh),
            colors = colors,
            onClick = onOpenPermissions
        )

        // 顺序：常用开关在前 → 动作在后 → 相关聚合
        // 1. 省电模式 — slows the polling/notification cadence in the background
        //    and injects EasyTier power flags (disable_upnp) into the generated TOML.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                // 分组卡片：稳定玻璃材质（高不透明度填充 + 发丝描边，无背景模糊）
                .orbitGlassCard(tier = GlassTier.SECONDARY)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SettingsRowIcon(Icons.Outlined.BatteryFull)
                    Spacer(Modifier.width(SettingsIconGap))
                    Text(
                        T("省电模式", "Power Saving", langZh),
                        color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium
                    )
                }
                Spacer(Modifier.height(4.dp))
                HmToggle(
                    label = T("后台降频", "Slow down in background", langZh),
                    checked = config.powerSaving,
                    onCheckedChange = { onConfigChange(config.copy(powerSaving = it)) },
                    hint = T(
                        "熄屏/后台时状态刷新从 1s 放宽到 60s、通知 60s 一次；同时关闭 EasyTier 的 UPnP 探测。回到前台立即恢复",
                        "When backgrounded: status every 60s instead of 1s, notification every 60s, UPnP probing off. Restored instantly in foreground",
                        langZh
                    ),
                    colors = colors
                )
            }
        }

        // 2. 内存限制 — log buffer / polling profile, picked from an anchored dropdown
        HmDropdownField(
            label = T("内存限制", "Memory Limit", langZh),
            icon = Icons.Outlined.Memory,
            options = listOf(
                HmDropdownOption(
                    label = T("标准", "Standard", langZh),
                    value = com.easytier.RuntimeTuning.MEMORY_STANDARD,
                    hint = memoryLevelHint(com.easytier.RuntimeTuning.MEMORY_STANDARD, langZh)
                ),
                HmDropdownOption(
                    label = T("严格", "Strict", langZh),
                    value = com.easytier.RuntimeTuning.MEMORY_STRICT,
                    hint = memoryLevelHint(com.easytier.RuntimeTuning.MEMORY_STRICT, langZh)
                ),
                HmDropdownOption(
                    label = T("关闭", "Off", langZh),
                    value = com.easytier.RuntimeTuning.MEMORY_OFF,
                    hint = memoryLevelHint(com.easytier.RuntimeTuning.MEMORY_OFF, langZh)
                )
            ),
            selectedIndex = when (memoryLevel) {
                com.easytier.RuntimeTuning.MEMORY_STRICT -> 1
                com.easytier.RuntimeTuning.MEMORY_OFF -> 2
                else -> 0
            },
            onSelect = { idx ->
                val level = when (idx) {
                    1 -> com.easytier.RuntimeTuning.MEMORY_STRICT
                    2 -> com.easytier.RuntimeTuning.MEMORY_OFF
                    else -> com.easytier.RuntimeTuning.MEMORY_STANDARD
                }
                onConfigChange(config.copy(memoryLimit = level))
            },
            colors = colors,
            hint = memoryLevelHint(memoryLevel, langZh),
            card = true
        )

        // 3. 日志收集 (AppLogger.setEnabled)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .orbitGlassCard(tier = GlassTier.SECONDARY)
                .glassPress(pressScale = GlassMotion.RowScale) {
                    val next = !logEnabled
                    logEnabled = next
                    com.easytier.AppLogger.setEnabled(next)
                }
                .padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                SettingsRowIcon(Icons.Outlined.Tune)
                Spacer(Modifier.width(SettingsIconGap))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        T("日志收集", "Log Collection", langZh),
                        color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium
                    )
                    Text(
                        T(
                            "默认关闭；开启后最多保留最近 3 天、100 条",
                            "Off by default; keeps the last 3 days / 100 lines",
                            langZh
                        ),
                        color = colors.textTertiary, fontSize = 12.sp
                    )
                }
                Spacer(Modifier.width(8.dp))
                HmSwitch(
                    checked = logEnabled,
                    onCheckedChange = { next ->
                        logEnabled = next
                        com.easytier.AppLogger.setEnabled(next)
                    },
                    colors = colors
                )
            }
        }

        // 4. 重启核心 — eye-catching action row: red button instead of a chevron
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .orbitGlassCard(tier = GlassTier.SECONDARY)
                .glassPress(pressScale = GlassMotion.RowScale) { onRestartCore() }
                .padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SettingsRowIcon(Icons.Outlined.RestartAlt)
                Spacer(Modifier.width(SettingsIconGap))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        T("重启核心", "Restart Core", langZh),
                        color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium
                    )
                    Text(
                        T("断开并重新拉起 EasyTier 实例", "Tear down and restart the EasyTier core", langZh),
                        color = colors.textTertiary, fontSize = 12.sp
                    )
                }
                Spacer(Modifier.width(10.dp))
                val restartGlass = glassColors()
                Box(
                    modifier = Modifier
                        // 微玻璃 + 状态红描边：语义仍靠红色文字/描边表达，
                        // 不再用实心红块（原来实心色上再叠玻璃高光，观感又重又花）。
                        .clip(restartShape)
                        .background(restartGlass.fillGradient, restartShape)
                        .border(GlassSize.hairline, colors.statusBad.copy(alpha = 0.55f), restartShape)
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(
                        T("重启", "Restart", langZh),
                        color = colors.statusBad,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

/** 档位说明（一行 hint，下拉项的说明也用它）。 */
private fun memoryLevelHint(level: String, langZh: Boolean): String = when (level) {
    com.easytier.RuntimeTuning.MEMORY_STRICT -> T(
        "日志 30 条 / 6 小时，轮询 2s、通知 10s、日志页 5s",
        "30 log lines / 6h; poll 2s, notify 10s, logs 5s",
        langZh
    )
    com.easytier.RuntimeTuning.MEMORY_OFF -> T(
        "不做任何限制",
        "No limits at all",
        langZh
    )
    else -> T(
        "日志 100 条 / 3 天，轮询 1s、通知 5s（现状）",
        "100 log lines / 3 days; poll 1s, notify 5s (current)",
        langZh
    )
}

// ═══════════════════════════════════════════════════
//  Theme — light / dark / follow system (second-level page)
// ═══════════════════════════════════════════════════

/**
 * 主题二级页：三个单选模式（浅色 / 深色 / 跟随系统）+ 每项一句说明，
 * 页面底部预留「更多主题」占位卡片，之后按卡片扩主题不用改导航结构。
 */
@Composable
fun ThemePage(
    langZh: Boolean,
    isDarkTheme: Boolean,
    dynamicColor: Boolean,
    onToggleTheme: () -> Unit,
    onToggleDynamic: () -> Unit,
    bgMode: BgMode = BgMode.GRADIENT,
    onBgModeChange: (BgMode) -> Unit = {},
    bgBusy: Boolean = false,
    onRefreshBg: () -> Unit = {},
    onBack: () -> Unit
) {
    val colors = currentColors()
    val selectedIndex = when {
        dynamicColor -> 2
        isDarkTheme -> 1
        else -> 0
    }
    fun select(index: Int) {
        when (index) {
            0 -> { if (dynamicColor) onToggleDynamic(); if (isDarkTheme) onToggleTheme() }
            1 -> { if (dynamicColor) onToggleDynamic(); if (!isDarkTheme) onToggleTheme() }
            2 -> if (!dynamicColor) onToggleDynamic()
        }
    }

    SettingsSubPage(title = T("主题", "Theme", langZh), onBack = onBack) {
        Text(
            T(
                "选择外观模式；「跟随系统」会随系统的深色/浅色设置自动切换。",
                "Pick a look. \"System\" follows the device's dark/light setting.",
                langZh
            ),
            // 这是注释不是标题：不加粗，只把颜色提一档保证可读
            color = colors.textSecondary,
            fontSize = 12.sp
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .orbitGlassCard(tier = GlassTier.SECONDARY)
                .padding(vertical = 6.dp, horizontal = 6.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ThemeOptionRow(
                    title = T("浅色", "Light", langZh),
                    hint = T("始终使用浅色背景", "Always light", langZh),
                    selected = selectedIndex == 0,
                    colors = colors,
                    onClick = { select(0) }
                )
                ThemeOptionRow(
                    title = T("深色", "Dark", langZh),
                    hint = T("始终使用深色背景，夜间更护眼", "Always dark — easier at night", langZh),
                    selected = selectedIndex == 1,
                    colors = colors,
                    onClick = { select(1) }
                )
                ThemeOptionRow(
                    title = T("跟随系统", "System", langZh),
                    hint = T("跟随系统深浅色自动切换", "Follow the system appearance", langZh),
                    selected = selectedIndex == 2,
                    colors = colors,
                    onClick = { select(2) }
                )
            }
        }

        // ── 外观：Liquid Glass 开关 ──
        // 位置就在「主题」分组下面（设置 → 主题 → 外观），是整棵树唯一的外观开关：
        //   · 所有版本都显示开关、都能开（玻璃的半透明/描边/阴影是纯 Compose 绘制）；
        //   · 33+：完整效果（背景模糊 + AGSL 折射色散）；
        //   · 31–32：有背景模糊，无折射；
        //   · 23–30：无模糊（Modifier.blur 是 no-op），副标题标「实验性」说清差异。
        // 开关只调用 LocalSetThemeMode → 改 CompositionLocal 状态 → 重组；不重建 Activity。
        // 分组标题（卡片外）：比注释更粗更亮，否则浅灰细字贴在玻璃上读不清
        // 与「外观与材质」分组标题同一视觉语汇：textPrimary + 15sp + SemiBold。
        // 先前用 textSecondary + 13sp，颜色比页顶说明还浅，标题感立不住。
        Text(
            T("外观", "Appearance", langZh),
            color = colors.textPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold
        )

        val mode = LocalThemeMode.current
        val setMode = LocalSetThemeMode.current
        // 「实验性」= 没有完整玻璃能力（无模糊/无折射），效果与 33+ 有肉眼差别，需告知用户。
        val glassExperimental = !AppThemeManager.isFullGlass()
        // 深色模式下 Theme.kt 会把 LocalThemeMode 强制成 UNIVERSAL（玻璃禁用），这里说明原因。
        val glassDisabledByDark = LocalIsDarkTheme.current
        val glassCapable = AppThemeManager.isGlassAvailable()
        val glassOn = mode == ThemeMode.LIQUID_GLASS
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .orbitGlassCard(tier = GlassTier.SECONDARY)
                .then(
                    if (glassCapable) {
                        Modifier.glassPress(pressScale = GlassMotion.RowScale) {
                            setMode(
                                if (glassOn) ThemeMode.UNIVERSAL else ThemeMode.LIQUID_GLASS
                            )
                        }
                    } else {
                        Modifier
                    }
                )
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SettingsRowIcon(Icons.Outlined.AutoAwesome)
            Spacer(Modifier.width(SettingsIconGap))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        T("玻璃质感界面", "Glass material UI", langZh),
                        color = colors.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    if (glassExperimental) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            T("实验性", "Experimental", langZh),
                            color = colors.accent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(glassShape(GlassRadius.sm))
                                .background(colors.accent.copy(alpha = 0.14f))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
                Text(
                    when {
                        glassDisabledByDark -> T(
                            "玻璃质感暂不适配深色模式，深色下界面使用实色样式",
                            "Glass material isn't supported in dark mode yet — solid colors are used",
                            langZh
                        )
                        glassExperimental && AppThemeManager.supportsBackdropBlur() -> T(
                            "实验性：本机可模糊背景，但没有边缘折射色散（Android 12）",
                            "Experimental: backdrop blur works, but no rim refraction (Android 12)",
                            langZh
                        )
                        glassExperimental -> T(
                            "实验性：本系统无背景模糊，玻璃只呈现半透明与描边，观感与 Android 13+ 有差别",
                            "Experimental: no backdrop blur on this Android version — translucency and rim only",
                            langZh
                        )
                        else -> T(
                            "开启后界面使用半透明玻璃质感，可能增加图形渲染负载",
                            "Enables translucent glass materials; may increase GPU load",
                            langZh
                        )
                    },
                    color = if (glassExperimental || glassDisabledByDark) colors.accent.copy(alpha = 0.85f) else colors.textTertiary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            if (glassCapable) {
                Spacer(Modifier.width(10.dp))
                HmSwitch(
                    checked = glassOn,
                    onCheckedChange = { on ->
                        setMode(if (on) ThemeMode.LIQUID_GLASS else ThemeMode.UNIVERSAL)
                    },
                    colors = colors
                )
            }
        }

        // ── 背景壁纸 ──
        // 渐变 = 老的主题底图（离线可用）；在线二次元 = 随机图片 + 自动暗化蒙版；
        // 关闭 = 纯色。选择即写 SharedPreferences(easytier_theme/bg_mode)，MainScreen 直接生效。
        // 与「外观与材质」分组标题同一视觉语汇：textPrimary + 15sp + SemiBold。
        // 先前用 textSecondary + 13sp，颜色比页顶说明还浅，标题感立不住。
        Text(
            T("背景壁纸", "Background wallpaper", langZh),
            color = colors.textPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold
        )

        HmDropdownField(
            label = T("背景模式", "Background", langZh),
            icon = Icons.Outlined.Wallpaper,
            options = listOf(
                HmDropdownOption(
                    label = T("渐变（默认）", "Gradient (default)", langZh),
                    value = BgMode.GRADIENT.key,
                    hint = T("主题渐变 + 柔光，离线可用、最省电", "Theme gradient + glow, offline & cheapest", langZh)
                ),
                HmDropdownOption(
                    label = T("在线二次元（静态）", "Online anime (static)", langZh),
                    value = BgMode.ONLINE.key,
                    hint = T("随机二次元图片，自动暗化蒙版；下次启动先用缓存图", "Random anime artwork with a scrim; cached art shows first on next launch", langZh)
                ),
                HmDropdownOption(
                    label = T("关闭", "Off", langZh),
                    value = BgMode.OFF.key,
                    hint = T("纯色背景，不加载任何图片", "Flat theme colour, no images at all", langZh)
                )
            ),
            selectedIndex = when (bgMode) {
                BgMode.GRADIENT -> 0
                BgMode.ONLINE -> 1
                BgMode.OFF -> 2
            },
            onSelect = { index ->
                when (index) {
                    1 -> onBgModeChange(BgMode.ONLINE)
                    2 -> onBgModeChange(BgMode.OFF)
                    else -> onBgModeChange(BgMode.GRADIENT)
                }
            },
            colors = colors,
            hint = T(
                "图片背景会自动压一层蒙版（深色主题暗化 35%），保证卡片上的文字仍然清晰。",
                "Image backdrops get an automatic scrim (35% darkening in dark theme) so text stays legible.",
                langZh
            ),
            card = true
        )

        // 换一张：仅在线模式可见
        OrbitExpandableContent(bgMode == BgMode.ONLINE) {
            BgRefreshRow(
                langZh = langZh,
                busy = bgBusy,
                colors = colors,
                onClick = onRefreshBg
            )
        }


        // ── 动效 ──
        // 材质参数（透明度/模糊/阴影/描边/高光/圆角/染色）统一在下方「外观与材质」区，
        // 这里只留动画开关。原来的「玻璃效果强度」三档已删除 —— 它和新材质区的倍率滑块
        // 语义重复，而且滑块能调到更细，保留两套只会让人不知道该信哪个。
        val prefsCtx = LocalContext.current
        var animOn by remember { mutableStateOf(ThemePreferencesRepository.isAnimationEnabled(prefsCtx)) }

        HmDropdownField(
            label = T("交互动画", "Animations", langZh),
            icon = Icons.Outlined.Animation,
            options = listOf(
                HmDropdownOption(
                    label = T("开启（默认）", "On (default)", langZh),
                    value = "on",
                    hint = null
                ),
                HmDropdownOption(
                    label = T("关闭", "Off", langZh),
                    value = "off",
                    hint = T("减少 GPU 开销，低端设备更流畅", "Less GPU work, smoother on low-end devices", langZh)
                )
            ),
            selectedIndex = if (animOn) 0 else 1,
            onSelect = { idx ->
                val next = idx == 0
                animOn = next
                ThemePreferencesRepository.setAnimationEnabled(prefsCtx, next)
            },
            colors = colors,
            hint = null,
            card = true
        )

        // ── 外观与材质（全局材质引擎 GlassMaterialConfig 的 UI 入口）──
        GlassMaterialSettingsSection(langZh = langZh, colors = colors, prefsCtx = prefsCtx)

        // ── 壁纸延伸至状态栏（Edge-to-Edge 沉浸式）──
        // 与「玻璃质感界面」开关**完全独立**：一个管状态栏延伸范围，一个管材质。
        var wallpaperToStatusBar by remember {
            mutableStateOf(ThemePreferencesRepository.isWallpaperToStatusBar(prefsCtx))
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .orbitGlassCard(tier = GlassTier.SECONDARY)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SettingsRowIcon(Icons.Outlined.Wallpaper)
            Spacer(Modifier.width(SettingsIconGap))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    T("壁纸延伸至状态栏", "Wallpaper behind status bar", langZh),
                    color = colors.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    T(
                        "让当前壁纸延伸到顶部状态栏区域，实现沉浸式显示效果",
                        "Extends the wallpaper up behind the status bar for an immersive look",
                        langZh
                    ),
                    color = colors.textTertiary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
            HmSwitch(
                checked = wallpaperToStatusBar,
                onCheckedChange = { on ->
                    wallpaperToStatusBar = on
                    ThemePreferencesRepository.setWallpaperToStatusBar(prefsCtx, on)
                }
            )
        }

    }
}

/**
 * 「换一张」：只在在线背景模式下出现。
 *
 * 与 GeneralPage 的「重启核心」行同一套结构（内容卡玻璃材质 + 24dp 图标位 + 右侧实色
 * 药丸按钮），只是把红色换成品牌色；下载中整行禁用并显示进度文案。
 */
@Composable
private fun BgRefreshRow(
    langZh: Boolean,
    busy: Boolean,
    colors: AppColors,
    onClick: () -> Unit
) {
    val glowShape = remember { glassShape(GlassRadius.sm) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .orbitGlassCard(tier = GlassTier.SECONDARY)
            .glassPress(!busy, GlassMotion.RowScale) { onClick() }
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SettingsRowIcon(Icons.Outlined.RestartAlt)
            Spacer(Modifier.width(SettingsIconGap))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    T("换一张", "Shuffle wallpaper", langZh),
                    color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium
                )
                Text(
                    if (busy) T("正在下载新壁纸…", "Downloading a new wallpaper…", langZh)
                    else T("重新拉取一张随机二次元图片", "Fetch another random anime artwork", langZh),
                    color = colors.textTertiary, fontSize = 12.sp
                )
            }
            Spacer(Modifier.width(10.dp))
            val shuffleGlass = glassColors()
            Box(
                modifier = Modifier
                    // 微玻璃：半透明玻璃填充 + 语义色细描边。原来这里是实心品牌色上再补
                    // 一层玻璃高光，两种质感叠在一起显得又重又花；动作按钮不该压过卡片本身。
                    .clip(glowShape)
                    // 两支都必须给 Brush：一边 Color 一边 Brush 会让 if 表达式推断成 Any，
                    // background() 找不到匹配重载。忙碌态用 SolidColor 包一层。
                    .background(
                        if (busy) SolidColor(colors.inputBg.copy(alpha = 0.6f))
                        else shuffleGlass.fillGradient,
                        glowShape
                    )
                    .border(
                        GlassSize.hairline,
                        if (busy) shuffleGlass.border else colors.accent.copy(alpha = 0.5f),
                        glowShape
                    )
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    T("换一张", "Shuffle", langZh),
                    color = if (busy) colors.textTertiary else colors.accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun ThemeOptionRow(
    title: String,
    hint: String,
    selected: Boolean,
    colors: AppColors,
    onClick: () -> Unit
) {
    val glass = glassColors()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(glassShape(GlassRadius.sm))
            .background(motionColor(if (selected) glass.accentSoft else Color.Transparent, GlassMotion.Color))
            .glassPress(pressScale = GlassMotion.RowScale) { onClick() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                color = motionColor(if (selected) colors.accentLight else colors.textPrimary),
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            )
            Text(
                hint,
                color = colors.textTertiary,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        Spacer(Modifier.width(10.dp))
        Box(
            modifier = Modifier
                .size(18.dp)
                .clip(GlassShapes.capsule)
                .border(
                    1.5.dp,
                    if (selected) colors.accent else colors.inputBorder,
                    GlassShapes.capsule
                ),
            contentAlignment = Alignment.Center
        ) {
            val mode = LocalOrbitMotion.current
            val target = if (selected) 1f else 0f
            val progress = if (mode == OrbitMotionMode.Off) null else animateFloatAsState(
                target, motionSpec(if (selected) GlassMotion.selectionSpring else
                    androidx.compose.animation.core.tween(100, easing = HarmonyEasing)),
                label = "themeSelection"
            )
            Box(
                Modifier.size(9.dp).graphicsLayer {
                    val fraction = progress?.value ?: target
                    alpha = fraction.coerceIn(0f, 1f)
                    if (mode == OrbitMotionMode.Full) {
                        scaleX = 0.75f + 0.25f * fraction
                        scaleY = scaleX
                    }
                }.background(colors.accent, GlassShapes.capsule)
            )
        }
    }
}

// ═══════════════════════════════════════════════════
//  Permissions
// ═══════════════════════════════════════════════════

private enum class PermStatus { GRANTED, DENIED, NOT_APPLICABLE }

@Composable
fun PermissionsPage(langZh: Boolean, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val colors = currentColors()
    val lifecycleOwner = LocalLifecycleOwner.current

    // Permissions live in system state, not in Compose state: re-read them every time
    // the page returns to the foreground (system settings / dialogs return via ON_RESUME).
    var refreshKey by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshKey++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshKey++ }
    val settingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { refreshKey++ }

    // 1. Notifications (API 33+, always granted below that)
    val notifSupported = Build.VERSION.SDK_INT >= 33
    val notifGranted = remember(refreshKey, notifSupported) {
        !notifSupported || ContextCompat.checkSelfPermission(
            ctx, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    // 2. VPN consent — prepare() returns null once the user has approved it
    val vpnGranted = remember(refreshKey) {
        try { VpnService.prepare(ctx) == null } catch (_: Exception) { false }
    }

    // 3. Battery optimization exemption
    val batteryGranted = remember(refreshKey) {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        pm?.isIgnoringBatteryOptimizations(ctx.packageName) ?: false
    }

    // 4. Install unknown apps (API 26+)
    val installSupported = Build.VERSION.SDK_INT >= 26
    val installGranted = remember(refreshKey, installSupported) {
        installSupported && try {
            ctx.packageManager.canRequestPackageInstalls()
        } catch (_: Exception) { false }
    }

    fun openIntent(intent: Intent) {
        try {
            settingsLauncher.launch(intent)
        } catch (t: Throwable) {
            AppLogger.w("PermissionsPage", "cannot open settings: ${t.message}")
        }
    }

    SettingsSubPage(title = T("权限管理", "Permissions", langZh), onBack = onBack) {
        Text(
            T(
                "以下权限只在需要时使用，状态实时读取系统；授予后返回本页会自动刷新。",
                "Permissions are only used when needed. Status is read from the system and refreshes when you return to this page.",
                langZh
            ),
            color = colors.textTertiary,
            fontSize = 12.sp
        )

        // 1. Notification permission
        PermissionRow(
            colors = colors,
            langZh = langZh,
            title = T("通知权限", "Notifications", langZh),
            description = T(
                "显示连接状态与告警通知；拒绝后前台服务通知会被系统隐藏。",
                "Shows connection status and alerts; without it the foreground notification is hidden.",
                langZh
            ),
            status = when {
                !notifSupported -> PermStatus.NOT_APPLICABLE
                notifGranted -> PermStatus.GRANTED
                else -> PermStatus.DENIED
            },
            actionLabel = if (notifSupported && !notifGranted) T("请求权限", "Grant", langZh) else null,
            onAction = if (notifSupported && !notifGranted) {
                { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
            } else null
        )

        // 2. VPN permission
        PermissionRow(
            colors = colors,
            langZh = langZh,
            title = T("VPN 权限", "VPN", langZh),
            description = T(
                "建立安全隧道所必需，连接时由系统弹窗授予。",
                "Required to build the tunnel; the system asks for it when connecting.",
                langZh
            ),
            status = if (vpnGranted) PermStatus.GRANTED else PermStatus.DENIED,
            actionLabel = if (!vpnGranted) T("去授权", "Authorize", langZh) else null,
            onAction = if (!vpnGranted) {
                {
                    val intent = try { VpnService.prepare(ctx) } catch (_: Exception) { null }
                    if (intent != null) {
                        try { settingsLauncher.launch(intent) } catch (_: Throwable) { }
                    }
                    refreshKey++
                }
            } else null
        )

        // 3. Battery optimization exemption
        PermissionRow(
            colors = colors,
            langZh = langZh,
            title = T("电池优化豁免", "Battery optimization", langZh),
            description = T(
                "允许后台保持连接不被系统杀掉。",
                "Keeps the tunnel alive in the background instead of being killed.",
                langZh
            ),
            status = if (batteryGranted) PermStatus.GRANTED else PermStatus.DENIED,
            actionLabel = if (!batteryGranted) T("去设置", "Settings", langZh) else null,
            onAction = if (!batteryGranted) {
                {
                    try {
                        settingsLauncher.launch(
                            Intent(
                                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:${ctx.packageName}")
                            )
                        )
                    } catch (t: Throwable) {
                        // Some ROMs don't expose the direct-request dialog — fall back to the list
                        AppLogger.w("PermissionsPage", "direct battery request unavailable: ${t.message}")
                        openIntent(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    }
                }
            } else null
        )

        // 4. Install unknown apps
        PermissionRow(
            colors = colors,
            langZh = langZh,
            title = T("安装未知应用", "Install unknown apps", langZh),
            description = T(
                "应用内更新时安装下载好的 APK。",
                "Needed to install the downloaded APK for in-app updates.",
                langZh
            ),
            status = when {
                !installSupported -> PermStatus.NOT_APPLICABLE
                installGranted -> PermStatus.GRANTED
                else -> PermStatus.DENIED
            },
            actionLabel = if (installSupported && !installGranted) T("去设置", "Settings", langZh) else null,
            onAction = if (installSupported && !installGranted) {
                {
                    openIntent(
                        Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${ctx.packageName}")
                        )
                    )
                }
            } else null
        )

        // 5. Background running — no reliable API to query autostart / OEM cleaners,
        //    so this row explains the situation and links to the battery settings list.
        PermissionRow(
            colors = colors,
            langZh = langZh,
            title = T("后台运行", "Background running", langZh),
            description = T(
                "被系统清理后自动恢复；是否允许自启动由系统或厂商设置决定，无法直接读取。",
                "Recovers automatically after the system kills it. Autostart control lives in system/OEM settings and cannot be queried.",
                langZh
            ),
            status = PermStatus.NOT_APPLICABLE,
            actionLabel = T("电池设置", "Battery settings", langZh),
            onAction = {
                openIntent(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        )

        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun PermissionRow(
    colors: AppColors,
    langZh: Boolean,
    title: String,
    description: String,
    status: PermStatus,
    actionLabel: String?,
    onAction: (() -> Unit)?
) {
    val glass = glassColors()
    val statusText = when (status) {
        PermStatus.GRANTED -> T("已授予", "Granted", langZh)
        PermStatus.DENIED -> T("未授予", "Not granted", langZh)
        PermStatus.NOT_APPLICABLE -> T("不适用", "N/A", langZh)
    }
    val statusColor = when (status) {
        PermStatus.GRANTED -> colors.statusGood
        PermStatus.DENIED -> colors.warning
        PermStatus.NOT_APPLICABLE -> colors.textTertiary
    }
    val statusBg = when (status) {
        PermStatus.GRANTED -> colors.statusGood.copy(alpha = 0.12f)
        PermStatus.DENIED -> colors.warningBg
        PermStatus.NOT_APPLICABLE -> colors.inputBg
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .orbitGlassCard(tier = GlassTier.SUBTLE)
            .padding(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    color = colors.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .clip(GlassShapes.capsule)
                        .background(statusBg, GlassShapes.capsule)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        statusText,
                        color = statusColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            Text(description, color = colors.textSecondary, fontSize = 12.sp, lineHeight = 17.sp)
            if (actionLabel != null && onAction != null) {
                Box(
                    modifier = Modifier
                        // 行内动作芯片：胶囊 + 品牌柔色（accentSoft），点击区抬到 44dp
                        .clip(GlassShapes.capsule)
                        .background(glass.accentSoft, GlassShapes.capsule)
                        .glassPress(pressScale = GlassMotion.RowScale) { onAction() }
                        .heightIn(min = 44.dp)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        actionLabel,
                        color = colors.accentLight,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}
