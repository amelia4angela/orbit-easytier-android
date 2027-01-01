package com.easytier.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.ui.theme.LocalIsDarkTheme
import com.easytier.ui.theme.currentColors
import kotlin.math.sqrt

@Composable
internal fun TrafficBackdrop(traffic: State<FloatArray>, running: Boolean, palette: LaunchPalette, modifier: Modifier) {
    val dark = LocalIsDarkTheme.current
    val surface = currentColors().surface
    Spacer(modifier.graphicsLayer().drawWithCache {
        // Snapshot reads invalidate the draw cache only. Ripple frames never rebuild these paths.
        val rates = if (running) traffic.value else TrafficHistory.EMPTY
        val peak = rates.maxOrNull() ?: 0f
        val step = size.width / (TrafficHistory.WINDOW - 1)
        val middle = size.height / 2
        val stroke = Stroke(1.6.dp.toPx())
        val extent = middle * 0.86f
        // One envelope for both halves. Independent samples would break mirror symmetry.
        val line = if (peak > 0f) Path().apply {
            var previous = middle
            for (i in 0 until TrafficHistory.WINDOW) {
                val rate = maxOf(rates[i * 2], rates[i * 2 + 1])
                val y = middle - extent * sqrt(rate / peak)
                if (i == 0) moveTo(0f, y) else {
                    val midX = (i - 0.5f) * step
                    cubicTo(midX, previous, midX, y, i * step, y)
                }
                previous = y
            }
        } else null
        val area = line?.let {
            Path().apply {
                addPath(it)
                lineTo(size.width, middle)
                lineTo(0f, middle)
                close()
            }
        }
        val down = palette.ink
        val up = palette.upload
        val rxBrush = Brush.verticalGradient(listOf(down, down.copy(alpha = 0f)), 0f, middle)
        val txBrush = Brush.verticalGradient(listOf(up, up.copy(alpha = 0f)), 0f, middle)
        onDrawBehind {
            drawRect(surface, alpha = if (dark) 0.36f else 0.30f)
            if (line != null && area != null) {
                drawPath(area, rxBrush, alpha = 0.17f)
                drawPath(line, down, alpha = 0.36f, style = stroke)
                scale(1f, -1f, pivot = center) {
                    drawPath(area, txBrush, alpha = 0.17f)
                    drawPath(line, up, alpha = 0.36f, style = stroke)
                }
            }
        }
    })
}

@Composable
internal fun TrafficSpeeds(traffic: State<FloatArray>, running: Boolean, palette: LaunchPalette, langZh: Boolean) {
    val backing = currentColors().surface.copy(alpha = 0.58f)
    val measurer = rememberTextMeasurer()
    val height = with(LocalDensity.current) { 24.sp.toDp() }
    val rates = if (running) traffic.value else TrafficHistory.EMPTY
    fun speed(channel: Int) = if (rates.isEmpty()) "--"
        else formatSpeed(rates[rates.size - 2 + channel].toLong()) + "/s"
    val download = speed(0)
    val upload = speed(1)
    Spacer(Modifier.fillMaxWidth().height(height).semantics {
        contentDescription = T("下行 $download，上行 $upload", "Download $download, upload $upload", langZh)
    }.drawWithCache {
        val pad = 6.dp.toPx()
        val gap = size.width * 0.08f
        val slot = (size.width - gap) / 2
        val limits = Constraints(maxWidth = (slot - 2 * pad).toInt().coerceAtLeast(0))
        fun label(value: String, color: Color) = measurer.measure(
            text = value,
            style = TextStyle(color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
            constraints = limits,
            maxLines = 1
        )
        val down = label("↓ $download", palette.ink)
        val up = label("↑ $upload", palette.upload)
        val above = maxOf(down.firstBaseline, up.firstBaseline)
        val below = maxOf(down.size.height - down.firstBaseline, up.size.height - up.firstBaseline)
        val baseline = (size.height + above - below) / 2f
        val width = minOf(slot, maxOf(down.size.width, up.size.width) + 2 * pad)
        val left = (slot - width) / 2f
        val right = size.width - left - width
        val bounds = size.copy(width = width)
        val corners = CornerRadius(6.dp.toPx())
        val downOrigin = Offset((slot - down.size.width) / 2, baseline - down.firstBaseline)
        val upOrigin = Offset(size.width - (slot + up.size.width) / 2, baseline - up.firstBaseline)
        onDrawBehind {
            drawRoundRect(backing, Offset(left, 0f), bounds, corners)
            drawRoundRect(backing, Offset(right, 0f), bounds, corners)
            drawText(down, topLeft = downOrigin)
            drawText(up, topLeft = upOrigin)
        }
    })
}
