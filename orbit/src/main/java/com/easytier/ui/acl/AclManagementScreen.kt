/*
 * ACL 管理主界面：Tab（规则链 / 组管理）+ 链类型 chips + 内容编排。
 *
 * 交互原则（按用户要求调整过）：
 *  1. 不用弹窗 —— 规则编辑、组编辑、删除确认全部就地展开在卡片里
 *  2. 不重复入口 —— 链类型的唯一入口是 chips；空状态只给文字提示，不再摆
 *     一组「入站/出站/转发」按钮（上一版和 chips 重复了）
 *
 * 关于「同类型多条链」：底层 chains 是数组、chain_type 可重复，手写的 TOML 完全可能
 * 有两 inbound 链。这里把同类型的链全部平铺，而不是只取第一条 —— 只取第一条会静默
 * 改变 ACL 语义（另一条链的规则凭空消失）。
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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.ui.AclChain
import com.easytier.ui.AclChainType
import com.easytier.ui.AclConfig
import com.easytier.ui.AclRule
import com.easytier.jni.EasyTierManager
import com.easytier.ui.AclStatsBlock
import com.easytier.ui.ConfigState
import com.easytier.ui.HmTextButton
import com.easytier.ui.HmToggle
import com.easytier.ui.LocalConfigEditable
import com.easytier.ui.T
import com.easytier.ui.theme.currentColors
import com.easytier.ui.glass.GlassRadius
import com.easytier.ui.glass.components.glassPress
import com.easytier.ui.glass.effects.glassSurface
import com.easytier.ui.glass.glassColors
import com.easytier.ui.glass.glassShape
import com.easytier.ui.theme.AppColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class AclTab { CHAINS, GROUPS }

/** 当前打开着编辑器的规则：chain 索引 + rule 索引（rule 为 null 表示新增）。 */
private data class RuleEdit(val chain: Int, val rule: Int?)

