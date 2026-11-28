package com.easytier.ui.glass.backdrop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.easytier.ui.glass.GlassColors
import com.easytier.ui.glass.GlassLevel
import com.easytier.ui.glass.LocalGlassBoost
import com.easytier.ui.glass.glassColors
import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow

/**
 * 玻璃材质预设 —— 全 App 玻璃强度的唯一出处。
 *
 * 五种材质覆盖了现有 [com.easytier.ui.glass.components] 里的所有场景，组件不再自己决定
 * 「模糊几 px / 白色几成」：
 *
 * | 材质        | blur | lens(高度/强度) | tint            | 用途                       |
 * |-------------|------|-----------------|-----------------|----------------------------|
 * | Clear       | 2dp  | 10 / 10         | 极淡白          | 大面板、需要透背景的内容卡 |
 * | Regular     | 8dp  | 24 / 24         | 中等乳白        | 默认卡片 / 导航 / 顶栏     |
 * | Frosted     | 16dp | 6 / 6           | 较厚白          | 弹窗、Sheet、乳白面板      |
 * | Tinted      | 8dp  | 18 / 18         | accent 淡色     | 选中态、强调按钮           |
 * | Interactive | 8dp  | 24（按压→40）   | 中等白          | 可点击按钮 / 胶囊          |
 *
 * 参数全部在 [GlassMaterialSpec] 里，`effects { }` 只负责按数值调用 Backdrop 的效果函数；
 * 数值变了就重建一次 lambda（`remember` 缓存），不会每帧分配。
 */
enum class GlassMaterial(val labelZh: String, val labelEn: String) {
    Clear("通透", "Clear"),
    Regular("标准", "Regular"),
    Frosted("磨砂", "Frosted"),
    Tinted("着色", "Tinted"),
    Interactive("交互", "Interactive");

    companion object {
        /**
         * 质量档 → 材质。LITE 在调用方就被短路到 Universal 材质了，这里给它 Clear 只是
         * 为了让映射完备（编译期穷尽，运行期不会走到）。
         */
        fun fromLevel(level: GlassLevel): GlassMaterial = when (level) {
            GlassLevel.HIGH -> Regular
            GlassLevel.BALANCED -> Clear
            GlassLevel.LITE -> Clear
        }
    }
}

/**
 * 一个材质实例的全部渲染参数（已经算好 Dp / Color，`effects` 里只做 `toPx()`）。
 *
 * 全部是值类型 + [Immutable]，所以 `remember(spec)` 只在数值真变时重建 paint。
 *
 * @property blurDp Backdrop `blur()` 半径
 * @property lensHeightDp Backdrop `lens()` 的 refractionHeight（折射带宽度）
 * @property lensAmountDp Backdrop `lens()` 的 refractionAmount（折射位移强度）
 * @property chromaticAberration 是否开色散（R/G/B 分通道弯折，只有着色面开）
 * @property vibrancy 是否让采样色彩更饱和（vibrancy）
 * @property tint 面板底色（画在采样背景之上、内容之下）
 * @property highlight 边缘高光；null = 不画
 * @property innerShadow 内阴影；null = 不画
 * @property specular 0..1 高光强度系数（沿用旧 API 的 `specular` / `intensity` 语义）
 */
@Immutable
data class GlassMaterialSpec(
    val material: GlassMaterial,
    val blurDp: Dp,
    val lensHeightDp: Dp,
    val lensAmountDp: Dp,
    val chromaticAberration: Boolean,
    val vibrancy: Boolean,
    val tint: Color,
    val highlight: Highlight?,
    val innerShadow: InnerShadow?
) {
    /** 该材质是否有真实光学效果（0 模糊 + 0 折射 = 纯材质）。 */
    val hasOptics: Boolean get() = blurDp > 0.dp || lensAmountDp > 0.dp
}

/**
 * 纯计算：材质 + 主题 + 强度 → [GlassMaterialSpec]。
 *
 * 非 @Composable，方便 [com.easytier.ui.animation.GlassMorph] 在弹簧里插值。
 *
 * @param intensity 0..1 的旧旋钮（`glassSurface(intensity=)`）：只缩放底色 α 与高光强度，
 *   不改折射/模糊 —— 保证「调淡」不会让玻璃变成塑料
 * @param boost 图片背景系数（[LocalGlassBoost]）：花色背景上底色更实，文字才站得住
 * @param blurOverride 旧 `GlassSurface(blurRadius=)` 参数：非 null 时覆盖预设模糊半径
 * @param lensScale 折射强度系数（由 `GlassShaderSpec.refractionStrength` 归一化而来）
 */
