package com.easytier.ui.theme

import android.app.Activity
import android.os.Build
import android.view.Window
import android.view.WindowManager
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat

@Suppress("DEPRECATION")
internal fun Window.configureTransparentNavigation() {
    // API 26 之前导航键只能显示白色，需要深色背景。
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
        navigationBarColor = android.graphics.Color.BLACK
        return
    }
    navigationBarColor = android.graphics.Color.TRANSPARENT
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        navigationBarDividerColor = android.graphics.Color.TRANSPARENT
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        isNavigationBarContrastEnforced = false
    }
}

internal fun Window.configureOrbitInsets() {
    WindowCompat.setDecorFitsSystemWindows(this, false)
    configureTransparentNavigation()
}

@Composable
internal fun DialogNavigationBars() {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    val isDark = LocalIsDarkTheme.current
    SideEffect {
        window.configureTransparentNavigation()
        WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightNavigationBars = !isDark
    }
}

/**
 * 壁纸是否延伸到状态栏（Edge-to-Edge 沉浸式）。
 *
 * 由 [ThemePreferencesRepository.isWallpaperToStatusBar] 决定，在 [EasyTierTheme] 里
 * 读一次并通过这个 Local 下发。页面需要**给内容加 `statusBarsPadding()`** 时读它 ——
 * 背景（GlassSky）始终全屏，只有内容避让，这样壁纸才能透到状态栏后面。
 *
 * 默认 `false` = 保持项目原有的「状态栏涂主题背景色」布局。
 */
val LocalWallpaperToStatusBar = staticCompositionLocalOf { false }

private val DarkColorScheme = darkColorScheme(
    primary = md_theme_dark_primary,
    onPrimary = md_theme_dark_onPrimary,
    primaryContainer = md_theme_dark_primaryContainer,
    onPrimaryContainer = md_theme_dark_onPrimaryContainer,
    secondary = md_theme_dark_secondary,
    onSecondary = md_theme_dark_onSecondary,
    secondaryContainer = md_theme_dark_secondaryContainer,
    onSecondaryContainer = md_theme_dark_onSecondaryContainer,
    tertiary = md_theme_dark_tertiary,
    onTertiary = md_theme_dark_onTertiary,
    background = md_theme_dark_background,
    onBackground = md_theme_dark_onBackground,
    surface = md_theme_dark_surface,
    onSurface = md_theme_dark_onSurface,
    surfaceVariant = md_theme_dark_surfaceVariant,
    onSurfaceVariant = md_theme_dark_onSurfaceVariant,
    outline = md_theme_dark_outline,
    outlineVariant = md_theme_dark_outlineVariant,
    error = md_theme_dark_error,
)

private val YouthfulLightColorScheme = lightColorScheme(
    primary = md_theme_light_primary,
    onPrimary = md_theme_light_onPrimary,
    primaryContainer = md_theme_light_primaryContainer,
    onPrimaryContainer = md_theme_light_onPrimaryContainer,
    secondary = md_theme_light_secondary,
    onSecondary = md_theme_light_onSecondary,
    secondaryContainer = md_theme_light_secondaryContainer,
    onSecondaryContainer = md_theme_light_onSecondaryContainer,
    tertiary = md_theme_light_tertiary,
    onTertiary = md_theme_light_onTertiary,
    background = md_theme_light_background,
    onBackground = md_theme_light_onBackground,
    surface = md_theme_light_surface,
    onSurface = md_theme_light_onSurface,
    surfaceVariant = md_theme_light_surfaceVariant,
    onSurfaceVariant = md_theme_light_onSurfaceVariant,
    outline = md_theme_light_outline,
    outlineVariant = md_theme_light_outlineVariant,
    error = md_theme_light_error,
)

/**
 * EasyTier theme with light/dark mode support.
 *
 * **Light mode** (default): 青春靓丽 — warm pink-to-blue gradient,
 * white cards, vibrant indigo-pink accent.
 *
 * **Dark mode**: deep blue-purple gradient background,
 * semi-transparent glass cards, white text hierarchy.
 */
@Composable
fun EasyTierTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val appCtx = androidx.compose.ui.platform.LocalContext.current
    val colorScheme = when {
        dynamicColor && com.easytier.ui.theme.AppThemeManager.supportsDynamicColor() ->
            accentScheme(appCtx, darkTheme)
        darkTheme -> DarkColorScheme
        else -> YouthfulLightColorScheme
    }

    // Status bar：两种布局二选一，由「壁纸延伸至状态栏」开关决定（默认走原有行为）
    val view = LocalView.current
    val wallpaperToStatusBar = remember {
        ThemePreferencesRepository.isWallpaperToStatusBar(appCtx)
    }
    // 注意：材质引擎（GlassMaterialConfig）的读盘与 apply 不放在这里 ——
    // remember 不能返回 Unit（lint RememberReturnType），且组合期做副作用不安全。
    // 已在 MainActivity / ConfigEditActivity 的 onCreate 里、首帧之前同步加载。
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            if (wallpaperToStatusBar) {
                // Edge-to-Edge：状态栏透明，壁纸（GlassSky）延伸到顶部。
                // 内容由各页面自行 statusBarsPadding() 避让 —— 背景不避让，内容避让，
                // 这样状态栏后面才是壁纸而不是纯色块。
                @Suppress("DEPRECATION")
                window.statusBarColor = android.graphics.Color.TRANSPARENT
                // 刘海 / 挖孔屏：允许绘制到 short edges，否则顶部会留一条黑边
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    window.attributes = window.attributes.apply {
                        layoutInDisplayCutoutMode =
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
            } else {
                // 只改变状态栏底色，底部始终保持沉浸。
                @Suppress("DEPRECATION")
                window.statusBarColor = colorScheme.background.toArgb()
            }
            // 图标亮暗始终跟随深浅主题（两种布局都需要）
            WindowInsetsControllerCompat(window, window.decorView).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    // 深色模式一律禁用玻璃：把 LocalThemeMode 覆盖成 UNIVERSAL，下游所有
    // `LocalThemeMode.current == UNIVERSAL` 的组件（GlassSurface / 导航栏 / 弹层 …）
    // 会整条走实色路径，blur / RenderEffect / RuntimeShader 一次都不会被调用。
    // 浅色模式保持用户选择（外层 ProvideThemeMode 提供的值）。
    val effectiveMode = if (darkTheme) ThemeMode.UNIVERSAL else LocalThemeMode.current

    CompositionLocalProvider(
        LocalIsDarkTheme provides darkTheme,
        LocalWallpaperToStatusBar provides wallpaperToStatusBar,
        LocalThemeMode provides effectiveMode
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}

/** Material You style dynamic color from the system accent color. */
private fun accentScheme(
    ctx: android.content.Context,
    dark: Boolean
): androidx.compose.material3.ColorScheme {
    val fallback = if (dark) 0xFF8B5CF6.toInt() else 0xFF7C69F0.toInt()
    val primary = try {
        android.provider.Settings.Secure.getInt(ctx.contentResolver, "accent_color")
    } catch (t: Throwable) {
        fallback
    }
    val pc = Color(primary)
    return if (dark) darkColorScheme(primary = pc) else lightColorScheme(primary = pc)
}
