package com.easytier.ui

import com.easytier.ui.glass.components.glassPress
import com.easytier.ui.glass.GlassMotion
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.ui.glass.GlassRadius
import com.easytier.ui.glass.GlassSpace
import com.easytier.ui.glass.components.GlassButton
import com.easytier.ui.glass.components.GlassButtonTone
import com.easytier.ui.glass.components.GlassDialog
import com.easytier.ui.glass.glassColors
import com.easytier.ui.glass.glassShape
import com.easytier.ui.theme.currentColors
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material3.Icon
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.layout.height

/**
 * 「配置管理器」弹窗（原来是 MainActivity 里的 AlertDialog）。
 *
 * 逻辑与文案保持原样：点列表项 = 切换到该配置（[onSelect] 给的是下标，调用方负责
 * loadConfig 并关闭）；底部两个动作「删除」「新建…」。
 *
 * 外观统一走 [GlassDialog]（20dp 圆角乳白玻璃面板 + specular/描边 + 弹性浮现），
 * 按钮走 [GlassButton]：语义色 + spring 按压；列表只是换壳，选中项用 ✓ 标记。
 *
 * 「取消」按钮已去掉：Dialog 会把「点空白处 / 返回键」变成 onDismiss，少一个按钮更干净。
 */
@Composable
fun ConfigManagerDialog(
    names: List<String>?,
    currentName: String,
    langZh: Boolean,
    onSelect: (Int) -> Unit,
    onNew: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val glass = glassColors()

    var last by remember { mutableStateOf(emptyList<String>() to currentName) }
    androidx.compose.runtime.SideEffect { if (names != null) last = names to currentName }
    val displayNames = names ?: last.first
    val displayCurrent = if (names != null) currentName else last.second
    GlassDialog(
        visible = names != null,
        onDismiss = onDismiss,
        title = T("配置管理器", "Config Manager", langZh),
        // 轻量列表弹窗：不压暗背景（与「连接配置服务器」一致）。
        // 透明点击层仍在，点空白关闭照常可用。
        dimBackground = false
    ) {
        Text(
            text = T("当前: $displayCurrent", "Current: $displayCurrent", langZh),
            color = glass.textTertiary,
            fontSize = 12.sp
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 260.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            displayNames.forEachIndexed { index, name ->
                val selected = name == displayCurrent
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(glassShape(GlassRadius.sm))
                        .background(if (selected) glass.accentSoft else Color.Transparent)
                        .glassPress(pressScale = GlassMotion.RowScale) { onSelect(index) }
                        // 选项行触控高度 ≥ 44dp
                        .heightIn(min = 44.dp)
                        .padding(horizontal = 10.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = name,
                        color = if (selected) glass.accent else glass.textSecondary,
                        fontSize = 14.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        modifier = Modifier.weight(1f)
                    )
                    if (selected) {
                        Text("✓", color = glass.accent, fontSize = 13.sp)
                    }
                }
            }
        }
        GlassDialogActionRow {
            GlassButton(
                text = T("删除", "Delete", langZh),
                tone = GlassButtonTone.SECONDARY,
                rounded = GlassRadius.md,
                minHeight = 44.dp,
                modifier = Modifier.weight(1f),
                onClick = onDelete
            )
            GlassButton(
                text = T("新建…", "New…", langZh),
                tone = GlassButtonTone.PRIMARY,
                rounded = GlassRadius.md,
                minHeight = 44.dp,
                modifier = Modifier.weight(1f),
                onClick = onNew
            )
        }
    }
}

/**
 * 「确认删除 <name>？」—— 替代原来的「先选要删哪一个」列表。
 *
 * 删除对象固定为**当前选中的配置**（由调用方传 name），所以整个流程只剩一个确认框：
 * 按钮「关闭」+「删除（红）」；点空白处 / 返回键同样取消（[GlassDialog] 的 onDismiss）。
 * 默认配置不可删的校验放在调用方（[com.easytier.MainActivity.showDeleteConfigDialog]）。
 */
@Composable
fun DeleteConfigConfirmDialog(
    name: String?,
    langZh: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val glass = glassColors()
    // 退出动画期间 name 已经变 null，正文还得显示原名字 —— 记住最后一次非空值。
    var lastShown by remember { mutableStateOf("") }
    LaunchedEffect(name) { if (name != null) lastShown = name }
    val display = name ?: lastShown

    GlassDialog(
        visible = name != null,
        confirmation = true,
        onDismiss = onDismiss,
        title = T("删除配置", "Delete Config", langZh)
    ) {
        Text(
            text = T("确认删除「$display」？", "Delete \"$display\"?", langZh),
            color = glass.textSecondary,
            fontSize = 13.sp,
            lineHeight = 18.sp
        )
        Text(
            text = T(
                "该配置会从本机配置列表中移除，无法撤回。",
                "The config file is removed from this device. This cannot be undone.",
                langZh
            ),
            color = glass.textTertiary,
            fontSize = 11.sp,
            lineHeight = 15.sp
        )
        GlassDialogActionRow {
            GlassButton(
                text = T("关闭", "Close", langZh),
                tone = GlassButtonTone.SECONDARY,
                rounded = GlassRadius.md,
                minHeight = 44.dp,
                modifier = Modifier.weight(1f),
                onClick = onDismiss
            )
            GlassButton(
                text = T("删除", "Delete", langZh),
                tone = GlassButtonTone.DANGER,
                rounded = GlassRadius.md,
                minHeight = 44.dp,
                modifier = Modifier.weight(1f),
                onClick = { if (display.isNotEmpty()) onConfirm(display) }
            )
        }
    }
}

