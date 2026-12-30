package com.easytier.ui

import com.easytier.ui.glass.GlassMotion
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.automirrored.outlined.Subject
import androidx.compose.material.icons.automirrored.rounded.Subject
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Description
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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.easytier.AppLogger
import com.easytier.ui.glass.GlassRadius
import com.easytier.ui.glass.GlassSize
import com.easytier.ui.glass.GlassTheme
import com.easytier.ui.glass.LocalGlassBoost
import com.easytier.ui.glass.components.GlassSurface
import com.easytier.ui.glass.orbitGlassCard
import com.easytier.ui.glass.components.glassPress
import com.easytier.ui.glass.components.milkyGlass
import com.easytier.ui.glass.effects.GlassSky
import com.easytier.ui.glass.effects.glassSurface
import com.easytier.ui.glass.glassColors
import com.easytier.ui.glass.glassShape
import com.easytier.ui.glass.rememberGlassLevel
import com.easytier.ui.theme.*
import com.easytier.ui.theme.motionMs
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import com.easytier.ui.glass.GlassTier

/**
 * 设置主页 Tab（从 MainScreen.kt 拆出，EasyTier Next 阶段 A-2）。
 * 行为零改动：配置服务器 / 语言 / 主题 / 关于 四个入口与更新通道状态原样。
 * 阶段 E 会重组为 外观/连接/性能/通用/关于 五组。
 */

@Composable
internal fun MoreTab(
    langZh: Boolean,
    onToggleLanguage: () -> Unit,
    isDarkTheme: Boolean,
    dynamicColor: Boolean,
    onNavigateToGeneral: () -> Unit,
    onNavigateToTheme: () -> Unit,
    onNavigateToAbout: () -> Unit,
    onConfigServer: () -> Unit,
    onToggleConnection: () -> Unit = {},
    onOpenLogs: () -> Unit = {},
    isConnected: Boolean = false,
    connectionStartTime: Long = 0L
) {
    val ctx = LocalContext.current
    val version: String = remember {
        try {
            val pkg = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            pkg.versionName ?: "0.1.5"
        } catch (_: Exception) { "0.1.5" }
    }
    val colors = currentColors()
    val scrollState = rememberScrollState()

    // ── Language / Theme entries ──
    // 语言：行下方下拉弹层（[HmDropdownField]）；主题：二级页（pageStack + BackHandler）

    // 当前主题模式：0 = 浅色, 1 = 深色, 2 = 跟随系统
    val themeIndex = when {
        dynamicColor -> 2
        isDarkTheme -> 1
        else -> 0
    }
    val themeValue = when (themeIndex) {
        2 -> T("跟随系统", "System", langZh)
        1 -> T("深色", "Dark", langZh)
        else -> T("浅色", "Light", langZh)
    }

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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(bottom = liquidGlassNavBarBottomPadding()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Config Server — lifted out of General, sits at the very top
        SettingsNavRow(
            icon = Icons.Outlined.Dns,
            title = T("配置服务器", "Config Server", langZh),
            subtitle = T("从远端 URL 一键拉取 TOML 配置", "Fetch TOML config from URL", langZh),
            colors = colors,
            onClick = { onConfigServer() }
        )

        // General → core / logs / permissions (moved to its own sub-page)
        SettingsNavRow(
            icon = Icons.Outlined.Tune,
            title = T("常规", "General", langZh),
            colors = colors,
            onClick = { onNavigateToGeneral() }
        )

        // Language — 当前值 + 三角指示，点开行下方弹层（简体中文 / English）
        HmDropdownField(
            label = T("语言", "Language", langZh),
            icon = Icons.Outlined.Language,
            options = listOf(
                HmDropdownOption(label = "简体中文", value = "zh"),
                HmDropdownOption(label = "English", value = "en")
            ),
            selectedIndex = if (langZh) 0 else 1,
            onSelect = { idx ->
                val wantZh = idx == 0
                if (wantZh != langZh) onToggleLanguage()
            },
            colors = colors,
            card = true
        )

        // Theme — current value + chevron, enters the theme sub-page
        SettingsNavRow(
            icon = Icons.Outlined.Palette,
            title = T("主题", "Theme", langZh),
            value = themeValue,
            colors = colors,
            onClick = { onNavigateToTheme() }
        )

        // Glass Showcase 入口已移除：玻璃/通用两套外观现在由
        // 「设置 → 主题 → 外观 → Liquid Glass 效果」开关控制（ThemeMode）。

        // About Card (clickable → navigates to AboutPage)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                // 关于入口：与 SettingsNavRow 同一套内容卡玻璃材质
                .orbitGlassCard(tier = GlassTier.SECONDARY)
                .glassPress(pressScale = GlassMotion.CardScale) { onNavigateToAbout() }
                .padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SettingsRowIcon(Icons.Outlined.Info)
                Spacer(Modifier.width(SettingsIconGap))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        T("关于 Orbit", "About Orbit", langZh),
                        color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium
                    )
                    Text(
                        T("查看版本、描述和运行信息", "Version, description & runtime info", langZh),
                        color = colors.textTertiary, fontSize = 12.sp
                    )
                }
                Text("›", color = colors.textTertiary, fontSize = 18.sp)
            }
        }

        Spacer(Modifier.height(8.dp))
    }
}