/*
 * 组管理：声明组（增删改，全部内联）+ 加入组（勾选本机已声明的组）。
 *
 * 为什么没有弹窗：编辑区和删除确认都就地展开在列表里，不打断上下文。
 * 删除确认用「这一行变成 确认删除？[删除][取消]」的形式，而不是弹窗。
 *
 * 「加入组」为什么只能从已声明的组里选：
 * 核心 peer_acl_groups() 是 declares.iter().filter(|id| members.contains(&id.group_name))
 * —— members 只是对 declares 的**名字过滤**，密钥仍取自 declares。
 * 所以 members 里写未声明的组名会被直接丢弃。让用户手输会造出一个
 * 「看着配了、实际不生效」的假配置。
 */
package com.easytier.ui.acl

import com.easytier.ui.glass.GlassMotion
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.ui.AclGroup
import com.easytier.ui.AclGroupDeclare
import com.easytier.ui.HmSwitch
import com.easytier.ui.HmTextButton
import com.easytier.ui.LocalConfigEditable
import com.easytier.ui.T
import com.easytier.ui.theme.currentColors
import com.easytier.ui.glass.GlassRadius
import com.easytier.ui.glass.components.glassPress
import com.easytier.ui.glass.effects.glassSurface
import com.easytier.ui.glass.glassColors
import com.easytier.ui.glass.glassShape
import com.easytier.ui.theme.AppColors

/** 密钥展示：固定长度星号，不随真实长度变化（不泄露长度信息）。 */
private const val SECRET_MASK = "••••••••"

/** 编辑目标：新增 / 第 index 条 / 无。 */
private sealed interface GroupEditTarget {
    data object None : GroupEditTarget
    data object New : GroupEditTarget
    data class Existing(val index: Int) : GroupEditTarget
}

@Composable
private fun GroupIconButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit,
    enabled: Boolean,
) {
    val shape = remember { glassShape(GlassRadius.sm) }
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(shape)
            .glassPress(enabled = enabled, pressScale = GlassMotion.IconScale, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else tint.copy(alpha = 0.5f),
            modifier = Modifier.size(15.dp)
        )
    }
}