@Composable
fun AclManagementScreen(
    config: ConfigState,
    onConfigChange: (ConfigState) -> Unit,
    langZh: Boolean,
    modifier: Modifier = Modifier,
    colors: AppColors = currentColors(),
) {
    val acl: AclConfig = config.aclConfig
    var tab by remember { mutableStateOf(AclTab.CHAINS) }
    // Int 状态用 mutableIntStateOf：避免每次重组把 Int 装箱成 Integer
    var selectedType by remember { mutableIntStateOf(AclChainType.INBOUND) }

    var ruleEdit by remember { mutableStateOf<RuleEdit?>(null) }
    var applying by remember { mutableStateOf(false) }
    var applyResult by remember { mutableStateOf<AclApplyResult?>(null) }
    val scope = rememberCoroutineScope()
    var ruleDelete by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var chainDelete by remember { mutableStateOf<Int?>(null) }

    fun updateAcl(next: AclConfig) = onConfigChange(config.copy(aclConfig = next))

    fun updateChain(index: Int, chain: AclChain) {
        val list = acl.chains.toMutableList()
        if (index in list.indices) list[index] = chain
        updateAcl(acl.copy(chains = list))
    }

    /** 某个类型下还没有链时自动建一条（chips 就是创建入口）。 */
    fun selectType(type: Int) {
        selectedType = type
        ruleEdit = null
        ruleDelete = null
        chainDelete = null
        if (acl.chains.none { it.chainType == type }) {
            updateAcl(
                acl.copy(
                    chains = acl.chains + AclChain(
                        name = defaultChainName(type, langZh),
                        chainType = type,
                    )
                )
            )
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {

        // ── 旧配置解析失败：原文保留，只给一个显式的丢弃入口 ──
        if (config.aclParseFailed) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(remember { glassShape(GlassRadius.sm) })
                    .background(colors.dangerBg)
                    .padding(10.dp)
            ) {
                Column {
                    Text(
                        text = T(
                            "检测到无法解析的旧 ACL 配置。它会被原样保留、继续生效，但没法在这里编辑。",
                            "An old ACL config could not be parsed. It is kept verbatim and still applies, but cannot be edited here.",
                            langZh
                        ),
                        color = colors.dangerText,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    HmTextButton(
                        text = T("丢弃旧配置并重新开始", "Discard old config and start over", langZh),
                        colors = colors,
                        onClick = {
                            onConfigChange(
                                config.copy(
                                    aclToml = "",
                                    aclConfig = AclConfig(),
                                    aclParseFailed = false,
                                )
                            )
                        },
                        danger = true
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        HmToggle(
            label = T("启用 ACL", "Enable ACL", langZh),
            checked = acl.enabled,
            onCheckedChange = { updateAcl(acl.copy(enabled = it)) },
            hint = T("关闭时不写入任何 ACL 配置", "When off, no ACL config is written", langZh),
            colors = colors
        )

        if (!acl.enabled) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = T(
                    "ACL 已停用 —— 不会写入配置。若实例正在运行，可用下方按钮清除核心中已生效的规则。",
                    "ACL disabled — nothing will be written. If the instance is running, use the button below to clear rules still active in the core.",
                    langZh
                ),
                color = colors.textTertiary,
                fontSize = 12.sp,
                lineHeight = 16.sp
            )
        } else {
        Spacer(Modifier.height(10.dp))

        AclTabRow(
            selected = tab,
            langZh = langZh,
            colors = colors,
            onSelect = { tab = it }
        )

        Spacer(Modifier.height(12.dp))

        when (tab) {
            AclTab.CHAINS -> {
                ChainTypeChips(
                    selected = selectedType,
                    langZh = langZh,
                    colors = colors,
                    onSelect = { selectType(it) }
                )
                Spacer(Modifier.height(12.dp))

                val indexes = acl.chains.indices.filter { acl.chains[it].chainType == selectedType }

                if (indexes.isEmpty()) {
                    // 正常走不到（selectType 会自动建），兜底给个提示
                    AclEmptyState(
                        chainType = selectedType,
                        langZh = langZh,
                        colors = colors
                    )
                } else {
                    indexes.forEachIndexed { order, chainIndex ->
                        val chain = acl.chains[chainIndex]
                        if (order > 0) Spacer(Modifier.height(18.dp))

                        if (indexes.size > 1) {
                            Text(
                                text = T(
                                    "同类链 ${order + 1}/${indexes.size}",
                                    "Chain ${order + 1} of ${indexes.size} of this type",
                                    langZh
                                ),
                                color = colors.textTertiary,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(bottom = 4.dp)
                            )
                        }

                        AclChainForm(
                            chain = chain,
                            langZh = langZh,
                            onChange = { updateChain(chainIndex, it) },
                            colors = colors
                        )

                        Spacer(Modifier.height(12.dp))

                        // ── 规则列表 ──
                        if (chain.rules.isEmpty() && ruleEdit?.chain != chainIndex) {
                            Text(
                                text = T(
                                    "还没有规则 —— 这条链会按「默认动作」处理全部流量。",
                                    "No rules yet — this chain applies the default action to all traffic.",
                                    langZh
                                ),
                                color = colors.textTertiary,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                modifier = Modifier.padding(bottom = 8.dp)
                            )
                        }

                        chain.rules.forEachIndexed { ruleIndex, rule ->
                            val editingThis = ruleEdit?.chain == chainIndex && ruleEdit?.rule == ruleIndex
                            val deletingThis = ruleDelete == (chainIndex to ruleIndex)

                            when {
                                editingThis -> {
                                    AclRuleInlineEditor(
                                        initial = rule,
                                        isNew = false,
                                        langZh = langZh,
                                        availableGroups = declaredGroupNames(acl),
                                        onCancel = { ruleEdit = null },
                                        onSave = { next ->
                                            val rules = chain.rules.toMutableList()
                                            if (ruleIndex in rules.indices) rules[ruleIndex] = next
                                            updateChain(chainIndex, chain.copy(rules = rules))
                                            ruleEdit = null
                                        },
                                        modifier = Modifier.padding(bottom = 6.dp),
                                        colors = colors
                                    )
                                }
                                deletingThis -> {
                                    InlineDeleteConfirm(
                                        question = T(
                                            "删除规则「${rule.name.ifBlank { T("未命名规则", "Unnamed", langZh) }}」？",
                                            "Delete this rule?",
                                            langZh
                                        ),
                                        langZh = langZh,
                                        colors = colors,
                                        onCancel = { ruleDelete = null },
                                        onConfirm = {
                                            val rules = chain.rules.toMutableList()
                                            if (ruleIndex in rules.indices) rules.removeAt(ruleIndex)
                                            updateChain(chainIndex, chain.copy(rules = rules))
                                            ruleDelete = null
                                        },
                                        modifier = Modifier.padding(bottom = 6.dp)
                                    )
                                }
                                else -> {
                                    AclRuleCard(
                                        rule = rule,
                                        langZh = langZh,
                                        colors = colors,
                                        onToggle = { on ->
                                            val rules = chain.rules.toMutableList()
                                            rules[ruleIndex] = rule.copy(enabled = on)
                                            updateChain(chainIndex, chain.copy(rules = rules))
                                        },
                                        onEdit = {
                                            ruleEdit = RuleEdit(chainIndex, ruleIndex)
                                            ruleDelete = null
                                        },
                                        onDelete = {
                                            ruleDelete = chainIndex to ruleIndex
                                            ruleEdit = null
                                        },
                                        modifier = Modifier.padding(bottom = 6.dp)
                                    )
                                }
                            }
                        }

                        // 新增规则（内联）
                        val addingHere = ruleEdit?.chain == chainIndex && ruleEdit?.rule == null
                        if (addingHere) {
                            AclRuleInlineEditor(
                                initial = AclRule(),
                                isNew = true,
                                langZh = langZh,
                                availableGroups = declaredGroupNames(acl),
                                onCancel = { ruleEdit = null },
                                onSave = { next ->
                                    updateChain(chainIndex, chain.copy(rules = chain.rules + next))
                                    ruleEdit = null
                                },
                                modifier = Modifier.padding(bottom = 6.dp),
                                colors = colors
                            )
                        } else {
                            HmTextButton(
                                text = T("+ 添加规则", "+ Add rule", langZh),
                                colors = colors,
                                onClick = {
                                    ruleEdit = RuleEdit(chainIndex, null)
                                    ruleDelete = null
                                    chainDelete = null
                                }
                            )
                        }

                        Spacer(Modifier.height(6.dp))

                        // 删除链（内联确认）
                        if (chainDelete == chainIndex) {
                            InlineDeleteConfirm(
                                question = T(
                                    "删除「${chain.name.ifBlank { T("未命名链", "Unnamed", langZh) }}」？其中的 ${chain.rules.size} 条规则会一起删除。",
                                    "Delete this chain? Its ${chain.rules.size} rule(s) will be removed.",
                                    langZh
                                ),
                                langZh = langZh,
                                colors = colors,
                                onCancel = { chainDelete = null },
                                onConfirm = {
                                    val list = acl.chains.toMutableList()
                                    if (chainIndex in list.indices) list.removeAt(chainIndex)
                                    updateAcl(acl.copy(chains = list))
                                    chainDelete = null
                                    ruleEdit = null
                                }
                            )
                        } else {
                            HmTextButton(
                                text = T("删除这条链", "Delete this chain", langZh),
                                colors = colors,
                                onClick = {
                                    chainDelete = chainIndex
                                    ruleEdit = null
                                    ruleDelete = null
                                },
                                danger = true
                            )
                        }
                    }

                    // 命中统计：ACL 配了不代表规则写对了
                    Spacer(Modifier.height(14.dp))
                    AclStatsBlock(langZh = langZh, colors = colors)
                }
            }

            AclTab.GROUPS -> {
                AclGroupManagement(
                    group = acl.group,
                    langZh = langZh,
                    colors = colors,
                    onChange = { updateAcl(acl.copy(group = it)) }
                )
            }
        }

        }   // end if (acl.enabled)

        // ── 应用到运行中的实例（热更新，不需要重启）──
        Spacer(Modifier.height(14.dp))

        val running = EasyTierManager.getInstance().isRunningInternal
        HmTextButton(
            text = when {
                applying -> T("正在应用…", "Applying…", langZh)
                !running -> T("实例未运行（配置已保存）", "Instance not running (config saved)", langZh)
                !acl.enabled -> T("清除核心中的 ACL", "Clear ACL from core", langZh)
                else -> T("应用到运行中的实例", "Apply to running instance", langZh)
            },
            colors = colors,
            onClick = {
                if (applying) return@HmTextButton
                applying = true
                applyResult = null
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching { AclRepository.apply(acl) }
                            .getOrElse { AclApplyResult.Failed(it.message ?: it.toString()) }
                    }
                    applyResult = result
                    applying = false
                }
            },
            enabled = !applying
        )

        // 结果就地反馈，不弹窗
        applyResult?.let { r ->
            val (text, color) = when (r) {
                is AclApplyResult.Applied -> (if (acl.enabled) {
                    T(
                        "已生效：规则已推送到核心，无需重启。",
                        "Applied: rules pushed to the core, no restart needed.",
                        langZh
                    )
                } else {
                    T(
                        "已清除：核心中不再有任何 ACL 规则。",
                        "Cleared: the core no longer has any ACL rules.",
                        langZh
                    )
                }) to colors.statusGood
                is AclApplyResult.NotRunning -> T(
                    "实例未运行，配置已保存到本地，下次启动生效。",
                    "Instance not running. Config saved locally and will apply on next start.",
                    langZh
                ) to colors.textTertiary
                is AclApplyResult.Failed -> T(
                    "应用失败：${r.message}",
                    "Apply failed: ${r.message}",
                    langZh
                ) to colors.dangerText
            }
            Text(
                text = text,
                color = color,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                modifier = Modifier.padding(top = 6.dp)
            )
        }
    }
}

/** 已声明的组名，供规则编辑时的组引用校验。 */
private fun declaredGroupNames(acl: AclConfig): List<String> =
    acl.group.declares.map { it.groupName }.filter { it.isNotBlank() }

/** 新建链的默认名字，按类型给个有意义的名字。 */
private fun defaultChainName(type: Int, langZh: Boolean): String = when (type) {
    AclChainType.INBOUND -> if (langZh) "入站保护" else "inbound"
    AclChainType.OUTBOUND -> if (langZh) "出站保护" else "outbound"
    else -> if (langZh) "转发保护" else "forward"
}

/** 内联删除确认条（规则/链共用）。 */
@Composable
private fun InlineDeleteConfirm(
    question: String,
    langZh: Boolean,
    colors: AppColors,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = remember { glassShape(GlassRadius.sm) }
    Column(
        modifier = modifier
            .fillMaxWidth()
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

/** 两个 Tab + 下划线指示器。 */
@Composable
private fun AclTabRow(
    selected: AclTab,
    langZh: Boolean,
    colors: AppColors,
    onSelect: (AclTab) -> Unit,
) {
    val glass = glassColors()
    Row(modifier = Modifier.fillMaxWidth()) {
        AclTabItem(
            text = T("规则链", "Rule chains", langZh),
            active = selected == AclTab.CHAINS,
            accent = glass.accent,
            textTertiary = colors.textTertiary,
            onClick = { onSelect(AclTab.CHAINS) }
        )
        AclTabItem(
            text = T("组管理", "Groups", langZh),
            active = selected == AclTab.GROUPS,
            accent = glass.accent,
            textTertiary = colors.textTertiary,
            onClick = { onSelect(AclTab.GROUPS) }
        )
    }
}

@Composable
private fun AclTabItem(
    text: String,
    active: Boolean,
    accent: androidx.compose.ui.graphics.Color,
    textTertiary: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .glassPress(pressScale = GlassMotion.ButtonScale, onClick = onClick)
            .padding(end = 18.dp)
    ) {
        Text(
            text = text,
            color = if (active) accent else textTertiary,
            fontSize = 13.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(bottom = 5.dp)
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(if (active) 1f else 0f)
                .height(2.dp)
                .clip(remember { glassShape(1.dp) })
                .background(if (active) accent else accent.copy(alpha = 0f))
        )
    }
}

/** 链类型 chips：唯一的类型入口 + 切换当前编辑的链。 */
@Composable
private fun ChainTypeChips(
    selected: Int,
    langZh: Boolean,
    colors: AppColors,
    onSelect: (Int) -> Unit,
) {
    val glass = glassColors()
    val enabled = LocalConfigEditable.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        AclChainType.selectable.forEach { type ->
            val active = type == selected
            val shape = remember { glassShape(GlassRadius.full) }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(shape)
                    .glassSurface(
                        radius = GlassRadius.full,
                        shape = shape,
                        intensity = if (active) 0.9f else 0.35f
                    )
                    .background(
                        if (active) glass.accent.copy(alpha = 0.16f)
                        else androidx.compose.ui.graphics.Color.Transparent
                    )
                    .glassPress(enabled = enabled, onClick = { onSelect(type) })
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = chainTypeIcon(type),
                        contentDescription = null,
                        tint = if (active) glass.accent else colors.textTertiary,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = chainTypeName(type, langZh),
                        color = if (active) glass.accent else colors.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
