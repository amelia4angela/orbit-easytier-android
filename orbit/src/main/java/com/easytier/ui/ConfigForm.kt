package com.easytier.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import com.easytier.TomlFileExport
import com.easytier.WireGuardKey
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.easytier.jni.EasyTierManager
import com.easytier.jni.PortalInfo
import com.easytier.jni.AclStats
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color as ComposeColor
import com.easytier.TomlUtils
import com.easytier.ui.glass.GlassRadius
import com.easytier.ui.glass.GlassShapes
import com.easytier.ui.glass.GlassSize
import com.easytier.ui.glass.components.glassPress
import com.easytier.ui.glass.orbitGlassCard
import com.easytier.ui.glass.effects.glassSurface
import com.easytier.ui.glass.glassColors
import com.easytier.ui.glass.glassShape
import com.easytier.ui.theme.*
import com.easytier.ui.glass.GlassTier
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.mutableIntStateOf

/**
 * 配置表单是否可编辑（运行中 / 启动中为 false）。
 *
 * 在表单根节点用 `CompositionLocalProvider(LocalConfigEditable provides …)` 给一次值，
 * 下面的 [HmTextField] / [HmToggle] / [HmSwitch] / [HmDropdownField] 都把它作为
 * `enabled` 的默认值 —— 40 多个字段不用逐个传参，也不会漏。
 */
val LocalConfigEditable = compositionLocalOf { true }

