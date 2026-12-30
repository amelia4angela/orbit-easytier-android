package com.easytier.ui

import com.easytier.ui.glass.components.glassPress
import com.easytier.ui.glass.GlassMotion
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.ui.glass.GlassRadius
import com.easytier.ui.glass.GlassSize
import com.easytier.ui.glass.orbitGlassCard
import com.easytier.ui.glass.glassColors
import com.easytier.ui.glass.glassShape
import com.easytier.ui.theme.*
import com.easytier.ui.glass.GlassTier
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore

data class PeerInfoItem(
    val isSelf: Boolean,
    val ip: String,
    val hostname: String,
    val version: String,
    val protocol: String,
    val latencyUs: Long,
    val lossRate: Double,
    val rxBytes: Long,
    val txBytes: Long,
    val rxSpeed: String,
    val txSpeed: String,
    val natType: String = "",
    val peerId: Int = 0,
    val isRelayed: Boolean = false
)

@Composable
fun PeerInfoSection(
    myNode: PeerInfoItem?,
    peers: List<PeerInfoItem>,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    langZh: Boolean = true
) {
    val colors = currentColors()
    val glass = glassColors()
    val allNodes = listOfNotNull(myNode) + peers
    val isConnected = myNode != null

    Box(
        modifier = modifier
            .fillMaxWidth()
            // 节点列表卡：乳白玻璃（与启动卡片同一套填充），卡片档 18dp 柔和阴影。
            // 行级文字仍是原来的层级（title 次级 / 数值三级），不改字号与颜色。
            .orbitGlassCard(
                tier = GlassTier.SECONDARY,
                intensity = if (glass.isDark) 1.15f else 1.0f,
                shadowElevation = 18.dp
            )
            .padding(4.dp)
    ) {
        Column {
            if (isConnected && allNodes.isNotEmpty()) {
                // 标题行即折叠开关：点标题区域展开/收起，与「最近事件」卡同一手法。
                // expanded/onToggle 之前只在签名里声明、函数体从没用过（死参数），
                // StatusTab 传的 expanded=true + onToggle={} 完全是摆设。
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(glassShape(GlassRadius.sm))
                        .glassPress(pressScale = GlassMotion.RowScale) { onToggle() }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .heightIn(min = 32.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = T("节点在线", "Online Nodes", langZh),
                        color = colors.textSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.5.sp
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // 计数常显：折叠时也能看到几个节点在线
                        Text(
                            text = "${allNodes.size} ${T("在线", "online", langZh)}",
                            color = colors.textTertiary,
                            fontSize = 11.sp
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = if (expanded) {
                                Icons.Outlined.ExpandLess
                            } else {
                                Icons.Outlined.ExpandMore
                            },
                            contentDescription = if (expanded) {
                                T("收起", "Collapse", langZh)
                            } else {
                                T("展开", "Expand", langZh)
                            },
                            tint = colors.textTertiary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                if (expanded) allNodes.forEachIndexed { index, item ->
                    key(item.ip) {
                        PeerRow(item = item, colors = colors, langZh = langZh)
                    }
                    if (index < allNodes.size - 1) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .height(GlassSize.hairline)
                                .background(glass.border)
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        // 原来用「◇」字符冒充图标：字体依赖、粗细不可控，和项目其他
                        // Material 线性图标风格不一致。换成真正的 Hub 图标，
                        // 空状态刻意压低不透明度，让它退到说明文字之后。
                        Icon(
                            imageVector = Icons.Outlined.Hub,
                            contentDescription = null,
                            tint = colors.textTertiary.copy(alpha = 0.55f),
                            modifier = Modifier.size(32.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = T("启动 VPN 后自动显示节点信息",
                                    "Peers appear after starting VPN", langZh),
                            color = colors.textTertiary,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PeerRow(item: PeerInfoItem, colors: AppColors, langZh: Boolean) {
    var detailOpen by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(glassShape(GlassRadius.sm))
            .glassPress(pressScale = GlassMotion.RowScale) { detailOpen = !detailOpen }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val dotColor = when {
                item.latencyUs > 0 && item.latencyUs < 100_000 -> colors.statusGood
                item.latencyUs in 100_000..499_999 -> colors.statusWarn
                item.latencyUs > 0 -> colors.statusBad
                // 未知延迟 = 中性灰，走主题三级文字色（不再硬编码 0xFF6B7280）
                else -> colors.textTertiary
            }
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )

            Spacer(Modifier.width(10.dp))

            Text(
                text = if (item.isSelf) T("我的节点", "My Node", langZh)
                else item.hostname.ifEmpty { "${T("节点", "Node", langZh)} #${item.peerId}" },
                color = colors.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (item.isSelf) {
                Spacer(Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.accent.copy(alpha = 0.2f))
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                ) {
                    Text(T("本机", "Self", langZh), color = colors.accentLight, fontSize = 10.sp)
                }
                Spacer(Modifier.width(4.dp))
            } else if (!item.isRelayed) {
                Spacer(Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.statusGood.copy(alpha = 0.2f))
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                ) {
                    Text("P2P", color = colors.statusGood, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.width(4.dp))
            }

            Text(
                text = item.ip,
                color = colors.textTertiary,
                fontSize = 12.sp,
                maxLines = 1
            )

            Spacer(Modifier.width(8.dp))

            val latencyColor = when {
                item.latencyUs > 0 && item.latencyUs < 100_000 -> colors.statusGood
                item.latencyUs in 100_000..499_999 -> colors.statusWarn
                item.latencyUs > 0 -> colors.statusBad
                else -> colors.textTertiary
            }
            val latencyText = if (item.isSelf && item.latencyUs <= 0)
                T("本机", "Self", langZh)
            else formatLatencyShort(item.latencyUs)
            Text(
                text = latencyText,
                color = latencyColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )

            Spacer(Modifier.width(4.dp))
            Text("›", color = colors.textTertiary, fontSize = 16.sp)
        }

        // 摘要行：上传/下载速率、丢包率、NAT 类型。
        // 这些原来只在点开后的详情面板里，用户不点就以为「没有这些信息」。
        val rxText = item.rxSpeed.ifEmpty { if (item.isRelayed) "—" else "0 B/s" }
        val txText = item.txSpeed.ifEmpty { if (item.isRelayed) "—" else "0 B/s" }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 25.dp, end = 12.dp)
                .padding(bottom = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "↓ $rxText",
                color = colors.textTertiary,
                fontSize = 11.sp,
                maxLines = 1
            )
            Text(
                text = "↑ $txText",
                color = colors.textTertiary,
                fontSize = 11.sp,
                maxLines = 1
            )
            val lossColor = when {
                item.lossRate <= 0.0 -> colors.textTertiary
                item.lossRate < 5.0 -> colors.statusWarn
                else -> colors.statusBad
            }
            Text(
                text = String.format("%.1f%%", item.lossRate),
                color = lossColor,
                fontSize = 11.sp,
                maxLines = 1
            )
            if (item.natType.isNotEmpty()) {
                Text(
                    text = item.natType,
                    color = colors.textTertiary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
            }
        }

        AnimatedVisibility(
            visible = detailOpen,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 0.dp)
                    .padding(bottom = 10.dp)
                    // 节点详情面板：展开区用内嵌 stableFill 玻璃块（低强度，压在乳白行卡之上）
                    .orbitGlassCard(tier = GlassTier.SUBTLE)
                    .padding(12.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PeerDetailGrid(item, colors, langZh)
                }
            }
        }
    }
}

@Composable
private fun PeerDetailGrid(item: PeerInfoItem, colors: AppColors, langZh: Boolean) {
    val rows = listOf(
        T("协议", "Protocol", langZh) to item.protocol,
        T("NAT", "NAT", langZh) to item.natType.ifEmpty { "—" },
        T("版本", "Version", langZh) to item.version.ifEmpty { "—" },
        T("丢包率", "Loss", langZh) to String.format("%.1f%%", item.lossRate),
        T("上行", "TX", langZh) to item.txSpeed.ifEmpty {
            if (item.isRelayed) "—" else "0 B/s"
        },
        T("下行", "RX", langZh) to item.rxSpeed.ifEmpty {
            if (item.isRelayed) "—" else "0 B/s"
        },
        // 累计流量：PeerInfoItem 一直带着 rxBytes/txBytes，之前只显示速率、从不显示累计值
        T("累计上行", "Total TX", langZh) to formatBytesShort(item.txBytes),
        T("累计下行", "Total RX", langZh) to formatBytesShort(item.rxBytes),
        T("延迟", "Latency", langZh) to formatLatencyShort(item.latencyUs),
    )
    rows.chunked(2).forEach { pair ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            pair.forEach { (key, value) ->
                Box(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(key, color = colors.textTertiary, fontSize = 12.sp)
                        Text(value, color = colors.textSecondary, fontSize = 12.sp)
                    }
                }
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

/** 累计字节数 → 可读文本（与速率格式区分：这里是不带 /s 的总量）。 */
private fun formatBytesShort(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var v = bytes.toDouble()
    var i = 0
    while (v >= 1024.0 && i < units.lastIndex) {
        v /= 1024.0
        i++
    }
    return if (i == 0) "${bytes} B" else String.format("%.1f %s", v, units[i])
}

private fun formatLatencyShort(us: Long): String = when {
    us >= 60_000_000 -> String.format("%.1fm", us / 60_000_000.0)
    us >= 1_000_000 -> String.format("%.1fs", us / 1_000_000.0)
    us >= 1_000 -> String.format("%.1fms", us / 1000.0)
    us > 0 -> "${us}μs"
    else -> "—"
}
