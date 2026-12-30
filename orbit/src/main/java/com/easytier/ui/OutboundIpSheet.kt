package com.easytier.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.State
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.ui.glass.GlassColors
import com.easytier.ui.glass.GlassRadius
import com.easytier.ui.glass.components.GlassBottomSheet
import com.easytier.ui.glass.components.glassPress
import com.easytier.ui.glass.GlassMotion
import com.easytier.ui.glass.orbitGlassCard
import com.easytier.ui.glass.glassColors
import com.easytier.ui.theme.AppColors
import com.easytier.ui.theme.LocalIsDarkTheme
import com.easytier.ui.theme.LocalThemeMode
import com.easytier.ui.theme.ThemeMode
import com.easytier.ui.theme.currentColors
import com.easytier.ui.glass.GlassTier
import androidx.compose.runtime.mutableIntStateOf

/**
 * 出站 IP 详情面板（90% 高的 Liquid Glass Bottom Sheet）。
 *
 * 四张卡片：基础信息、网络归属、地理位置、
 * 隐私设置（隐藏 IP）。数据全部来自 [fetchDetailedNetworkInfo]，**一条业务逻辑、两套样式**：
 * 玻璃模式用 `milkyGlass`（乳白玻璃），Universal 模式由同一条通道自动换成实色面板 + 细描边 + 轻阴影。
 *
 * 刷新失败不会清空：结果里没有 IP 就保留旧值，并给一行行内提示。
 *
 * 面板与代理连接状态无关：进来就拉一次，头部刷新按钮随时可用（不依赖隧道是否运行）。
 * 它展示的是**设备出口 IP**（浏览网页时的公网出口），不是 EasyTier 隧道内的虚拟 IP，
 * 所以未启动代理时看到真实 IP 是正确行为。
 *
 * @param seed 启动卡片已经拿到的轻量数据（先显示，避免打开瞬间一片空）
 * @param hideIp 隐藏 IP 开关的当前值（状态由调用方持有，写盘也由调用方负责）
 */
@Composable
fun OutboundIpSheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    seed: ProxyNetworkInfo,
    langZh: Boolean,
    hideIp: Boolean,
    onHideIpChange: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val colors = currentColors()
    val glass = glassColors()
    val isDark = LocalIsDarkTheme.current
    val universal = LocalThemeMode.current == ThemeMode.UNIVERSAL

    var info by remember { mutableStateOf(seed) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var successfulRefresh by remember { mutableIntStateOf(0) }
    var refreshTick by remember { mutableIntStateOf(0) }

    // 切换出口时清掉旧 IPv4 的归属信息。IPv6 独立更新。
    LaunchedEffect(seed) {
        info = mergeDetailed(info, seed)
    }

    // 打开面板即拉一次；点刷新（refreshTick++）再拉。协程被取消（关面板/连点）时旧请求直接作废，
    // 这是天然的「防重复」——按钮另外在 loading 期间禁用。
    LaunchedEffect(visible, refreshTick, seed.ip) {
        if (!visible) return@LaunchedEffect
        loading = true
        failed = false
        try {
            val fresh = fetchDetailedNetworkInfo(context, forceRefresh = true)
            info = mergeDetailed(info, fresh)
            failed = fresh.ip == null && fresh.ipv6 == null
            if (!failed) successfulRefresh++
        } finally {
            // 被取消（关面板 / 又点了一次刷新）也要把转圈关掉，避免下次打开停在 loading。
            loading = false
        }
    }

    val spin = if (loading && LocalOrbitMotion.current == OrbitMotionMode.Full) {
        val transition = rememberInfiniteTransition(label = "ipRefreshSpin")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(900, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "ipRefreshAngle"
        )
    } else {
        null
    }

    val shownIp = if (hideIp) IpMask.mask(info.ip) else info.ip
    val unknown = T("未知", "Unknown", langZh)

    GlassBottomSheet(
        visible = visible,
        onDismiss = onDismiss,
        cornerRadius = 32.dp,
        fillHeightFraction = 0.9f,
        dragToDismiss = true
    ) {
        // ── 头部：关闭 / 标题 / 刷新 ────────────────────────────────────────
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IpSheetRoundButton(
                icon = Icons.Rounded.Close,
                contentDescription = T("关闭", "Close", langZh),
                colors = colors,
                glass = glass,
                isDark = isDark,
                universal = universal,
                onClick = onDismiss
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = T("出站 IP", "Outbound IP", langZh),
                    color = colors.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                Text(
                    text = T("依赖第三方 API，仅供参考", "Third-party API · for reference only", langZh),
                    color = colors.textTertiary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(12.dp))
            IpSheetRoundButton(
                icon = Icons.Rounded.Refresh,
                contentDescription = T("刷新", "Refresh", langZh),
                colors = colors,
                glass = glass,
                isDark = isDark,
                universal = universal,
                enabled = !loading,
                rotation = spin,
                onClick = { if (!loading) refreshTick++ }
            )
        }

        if (failed) {
            Text(
                text = T("刷新失败，显示上次数据", "Refresh failed · showing last data", langZh),
                color = colors.statusBad,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 2.dp)
            )
        }

        // ── 三张卡片（内部独立滚动）────────────────────────────────────────
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            IpBasicInfoCard(
                ip = shownIp,
                ipv6 = if (hideIp) IpMask.mask(info.ipv6) else info.ipv6,
                revision = successfulRefresh,
                ipType = ipTypeLabel(info.ipType, langZh),
                unknown = unknown,
                langZh = langZh,
                colors = colors,
                glass = glass,
                isDark = isDark,
                universal = universal
            )

            IpPrivacySettingsCard(
                hideIp = hideIp,
                onHideIpChange = onHideIpChange,
                langZh = langZh,
                colors = colors,
                isDark = isDark
            )

            IpNetworkInfoCard(info, hideIp, unknown, langZh, colors, glass, isDark, universal)

            Spacer(Modifier.height(4.dp))
        }
    }
}

