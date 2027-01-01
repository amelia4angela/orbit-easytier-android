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

internal fun downloadColor(dark: Boolean) = if (dark) Color(0xFF9AC7FF) else Color(0xFF154FAB)
internal fun uploadColor(dark: Boolean) = if (dark) Color(0xFFFFABAD) else Color(0xFFA92335)

@Composable
internal fun TrafficBackdrop(traffic: State<FloatArray>, running: Boolean, modifier: Modifier) {
    val dark = LocalIsDarkTheme.current
    val surface = currentColors().surface
    Spacer(modifier.graphicsLayer().drawWithCache {
        // Snapshot reads invalidate the draw cache only. Ripple frames never rebuild these paths.
        val rates = if (running) traffic.value else TrafficHistory.EMPTY
        val peak = rates.maxOrNull() ?: 0f
        val step = size.width / (TrafficHistory.WINDOW - 1)
        val middle = size.height / 2
        val stroke = Stroke(1.6.dp.toPx())
        fun curve(channel: Int, extent: Float): Path? {
            if (peak <= 0f) return null
            val path = Path()
            var nonzero = false
            var previous = middle
            for (i in 0 until TrafficHistory.WINDOW) {
                val rate = rates[i * 2 + channel]
                if (rate > 0f) nonzero = true
                val y = middle + extent * sqrt(rate / peak)
                if (i == 0) path.moveTo(0f, y) else {
                    // Horizontal tangents keep even a single spike inside its sample range.
                    val midX = (i - 0.5f) * step
                    path.cubicTo(midX, previous, midX, y, i * step, y)
                }
                previous = y
            }
            return if (nonzero) path else null
        }
        fun area(line: Path) = Path().apply {
            addPath(line)
            lineTo(size.width, middle)
            lineTo(0f, middle)
            close()
        }
        val down = downloadColor(dark)
        val up = uploadColor(dark)
        val rx = curve(0, -middle * 0.86f)
        val tx = curve(1, middle * 0.86f)
        val rxArea = rx?.let { area(it) }
        val txArea = tx?.let { area(it) }
        val rxBrush = Brush.verticalGradient(listOf(down, down.copy(alpha = 0f)), 0f, middle)
        val txBrush = Brush.verticalGradient(listOf(up.copy(alpha = 0f), up), middle, size.height)
        onDrawBehind {
            drawRect(surface, alpha = if (dark) 0.36f else 0.30f)
            if (rxArea != null) {
                drawPath(rxArea, rxBrush, alpha = 0.17f)
                drawPath(rx, down, alpha = 0.36f, style = stroke)
            }
            if (txArea != null) {
                drawPath(txArea, txBrush, alpha = 0.17f)
                drawPath(tx, up, alpha = 0.36f, style = stroke)
            }
        }
    })
}

@Composable
internal fun TrafficSpeeds(traffic: State<FloatArray>, running: Boolean, langZh: Boolean) {
    val dark = LocalIsDarkTheme.current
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
        val limits = Constraints(maxWidth = (size.width / 2 - 2 * pad).toInt().coerceAtLeast(0))
        fun label(value: String, color: Color) = measurer.measure(
            text = value,
            style = TextStyle(color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
            constraints = limits,
            maxLines = 1
        )
        val down = label("↓ $download", downloadColor(dark))
        val up = label("↑ $upload", uploadColor(dark))
        val leftWidth = down.size.width + 2 * pad
        val rightWidth = up.size.width + 2 * pad
        val corners = CornerRadius(6.dp.toPx())
        onDrawBehind {
            drawRoundRect(backing, size = size.copy(width = leftWidth), cornerRadius = corners)
            drawRoundRect(backing, topLeft = Offset(size.width - rightWidth, 0f),
                size = size.copy(width = rightWidth), cornerRadius = corners)
            drawText(down, topLeft = Offset(pad, center.y - down.size.height / 2f))
            drawText(up, topLeft = Offset(size.width - up.size.width - pad, center.y - up.size.height / 2f))
        }
    })
}
