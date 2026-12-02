/*
 * 单条规则链的配置表单：名称 / 启用 / 类型 / 默认动作 / 描述 + 危险提示。
 *
 * 不用 FormCard 包：这个表单本来就嵌在「访问控制」那张卡里，再套一层玻璃卡
 * 会变成浮块叠浮块。外层结构由 AclManagementScreen 负责。
 */
package com.easytier.ui.acl

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.ui.AclAction
import com.easytier.ui.AclChain
import com.easytier.ui.AclChainType
import com.easytier.ui.HmSegmented
import com.easytier.ui.HmSwitch
import com.easytier.ui.HmTextField
import com.easytier.ui.T
import com.easytier.ui.theme.currentColors
import com.easytier.ui.theme.AppColors

/** 动作显示文案。Noop 不暴露 —— 选了等于这条规则/链什么都不做。 */
internal fun actionName(action: Int, langZh: Boolean): String = when (action) {
    AclAction.ALLOW -> T("允许", "Allow", langZh)
    AclAction.DROP -> T("拒绝", "Drop", langZh)
    else -> T("不处理", "Noop", langZh)
}

/**
 * 链的基本配置。
 *
 * [onChangeChainType] 单独传：改类型会让这条链「搬家」到另一个 Tab，
 * 需要父层同步切换选中的 Tab，否则用户会看到链突然消失。
 */
@Composable
fun AclChainForm(
    chain: AclChain,
    langZh: Boolean,
    colors: AppColors = currentColors(),
    onChange: (AclChain) -> Unit,
    onChangeChainType: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {

        // 危险提示：默认拒绝 + 没有启用的放行规则 = 这条链的流量全被拦掉
        if (chain.isDangerous) {
            Text(
                text = T(
                    "⚠ 默认拒绝且没有启用的放行规则 —— 这条链会拦掉所有流量，可能导致断网。",
                    "⚠ Default Drop with no enabled Allow rule — this chain blocks all traffic and may cut off connectivity.",
                    langZh
                ),
                color = colors.dangerText,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                modifier = Modifier.padding(bottom = 10.dp)
            )
        }

        HmTextField(
            value = chain.name,
            onValueChange = { onChange(chain.copy(name = it)) },
            label = T("链名称", "Chain name", langZh),
            placeholder = "protect",
            colors = colors
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            HmSwitch(
                checked = chain.enabled,
                onCheckedChange = { onChange(chain.copy(enabled = it)) }
            )
            Text(
                text = T("启用这条链", "Enable this chain", langZh),
                color = colors.textSecondary,
                fontSize = 12.sp,
                modifier = Modifier.padding(start = 8.dp)
            )
        }

        HmSegmented(
            label = T("类型", "Type", langZh),
            options = AclChainType.selectable.map { it to chainTypeName(it, langZh) },
            selected = chain.chainType,
            onSelect = onChangeChainType,
            colors = colors,
            modifier = Modifier.padding(top = 12.dp)
        )

        HmSegmented(
            label = T("无规则匹配时的动作", "Default action when no rule matches", langZh),
            options = AclAction.selectable.map { it to actionName(it, langZh) },
            selected = chain.defaultAction,
            onSelect = { onChange(chain.copy(defaultAction = it)) },
            colors = colors,
            modifier = Modifier.padding(top = 12.dp)
        )
        if (chain.defaultAction == AclAction.DROP) {
            Text(
                text = T(
                    "未匹配任何规则时会丢弃，请确认已添加放行规则。",
                    "Traffic is dropped when no rule matches — make sure an Allow rule exists.",
                    langZh
                ),
                color = colors.warning,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                modifier = Modifier.padding(top = 6.dp)
            )
        }

        HmTextField(
            value = chain.description,
            onValueChange = { onChange(chain.copy(description = it)) },
            label = T("描述（可选）", "Description (optional)", langZh),
            placeholder = "",
            colors = colors,
            modifier = Modifier.padding(top = 12.dp)
        )

        Spacer(Modifier.height(4.dp))
    }
}
