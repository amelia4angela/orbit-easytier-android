package com.easytier.ui.glass.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.ui.glass.GlassLevel
import com.easytier.ui.glass.GlassRadius
import com.easytier.ui.glass.GlassSpace
import com.easytier.ui.glass.LocalGlassLevel
import com.easytier.ui.glass.glassColors

/**
 * Floating glass top bar: back glyph on the left, centered title, optional trailing actions.
 *
 * **标题用 [Box] 绝对居中**，而不是「Row + weight(1f) + TextAlign.Center」：
 * 后者只在「剩余空间」里居中，左侧返回键占 38dp、右侧没有 actions 时是 0dp，
 * 于是文字中心被推到 `W/2 + 19dp`（肉眼可见的右偏）。这里让返回键和 actions 各自
 * 绝对定位到两侧，标题独立居中，左右内容多少都不影响它。
 */
@Composable
fun GlassTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    level: GlassLevel = LocalGlassLevel.current,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val colors = glassColors()
    GlassSurface(
        modifier = modifier.fillMaxWidth(),
        level = level,
        radius = GlassRadius.md,
        shadowElevation = 8.dp,
        contentPadding = PaddingValues(horizontal = GlassSpace.sm, vertical = GlassSpace.sm)
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            // 返回键：绝对定位到左侧（不参与标题的居中计算）
            if (onBack != null) {
                GlassIconButton(
                    icon = Icons.Outlined.ArrowBack,
                    onClick = onBack,
                    level = level,
                    modifier = Modifier.align(Alignment.CenterStart)
                )
            }

            // actions：绝对定位到右侧
            Row(
                modifier = Modifier.align(Alignment.CenterEnd),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(GlassSpace.xs),
                content = actions
            )

            // 标题：绝对居中。左右各留 46dp（38dp 按钮 + 8dp 余量）防长标题压到按钮上。
            Text(
                text = title,
                color = colors.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .padding(horizontal = 46.dp)
            )
        }
    }
}
