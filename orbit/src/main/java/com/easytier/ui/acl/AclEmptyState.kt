/*
 * ACL 空状态 —— 参考图的「盾牌 + 标题 + 说明 + 三个快捷创建按钮」。
 *
 * 为什么单独抽出来：空状态是这个页面唯一一个「教用户怎么开始」的地方，
 * 参考图把它做成了视觉焦点（虚线框 + 大图标）。塞进列表容器里会被挤成一行灰字，
 * 用户看不出这三个按钮是入口。
 */
package com.easytier.ui.acl

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.ui.AclChainType
import com.easytier.ui.LocalConfigEditable
import com.easytier.ui.T
import com.easytier.ui.theme.currentColors
import com.easytier.ui.glass.GlassRadius
import com.easytier.ui.glass.components.glassPress
import com.easytier.ui.glass.effects.glassSurface
import com.easytier.ui.glass.glassColors
import com.easytier.ui.glass.glassShape
import com.easytier.ui.theme.AppColors

/** 三种链类型对应的图标（入站朝下、出站朝上、转发双向）。 */
internal fun chainTypeIcon(type: Int): ImageVector = when (type) {
    AclChainType.INBOUND -> Icons.Rounded.ArrowDownward
    AclChainType.OUTBOUND -> Icons.Rounded.ArrowUpward
    else -> Icons.Rounded.SwapHoriz
}

internal fun chainTypeName(type: Int, langZh: Boolean): String = when (type) {
    AclChainType.INBOUND -> T("入站", "Inbound", langZh)
    AclChainType.OUTBOUND -> T("出站", "Outbound", langZh)
    AclChainType.FORWARD -> T("转发", "Forward", langZh)
    else -> T("未知", "Unknown", langZh)
}

/**
 * 规则链空状态。
 *
 * [onCreate] 传入链类型，父层据此新建一条该类型的链。
 */
@Composable
fun AclEmptyState(
    langZh: Boolean,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
    colors: AppColors = currentColors(),
) {
    val glass = glassColors()
    val boxShape = remember { glassShape(GlassRadius.md) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(boxShape)
            .glassSurface(radius = GlassRadius.md, shape = boxShape, intensity = 0.35f)
            .padding(horizontal = 16.dp, vertical = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = Icons.Rounded.Shield,
            contentDescription = null,
            tint = glass.accent,
            modifier = Modifier.size(34.dp)
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = T("规则链", "Rule chains", langZh),
            color = colors.textPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = T(
                "访问控制列表，用于限制节点间的通信。",
                "Access control lists restrict communication between nodes.",
                langZh
            ),
            color = colors.textTertiary,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            lineHeight = 16.sp
        )
        Spacer(Modifier.height(18.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AclChainType.selectable.forEach { type ->
                ChainCreateButton(
                    type = type,
                    langZh = langZh,
                    colors = colors,
                    onClick = { onPick(type) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/** 空状态里的单个创建按钮：图标 + 文字，玻璃底 + 强调色描边。 */
@Composable
private fun ChainCreateButton(
    type: Int,
    langZh: Boolean,
    colors: AppColors,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val glass = glassColors()
    val shape = remember { glassShape(GlassRadius.sm) }
    val enabled = LocalConfigEditable.current

    Box(
        modifier = modifier
            .clip(shape)
            .glassSurface(radius = GlassRadius.sm, shape = shape, intensity = 0.5f)
            .glassPress(enabled = enabled, onClick = onClick)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = chainTypeIcon(type),
                contentDescription = null,
                tint = if (enabled) glass.accent else colors.textTertiary,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = chainTypeName(type, langZh),
                color = if (enabled) glass.accent else colors.textTertiary,
                fontSize = 12.sp,
                maxLines = 1
            )
        }
    }
}
