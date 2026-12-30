/*
 * 规则编辑弹窗。
 *
 * 字段分两层：基础 5 项（名称/动作/协议/源IP/端口）直接展开，其余 9 项收进「高级」。
 * 理由：一条典型规则只需要基础项，15 个字段全铺开会让弹窗滚两屏。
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
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.ui.AclAction
import com.easytier.ui.AclProtocol
import com.easytier.ui.AclRule
import com.easytier.ui.FormSection
import com.easytier.ui.HmSegmented
import com.easytier.ui.HmTextButton
import com.easytier.ui.HmSwitch
import com.easytier.ui.HmTextField
import com.easytier.ui.OrbitValidationMessage
import com.easytier.ui.T
import com.easytier.ui.theme.currentColors
import com.easytier.ui.glass.GlassRadius
import com.easytier.ui.glass.effects.glassSurface
import com.easytier.ui.glass.glassShape
import com.easytier.ui.theme.AppColors

/**
 * 规则编辑区（**卡片内联**，不是弹窗）。
 *
 * 为什么不弹窗：规则要改的字段多，弹窗里看不到上下文（上面是哪条链、其它规则长什么样），
 * 而且弹窗叠在长滚动页面上容易和键盘打架。展开在列表里改，改完直接就地收起。
 *
 * [availableGroups] 用于组引用校验：核心对未声明的组是**静默不匹配**，
 * 不拦住的话用户会以为规则生效了。
 */