@Composable
fun ConfigForm(
    config: ConfigState,
    langZh: Boolean,
    onConfigChange: (ConfigState) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = currentColors()
    val glass = glassColors()
    // 由 ConfigTab 在表单根节点下发（运行中 = false）。表单里所有输入组件都读这个值，
    // 不需要在每个调用点重复传 enabled。
    val editable = LocalConfigEditable.current
    var secretVisible by remember { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // ── Basic Config ──
        FormCard(
            title = T("基本配置", "Basic Config", langZh),
            colors = colors,
            defaultExpanded = true
        ) {

                HmTextField(
                    value = config.networkName,
                    onValueChange = { onConfigChange(config.copy(networkName = it)) },
                    label = T("网络名称", "Network Name", langZh),
                    placeholder = T("例如 my-vpn", "e.g. my-vpn", langZh),
                    colors = colors
                )

                // Secret with eye toggle
                Text(
                    text = T("密钥", "Secret", langZh),
                    color = colors.textTertiary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(start = 2.dp, bottom = 3.dp)
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HmTextField(
                        value = config.secret,
                        onValueChange = { onConfigChange(config.copy(secret = it)) },
                        label = "",
                        placeholder = T("输入网络密钥", "Enter network secret", langZh),
                        password = !secretVisible,
                        // 必须 weight(1f) 而不是 fillMaxWidth()：后者会吃满整行，
                        // 把后面的眼睛按钮挤出屏幕外（这就是「显示密码按钮不见了」的原因）。
                        modifier = Modifier.weight(1f),
                        colors = colors
                    )
                    Spacer(Modifier.width(6.dp))
                    val eyeShape = remember { glassShape(GlassRadius.sm) }
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            // 输入区右侧的内嵌玻璃按钮（与透明底输入框同一套描边/圆角）
                            .glassPress(enabled = editable) { secretVisible = !secretVisible }
                            .clip(eyeShape)
                            .glassSurface(radius = GlassRadius.sm, shape = eyeShape, intensity = 0.8f),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (secretVisible) {
                                Icons.Outlined.VisibilityOff
                            } else {
                                Icons.Outlined.Visibility
                            },
                            contentDescription = if (secretVisible) {
                                T("隐藏密码", "Hide password", langZh)
                            } else {
                                T("显示密码", "Show password", langZh)
                            },
                            tint = colors.textSecondary,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }

                // Server nodes (rounded sub-card: list + add)
                var nodeDialogVisible by remember { mutableStateOf(false) }
                var editingIndex by remember { mutableIntStateOf(-1) }

                // Keep legacy server/port/extraServers in sync so existing paths
                // (start validation, peer label, TOML export) keep working.
                fun applyNodes(list: List<PeerNode>) {
                    val first = list.firstOrNull()
                    onConfigChange(
                        config.copy(
                            nodes = list,
                            server = first?.address ?: "",
                            port = first?.port ?: "",
                            extraServers = list.drop(1).map { "${it.protocol}://${it.address}:${it.port}" }
                        )
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        // 内嵌块档：乳白玻璃 + 12dp 阴影（比外层配置卡低一档）
                        .orbitGlassCard(
                            tier = GlassTier.SUBTLE,
                            intensity = if (glass.isDark) 1.1f else 1.0f,
                            shadowElevation = 12.dp
                        )
                        .padding(12.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        SectionLabel(T("服务器节点", "Server Nodes", langZh), colors)

                        if (config.nodes.isEmpty()) {
                            Text(
                                text = T("暂无节点，点击下方添加", "No nodes yet", langZh),
                                color = colors.textTertiary,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(vertical = 6.dp)
                            )
                        } else {
                            config.nodes.forEachIndexed { index, node ->
                                // Press feedback, linear on purpose (no scale, no bouncy spring).
                                //
                                // 圆角 bug 的根因：之前按压态用
                                // `Modifier.shadow(elevation = lift, shape, clip = false)`
                                // 抬升阴影，clip = false 的 shadow 层不会裁到圆角轮廓上，
                                // 阴影/内容在动画期间以矩形边界绘制，四个角就出现直角。
                                // 现在把「阴影 + 背景」放进同一个 graphicsLayer，
                                // clip = true + 同一个 10dp shape —— 常态与按压态共用
                                // 同一条圆角轮廓，四角全程保持圆润。
                                val interaction = remember(index) { MutableInteractionSource() }
                                val pressed by interaction.collectIsPressedAsState()
                                val lift by animateFloatAsState(
                                    targetValue = if (pressed) 1f else 0f,
                                    animationSpec = tween(durationMillis = 110, easing = LinearEasing),
                                    label = "nodeRowLift"
                                )
                                val rowBg by animateColorAsState(
                                    // 按压高亮走淡蓝 accentSoft（与底栏/下拉选中同一语言），
                                    // 常态是一层极薄的玻璃白（fillBottom），不再用 surface/inputBg 手写色。
                                    targetValue = if (pressed) glass.accentSoft else glass.fillBottom,
                                    animationSpec = tween(durationMillis = 110, easing = LinearEasing),
                                    label = "nodeRowBg"
                                )
                                val rowShape = glassShape(GlassRadius.sm)
                                val density = LocalDensity.current
                                val shadowTint = ComposeColor.Black.copy(alpha = 0.10f)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .graphicsLayer {
                                            shape = rowShape
                                            clip = true
                                            shadowElevation = with(density) { (lift * 2f).dp.toPx() }
                                            ambientShadowColor = shadowTint
                                            spotShadowColor = shadowTint
                                        }
                                        .background(rowBg)
                                        .clickable(
                                            enabled = editable,
                                            interactionSource = interaction,
                                            indication = null
                                        ) {
                                            editingIndex = index
                                            nodeDialogVisible = true
                                        }
                                        .padding(start = 4.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${node.protocol}://${node.address}:${node.port}",
                                        color = colors.textSecondary,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        modifier = Modifier.weight(1f)
                                    )
                                    NodeActionButton(
                                        icon = Icons.Outlined.Edit,
                                        tint = colors.textTertiary,
                                        enabled = editable,
                                        contentDescription = T("编辑节点", "Edit node", langZh)
                                    ) {
                                        editingIndex = index
                                        nodeDialogVisible = true
                                    }
                                    NodeActionButton(
                                        icon = Icons.Outlined.Delete,
                                        tint = colors.dangerText,
                                        enabled = editable,
                                        contentDescription = T("删除节点", "Delete node", langZh)
                                    ) {
                                        applyNodes(config.nodes.filterIndexed { i, _ -> i != index })
                                    }
                                }
                            }
                        }

                        val addShape = remember { glassShape(GlassRadius.sm) }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                // 「添加节点」= 玻璃行按钮（描边 + 高光，按压 spring）
                                .glassPress(enabled = editable) {
                                    editingIndex = -1
                                    nodeDialogVisible = true
                                }
                                .clip(addShape)
                                .glassSurface(radius = GlassRadius.sm, shape = addShape, intensity = 0.6f)
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "+ " + T("添加初始节点", "Add Initial Node", langZh),
                                color = if (editable) colors.accent else colors.textTertiary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                // Edit/create dialog (composed always so its exit animation can play)
                NodeEditDialog(
                    visible = nodeDialogVisible,
                    initial = config.nodes.getOrNull(editingIndex),
                    langZh = langZh,
                    onSave = { node ->
                        val list = config.nodes.toMutableList()
                        if (editingIndex in list.indices) list[editingIndex] = node else list.add(node)
                        applyNodes(list)
                        nodeDialogVisible = false
                    },
                    onDelete = if (editingIndex in config.nodes.indices) {
                        {
                            applyNodes(config.nodes.filterIndexed { i, _ -> i != editingIndex })
                            nodeDialogVisible = false
                        }
                    } else null,
                    onDismiss = { nodeDialogVisible = false }
                )

                // ── DHCP 自动 IP + 本地 IP（成组相邻）──
                // DHCP 开启 = 由核心自动分配地址 → 本地 IP 输入框置灰只读（值保留不清空）；
                // 关闭后可手动编辑。
                HmToggle(
                    checked = config.dhcp,
                    onCheckedChange = { onConfigChange(config.copy(dhcp = it)) },
                    label = T("DHCP 自动 IP", "DHCP Auto IP", langZh),
                    modifier = Modifier.fillMaxWidth(),
                    colors = colors,
                    hint = T(
                        "由 EasyTier 核心自动分配本地 IP",
                        "Let the EasyTier core assign the local IP",
                        langZh
                    )
                )
                // 本地 IP 拆成「IP + 前缀」两栏。
                // 原来一个框让人写 `10.0.0.2/24`，前缀既容易漏（核心要求必须带）
                // 又和其它配置项风格不一致。剥出来单独一栏，默认 24。
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HmTextField(
                        value = config.ipAddress,
                        onValueChange = { onConfigChange(config.copy(ipAddress = it)) },
                        label = T("本地 IP", "Local IP", langZh),
                        placeholder = "10.0.0.2",
                        modifier = Modifier.weight(1f),
                        colors = colors,
                        enabled = !config.dhcp && editable,
                        hint = null
                    )
                    Text(
                        text = "/",
                        color = colors.textTertiary,
                        fontSize = 15.sp,
                        // 和输入框本体垂直居中对齐：框上方还有 11sp 的 label 占位，
                        // 直接 CenterVertically 会偏上，所以往下压 9dp
                        modifier = Modifier.padding(top = 10.dp)
                    )
                    HmTextField(
                        value = config.ipPrefix.ifBlank { "24" },
                        onValueChange = { v ->
                            // 只留数字，最多两位（1-32 不可能超过 2 位）
                            onConfigChange(
                                config.copy(ipPrefix = v.filter { it.isDigit() }.take(2))
                            )
                        },
                        // label 传一个空格而不是空串：HmTextField 内部是
                        // `if (label.isNotEmpty()) Text(label)`，空串会让 label 区整个消失，
                        // 这个框就比旁边那个矮 11sp+3dp。空格能占住高度、又看不见。
                        label = " ",
                        placeholder = "24",
                        modifier = Modifier.width(64.dp),
                        keyboardType = KeyboardType.Number,
                        colors = colors,
                        enabled = !config.dhcp && editable,
                        hint = null
                    )
                }
                if (config.dhcp) {
                    Text(
                        text = T(
                            "DHCP 已开启，本地 IP 自动获取；关闭 DHCP 后可编辑",
                            "DHCP is on, local IP is assigned automatically",
                            langZh
                        ),
                        color = colors.textTertiary,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                }

                // Device identity
                HmTextField(
                    value = config.hostname,
                    onValueChange = { onConfigChange(config.copy(hostname = it)) },
                    label = T("设备名称", "Device Name", langZh),
                    placeholder = T("例如 设备名（其他节点看到的名字）", "e.g. my-device (shown to other nodes)", langZh),
                    colors = colors
                )
                HmTextField(
                    value = config.instanceName,
                    onValueChange = { onConfigChange(config.copy(instanceName = it)) },
                    label = T("实例标识", "Instance ID", langZh),
                    placeholder = T("例如 设备名（内部标识，留空自动）", "e.g. my-device (internal ID, auto if empty)", langZh),
                    colors = colors
                )
        }

        // ── DNS Config (own card, right after Basic Config) ──
        val dnsShape = remember { glassShape(GlassRadius.lg) }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                // DNS 卡：乳白玻璃 + accent 描边（强调这是一块可以整体开关的功能卡）
                .orbitGlassCard(
                    tier = GlassTier.SECONDARY,
                    shape = dnsShape,
                    intensity = if (glass.isDark) 1.15f else 1.0f,
                    shadowElevation = 18.dp
                )
                .border(1.dp, glass.accent.copy(alpha = 0.45f), dnsShape)
                .padding(16.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Outlined.Shield,
                        contentDescription = null,
                        tint = colors.accentLight,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        T("DNS 配置", "DNS Config", langZh),
                        color = colors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.weight(1f))
                    HmSwitch(
                        checked = config.dnsEnabled,
                        onCheckedChange = { onConfigChange(config.copy(dnsEnabled = it)) },
                        colors = colors
                    )
                }
                if (config.dnsEnabled) {
                    HmTextField(
                        value = config.dnsServer,
                        onValueChange = { onConfigChange(config.copy(dnsServer = it)) },
                        label = T("DNS 服务器", "DNS Server", langZh),
                        placeholder = "10.144.144.1",
                        colors = colors
                    )
                    Text(
                        T(
                            "请确认对应服务器已部署 DNS 服务",
                            "Make sure a DNS service is deployed on that server",
                            langZh
                        ),
                        color = colors.textTertiary,
                        fontSize = 12.sp
                    )
                }
            }
        }

        // ── Advanced Options ──
        // ── 常用设置 ────────────────────────────────────────────────────────
        // 从高级卡里提出来的高频开关。理由有两条：
        //   1. 这些是装完就要调的，埋在「高级选项」里要展开再滚很久才找得到；
        //   2. 高级卡内容过长时，靠下的控件会出现「看得见但点不上」——
        //      WireGuard 门户独立成卡后立刻能点，已经验证了这个判断。
        FormCard(
            title = T("常用选项", "Common Options", langZh),
            colors = colors,
            defaultExpanded = false
        ) {
            // 把连接套接字绑到物理网卡，避免组网路由冲突
            HmToggle(
                checked = config.bindDevice,
                onCheckedChange = { onConfigChange(config.copy(bindDevice = it)) },
                label = T("绑定物理网卡", "Bind Physical NIC", langZh),
                modifier = Modifier.fillMaxWidth(),
                colors = colors,
                hint = T(
                    "把连接套接字绑到物理网卡，避免组网路由冲突",
                    "Bind sockets to physical NICs to avoid route conflicts",
                    langZh
                )
            )
            // 核心自动探测本机公网 IPv6 当直连地址（顶层 key ipv6_public_addr_auto）
            HmToggle(
                checked = config.ipv6PublicAddrAuto,
                onCheckedChange = { onConfigChange(config.copy(ipv6PublicAddrAuto = it)) },
                label = T("自动获取公网 IPv6", "Auto Public IPv6", langZh),
                modifier = Modifier.fillMaxWidth(),
                colors = colors,
                hint = T(
                    "核心自动探测公网 IPv6 作为直连地址，不用手填",
                    "Detect the public IPv6 automatically for direct connections",
                    langZh
                )
            )
            // 立即并发打洞优先直连；连不上时可关掉换回保守策略
            HmToggle(
                checked = config.aggressiveP2p,
                onCheckedChange = { onConfigChange(config.copy(aggressiveP2p = it)) },
                label = T("激进 P2P", "Aggressive P2P", langZh),
                modifier = Modifier.fillMaxWidth(),
                colors = colors,
                hint = T(
                    "立即并发打洞优先直连，连不上可关",
                    "Punch immediately for direct links",
                    langZh
                )
            )
            HmToggle(
                checked = config.latencyFirst,
                onCheckedChange = { onConfigChange(config.copy(latencyFirst = it)) },
                label = T("延迟优先", "Latency First", langZh),
                modifier = Modifier.fillMaxWidth(),
                colors = colors,
                hint = T("优先选低延迟链路", "Prefer low-latency paths", langZh)
            )
            HmToggle(
                checked = config.multiThread,
                onCheckedChange = { onConfigChange(config.copy(multiThread = it)) },
                label = T("多线程", "Multi-Thread", langZh),
                modifier = Modifier.fillMaxWidth(),
                colors = colors,
                hint = T("多线程收发，提升吞吐", "Multi-threaded I/O, more throughput", langZh)
            )
            HmToggle(
                checked = config.privateMode,
                onCheckedChange = { onConfigChange(config.copy(privateMode = it)) },
                label = T("私密模式", "Private Mode", langZh),
                modifier = Modifier.fillMaxWidth(),
                colors = colors,
                hint = T("不在公网暴露节点信息", "Hide node info from public", langZh)
            )
            // 官方 [flags] accept_dns（api 名 enable_magic_dns）——
            // 开启后每个节点有 <hostname>.<network_name> 的域名，可直接当 DNS 用
            HmToggle(
                checked = config.acceptDns,
                onCheckedChange = { onConfigChange(config.copy(acceptDns = it)) },
                label = T("魔法 DNS", "Magic DNS", langZh),
                modifier = Modifier.fillMaxWidth(),
                colors = colors,
                hint = T(
                    "节点名直接当域名用（如 iqoo.nas-net）",
                    "Resolve peer names as domains (e.g. iqoo.nas-net)",
                    langZh
                )
            )
            // 官方 [flags] disable_relay_data —— 不再替其他节点中转数据包
            HmToggle(
                checked = config.disableRelayData,
                onCheckedChange = { onConfigChange(config.copy(disableRelayData = it)) },
                label = T("不转发数据", "Don't Relay Data", langZh),
                modifier = Modifier.fillMaxWidth(),
                colors = colors,
                hint = T(
                    "不替其他节点中转流量，省流量（手机热点 / 按量计费时用）",
                    "Stop relaying traffic for other peers; saves data",
                    langZh
                )
            )
            HmToggle(
                checked = config.noTun,
                onCheckedChange = { onConfigChange(config.copy(noTun = it)) },
                label = T("无 TUN 模式", "No TUN Mode", langZh),
                modifier = Modifier.fillMaxWidth(),
                colors = colors,
                hint = T(
                    "不建虚拟网卡，仅应用内组网，更省电",
                    "In-app mesh only, no TUN, saves battery",
                    langZh
                )
            )
            HmToggle(
                checked = config.exitNode,
                onCheckedChange = { onConfigChange(config.copy(exitNode = it)) },
                label = T("出口节点模式", "Exit Node", langZh),
                modifier = Modifier.fillMaxWidth(),
                colors = colors,
                hint = T("本机作为流量出口", "Use this device as exit node", langZh)
            )
            HmToggle(
                checked = config.lazyP2p,
                onCheckedChange = { onConfigChange(config.copy(lazyP2p = it)) },
                label = T("延迟 P2P", "Lazy P2P", langZh),
                modifier = Modifier.fillMaxWidth(),
                colors = colors,
                hint = T("先中继再尝试打洞，省电（激进 P2P 关闭时生效）", "Relay first, punch later; ignored while Aggressive P2P is on", langZh)
            )
            HmToggle(
                checked = config.useSmoltcp,
                onCheckedChange = { onConfigChange(config.copy(useSmoltcp = it)) },
                label = "smoltcp",
                modifier = Modifier.fillMaxWidth(),
                colors = colors,
                hint = T("用户态 TCP 栈，减少内核开销", "User-space TCP stack", langZh)
            )
        }

        FormCard(
            title = T("高级选项", "Advanced Options", langZh),
            colors = colors,
            defaultExpanded = false
        ) {
                        // Network
                        FormSection(title = T("网络", "Network", langZh), colors = colors) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            HmToggle(
                                checked = config.disableIpv6,
                                onCheckedChange = { onConfigChange(config.copy(disableIpv6 = it)) },
                                label = T("禁用 IPv6", "Disable IPv6", langZh),
                                modifier = Modifier.fillMaxWidth(),
                                colors = colors,
                                hint = T("隧道内不传 IPv6 流量", "No IPv6 traffic inside the tunnel", langZh)
                            )
                        }
                        }
                        FormSection(title = T("点对点 (P2P)", "Peer-to-Peer (P2P)", langZh), colors = colors) {
                        Column(
                            // 竖排：横排时每张卡只有半屏宽，hint 文字换行太多、读起来费劲。
                            // 竖排每张占满整行，说明文字一行能放下。
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            HmToggle(
                                checked = config.disableP2p,
                                onCheckedChange = { onConfigChange(config.copy(disableP2p = it)) },
                                label = T("禁用 P2P", "Disable P2P", langZh),
                                modifier = Modifier.fillMaxWidth(),
                                colors = colors,
                                hint = T("全部走中继，穿透差时保连通", "Relay everything when punching fails", langZh)
                            )
                            HmToggle(
                                checked = config.p2pOnly,
                                onCheckedChange = { onConfigChange(config.copy(p2pOnly = it)) },
                                label = T("仅 P2P", "P2P Only", langZh),
                                modifier = Modifier.fillMaxWidth(),
                                colors = colors,
                                hint = T("只允许直连不中继", "Direct links only, no relay", langZh)
                            )
                        }

                        }
                        FormSection(title = T("NAT / 打洞", "NAT / Hole Punch", langZh), colors = colors) {
                        Column(
                            // 竖排：横排时每张卡只有半屏宽，hint 文字会被压得频繁换行、
                            // 且两张卡内容长短不一时观感很乱。竖排每张占满整行，说明文字读起来清楚得多。
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            HmToggle(
                                checked = config.disableTcpHp,
                                onCheckedChange = { onConfigChange(config.copy(disableTcpHp = it)) },
                                label = T("禁用 TCP 打洞", "Disable TCP HP", langZh),
                                modifier = Modifier.fillMaxWidth(),
                                colors = colors,
                                hint = T("关闭 TCP NAT 穿透", "Disable TCP hole punching", langZh)
                            )
                            HmToggle(
                                checked = config.disableUdpHp,
                                onCheckedChange = { onConfigChange(config.copy(disableUdpHp = it)) },
                                label = T("禁用 UDP 打洞", "Disable UDP HP", langZh),
                                modifier = Modifier.fillMaxWidth(),
                                colors = colors,
                                hint = T("关闭 UDP NAT 穿透", "Disable UDP hole punching", langZh)
                            )
                        }
                        HmToggle(
                            checked = config.disableSymHp,
                            onCheckedChange = { onConfigChange(config.copy(disableSymHp = it)) },
                            label = T("禁用 Sym 打洞", "Disable Sym HP", langZh),
                            colors = colors,
                            hint = T("关闭对称 NAT 穿透", "Disable symmetric NAT punching", langZh)
                        )
                        HmToggle(
                            checked = config.disableUpnp,
                            onCheckedChange = { onConfigChange(config.copy(disableUpnp = it)) },
                            label = T("禁用 UPnP", "Disable UPnP", langZh),
                            colors = colors,
                            hint = T(
                                "不做 SSDP 探测与端口映射（省电模式下自动开启）",
                                "No SSDP probing or port mapping",
                                langZh
                            )
                        )

                        // Proxy / KCP / QUIC
                        }
                        FormSection(title = T("代理 / KCP / QUIC", "Proxy / KCP / QUIC", langZh), colors = colors) {
                        Column(
                            // 竖排：横排时每张卡只有半屏宽，hint 文字会被压得频繁换行、
                            // 且两张卡内容长短不一时观感很乱。竖排每张占满整行，说明文字读起来清楚得多。
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            HmToggle(
                                checked = config.enableKcpProxy,
                                onCheckedChange = { onConfigChange(config.copy(enableKcpProxy = it)) },
                                label = "KCP Proxy",
                                modifier = Modifier.fillMaxWidth(),
                                colors = colors,
                                hint = T("为组网提供 KCP 加速", "KCP acceleration for the mesh", langZh)
                            )
                            HmToggle(
                                checked = config.disableKcpInput,
                                onCheckedChange = { onConfigChange(config.copy(disableKcpInput = it)) },
                                label = T("禁用 KCP 入站", "Disable KCP In", langZh),
                                modifier = Modifier.fillMaxWidth(),
                                colors = colors,
                                hint = T("不接受 KCP 加速连接", "Refuse KCP inbound", langZh)
                            )
                        }
                        Column(
                            // 竖排：横排时每张卡只有半屏宽，hint 文字会被压得频繁换行、
                            // 且两张卡内容长短不一时观感很乱。竖排每张占满整行，说明文字读起来清楚得多。
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            HmToggle(
                                checked = config.enableQuicProxy,
                                onCheckedChange = { onConfigChange(config.copy(enableQuicProxy = it)) },
                                label = "QUIC Proxy",
                                modifier = Modifier.fillMaxWidth(),
                                colors = colors,
                                hint = T("为组网提供 QUIC 加速", "QUIC acceleration for the mesh", langZh)
                            )
                            HmToggle(
                                checked = config.disableQuicInput,
                                onCheckedChange = { onConfigChange(config.copy(disableQuicInput = it)) },
                                label = T("禁用 QUIC 入站", "Disable QUIC In", langZh),
                                modifier = Modifier.fillMaxWidth(),
                                colors = colors,
                                hint = T("不接受 QUIC 加速连接", "Refuse QUIC inbound", langZh)
                            )
                        }
                        HmToggle(
                            checked = config.proxyForwardBySystem,
                            onCheckedChange = { onConfigChange(config.copy(proxyForwardBySystem = it)) },
                            label = T("系统代理转发", "System Proxy", langZh),
                            colors = colors,
                            hint = T("把系统代理流量引入隧道", "Route system proxy into tunnel", langZh)
                        )
                        HmToggle(
                            checked = config.relayAllRpc,
                            onCheckedChange = { onConfigChange(config.copy(relayAllRpc = it)) },
                            label = T("中继所有节点 RPC", "Relay All RPC", langZh),
                            colors = colors,
                            hint = T("节点发现经中继，NAT 后发现失败时开", "Discover peers via relay", langZh)
                        )
                        HmToggle(
                            checked = config.udpBroadcastRelay,
                            onCheckedChange = { onConfigChange(config.copy(udpBroadcastRelay = it)) },
                            label = T("UDP 广播中继", "UDP Broadcast Relay", langZh),
                            colors = colors,
                            hint = T(
                                "经隧道转发局域网 UDP 广播（游戏联机发现常用）",
                                "Relay LAN UDP broadcast over the tunnel",
                                langZh
                            )
                        )
                        }
                        FormSection(title = T("安全", "Security", langZh), colors = colors) {
                        Column(
                            // 竖排：横排时每张卡只有半屏宽，hint 文字会被压得频繁换行、
                            // 且两张卡内容长短不一时观感很乱。竖排每张占满整行，说明文字读起来清楚得多。
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            HmToggle(
                                checked = config.disableEncrypt,
                                onCheckedChange = { onConfigChange(config.copy(disableEncrypt = it)) },
                                label = T("禁用加密", "Disable Encrypt", langZh),
                                modifier = Modifier.fillMaxWidth(),
                                colors = colors,
                                hint = T("关闭隧道加密，更快但不安全", "No tunnel encryption (insecure)", langZh)
                            )
                        }

                        // 加密 / 压缩：只列 EasyTier 2.7.1 真正支持的取值
                        //  - 加密 config.rs 的 EncryptionAlgorithm: xor / aes-gcm / aes-256-gcm / chacha20
                        //    （空串 = 核心默认 aes-gcm；xor 是不安全回退，不放进选项）
                        //  - 压缩 proto 的 CompressionAlgoPb: Invalid=0 / None=1 / Zstd=2，没有 lz4
                        val encryptAlgoOptions = listOf(
                            HmDropdownOption(
                                label = T("自动（留空）", "Auto (empty)", langZh),
                                value = ""
                            ),
                            HmDropdownOption(
                                label = "aes-gcm",
                                value = "aes-gcm",
                                hint = T("核心默认，有 AES 加速时最快", "Core default; fastest with AES-NI", langZh)
                            ),
                            HmDropdownOption(label = "aes-256-gcm", value = "aes-256-gcm"),
                            HmDropdownOption(
                                label = "chacha20",
                                value = "chacha20",
                                hint = T(
                                    "ChaCha20-Poly1305，无 AES 加速时更快",
                                    "ChaCha20-Poly1305; faster without AES-NI",
                                    langZh
                                )
                            )
                        )
                        HmDropdownField(
                            label = T("加密算法", "Encrypt Algo", langZh),
                            options = encryptAlgoOptions,
                            selectedIndex = encryptAlgoOptions.indexOfFirst {
                                it.value == config.encryptAlgo.trim().lowercase()
                            },
                            onSelect = { idx ->
                                onConfigChange(config.copy(encryptAlgo = encryptAlgoOptions[idx].value))
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = colors,
                            fallbackValue = config.encryptAlgo.trim(),
                            hint = T(
                                "留空自动（aes-gcm）；只列官方支持的套件",
                                "Empty = auto (aes-gcm); official suites only",
                                langZh
                            )
                        )

                        val compressionOptions = listOf(
                            HmDropdownOption(
                                label = T("关闭（留空）", "Off (empty)", langZh),
                                value = ""
                            ),
                            HmDropdownOption(
                                label = "zstd",
                                value = "zstd",
                                hint = T(
                                    "压缩率高，CPU 开销略大；带宽紧张时优先",
                                    "High ratio, more CPU; best when bandwidth is tight",
                                    langZh
                                )
                            ),
                            HmDropdownOption(
                                label = "lzo",
                                value = "lzo",
                                hint = T(
                                    "压缩/解压更快，压缩率略低；低端设备更适合",
                                    "Faster, lower ratio; better on low-end devices",
                                    langZh
                                )
                            )
                        )
                        HmDropdownField(
                            label = T("压缩算法", "Compression", langZh),
                            options = compressionOptions,
                            selectedIndex = compressionOptions.indexOfFirst {
                                it.value == config.compression.trim().lowercase()
                            },
                            onSelect = { idx ->
                                onConfigChange(config.copy(compression = compressionOptions[idx].value))
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = colors,
                            fallbackValue = config.compression.trim(),
                            hint = T(
                                "留空不压缩。zstd 压得更小但更吃 CPU，lzo 更快但压缩率略低；只在链路带宽紧张时才值得开。",
                                "Empty = off. zstd compresses smaller but costs more CPU; lzo is faster with a lower ratio — worth it only on tight links.",
                                langZh
                            )
                        )

                        }
        }


        // ══════════ 网络与代理（独立卡）══════════
        // 三个子块原本各是一张独立卡。合回一张是因为它们都属于「网络怎么走」——
        // 拆三张时页面末尾挂着三连卡，观感碎；但内容仍需分块折叠，所以用卡内 FormSection。
        FormCard(
            title = T("网络与代理", "Network & Proxy", langZh),
            colors = colors,
            defaultExpanded = false
        ) {
            FormSection(title = T("网络路由", "Network Routing", langZh), colors = colors) {
                HmTextField(
                    value = config.proxyNetworks,
                    onValueChange = { onConfigChange(config.copy(proxyNetworks = it)) },
                    label = T("代理网络 CIDR", "Proxy CIDR", langZh),
                    placeholder = "10.0.0.0/8, 192.168.1.0/24",
                    colors = colors,
                    hint = T("只代理这些网段，留空全部", "Proxy only these subnets; empty = all", langZh)
                )

                // 静态路由（官方 TOML 顶层 routes）：把这些网段通告进虚拟网络，
                // 其他节点能经由本机访问到。与上面的「代理网络」不同 ——
                // proxy_network 是「本机转发别人的流量」，routes 是「本机身后的网段」。
                HmTextField(
                    value = config.routes,
                    onValueChange = { onConfigChange(config.copy(routes = it)) },
                    label = T("静态路由", "Static Routes", langZh),
                    placeholder = "192.168.100.0/24, 10.20.0.0/16",
                    colors = colors,
                    hint = T(
                        "本机身后的网段，会通告给其他节点；留空不通告",
                        "Subnets behind this device, advertised to peers; empty = none",
                        langZh
                    )
                )
            }

            FormSection(title = T("代理与转发", "Proxy & Forwarding", langZh), colors = colors) {
                HmTextField(
                    value = config.socks5,
                    onValueChange = { onConfigChange(config.copy(socks5 = it)) },
                    label = "SOCKS5",
                    placeholder = "1080",
                    modifier = Modifier.fillMaxWidth(),
                    keyboardType = KeyboardType.Number,
                    colors = colors,
                    hint = T("为组网提供 SOCKS5 代理端口", "SOCKS5 proxy for the mesh", langZh)
                )

                // 端口转发：官方 TOML 允许任意多个 [[port_forward]] 段，
                // 所以这里做成可增删的列表。第一条固定显示，避免空列表时无处输入。
                var pfList = config.portForwards
                if (pfList.isEmpty()) pfList = listOf(config.portForward)
                pfList.forEachIndexed { pfIndex, pfValue ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // weight(1f) 而非 fillMaxWidth：右侧还有删除按钮，
                        // 输入框只能吃掉剩余宽度，不能独占整行。
                        HmTextField(
                            value = pfValue,
                            onValueChange = { v ->
                                val list = pfList.toMutableList()
                                list[pfIndex] = v
                                onConfigChange(
                                    config.copy(
                                        portForwards = list,
                                        portForward = list.firstOrNull().orEmpty()
                                    )
                                )
                            },
                            label = T(
                                if (pfIndex == 0) "端口转发" else "端口转发 ${pfIndex + 1}",
                                if (pfIndex == 0) "Port Forward" else "Port Forward ${pfIndex + 1}",
                                langZh
                            ),
                            placeholder = "udp://0.0.0.0:12345/10.126.126.1:23456",
                            // weight(1f) 而非 fillMaxWidth：这一行是 Row，
                            // 右侧还有删除按钮，输入框只能吃掉剩余宽度。
                            modifier = Modifier.weight(1f),
                            colors = colors,
                            hint = if (pfIndex == 0)
                                T("把本机端口映射给组网设备，可添加多条", "Forward local ports to the mesh; add several", langZh)
                            else null
                        )
                        if (pfList.size > 1) {
                            Icon(
                                imageVector = Icons.Outlined.Delete,
                                contentDescription = T("删除这条转发", "Delete this forward", langZh),
                                tint = colors.statusBad,
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(glassShape(GlassRadius.sm))
                                    .clickable {
                                        val list = pfList.toMutableList().also { it.removeAt(pfIndex) }
                                        onConfigChange(
                                            config.copy(
                                                portForwards = list,
                                                portForward = list.firstOrNull().orEmpty()
                                            )
                                        )
                                    }
                            )
                        }
                    }
                }
                Text(
                    text = "+ " + T("添加端口转发", "Add Port Forward", langZh),
                    color = colors.accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(glassShape(GlassRadius.sm))
                        .clickable {
                            onConfigChange(config.copy(portForwards = pfList + ""))
                        }
                        .heightIn(min = 40.dp)
                        .padding(horizontal = 4.dp, vertical = 8.dp)
                )
            }

            FormSection(title = T("链路与出口", "Link & Exit", langZh), colors = colors) {
                HmTextField(
                    value = config.mtu,
                    onValueChange = { onConfigChange(config.copy(mtu = it)) },
                    label = "MTU",
                    placeholder = T("0=自动", "0=Auto", langZh),
                    modifier = Modifier.fillMaxWidth(),
                    keyboardType = KeyboardType.Number,
                    colors = colors,
                    hint = T("隧道最大包长，0=自动", "Max packet size; 0 = auto", langZh)
                )

                HmTextField(
                    value = config.exitNodes,
                    onValueChange = { onConfigChange(config.copy(exitNodes = it)) },
                    label = T("出口节点 VIP", "Exit Node VIPs", langZh),
                    placeholder = "10.0.0.2, 10.0.0.3",
                    colors = colors,
                    hint = T("指定走哪些出口节点，留空不限制", "Exit nodes to use; empty = any", langZh)
                )

                // 监听地址（官方 TOML 顶层 listeners）：留空 = 核心自动选端口监听全部网卡。
                // 填了之后只监听这里列出的地址，用于「固定端口」或「只走某张网卡」。
                HmTextField(
                    value = config.listeners,
                    onValueChange = { onConfigChange(config.copy(listeners = it)) },
                    label = T("监听地址", "Listeners", langZh),
                    placeholder = "tcp://0.0.0.0:11010, udp://0.0.0.0:11010",
                    colors = colors,
                    hint = T(
                        "留空由核心自动选择；固定端口填 tcp://0.0.0.0:端口",
                        "Empty = auto; pin the port with tcp://0.0.0.0:PORT",
                        langZh
                    )
                )
            }

        }
        // ══════════ WireGuard 门户（独立卡）══════════
        // 从高级卡里提出来单独成卡：它是一个完整的功能模块（服务端 + 客户端管理 + 运行状态），
        // 埋在高级选项里既不好找，展开后也把高级卡撑得过长。
        FormCard(
            title = T("WireGuard 门户", "WireGuard Portal", langZh),
            colors = colors,
            defaultExpanded = false
        ) {
                // ── 门户运行信息提升到卡片层级 ──
                // 客户端的 .conf 是核心在**实例运行时**才生成的，这里拉一次，客户端编辑行
                // 和下方状态块共用，避免两处各发一次 RPC 拿到不同快照。
                var portalInfo by remember { mutableStateOf<PortalInfo?>(null) }
                var portalLoaded by remember { mutableStateOf(false) }
                var portalReload by remember { mutableStateOf(0) }
                LaunchedEffect(portalReload) {
                    portalLoaded = false
                    portalInfo = withContext(Dispatchers.IO) {
                        runCatching { EasyTierManager.getInstance().requestPortalInfo() }.getOrNull()
                    }
                    portalLoaded = true
                }
                // 按名字索引：能导出配置的客户端（clientConfig 非空）
                val portalCfgByName = remember(portalInfo) {
                    portalInfo?.clients.orEmpty()
                        .filter { it.clientConfig.isNotBlank() }
                        .associateBy { it.name }
                }

                val pCtx = LocalContext.current
                val pClipboard = LocalClipboardManager.current
                var pCopiedName by remember { mutableStateOf<String?>(null) }
                LaunchedEffect(pCopiedName) {
                    if (pCopiedName != null) {
                        kotlinx.coroutines.delay(1500)
                        pCopiedName = null
                    }
                }
                var pPendingText by remember { mutableStateOf("") }
                val pExportLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.StartActivityForResult()
                ) { result ->
                    val uri = result.data?.data ?: return@rememberLauncherForActivityResult
                    if (result.resultCode == Activity.RESULT_OK) {
                        TomlFileExport.write(pCtx, uri, pPendingText)
                    }
                }

                Text(
                    text = T(
                        "开启后本机变成 WireGuard 服务端，手机、路由器、电脑用标准 WireGuard 客户端即可接入本网络，无需安装 EasyTier。",
                        "Turns this device into a WireGuard server — plain WireGuard clients (phones, routers, PCs) can join this network without installing EasyTier.",
                        langZh
                    ),
                    color = colors.textTertiary,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )

                HmToggle(
                    checked = config.vpnPortalEnabled,
                    onCheckedChange = { enabled ->
                        onConfigChange(
                            config.copy(
                                vpnPortalEnabled = enabled,
                                // 核心强制要求私钥（portal_master_and_server_key 里空串直接 bail），
                                // 而且所有客户端密钥都是用它经 HKDF 派生的 —— 换一次 key，
                                // 之前发出去的 .conf 全部失效。所以首次启用时生成一次并持久化，
                                // 之后一直沿用；用户完全不用看到这个值。
                                vpnPortalPrivateKey =
                                    if (enabled && !com.easytier.WireGuardKey.isValid(config.vpnPortalPrivateKey))
                                        com.easytier.WireGuardKey.generatePrivateKey()
                                    else config.vpnPortalPrivateKey
                            )
                        )
                    },
                    label = T("启用门户", "Enable Portal", langZh),
                    colors = colors,
                    hint = T("关闭时下方配置项隐藏", "Hidden while disabled", langZh)
                )

                if (config.vpnPortalEnabled) {
                    HmTextField(
                        value = config.vpnPortalListen,
                        onValueChange = { onConfigChange(config.copy(vpnPortalListen = it)) },
                        label = T("门户监听地址", "Portal Listen", langZh),
                        placeholder = "0.0.0.0:11013",
                        colors = colors,
                        hint = T(
                            "host:port，默认 11013 避开 EasyTier 的 11010-11012",
                            "host:port; 11013 avoids EasyTier's 11010-11012",
                            langZh
                        )
                    )
                    // 服务端私钥：输入框 + 右侧随机生成按钮。
                    // 核心强制要求非空（portal_master_and_server_key 里空串直接 bail），
                    // 而且所有客户端密钥都由它经 HKDF 派生 —— 换一次，已发出的 .conf 全失效。
                    // 所以既要能看见，也要能一键换新（换新是破坏性操作，hint 里写明）。
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        HmTextField(
                            value = config.vpnPortalPrivateKey,
                            onValueChange = { onConfigChange(config.copy(vpnPortalPrivateKey = it)) },
                            label = T("服务端私钥", "Server Private Key", langZh),
                            placeholder = T("点右侧按钮生成", "Tap the button to generate", langZh),
                            modifier = Modifier.weight(1f),
                            colors = colors,
                            hint = null
                        )
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = T("随机生成新私钥", "Generate a new key", langZh),
                            tint = colors.accent,
                            modifier = Modifier
                                // 和输入框本体垂直居中：输入框上方有 12sp 的 label 占位
                                .padding(top = 10.dp)
                                .size(42.dp)
                                .clip(glassShape(GlassRadius.sm))
                                .clickable {
                                    onConfigChange(
                                        config.copy(vpnPortalPrivateKey = WireGuardKey.generatePrivateKey())
                                    )
                                }
                                .padding(10.dp)
                        )
                    }
                    Text(
                        text = T(
                            "留空会在启动时自动生成。换一个新私钥，你已经发出去的客户端配置会全部失效（它们都是从旧私钥派生的）。",
                            "Empty = generated on start. Issuing a new key invalidates every client config you already handed out.",
                            langZh
                        ),
                        color = colors.textTertiary,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )

                    // 客户端列表 —— 每行一个客户端：名字 + 虚拟IP/前缀。
                    // **前缀长度就是门户的子网网段**：官方 2.7.1 已把
                    // vpn_portal_client_network_addr / _len 标为 deprecated，
                    // 改成写进客户端 CIDR，且不带 `/` 会被核心直接拒绝
                    // （core.rs: expected NAME=CIDR, for example alice=10.144.0.5/16）。
                    // 所以这里不用多行文本框，改成可增删的结构化行。
                    Text(
                        text = T(
                            "名称 / 虚拟 IP / 前缀 —— 前缀就是门户的子网掩码（如 24），不填核心会拒绝该客户端",
                            "Name / VIP / prefix — the prefix is the portal subnet (e.g. 24); the core rejects clients without it",
                            langZh
                        ),
                        color = colors.textTertiary,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                    var cList = config.vpnPortalClientList
                    if (cList.isEmpty()) cList = listOf("")
                    cList.forEachIndexed { ci, entry ->
                        val segs = entry.split(",", "，", limit = 2).map { it.trim() }
                        val cName = segs.getOrElse(0) { "" }
                        val cCidrFull = segs.getOrElse(1) { "" }
                        val cIp = cCidrFull.substringBefore('/').trim()
                        val cPfx = cCidrFull.substringAfter('/', "").trim().ifBlank { "24" }

                        // 每次编辑都重拼整条 entry，三栏任改其一都不会丢另外两个值
                        fun put(n: String, ip: String, pfx: String) {
                            val list = cList.toMutableList()
                            // IP 为空时保留「名字」这个中间态（用户可能先打名字再打 IP），
                            // 但写成 "name, /24" 这种半截值 —— buildToml 那边会校验并跳过，
                            // 不会把非法 virtual_ip 写进配置。
                            list[ci] = when {
                                n.isBlank() && ip.isBlank() -> ""
                                ip.isBlank() -> "$n, /${pfx.ifBlank { "24" }}"
                                else -> "$n, $ip/${pfx.ifBlank { "24" }}"
                            }
                            onConfigChange(config.copy(vpnPortalClientList = list))
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            HmTextField(
                                value = cName,
                                onValueChange = { put(it, cIp, cPfx) },
                                // 全部用空格 label 占位：HmTextField 是
                                // `if (label.isNotEmpty()) Text(label)`，
                                // 空串会让 label 区消失、这一行的框比别行矮一截，行与行就错位了
                                label = " ",
                                placeholder = T("名称", "Name", langZh),
                                modifier = Modifier.weight(0.85f),
                                colors = colors,
                                hint = null
                            )
                            HmTextField(
                                value = cIp,
                                onValueChange = { put(cName, it, cPfx) },
                                label = " ",
                                placeholder = "10.14.14.10",
                                modifier = Modifier.weight(1.1f),
                                colors = colors,
                                hint = null
                            )
                            Text(
                                text = "/",
                                color = colors.textTertiary,
                                fontSize = 14.sp,
                                modifier = Modifier.padding(top = 10.dp)
                            )
                            HmTextField(
                                value = cPfx,
                                onValueChange = { put(cName, cIp, it.filter { ch -> ch.isDigit() }.take(2)) },
                                label = " ",
                                placeholder = "24",
                                modifier = Modifier.width(52.dp),
                                keyboardType = KeyboardType.Number,
                                colors = colors,
                                hint = null
                            )
                            // ── 该客户端的配置：复制 / 存成 .conf ──
                            // 只有实例运行时核心才会生成 clientConfig（含该客户端私钥、
                            // 服务端公钥、AllowedIPs、Endpoint），拿不到就不画按钮。
                            val pCfg = portalCfgByName[cName]
                            if (pCfg != null) {
                                Icon(
                                    imageVector = Icons.Outlined.ContentCopy,
                                    contentDescription = T("复制配置", "Copy config", langZh),
                                    tint = if (pCopiedName == cName) colors.accent else colors.textTertiary,
                                    modifier = Modifier
                                        .padding(top = 10.dp)
                                        .size(22.dp)
                                        .clip(glassShape(GlassRadius.sm))
                                        .clickable {
                                            pClipboard.setText(AnnotatedString(pCfg.clientConfig))
                                            pCopiedName = cName
                                        }
                                )
                                Spacer(Modifier.width(2.dp))
                                Icon(
                                    imageVector = Icons.Outlined.SaveAlt,
                                    contentDescription = T("导出 .conf", "Export .conf", langZh),
                                    tint = colors.textTertiary,
                                    modifier = Modifier
                                        .padding(top = 10.dp)
                                        .size(22.dp)
                                        .clip(glassShape(GlassRadius.sm))
                                        .clickable {
                                            pPendingText = pCfg.clientConfig
                                            val safe = cName.replace(Regex("""[/\\:*?"<>|\s]"""), "_")
                                                .ifEmpty { "client" }.take(40)
                                            pExportLauncher.launch(
                                                TomlFileExport.createDocumentIntent("wg-$safe.conf")
                                            )
                                        }
                                )
                                Spacer(Modifier.width(2.dp))
                            }
                            if (cList.size > 1) {
                                Icon(
                                    imageVector = Icons.Outlined.Delete,
                                    contentDescription = T("删除这个客户端", "Delete this client", langZh),
                                    tint = colors.statusBad,
                                    modifier = Modifier
                                        // 和上面那个 "/" 一样下压：Row 是 CenterVertically，
                                        // 而每个框上方有 12sp 的 label 占位，不压的话图标会偏上
                                        .padding(top = 10.dp)
                                        .size(22.dp)
                                        .clip(glassShape(GlassRadius.sm))
                                        .clickable {
                                            val list = cList.toMutableList().also { it.removeAt(ci) }
                                            onConfigChange(config.copy(vpnPortalClientList = list))
                                        }
                                )
                            }
                        }
                    }
                    Text(
                        text = "+ " + T("添加客户端", "Add Client", langZh),
                        color = colors.accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(glassShape(GlassRadius.sm))
                            .clickable {
                                onConfigChange(config.copy(vpnPortalClientList = cList + ""))
                            }
                            .heightIn(min = 40.dp)
                            .padding(horizontal = 4.dp, vertical = 8.dp)
                    )

                    // 运行状态：谁在线、从哪连的（复用上面拉好的快照，不重复 RPC）
                    PortalStatusBlock(
                        info = portalInfo,
                        loaded = portalLoaded,
                        instanceRunning = EasyTierManager.getInstance().isRunningInternal,
                        onReload = { portalReload++ },
                        langZh = langZh,
                        colors = colors
                    )
                }
        }

        // ══════════ 访问控制（ACL）（独立卡）══════════
        // 和 WireGuard 门户同级：都是「配了要能看见状态」的完整功能块。
        FormCard(
            title = T("访问控制 (ACL)", "Access Control (ACL)", langZh),
            colors = colors,
            defaultExpanded = false
        ) {
            Text(
                text = T(
                    "规则在内核层过滤流量。配错可能让设备连不上网，改「默认动作」时请留意提示。",
                    "Rules filter traffic in the kernel. A misconfiguration can cut off connectivity — watch the warning when changing the default action.",
                    langZh
                ),
                color = colors.textTertiary,
                fontSize = 12.sp,
                lineHeight = 16.sp
            )

            // 旧配置解析不了：不能悄悄清空，必须让用户看见并自己决定
            if (config.aclParseFailed) {
                Spacer(Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(glassShape(GlassRadius.sm))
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
            }

            Spacer(Modifier.height(12.dp))

            HmToggle(
                label = T("启用 ACL", "Enable ACL", langZh),
                checked = config.aclConfig.enabled,
                onCheckedChange = {
                    onConfigChange(
                        config.copy(aclConfig = config.aclConfig.copy(enabled = it))
                    )
                },
                hint = T(
                    "留空/关闭时不写入任何 ACL 配置",
                    "When off, no ACL config is written",
                    langZh
                ),
                colors = colors
            )

            if (config.aclConfig.enabled) {
                Spacer(Modifier.height(12.dp))

                config.aclConfig.chains.forEachIndexed { index, chain ->
                    AclChainBlock(
                        index = index,
                        chain = chain,
                        langZh = langZh,
                        colors = colors,
                        onChange = {
                            onConfigChange(
                                config.copy(
                                    aclConfig = config.aclConfig.replaceChain(index, it)
                                )
                            )
                        },
                        onDelete = {
                            onConfigChange(
                                config.copy(
                                    aclConfig = config.aclConfig.removeChain(index)
                                )
                            )
                        },
                    )
                }

                HmTextButton(
                    text = T("+ 添加链", "+ Add chain", langZh),
                    colors = colors,
                    onClick = {
                        onConfigChange(
                            config.copy(
                                aclConfig = config.aclConfig.copy(
                                    chains = config.aclConfig.chains + AclChain(
                                        name = "chain-${config.aclConfig.chains.size + 1}",
                                    )
                                )
                            )
                        )
                    }
                )

                Spacer(Modifier.height(12.dp))

                // 运行状态：ACL 配了不代表规则写对了，这里看命中数
                AclStatsBlock(langZh = langZh, colors = colors)
            }
        }
    }
}

