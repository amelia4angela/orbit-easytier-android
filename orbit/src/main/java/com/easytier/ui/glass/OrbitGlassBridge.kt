package com.easytier.ui.glass

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import com.easytier.glass.GlassMaterial
import com.easytier.glass.orbitGlass
import com.easytier.ui.glass.components.glassCard
import com.easytier.ui.theme.AppThemeManager
import com.easytier.ui.theme.LocalIsDarkTheme
import com.easytier.ui.theme.LocalThemeMode
import com.easytier.ui.theme.ThemeMode

/**
 * 阶段四的临时开关：新版玻璃（`:glass` 模块的 Orbit Glass）是否接管视觉。
 *
 * 这是一条**调试开关**，不是正式功能：用户可以在「设置 → 主题 → 外观」最底部一键对比新旧材质，
 * 关掉后所有接入点立刻回退到旧的 [com.easytier.ui.glass.effects.glassSurface] 链路，
 * 出问题也能自救。
 *
 * 状态住在进程内的 snapshot state 里（[mutableStateOf]），所以切换只触发重组、不重建 Activity；
 * 落盘复用既有的 `easytier_theme` SharedPreferences，key = [KEY]。
 */
object OrbitGlassSetting {

    /** 与 `dark_theme` / `bg_mode` / `ui_theme_mode` 共用的 prefs 文件。 */
    private const val PREFS = "easytier_theme"

    /** 新玻璃开关的持久化键。 */
    const val KEY = "orbit_glass_enabled"

    /** 默认开启：装上就能看到新材质，关掉才回退。 */
    const val DEFAULT = true

    /** 进程内唯一状态；被组合读取 → 写入即重组。 */
    private val state = mutableStateOf(DEFAULT)
    private var loaded = false

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 首次读取时从磁盘同步（applicationContext，避免泄漏 Activity）。 */
    fun ensureLoaded(ctx: Context) {
        if (loaded) return
        loaded = true
        state.value = prefs(ctx).getBoolean(KEY, DEFAULT)
    }

    /** 当前值。在 composable 里调用 → 读的是 snapshot state，写入会自动重组。 */
    @Composable
    fun enabled(): Boolean {
        // 调试开关已从设置页移除：新版玻璃**恒启用**，不再读磁盘值。
        // 旧版本可能存过 false，这里直接忽略，保证所有用户看到一致的新材质。
        return true
    }

    /** 切换并落盘（apply，不阻塞 UI 线程）。 */
    fun set(ctx: Context, enabled: Boolean) {
        ensureLoaded(ctx)
        state.value = enabled
        prefs(ctx).edit().putBoolean(KEY, enabled).apply()
    }
}

/**
 * 新玻璃此刻是否真的接管渲染。
 *
 * * 调试开关关掉 → `false`（回退旧材质）。
 * * Android 13+ 用户主动关掉「Liquid Glass 效果」→ `false`：那是用户选择，尊重它。
 * * Android 12 及以下：`UNIVERSAL` 是强制兜底而不是用户选择，所以新玻璃照常渲染
 *   —— 它不模糊、不折射，23 上的 MINIMAL 档只画底色 + 描边，老设备也能跑。
 */
@Composable
fun rememberOrbitGlassActive(): Boolean {
    val switchOn = OrbitGlassSetting.enabled()
    if (!switchOn) return false
    val mode = LocalThemeMode.current
    return mode == ThemeMode.LIQUID_GLASS || !AppThemeManager.isGlassCapable()
}

/**
 * 内容卡材质的迁移入口：一行替换旧的 `.glassCard(radius = ...)`。
 *
 * 开着新玻璃时 = [orbitGlass]（只改绘制，尺寸/内边距/点击行为一律不动）；
 * 关掉时 = 原来的 [glassCard]，两者的圆角半径与语义一致，方便 A/B 对比。
 */
@Composable
fun Modifier.orbitGlassCard(
    /**
     * 材质**层级**（L1~L4）。传了就覆盖 radius / material 的默认值；
     * 不传（null）则完全保持原有默认行为 —— 39 处历史调用点零变化。
     *
     * 目标：同页卡片按业务重要性自动分层，而不是所有卡片长一个样。
     * 具体映射见 [GlassTier]。
     */
    tier: GlassTier? = null,
    radius: Dp = tier?.radius ?: GlassRadius.sm,
    material: GlassMaterial = tier?.material ?: GlassMaterial.Regular,
    /** 显式形状（旧 milkyGlass 的 shape 参数）：不传则由 radius 推导连续圆角。 */
    shape: Shape? = null,
    /**
     * 旧 `glassCard(intensity=…)` 的兼容参数。
     *
     * 旧体系用单一 intensity 数字控制填充浓度，新体系用 [GlassMaterial] 五档语义化表达。
     * 这里按密度阈值映射，让历史调用点升级到新玻璃时**保持视觉意图**而不是一刀切：
     *  ≤0.25 → [GlassMaterial.Clear]（极薄，背景透出为主）
     *  ≤0.60 → [GlassMaterial.Regular]（默认乳白）
     *   >0.60 → [GlassMaterial.Frosted]（密实，文字对比优先）
     */
    intensity: Float? = null,
    /** 旧 `glassCard(shadowElevation=…)` 的兼容参数：新玻璃阴影由材质自身决定，接收但不生效。 */
    @Suppress("UNUSED_PARAMETER") shadowElevation: Dp? = null
): Modifier =
    if (rememberOrbitGlassActive()) {
        orbitGlass(
            // 优先级：tier > intensity > material 默认值。
            // tier 是"层级语义"，必须压过旧的 intensity 数字——
            // 否则调用点残留的 intensity = 1.15f 会被映射回 Frosted，
            // 把 PRIMARY/SECONDARY/SUBTLE 三档全压成同一档，层级就白打了。
            material = when {
                tier != null -> tier.material
                intensity != null -> when {
                    intensity <= 0.25f -> GlassMaterial.Clear
                    intensity <= 0.60f -> GlassMaterial.Regular
                    else -> GlassMaterial.Frosted
                }
                else -> material
            },
            shape = shape,
            radius = radius,
            accent = glassColors().accent,
            dark = LocalIsDarkTheme.current
        )
    } else {
        glassCard(radius = radius)
    }
