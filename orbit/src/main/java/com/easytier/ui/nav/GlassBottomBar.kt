package com.easytier.ui.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.easytier.ui.LiquidGlassNavDimens
import com.easytier.ui.LiquidGlassNavItem
import com.easytier.ui.SelectedLiquidPill
import com.easytier.ui.glass.GlassShapes
import com.easytier.ui.glass.components.GlassSurface
import com.easytier.ui.glass.glassColors
import com.easytier.ui.theme.LocalThemeMode
import com.easytier.ui.theme.ThemeMode
import kotlin.math.roundToInt

/**
 * Liquid Glass 全宽底栏（重写版）。
 *
 * 结构上刻意**只用一层 BoxWithConstraints**：
 * 上一版在 GlassSurface 内外各套了一层带 fillMaxSize() 的 BoxWithConstraints，
 * 父子测量约束互相牵制（GlassSurface 自身还有 contentPadding），实测**直接卡死**。
 * 现在 contentPadding = 0，内容区严格等于容器，一次测量即可定宽。
 */
@Composable
fun GlassBottomBar(
    items: List<LiquidGlassNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (items.isEmpty()) return

    val universal = LocalThemeMode.current == ThemeMode.UNIVERSAL
    val dockEnabled = !universal
    val glass = glassColors()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current

    val barHeight = LiquidGlassNavDimens.barHeight
    val gestureInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val barShape = remember { GlassShapes.capsule }
    val safeIndex = selectedIndex.coerceIn(0, items.lastIndex)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = LiquidGlassNavDimens.horizontalMargin,
                end = LiquidGlassNavDimens.horizontalMargin,
                bottom = gestureInset + LiquidGlassNavDimens.bottomGap
            )
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth().height(barHeight)
        ) {
            val itemWidthPx = constraints.maxWidth.toFloat() / items.size
            val itemWidthDp = with(density) { itemWidthPx.toDp() }

            val dockState = rememberDockMagnificationState(
                enabled = dockEnabled,
                itemCount = items.size,
                itemWidthPx = itemWidthPx,
                haptics = haptics
            )

            GlassSurface(
                modifier = Modifier.fillMaxSize(),
                radius = barHeight / 2,
                shape = barShape,
                shadowElevation = 12.dp,
                contentPadding = PaddingValues(0.dp)
            ) {
                Box(Modifier.fillMaxSize()) {
                    // ① 选中胶囊（在 item 之下）
                    if (dockEnabled) {
                        val grow = dockState.progress * 0.30f
                        val pillHeight = barHeight * (1f + grow)
                        val overflowHalfPx = with(density) { ((pillHeight - barHeight) / 2).toPx() }
                        Box(
                            modifier = Modifier
                                .offset {
                                    IntOffset(
                                        (safeIndex * itemWidthPx).roundToInt(),
                                        -overflowHalfPx.roundToInt()
                                    )
                                }
                                .width(itemWidthDp)
                                .then(
                                    if (overflowHalfPx > 0f) Modifier.height(pillHeight)
                                    else Modifier.fillMaxHeight()
                                )
                        ) {
                            SelectedLiquidPill(
                                shape = RoundedCornerShape(pillHeight / 2),
                                universal = false,
                                accent = glass.accent
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .offset { IntOffset((safeIndex * itemWidthPx).roundToInt(), 0) }
                                .width(itemWidthDp)
                                .fillMaxHeight()
                                .padding(6.dp)
                                .simplePill(
                                    color = glass.accentSoft,
                                    radius = barHeight / 2,
                                    borderColor = glass.border
                                )
                        )
                    }

                    // ② 四个入口
                    Row(Modifier.fillMaxSize()) {
                        items.forEachIndexed { index, item ->
                            Box(Modifier.weight(1f).fillMaxSize()) {
                                GlassNavItem(
                                    icon = item.icon,
                                    selectedIcon = item.selectedIcon,
                                    label = item.label,
                                    contentDescription = item.contentDescription,
                                    selected = index == safeIndex,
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

            // ③ 长按手势层（玻璃关闭时是空 Modifier）
            Box(
                Modifier.fillMaxSize().dockLongPress(
                    enabled = dockEnabled,
                    state = dockState,
                    haptics = haptics
                )
            )
        }
    }
}
