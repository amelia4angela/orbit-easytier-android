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
import kotlin.math.hypot

internal class LaunchWave(val originInRoot: Offset, val color: Color, val contracting: Boolean)

internal val LocalLaunchWave = compositionLocalOf<MutableState<LaunchWave?>?> { null }

@Composable
internal fun BoxScope.LaunchWaveOverlay(events: MutableState<LaunchWave?>) {
    val wave = events.value ?: return
    val progress = remember(wave) { Animatable(0f) }
    LaunchedEffect(wave) {
        progress.animateTo(1f, tween(500, easing = LinearEasing))
        if (events.value === wave) events.value = null
    }

    var rootOffset by remember { mutableStateOf(Offset.Zero) }
    val origin = wave.originInRoot - rootOffset
    // One recorded gradient. Transform the layer without rasterizing an alpha buffer.
    Spacer(
        Modifier.matchParentSize()
            .onGloballyPositioned { rootOffset = it.positionInRoot() }
            .graphicsLayer {
                val t = progress.value
                val distance = HarmonyEasing.transform(t)
                val fraction = if (wave.contracting) 1f - distance else distance
                transformOrigin = TransformOrigin(
                    origin.x / size.width.coerceAtLeast(1f),
                    origin.y / size.height.coerceAtLeast(1f)
                )
                scaleX = 0.06f + 0.94f * fraction
                scaleY = scaleX
                compositingStrategy = CompositingStrategy.ModulateAlpha
                alpha = (t * 8f).coerceAtMost(1f) * ((1f - t) * 5f).coerceAtMost(1f)
            }
            .drawWithCache {
                val radius = hypot(
                    maxOf(origin.x, size.width - origin.x),
                    maxOf(origin.y, size.height - origin.y)
                ).coerceAtLeast(1f)
                val color = wave.color
                val brush = Brush.radialGradient(
                    0f to color.copy(alpha = 0.025f),
                    0.72f to color.copy(alpha = 0.06f),
                    0.94f to color.copy(alpha = 0.17f),
                    1f to color.copy(alpha = 0f),
                    center = origin,
                    radius = radius
                )
                onDrawBehind { drawCircle(brush, radius, origin) }
            }
    )
}