@Composable
fun AclRuleInlineEditor(
    initial: AclRule,
    isNew: Boolean,
    langZh: Boolean,
    availableGroups: List<String>,
    onCancel: () -> Unit,
    onSave: (AclRule) -> Unit,
    modifier: Modifier = Modifier,
    colors: AppColors = currentColors(),
) {
    var draft by remember(initial) { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    val shape = remember { glassShape(GlassRadius.md) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .glassSurface(radius = GlassRadius.md, shape = shape, intensity = 0.75f)
            .padding(12.dp)
    ) {
        Text(
            text = if (isNew) {
                T("新增规则", "New rule", langZh)
            } else {
                T("编辑规则", "Edit rule", langZh)
            },
            color = colors.textPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 10.dp)
        )
        HmTextField(
            value = draft.name,
            onValueChange = { draft = draft.copy(name = it); error = null },
            label = T("规则名称", "Rule name", langZh),
            placeholder = "allow-lan",
            colors = colors
        )

        HmSegmented(
            label = T("动作", "Action", langZh),
            options = AclAction.selectable.map { it to actionName(it, langZh) },
            selected = draft.action,
            onSelect = { draft = draft.copy(action = it) },
            colors = colors,
            modifier = Modifier.padding(top = 12.dp)
        )

        HmSegmented(
            label = T("协议", "Protocol", langZh),
            options = AclProtocol.selectable.map { it to protocolName(it, langZh) },
            selected = draft.protocol,
            onSelect = { draft = draft.copy(protocol = it) },
            colors = colors,
            modifier = Modifier.padding(top = 12.dp)
        )

        HmTextField(
            value = joinCsv(draft.sourceIps),
            onValueChange = { draft = draft.copy(sourceIps = splitCsv(it)); error = null },
            label = T("源 IP / 网段", "Source IPs", langZh),
            placeholder = "10.144.144.0/24, 192.168.1.5/32",
            colors = colors,
            hint = T("逗号分隔；留空表示不限来源", "Comma separated; empty = any", langZh),
            modifier = Modifier.padding(top = 12.dp)
        )

        HmTextField(
            value = joinCsv(draft.ports),
            onValueChange = { draft = draft.copy(ports = splitCsv(it)); error = null },
            label = T("目标端口", "Destination ports", langZh),
            placeholder = "80, 443, 8000-8100",
            colors = colors,
            hint = T("支持单端口与范围；留空表示不限", "Ports or ranges; empty = any", langZh),
            modifier = Modifier.padding(top = 12.dp)
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            HmSwitch(
                checked = draft.enabled,
                onCheckedChange = { draft = draft.copy(enabled = it) }
            )
            Text(
                text = T("启用这条规则", "Enable this rule", langZh),
                color = colors.textSecondary,
                fontSize = 12.sp,
                modifier = Modifier.padding(start = 8.dp)
            )
        }

        // ── 高级 ──
        FormSection(
            title = T("高级选项", "Advanced", langZh),
            colors = colors,
            defaultExpanded = false
        ) {
            HmTextField(
                value = if (draft.priority == 0) "" else draft.priority.toString(),
                onValueChange = { draft = draft.copy(priority = it.toIntOrNull() ?: 0); error = null },
                label = T("优先级（0-65535，越大越优先）", "Priority (0-65535, higher wins)", langZh),
                placeholder = "0",
                colors = colors
            )

            HmTextField(
                value = joinCsv(draft.destinationIps),
                onValueChange = { draft = draft.copy(destinationIps = splitCsv(it)); error = null },
                label = T("目标 IP / 网段", "Destination IPs", langZh),
                placeholder = "10.144.144.0/24",
                colors = colors,
                modifier = Modifier.padding(top = 10.dp)
            )

            HmTextField(
                value = joinCsv(draft.sourcePorts),
                onValueChange = { draft = draft.copy(sourcePorts = splitCsv(it)); error = null },
                label = T("源端口", "Source ports", langZh),
                placeholder = "",
                colors = colors,
                modifier = Modifier.padding(top = 10.dp)
            )

            HmTextField(
                value = draft.description,
                onValueChange = { draft = draft.copy(description = it) },
                label = T("描述", "Description", langZh),
                placeholder = "",
                colors = colors,
                modifier = Modifier.padding(top = 10.dp)
            )

            HmTextField(
                value = if (draft.rateLimit == 0) "" else draft.rateLimit.toString(),
                onValueChange = { draft = draft.copy(rateLimit = it.toIntOrNull() ?: 0); error = null },
                label = T("限速（包/秒，0 = 不限）", "Rate limit (pps, 0 = off)", langZh),
                placeholder = "0",
                colors = colors,
                modifier = Modifier.padding(top = 10.dp)
            )

            HmTextField(
                value = if (draft.burstLimit == 0) "" else draft.burstLimit.toString(),
                onValueChange = { draft = draft.copy(burstLimit = it.toIntOrNull() ?: 0); error = null },
                label = T("突发允许量（0 = 不限）", "Burst allowance (0 = off)", langZh),
                placeholder = "0",
                colors = colors,
                modifier = Modifier.padding(top = 10.dp)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                HmSwitch(
                    checked = draft.stateful,
                    onCheckedChange = { draft = draft.copy(stateful = it) }
                )
                Text(
                    text = T(
                        "状态跟踪（已建立的连接不再逐包匹配）",
                        "Stateful (established connections skip per-packet matching)",
                        langZh
                    ),
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }

            val groupHint = if (availableGroups.isEmpty()) {
                T("尚未声明任何组", "No groups declared yet", langZh)
            } else {
                T(
                    "可选：${availableGroups.joinToString(", ")}",
                    "Available: ${availableGroups.joinToString(", ")}",
                    langZh
                )
            }

            HmTextField(
                value = joinCsv(draft.sourceGroups),
                onValueChange = { draft = draft.copy(sourceGroups = splitCsv(it)); error = null },
                label = T("源组", "Source groups", langZh),
                placeholder = "",
                colors = colors,
                hint = groupHint,
                modifier = Modifier.padding(top = 10.dp)
            )

            HmTextField(
                value = joinCsv(draft.destinationGroups),
                onValueChange = { draft = draft.copy(destinationGroups = splitCsv(it)); error = null },
                label = T("目标组", "Destination groups", langZh),
                placeholder = "",
                colors = colors,
                hint = groupHint,
                modifier = Modifier.padding(top = 10.dp)
            )

            Spacer(Modifier.height(4.dp))
        }

        OrbitValidationMessage(error) { message ->
            Text(
                text = message,
                color = colors.dangerText,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                modifier = Modifier.padding(top = 10.dp)
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(modifier = Modifier.weight(1f)) {
                HmTextButton(
                    text = T("取消", "Cancel", langZh),
                    colors = colors,
                    onClick = onCancel
                )
            }
            Box(modifier = Modifier.weight(1f)) {
                HmTextButton(
                    text = T("保存规则", "Save rule", langZh),
                    colors = colors,
                    onClick = {
                        val problem = validateAclRule(draft, availableGroups, langZh)
                        if (problem != null) error = problem else onSave(draft)
                    }
                )
            }
        }
    }
}
