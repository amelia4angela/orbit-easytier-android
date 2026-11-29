package com.easytier.ui.classic

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.easytier.ui.theme.currentColors

/**
 * Classic 主题的卡片层次（对应 Glass 侧的 [GlassCardElevation]）。
 *
 * Classic 的层次**不靠模糊**，靠三件套：实色填充 / 1dp 描边 / 阴影。
 * 三档的区别就是阴影强度 —— 阴影是 CPU 侧模糊（Android 的 elevation），
 * 比 RuntimeShader 便宜得多，但为了省电仍然只给少数卡片用 FLOATING。
 */
enum class ClassicCardElevation(val shadow: Dp) {
    /** 平铺：无阴影无描边，用于分组容器内部 */
    FLAT(0.dp),
    /** 默认：1dp 描边 + 2dp 阴影，绝大多数设置行/表单 */
    ELEVATED(2.dp),
    /** 悬浮：1dp 描边 + 8dp 阴影，用于 hero/状态卡 */
    FLOATING(8.dp)
}

/**
 * Classic 主题的内容卡片。
 *
 * 与 `GlassCard` **参数对等**（modifier / elevation / rounded / shape / contentPadding /
 * verticalArrangement / onClick / content），去掉纯玻璃概念的 `level`。
 * 目的：页面代码可以在两套主题间切换而不用改结构 —— 这是「两套主题共用页面结构」的基础。
 *
 * 视觉（按确认的 Classic 规范）：实色 `surface` 背景、`surfaceBorder` 描边、
 * 圆角来自统一 ladder、**零实时模糊**、无 glass 模块依赖。
 */
@Composable
fun ClassicCard(
    modifier: Modifier = Modifier,
    elevation: ClassicCardElevation = ClassicCardElevation.ELEVATED,
    rounded: Dp = 16.dp,
    shape: Shape = RoundedCornerShape(rounded),
    contentPadding: PaddingValues = PaddingValues(16.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(8.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = currentColors()
    val interaction = remember { MutableInteractionSource() }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = colors.surface,
        contentColor = colors.textPrimary,
        border = if (elevation == ClassicCardElevation.FLAT) null
        else BorderStroke(1.dp, colors.surfaceBorder),
        shadowElevation = elevation.shadow,
        onClick = if (onClick != null) {
            { onClick() }
        } else {
            // 不传 onClick 时 Surface 保持非交互，避免意外的涟漪
            { }
        },
        enabled = onClick != null,
        interactionSource = interaction
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(contentPadding),
            verticalArrangement = verticalArrangement,
            content = content
        )
    }
}
