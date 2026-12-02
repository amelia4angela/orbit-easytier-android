/*
 * ACL 空状态：盾牌 + 标题 + 说明。
 *
 * 这里**不放创建按钮** —— 上方的链类型 chips 常驻，本身就是切换/创建入口。
 * 再摆三个按钮就是两套入口（上一版就是这么重复的）。
 */
package com.easytier.ui.acl

import androidx.compose.foundation.layout.Column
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
import com.easytier.ui.T
import com.easytier.ui.glass.GlassRadius
import com.easytier.ui.glass.effects.glassSurface
import com.easytier.ui.glass.glassColors
import com.easytier.ui.glass.glassShape
import com.easytier.ui.theme.AppColors
import com.easytier.ui.theme.currentColors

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
 * 规则链空状态。标题写明当前类型，让用户知道自己在哪个 Tab 下。
 */
@Composable
fun AclEmptyState(
    chainType: Int,
    langZh: Boolean,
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
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Rounded.Shield,
            contentDescription = null,
            tint = glass.accent,
            modifier = Modifier.size(34.dp)
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = T(
                "还没有${chainTypeName(chainType, true)}链",
                "No chain of this type yet",
                langZh
            ),
            color = colors.textPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = T(
                "在上方选择这个类型即可创建。访问控制列表用于限制节点间的通信。",
                "Pick this type above to create one. Access control lists restrict communication between nodes.",
                langZh
            ),
            color = colors.textTertiary,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            lineHeight = 16.sp
        )
    }
}
