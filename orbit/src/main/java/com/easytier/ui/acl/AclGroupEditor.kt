/*
 * 组编辑弹窗：组名 + 密钥（带显示/隐藏）。
 *
 * 密钥处理原则：输入框默认遮蔽，明文只在用户主动点「显示」时出现；
 * 任何日志都不打印（AppLogger 那侧也要挡住）。
 */
package com.easytier.ui.acl

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.ui.AclGroupDeclare
import com.easytier.ui.HmTextField
import com.easytier.ui.HmTextButton
import com.easytier.ui.T
import com.easytier.ui.theme.currentColors
import com.easytier.ui.theme.AppColors

/**
 * 组编辑弹窗。
 *
 * [existingNames] 用来查重：组名重复时核心的 membership 过滤会命中错的组，
 * 所以保存前拦掉（编辑自己时把自己排除）。
 */
@Composable
fun AclGroupEditor(
    initial: AclGroupDeclare,
    isNew: Boolean,
    langZh: Boolean,
    existingNames: List<String>,
    onDismiss: () -> Unit,
    onSave: (AclGroupDeclare) -> Unit,
    colors: AppColors = currentColors(),
) {
    var draft by remember { mutableStateOf(initial) }
    var visible by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // 编辑已有组时，自己原来的名字不算重复
    val takenNames = remember(existingNames, initial) {
        existingNames.filter { it != initial.groupName }
    }

    AclDialog(
        title = if (isNew) {
            T("添加组", "Add group", langZh)
        } else {
            T("编辑组", "Edit group", langZh)
        },
        onDismiss = onDismiss,
        onSave = {
            val name = draft.groupName.trim()
            when {
                name.isEmpty() ->
                    error = T("请填写组名", "Group name is required", langZh)
                name in takenNames ->
                    error = T("组名已存在", "Group name already exists", langZh)
                draft.groupSecret.isBlank() ->
                    error = T("请填写密钥", "Secret is required", langZh)
                else -> onSave(draft.copy(groupName = name))
            }
        },
        langZh = langZh,
        errorText = error,
        colors = colors,
    ) {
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
            modifier = Modifier.padding(top = 12.dp)
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            HmTextButton(
                text = if (visible) {
                    T("隐藏密钥", "Hide secret", langZh)
                } else {
                    T("显示密钥", "Show secret", langZh)
                },
                colors = colors,
                onClick = { visible = !visible }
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
            modifier = Modifier.padding(top = 12.dp)
        )
    }
}
