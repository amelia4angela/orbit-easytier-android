package com.easytier.ui.glass.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.easytier.ui.glass.GlassLevel
import com.easytier.ui.glass.GlassMotion
import com.easytier.ui.glass.GlassRadius
import com.easytier.ui.glass.GlassSize
import com.easytier.ui.glass.GlassSpace
import com.easytier.ui.glass.LocalGlassBoost
import com.easytier.ui.glass.LocalGlassLevel
import com.easytier.ui.glass.backdrop.GlassMaterial
import com.easytier.ui.glass.backdrop.GlassMaterialPaint
import com.easytier.ui.glass.backdrop.glassCardTint
import com.easytier.ui.glass.backdrop.glassMaterialSpec
import com.easytier.ui.glass.effects.GlassShaderSpec
import com.easytier.ui.glass.effects.LocalGlassRefraction
import com.easytier.ui.glass.effects.drawGlassMaterial
import com.easytier.ui.glass.effects.glassPane
import com.easytier.ui.glass.effects.rememberGlassPerformance
import com.easytier.ui.glass.effects.universalSurface
import com.easytier.ui.glass.glassColors
import com.easytier.ui.glass.glassShape
import com.easytier.ui.theme.LocalThemeMode
import com.easytier.ui.theme.ThemeMode

/**
 * Spring press feedback for glass controls.
 *
 * Same interaction-source pattern as the app's `elasticPress`, but the spring constants come
 * from [GlassMotion] (stiffer press, gentler release) and reduced-motion collapses the transform
 * to a no-op instead of shortening it — a scaling button is exactly the thing users disable.
 */
@Composable
fun Modifier.glassPress(
    enabled: Boolean = true,
    onClick: () -> Unit
): Modifier {
    if (!enabled) return this
    var pressed by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val perf = rememberGlassPerformance()

    LaunchedEffect(interaction) {
        interaction.interactions.collect { event ->
            when (event) {
                is PressInteraction.Press -> pressed = true
                is PressInteraction.Release, is PressInteraction.Cancel -> pressed = false
            }
        }
    }

    val target = if (pressed && !perf.reducedMotion) 0.955f else 1f
    val scale by animateFloatAsState(
        targetValue = target,
        animationSpec = if (pressed) GlassMotion.pressSpring else GlassMotion.releaseSpring,
        label = "glassPressScale"
    )

    return this
        .scale(scale)
        .clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            onClick = onClick
        )
}

/**
 * Core glass pane.
 *
 * 自下而上只有两件事（Phase 2 / Backdrop）：
 *  1. `glassSurface` 一次画完「采样背景 → vibrancy → blur → lens → 底色 → 高光」；
 *  2. 调用方内容。
 *
 * 旧的「先自绘一层模糊背景切片、再叠 fill+sheen+rim」已经删掉 —— 采样源由
 * `GlassBackdropHost` + `GlassSky` 统一录制（见 ui/glass/backdrop/GlassBackdropHost.kt）。
 *
 * 没有采样源（Dialog / Popup 窗口）时自动退化成「只有材质」的乳白面板，
 * 不会崩、也不会画出黑底。
 *
 * @param blurRadius 覆盖材质的模糊半径；null = 用 [GlassMaterial] 预设值
 * @param intensity 0..1 dial for fill alpha / highlight strength
 * @param refraction 折射旋钮（Backdrop 的 lens 参数按它缩放，见 [glassPane]）
 * @param contentPadding padding applied between the rim and [content]
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    level: GlassLevel = LocalGlassLevel.current,
    radius: Dp = GlassRadius.lg,
    shape: Shape = glassShape(radius),
    intensity: Float = 1f,
    blurRadius: Dp? = null,
    shadowElevation: Dp = 0.dp,
    contentPadding: PaddingValues = PaddingValues(GlassSpace.lg),
    refraction: GlassShaderSpec = LocalGlassRefraction.current,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier.glassPane(
            level = level,
            intensity = intensity,
            shape = shape,
            shadowElevation = shadowElevation,
            specular = true,
            refraction = refraction,
            paintFill = true,
            blurOverride = blurRadius
        )
    ) {
        Box(modifier = Modifier.padding(contentPadding), content = content)
    }
}

/**
 * Opaque-ish "stable" material for plain content cards.
 *
 * The design rule for this layer: only navigation, floating controls, buttons and dialogs get
 * real glass; ordinary content stays legible, so it uses a higher-alpha fill and a hairline rim
 * with no sampling at all. **This one deliberately does not use Backdrop** — a settings list with
 * 20 cards must not allocate 20 backdrop samples.
 */
@Composable
fun Modifier.glassStable(
    radius: Dp = GlassRadius.lg,
    shape: Shape = glassShape(radius),
    shadowElevation: Dp = 0.dp
): Modifier {
    // UNIVERSAL：内容卡 = 不透明底 + 0.8dp 描边 + 2dp 起的轻阴影，没有任何高光/薄雾层。
    if (LocalThemeMode.current == ThemeMode.UNIVERSAL) {
        return universalSurface(
            shape = shape,
            shadowElevation = shadowElevation.coerceAtLeast(2.dp)
        )
    }
    val colors = glassColors()
    var result = this
    if (shadowElevation > 0.dp) {
        result = result.shadow(
            elevation = shadowElevation,
            shape = shape,
            clip = false,
            ambientColor = colors.shadow,
            spotColor = colors.shadow
        )
    }
    return result
        .clip(shape)
        .background(colors.stableFill, shape)
        .background(colors.sheenGradient, shape)
        .border(GlassSize.hairline, colors.border, shape)
}

/** Capsule variant — nav bars, chips, pills. */
fun capsuleShape(): RoundedCornerShape = RoundedCornerShape(percent = 50)

/**
 * Content-card material：真玻璃，但**底色保证可读**。
 *
 * 与 [glassStable] 的区别：
 *  - STABLE 完全不采样（20 张卡的设置页不能开 20 个采样）；
 *  - `glassCard` 走 [GlassMaterial.Clear]（2dp 模糊 + 10dp 透镜），且底色换成
 *    [glassCardTint]（stableFill 的 0.78–0.88 α）—— 背景能透出一成，文字对比度不掉。
 *
 * 保留「内容卡强度故意偏低」的原则：导航 / 弹窗 / 悬浮控件 >= 0.9，内容卡 0.15–0.55。
 *
 * @param intensity 0..1 的玻璃强度旋钮（同时影响底色 α 与高光）
 * @param shadowElevation 柔和外阴影，0 = 不投影
 */
@Composable
fun Modifier.glassCard(
    radius: Dp = GlassRadius.lg,
    shape: Shape = glassShape(radius),
    intensity: Float = 0.55f,
    shadowElevation: Dp = 0.dp
): Modifier {
    // UNIVERSAL：设置行/表单卡统一 2–6dp 轻阴影 + 实色底，无 sheen、无描边渐变。
    if (LocalThemeMode.current == ThemeMode.UNIVERSAL) {
        return universalSurface(
            shape = shape,
            shadowElevation = shadowElevation.coerceAtLeast(2.dp)
        )
    }
    val colors = glassColors()
    val boost = LocalGlassBoost.current
    val paint: GlassMaterialPaint = remember(colors, intensity, boost) {
        val spec = glassMaterialSpec(
            material = GlassMaterial.Clear,
            colors = colors,
            intensity = intensity,
            boost = boost
        )
        GlassMaterialPaint(spec.copy(tint = glassCardTint(colors, intensity)))
    }
    return drawGlassMaterial(paint = paint, shape = shape, shadowElevation = shadowElevation)
}
