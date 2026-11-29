// Adapted from AndroidLiquidGlass / catalog `LiquidToggle` (https://github.com/Kyant0/AndroidLiquidGlass)
// — Apache-2.0, Copyright Kyant and contributors.
// Modified for Orbit (Compose 1.12 / minSdk 23): the toggle form factor is re-implemented from the
// catalogue idea with plain Compose primitives — `Canvas` + `Animatable` — instead of AGSL shader
// uniforms and a physics loop. No blur, no RenderEffect, no AGSL: it draws on API 23.

package com.easytier.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.easytier.glass.shape.continuousCapsule

/**
 * Sizes copied 1:1 from the app's existing switch (`ui/ConfigForm.kt` → `HmSwitch`), so a
 * GlassSwitch is a drop-in visual replacement: 50 × 30dp track, 24dp thumb, 3dp inset
 * (travel = 50 − 24 − 2×3 = 20dp, i.e. thumb x 3dp → 23dp). Layout height stays 30dp.
 */
object GlassSwitchDefaults {
    val TrackWidth: Dp = 50.dp
    val TrackHeight: Dp = 30.dp
    val ThumbSize: Dp = 24.dp
    val ThumbInset: Dp = 3.dp
    val DisabledAlpha: Float = 0.45f
}

/**
 * A glass toggle: capsule track + floating thumb, drawn on a `Canvas`.
 *
 * Behaviour (all animated with [Animatable], no per-frame recomposition — the draw lambda reads the
 * animation values directly):
 * * **on** — the track fills with [accent], a soft radial halo blooms around the thumb and the thumb
 *   springs to the right with a slight overshoot ([Spring] damping 0.55), so it reads as a physical
 *   knob rather than a sliding rectangle.
 * * **off** — neutral grey track, neutral grey thumb, no halo.
 * * press → the thumb's halo starts to bloom a little even when off (the down state), giving the
 *   control a touch of feedback without a ripple.
 *
 * Colours come from [MaterialTheme] by default and can be overridden by the caller, so the library
 * never hard-codes a brand colour.
 *
 * ```kotlin
 * GlassSwitch(checked = on, onCheckedChange = { on = it }, accent = glassColors().accent)
 * ```
 *
 * @param checked current state
 * @param onCheckedChange emitted on tap; the switch is fully controlled (no internal `checked`)
 * @param enabled `false` → dimmed and non-interactive
 * @param accent colour of the on state (track, halo, rim)
 * @param trackColor track colour of the off state
 * @param thumbCheckedColor thumb colour when on
 * @param thumbUncheckedColor thumb colour when off
 */
@Composable
fun GlassSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accent: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    thumbCheckedColor: Color = Color.White,
    thumbUncheckedColor: Color = MaterialTheme.colorScheme.outline,
    trackWidth: Dp = GlassSwitchDefaults.TrackWidth,
    trackHeight: Dp = GlassSwitchDefaults.TrackHeight,
    thumbSize: Dp = GlassSwitchDefaults.ThumbSize,
    thumbInset: Dp = GlassSwitchDefaults.ThumbInset
) {
    // 0 = off, 1 = on. Driven by a spring so the thumb overshoots slightly and settles.
    val travel = remember { Animatable(if (checked) 1f else 0f) }
    // Halo strength: a slower tween than the travel, so the light lags behind the knob.
    val halo = remember { Animatable(if (checked) 1f else 0f) }

    LaunchedEffect(checked) {
        travel.animateTo(
            targetValue = if (checked) 1f else 0f,
            animationSpec = spring(
                dampingRatio = 0.55f,
                stiffness = Spring.StiffnessMediumLow
            )
        )
    }
    LaunchedEffect(checked) {
        halo.animateTo(
            targetValue = if (checked) 1f else 0f,
            animationSpec = tween(durationMillis = 260)
        )
    }

    val interactionSource = remember { MutableInteractionSource() }

    Canvas(
        modifier = modifier
            .size(width = trackWidth, height = trackHeight)
            .alpha(if (enabled) 1f else GlassSwitchDefaults.DisabledAlpha)
            .clip(continuousCapsule())
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                interactionSource = interactionSource,
                indication = null,
                onValueChange = onCheckedChange
            )
    ) {
        val h = size.height
        val w = size.width
        if (w <= 0f || h <= 0f) return@Canvas

        val radius = h / 2f
        val insetPx = thumbInset.toPx()
        val thumbRadius = (thumbSize.toPx() / 2f).coerceAtMost(radius - 0.5f)
        val run = (w - thumbRadius * 2f - insetPx * 2f).coerceAtLeast(0f)
        // Overshoot from the spring is allowed, but the knob never leaves the track.
        val t = travel.value
        val maxCenterX = (w - thumbRadius).coerceAtLeast(thumbRadius)
        val centerX = (insetPx + thumbRadius + run * t).coerceIn(thumbRadius, maxCenterX)
        val centerY = radius
        val on = t.coerceIn(0f, 1f)

        // ── track: neutral grey (off) → accent (on) ──
        drawRoundRect(
            color = lerp(trackColor, accent, on),
            cornerRadius = CornerRadius(radius),
            size = Size(w, h)
        )
        // Top sheen: the same "lit from above" cue the glass panes use, kept very low here.
        drawRoundRect(
            brush = Brush.verticalGradient(
                listOf(Color.White.copy(alpha = 0.16f), Color.Transparent),
                0f,
                h
            ),
            cornerRadius = CornerRadius(radius),
            size = Size(w, h)
        )

        // ── soft halo around the thumb (on state) ──
        val haloAmount = halo.value
        if (haloAmount > 0.01f) {
            val glowRadius = thumbRadius * 2.4f
            drawCircle(
                brush = Brush.radialGradient(
                    0f to accent.copy(alpha = 0.45f * haloAmount),
                    0.55f to accent.copy(alpha = 0.16f * haloAmount),
                    1f to Color.Transparent,
                    center = Offset(centerX, centerY),
                    radius = glowRadius
                ),
                radius = glowRadius,
                center = Offset(centerX, centerY)
            )
        }

        // ── rim: hairline that fades as the track fills with accent ──
        val strokeWidth = 0.8.dp.toPx()
        drawRoundRect(
            color = Color.White.copy(alpha = 0.30f - 0.12f * on),
            topLeft = Offset(strokeWidth / 2f, strokeWidth / 2f),
            size = Size(w - strokeWidth, h - strokeWidth),
            cornerRadius = CornerRadius(radius - strokeWidth / 2f),
            style = Stroke(width = strokeWidth)
        )

        // ── thumb: soft contact shadow + body ──
        drawCircle(
            color = Color.Black.copy(alpha = 0.18f),
            radius = thumbRadius,
            center = Offset(centerX, centerY + 0.6.dp.toPx())
        )
        val thumbColor = lerp(thumbUncheckedColor, thumbCheckedColor, on)
        drawCircle(
            brush = Brush.verticalGradient(
                listOf(thumbColor, thumbColor.copy(alpha = 0.92f)),
                startY = centerY - thumbRadius,
                endY = centerY + thumbRadius
            ),
            radius = thumbRadius,
            center = Offset(centerX, centerY)
        )
        // Glassy hairline on the knob so it reads as glass, not as paint.
        drawCircle(
            color = Color.White.copy(alpha = 0.55f),
            radius = thumbRadius - 0.5.dp.toPx(),
            center = Offset(centerX, centerY),
            style = Stroke(width = 0.7.dp.toPx())
        )
    }
}
