/*
 * 组管理 Tab：声明组（增删改）+ 加入组（勾选本机已声明的组）。
 *
 * 「加入组」为什么只能从已声明的组里选：
 * 核心 peer_acl_groups() 的实现是
 *     declares.iter().filter(|id| members.contains(&id.group_name))
 * —— members 只是对 declares 的**名字过滤**，密钥仍然取自 declares。
 * 所以 members 里写一个未声明的组名会被直接丢弃（有单测覆盖这个行为）。
 * 让用户手输组名会造出一个「看着配了、实际不生效」的假配置。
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

/** 密钥的展示形态：固定长度星号，不随真实密钥长度变化（避免泄露长度信息）。 */
private const val SECRET_MASK = "••••••••"

@Composable
private fun GroupIconButton(
    icon: ImageVector,
    contentDescription: String,
    tint: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
    enabled: Boolean,
) {
    val shape = remember { glassShape(GlassRadius.sm) }
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(shape)
            .glassPress(enabled = enabled, pressScale = 1f, onClick = onClick),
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

/**
 * 组管理内容。
 *
 * [onChange] 提交整个 AclGroup（declares + members 一起），
 * 因为删除声明组时必须同步清理引用它的 members，否则会留下悬空成员。
 */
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
    var editingIndex by remember { mutableStateOf<Int?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<Int?>(null) }

    // 声明组列表
    Column(modifier = modifier.fillMaxWidth()) {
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
            Box(modifier = Modifier.padding(start = 8.dp)) {
                HmTextButton(
                    text = T("+ 添加", "+ Add", langZh),
                    colors = colors,
                    onClick = { showAdd = true },
                    enabled = editable,
                    fillWidth = false,
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        if (group.declares.isEmpty()) {
            Text(
                text = T("还没有声明任何组", "No groups declared yet", langZh),
                color = colors.textTertiary,
                fontSize = 12.sp,
                modifier = Modifier.padding(vertical = 10.dp)
            )
        } else {
            group.declares.forEachIndexed { index, declare ->
                DeclareRow(
                    declare = declare,
                    langZh = langZh,
                    colors = colors,
                    editable = editable,
                    onEdit = { editingIndex = index },
                    onDelete = { confirmDelete = index },
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        // 加入组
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
                            val next = if (on) {
                                (group.members + name).distinct()
                            } else {
                                group.members - name
                            }
                            onChange(group.copy(members = next))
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

    // ── 弹窗 ──
    if (showAdd) {
        AclGroupEditor(
            initial = AclGroupDeclare(),
            isNew = true,
            langZh = langZh,
            existingNames = group.declares.map { it.groupName },
            onDismiss = { showAdd = false },
            onSave = { next ->
                onChange(group.copy(declares = group.declares + next))
                showAdd = false
            },
            colors = colors,
        )
    }

    editingIndex?.let { index ->
        val target = group.declares.getOrNull(index)
        if (target == null) {
            editingIndex = null
        } else {
            AclGroupEditor(
                initial = target,
                isNew = false,
                langZh = langZh,
                existingNames = group.declares.map { it.groupName },
                onDismiss = { editingIndex = null },
                onSave = { next ->
                    val list = group.declares.toMutableList()
                    list[index] = next
                    // 改名时同步 members，否则成员引用会指向旧名字而失效
                    val members = if (target.groupName != next.groupName) {
                        group.members.map { if (it == target.groupName) next.groupName else it }.distinct()
                    } else {
                        group.members
                    }
                    onChange(group.copy(declares = list, members = members))
                    editingIndex = null
                },
                colors = colors,
            )
        }
    }

    confirmDelete?.let { index ->
        val target = group.declares.getOrNull(index)
        if (target == null) {
            confirmDelete = null
        } else {
            AclDialog(
                title = T("删除组", "Delete group", langZh),
                onDismiss = { confirmDelete = null },
                onSave = {
                    onConfirmDelete(group, index, target.groupName, onChange)
                    confirmDelete = null
                },
                langZh = langZh,
                colors = colors,
            ) {
                Text(
                    text = T(
                        "确定删除组「${target.groupName}」？引用它的规则会失去这个匹配条件。",
                        "Delete group \"${target.groupName}\"? Rules referencing it lose this condition.",
                        langZh
                    ),
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
        }
    }
}

/** 删除声明组：同步把 members 里的引用清掉，避免留下悬空成员。 */
private fun onConfirmDelete(
    group: AclGroup,
    index: Int,
    name: String,
    onChange: (AclGroup) -> Unit,
) {
    val list = group.declares.toMutableList()
    if (index in list.indices) list.removeAt(index)
    onChange(group.copy(declares = list, members = group.members - name))
}

/** 声明组的一行：组名 + 掩码密钥 + 编辑/删除。 */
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
