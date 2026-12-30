package com.easytier.ui

import com.easytier.ui.glass.components.glassPress
import com.easytier.ui.glass.GlassMotion
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.ui.glass.orbitGlassCard
import com.easytier.ui.logs.LogEntry
import com.easytier.ui.logs.LogLevel
import com.easytier.ui.logs.isProblemCategory
import com.easytier.ui.logs.titleZh
import com.easytier.ui.logs.titleEn
import com.easytier.ui.theme.currentColors
import com.easytier.ui.glass.GlassTier
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import com.easytier.ui.glass.glassShape
import com.easytier.ui.glass.GlassRadius
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.material3.Icon

/**
 * 快捷诊断卡（EasyTier Next 阶段 D）。
 *
 * 四项全部来自**已有真实数据**，没有任何估算或伪造：
 *  - 连接状态：由上层传入的 [connectionLabel]（来自 ConnectionButtonState）
 *  - 虚拟 IP：[myIp]（来自 PeerInfoItem.ip，即核心上报的本机隧道地址）
 *  - 在线节点：`peerItems.size`（来自核心对等体列表）
 *  - 问题数：日志里真实出现的 `[CATEGORY]` 中命中 isProblem 口径的条数
 *
 * 用户已明确：本轮**不恢复上下行实时速率**，所以这里不显示带宽。
 */
@Composable
internal fun QuickDiagnosticsCard(
    connectionLabel: String,
    myIp: String,
    peerCount: Int,
    entries: List<LogEntry>,
    langZh: Boolean
) {
    val colors = currentColors()
    val problemCount = entries.count { it.diagCategory?.isProblemCategory() == true }
    val worstCategory = entries
        .mapNotNull { it.diagCategory }
        .filter { it.isProblemCategory() }
        .lastOrNull()

    // 与节点卡（PeerInfoSection）同为 SECONDARY —— 原来这里是 PRIMARY，
    // 和下方节点卡挨着放时一厚一薄，看着像两个不同层级的模块，其实都是仪表盘的辅助信息区。
    //
    // 默认折叠：与「最近事件」卡保持一致，点标题行展开。
    // 三张辅助卡（诊断/节点/事件）现在都是同一套折叠交互。
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth().orbitGlassCard(tier = GlassTier.SECONDARY).padding(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(glassShape(GlassRadius.sm))
                    .glassPress(pressScale = GlassMotion.RowScale) { expanded = !expanded }
                    .heightIn(min = 32.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    T("快捷诊断", "Quick Diagnostics", langZh),
                    color = colors.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(
                                if (problemCount == 0) colors.statusGood else colors.statusWarn
                            )
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (problemCount == 0) T("正常", "OK", langZh)
                        else T("$problemCount 项待查", "$problemCount issue(s)", langZh),
                        color = if (problemCount == 0) colors.statusGood else colors.statusWarn,
                        fontSize = 11.sp
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Outlined.ExpandMore,
                        contentDescription = if (expanded) {
                            T("收起", "Collapse", langZh)
                        } else {
                            T("展开", "Expand", langZh)
                        },
                        tint = colors.textTertiary,
                        modifier = Modifier.size(18.dp).expansionArrow(expanded)
                    )
                }
            }

            // 诊断明细：折叠时整段不渲染（只留标题行的高度）
            OrbitExpandableContent(expanded, spacing = 10.dp) {
            // 连接状态
            DiagRow(
                label = T("连接状态", "Connection", langZh),
                value = connectionLabel,
                valueColor = colors.textPrimary
            )
            // 虚拟 IP（没有就显示 —，不编造）
            DiagRow(
                label = T("虚拟 IP", "Virtual IP", langZh),
                value = myIp.ifBlank { "—" },
                valueColor = colors.textPrimary,
                mono = true
            )
            // 在线节点
            DiagRow(
                label = T("在线节点", "Peers online", langZh),
                value = peerCount.toString(),
                valueColor = colors.textPrimary
            )
            // 最近的问题分类（有才显示）
            if (worstCategory != null) {
                DiagRow(
                    label = T("最近问题", "Latest issue", langZh),
                    value = if (langZh) worstCategory.titleZh() else worstCategory.titleEn(),
                    valueColor = colors.statusWarn
                )
            }
            }
        }
    }
}

@Composable
private fun DiagRow(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color,
    mono: Boolean = false
) {
    val colors = currentColors()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = colors.textTertiary, fontSize = 12.sp)
        Text(
            value,
            color = valueColor,
            fontSize = 12.sp,
            fontFamily = if (mono) FontFamily.Monospace else null,
            fontWeight = FontWeight.Medium
        )
    }
}

/**
 * 最近事件卡（EasyTier Next 阶段 D）。
 *
 * 只取**真实发生过的 WARN / ERROR 日志**（最近 3 条），按时间从新到旧。
 * 没有事件就整卡不渲染 —— 不做「暂无事件」的空壳占位。
 *
 * 注意：这里显式判断 `== WARN || == ERROR`，不能用 `>=` 比较 enum ordinal，
 * 因为 [LogLevel.UNKNOWN] 排在枚举末尾，用 `>=` 会把无法解析的行也算成事件。
 */
@Composable
internal fun RecentEventsCard(entries: List<LogEntry>, langZh: Boolean) {
    val colors = currentColors()
    val recent = entries
        .filter { it.level == LogLevel.WARN || it.level == LogLevel.ERROR }
        .takeLast(3)
        .reversed()

    if (recent.isEmpty()) return

    // 默认折叠：与节点卡同档玻璃（SECONDARY），标题行可点开。
    // 原来用 PRIMARY 且常驻展开 —— 一张辅助信息卡占了主卡才该有的视觉重量，
    // 而且平时没告警时它只是空占高度。
    var expanded by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .orbitGlassCard(tier = GlassTier.SECONDARY)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(glassShape(GlassRadius.sm))
                    .glassPress(pressScale = GlassMotion.RowScale) { expanded = !expanded }
                    .heightIn(min = 32.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    T("最近事件", "Recent Events", langZh),
                    color = colors.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                // 条数徽标：折叠时也能看出有几条，不用展开才知道
                Text(
                    "${recent.size}",
                    color = colors.statusWarn,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.weight(1f))
                Icon(
                    imageVector = Icons.Outlined.ExpandMore,
                    contentDescription = if (expanded) {
                        T("收起", "Collapse", langZh)
                    } else {
                        T("展开", "Expand", langZh)
                    },
                    tint = colors.textTertiary,
                    modifier = Modifier.size(18.dp).expansionArrow(expanded)
                )
            }
            OrbitExpandableContent(expanded, spacing = 8.dp) {
                recent.forEach { e ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            e.time.ifBlank { "--:--:--" },
                            color = colors.textTertiary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            // 去掉 NetworkDiagnostics 的 [CATEGORY] 前缀，展示更干净；
                            // 前缀本身已在诊断卡里体现，不算丢失信息
                            e.message.replace(Regex("""^\[[A-Z_]+\]\s*"""), "")
                                .substringBefore('\n'),
                            color = if (e.level == LogLevel.ERROR) colors.statusBad else colors.statusWarn,
                            fontSize = 11.sp,
                            maxLines = 2
                        )
                    }
                }
            }
        }
    }
}
