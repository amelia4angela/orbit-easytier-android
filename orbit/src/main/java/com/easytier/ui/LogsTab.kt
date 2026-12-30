package com.easytier.ui

import com.easytier.ui.glass.components.glassPress
import com.easytier.ui.glass.GlassMotion
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.AppLogger
import com.easytier.RuntimeTuning
import com.easytier.net.DiagCategory
import com.easytier.ui.glass.orbitGlassCard
import com.easytier.ui.logs.LogEntry
import com.easytier.ui.logs.LogLevel
import com.easytier.ui.logs.isProblemCategory
import com.easytier.ui.logs.titleEn
import com.easytier.ui.logs.titleZh
import com.easytier.ui.theme.AppColors
import com.easytier.ui.theme.currentColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.easytier.ui.glass.GlassTier
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandMore
import com.easytier.ui.glass.glassShape
import com.easytier.ui.glass.GlassRadius

/**
 * 日志页面（EasyTier Next 阶段 B + 性能重构）。
 *
 * 数据来源全部是**既有的真实数据**，没有任何伪造：
 *  - 日志正文：`AppLogger.getLogs()`，格式 `HH:mm:ss.SSS L/TAG: msg`
 *  - 结构化字段：`LogEntry.parse` 正则解析，解析不出来标 UNKNOWN（不猜）
 *  - 诊断分类：只认 `NetworkDiagnostics` 真正写入的 `[CATEGORY]` 标记
 *  - 问题判定：照抄 `NetworkDiagnostics.isProblem` 的分类集合
 *
 * ## 性能设计（改这个文件前先读这段）
 *
 * 1. **解析与筛选全部在 `Dispatchers.Default`**：`produceState` 内 `withContext`，
 *    主线程只接收最终 `List`。旧实现把 `LogEntry.parse` 放在 `remember(rawText)` 里，
 *    等于每 2 秒在主线程跑一遍全量正则。
 * 2. **`LazyColumn` 而非单个 `Text`**：旧实现把全部日志 `joinToString` 塞进一个
 *    `Text`，每次重组都要重新 measure/layout 整块文本（带堆栈时几万字符）。
 *    现在每条日志是独立 item，只渲染可见区域。
 * 3. **稳定 key** 沿用 LogEntry.stableKey，展开和已读位置不依赖筛选后的行号。
 * 4. **日志行不套玻璃**：列表只保留固定容器背景，行内仅切换展开底色和内容高度。
 * 5. **自动滚动用「是否在底部」判断**，不依赖 `filtered.size`：旧写法在日志达到
 *    缓冲上限（100 条）后 size 恒定，`LaunchedEffect` 永不重启 → 自动滚动直接失效。
 *    现在用 `!listState.canScrollForward` 判断真实滚动位置。
 * 6. **单条渲染长度上限** [COLLAPSED_CHARS]：异常堆栈可能几百字符，默认折叠、
 *    点击展开 —— 避免超长 item 拖慢整屏。
 *
 * 采集本身**不依赖本页面**（`AppLogger` 是全局单例，`d/i/w/e` 由业务代码直接写入），
 * 页面退出只是停止轮询，日志照常累积。
 */