@Composable
fun AclGroupManagement(
    group: AclGroup,
    langZh: Boolean,
    onChange: (AclGroup) -> Unit,
    modifier: Modifier = Modifier,
    colors: AppColors = currentColors(),
) {
    val glass = glassColors()
    val editable = LocalConfigEditable.current
    var editTarget by remember { mutableStateOf<GroupEditTarget>(GroupEditTarget.None) }
    var pendingDelete by remember { mutableStateOf<Int?>(null) }

    Column(modifier = modifier.fillMaxWidth()) {

        // ── 声明组 标题行 ──
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = T("声明组", "Declared groups", langZh),
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = T(
                        "在此定义网络中的组身份，以便在规则中使用。",
                        "Define group identities used by rules.",
                        langZh
                    ),
                    color = colors.textTertiary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            if (editTarget !is GroupEditTarget.New) {
                Box(modifier = Modifier.padding(start = 8.dp)) {
                    HmTextButton(
                        text = T("+ 添加", "+ Add", langZh),
                        colors = colors,
                        onClick = { editTarget = GroupEditTarget.New; pendingDelete = null },
                        enabled = editable,
                        fillWidth = false
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // ── 新增组（内联）──
        if (editTarget is GroupEditTarget.New) {
            AclGroupInlineEditor(
                initial = AclGroupDeclare(),
                isNew = true,
                langZh = langZh,
                existingNames = group.declares.map { it.groupName },
                onCancel = { editTarget = GroupEditTarget.None },
                onSave = { next ->
                    onChange(group.copy(declares = group.declares + next))
                    editTarget = GroupEditTarget.None
                },
                colors = colors
            )
            Spacer(Modifier.height(8.dp))
        }

        // ── 组列表 ──
        if (group.declares.isEmpty() && editTarget !is GroupEditTarget.New) {
            Text(
                text = T("还没有声明任何组", "No groups declared yet", langZh),
                color = colors.textTertiary,
                fontSize = 12.sp,
                modifier = Modifier.padding(vertical = 10.dp)
            )
        } else {
            group.declares.forEachIndexed { index, declare ->
                val target = editTarget
                when {
                    // 正在编辑这一条 → 就地展开编辑器
                    target is GroupEditTarget.Existing && target.index == index -> {
                        AclGroupInlineEditor(
                            initial = declare,
                            isNew = false,
                            langZh = langZh,
                            existingNames = group.declares.map { it.groupName },
                            onCancel = { editTarget = GroupEditTarget.None },
                            onSave = { next ->
                                val list = group.declares.toMutableList()
                                list[index] = next
                                // 改名时同步 members，否则成员引用会指向旧名字失效
                                val members = if (declare.groupName != next.groupName) {
                                    group.members.map {
                                        if (it == declare.groupName) next.groupName else it
                                    }.distinct()
                                } else group.members
                                onChange(group.copy(declares = list, members = members))
                                editTarget = GroupEditTarget.None
                            },
                            colors = colors
                        )
                    }
                    // 等待删除确认 → 这一行变成确认条
                    pendingDelete == index -> DeleteConfirmRow(
                        question = T(
                            "删除组「${declare.groupName}」？引用它的规则会失去这个条件。",
                            "Delete group \"${declare.groupName}\"? Rules referencing it lose this condition.",
                            langZh
                        ),
                        langZh = langZh,
                        colors = colors,
                        onCancel = { pendingDelete = null },
                        onConfirm = {
                            val list = group.declares.toMutableList()
                            if (index in list.indices) list.removeAt(index)
                            onChange(
                                group.copy(
                                    declares = list,
                                    members = group.members - declare.groupName
                                )
                            )
                            pendingDelete = null
                        }
                    )
                    else -> DeclareRow(
                        declare = declare,
                        langZh = langZh,
                        colors = colors,
                        editable = editable,
                        onEdit = {
                            editTarget = GroupEditTarget.Existing(index)
                            pendingDelete = null
                        },
                        onDelete = {
                            pendingDelete = index
                            editTarget = GroupEditTarget.None
                        }
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // ── 加入组 ──
        Text(
            text = T("加入组", "Join groups", langZh),
            color = colors.textPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = T(
                "勾选本机要作为成员的组。只能选已声明的组 —— 未声明的组名会被核心忽略。",
                "Pick the groups this node belongs to. Only declared groups can be joined — undeclared names are ignored by the core.",
                langZh
            ),
            color = colors.textTertiary,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            modifier = Modifier.padding(top = 2.dp)
        )

        Spacer(Modifier.height(8.dp))

        if (group.declares.isEmpty()) {
            Text(
                text = T("先声明组，才能加入。", "Declare a group first.", langZh),
                color = colors.textTertiary,
                fontSize = 12.sp
            )
        } else {
            group.declares.forEach { declare ->
                val name = declare.groupName
                if (name.isBlank()) return@forEach
                val joined = group.members.contains(name)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HmSwitch(
                        checked = joined,
                        onCheckedChange = { on ->
                            onChange(
                                group.copy(
                                    members = if (on) (group.members + name).distinct()
                                    else group.members - name
                                )
                            )
                        }
                    )
                    Text(
                        text = name,
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
            }
        }
    }
}

/** 内联删除确认条：文字 + 取消/删除，替代弹窗。 */
@Composable
private fun DeleteConfirmRow(
    question: String,
    langZh: Boolean,
    colors: AppColors,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    val shape = remember { glassShape(GlassRadius.sm) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(shape)
            .background(colors.dangerBg)
            .padding(10.dp)
    ) {
        Text(
            text = question,
            color = colors.dangerText,
            fontSize = 12.sp,
            lineHeight = 16.sp
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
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
                    text = T("删除", "Delete", langZh),
                    colors = colors,
                    onClick = onConfirm,
                    danger = true
                )
            }
        }
    }
}

/** 声明组一行：组名 + 掩码密钥 + 编辑/删除。 */
@Composable
private fun DeclareRow(
    declare: AclGroupDeclare,
    langZh: Boolean,
    colors: AppColors,
    editable: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val glass = glassColors()
    val shape = remember { glassShape(GlassRadius.sm) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(shape)
            .glassSurface(radius = GlassRadius.sm, shape = shape, intensity = 0.4f)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = declare.groupName.ifBlank { T("未命名组", "Unnamed", langZh) },
                color = colors.textPrimary,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (declare.groupSecret.isBlank()) {
                    T("（无密钥）", "(no secret)", langZh)
                } else {
                    SECRET_MASK
                },
                color = colors.textTertiary,
                fontSize = 11.sp,
                maxLines = 1
            )
        }
        GroupIconButton(
            icon = Icons.Rounded.Edit,
            contentDescription = T("编辑", "Edit", langZh),
            tint = glass.accent,
            onClick = onEdit,
            enabled = editable
        )
        GroupIconButton(
            icon = Icons.Rounded.Delete,
            contentDescription = T("删除", "Delete", langZh),
            tint = colors.dangerText,
            onClick = onDelete,
            enabled = editable
        )
    }
}
