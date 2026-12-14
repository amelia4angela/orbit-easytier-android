package com.easytier.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.easytier.AppLogger
import com.easytier.ui.logs.LogEntry

/**
 * 仪表盘 Tab（从 `MainScreen.kt` 拆出，EasyTier Next 阶段 A-2 架构地基）。
 *
 * 行为一字未改：
 *  - 运行时长 ticker 每秒刷新（`LaunchedEffect(isConnected, connectionStartTime)`）
 *  - 出口 IP 与隧道状态解耦（未启动也显示，切网/切前后台立即重查）
 *  - 隐藏 IP 状态从 prefs 读一次，拨动即落盘，卡片与面板共用
 *  - 点 IP 打开 OutboundIpSheet，与启动按钮事件互不影响
 *
 * 下一阶段（D）会在这里加：快捷诊断卡 + 最近事件卡。
 */
private val tabletCardShape = RoundedCornerShape(28.dp)

@Composable
internal fun StatusTab(
    connectionState: ConnectionButtonState,
    onToggleConnection: () -> Unit,
    myNodeItem: PeerInfoItem?,
    peerItems: List<PeerInfoItem>,
    langZh: Boolean,
    connectionStartTime: Long = 0L,
    networkName: String = ""
) {
    val scrollState = rememberScrollState()
    val isConnected = connectionState.status == ConnectionStatus.RUNNING ||
                      connectionState.status == ConnectionStatus.NO_TUN

    // Live uptime ticker for the status card
    var uptimeText by remember { mutableStateOf("") }
    LaunchedEffect(isConnected, connectionStartTime) {
        if (!isConnected || connectionStartTime <= 0L) { uptimeText = ""; return@LaunchedEffect }
        while (true) {
            val elapsed = System.currentTimeMillis() - connectionStartTime
            val secs = (elapsed / 1000) % 60
            val mins = (elapsed / 60000) % 60
            val hours = (elapsed / 3600000)
            uptimeText = if (hours > 0) "${hours}h ${mins}m ${secs}s" else "${mins}m ${secs}s"
            kotlinx.coroutines.delay(1000)
        }
    }

    // 设备出口 IP / 国家码 / 网络类型：与隧道状态解耦 —— 一进页面就查一次，断开也不清空
    // （这是「设备公网出口」，不是隧道内虚拟 IP，未启动代理时显示才是正确的）。
    // active 只决定刷新频率：运行中 60s，未运行时 180s；切网/切前后台会立即重查。
    val networkInfo = rememberProxyNetworkInfo(active = isConnected)

    // 诊断数据（阶段 D）：从 AppLogger 的真实日志解析，与日志页共用同一套 LogEntry 解析器。
    // 运行中 5s 刷一次，未运行 15s —— 比日志页(2s)慢，避免仪表盘常驻时无谓开销。
    var diagEntries by remember { mutableStateOf<List<LogEntry>>(emptyList()) }
    LaunchedEffect(isConnected) {
        while (true) {
            diagEntries = LogEntry.parse(AppLogger.getLogs())
            kotlinx.coroutines.delay(if (isConnected) 5000L else 15000L)
        }
    }

    // 隐藏 IP（只影响显示）：启动时从 prefs 读一次，拨动开关即落盘；面板与卡片共用这份状态。
    val context = LocalContext.current
    var hideIp by remember { mutableStateOf(IpMask.isHidden(context)) }
    var showIpSheet by remember { mutableStateOf(false) }

    // 节点卡折叠状态由这里持有：折叠是页面级状态，放在卡片内部的话，
    // 切 Tab 回来、或者重新连接时会丢。两栏布局也要用，所以提到分支外层。
    var peersExpanded by remember { mutableStateOf(false) }
    // 右栏独立滚动：状态放在分支外，旋转/切换布局后位置不丢
    val rightScrollState = rememberScrollState()

    Box(modifier = Modifier.fillMaxSize()) {
        if (isExpandedWidth()) {
            // ── 平板/大屏：左右两栏 ────────────────────────────────────────────
            // 单列在 1752dp 宽的屏幕上会留下一大片死区，且卡片内部元素被扯得很散。
            // 这里只改容器排布：左栏「启动卡 + 快捷诊断」，右栏「节点 + 最近事件」，
            // 卡片本身的实现、数据来源、点击行为全部不变。
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(scrollState)
                        .padding(bottom = liquidGlassNavBarBottomPadding()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ProxyLaunchCard(
                        state = connectionState,
                        networkInfo = networkInfo,
                        uptimeText = uptimeText,
                        orgName = networkName,
                        onStart = onToggleConnection,
                        onStop = onToggleConnection,
                        langZh = langZh,
                        hideIp = hideIp,
                        onIpClick = { showIpSheet = true },
                        // 宽卡片下液态超椭圆会把底部两端文字裁掉，大屏用固定圆角矩形
                        shapeOverride = tabletCardShape
                    )
                    QuickDiagnosticsCard(
                        connectionLabel = connectionState.subLabel,
                        myIp = myNodeItem?.ip.orEmpty(),
                        peerCount = peerItems.size,
                        entries = diagEntries,
                        langZh = langZh
                    )
                    Spacer(Modifier.height(80.dp))
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rightScrollState)
                        .padding(bottom = liquidGlassNavBarBottomPadding()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    PeerInfoSection(
                        myNode = myNodeItem,
                        peers = peerItems,
                        expanded = peersExpanded,
                        onToggle = { peersExpanded = !peersExpanded },
                        langZh = langZh
                    )
                    RecentEventsCard(entries = diagEntries, langZh = langZh)
                    Spacer(Modifier.height(80.dp))
                }
            }
        } else {
        // ── 冻结区 + 滚动区 ──────────────────────────────────────────────────
        // 启动卡做成「冻结窗格」：固定在顶部，下方内容独立滚动，滚多远它都不动。
        // 之前启动卡和其余卡片同一个 Column 一起滚，往下翻一点就看不到连接状态了。
        Column(modifier = Modifier.fillMaxSize()) {

            // ── Liquid Glass 启动卡片（状态 / 出口 IP / 网络类型 / 时长 / 组织名 + 蓝色圆形按钮）──
            // 启停仍走 onToggleConnection → MainActivity 的 startEasyTier / stopEasyTier 原链路。
            // 点 IP 区域（网络行）打开「出站 IP」详情面板，与启动按钮的事件互不影响。
            ProxyLaunchCard(
                state = connectionState,
                networkInfo = networkInfo,
                uptimeText = uptimeText,
                orgName = networkName,
                onStart = onToggleConnection,
                onStop = onToggleConnection,
                langZh = langZh,
                hideIp = hideIp,
                onIpClick = { showIpSheet = true }
            )

            // 冻结区与滚动区之间的间隔（原先靠父 Column 的 spacedBy 提供）
            Spacer(Modifier.height(12.dp))

            // ── 滚动区：启动卡以下的内容 ──
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(scrollState)
                    .padding(bottom = liquidGlassNavBarBottomPadding()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {

            // 快捷诊断卡（阶段 D）：连接状态 / 虚拟 IP / 在线节点 / 最近问题
            QuickDiagnosticsCard(
                connectionLabel = connectionState.subLabel,
                myIp = myNodeItem?.ip.orEmpty(),
                peerCount = peerItems.size,
                entries = diagEntries,
                langZh = langZh
            )

            PeerInfoSection(
                myNode = myNodeItem,
                peers = peerItems,
                expanded = peersExpanded,
                onToggle = { peersExpanded = !peersExpanded },
                langZh = langZh
            )

            // 最近事件卡（阶段 D）：只显示真实的 WARN/ERROR，没有事件则不渲染
            RecentEventsCard(entries = diagEntries, langZh = langZh)

            Spacer(Modifier.height(80.dp))
            }   // 滚动区 Column 结束
        }
        }   // end compact branch
        // ControlFAB removed — connect button now lives inside the status card
    }

    // 出站 IP 详情 Bottom Sheet（Dialog，渲染位置不影响显示）
    OutboundIpSheet(
        visible = showIpSheet,
        onDismiss = { showIpSheet = false },
        seed = networkInfo,
        langZh = langZh,
        hideIp = hideIp,
        onHideIpChange = { next ->
            hideIp = next
            IpMask.setHidden(context, next)
        }
    )
}
