package com.easytier.ui.classic

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import com.easytier.ui.theme.currentColors

/**
 * Classic 主题的页面背景。
 *
 * 按确认的 Classic 规范：**实色背景**，用三段极浅的同色渐变（`bgStart → bgMid → bgEnd`）
 * 制造轻微的层次感，但**没有任何模糊/shader/图片采样** —— 一个 drawRect 就画完，
 * 在 Android 6 的老机器上是零成本。
 *
 * 对应 Glass 侧：那里是壁纸 + 整页模糊 + 每张卡片独立折射，这里是单色渐变。
 * 两者互斥，由 `LocalThemeMode` 决定用哪个（阶段 A 只建组件，不改页面入口）。
 */
@Composable
fun ClassicSurface(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val colors = currentColors()
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(colors.bgStart, colors.bgMid, colors.bgEnd)
                )
            ),
        content = content
    )
}
