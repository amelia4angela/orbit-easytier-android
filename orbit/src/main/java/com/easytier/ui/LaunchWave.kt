package com.easytier.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.zIndex
import kotlin.math.hypot

internal class LaunchWave(val originInRoot: Offset, val color: Color, val contracting: Boolean)

internal val LocalLaunchWave = compositionLocalOf<MutableState<LaunchWave?>?> { null }

@Composable
internal fun BoxScope.LaunchWaveOverlay(events: MutableState<LaunchWave?>) {
    val wave = events.value
    val progress = remember(wave) { Animatable(0f) }
    LaunchedEffect(wave) {
        if (wave == null) return@LaunchedEffect
        progress.animateTo(1f, tween(1040, easing = LinearEasing))
        if (events.value === wave) events.value = null
    }

    var rootOffset by remember { mutableStateOf(Offset.Zero) }
    val origin = wave?.originInRoot?.minus(rootOffset) ?: Offset.Zero
    // One recorded gradient. Transform the layer without rasterizing an alpha buffer.
    Spacer(
        Modifier.matchParentSize().zIndex(1f)
            .onGloballyPositioned { rootOffset = it.positionInRoot() }
            .graphicsLayer {
                if (wave == null) {
                    alpha = 0f
                    return@graphicsLayer
                }
                val t = progress.value
                // Mirror the entire trajectory on stop. Keep the leading edge moving
                // through the long ease-out instead of racing past the card.
                val phase = if (wave.contracting) 1f - t else t
                val fraction = phase * 0.65f + HarmonyEasing.transform(phase) * 0.35f
                transformOrigin = TransformOrigin(
                    origin.x / size.width.coerceAtLeast(1f),
                    origin.y / size.height.coerceAtLeast(1f)
                )
                scaleX = 0.06f + 0.94f * fraction
                scaleY = scaleX
                compositingStrategy = CompositingStrategy.ModulateAlpha
                alpha = (phase * 10f).coerceAtMost(1f) * ((1f - phase) * 4f).coerceAtMost(1f)
            }
            .drawWithCache {
                if (wave == null) return@drawWithCache onDrawBehind { }
                val radius = hypot(
                    maxOf(origin.x, size.width - origin.x),
                    maxOf(origin.y, size.height - origin.y)
                ).coerceAtLeast(1f)
                val color = wave.color
                val brush = Brush.radialGradient(
                    0f to color.copy(alpha = 0.02f),
                    0.47f to color.copy(alpha = 0.06f),
                    0.56f to color.copy(alpha = 0.22f),
                    0.59f to color.copy(alpha = 0.05f),
                    0.70f to color.copy(alpha = 0.10f),
                    0.755f to color.copy(alpha = 0.34f),
                    0.78f to color.copy(alpha = 0.07f),
                    0.89f to color.copy(alpha = 0.16f),
                    0.95f to color.copy(alpha = 0.52f),
                    0.962f to color.copy(alpha = 0.24f),
                    1f to color.copy(alpha = 0f),
                    center = origin,
                    radius = radius
                )
                onDrawBehind { drawCircle(brush, radius, origin) }
            }
    )
}
