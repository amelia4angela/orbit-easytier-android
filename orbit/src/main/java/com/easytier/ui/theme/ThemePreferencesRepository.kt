package com.easytier.ui.theme

import android.content.Context
import android.content.SharedPreferences
import com.easytier.glass.GlassMaterialConfig

/**
 * 玻璃效果强度（EasyTier Next 阶段 A 新增）。
 *
 * 只影响**玻璃材质的表现参数**（模糊半径倍率 / 高光强度 / 描边透明度），
 * 不改变「有没有玻璃」—— 那是 [ThemeMode] 的职责。
 * 低端设备或用户在设置页下调后，可减半模糊半径，显著降低 GPU 开销。
 */
enum class GlassIntensity {
    /** 克制：模糊半径 ×0.6，高光减半 —— 省电/低端机 */
    SUBTLE,
    /** 标准：项目当前视觉（默认） */
    STANDARD,
    /** 浓郁：模糊半径 ×1.35，高光加强 —— 视觉优先 */
    VIVID;

    companion object {
        fun parse(raw: String?): GlassIntensity =
            runCatching { valueOf(raw ?: "") }.getOrDefault(STANDARD)
    }
}

/**
 * 性能模式（EasyTier Next 阶段 A 新增）。
 *
 * 与 [GlassIntensity] 不同：这里管的是**功能取舍**（刷新频率、动画、模糊是否启用），
 * 是「一档总开关」，会联合决定多个子项。适用于老机型、后台保活优先、低电量场景。
 */
enum class PerformanceMode {
    /** 省电：关动画、放慢日志/网络刷新、玻璃降为 SUBTLE */
    POWER_SAVE,
    /** 均衡：默认 */
    BALANCED,
    /** 性能：动画全开、刷新更快、玻璃用用户选择值 */
    PERFORMANCE;

    companion object {
        fun parse(raw: String?): PerformanceMode =
            runCatching { valueOf(raw ?: "") }.getOrDefault(BALANCED)
    }
}

/**
 * 主题与外观偏好的**唯一**读写入口（EasyTier Next 阶段 A 架构地基）。
 *
 * 设计原则：
 *  1. **不重复实现** —— 主题类型（[ThemeMode]）继续由 [AppThemeManager] 负责，
 *     这里只做委托。AppThemeManager 已经承载了「API 33 能力闸门」这个关键逻辑，
 *     复制一份必然分叉。
 *  2. **同一个 prefs 文件** —— 沿用 `easytier_theme`，键名与旧代码完全一致
 *     （`ui_theme_mode` / `dark_theme`），所以既有用户数据零迁移、零丢失。
 *  3. **不引入 DataStore** —— 按确认的第一阶段方案，继续 SharedPreferences。
 *  4. 页面不再各自 `getSharedPreferences`，一律走这里；新增外观项也只加在这里。
 *
 * 迁移说明：本文件落地时**不修改任何现有调用点**（AppThemeManager / MainActivity /
 * SettingsPages 原样读旧键），只提供一个统一入口供后续页面逐步切换 ——
 * 因为旧键新键是同一个，两种写法读写的是同一份数据，可以并存，随时可回滚。
 */
object ThemePreferencesRepository {

    /** 与 `dark_theme` / `dynamic_color` / `bg_mode` / `ui_theme_mode` 共用的文件。 */
    private const val PREFS = "easytier_theme"

    private const val KEY_DARK = "dark_theme"
    private const val KEY_GLASS = "glass_intensity"
    private const val KEY_ANIM = "anim_enabled"
    private const val KEY_PERF = "performance_mode"
    /** 壁纸延伸至状态栏（Edge-to-Edge 沉浸式）。与玻璃开关**完全独立**。 */
    private const val KEY_WALLPAPER_STATUS_BAR = "wallpaper_status_bar"