fun glassMaterialSpec(
    material: GlassMaterial,
    colors: GlassColors,
    intensity: Float = 1f,
    boost: Float = 1f,
    blurOverride: Dp? = null,
    lensScale: Float = 1f
): GlassMaterialSpec {
    val base = when (material) {
        // 大面板：几乎不模糊，只做一点真背景采样 + 轻微透镜，保证「透」但不脏
        GlassMaterial.Clear -> Triple(2.dp, 10.dp, 10.dp)
        // 默认：8dp 模糊 + 24dp 透镜，iOS 26 的基准观感
        GlassMaterial.Regular -> Triple(8.dp, 24.dp, 24.dp)
        // 弹窗 / Sheet：模糊拉满、透镜收小 —— 厚磨砂，文字压得住
        GlassMaterial.Frosted -> Triple(16.dp, 6.dp, 6.dp)
        // 选中态 / 强调：中等模糊 + 中等透镜 + 色散
        GlassMaterial.Tinted -> Triple(8.dp, 18.dp, 18.dp)
        // 按钮 / 胶囊：与 Regular 同档，按压时由 GlassMorph 把透镜推到 40dp
        GlassMaterial.Interactive -> Triple(8.dp, 24.dp, 24.dp)
    }
    val scale = intensity.coerceIn(0.15f, 1.5f)
    val tintAlpha = (tintFor(material, colors).alpha * scale * boost.coerceIn(1f, 1.6f))
        .coerceIn(0f, 0.92f)
    val specular = (highlightFor(material).alpha * scale).coerceIn(0f, 1f)

    return GlassMaterialSpec(
        material = material,
        blurDp = blurOverride ?: base.first,
        lensHeightDp = base.second,
        lensAmountDp = base.third * lensScale.coerceIn(0f, 1.6f),
        chromaticAberration = material == GlassMaterial.Tinted ||
            material == GlassMaterial.Interactive,
        // 厚磨砂不做 vibrancy：饱和度拉高会让白色弹窗发青
        vibrancy = material != GlassMaterial.Frosted,
        tint = tintFor(material, colors).copy(alpha = tintAlpha),
        highlight = highlightFor(material).copy(alpha = specular),
        innerShadow = innerShadowFor(material)
    )
}

/**
 * 预设底色（α 是「基准 α」，[glassMaterialSpec] 会再乘 intensity / boost）。
 *
 * 深色模式全部走低 α 白雾 —— 面板仍是深色，白字可读；浅色模式靠更高 α 的白压住花色背景。
 */
private fun tintFor(material: GlassMaterial, colors: GlassColors): Color {
    val dark = colors.isDark
    return when (material) {
        GlassMaterial.Clear -> Color.White.copy(alpha = if (dark) 0.06f else 0.16f)
        GlassMaterial.Regular -> Color.White.copy(alpha = if (dark) 0.12f else 0.50f)
        // 与旧「乳白玻璃」同一组数值（0.78 → 0.56 / 0.10 → 0.05），只保留一层均值 α
        GlassMaterial.Frosted -> Color.White.copy(alpha = if (dark) 0.18f else 0.76f)
        GlassMaterial.Tinted -> colors.accent.copy(alpha = if (dark) 0.26f else 0.22f)
        GlassMaterial.Interactive -> Color.White.copy(alpha = if (dark) 0.10f else 0.38f)
    }
}

/** 与旧观察一致的高光变体：边缘朝光的 Default，厚磨砂用更柔的 Ambient。 */
private fun highlightFor(material: GlassMaterial): Highlight = when (material) {
    GlassMaterial.Clear -> Highlight.Default.copy(alpha = 0.32f)
    GlassMaterial.Regular -> Highlight.Default.copy(alpha = 0.50f)
    GlassMaterial.Frosted -> Highlight.Ambient.copy(alpha = 0.55f)
    GlassMaterial.Tinted -> Highlight.Default.copy(alpha = 0.45f)
    GlassMaterial.Interactive -> Highlight.Default.copy(alpha = 0.55f)
}

