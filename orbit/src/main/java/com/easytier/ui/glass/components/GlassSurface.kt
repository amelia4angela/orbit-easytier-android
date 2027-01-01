package com.easytier.ui.glass.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.graphicsLayer
import com.easytier.ui.HarmonyEasing
import com.easytier.ui.LocalOrbitMotion
import com.easytier.ui.OrbitMotionMode
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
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
import com.easytier.ui.glass.effects.GlassBackdropSlice
import com.easytier.ui.glass.effects.GlassShaderSpec
import com.easytier.ui.glass.effects.LocalGlassRefraction
import com.easytier.ui.glass.effects.glassSurface
import com.easytier.ui.glass.effects.universalSurface
import com.easytier.ui.glass.glassColors
import com.easytier.ui.glass.glassShape
import com.easytier.ui.theme.LocalThemeMode
import com.easytier.ui.theme.ThemeMode

/** Share the interaction source with clickable so dragging or cancellation releases feedback. */
@Composable
fun Modifier.glassPress(
    enabled: Boolean = true,
    pressScale: Float = GlassMotion.ButtonScale,
    onClick: () -> Unit
): Modifier = glassPress(
    enabled, pressScale,
    if (pressScale == GlassMotion.DangerScale) glassColors().danger else glassColors().accent,
    onClick
)

@Composable
internal fun Modifier.glassPress(
    enabled: Boolean,
    pressScale: Float,
    tint: Color,
    onClick: () -> Unit
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val down by interaction.collectIsPressedAsState()
    val pressed = down && enabled
    val mode = LocalOrbitMotion.current
    val duration = when (pressScale) {
        GlassMotion.CardScale -> 90
        GlassMotion.IconScale -> 70
        else -> GlassMotion.Press
    }
    val release = when (pressScale) {
        GlassMotion.CardScale -> GlassMotion.cardSpring
        GlassMotion.IconScale -> GlassMotion.iconSpring
        GlassMotion.RowScale, GlassMotion.DangerScale -> tween<Float>(GlassMotion.Icon, easing = HarmonyEasing)
        else -> GlassMotion.releaseSpring
    }
    val scale = if (mode == OrbitMotionMode.Full) animateFloatAsState(
        if (pressed) pressScale else 1f,
        animationSpec = if (pressed) tween(duration, easing = HarmonyEasing) else release,
        label = "glassPressScale"
    ) else null
    val target = if (pressed) 0.09f else 0f
    val highlight = if (mode != OrbitMotionMode.Off) animateFloatAsState(
        target, tween(if (pressed || mode == OrbitMotionMode.Reduced) GlassMotion.Press else GlassMotion.Icon,
            easing = HarmonyEasing), label = "pressTint"
    ) else null

    return clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)
        .graphicsLayer {
            scaleX = scale?.value ?: 1f
            scaleY = scaleX
        }
        .drawWithContent {
            drawContent()
            val alpha = highlight?.value ?: target
            if (alpha > 0f) {
                val radius = if (size.width == size.height) size.width / 2f else 10.dp.toPx()
                drawRoundRect(tint, cornerRadius = CornerRadius(radius), alpha = alpha)
            }
        }
}

/**
 * Core glass pane.
 *
 * Layers, bottom → top:
 *  1. blurred copy of the [com.easytier.ui.glass.effects.GlassSky] backdrop (HIGH/BALANCED only)
 *  2. translucent fill + sheen + rim, via [Modifier.glassSurface]
 *  3. caller content
 *
 * Without a [com.easytier.ui.glass.effects.GlassSky] ancestor (or on API < 31) it degrades to
 * the LITE look automatically — the level is mapped through [rememberGlassPerformance].
 *
 * @param blurRadius override for the backdrop blur; defaults to the level's value
 * @param intensity 0..1 dial for fill alpha / rim strength
 * @param refraction AGSL refraction tunables (HIGH + API 33+ only, see GlassRefraction.kt)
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
    val blurDp = blurRadius ?: (
        level.backdropBlur * if (LocalGlassBoost.current > 1.01f) 1.25f else 1f
        ).dp

    // UNIVERSAL：连背景采样层都不组装 —— blur / RenderEffect / RuntimeShader 一次都不会被调用。
    val universal = LocalThemeMode.current == ThemeMode.UNIVERSAL

    Box(modifier = modifier) {
        if (!universal) {
            GlassBackdropSlice(
                modifier = Modifier.matchParentSize(),
                shape = shape,
                blurRadius = blurDp,
                level = level,
                radius = radius,
                refraction = refraction
            )
        }
        Box(
            Modifier
                .matchParentSize()
                .glassSurface(
                    level = level,
                    radius = radius,
                    intensity = intensity,
                    shape = shape,
                    shadowElevation = shadowElevation,
                    refraction = refraction
                )
        )
        Box(modifier = Modifier.padding(contentPadding), content = content)
    }
}

/**
 * Opaque-ish "stable" material for plain content cards.
 *
 * The design rule for this layer: only navigation, floating controls, buttons and dialogs get
 * real (blurred) glass; ordinary content stays legible, so it uses a higher-alpha fill and a
 * hairline rim with no blur at all.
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
 * Content-card material: the same high-alpha [GlassColors.stableFill] that [glassStable] uses,
 * topped by a low-intensity [glassSurface] sheen + rim.
 *
 * This is the one modifier for "glass on ordinary content" — settings rows, form group cards,
 * log panels, list cards, about/privacy blocks. Intensity stays low on purpose: full-strength
 * glass on every card of a scrolling screen is what drops frames, so navigation / dialogs /
 * floating controls keep intensity >= 0.9 while content cards stay in the 0.15–0.25 band.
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
    // One fill + one rim: the stable opaque-ish fill keeps text readable, and
    // glassSurface paints the sheen/rim on top so a card never gets a double outline.
    return result
        .clip(shape)
        .background(colors.stableFill, shape)
        .glassSurface(radius = radius, shape = shape, intensity = intensity)
}
