package com.easytier.ui.theme

import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

/**
 * 全 App 的两套外观，只有这两个值。
 *
 * | 模式 | 何时可用 | 渲染 |
 * |------|----------|------|
 * | [LIQUID_GLASS] | **所有版本** | 液态玻璃：半透明 + 高光/描边，按能力叠加模糊/折射 |
 * | [UNIVERSAL] | 所有版本 | 通用现代 UI：实色/极浅渐变 + 清晰描边 + 轻阴影，零模糊 |
 *
 * 玻璃**不是** 33+ 专属：半透明填充、渐变、发丝描边都是纯 Compose 绘制，API 23 就能画。
 * 版本差异只体现在**叠加效果**上（见 [isFullGlass] / `GlassLevel`）：
 *  - API 33+：背景模糊 + AGSL 边缘折射/色散（完整效果）
 *  - API 31–32：有背景模糊，无折射
 *  - API 23–30：`Modifier.blur` 是 no-op，只有半透明 + 描边 + 阴影（"实验性"档）
 *
 * [UNIVERSAL] 因此不再是「老设备兜底」，而是用户主动选择的**省电/简洁**外观。
 */
enum class ThemeMode {
    LIQUID_GLASS,
    UNIVERSAL
}

/**
 * 主题管理：**全 App 唯一**判断「玻璃长什么样」的地方。
 *
 * 约束（故意写死在这里，业务/组件代码不要再自己判断版本）：
 *  - 玻璃**对所有受支持版本开放** —— [isGlassAvailable] 恒为 true（minSdk 23 起）。
 *  - [isFullGlass] 才是真正的能力线（`RuntimeShader` = API 33+），低版本据此标「实验性」。
 *  - 所有版本默认 [ThemeMode.LIQUID_GLASS]，用户可随时关成 [ThemeMode.UNIVERSAL]。
 *  - 持久化复用既有的 `easytier_theme` SharedPreferences（与 dark_theme / bg_mode 同一个文件），
 *    不引入 DataStore。
 */
object AppThemeManager {

    /** 与 `dark_theme` / `dynamic_color` / `bg_mode` 共用的 prefs 文件。 */
    private const val PREFS = "easytier_theme"

    /** 外观模式键：`LIQUID_GLASS` / `UNIVERSAL`（enum name）。 */
    const val KEY_MODE = "ui_theme_mode"

    /** 从未选择过时的默认值 —— 所有版本默认都上玻璃。 */
    val DEFAULT_MODE = ThemeMode.LIQUID_GLASS

    /**
     * 玻璃是否可用 —— **所有受支持版本都能用**（minSdk 23）。
     *
     * 半透明填充 / 渐变 / 描边 / 阴影全是纯 Compose 绘制，不依赖任何高版本 API；
     * 降到 LITE 档时只是没有背景模糊，视觉语言仍然成立。
     */
    fun isGlassAvailable(): Boolean = true

    /**
     * **完整**玻璃能力 —— 真模糊 + AGSL 边缘折射，只有 API 33+ 有。
     *
     * 低版本渲染的是 LITE 档（无模糊无折射），设置页据此标「实验性」，让用户知道
     * 自己看到的效果和老设备上别人看到的不一样。
     */
    fun isFullGlass(): Boolean = Build.VERSION.SDK_INT >= 33

    /** 背景模糊能力（`Modifier.blur` 是 API 31+；以下为 no-op）。 */
    fun supportsBackdropBlur(): Boolean = Build.VERSION.SDK_INT >= 31

    /**
     * 兼容旧调用点：语义 = 玻璃可用。
     *
     * 以前这里是 `SDK_INT >= 33` 的硬闸门，把 <33 的整条玻璃路径都掐掉了。
     * 现在恒为 true，真正的分级交给 `GlassLevel.auto()` 与 [isFullGlass]。
     */
    fun isGlassCapable(): Boolean = isGlassAvailable()

    /** 动态取色（Android 8.1+ 的 accent_color）。只是取色的版本闸门，与玻璃无关。 */
    fun supportsDynamicColor(): Boolean = Build.VERSION.SDK_INT >= 27