    // ── 材质引擎（GlassMaterialConfig）的持久化键 ──
    // 与 ui_theme_mode / glass_intensity 分开存：那两者是"档位"，这里是"倍率微调"。
    private const val KEY_GME_GLASS = "gme_glass_enabled"
    private const val KEY_GME_BLUR = "gme_blur_enabled"
    private const val KEY_GME_OPACITY = "gme_opacity_mul"
    private const val KEY_GME_BLUR_MUL = "gme_blur_mul"
    private const val KEY_GME_SHADOW = "gme_shadow_mul"
    private const val KEY_GME_BORDER = "gme_border_mul"
    private const val KEY_GME_HIGHLIGHT = "gme_highlight_mul"
    private const val KEY_GME_CORNER = "gme_corner_mul"
    private const val KEY_GME_TINT_COLOR = "gme_tint_color"
    private const val KEY_GME_TINT_MUL = "gme_tint_mul"

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun edit(ctx: Context): SharedPreferences.Editor = prefs(ctx).edit()

    // ── 1. 主题类型（委托 AppThemeManager，不重复）────────────────────────

    /** 当前生效的主题（已含 API 33 能力闸门）。 */
    fun themeMode(ctx: Context): ThemeMode = AppThemeManager.effectiveMode(ctx)

    /** 写入主题选择（<33 时 AppThemeManager 会忽略）。 */
    fun setThemeMode(ctx: Context, mode: ThemeMode) = AppThemeManager.writeMode(ctx, mode)

    /** 本机是否支持液态玻璃。 */
    fun isGlassCapable(): Boolean = AppThemeManager.isGlassCapable()

    // ── 2. 浅色 / 深色 ────────────────────────────────────────────────────

    fun isDarkTheme(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_DARK, false)

    fun setDarkTheme(ctx: Context, dark: Boolean) {
        edit(ctx).putBoolean(KEY_DARK, dark).apply()
    }

    // ── 3. 玻璃效果强度 ──────────────────────────────────────────────────

    fun glassIntensity(ctx: Context): GlassIntensity =
        GlassIntensity.parse(prefs(ctx).getString(KEY_GLASS, null))

    fun setGlassIntensity(ctx: Context, level: GlassIntensity) {
        edit(ctx).putString(KEY_GLASS, level.name).apply()
    }

    /**
     * 实际生效的玻璃强度 = 用户选择 + 性能模式约束。
     * [PerformanceMode.POWER_SAVE] 时强制降到 [GlassIntensity.SUBTLE]。
     */
    fun effectiveGlassIntensity(ctx: Context): GlassIntensity =
        if (performanceMode(ctx) == PerformanceMode.POWER_SAVE) GlassIntensity.SUBTLE
        else glassIntensity(ctx)

    // ── 4. 动画开关 ──────────────────────────────────────────────────────

