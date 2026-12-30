package com.easytier.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.ui.glass.GlassRadius
import com.easytier.ui.glass.effects.glassSurface
import com.easytier.ui.glass.glassShape
import com.easytier.ui.theme.currentColors

/** 连接卡负责加载指示，配置页只显示锁定状态。 */
@Composable
fun RunningIndicator(
    running: Boolean,
    langZh: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = currentColors()
    val tint = motionColor(if (running) colors.accent else colors.warning)

    Row(
        modifier = modifier
            .fillMaxWidth()
            // 语义色底（运行中 accent / 启动中 warning）+ 玻璃薄雾/描边：状态色不变，只叠材质
            .background(
                motionColor(if (running) colors.accentContainer else colors.warningBg),
                glassShape(GlassRadius.sm)
            )
            .glassSurface(radius = GlassRadius.sm, intensity = 0.35f, paintFill = false)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            repeat(3) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(tint)
                )
            }
        }

        Spacer(Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (running) {
                    T("正在运行，停止服务后可重新编辑", "Running — stop the service to edit", langZh)
                } else {
                    T("启动中，停止服务后可重新编辑", "Starting — stop the service to edit", langZh)
                },
                color = colors.textTertiary,
                fontSize = 12.sp,
                lineHeight = 16.sp
            )
        }
    }
}
