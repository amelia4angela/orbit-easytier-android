package com.easytier.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.easytier.ui.theme.LocalIsDarkTheme
import com.easytier.ui.theme.currentColors
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop

internal fun downloadColor(dark: Boolean) = if (dark) Color(0xFF30F4D2) else Color(0xFF00AB90)
internal fun uploadColor(dark: Boolean) = if (dark) Color(0xFFEF87FF) else Color(0xFF893DF5)

@Composable
internal fun TrafficBackdrop(traffic: State<FloatArray>, modifier: Modifier) {
    val dark = LocalIsDarkTheme.current
    val surface = currentColors().surface
    val down = downloadColor(dark)
    val up = uploadColor(dark)
    val full = LocalOrbitMotion.current == OrbitMotionMode.Full
    val slide = remember(full) { Animatable(1f) }
    if (full) {
        LaunchedEffect(traffic) {
            snapshotFlow { traffic.value }.drop(1).collectLatest {
                if (it.isNotEmpty()) {
                    slide.snapTo(0f)
                    slide.animateTo(1f, tween(320, easing = HarmonyEasing))
                }
            }
        }
    }

    Spacer(modifier.graphicsLayer().drawWithCache {
        val wash = Brush.verticalGradient(
            listOf(down.copy(alpha = 0.13f), Color.Transparent, up.copy(alpha = 0.13f))
        )
        val pitch = size.width / TrafficHistory.WINDOW
        val width = pitch * 0.66f
        val gap = width / 2 + 1.dp.toPx()
        val half = size.height / 2
        val extent = (half - gap - width / 2).coerceAtLeast(0f)
        onDrawBehind {
            drawRect(surface, alpha = 0.74f)
            drawRect(wash)
            val bars = traffic.value
            if (bars.isEmpty()) return@onDrawBehind
            val t = slide.value
            for (i in 0..TrafficHistory.WINDOW) {
                val x = (i + 0.5f - t) * pitch
                val enter = if (i == TrafficHistory.WINDOW) t else 1f
                val fade = ((i + 1f - t) / 7f).coerceIn(0f, 1f)
                val opacity = fade * enter * if (dark) 0.24f else 0.32f
                val rx = bars[i * 2] * extent * enter
                val tx = bars[i * 2 + 1] * extent * enter
                if (rx > 0f) drawLine(down, Offset(x, half - gap), Offset(x, half - gap - rx),
                    width, StrokeCap.Round, alpha = opacity)
                if (tx > 0f) drawLine(up, Offset(x, half + gap), Offset(x, half + gap + tx),
                    width, StrokeCap.Round, alpha = opacity)
            }
        }
    })
}