    fun isAnimationEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ANIM, true)

    fun setAnimationEnabled(ctx: Context, enabled: Boolean) {
        edit(ctx).putBoolean(KEY_ANIM, enabled).apply()
    }

    /** 实际生效的动画开关：性能模式为 POWER_SAVE 时强制关闭。 */
    fun effectiveAnimationEnabled(ctx: Context): Boolean =
        performanceMode(ctx) != PerformanceMode.POWER_SAVE && isAnimationEnabled(ctx)

    // ── 6. 壁纸延伸至状态栏（Edge-to-Edge 沉浸式）────────────────────────

    /**
     * 壁纸是否延伸到状态栏区域。
     *
     * **默认 false**：保持项目既有的「状态栏涂主题背景色」行为，
     * 用户主动开启才切到 edge-to-edge —— 不改变老用户升级后看到的外观。
     * 与主题模式（玻璃）/ 深浅色 / 玻璃强度**完全独立**，互不影响。
     */
    fun isWallpaperToStatusBar(ctx: Context): Boolean =
        prefs(ctx).getBoolean(KEY_WALLPAPER_STATUS_BAR, false)

    fun setWallpaperToStatusBar(ctx: Context, enabled: Boolean) {
        edit(ctx).putBoolean(KEY_WALLPAPER_STATUS_BAR, enabled).apply()
    }

    // ── 7. 材质引擎倍率（GlassMaterialConfig）──────────────────────────────

    /**
     * 读取材质引擎配置。
     *
     * 缺省值直接取 [GlassMaterialConfig.Snapshot] 的构造默认（倍率全 1.0）——
     * 用户从没调过时，读出来的就是「与引擎引入前完全一致」的那一套参数。
     * 不做任何隐式迁移，也不和 `ui_theme_mode` / `glass_intensity` 抢语义。
     */
    fun readGlassMaterial(ctx: Context): GlassMaterialConfig.Snapshot {
        val p = prefs(ctx)
        val d = GlassMaterialConfig.Snapshot()
        return GlassMaterialConfig.Snapshot(
            glassEnabled = p.getBoolean(KEY_GME_GLASS, d.glassEnabled),
            blurEnabled = p.getBoolean(KEY_GME_BLUR, d.blurEnabled),
            opacityMul = p.getFloat(KEY_GME_OPACITY, d.opacityMul),
            blurMul = p.getFloat(KEY_GME_BLUR_MUL, d.blurMul),
            shadowMul = p.getFloat(KEY_GME_SHADOW, d.shadowMul),
            borderMul = p.getFloat(KEY_GME_BORDER, d.borderMul),
            highlightMul = p.getFloat(KEY_GME_HIGHLIGHT, d.highlightMul),
            cornerMul = p.getFloat(KEY_GME_CORNER, d.cornerMul),
            tintColorArgb = p.getInt(KEY_GME_TINT_COLOR, d.tintColorArgb),
            tintMul = p.getFloat(KEY_GME_TINT_MUL, d.tintMul)
        )
    }

    /** 写入材质引擎配置（滑块每动一下就落盘；apply 不阻塞 UI 线程）。 */
    fun writeGlassMaterial(ctx: Context, s: GlassMaterialConfig.Snapshot) {
        edit(ctx)
            .putBoolean(KEY_GME_GLASS, s.glassEnabled)
            .putBoolean(KEY_GME_BLUR, s.blurEnabled)
            .putFloat(KEY_GME_OPACITY, s.opacityMul)
            .putFloat(KEY_GME_BLUR_MUL, s.blurMul)
            .putFloat(KEY_GME_SHADOW, s.shadowMul)
            .putFloat(KEY_GME_BORDER, s.borderMul)
            .putFloat(KEY_GME_HIGHLIGHT, s.highlightMul)
            .putFloat(KEY_GME_CORNER, s.cornerMul)
            .putInt(KEY_GME_TINT_COLOR, s.tintColorArgb)
            .putFloat(KEY_GME_TINT_MUL, s.tintMul)
            .apply()
    }

    // ── 5. 性能模式 ──────────────────────────────────────────────────────

    fun performanceMode(ctx: Context): PerformanceMode =
        PerformanceMode.parse(prefs(ctx).getString(KEY_PERF, null))

    fun setPerformanceMode(ctx: Context, mode: PerformanceMode) {
        edit(ctx).putString(KEY_PERF, mode.name).apply()
    }

    // ── 一致性：一次性读全部（设置页渲染用，避免多次开 prefs）─────────────

    /** 外观偏好快照。设置页/主题层可用它一次读全，减少多次 IO。 */
    data class Snapshot(
        val themeMode: ThemeMode,
        val darkTheme: Boolean,
        val glassIntensity: GlassIntensity,
        val animationEnabled: Boolean,
        val performanceMode: PerformanceMode,
        val glassCapable: Boolean
    )

    fun snapshot(ctx: Context): Snapshot = Snapshot(
        themeMode = themeMode(ctx),
        darkTheme = isDarkTheme(ctx),
        glassIntensity = effectiveGlassIntensity(ctx),
        animationEnabled = effectiveAnimationEnabled(ctx),
        performanceMode = performanceMode(ctx),
        glassCapable = isGlassCapable()
    )
}
