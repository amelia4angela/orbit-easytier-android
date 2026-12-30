package com.easytier.ui

import androidx.compose.animation.Crossfade
import com.easytier.ui.glass.GlassMotion
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.dp
import com.easytier.ui.theme.currentColors
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.GppBad

fun gearPath(size: Float, teeth: Int = 8): Path {
    val path = Path()
    val c = size / 2f
    val outer = c * 0.98f
    val root = c * 0.72f
    val step = (2.0 * Math.PI / teeth).toFloat()
    var first = true
    for (i in 0 until teeth) {
        val a = i * step - (Math.PI / 2.0).toFloat()
        // valley → tooth rise → crown → tooth fall → valley
        val points = listOf(
            (a + step * 0.03f) to root,
            (a + step * 0.16f) to outer,
            (a + step * 0.50f) to outer,
            (a + step * 0.63f) to root,
            (a + step * 0.97f) to root
        )
        for ((ang, r) in points) {
            val x = c + r * cos(ang)
            val y = c + r * sin(ang)
            if (first) {
                path.moveTo(x, y)
                first = false
            } else {
                path.lineTo(x, y)
            }
        }
    }
    path.close()
    return path
}

@Composable
fun StatusGear(
    status: ConnectionStatus,
    modifier: Modifier = Modifier,
    size: androidx.compose.ui.unit.Dp = 22.dp,
    holeTint: Color? = null
) {
    val colors = currentColors()
    val isStarting = status == ConnectionStatus.STARTING
    val isBroken = status == ConnectionStatus.ERROR || status == ConnectionStatus.REVOKED
    val isRunning = status == ConnectionStatus.RUNNING || status == ConnectionStatus.NO_TUN

    val iconColor = when {
        isBroken -> colors.statusBad
        isStarting -> colors.statusWarn
        isRunning -> colors.statusGood
        else -> colors.textTertiary
    }

    val icon = if (isBroken) Icons.Outlined.GppBad else Icons.Outlined.Shield
    val tint = motionColor(iconColor, if (isRunning || isStarting) GlassMotion.Connection else GlassMotion.Detail)
    Crossfade(icon, modifier.size(size), motionSpec(GlassMotion.quickEase()), label = "shield") {
        Icon(it, contentDescription = null, tint = tint, modifier = Modifier.size(size))
    }
}
