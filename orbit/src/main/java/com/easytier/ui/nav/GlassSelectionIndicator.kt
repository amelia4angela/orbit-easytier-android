package com.easytier.ui.nav

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * 动态玻璃选中胶囊。
 *
 * 位置动画：用 [Animatable] 记「槽位下标」浮点值，再按槽宽换算成像素 offset。
 * 连续快速点击时新目标会自动打断旧动画并重排，不会出现「消失再出现」的跳变。
 *
 * **走 `Modifier.offset`（布局阶段）而不是 graphicsLayer 缩放**：本项目实测
 * graphicsLayer 的绘制期缩放在某些情况下"值到了但画面不动"，offset 这条路验证过可靠。
 *
 * 材质由调用方通过 [decorate] 注入，本组件不自造材质 —— 保证只有一套 Glass Engine。
 */
@Composable
internal fun GlassSelectionIndicator(
    selectedIndex: Int,
    itemCount: Int,
    itemWidthPx: Float,
    barHeight: Dp,
    /** Dock 长按放大倍率：>1 时胶囊上下溢出底栏，形成「蓝球顶出」的观感。 */
    magnification: Float,
    /** 材质绘制：调用方传入（复用 SelectedLiquidPill / Universal 实色胶囊）。 */
    decorate: @Composable (cornerRadius: Dp) -> Unit
) {
    if (itemCount <= 0 || itemWidthPx <= 0f) return

    val safeIndex = selectedIndex.coerceIn(0, itemCount - 1)
    val density = LocalDensity.current
    val slot = remember { Animatable(safeIndex.toFloat()) }

    LaunchedEffect(safeIndex) {
        slot.animateTo(
            targetValue = safeIndex.toFloat(),
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow
            )
        )
    }

    // Dock 放大时胶囊高度跟着涨，最多比底栏高 30%
    val grow = ((magnification - 1f) / 0.45f).coerceIn(0f, 1f)
    val pillHeight: Dp = barHeight * (1f + grow * 0.30f)
    val overflowHalfPx = with(density) { ((pillHeight - barHeight) / 2).toPx() }
    val itemWidthDp: Dp = with(density) { itemWidthPx.toDp() }
    val corner: Dp = pillHeight / 2

    Box(
        modifier = Modifier
            .offset { IntOffset((slot.value * itemWidthPx).roundToInt(), -overflowHalfPx.roundToInt()) }
            .width(itemWidthDp)
            .then(if (overflowHalfPx > 0f) Modifier.height(pillHeight) else Modifier.fillMaxHeight())
    ) {
        decorate(corner)
    }
}

/** Universal（玻璃关闭）时的实色胶囊：填充 + 细描边，无高光无模糊。 */
internal fun Modifier.simplePill(
    color: Color,
    radius: Dp,
    borderColor: Color,
    borderWidth: Dp = 0.8.dp
): Modifier = drawBehind {
    val cr = CornerRadius(radius.toPx(), radius.toPx())
    drawRoundRect(color = color, cornerRadius = cr, size = size)
    val bw = borderWidth.toPx()
    drawRoundRect(
        color = borderColor,
        topLeft = Offset(bw / 2f, bw / 2f),
        size = Size((size.width - bw).coerceAtLeast(0f), (size.height - bw).coerceAtLeast(0f)),
        cornerRadius = cr,
        style = Stroke(width = bw)
    )
}
