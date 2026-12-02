/*
 * ACL 弹窗的统一外壳：圆角玻璃面板 + 半透明遮罩 + 标题 + 取消/保存。
 *
 * 为什么自己搭而不用 Material AlertDialog：项目的玻璃材质是自定义的
 * （glassSurface + glassShape 连续圆角），AlertDialog 用的是 Material 自己的
 * surface token，两者放一起会有明显的色差和圆角差异。
 */
package com.easytier.ui.acl

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.easytier.ui.HmTextButton
import com.easytier.ui.T
import com.easytier.ui.theme.currentColors
import com.easytier.ui.glass.GlassRadius
import com.easytier.ui.glass.components.glassPress
import com.easytier.ui.glass.effects.glassSurface
import com.easytier.ui.glass.glassColors
import com.easytier.ui.glass.glassShape
import com.easytier.ui.theme.AppColors

/**
 * ACL 弹窗外壳。
 *
 * 内容区可滚动并限制最大高度（屏幕高度的 70%），配合 [imePadding]：
 * 键盘弹出时面板整体上推、内部滚动，不会把输入框顶出可视区。
 */
@Composable
fun AclDialog(
    title: String,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    langZh: Boolean,
    saveEnabled: Boolean = true,
    errorText: String? = null,
    colors: AppColors = currentColors(),
    minContentHeight: Int = 0,
    content: @Composable ColumnScope.() -> Unit,
) {
    val glass = glassColors()
    val panelShape = remember { glassShape(GlassRadius.lg) }
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val maxContentHeight = screenHeight * 0.7f

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 18.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(panelShape)
                    .glassSurface(
                        radius = GlassRadius.lg,
                        shape = panelShape,
                        intensity = 1.25f,
                        shadowElevation = 24.dp
                    )
                    .padding(16.dp)
            ) {
                // ── 标题行 ──
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        color = colors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    val closeShape = remember { glassShape(GlassRadius.sm) }
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(closeShape)
                            .glassPress(pressScale = 1f, onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = T("关闭", "Close", langZh),
                            tint = colors.textTertiary,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = minContentHeight.dp, max = maxContentHeight)
                        .verticalScroll(rememberScrollState())
                        .padding(top = 12.dp)
                ) {
                    content()
                }

                // ── 错误提示 ──
                if (errorText != null) {
                    Text(
                        text = errorText,
                        color = colors.dangerText,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.padding(top = 10.dp)
                    )
                }

                // ── 底部操作 ──
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        HmTextButton(
                            text = T("取消", "Cancel", langZh),
                            colors = colors,
                            onClick = onDismiss
                        )
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        HmTextButton(
                            text = T("保存", "Save", langZh),
                            colors = colors,
                            onClick = onSave,
                            enabled = saveEnabled
                        )
                    }
                }
            }
        }
    }
}

/** 半透明遮罩色（Dialog 默认已带遮罩，这里只用于需要自绘遮罩的场景）。 */
internal fun dialogScrim(colors: AppColors): Color = colors.bgEnd.copy(alpha = 0.55f)