/**
 * 配置页统一的分组卡：玻璃背景 + 可折叠标题行 + 内容区。
 *
 * **为什么要抽这个组件**：原来三张卡（基本配置 / DNS / 高级）各写一遍 Box+Column，
 * 高级卡还自己维护一套 `expanded` 状态和折叠箭头。而「高级选项」内容越来越长
 * （8 个分组、30+ 控件），按 Compose 的实测表现：**单个可滚动容器里元素过多时，
 * 靠下的控件会出现「看得见但点不上」**（触摸命中区域与最终布局不同步）。
 * 把内容拆进多张短卡是这个问题的正解 —— WireGuard 门户抽出成独立卡后立刻就能点，
 * 已经验证过。
 *
 * @param collapsible 是否可折叠。false 时始终展开、标题行不响应点击。
 * @param defaultExpanded 初次组合时的展开状态（仅 collapsible=true 有意义）。
 * @param subtitle 标题右侧的补充说明（例如「已启用门户」）。
 */
@Composable
private fun FormCard(
    title: String,
    colors: AppColors,
    collapsible: Boolean = true,
    defaultExpanded: Boolean = true,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    var expanded by remember { mutableStateOf(defaultExpanded) }
    val glass = glassColors()
    val showContent = !collapsible || expanded

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .orbitGlassCard(
                tier = GlassTier.SECONDARY,
                intensity = if (glass.isDark) 1.15f else 1.0f,
                shadowElevation = 18.dp
            )
    ) {
        // 高度 + 透明度一起过渡。
        // 只用 animateContentSize 会「闪」：容器高度在渐变，但内容是被 if 瞬间添加/移除的，
        // 中间那帧看到的是「空框在长大 / 内容突然消失」，观感很跳。
        // expandVertically + fadeIn 让高度和透明度同步推进，才是正常的展开观感。
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (collapsible) Modifier.clickable { expanded = !expanded }
                        else Modifier
                    )
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (collapsible) {
                        Icon(
                            imageVector = if (expanded) Icons.Outlined.ExpandLess
                                          else Icons.Outlined.ExpandMore,
                            contentDescription = null,
                            tint = colors.textTertiary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        text = title,
                        color = colors.textSecondary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        color = colors.textTertiary,
                        fontSize = 12.sp,
                        maxLines = 1
                    )
                }
            }

            AnimatedVisibility(
                visible = showContent,
                enter = expandVertically(
                    animationSpec = tween(220, easing = HarmonyEasing),
                    expandFrom = Alignment.Top
                ) + fadeIn(animationSpec = tween(180, delayMillis = 40)),
                exit = shrinkVertically(
                    animationSpec = tween(200, easing = HarmonyEasing),
                    shrinkTowards = Alignment.Top
                ) + fadeOut(animationSpec = tween(120))
            ) {
                Column(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    content = content
                )
            }
        }
    }
}

