package com.easytier.ui

// 原文件名 FlClashDashboard.kt —— 那个名字有误导性：Dashboard 早就不在这里了，
// 文件里实际只剩 NodeEditDialog + 两个遗留 Modifier。
// HarmonyEasing 已提取到 Easing.kt（被 5 个文件引用，不该寄生在页面文件里）。

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.border
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.easytier.ui.glass.GlassRadius
import com.easytier.ui.glass.GlassShapes
import com.easytier.ui.glass.orbitGlassCard
import com.easytier.ui.glass.components.milkyGlass
import com.easytier.ui.glass.effects.glassSurface
import com.easytier.ui.glass.glassColors
import com.easytier.ui.glass.glassShape
import com.easytier.ui.theme.LocalIsDarkTheme
import com.easytier.ui.theme.currentColors
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
/**
 * FlClash glass card: the shared content-card glass material (stable fill + low-intensity
 * sheen/rim) with the soft 6dp lift this screen has always used.
 *
 * Kept as a named modifier because the dashboard / config form / dropdown popup all call it;
 * the material itself now comes from [glassCard] so every call site moves together.
 */
@Composable
@Suppress("UNUSED_PARAMETER")
fun Modifier.flGlassCard(
    colors: com.easytier.ui.theme.AppColors,
    radius: androidx.compose.ui.unit.Dp = 18.dp
): Modifier = this.orbitGlassCard(radius = radius, intensity = 0.18f, shadowElevation = 8.dp)

/**
 * FlClash-style elastic press: springy scale-down while pressed,
 * bouncy release, fires [onClick] on tap. Uses interactionSource
 * (no pointerInput needed).
 */
@Composable
fun Modifier.elasticPress(onClick: () -> Unit): Modifier {
    var pressed by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    LaunchedEffect(interactionSource) {
        interactionSource.interactions.collect { int ->
            when (int) {
                is PressInteraction.Press -> pressed = true
                is PressInteraction.Release -> pressed = false
                is PressInteraction.Cancel -> pressed = false
            }
        }
    }
    // 按下缩小，松开回弹一下
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "pressScale"
    )
    return this
        .scale(scale)
        .clickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick
        )
}

/**
 * Node editor dialog (add / edit a single peer node).
 *
 * 外观与动效走统一组件 [HmDialog]（20dp 圆角玻璃卡 + fadeIn/scaleIn 0.96 240ms）。
 */
@Composable
fun NodeEditDialog(
    visible: Boolean,
    initial: PeerNode? = null,
    langZh: Boolean = true,
    onSave: (PeerNode) -> Unit,
    onDelete: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val colors = currentColors()

    var protocol by remember(initial) { mutableStateOf(initial?.protocol ?: "tcp") }
    var address by remember(initial) { mutableStateOf(initial?.address ?: "") }
    // 新增节点时端口预填 11011 的**真实值**。
    // 早先这里默认空串、只给 placeholder("11011") —— 用户看着框里有 11011 以为已填，
    // 实际 port 是空，canSave 因此为 false，保存按钮一直是禁用态，点下去毫无反应也
    // 没有任何提示。这是「添加服务器节点点保存没反应」的真正原因。
    var port by remember(initial) { mutableStateOf(initial?.port ?: "11011") }
    val canSave = address.isNotBlank() && port.isNotBlank()

    HmDialog(
        visible = visible,
        onDismiss = onDismiss,
        title = if (initial == null) T("添加节点", "Add Node", langZh)
        else T("编辑节点", "Edit Node", langZh),
        maxWidth = 300.dp,
        horizontalPadding = 30.dp
    ) {
        // ── Protocol: two segmented pills ──
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("tcp", "udp").forEach { proto ->
                val selected = protocol == proto
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(GlassShapes.capsule)
                        .background(if (selected) colors.accent else colors.inputBg)
                        .border(
                            0.5.dp,
                            if (selected) colors.accent else colors.inputBorder,
                            GlassShapes.capsule
                        )
                        .clickable { protocol = proto }
                        // 无障碍最小触控高度
                        .heightIn(min = 44.dp)
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = proto.uppercase(),
                        color = if (selected) Color.White else colors.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
            }
        }

        HmTextField(
            value = address,
            onValueChange = { address = it },
            label = T("地址", "Address", langZh),
            placeholder = "1.2.3.4 或 [::1]",
            colors = colors
        )

        HmTextField(
            value = port,
            onValueChange = { input -> if (input.all { it.isDigit() }) port = input },
            label = T("端口", "Port", langZh),
            placeholder = "11011",
            keyboardType = KeyboardType.Number,
            colors = colors
        )

        // 按钮禁用时说明原因 —— 否则用户只看到「点了没反应」
        if (!canSave) {
            Text(
                text = when {
                    address.isBlank() && port.isBlank() ->
                        T("请填写地址和端口", "Enter address and port", langZh)
                    address.isBlank() ->
                        T("请填写服务器地址", "Enter the server address", langZh)
                    else ->
                        T("请填写端口", "Enter the port", langZh)
                },
                color = colors.textTertiary,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
        }

        // ── Actions: delete (edit only) / cancel / save ──
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            onDelete?.let { delete ->
                HmDialogTextButton(
                    text = T("删除", "Delete", langZh),
                    color = colors.dangerText,
                    onClick = delete
                )
            }
            Spacer(Modifier.weight(1f))
            HmDialogSecondaryButton(
                text = T("取消", "Cancel", langZh),
                modifier = Modifier.width(72.dp),
                onClick = onDismiss
            )
            HmDialogPrimaryButton(
                text = T("保存", "Save", langZh),
                modifier = Modifier.width(88.dp),
                enabled = canSave
            ) {
                onSave(PeerNode(protocol, address.trim(), port.trim()))
            }
        }
    }
}