/**
 * 「新建配置」—— 替代原来的 AlertDialog + EditText。
 *
 * 两层：输入名字（同名时提示会覆盖）→ 覆盖确认。整个流程都在 [GlassDialog] 外壳里，
 * 与配置管理器 / 删除确认的圆角、乳白玻璃底、按钮层级完全一致。
 */
@Composable
fun NewConfigDialog(
    visible: Boolean,
    langZh: Boolean,
    existingNames: List<String>,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = currentColors()
    val glass = glassColors()
    var name by remember { mutableStateOf("") }
    var askOverwrite by remember { mutableStateOf(false) }
    LaunchedEffect(visible) {
        if (visible) {
            name = ""
            askOverwrite = false
        }
    }

    val trimmed = name.trim()
    val exists = trimmed.isNotEmpty() && existingNames.any { it == trimmed }

    GlassDialog(
        visible = visible,
        onDismiss = onDismiss,
        title = if (askOverwrite) {
            T("覆盖确认", "Overwrite?", langZh)
        } else {
            T("新建配置", "New Config", langZh)
        }
    ) {
        if (askOverwrite) {
            Text(
                text = T("配置「$trimmed」已存在，覆盖吗？", "Config \"$trimmed\" exists. Overwrite?", langZh),
                color = glass.textSecondary,
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
            GlassDialogActionRow {
                GlassButton(
                    text = T("返回", "Back", langZh),
                    tone = GlassButtonTone.SECONDARY,
                    rounded = GlassRadius.md,
                    minHeight = 44.dp,
                    modifier = Modifier.weight(1f),
                    onClick = { askOverwrite = false }
                )
                GlassButton(
                    text = T("覆盖", "Overwrite", langZh),
                    tone = GlassButtonTone.PRIMARY,
                    rounded = GlassRadius.md,
                    minHeight = 44.dp,
                    modifier = Modifier.weight(1f),
                    onClick = { onSave(trimmed) }
                )
            }
        } else {
            HmTextField(
                value = name,
                onValueChange = { name = it },
                label = "",
                placeholder = T("输入新配置名称", "Enter config name", langZh),
                colors = colors,
                hint = if (exists) {
                    T("已存在同名配置，保存会覆盖", "A config with this name exists; saving overwrites it", langZh)
                } else null,
                // 弹窗里永远可编辑（不受运行中锁定影响）
                enabled = true
            )
            GlassDialogActionRow {
                // 不给「关闭」按钮：点空白 / 返回键即可退出，这里只留「保存」
                GlassButton(
                    text = T("保存", "Save", langZh),
                    tone = GlassButtonTone.PRIMARY,
                    rounded = GlassRadius.md,
                    minHeight = 44.dp,
                    modifier = Modifier.weight(1f),
                    enabled = trimmed.isNotEmpty(),
                    onClick = {
                        if (exists) askOverwrite = true else onSave(trimmed)
                    }
                )
            }
        }
    }
}

/**
 * 「配置服务器」弹窗（原来是 AlertDialog + EditText）。
 *
 * 逻辑与文案保持原样：输入 URL → 「获取」回调 [onFetch]（空串仍交给调用方忽略），
 * 「关闭」/ 点空白关闭。外框/标题/按钮统一走 [GlassDialog] + [GlassButton]。
 */
@Composable
fun ConfigServerDialog(
    visible: Boolean,
    langZh: Boolean,
    onFetch: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = currentColors()
    var url by remember { mutableStateOf("") }
    LaunchedEffect(visible) { if (visible) url = "" }

    // 轻校验：非空且带协议前缀。给用户即时反馈，而不是点了「获取」才失败。
    val trimmed = url.trim()
    val looksValid = trimmed.length > 8 &&
        (trimmed.startsWith("https://") || trimmed.startsWith("http://"))

    GlassDialog(
        visible = visible,
        onDismiss = onDismiss,
        title = T("连接配置服务器", "Config Server", langZh),
        // 轻量输入弹窗：不压暗背景，保留页面原本的亮度与玻璃观感。
        // 透明层仍在，所以「点空白关闭」照常可用。
        dimBackground = false
    ) {
        // 顶部说明：一个小图标 + 一行解释，替代原来「只有输入框」的空白感
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Outlined.Dns,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = colors.accentLight
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = T(
                    "从远程服务器拉取共享的配置模板，导入后可在本机继续编辑。",
                    "Fetch a shared config template from a remote server, then edit it locally.",
                    langZh
                ),
                color = colors.textSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
        }

        Spacer(Modifier.height(14.dp))

        HmTextField(
            value = url,
            onValueChange = { url = it },
            label = T("服务器地址", "Server URL", langZh),
            placeholder = "https://example.com/config.toml",
            keyboardType = KeyboardType.Uri,
            colors = colors,
            hint = if (trimmed.isNotEmpty() && !looksValid) {
                T("地址需以 http:// 或 https:// 开头", "URL must start with http:// or https://", langZh)
            } else null
        )

        Spacer(Modifier.height(16.dp))

        GlassDialogActionRow {
            // 不给「关闭」按钮：点空白 / 返回键即可退出，这里只留「获取」
            GlassButton(
                text = T("获取", "Fetch", langZh),
                tone = GlassButtonTone.PRIMARY,
                rounded = GlassRadius.md,
                minHeight = 44.dp,
                modifier = Modifier.weight(1f),
                // 地址不合法时置灰，避免用户点了没反应不知道哪里错
                enabled = looksValid,
                leadingIcon = Icons.Outlined.FileDownload,
                onClick = { onFetch(trimmed) }
            )
        }
    }
}

/** 弹窗底部按钮行：每个按钮等分宽度，间距 [GlassSpace.sm]。 */
@Composable
private fun GlassDialogActionRow(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(GlassSpace.sm),
        content = content
    )
}
