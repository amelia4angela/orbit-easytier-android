package com.easytier.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp
import com.easytier.ui.theme.currentColors
import kotlin.math.cos
import kotlin.math.sin

/**
 * 状态齿轮 + 它的路径工具。
 *
 * 从 `FlClashDashboard.kt` 抽出来的（EasyTier Next 阶段 A 架构地基）。
 *
 * 原因：那个文件名有误导性 —— 它其实还导出了 `HarmonyEasing`（33 处引用）、
 * `elasticPress`、`flGlassCard`、`NodeEditDialog` 等仍在使用的公共符号，
 * 不能按文件名判断「整个文件都是 FlClash 遗留」。
 * 本文件只负责齿轮这一组（`gearPath` + `StatusGear`），与它在
 * `ProxyLaunchCard` 里的用法完全一致，绘制与动画参数一字未改。
 */

/**
 * 齿轮轮廓：齿谷 → 齿升起 → 齿冠 → 齿落下 → 齿谷，顺时针一圈。
 * 用 [teeth] 个齿在半径 [size]/2 的圆上均分，供 [StatusGear] 的"裂开"失败态使用。
 */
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

/**
 * Status gear (22dp by default), hand-drawn so it can crack apart:
 *  - STARTING          → green, spins forever (~2s / turn)
 *  - ERROR / REVOKED   → red, split in two halves pushed apart + tilted
 *  - RUNNING / NO_TUN  → green, static
 *  - otherwise         → grey, static
 */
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

    val gearColor = when {
        isBroken -> colors.statusBad
        isStarting || isRunning -> colors.statusGood
        else -> colors.textTertiary
    }

    // Spin only while STARTING — a static gear runs no animation at all
    // (the infinite transition is created inside the isStarting branch).
    val angle = if (isStarting) {
        val spin = rememberInfiniteTransition(label = "gearSpin")
        spin.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(2000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "gearAngle"
        ).value
    } else {
        0f
    }

    Canvas(modifier = modifier.size(size)) {
        val s = this.size.minDimension
        val gear = gearPath(s)
        val holeR = s * 0.15f
        val center = Offset(s / 2f, s / 2f)
        // Recessed centre hole. Defaults to a translucent dark disc so the gear
        // reads correctly on any card background (the status card is a gradient,
        // not a flat surface).
        val holeColor = holeTint ?: Color.Black.copy(alpha = 0.28f)

        // Full gear: toothed crown + punched center hole
        fun paintGear(rotation: Float) {
            if (rotation == 0f) {
                drawPath(gear, color = gearColor)
                drawCircle(color = holeColor, radius = holeR, center = center)
            } else {
                rotate(degrees = rotation, pivot = center) {
                    drawPath(gear, color = gearColor)
                    drawCircle(color = holeColor, radius = holeR, center = center)
                }
            }
        }

        when {
            isBroken -> {
                // Two halves, each nudged outward and tilted a few degrees.
                val dx = 1.5.dp.toPx()
                val dy = 0.5.dp.toPx()
                clipRect(left = 0f, top = 0f, right = s / 2f, bottom = s) {
                    rotate(degrees = -8f, pivot = center) {
                        translate(left = -dx, top = -dy) { paintGear(0f) }
                    }
                }
                clipRect(left = s / 2f, top = 0f, right = s, bottom = s) {
                    rotate(degrees = 8f, pivot = center) {
                        translate(left = dx, top = dy) { paintGear(0f) }
                    }
                }
            }
            isStarting -> paintGear(angle)
            else -> paintGear(0f)
        }
    }
}
