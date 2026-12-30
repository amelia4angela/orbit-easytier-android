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
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.GppBad
import androidx.compose.ui.graphics.graphicsLayer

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

    val iconColor = when {
        isBroken -> colors.statusBad
        isStarting || isRunning -> colors.statusGood
        else -> colors.textTertiary
    }

    // 启动中缓慢旋转（只在 isStarting 分支里创建 infiniteTransition，静态态零动画）
    val angle = if (isStarting && LocalOrbitMotion.current == OrbitMotionMode.Full) {
        val spin = rememberInfiniteTransition(label = "statusSpin")
        spin.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(2400, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "statusAngle"
        ).value
    } else {
        0f
    }

    // 原来这里是一枚自绘**齿轮** —— 齿轮在系统语义里就是「设置」，
    // 放在启动卡最左侧会让人误以为是设置入口（用户反馈"太像设置了"）。
    // 改用盾牌：VPN/隧道语义明确，且与项目其他 Material 线性图标同一套。
    // 状态仍靠颜色表达：灰=未运行、绿=运行中/启动中、红=异常。
    val icon = when {
        isBroken -> Icons.Outlined.GppBad      // 盾牌带感叹号：异常
        isRunning -> Icons.Outlined.Shield     // 盾牌：已连接
        else -> Icons.Outlined.Shield          // 未连接也用盾牌，只换颜色
    }

    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = iconColor,
        modifier = modifier
            .size(size)
            .graphicsLayer { rotationZ = angle }
    )
}