@Composable
internal fun LogsTab(langZh: Boolean) {
    val motion = LocalOrbitMotion.current
    // 顶部信息卡（统计/搜索/筛选/操作）默认折叠：日志页主体是列表，
    // 那一整块常驻会把列表挤到很短。
    var metaExpanded by remember { mutableStateOf(false) }
    val colors = currentColors()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    // Cancel an in-flight animated scroll if the motion policy changes.
    val scope = key(motion) { rememberCoroutineScope() }

    var collectionOn by remember { mutableStateOf(AppLogger.enabled) }
    var rawText by remember { mutableStateOf(if (AppLogger.enabled) AppLogger.getLogs() else "") }
    var paused by remember { mutableStateOf(false) }

    // 轮询：暂停时只同步采集开关状态，不刷新正文（用户正在看历史）
    LaunchedEffect(paused) {
        while (true) {
            collectionOn = AppLogger.enabled
            if (!paused && collectionOn) rawText = AppLogger.getLogs()
            delay(RuntimeTuning.logsRefreshMs)
        }
    }

    // 解析（后台线程）
    val entries by produceState(initialValue = emptyList<LogEntry>(), rawText) {
        value = if (rawText.isEmpty()) emptyList()
        else withContext(Dispatchers.Default) { LogEntry.parse(rawText) }
    }

    var query by remember { mutableStateOf("") }
    var activeLevels by remember {
        mutableStateOf(setOf(LogLevel.DEBUG, LogLevel.INFO, LogLevel.WARN, LogLevel.ERROR))
    }
    var showDiagOnly by remember { mutableStateOf(false) }
    var autoScroll by remember { mutableStateOf(true) }
    var expandedKey by remember { mutableStateOf<String?>(null) }

    // 筛选（后台线程）
    val filterId = remember(query, activeLevels, showDiagOnly) { Any() }
    val result by produceState(initialValue = filterId to entries, entries, filterId) {
        value = withContext(Dispatchers.Default) {
            filterId to entries.filter { e ->
                e.level in activeLevels &&
                    (!showDiagOnly || e.diagCategory != null) &&
                    (query.isBlank() || e.raw.contains(query, ignoreCase = true))
            }
        }
    }
    val filtered = result.second

    // 等级计数（INFO / WARN / ERROR 数量统计）
    val levelCounts = remember(entries) { entries.groupingBy { it.level }.eachCount() }

    // 诊断摘要：只统计真实出现过的分类
    val diagCounts: Map<DiagCategory, Int> = remember(entries) {
        entries.mapNotNull { it.diagCategory }.groupingBy { it }.eachCount()
    }
    val problemCount = remember(entries) {
        entries.count { it.diagCategory?.isProblemCategory() == true }
    }

    // 列表状态 + 是否在底部（derivedStateOf 让滚动不触发整页重组）
    val listState = rememberLazyListState()
    val isAtBottom by remember { derivedStateOf { !listState.canScrollForward } }

    // 新日志提示：不在底部时累计「上次看到之后新增多少条」
    val tail = filtered.lastOrNull()?.stableKey
    // Reset the anchor when the background filter actually publishes its new result.
    var seenKey by remember(result.first) { mutableStateOf(tail) }
    val pendingNew = remember(filtered, seenKey) {
        pendingLogCount(filtered, seenKey)
    }
    LaunchedEffect(tail, filtered.size, autoScroll) {
        if (autoScroll && !listState.canScrollForward && filtered.isNotEmpty()) {
            listState.scrollToItem(filtered.lastIndex)
        }
    }
    LaunchedEffect(isAtBottom, tail) {
        if (isAtBottom || tail == null || seenKey == null) seenKey = tail
    }
    var copyCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(copyCount) {
        if (copyCount != 0) {
            delay(GlassMotion.ResultHold)
            copyCount = 0
        }
    }

    // 导出走 SAF：不需要存储权限，API 23 可用
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(filtered.joinToString("\n") { it.raw }.toByteArray())
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            // ── 顶部信息卡（玻璃：统计 / 搜索 / 筛选 / 操作）──
            Box(modifier = Modifier.fillMaxWidth().orbitGlassCard(tier = GlassTier.SECONDARY).padding(14.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // 标题 + 运行状态 —— 整行即折叠开关。
                    // 搜索框 / 筛选 / 统计 / 操作全部收进展开区：日志量大的时候
                    // 顶部那一整块常驻很占地方，而它们并非常看的信息。
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(glassShape(GlassRadius.sm))
                            .glassPress(pressScale = GlassMotion.RowScale) { metaExpanded = !metaExpanded }
                            .heightIn(min = 32.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            !collectionOn -> colors.textTertiary
                                            paused -> colors.statusWarn
                                            else -> colors.statusGood
                                        }
                                    )
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                T("运行日志", "Runtime Logs", langZh),
                                color = colors.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // 运行状态常显：折叠时也要能一眼看出是实时/暂停/已关闭
                            Text(
                                when {
                                    !collectionOn -> T("采集已关闭", "Collection off", langZh)
                                    paused -> T("已暂停", "Paused", langZh)
                                    else -> T("实时", "Live", langZh)
                                },
                                color = when {
                                    !collectionOn -> colors.textTertiary
                                    paused -> colors.statusWarn
                                    else -> colors.statusGood
                                },
                                fontSize = 11.sp
                            )
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                imageVector = Icons.Outlined.ExpandMore,
                                contentDescription = if (metaExpanded) {
                                    T("收起", "Collapse", langZh)
                                } else {
                                    T("展开", "Expand", langZh)
                                },
                                tint = colors.textTertiary,
                                modifier = Modifier.size(18.dp).expansionArrow(metaExpanded)
                            )
                        }
                    }

                    OrbitExpandableContent(metaExpanded, spacing = 10.dp) {
                    if (!collectionOn) {
                        Text(
                            T(
                                "日志收集已关闭，请到「设置 → 常规」开启",
                                "Log collection is off — enable it in Settings → General",
                                langZh
                            ),
                            color = colors.textTertiary, fontSize = 12.sp
                        )
                    } else {
                        // 等级计数
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            LevelBadge("INFO", levelCounts[LogLevel.INFO] ?: 0, colors.accent)
                            LevelBadge("WARN", levelCounts[LogLevel.WARN] ?: 0, colors.statusWarn)
                            LevelBadge("ERROR", levelCounts[LogLevel.ERROR] ?: 0, colors.statusBad)
                            if (problemCount > 0) {
                                LevelBadge(
                                    if (langZh) "诊断" else "DIAG",
                                    problemCount,
                                    colors.statusWarn
                                )
                            }
                        }

                        // 搜索
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = {
                                Text(
                                    T("搜索标签或内容", "Search tag or message", langZh),
                                    color = colors.textTertiary, fontSize = 12.sp
                                )
                            },
                            singleLine = true,
                            textStyle = TextStyle(fontSize = 12.sp, color = colors.textPrimary),
                            shape = RoundedCornerShape(9.dp)
                        )

                        // 等级筛选
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            LogLevel.entries.filter { it != LogLevel.UNKNOWN }.forEach { lv ->
                                val on = lv in activeLevels
                                val levelFill = motionColor(if (on) colors.accentContainer else Color.Transparent)
                                FilterChip(
                                    selected = on,
                                    onClick = {
                                        activeLevels = if (on) activeLevels - lv else activeLevels + lv
                                    },
                                    label = {
                                        Text(
                                            "${lv.letter} ${if (langZh) lv.labelZh else lv.labelEn}",
                                            fontSize = 11.sp
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = levelFill,
                                        selectedContainerColor = levelFill,
                                        selectedLabelColor = colors.accent
                                    )
                                )
                            }
                            val diagFill = motionColor(if (showDiagOnly) colors.accentContainer else Color.Transparent)
                            FilterChip(
                                selected = showDiagOnly,
                                onClick = { showDiagOnly = !showDiagOnly },
                                label = { Text(T("仅诊断", "Diag only", langZh), fontSize = 11.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = diagFill,
                                    selectedContainerColor = diagFill,
                                    selectedLabelColor = colors.accent
                                )
                            )
                        }

                        // 操作行：暂停 / 跟随 / 复制 / 导出 / 清空
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = { paused = !paused }) {
                                Crossfade(paused, animationSpec = motionSpec(tween(GlassMotion.ShortFade, easing = HarmonyEasing))) { stopped ->
                                    Text(
                                        if (stopped) T("继续", "Resume", langZh) else T("暂停", "Pause", langZh),
                                        fontSize = 12.sp,
                                        color = if (stopped) colors.statusWarn else colors.accent
                                    )
                                }
                            }
                            TextButton(onClick = { autoScroll = !autoScroll }) {
                                Text(
                                    if (autoScroll) T("跟随开", "Follow on", langZh)
                                    else T("跟随关", "Follow off", langZh),
                                    fontSize = 12.sp,
                                    color = motionColor(if (autoScroll) colors.accent else colors.textTertiary)
                                )
                            }
                            TextButton(onClick = {
                                clipboard.setText(
                                    AnnotatedString(filtered.joinToString("\n") { it.raw })
                                )
                                copyCount++
                            }) {
                                Crossfade(copyCount != 0, animationSpec = motionSpec(GlassMotion.quickEase())) { copied ->
                                    Text(if (copied) T("已复制", "Copied", langZh) else T("复制", "Copy", langZh),
                                        fontSize = 12.sp, color = colors.accent)
                                }
                            }
                            TextButton(onClick = { exportLauncher.launch("orbit-logs.txt") }) {
                                Text(T("导出", "Export", langZh), fontSize = 12.sp, color = colors.accent)
                            }
                            TextButton(onClick = {
                                AppLogger.clear(); rawText = ""; seenKey = null; expandedKey = null
                            }) {
                                Text(T("清空", "Clear", langZh), fontSize = 12.sp, color = colors.statusBad)
                            }
                        }

                        // 诊断摘要（仅在真有诊断事件时出现）
                        if (diagCounts.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                DiagCategory.entries
                                    .filter { diagCounts.containsKey(it) }
                                    .forEach { cat ->
                                        val count = diagCounts.getValue(cat)
                                        val problem = cat.isProblemCategory()
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                if (langZh) cat.titleZh() else cat.titleEn(),
                                                color = if (problem) colors.statusWarn
                                                else colors.textSecondary,
                                                fontSize = 11.sp
                                            )
                                            Text(
                                                "×$count",
                                                color = if (problem) colors.statusWarn
                                                else colors.textTertiary,
                                                fontSize = 11.sp
                                            )
                                        }
                                    }
                            }
                        }
                    }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // ── 日志列表（LazyColumn，实色背景，不加玻璃）──
            // 日志容器也走统一玻璃（此前为了滚动性能改成 surfaceDim 实色，
            // 但和其余卡片不一致；LazyColumn 只渲染可见项，玻璃卡是固定高度，
            // 不会随内容增长，性能影响可接受）。
            val listModifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                // SUBTLE = Clear（最薄、几乎透明）压在日志正文下面时，文字对比度不够。
                // 提到 SECONDARY = Regular，填充更实，日志可读性优先于通透感。
                .orbitGlassCard(tier = GlassTier.SECONDARY)

            if (!collectionOn || filtered.isEmpty()) {
                Box(modifier = listModifier, contentAlignment = Alignment.Center) {
                    val message = when {
                        !collectionOn -> T("日志采集已关闭", "Collection is off", langZh)
                        entries.isEmpty() -> T("暂无日志", "No logs yet", langZh)
                        else -> T("没有符合条件的日志", "No matching logs", langZh)
                    }
                    Text(message, modifier = Modifier.resultFade(message),
                        color = colors.textTertiary, fontSize = 13.sp)
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = listModifier,
                    contentPadding = PaddingValues(
                        start = 8.dp,
                        end = 8.dp,
                        top = 6.dp,
                        bottom = liquidGlassNavBarBottomPadding()
                    ),
                    verticalArrangement = Arrangement.spacedBy(1.dp)
                ) {
                    itemsIndexed(
                        items = filtered,
                        // 用内容的稳定 key，不用 index —— 环形缓冲丢头部后 index 会整体前移，
                        // 用 index 会让全列表 key 失效（见 LogEntry.stableKey 的说明）。
                        key = { _, entry -> entry.stableKey }
                    ) { _, entry ->
                        LogRow(
                            entry = entry,
                            expanded = expandedKey == entry.stableKey,
                            langZh = langZh,
                            colors = colors,
                            onClick = {
                                expandedKey = if (expandedKey == entry.stableKey) null else entry.stableKey
                            }
                        )
                    }
                }
            }
        }

        // ── 新日志浮标：不在底部时出现，点击跳到底部 ──
        val showBadge = pendingNew > 0 && !isAtBottom && collectionOn
        val rise = with(LocalDensity.current) { 10.dp.roundToPx() }
        val enter = when (motion) {
            OrbitMotionMode.Full -> fadeIn(tween(GlassMotion.Icon, easing = HarmonyEasing)) +
                slideInVertically(tween(GlassMotion.Detail, easing = HarmonyEasing)) { rise } +
                scaleIn(tween(GlassMotion.Detail, easing = HarmonyEasing), initialScale = 0.96f)
            OrbitMotionMode.Reduced -> fadeIn(tween(100, easing = HarmonyEasing))
            OrbitMotionMode.Off -> EnterTransition.None
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = showBadge,
            modifier = Modifier.align(Alignment.BottomCenter)
                .padding(bottom = liquidGlassNavBarBottomPadding() + 8.dp),
            enter = enter,
            exit = if (motion == OrbitMotionMode.Off) ExitTransition.None
                else fadeOut(tween(GlassMotion.ShortFade, easing = HarmonyEasing))
        ) {
            var count by remember { mutableIntStateOf(pendingNew) }
            LaunchedEffect(pendingNew) { if (pendingNew > 0) count = pendingNew }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(colors.accent)
                    .clickable(enabled = showBadge) {
                        seenKey = tail
                        scope.launch {
                            if (motion == OrbitMotionMode.Full) listState.animateScrollToItem(filtered.lastIndex)
                            else listState.scrollToItem(filtered.lastIndex)
                        }
                    }
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Text(
                    T("↓ 有 $count 条新日志", "↓ $count new", langZh),
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

/** 单条日志：时间 / 等级 / 来源 + 内容（超长折叠，点击展开）。 */
@Composable
private fun LogRow(
    entry: LogEntry,
    expanded: Boolean,
    langZh: Boolean,
    colors: AppColors,
    onClick: () -> Unit
) {
    val levelColor = when (entry.level) {
        LogLevel.ERROR -> colors.statusBad
        LogLevel.WARN -> colors.statusWarn
        LogLevel.INFO -> colors.accent
        else -> colors.textTertiary
    }
    val truncated = entry.message.length > COLLAPSED_CHARS
    val body = if (expanded || !truncated) entry.message else entry.message.take(COLLAPSED_CHARS) + "…"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(motionColor(if (expanded) colors.surface else Color.Transparent))
            .then(
                if (truncated && entry.message.length <= 2048 && LocalOrbitMotion.current == OrbitMotionMode.Full)
                    Modifier.animateContentSize(tween(GlassMotion.Detail, easing = HarmonyEasing))
                else Modifier
            )
            .clickable { onClick() }
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                entry.time.ifBlank { "--:--:--" },
                color = colors.textTertiary,
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace
            )
            Spacer(Modifier.width(5.dp))
            Text(
                entry.level.letter,
                color = levelColor,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            if (entry.tag.isNotBlank()) {
                Spacer(Modifier.width(5.dp))
                Text(
                    entry.tag,
                    color = colors.textSecondary,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1
                )
            }
        }
        Text(
            body,
            color = if (entry.level == LogLevel.ERROR) colors.statusBad else colors.textSecondary,
            fontSize = 10.sp,
            lineHeight = 14.sp,
            fontFamily = FontFamily.Monospace
        )
        if (!expanded && truncated) {
            Text(
                T("展开", "Expand", langZh),
                color = colors.accent,
                fontSize = 9.sp
            )
        }
    }
}

/** 等级计数徽标。 */
@Composable
private fun LevelBadge(label: String, count: Int, color: Color) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = color, fontSize = 9.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.width(4.dp))
        Text("$count", color = color, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}

/** 折叠态下单条日志的最大字符数（异常堆栈很容易超）。 */
private const val COLLAPSED_CHARS = 160

/** A missing anchor has rolled out of the buffer. Only count entries still available to read. */
internal fun pendingLogCount(filtered: List<LogEntry>, seenKey: String?): Int {
    if (seenKey == null) return 0
    return filtered.lastIndex - filtered.indexOfLast { it.stableKey == seenKey }
}