// ═══════════════════════════════════════════════════
//  Cards
// ═══════════════════════════════════════════════════

/** 卡片一：IP / 类型。IP 用绿色强调。（等级与命中标记已按需求移除） */
@Composable
private fun IpBasicInfoCard(
    ip: String?,
    ipv6: String?,
    revision: Int,
    ipType: String?,
    unknown: String,
    langZh: Boolean,
    colors: AppColors,
    glass: GlassColors,
    isDark: Boolean,
    universal: Boolean
) {
    IpSheetCard(isDark = isDark) {
        listOf(T("IPv4", "IPv4", langZh) to ip, T("IPv6", "IPv6", langZh) to ipv6).forEach { (label, address) ->
            IpSheetRow(label, colors, glass, universal) {
                Text(
                    modifier = Modifier.resultFade(revision.takeIf { it > 0 }),
                    text = address ?: "--",
                    color = if (address != null) colors.statusGood else colors.textTertiary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.End
                )
            }
        }
        // 「类型」现在是本卡最后一行 → 不再画分隔线
        IpSheetRow(
            label = T("IPv4 类型", "IPv4 type", langZh),
            colors = colors,
            glass = glass,
            universal = universal,
            showDivider = false
        ) {
            Text(
                text = ipType ?: unknown,
                color = if (ipType != null) colors.textSecondary else colors.textTertiary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** 归属信息来自 IPv4 明细链，IPv6 只探测地址。 */
@Composable
private fun IpNetworkInfoCard(
    info: ProxyNetworkInfo,
    hideIp: Boolean,
    unknown: String,
    langZh: Boolean,
    colors: AppColors,
    glass: GlassColors,
    isDark: Boolean,
    universal: Boolean
) {
    fun flag(value: Boolean?): String? = when (value) {
        true -> T("是", "Yes", langZh)
        false -> T("否", "No", langZh)
        null -> null
    }

    val network = listOf(
        T("IPv4 来源", "IPv4 source", langZh) to info.apiSource,
        T("运营商", "ISP", langZh) to info.isp,
        T("组织", "Organization", langZh) to info.organization,
        T("自治系统号", "ASN", langZh) to info.asn,
        T("自治系统名称", "AS name", langZh) to info.asName,
        T("反向解析", "Reverse DNS", langZh) to info.reverse?.let {
            if (hideIp) T("已隐藏", "Hidden", langZh) else it
        },
        T("移动网络", "Mobile", langZh) to flag(info.mobile),
        T("代理", "Proxy", langZh) to flag(info.proxy),
        T("托管服务", "Hosting", langZh) to flag(info.hosting)
    )
    val location = listOf(
        T("IPv4 所在洲", "IPv4 continent", langZh) to info.continent,
        T("洲代码", "Continent code", langZh) to info.continentCode,
        T("国家或地区", "Country or region", langZh) to info.country,
        T("国家或地区代码", "Country code", langZh) to info.countryCode,
        T("省或州", "Region", langZh) to info.regionName,
        T("地区代码", "Region code", langZh) to info.regionCode,
        T("城市", "City", langZh) to info.city,
        T("区县", "District", langZh) to info.district,
        T("邮编", "Postal code", langZh) to info.postal,
        T("纬度", "Latitude", langZh) to info.latitude,
        T("经度", "Longitude", langZh) to info.longitude,
        T("时区", "Time zone", langZh) to info.timezone,
        T("UTC 偏移", "UTC offset", langZh) to info.utcOffset,
        T("货币", "Currency", langZh) to info.currency
    )
    for (rows in listOf(network, location)) {
        IpSheetCard(isDark = isDark) {
            rows.forEachIndexed { index, (label, value) ->
                IpSheetRow(label, colors, glass, universal, showDivider = index != rows.lastIndex) {
                    Text(
                        text = value ?: unknown,
                        color = if (value == null) colors.textTertiary else colors.textSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.End
                    )
                }
            }
        }
    }
}

/** 隐藏 IP（只影响显示；开关走项目标准 [HmSwitch]）。 */
@Composable
private fun IpPrivacySettingsCard(
    hideIp: Boolean,
    onHideIpChange: (Boolean) -> Unit,
    langZh: Boolean,
    colors: AppColors,
    isDark: Boolean
) {
    IpSheetCard(isDark = isDark) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = T("隐藏 IP", "Hide IP", langZh),
                    color = colors.textSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = T(
                        "在启动卡片和面板中遮盖 IPv4、IPv6，并隐藏反向解析结果。",
                        "Mask IPv4 and IPv6 on the card and this sheet, and hide reverse DNS.",
                        langZh
                    ),
                    color = colors.textTertiary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
            HmSwitch(
                checked = hideIp,
                onCheckedChange = onHideIpChange,
                colors = colors
            )
        }
    }
}

// ═══════════════════════════════════════════════════
//  Building blocks
// ═══════════════════════════════════════════════════

/**
 * 卡片容器：玻璃模式 = 乳白玻璃（`milkyGlass`），Universal = 实色面板 + 0.8dp 描边 + 轻阴影。
 * 两套样式由同一条 `milkyGlass` 通道分叉，这里不做任何主题判断。
 */
@Composable
private fun IpSheetCard(
    isDark: Boolean,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .orbitGlassCard(
                tier = GlassTier.SECONDARY,
                intensity = if (isDark) 1.15f else 1.0f,
                shadowElevation = 18.dp
            )
            .padding(horizontal = 14.dp, vertical = 2.dp),
        content = content
    )
}

/** 左标签 / 右值的一行，行间 0.5dp 细分割线。 */
@Composable
private fun IpSheetRow(
    label: String,
    colors: AppColors,
    glass: GlassColors,
    universal: Boolean,
    showDivider: Boolean = true,
    value: @Composable () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                color = colors.textTertiary,
                fontSize = 12.sp,
                maxLines = 1
            )
            Spacer(Modifier.width(12.dp))
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterEnd
            ) {
                value()
            }
        }
        if (showDivider) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(if (universal) glass.universalBorder else glass.border)
            )
        }
    }
}