/**
 * 分组级折叠区块 —— 用在卡片**内部**，把「网络 / P2P / NAT打洞 …」这些分组各自折叠。
 *
 * 与 [FormCard] 的分工：FormCard 是顶层玻璃卡（有自己的背景/阴影），
 * FormSection 只是卡内的一段，**不加材质**（否则会变成「卡套卡」，层次混乱），
 * 只在标题行做点击折叠。
 *
 * 默认展开：这些分组里的开关大多是要调的，默认收起反而增加点击次数。
 */
@Composable
private fun FormSection(
    title: String,
    colors: AppColors,
    defaultExpanded: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    var expanded by remember { mutableStateOf(defaultExpanded) }
    val rowShape = remember { glassShape(GlassRadius.sm) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(rowShape)
                .clickable { expanded = !expanded }
                .padding(vertical = 6.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (expanded) Icons.Outlined.ExpandLess
                              else Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = colors.textTertiary,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = title,
                color = colors.textTertiary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.5.sp
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(
                animationSpec = tween(200, easing = HarmonyEasing),
                expandFrom = Alignment.Top
            ) + fadeIn(animationSpec = tween(160, delayMillis = 30)),
            exit = shrinkVertically(
                animationSpec = tween(180, easing = HarmonyEasing),
                shrinkTowards = Alignment.Top
            ) + fadeOut(animationSpec = tween(100))
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                content = content
            )
        }
    }
}

