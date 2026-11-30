package com.easytier.ui.nav

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.ui.theme.AppColors
import com.easytier.ui.glass.GlassMotion

/**
 * 底栏中的一个导航入口。
 *
 * 视觉分层（与任务书 4.2 / 4.3 对齐）：
 *  - 图标：未选中用**线性**图标（Outlined），选中用**填充**图标（Rounded），
 *    两者形状差异明显，不靠颜色硬撑；选中再叠一层轻微放大。
 *  - 文字：**始终显示**，不因未选中而隐藏；只做颜色与不透明度过渡，位置不动
 *    （用固定行高 + 单行省略，避免选中切换时行高变化导致整条底栏跳动）。
 *  - 放大一律走 layout 尺寸（`size(iconSize * scale)`），**不用 graphicsLayer** ——
 *    graphicsLayer 的绘制期缩放在本项目实测出现过「值到了但画面不动」的问题，
 *    这里走布局阶段，100% 生效。
 */
@Composable
internal fun GlassNavItem(
    icon: ImageVector,
    selectedIcon: ImageVector,
    label: String,
    contentDescription: String?,
    selected: Boolean,
    accentColor: Color,
    inactiveColor: Color,
    iconSize: Dp,
    labelSize: Int,
    iconLabelGap: Dp,
    /** 长按放大倍率（1f = 未放大）。由 DockMagnification 逐帧给值。 */
    magnification: Float = 1f,
    onClick: () -> Unit,
    haptics: HapticFeedback
) {
    // 未选中态不压低到看不清的程度（任务书要求「不能过度降低对比度」）
    val tint by animateColorAsState(
        targetValue = if (selected) accentColor else inactiveColor,
        animationSpec = GlassMotion.quickEase(),
        label = "navItemTint"
    )
    // 选中放大：克制，只到 1.10；再乘上长按倍率
    val selectedScale = if (selected) 1.10f else 1f
    val effectiveIconSize by animateDpAsState(
        targetValue = iconSize * (selectedScale * magnification),
        // 注意：animateDpAsState 需要 AnimationSpec<Dp>，不能直接复用 Float 版的
        // GlassMotion.spatial（那是 AnimationSpec<Float>，类型不匹配）。
        animationSpec = spring(dampingRatio = 0.80f, stiffness = 380f),
        label = "navItemIconSize"
    )

    Box(
        modifier = Modifier
            .fillMaxHeight()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(modifier = Modifier.size(iconSize * 1.45f), contentAlignment = Alignment.Center) {
                Icon(
                    // 线性 / 填充 双套：形状差异比单纯变色更易辨识
                    imageVector = if (selected) selectedIcon else icon,
                    contentDescription = contentDescription,
                    tint = tint,
                    modifier = Modifier.size(effectiveIconSize)
                )
            }
            Spacer(Modifier.height(iconLabelGap))
            Text(
                text = label,
                color = tint,
                fontSize = labelSize.sp,
                // 选中/未选中都用 SemiBold：任务书要「像重点」，且字重不随选中跳变，
                // 避免切换瞬间文字宽度微变引起的抖动。
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** 供 GlassBottomBar 计算的静态参数集合，避免在 item 里散落魔数。 */
internal data class NavItemMetrics(
    val iconSize: Dp,
    val labelSize: Int,
    val iconLabelGap: Dp,
    val accent: Color,
    val inactive: Color,
    val colors: AppColors
)