/** 内阴影只在「有厚度感」的材质上开，Clear 保持完全通透。 */
private fun innerShadowFor(material: GlassMaterial): InnerShadow? = when (material) {
    GlassMaterial.Clear -> null
    GlassMaterial.Regular -> InnerShadow(radius = 6.dp, alpha = 0.10f)
    GlassMaterial.Frosted -> InnerShadow(radius = 10.dp, alpha = 0.14f)
    GlassMaterial.Tinted -> InnerShadow(radius = 6.dp, alpha = 0.10f)
    GlassMaterial.Interactive -> InnerShadow(radius = 8.dp, alpha = 0.12f)
}

/**
 * 内容卡专用底色：**必须可读**。
 *
 * `glassCard` 以前是一层 95% 不透明的 stableFill。换成 Backdrop 后如果直接按 Clear 的
 * 0.16 α 上色，设置页的深色小字压在照片上会糊成一片。所以内容卡的底色单独取
 * `GlassColors.stableFill`，α 按 intensity 在 0.78–0.88 之间：留一成左右的背景透出来
 * （「这是玻璃」），又能保证对比度。
 */
fun glassCardTint(colors: GlassColors, intensity: Float = 0.55f): Color {
    val alpha = (0.76f + 0.22f * intensity.coerceIn(0f, 1f)).coerceIn(0f, 0.92f)
    return colors.stableFill.copy(alpha = alpha)
}

/**
 * 自绘组件（Chip / Switch / Slider 轨道）用的材质底色。
 *
 * 这些元素太小，不值得单独开一条 Backdrop 采样（一个 34dp 胶囊采样整屏背景，
 * 收益远小于一层额外 GraphicsLayer 的成本），所以只取预设的颜色 token，
 * 保证它们和新玻璃面板同一套色温。
 */
fun glassMaterialTint(material: GlassMaterial, colors: GlassColors): Color =
    tintFor(material, colors)

/**
 * 编译好的绘制包：把 [GlassMaterialSpec] 折成 Backdrop 需要的几个 lambda。
 *
 * **为什么要有这一层**：`Modifier.drawBackdrop` 的 `effects` / `highlight` /
 * `innerShadow` / `onDrawSurface` 都是普通 lambda（不是 @Composable），而
 * `DrawBackdropElement.equals` 按**引用**比较它们 —— 每次重组新建一个 lambda 会让
 * 节点每帧 `invalidateDrawCache()`。把 lambda 收进这个 @Stable 对象并在
 * `remember(spec)` 里创建，引用就跟着 spec 一起稳定。
 */
@Stable
class GlassMaterialPaint(val spec: GlassMaterialSpec) {

    val effects: BackdropEffectScope.() -> Unit = {
        if (spec.vibrancy) vibrancy()
        if (spec.blurDp > 0.dp) blur(spec.blurDp.toPx())
        if (spec.lensAmountDp > 0.dp && spec.lensHeightDp > 0.dp) {
            lens(
                refractionHeight = spec.lensHeightDp.toPx(),
                refractionAmount = spec.lensAmountDp.toPx(),
                chromaticAberration = spec.chromaticAberration
            )
        }
    }

    val highlight: () -> Highlight? = { spec.highlight }

    val innerShadow: () -> InnerShadow? = { spec.innerShadow }

    /** 底色；α 为 0 时返回 null，`drawBackdrop` 会整段跳过（不分配 draw 调用）。 */
    val drawSurface: (DrawScope.() -> Unit)? =
        if (spec.tint.alpha > 0.001f) {
            { drawRect(spec.tint) }
        } else {
            null
        }
}

/** [rememberGlassMaterialPaint] 的缓存键：只有这些输入变了才重建 spec / lambda。 */
@Composable
fun rememberGlassMaterialPaint(
    material: GlassMaterial,
    intensity: Float = 1f,
    blurOverride: Dp? = null,
    lensScale: Float = 1f,
    colors: GlassColors = glassColors(),
    boost: Float = LocalGlassBoost.current,
    specular: Boolean = true
): GlassMaterialPaint {
    val spec = remember(material, intensity, blurOverride, lensScale, colors, boost, specular) {
        val base = glassMaterialSpec(
            material = material,
            colors = colors,
            intensity = intensity,
            boost = boost,
            blurOverride = blurOverride,
            lensScale = lensScale
        )
        // 旧 API 的 specular=false = 不要那层斜向高光；Backdrop 里高光就是 Highlight，
        // 置 null 后节点整段跳过，一点绘制都不产生。
        if (specular) base else base.copy(highlight = null)
    }
    return remember(spec) { GlassMaterialPaint(spec) }
}
