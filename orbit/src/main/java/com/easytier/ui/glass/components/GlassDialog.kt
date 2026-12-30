package com.easytier.ui.glass.components

import com.easytier.ui.OrbitOverlay
import com.easytier.ui.OverlayKind
import com.easytier.ui.rememberOverlay
import com.easytier.ui.mounted
import com.easytier.ui.overlayScrim
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.easytier.ui.theme.DialogNavigationBars
import com.easytier.ui.glass.GlassLevel
import com.easytier.ui.glass.GlassRadius
import com.easytier.ui.glass.GlassSpace
import com.easytier.ui.glass.LocalGlassLevel
import com.easytier.ui.glass.glassColors
import androidx.compose.ui.graphics.Color

/** Glass panel with an optional scrim and the same transition lifecycle as HmDialog. */
@Composable
fun GlassDialog(
    visible: Boolean,
    onDismiss: () -> Unit,
    title: String? = null,
    modifier: Modifier = Modifier,
    maxWidth: Dp = 330.dp,
    horizontalPadding: Dp = 22.dp,
    level: GlassLevel = LocalGlassLevel.current,
    dismissOnOutsideTap: Boolean = true,
    /**
     * 是否在弹窗背后压一层暗色遮罩。
     * 默认 true（模态对话框应当拉开层次）；个别「轻量输入」类弹窗可以传 false，
     * 让背景保持原亮度，视觉上不那么"重"。
     * 注意：即使 dim=false，全屏仍然有一层**透明**的可点区域，用来实现「点空白关闭」。
     */
    dimBackground: Boolean = true,
    confirmation: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = glassColors()
    val transitionState = rememberOverlay(visible)
    if (!transitionState.mounted) return

    Dialog(
        onDismissRequest = { if (visible) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        DialogNavigationBars()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (dimBackground) Modifier.overlayScrim(visible, androidx.compose.ui.graphics.SolidColor(colors.scrim)) else Modifier)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { if (visible && dismissOnOutsideTap) onDismiss() },
            contentAlignment = Alignment.Center
        ) {
            OrbitOverlay(transitionState, if (confirmation) OverlayKind.Confirm else OverlayKind.Dialog) {
                GlassSurface(
                    modifier = modifier
                        .widthIn(max = maxWidth)
                        .fillMaxWidth()
                        .padding(horizontal = horizontalPadding)
                        // Swallow taps so tapping the panel body doesn't hit the scrim.
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { },
                    level = level,
                    radius = GlassRadius.lg,
                    shadowElevation = 24.dp,
                    contentPadding = PaddingValues(GlassSpace.lg)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(GlassSpace.md)
                    ) {
                        if (title != null) {
                            Text(
                                text = title,
                                color = colors.textPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        content()
                    }
                }
            }
        }
    }
}