/**
 * Section label with an accent left bar for visual grouping.
 */
@Composable
private fun SectionLabel(text: String, colors: AppColors) {
    Text(
        text = text,
        color = colors.textTertiary,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.5.sp,
        modifier = Modifier.padding(vertical = 2.dp)
    )
}

/**
 * Small square glyph button used for the per-node edit / delete actions.
 *
 * 触控区抬到 44dp（无障碍最小），可见的 ✎ / 🗑 仍是 32dp 居中；
 * 节点行里的地址文本是 weight(1f) + maxLines=1，只会截断不会被挤坏。
 */
@Composable
private fun NodeActionButton(
    icon: ImageVector,
    tint: ComposeColor,
    enabled: Boolean = true,
    contentDescription: String? = null,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .sizeIn(minWidth = 44.dp, minHeight = 44.dp)
            .clip(glassShape(GlassRadius.sm))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier.size(32.dp),
            contentAlignment = Alignment.Center
        ) {
            // 原来是 "✎" / "🗑" 字符：字号 14sp 的字符和旁边 13sp 文本视觉重量不一致，
            // 且 emoji 颜色由系统字体决定，跟玻璃材质对不上。统一成 17dp 线性图标。
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (enabled) tint else tint.copy(alpha = 0.55f),
                modifier = Modifier.size(17.dp)
            )
        }
    }
}

