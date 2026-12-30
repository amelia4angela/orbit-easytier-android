/*
 * 组编辑区（**卡片内联**，不是弹窗）。
 *
 * 密钥处理原则：默认遮蔽，明文只在用户主动点「显示」时出现；任何日志都不打印。
 */
package com.easytier.ui.acl

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.ui.AclGroupDeclare
import com.easytier.ui.HmTextField
import com.easytier.ui.OrbitValidationMessage
import com.easytier.ui.HmTextButton
import com.easytier.ui.T
import com.easytier.ui.glass.GlassRadius
import com.easytier.ui.glass.effects.glassSurface
import com.easytier.ui.glass.glassShape
import com.easytier.ui.theme.AppColors
import com.easytier.ui.theme.currentColors

/**
 * 组编辑区。
 *
 * [existingNames] 用来查重：组名重复时核心的 membership 过滤会命中错的组。
 * 编辑自己时排除原名，否则改完保存会误报「已存在」。
 */
@Composable
fun AclGroupInlineEditor(
    initial: AclGroupDeclare,
    isNew: Boolean,
    langZh: Boolean,
    existingNames: List<String>,
    onCancel: () -> Unit,
    onSave: (AclGroupDeclare) -> Unit,
    modifier: Modifier = Modifier,
    colors: AppColors = currentColors(),
) {
    var draft by remember(initial) { mutableStateOf(initial) }
    var visible by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val taken = remember(existingNames, initial) {
        existingNames.filter { it != initial.groupName }
    }
    val shape = remember { glassShape(GlassRadius.md) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .glassSurface(radius = GlassRadius.md, shape = shape, intensity = 0.75f)
            .padding(12.dp)
    ) {
        Text(
            text = if (isNew) T("新增组", "New group", langZh) else T("编辑组", "Edit group", langZh),
            color = colors.textPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 10.dp)
        )

        HmTextField(
            value = draft.groupName,
            onValueChange = { draft = draft.copy(groupName = it); error = null },
            label = T("组名", "Group name", langZh),
            placeholder = "admin",
            colors = colors
        )

        HmTextField(
            value = draft.groupSecret,
            onValueChange = { draft = draft.copy(groupSecret = it); error = null },
            label = T("密钥", "Secret", langZh),
            placeholder = "",
            password = !visible,
            colors = colors,
            hint = T(
                "同组成员需使用相同密钥；不会写入日志",
                "Members of the same group share this secret; never written to logs",
                langZh
            ),
            modifier = Modifier.padding(top = 10.dp)
        )

        Box(modifier = Modifier.padding(top = 8.dp)) {
            HmTextButton(
                text = if (visible) T("隐藏密钥", "Hide secret", langZh) else T("显示密钥", "Show secret", langZh),
                colors = colors,
                onClick = { visible = !visible },
                fillWidth = false
            )
        }

        Text(
            text = T(
                "组用于批量授权：规则里引用组名，就不必逐个列 IP。",
                "Groups authorise in bulk: reference the group name in rules instead of listing IPs.",
                langZh
            ),
            color = colors.textTertiary,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            modifier = Modifier.padding(top = 10.dp)
        )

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
                    text = T("保存组", "Save group", langZh),
                    colors = colors,
                    onClick = {
                        val name = draft.groupName.trim()
                        when {
                            name.isEmpty() ->
                                error = T("请填写组名", "Group name is required", langZh)
                            name in taken ->
                                error = T("组名已存在", "Group name already exists", langZh)
                            draft.groupSecret.isBlank() ->
                                error = T("请填写密钥", "Secret is required", langZh)
                            else -> onSave(draft.copy(groupName = name))
                        }
                    }
                )
            }
        }
    }
}