    /**
     * 读取用户*存过*的模式。<33 强制 [ThemeMode.UNIVERSAL]，不看存储值。
     * 已存但解析不出来（跨版本改名/脏数据）时回落默认值。
     */
    fun readMode(ctx: Context): ThemeMode {
        if (!isGlassAvailable()) return ThemeMode.UNIVERSAL
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MODE, null) ?: return DEFAULT_MODE
        return runCatching { ThemeMode.valueOf(raw) }.getOrDefault(DEFAULT_MODE)
    }

    /** 持久化用户选择（异步 apply，不阻塞 UI 线程）。 */
    fun writeMode(ctx: Context, mode: ThemeMode) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODE, mode.name)
            .apply()
    }

    /** 真正生效的模式 = 能力闸门 + 存储值。 */
    fun effectiveMode(ctx: Context): ThemeMode =
        if (!isGlassAvailable()) ThemeMode.UNIVERSAL else readMode(ctx)
}

/**
 * 当前生效的 [ThemeMode]。
 *
 * 默认值是 [ThemeMode.UNIVERSAL]：任何没有显式提供该 Local 的组合（预览、被遗忘的入口、
 * 独立 Activity）都拿到**最安全**的那套渲染 —— 不会意外构造 RuntimeShader。
 */
val LocalThemeMode = staticCompositionLocalOf { ThemeMode.UNIVERSAL }

/**
 * 切换入口。设置页开关只调用它，不持有任何状态：
 * 状态住在 [rememberThemeModeController]（挂在 setContent 顶层），所以切换只触发重组，
 * **不重建 Activity**、不丢 pageStack / subPage。
 */
val LocalSetThemeMode = staticCompositionLocalOf<(ThemeMode) -> Unit> { { } }

/**
 * 主题状态持有者。[mode] 写入即持久化，同时作为 [LocalThemeMode] 的来源。
 */
@Stable
class ThemeModeController internal constructor(
    private val state: MutableState<ThemeMode>,
    private val ctx: Context
) {
    /** 当前生效模式（<33 恒为 UNIVERSAL）。 */
    val mode: ThemeMode get() = state.value

    val glassCapable: Boolean get() = AppThemeManager.isGlassCapable()

    /** 用户点开关：改状态（触发全 App 重组）+ 落盘。 */
    fun set(next: ThemeMode) {
        if (!glassCapable) return
        state.value = next
        AppThemeManager.writeMode(ctx, next)
    }

    fun toggle() = set(if (mode == ThemeMode.LIQUID_GLASS) ThemeMode.UNIVERSAL else ThemeMode.LIQUID_GLASS)
}

/** 把主题状态放到当前组合的根上（MainActivity / ConfigEditActivity 的 setContent 各一次）。 */
@Composable
fun rememberThemeModeController(): ThemeModeController {
    val ctx = LocalContext.current
    val state = remember(ctx) { mutableStateOf(AppThemeManager.effectiveMode(ctx)) }
    return remember(ctx, state) { ThemeModeController(state, ctx) }
}

/**
 * 提供 [LocalThemeMode] / [LocalSetThemeMode]。
 *
 * 必须包在 `EasyTierTheme` **外层**（或与其同级的最外层）：整棵树（含 Dialog/Popup 子组合）
 * 都要能读到，切换才会即时生效。
 */
@Composable
fun ProvideThemeMode(content: @Composable () -> Unit) {
    val controller = rememberThemeModeController()
    CompositionLocalProvider(
        LocalThemeMode provides controller.mode,
        LocalSetThemeMode provides { next -> controller.set(next) },
        content = content
    )
}

/**
 * 过渡时长（ms）：UNIVERSAL 下按 60% 缩短（260 → 156、240 → 144 …），玻璃模式原样返回。
 *
 * 直接写在 `tween(...)` 里即可，保证「Universal 动效减半、任何过渡 ≤ 200ms」这条规则
 * 只在一个地方定义。
 */
@Composable
fun motionMs(baseMs: Int): Int =
    if (LocalThemeMode.current == ThemeMode.UNIVERSAL) baseMs * 6 / 10 else baseMs