@Composable
internal fun HmTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    colors: AppColors,
    hint: String? = null,
    enabled: Boolean = LocalConfigEditable.current,
    /** 默认单行。传 false 可多行（客户端列表这类需要每行一条的输入用）。 */
    singleLine: Boolean = true
) {
    var isFocused by remember { mutableStateOf(false) }
    val glass = glassColors()
    val fieldShape = remember { glassShape(GlassRadius.sm) }

    // 聚焦描边走 Glass 规范的 accent；静止态仍用主题的 inputBorder（浅色主题下
    // glass.border 是 20% 白，压在白卡上看不见）。宽度 0.5dp → 1dp 也走 GlassSize。
    val borderColor by animateColorAsState(
        targetValue = if (enabled && isFocused) glass.accent else colors.inputBorder,
        animationSpec = tween(200, easing = HarmonyEasing),
        label = "borderColor"
    )
    val bgColor = ComposeColor.Transparent
    // 不在文字上再叠 alpha：卡片本身就是半透明玻璃，再乘一层等于「透明叠透明」，
    // 浅色模式下几乎读不出来。禁用态靠颜色本身（primary→tertiary）区分就够了。
    val textColor = if (enabled) colors.textPrimary else colors.textTertiary
    val hintColor = colors.textTertiary

    Column(modifier = modifier) {
        if (label.isNotEmpty()) {
            Text(
                text = label,
                color = hintColor,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 2.dp, bottom = 3.dp)
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(fieldShape)
                .background(bgColor)
                .border(
                    width = if (enabled && isFocused) GlassSize.rim else GlassSize.hairline,
                    color = borderColor,
                    shape = fieldShape
                )
                .onFocusChanged { isFocused = it.isFocused }
                // 单行框给死最小高度：placeholder 或内容再长也不会把框撑高，
                // Row 里并排的几个输入框才能保持等高（之前 WireGuard 客户端行错位就是这个）
                .heightIn(min = 44.dp)
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    // placeholder 用 tertiary 原色（不再压到 50%/35%），否则浅色下看不见
                    color = colors.textTertiary,
                    fontSize = 14.sp,
                    // 必须限单行：placeholder 一换行 Box 就变高，并排的框立刻错位
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                textStyle = TextStyle(
                    color = textColor,
                    fontSize = 14.sp
                ),
                cursorBrush = SolidColor(colors.accentLight),
                visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                singleLine = singleLine,
                // 多行：给 minLines/maxLines 明确上下界。
                // **不要用 Int.MAX_VALUE** —— 不设上限时 BasicTextField 在滚动容器里
                // 可能测出异常高度，把后面的同级内容挤出可交互区域（表现为「下面的控件点不上」）。
                minLines = if (singleLine) 1 else 3,
                maxLines = if (singleLine) 1 else 8,
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (hint != null) {
            Text(
                text = hint,
                color = hintColor,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(start = 2.dp, top = 4.dp)
            )
        }
    }
}

/**
 * Pill-style toggle button: selected = accent filled, unselected = grey button.
 * Replaces the old checkbox so config options read as tappable chips.
 */
/** Android Settings style sliding switch: track + sliding thumb. */
@Composable
fun HmSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    colors: AppColors = currentColors(),
    enabled: Boolean = LocalConfigEditable.current
) {
    val glass = glassColors()
    // 轨道：开启 = Glass accent。关闭态用主题的中性填充 —— glass 调色板里的填充全是
    // 白色系（浅色 56–78% 白），在白卡上做「关闭轨道」会直接看不见；colors.inputBg
    // 在浅色是浅灰、深色是 6% 白，正好就是这里要的中性玻璃。禁用再压一档。
    val trackColor by animateColorAsState(
        targetValue = when {
            !enabled -> colors.inputBg.copy(alpha = 0.6f)
            checked -> glass.accent
            else -> colors.inputBg
        },
        animationSpec = tween(220, easing = HarmonyEasing),
        label = "swTrack"
    )
    val trackBorder by animateColorAsState(
        targetValue = if (checked) glass.accent.copy(alpha = 0.6f) else colors.inputBorder,
        animationSpec = tween(220, easing = HarmonyEasing),
        label = "swBorder"
    )
    val thumbPos by animateDpAsState(
        targetValue = if (checked) 23.dp else 3.dp,
        animationSpec = tween(240, easing = HarmonyEasing),
        label = "swThumb"
    )
    val thumbColor = when {
        !enabled -> ComposeColor.White.copy(alpha = 0.55f)
        checked -> glass.onAccent
        else -> glass.textTertiary
    }
    Box(
        modifier = modifier
            .width(50.dp)
            .height(30.dp)
            .clip(GlassShapes.capsule)
            .background(trackColor)
            .border(GlassSize.hairline, trackBorder, GlassShapes.capsule)
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = thumbPos)
                .size(24.dp)
                .clip(GlassShapes.capsule)
                .background(thumbColor)
        )
    }
}

