/*
 * 规则列表里的一行（紧凑卡片，不是真表格）。
 *
 * 参考图用的是 5 列表格，但窄屏上「匹配」列会被压成两三行。这里改成两行卡片：
 * 第一行是「启用 / 名称 / 动作 / 操作」，第二行是自动生成的匹配摘要。
 * 信息量不减，但不用横向滚动。
 */
package com.easytier.ui.acl

import com.easytier.ui.glass.GlassMotion
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.ui.AclAction
import com.easytier.ui.AclProtocol
import com.easytier.ui.AclRule
import com.easytier.ui.HmSwitch
import com.easytier.ui.LocalConfigEditable
import com.easytier.ui.T
import com.easytier.ui.theme.currentColors
import com.easytier.ui.glass.GlassRadius
import com.easytier.ui.glass.components.glassPress
import com.easytier.ui.glass.effects.glassSurface
import com.easytier.ui.glass.glassColors
import com.easytier.ui.glass.glassShape
import com.easytier.ui.theme.AppColors

internal fun protocolName(proto: Int, langZh: Boolean): String = when (proto) {
    AclProtocol.ANY -> T("任意", "Any", langZh)
    AclProtocol.TCP -> "TCP"
    AclProtocol.UDP -> "UDP"
    AclProtocol.ICMP -> "ICMP"
    AclProtocol.ICMPV6 -> "ICMPv6"
    else -> "?"
}

/**
 * 匹配条件摘要 —— 「协议 · 源IP · 端口」。
 *
 * 各项取首个值，多了用 `…` 收尾：卡片第二行只够放一行，完整列表在编辑弹窗里看。
 */
internal fun ruleMatchSummary(rule: AclRule, langZh: Boolean): String {
    val parts = mutableListOf<String>()
    parts.add(protocolName(rule.protocol, langZh))

    if (rule.sourceIps.isNotEmpty()) {
        val head = rule.sourceIps.first()
        parts.add(if (rule.sourceIps.size > 1) "$head…" else head)
    }
    if (rule.destinationIps.isNotEmpty()) {
        val head = rule.destinationIps.first()
        parts.add("→" + if (rule.destinationIps.size > 1) "$head…" else head)
    }
    if (rule.ports.isNotEmpty()) {
        val head = rule.ports.take(2).joinToString(",")
        parts.add(if (rule.ports.size > 2) "$head…" else head)
    }
    if (rule.sourceGroups.isNotEmpty()) {
        parts.add("g:" + rule.sourceGroups.take(2).joinToString(","))
    }
    if (rule.sourceIps.isEmpty() && rule.destinationIps.isEmpty() &&
        rule.ports.isEmpty() && rule.sourceGroups.isEmpty()
    ) {
        parts.add(T("全部流量", "all traffic", langZh))
    }
    return parts.joinToString(" · ")
}

/** 动作徽章：允许用强调色，拒绝用危险色。 */
@Composable
private fun ActionBadge(rule: AclRule, langZh: Boolean, colors: AppColors) {
    val glass = glassColors()
    val shape = remember { glassShape(GlassRadius.full) }
    val isAllow = rule.action == AclAction.ALLOW
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (isAllow) glass.accent.copy(alpha = 0.14f) else colors.dangerBg)
            .padding(horizontal = 8.dp, vertical = 2.dp)
    ) {
        Text(
            text = actionName(rule.action, langZh),
            color = if (isAllow) glass.accent else colors.dangerText,
            fontSize = 11.sp,
            maxLines = 1
        )
    }
}

/** 行内小图标按钮（编辑 / 删除）。 */
@Composable
private fun RowIconButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit,
    enabled: Boolean,
) {
    val shape = remember { glassShape(GlassRadius.sm) }
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(shape)
            .glassPress(enabled = enabled, pressScale = GlassMotion.IconScale, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else tint.copy(alpha = 0.5f),
            modifier = Modifier.size(16.dp)
        )
    }
}

/**
 * 单条规则行。
 *
 * [onToggle] 只翻启停、不打开编辑器 —— 列表里最常做的操作是临时停一条规则，
 * 每次都进弹窗太慢。
 */
@Composable
fun AclRuleCard(
    rule: AclRule,
    langZh: Boolean,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    colors: AppColors = currentColors(),
) {
    val glass = glassColors()
    val shape = remember { glassShape(GlassRadius.sm) }
    val editable = LocalConfigEditable.current
    val shownName = rule.name.ifBlank { T("未命名规则", "Unnamed rule", langZh) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .glassSurface(radius = GlassRadius.sm, shape = shape, intensity = 0.4f)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HmSwitch(
                checked = rule.enabled,
                onCheckedChange = onToggle
            )

            Text(
                text = shownName,
                color = if (rule.enabled) colors.textPrimary else colors.textTertiary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 10.dp)
            )

            ActionBadge(rule = rule, langZh = langZh, colors = colors)

            RowIconButton(
                icon = Icons.Rounded.Edit,
                contentDescription = T("编辑", "Edit", langZh),
                tint = glass.accent,
                onClick = onEdit,
                enabled = editable
            )
            RowIconButton(
                icon = Icons.Rounded.Delete,
                contentDescription = T("删除", "Delete", langZh),
                tint = colors.dangerText,
                onClick = onDelete,
                enabled = editable
            )
        }

        Text(
            text = ruleMatchSummary(rule, langZh),
            color = colors.textTertiary,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 48.dp, top = 1.dp)
        )
    }
}
