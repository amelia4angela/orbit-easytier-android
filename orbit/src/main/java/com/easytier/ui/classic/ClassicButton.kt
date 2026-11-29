package com.easytier.ui.classic

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.ui.theme.currentColors

/**
 * Classic 主题的操作按钮（对应 Glass 侧的 `GlassButton`）。
 *
 * 三档语义与 Glass 侧一致：
 *  - [ClassicButtonStyle.PRIMARY] 主操作：accent 实色填充
 *  - [ClassicButtonStyle.SECONDARY] 次操作：surface 填充 + 描边
 *  - [ClassicButtonStyle.DANGER] 危险操作：statusBad 填充
 *
 * 视觉：实色、8dp 圆角、14sp SemiBold、**零模糊零 shader**。
 */
enum class ClassicButtonStyle { PRIMARY, SECONDARY, DANGER }

@Composable
fun ClassicButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: ClassicButtonStyle = ClassicButtonStyle.PRIMARY,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    height: Dp = 44.dp
) {
    val colors = currentColors()
    val shape = RoundedCornerShape(10.dp)

    val container: Color
    val content: Color
    when (style) {
        ClassicButtonStyle.PRIMARY -> {
            container = colors.accent
            content = Color.White
        }
        ClassicButtonStyle.SECONDARY -> {
            container = colors.surface
            content = colors.textPrimary
        }
        ClassicButtonStyle.DANGER -> {
            container = colors.statusBad
            content = Color.White
        }
    }

    val contentComposable: @Composable () -> Unit = {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            }
            Text(text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }

    if (style == ClassicButtonStyle.SECONDARY) {
        OutlinedButton(
            onClick = onClick,
            modifier = modifier.height(height),
            enabled = enabled,
            shape = shape,
            border = androidx.compose.foundation.BorderStroke(1.dp, colors.surfaceBorder),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = container,
                contentColor = content
            ),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp)
        ) { contentComposable() }
    } else {
        Button(
            onClick = onClick,
            modifier = modifier.height(height),
            enabled = enabled,
            shape = shape,
            colors = ButtonDefaults.buttonColors(
                containerColor = container,
                contentColor = content
            ),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp)
        ) { contentComposable() }
    }
}

/** 图标按钮（对应 Glass 侧的 `GlassIconButton`）。 */
@Composable
fun ClassicIconButton(
    icon: ImageVector,
    onClick: () -> Unit,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color? = null
) {
    val colors = currentColors()
    IconButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint ?: colors.textSecondary,
            modifier = Modifier.size(22.dp)
        )
    }
}