@Composable
fun HmToggle(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    colors: AppColors = currentColors(),
    hint: String? = null,
    enabled: Boolean = LocalConfigEditable.current
) {
    val rowShape = remember { glassShape(GlassRadius.sm) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            // 玻璃行材质：glassSurface = 薄玻璃填充 + 顶部高光 + 0.5dp 描边，无背景模糊、
            // 无阴影（一屏几十行，行行投影会变成一摞浮块）。文字层级/字号/颜色不变。
            .glassPress(enabled = enabled) { onCheckedChange(!checked) }
            .clip(rowShape)
            .glassSurface(radius = GlassRadius.sm, shape = rowShape, intensity = 0.45f)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // weight(1f)：文字区吃掉开关之外的全部宽度，不会被右侧 50dp 开关挤压；
        // hint 不限制行数（之前 maxLines = 2 会把长说明截断，例如省电模式）。
        Column(modifier = Modifier.weight(1f)) {
            Text(
                label,
                color = if (enabled) colors.textSecondary else colors.textTertiary,
                fontSize = 13.sp
            )
            if (hint != null) {
                Text(
                    text = hint,
                    color = colors.textTertiary,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        HmSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = colors,
            enabled = enabled
        )
    }
}


/**
 * WireGuard 门户运行状态 —— 谁在线、从哪个地址连来的。
 *
 * 只在门户开启时渲染。数据通过 RPC `VpnPortalRpc.GetVpnPortalInfo` 拉取，
 * **只在进入组合时拉一次**（LaunchedEffect(Unit)），不做轮询 ——
 * 门户客户端变化不频繁，轮询没有意义还会拖累表单滚动。
 */
/**
 * 分段选择器（2-4 个互斥选项）。
 *
 * 为什么不用下拉菜单：ACL 里的「链类型」「动作」都是 2-3 项的短枚举，
 * 分段控件能一次展示全部选项，不用点开再选，也不会出现「点了没反应」的
 * 下拉遮罩问题（这个页面在长滚动容器里对浮层不友好）。
 */
@Composable
fun <T> HmSegmented(
    label: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    colors: AppColors = currentColors(),
    enabled: Boolean = LocalConfigEditable.current,
) {
    val rowShape = remember { glassShape(GlassRadius.sm) }
    val chipShape = remember { glassShape(GlassRadius.sm) }
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = label,
            color = if (enabled) colors.textSecondary else colors.textTertiary,
            fontSize = 12.sp,
            modifier = Modifier.padding(bottom = 6.dp)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(rowShape)
                .glassSurface(radius = GlassRadius.sm, shape = rowShape, intensity = 0.4f)
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            val glass = glassColors()
            options.forEach { (value, text) ->
                val isSelected = value == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(chipShape)
                        .then(
                            if (isSelected) {
                                Modifier.background(glass.accent.copy(alpha = 0.16f))
                            } else Modifier
                        )
                        .glassPress(enabled = enabled) { onSelect(value) }
                        .padding(vertical = 7.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = text,
                        color = when {
                            !enabled -> colors.textTertiary
                            isSelected -> glass.accent
                            else -> colors.textSecondary
                        },
                        fontSize = 12.sp,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

// ═══════════════════════════════════════════════════════════
//  ACL 结构化编辑器
// ═══════════════════════════════════════════════════════════

/** 用逗号/顿号/换行分隔的文本 → 列表（ACL 的 IP、端口等字段共用）。 */
private fun splitCsv(raw: String): List<String> =
    raw.split(',', '，', '\n').map { it.trim() }.filter { it.isNotEmpty() }

/** 列表 → 逗号分隔文本，用于回填输入框。 */
private fun joinCsv(values: List<String>): String = values.joinToString(", ")

private fun AclConfig.replaceChain(index: Int, chain: AclChain): AclConfig {
    val list = chains.toMutableList()
    if (index in list.indices) list[index] = chain
    return copy(chains = list)
}

private fun AclConfig.removeChain(index: Int): AclConfig {
    val list = chains.toMutableList()
    if (index in list.indices) list.removeAt(index)
    return copy(chains = list)
}

private fun AclChain.replaceRule(index: Int, rule: AclRule): AclChain {
    val list = rules.toMutableList()
    if (index in list.indices) list[index] = rule
    return copy(rules = list)
}

private fun AclChain.removeRule(index: Int): AclChain {
    val list = rules.toMutableList()
    if (index in list.indices) list.removeAt(index)
    return copy(rules = list)
}

/** 链类型在 UI 上的显示文案。 */
private fun chainTypeLabel(type: Int, langZh: Boolean): String = when (type) {
    AclChainType.INBOUND -> T("入站", "Inbound", langZh)
    AclChainType.OUTBOUND -> T("出站", "Outbound", langZh)
    AclChainType.FORWARD -> T("转发", "Forward", langZh)
    else -> T("未知", "Unknown", langZh)
}

/** 动作在 UI 上的显示文案。 */
private fun actionLabel(action: Int, langZh: Boolean): String = when (action) {
    AclAction.ALLOW -> T("允许", "Allow", langZh)
    AclAction.DROP -> T("拒绝", "Drop", langZh)
    else -> T("不处理", "Noop", langZh)
}

/** 协议在 UI 上的显示文案。 */
private fun protocolLabel(proto: Int, langZh: Boolean): String = when (proto) {
    AclProtocol.ANY -> T("任意", "Any", langZh)
    AclProtocol.TCP -> "TCP"
    AclProtocol.UDP -> "UDP"
    AclProtocol.ICMP -> "ICMP"
    AclProtocol.ICMPV6 -> "ICMPv6"
    else -> "?"
}

/**
 * 单条链的编辑块。
 *
 * 用 FormSection（轻量折叠）而不是再嵌一层 FormCard —— 链本身已经在
 * 「访问控制」这张卡里，嵌套玻璃卡会变成一摞浮块，视觉上也重。
 */
@Composable
private fun AclChainBlock(
    index: Int,
    chain: AclChain,
    langZh: Boolean,
    colors: AppColors,
    onChange: (AclChain) -> Unit,
    onDelete: () -> Unit,
) {
    val title = chain.name.ifBlank { T("未命名链", "Unnamed chain", langZh) }
    FormSection(
        title = "$title${if (chain.enabled) "" else T("（已停用）", " (disabled)", langZh)}",
        colors = colors,
        defaultExpanded = true,
    ) {
        // 危险提示：默认拒绝却没有一条启用的放行规则 —— 会把这个链的流量全拦掉
        if (chain.isDangerous) {
            Text(
                text = T(
                    "⚠ 默认拒绝且没有启用的放行规则 —— 这条链会拦掉所有流量，可能直接断网。",
                    "⚠ Default Drop with no enabled Allow rule — this chain blocks everything and may cut off connectivity.",
                    langZh
                ),
                color = colors.dangerText,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }

        HmTextField(
            value = chain.name,
            onValueChange = { onChange(chain.copy(name = it)) },
            label = T("链名称", "Chain name", langZh),
            placeholder = "protect",
            colors = colors
        )

        HmSegmented(
            label = T("链类型", "Chain type", langZh),
            options = AclChainType.selectable.map { it to chainTypeLabel(it, langZh) },
            selected = chain.chainType,
            onSelect = { onChange(chain.copy(chainType = it)) },
            colors = colors,
            modifier = Modifier.padding(top = 10.dp)
        )

        HmSegmented(
            label = T("无规则匹配时的动作", "Action when no rule matches", langZh),
            options = AclAction.selectable.map { it to actionLabel(it, langZh) },
            selected = chain.defaultAction,
            onSelect = { onChange(chain.copy(defaultAction = it)) },
            colors = colors,
            modifier = Modifier.padding(top = 10.dp)
        )

        HmTextField(
            value = chain.description,
            onValueChange = { onChange(chain.copy(description = it)) },
            label = T("描述（可选）", "Description (optional)", langZh),
            placeholder = "",
            colors = colors,
            modifier = Modifier.padding(top = 10.dp)
        )

        HmSwitch(
            checked = chain.enabled,
            onCheckedChange = { onChange(chain.copy(enabled = it)) },
            modifier = Modifier.padding(top = 6.dp)
        )
        Text(
            text = T("启用这条链", "Enable this chain", langZh),
            color = colors.textSecondary,
            fontSize = 12.sp
        )

        Spacer(Modifier.height(10.dp))

        // ── 规则列表 ──
        chain.rules.forEachIndexed { ruleIndex, rule ->
            AclRuleBlock(
                index = ruleIndex,
                rule = rule,
                langZh = langZh,
                colors = colors,
                onChange = { onChange(chain.replaceRule(ruleIndex, it)) },
                onDelete = { onChange(chain.removeRule(ruleIndex)) },
            )
        }

        HmTextButton(
            text = T("+ 添加规则", "+ Add rule", langZh),
            colors = colors,
            onClick = {
                onChange(
                    chain.copy(
                        rules = chain.rules + AclRule(
                            name = "rule-${chain.rules.size + 1}",
                        )
                    )
                )
            }
        )

        Spacer(Modifier.height(4.dp))
        HmTextButton(
            text = T("删除这条链", "Delete this chain", langZh),
            colors = colors,
            onClick = onDelete,
            danger = true
        )
    }
}

/**
 * 单条规则的编辑块。
 *
 * 字段分层：常用的（名称/动作/协议/源 IP/端口）直接展开，
 * 其余（优先级/目标 IP/源端口/限速/状态跟踪/组）收进「高级」。
 * 列表型字段用逗号分隔的文本框，比一堆 chip 输入在手机上更好操作。
 */
@Composable
private fun AclRuleBlock(
    index: Int,
    rule: AclRule,
    langZh: Boolean,
    colors: AppColors,
    onChange: (AclRule) -> Unit,
    onDelete: () -> Unit,
) {
    val title = rule.name.ifBlank { T("未命名规则", "Unnamed rule", langZh) }
    FormSection(
        title = T("规则 ${index + 1}", "Rule ${index + 1}", langZh) + " · $title",
        colors = colors,
        defaultExpanded = false,
    ) {
        HmTextField(
            value = rule.name,
            onValueChange = { onChange(rule.copy(name = it)) },
            label = T("规则名称", "Rule name", langZh),
            placeholder = "allow-lan",
            colors = colors
        )

        HmSegmented(
            label = T("动作", "Action", langZh),
            options = AclAction.selectable.map { it to actionLabel(it, langZh) },
            selected = rule.action,
            onSelect = { onChange(rule.copy(action = it)) },
            colors = colors,
            modifier = Modifier.padding(top = 10.dp)
        )

        HmSegmented(
            label = T("协议", "Protocol", langZh),
            options = AclProtocol.selectable.map { it to protocolLabel(it, langZh) },
            selected = rule.protocol,
            onSelect = { onChange(rule.copy(protocol = it)) },
            colors = colors,
            modifier = Modifier.padding(top = 10.dp)
        )

        HmTextField(
            value = joinCsv(rule.sourceIps),
            onValueChange = { onChange(rule.copy(sourceIps = splitCsv(it))) },
            label = T("源 IP / 网段", "Source IPs", langZh),
            placeholder = "10.144.144.0/24, 192.168.1.5/32",
            colors = colors,
            hint = T("逗号分隔，留空表示不限", "Comma separated; empty = any", langZh),
            modifier = Modifier.padding(top = 10.dp)
        )

        HmTextField(
            value = joinCsv(rule.ports),
            onValueChange = { onChange(rule.copy(ports = splitCsv(it))) },
            label = T("目标端口", "Destination ports", langZh),
            placeholder = "80, 443, 8000-8100",
            colors = colors,
            hint = T("支持单端口和范围，留空表示不限", "Single ports or ranges; empty = any", langZh),
            modifier = Modifier.padding(top = 10.dp)
        )

        // ── 高级 ──
        FormSection(
            title = T("高级选项", "Advanced", langZh),
            colors = colors,
            defaultExpanded = false,
        ) {
            HmTextField(
                value = if (rule.priority == 0) "" else rule.priority.toString(),
                onValueChange = { onChange(rule.copy(priority = it.toIntOrNull() ?: 0)) },
                label = T("优先级（0-65535，越大越优先）", "Priority (0-65535, higher wins)", langZh),
                placeholder = "0",
                colors = colors,
                singleLine = true
            )

            HmTextField(
                value = joinCsv(rule.destinationIps),
                onValueChange = { onChange(rule.copy(destinationIps = splitCsv(it))) },
                label = T("目标 IP / 网段", "Destination IPs", langZh),
                placeholder = "10.144.144.0/24",
                colors = colors,
                modifier = Modifier.padding(top = 10.dp)
            )

            HmTextField(
                value = joinCsv(rule.sourcePorts),
                onValueChange = { onChange(rule.copy(sourcePorts = splitCsv(it))) },
                label = T("源端口", "Source ports", langZh),
                placeholder = "",
                colors = colors,
                modifier = Modifier.padding(top = 10.dp)
            )

            HmTextField(
                value = rule.description,
                onValueChange = { onChange(rule.copy(description = it)) },
                label = T("描述", "Description", langZh),
                placeholder = "",
                colors = colors,
                modifier = Modifier.padding(top = 10.dp)
            )

            HmTextField(
                value = if (rule.rateLimit == 0) "" else rule.rateLimit.toString(),
                onValueChange = { onChange(rule.copy(rateLimit = it.toIntOrNull() ?: 0)) },
                label = T("限速（包/秒，0 = 不限）", "Rate limit (pps, 0 = off)", langZh),
                placeholder = "0",
                colors = colors,
                singleLine = true,
                modifier = Modifier.padding(top = 10.dp)
            )

            HmTextField(
                value = if (rule.burstLimit == 0) "" else rule.burstLimit.toString(),
                onValueChange = { onChange(rule.copy(burstLimit = it.toIntOrNull() ?: 0)) },
                label = T("突发允许量（0 = 不限）", "Burst allowance (0 = off)", langZh),
                placeholder = "0",
                colors = colors,
                singleLine = true,
                modifier = Modifier.padding(top = 10.dp)
            )

            HmToggle(
                label = T("状态跟踪 (stateful)", "Stateful", langZh),
                checked = rule.stateful,
                onCheckedChange = { onChange(rule.copy(stateful = it)) },
                hint = T(
                    "开启后已建立的连接不再逐包匹配规则",
                    "Established connections skip per-packet matching",
                    langZh
                ),
                colors = colors,
                modifier = Modifier.padding(top = 10.dp)
            )

            HmTextField(
                value = joinCsv(rule.sourceGroups),
                onValueChange = { onChange(rule.copy(sourceGroups = splitCsv(it))) },
                label = T("源组", "Source groups", langZh),
                placeholder = "",
                colors = colors,
                modifier = Modifier.padding(top = 10.dp)
            )

            HmTextField(
                value = joinCsv(rule.destinationGroups),
                onValueChange = { onChange(rule.copy(destinationGroups = splitCsv(it))) },
                label = T("目标组", "Destination groups", langZh),
                placeholder = "",
                colors = colors,
                modifier = Modifier.padding(top = 10.dp)
            )

            HmSwitch(
                checked = rule.enabled,
                onCheckedChange = { onChange(rule.copy(enabled = it)) },
                modifier = Modifier.padding(top = 6.dp)
            )
            Text(
                text = T("启用这条规则", "Enable this rule", langZh),
                color = colors.textSecondary,
                fontSize = 12.sp
            )
        }

        Spacer(Modifier.height(6.dp))
        HmTextButton(
            text = T("删除这条规则", "Delete this rule", langZh),
            colors = colors,
            onClick = onDelete,
            danger = true
        )
    }
}

/**
 * 玻璃风格的全宽文字按钮 —— 用于「+ 添加」「删除」这类操作。
 *
 * 没有复用 [NodeActionButton]：那个是 44dp 的图标按钮（节点列表的编辑/删除），
 * ACL 这里需要的是带文字的一行按钮，图标表达不了「+ 添加规则」这种语义。
 */
@Composable
private fun HmTextButton(
    text: String,
    colors: AppColors,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = LocalConfigEditable.current,
    danger: Boolean = false,
) {
    val shape = remember { glassShape(GlassRadius.sm) }
    val glass = glassColors()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .glassSurface(radius = GlassRadius.sm, shape = shape, intensity = 0.4f)
            .glassPress(enabled = enabled, onClick = onClick)
            .padding(vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = when {
                !enabled -> colors.textTertiary
                danger -> colors.dangerText
                else -> glass.accent
            },
            fontSize = 13.sp,
            maxLines = 1
        )
    }
}

@Composable
private fun PortalStatusBlock(
    info: PortalInfo?,
    loaded: Boolean,
    instanceRunning: Boolean,
    onReload: () -> Unit,
    langZh: Boolean,
    colors: AppColors
) {
    val list = info?.clients.orEmpty()
    val online = info?.onlineCount ?: 0

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = when {
                    !loaded -> T("读取门户状态…", "Reading portal status…", langZh)
                    info != null ->
                        T("在线 $online / 共 ${list.size}", "$online online / ${list.size} total", langZh)
                    // 实例没跑：这时候 RPC 失败是预期行为
                    !instanceRunning -> T(
                        "实例未运行 —— 启动后可查看在线情况和导出客户端配置",
                        "Instance not running — start it to see clients and export configs",
                        langZh
                    )
                    // 实例在跑却读不到：是 RPC 层出错，不能骗用户说「未运行」
                    else -> T(
                        "读取失败（实例在运行）—— 点右侧刷新重试，或到日志页查看 RPC 错误",
                        "Read failed while the instance is running — retry with the reload button, or check the RPC error in Logs",
                        langZh
                    )
                },
                color = colors.textTertiary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.Outlined.Refresh,
                contentDescription = T("重新读取", "Reload", langZh),
                tint = colors.textTertiary,
                modifier = Modifier
                    .size(20.dp)
                    .clip(glassShape(GlassRadius.sm))
                    .clickable { onReload() }
            )
        }
        for (c in list) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .background(
                            when (c.state) {
                                "online" -> colors.accent
                                "error" -> colors.dangerText
                                "connecting" -> colors.textSecondary
                                else -> colors.textTertiary
                            },
                            CircleShape
                        )
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = buildString {
                        append(c.name)
                        if (c.virtualIp.isNotEmpty()) append("  ").append(c.virtualIp)
                        if (c.endpoint.isNotEmpty()) append("  ← ").append(c.endpoint)
                        if (c.error.isNotEmpty()) append("  (").append(c.error).append(")")
                    },
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1
                )
            }
        }
        if (list.any { it.clientConfig.isNotBlank() }) {
            Text(
                text = T(
                    "客户端行的复制 / 导出按钮已就绪 —— 存成 .conf 后在另一台设备的 WireGuard App 里「从文件导入」。Endpoint 要能从外网访问本机门户端口。",
                    "Copy / export buttons are ready on each client row — save the .conf and import it in WireGuard on the other device. The Endpoint must be reachable from outside.",
                    langZh
                ),
                color = colors.textTertiary,
                fontSize = 12.sp,
                lineHeight = 15.sp,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

/**
 * ACL 规则的命中统计 —— 哪条规则生效了、拦了多少包。
 *
 * 配了 ACL 却不知道有没有起作用是最容易出事的场景（规则写反可能把自己锁死），
 * 这里直接给出每条规则的命中次数。同样只在进入组合时拉一次。
 */
@Composable
private fun AclStatsBlock(langZh: Boolean, colors: AppColors) {
    var stats by remember { mutableStateOf<AclStats?>(null) }
    var loaded by remember { mutableStateOf(false) }

    var reloadKey by remember { mutableStateOf(0) }
    LaunchedEffect(reloadKey) {
        loaded = false
        stats = withContext(Dispatchers.IO) {
            runCatching { EasyTierManager.getInstance().requestAclStats() }.getOrNull()
        }
        loaded = true
    }

    val rules = stats?.rules.orEmpty()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (!loaded) {
                    T("读取 ACL 统计…", "Reading ACL stats…", langZh)
                } else if (stats == null) {
                    T("ACL 统计不可用（服务未运行）", "ACL stats unavailable", langZh)
                } else {
                    T("规则命中（共 ${rules.size} 条）", "Rule hits (${rules.size} rules)", langZh)
                },
                color = colors.textTertiary,
                fontSize = 12.sp,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.Outlined.Refresh,
                contentDescription = T("重新读取", "Reload", langZh),
                tint = colors.textTertiary,
                modifier = Modifier
                    .size(18.dp)
                    .clip(glassShape(GlassRadius.sm))
                    .clickable { reloadKey++ }
            )
        }
        for (r in rules) {
            Text(
                text = "${r.action}  ${r.name}  →  ${r.packets} pkts / ${formatStatBytes(r.bytes)}",
                color = if (r.action == "Drop") colors.dangerText else colors.textSecondary,
                fontSize = 12.sp,
                maxLines = 1
            )
        }
    }
}

/** 字节数转人读格式（ACL 统计用，和主界面的速率格式分开避免耦合）。 */
private fun formatStatBytes(b: Long): String = when {
    b >= 1_073_741_824L -> "%.1f GB".format(b / 1_073_741_824.0)
    b >= 1_048_576L -> "%.1f MB".format(b / 1_048_576.0)
    b >= 1024L -> "%.1f KB".format(b / 1024.0)
    else -> "$b B"
}
