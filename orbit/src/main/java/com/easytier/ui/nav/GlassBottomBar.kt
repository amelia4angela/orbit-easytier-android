package com.easytier.ui.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.easytier.ui.LiquidGlassNavDimens
import com.easytier.ui.LiquidGlassNavItem
import com.easytier.ui.SelectedLiquidPill
import com.easytier.ui.glass.GlassShapes
import com.easytier.ui.glass.components.GlassSurface
import com.easytier.ui.glass.glassColors
import com.easytier.ui.glass.glassShape
import com.easytier.ui.glass.GlassRadius
import com.easytier.ui.theme.ThemeMode
import com.easytier.ui.theme.LocalThemeMode

/**
 * Liquid Glass 全宽动态底栏。
 *
 * 职责边界（严格按任务书第 8 节拆分，本文件只做「整体布局 + 材质 + 状态编排」）：
 *  - 单个入口 → [GlassNavItem]
 *  - 选中胶囊 → [GlassSelectionIndicator]
 *  - 长按放大 → [rememberDockMagnificationState] / [dockLongPress]
 *  - 玻璃容器 → 复用全局 `GlassSurface`（不另造材质）
 *
 * 玻璃开关：直接读 [LocalThemeMode]，关闭（UNIVERSAL）时
 *  - 材质降级为 GlassSurface 自带的实色路径；
 *  - 胶囊退化为实色（[simplePill]）；
 *  - **不注册长按手势**、不计算放大倍率、不跑 Dock 动画。
 */
@Composable
fun GlassBottomBar(
    items: List<LiquidGlassNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    hazeState: Any? = null
) {
    if (items.isEmpty()) return

    val universal = LocalThemeMode.current == ThemeMode.UNIVERSAL
    val dockEnabled = !universal
    val glass = glassColors()
    val haptics = LocalHapticFeedback.current

    val barHeight = LiquidGlassNavDimens.barHeight
    val gestureInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val barShape = remember { GlassShapes.capsule }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = LiquidGlassNavDimens.horizontalMargin,
                end = LiquidGlassNavDimens.horizontalMargin,
                // 手势区 + 10dp：既不贴死屏幕底部，也不会被手势条压住
                bottom = gestureInset + LiquidGlassNavDimens.bottomGap
            )
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(barHeight)
        ) {
            val itemWidthPx = constraints.maxWidth.toFloat() / items.size

            // 长按放大状态（玻璃关闭时内部不注册任何手势）
            val dockState = rememberDockMagnificationState(
                enabled = dockEnabled,
                itemCount = items.size,
                itemWidthPx = itemWidthPx,
                haptics = haptics
            )

            val pillShape = remember { glassShape(GlassRadius.md) }

            GlassSurface(
                modifier = Modifier.fillMaxSize(),
                radius = barHeight / 2,
                shape = barShape,
                shadowElevation = 12.dp,
                contentPadding = PaddingValues(LiquidGlassNavDimens.contentInset)
            ) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val innerItemWidthPx = constraints.maxWidth.toFloat() / items.size
                    val maxMag = (0 until items.size).maxOfOrNull { dockState.magAt(it) } ?: 1f

                    // 选中胶囊（在 item 之下）
                    GlassSelectionIndicator(
                        selectedIndex = selectedIndex,
                        itemCount = items.size,
                        itemWidthPx = innerItemWidthPx,
                        barHeight = barHeight,
                        magnification = maxMag
                    ) { corner ->
                        SelectedLiquidPill(
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(corner),
                            universal = universal,
                            accent = glass.accent
                        )
                    }

                    // 四个入口
                    Row(Modifier.fillMaxSize()) {
                        items.forEachIndexed { index, item ->
                            Box(Modifier.weight(1f).fillMaxSize()) {
                                GlassNavItem(
                                    icon = item.icon,
                                    selectedIcon = item.selectedIcon,
                                    label = item.label,
                                    contentDescription = item.contentDescription,
                                    selected = index == selectedIndex.coerceIn(0, items.lastIndex),
                                    accentColor = glass.accent,
                                    inactiveColor = glass.textTertiary,
                                    iconSize = LiquidGlassNavDimens.iconSize,
                                    labelSize = 11,
                                    iconLabelGap = LiquidGlassNavDimens.iconLabelGap,
                                    magnification = dockState.magAt(index),
                                    haptics = haptics,
                                    onClick = { onSelect(index) }
                                )
                            }
                        }
                    }
                }
            }

            // 长按手势层：盖在最上面，玻璃关闭时它是空 Modifier
            Box(
                Modifier
                    .matchParentSize()
                    .dockLongPress(
                        enabled = dockEnabled,
                        state = dockState,
                        haptics = haptics
                    )
            )
        }
    }
}