/** 头部圆形按钮（关闭 / 刷新）。加载中禁用点击，图标随 [rotation] 旋转。 */
@Composable
private fun IpSheetRoundButton(
    icon: ImageVector,
    contentDescription: String,
    colors: AppColors,
    glass: GlassColors,
    isDark: Boolean,
    universal: Boolean,
    enabled: Boolean = true,
    rotation: State<Float>? = null,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .glassPress(enabled, GlassMotion.IconScale, onClick)
            .clip(CircleShape)
            .background(
                when {
                    universal -> glass.universalFill
                    isDark -> Color.White.copy(alpha = 0.10f)
                    else -> Color.White.copy(alpha = 0.66f)
                }
            )
            .border(
                width = if (universal) 0.8.dp else 0.5.dp,
                color = if (universal) glass.universalBorder else glass.border,
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) colors.textSecondary else colors.textTertiary.copy(alpha = 0.5f),
            modifier = Modifier
                .size(18.dp)
                .graphicsLayer { rotationZ = rotation?.value ?: 0f }
        )
    }
}

/**
 * 合并刷新结果：失败（没有 IP）保留旧值；IP 变了就整份换成新的（旧的组织/ASN 属于旧 IP，
 * 不能贴到新 IP 上）；同一 IP 的轻量更新沿用明细，完整响应按实际返回值展示。
 */
private fun mergeDetailed(old: ProxyNetworkInfo, fresh: ProxyNetworkInfo): ProxyNetworkInfo {
    val ipv6 = fresh.ipv6 ?: old.ipv6
    if (fresh.ip == null) return old.copy(ipv6 = ipv6, networkType = fresh.networkType)
    if (old.ip != fresh.ip) return fresh.copy(ipv6 = ipv6)
    if (fresh.apiSource == null) {
        return old.copy(
            ipv6 = ipv6,
            networkType = fresh.networkType,
            countryCode = fresh.countryCode ?: old.countryCode
        )
    }
    return fresh.copy(ipv6 = ipv6, countryCode = fresh.countryCode ?: old.countryCode)
}
