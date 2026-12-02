/*
 * ACL 管理主界面：Tab（规则链 / 组管理）+ 链类型 chips + 内容编排。
 *
 * 状态全部提升到这里，子组件都是无状态的 —— 项目其他地方（ConfigForm）也是这个
 * 模式，没有引入 ViewModel，保持一致。
 *
 * 关于「同类型多条链」：底层 chains 是数组，chain_type 可以重复，用户手写的 TOML
 * 完全可能有两 inbound 链。这里把同类型的链全部平铺出来，而不是只取第一条 ——
 * 只取第一条会静默改变 ACL 语义（另一条链的规则凭空消失）。
 */
package com.easytier.ui.acl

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
import androidx.compose.material.icons.rounded.Add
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.ui.AclAction
import com.easytier.ui.AclChain
import com.easytier.ui.AclChainType
import com.easytier.ui.AclConfig
import com.easytier.ui.AclStatsBlock
import com.easytier.ui.AclGroup
import com.easytier.ui.AclRule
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

private enum class AclTab { CHAINS, GROUPS }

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
    var selectedType by remember { mutableStateOf(AclChainType.INBOUND) }

    // 规则编辑弹窗：chainIndex + ruleIndex（null 表示新增）
    var ruleEditChain by remember { mutableStateOf<Int?>(null) }
    var ruleEditIndex by remember { mutableStateOf<Int?>(null) }
    // 规则删除确认
    var ruleDeleteChain by remember { mutableStateOf<Int?>(null) }
    var ruleDeleteIndex by remember { mutableStateOf<Int?>(null) }
    // 链删除确认
    var chainDelete by remember { mutableStateOf<Int?>(null) }

    fun updateAcl(next: AclConfig) {
        onConfigChange(config.copy(aclConfig = next))
    }

    fun updateChain(index: Int, chain: AclChain) {
        val list = acl.chains.toMutableList()
        if (index in list.indices) list[index] = chain
        updateAcl(acl.copy(chains = list))
    }

    Column(modifier = modifier.fillMaxWidth()) {

        // ── 旧配置解析失败：原样保留，只给用户一个显式的丢弃入口 ──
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
            hint = T(
                "关闭时不写入任何 ACL 配置",
                "When off, no ACL config is written",
                langZh
            ),
            colors = colors
        )

        if (!acl.enabled) return@Column

        Spacer(Modifier.height(10.dp))

        // ── Tab 行 ──
        AclTabRow(
            selected = tab,
            langZh = langZh,
            colors = colors,
            onSelect = { tab = it }
        )

        Spacer(Modifier.height(12.dp))

        when (tab) {
            AclTab.CHAINS -> {
                // 链类型 chips（常驻，空状态时同时充当创建入口）
                ChainTypeChips(
                    selected = selectedType,
                    langZh = langZh,
                    colors = colors,
                    onSelect = { selectedType = it }
                )
                Spacer(Modifier.height(12.dp))

                // 该类型下的所有链（正常情况只有一条）
                val indexes = acl.chains.indices.filter { acl.chains[it].chainType == selectedType }

                if (indexes.isEmpty()) {
                    AclEmptyState(
                        langZh = langZh,
                        colors = colors,
                        onPick = { type ->
                            selectedType = type
                            updateAcl(
                                acl.copy(
                                    chains = acl.chains + AclChain(
                                        name = defaultChainName(type, langZh),
                                        chainType = type,
                                    )
                                )
                            )
                        }
                    )
                } else {
                    indexes.forEachIndexed { order, chainIndex ->
                        val chain = acl.chains[chainIndex]
                        if (order > 0) Spacer(Modifier.height(16.dp))

                        // 同类型多链时加一行说明，避免用户以为界面出错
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
                            colors = colors,
                            onChange = { updateChain(chainIndex, it) },
                            onChangeChainType = { newType ->
                                updateChain(chainIndex, chain.copy(chainType = newType))
                                selectedType = newType
                            }
                        )

                        Spacer(Modifier.height(12.dp))

                        // 规则列表
                        if (chain.rules.isEmpty()) {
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
                        } else {
                            chain.rules.forEachIndexed { ruleIndex, rule ->
                                AclRuleCard(
                                    rule = rule,
                                    langZh = langZh,
                                    colors = colors,
                                    onToggle = { on ->
                                        updateChain(
                                            chainIndex,
                                            chain.copy(
                                                rules = chain.rules.toMutableList().also {
                                                    it[ruleIndex] = rule.copy(enabled = on)
                                                }
                                            )
                                        )
                                    },
                                    onEdit = {
                                        ruleEditChain = chainIndex
                                        ruleEditIndex = ruleIndex
                                    },
                                    onDelete = {
                                        ruleDeleteChain = chainIndex
                                        ruleDeleteIndex = ruleIndex
                                    },
                                    modifier = Modifier.padding(bottom = 6.dp)
                                )
                            }
                        }

                        HmTextButton(
                            text = T("+ 添加规则", "+ Add rule", langZh),
                            colors = colors,
                            onClick = {
                                ruleEditChain = chainIndex
                                ruleEditIndex = null
                            }
                        )

                        Spacer(Modifier.height(6.dp))
                        HmTextButton(
                            text = T("删除这条链", "Delete this chain", langZh),
                            colors = colors,
                            onClick = { chainDelete = chainIndex },
                            danger = true
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    HmTextButton(
                        text = T(
                            "+ 再加一条${chainTypeName(selectedType, langZh)}链",
                            "+ Add another ${chainTypeName(selectedType, langZh)} chain",
                            langZh
                        ),
                        colors = colors,
                        onClick = {
                            updateAcl(
                                acl.copy(
                                    chains = acl.chains + AclChain(
                                        name = defaultChainName(selectedType, langZh) +
                                            "-${acl.chains.count { it.chainType == selectedType } + 1}",
                                        chainType = selectedType,
                                    )
                                )
                            )
                        }
                    )

                    // 命中统计：ACL 配了不代表规则写对了，这里能看出哪条规则真的在生效。
                    // 只在进入组合时拉一次，和原配置页的行为一致。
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
    }

    // ══════════ 弹窗 ══════════

    val editChainIndex = ruleEditChain
    if (editChainIndex != null) {
        val chain = acl.chains.getOrNull(editChainIndex)
        if (chain == null) {
            ruleEditChain = null
            ruleEditIndex = null
        } else {
            val idx = ruleEditIndex
            val initial = idx?.let { chain.rules.getOrNull(it) } ?: AclRule()
            val availableGroups = acl.group.declares.map { it.groupName }.filter { it.isNotBlank() }
            AclRuleEditor(
                initial = initial,
                isNew = idx == null,
                langZh = langZh,
                availableGroups = availableGroups,
                onDismiss = {
                    ruleEditChain = null
                    ruleEditIndex = null
                },
                onSave = { next ->
                    val rules = chain.rules.toMutableList()
                    if (idx == null) rules.add(next) else if (idx in rules.indices) rules[idx] = next
                    updateChain(editChainIndex, chain.copy(rules = rules))
                    ruleEditChain = null
                    ruleEditIndex = null
                },
                colors = colors,
            )
        }
    }

    val delChain = ruleDeleteChain
    val delIndex = ruleDeleteIndex
    if (delChain != null && delIndex != null) {
        val chain = acl.chains.getOrNull(delChain)
        val rule = chain?.rules?.getOrNull(delIndex)
        if (chain == null || rule == null) {
            ruleDeleteChain = null
            ruleDeleteIndex = null
        } else {
            AclDialog(
                title = T("删除规则", "Delete rule", langZh),
                onDismiss = {
                    ruleDeleteChain = null
                    ruleDeleteIndex = null
                },
                onSave = {
                    val rules = chain.rules.toMutableList()
                    if (delIndex in rules.indices) rules.removeAt(delIndex)
                    updateChain(delChain, chain.copy(rules = rules))
                    ruleDeleteChain = null
                    ruleDeleteIndex = null
                },
                langZh = langZh,
                colors = colors,
            ) {
                Text(
                    text = T(
                        "确定删除规则「${rule.name.ifBlank { T("未命名规则", "Unnamed rule", langZh) }}」？",
                        "Delete rule \"${rule.name.ifBlank { T("unnamed", "unnamed", langZh) }}\"?",
                        langZh
                    ),
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
        }
    }

    chainDelete?.let { index ->
        val chain = acl.chains.getOrNull(index)
        if (chain == null) {
            chainDelete = null
        } else {
            AclDialog(
                title = T("删除规则链", "Delete chain", langZh),
                onDismiss = { chainDelete = null },
                onSave = {
                    val list = acl.chains.toMutableList()
                    if (index in list.indices) list.removeAt(index)
                    updateAcl(acl.copy(chains = list))
                    chainDelete = null
                },
                langZh = langZh,
                colors = colors,
            ) {
                Text(
                    text = T(
                        "确定删除「${chain.name.ifBlank { T("未命名链", "Unnamed", langZh) }}」？其中的 ${chain.rules.size} 条规则会一起删除。",
                        "Delete \"${chain.name.ifBlank { T("unnamed", "unnamed", langZh) }}\"? Its ${chain.rules.size} rule(s) will be removed.",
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

/** 新建链的默认名字，按类型给个有意义的名字而不是 "chain-1"。 */
private fun defaultChainName(type: Int, langZh: Boolean): String =
    when (type) {
        AclChainType.INBOUND -> if (langZh) "入站保护" else "inbound"
        AclChainType.OUTBOUND -> if (langZh) "出站保护" else "outbound"
        else -> if (langZh) "转发保护" else "forward"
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
            textPrimary = colors.textPrimary,
            textTertiary = colors.textTertiary,
            onClick = { onSelect(AclTab.CHAINS) }
        )
        AclTabItem(
            text = T("组管理", "Groups", langZh),
            active = selected == AclTab.GROUPS,
            accent = glass.accent,
            textPrimary = colors.textPrimary,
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
    textPrimary: androidx.compose.ui.graphics.Color,
    textTertiary: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .glassPress(pressScale = 1f, onClick = onClick)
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
                .background(if (active) accent else textPrimary.copy(alpha = 0f))
        )
    }
}

/** 链类型 chips：常驻横排，点击切换当前编辑的链类型。 */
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
