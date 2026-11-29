package com.easytier.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.easytier.ui.theme.currentColors
import kotlinx.coroutines.delay

/**
 * 日志页面（EasyTier Next 阶段 B）。
 *
 * 数据来源全部是**既有的真实数据**，没有任何伪造：
 *  - 日志正文：`AppLogger.getLogs()`，格式 `HH:mm:ss.SSS L/TAG: msg`
 *  - 结构化字段：`LogEntry.parse` 正则解析，解析不出来标 UNKNOWN（不猜）
 *  - 诊断分类：只认 `NetworkDiagnostics` 真正写入的 `[CATEGORY]` 标记
 *  - 问题判定：照抄 `NetworkDiagnostics.isProblem` 的分类集合
 *
 * 功能：等级筛选 / 关键字搜索 / 诊断摘要 / 复制 / 导出 / 自动滚动 / 清空。
 * 刷新节奏沿用 RuntimeTuning（内存限制严格档会放慢），与旧版行为一致。
 */
@Composable
internal fun LogsTab(langZh: Boolean) {
    val colors = currentColors()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var collectionOn by remember { mutableStateOf(AppLogger.enabled) }
    var rawText by remember { mutableStateOf(if (collectionOn) AppLogger.getLogs() else "") }

    LaunchedEffect(Unit) {
        while (true) {
            collectionOn = AppLogger.enabled
            rawText = if (collectionOn) AppLogger.getLogs() else ""
            // 内存限制「严格」档把刷新从 2s 放慢到 5s
            delay(RuntimeTuning.logsRefreshMs)
        }
    }

    val entries = remember(rawText) { LogEntry.parse(rawText) }

    var query by remember { mutableStateOf("") }
    var activeLevels by remember {
        mutableStateOf(setOf(LogLevel.DEBUG, LogLevel.INFO, LogLevel.WARN, LogLevel.ERROR))
    }
    var autoScroll by remember { mutableStateOf(true) }
    var showDiagOnly by remember { mutableStateOf(false) }

    val filtered = remember(entries, query, activeLevels, showDiagOnly) {
        entries.filter { e ->
            e.level in activeLevels &&
                (!showDiagOnly || e.diagCategory != null) &&
                (query.isBlank() || e.raw.contains(query, ignoreCase = true))
        }
    }

    // 诊断摘要：只统计真实出现过的分类，没出现就不显示
    val diagCounts: Map<DiagCategory, Int> = remember(entries) {
        entries.mapNotNull { it.diagCategory }.groupingBy { it }.eachCount()
    }
    val problemCount = remember(entries) {
        entries.count { it.diagCategory?.isProblemCategory() == true }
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

    val scroll = rememberScrollState()
    LaunchedEffect(filtered.size, autoScroll) {
        if (autoScroll) scroll.animateScrollTo(scroll.maxValue)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .verticalScroll(scroll)
            .padding(bottom = liquidGlassNavBarBottomPadding()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 标题
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                T("运行日志", "Runtime Logs", langZh),
                color = colors.textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (collectionOn) colors.statusGood else colors.textTertiary)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    if (collectionOn) T("${entries.size} 条", "${entries.size} lines", langZh)
                    else T("已关闭", "Off", langZh),
                    color = colors.textTertiary, fontSize = 11.sp
                )
            }
        }

        if (!collectionOn) {
            Box(
                Modifier.fillMaxWidth().orbitGlassCard(radius = 12.dp).padding(16.dp)
            ) {
                Text(
                    T(
                        "日志收集已关闭，请到「设置 → 常规」开启",
                        "Log collection is off — enable it in Settings → General",
                        langZh
                    ),
                    color = colors.textTertiary, fontSize = 13.sp
                )
            }
            Spacer(Modifier.height(80.dp))
            return@Column
        }

        // 诊断摘要：仅在真的有诊断事件时出现
        if (diagCounts.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().orbitGlassCard(radius = 12.dp).padding(14.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            T("诊断摘要", "Diagnostics", langZh),
                            color = colors.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            if (problemCount > 0) T("$problemCount 个问题", "$problemCount issues", langZh)
                            else T("未发现异常", "No issues", langZh),
                            color = if (problemCount > 0) colors.statusWarn else colors.statusGood,
                            fontSize = 11.sp
                        )
                    }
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
                                    color = if (problem) colors.statusWarn else colors.textSecondary,
                                    fontSize = 12.sp
                                )
                                Text(
                                    "×$count",
                                    color = if (problem) colors.statusWarn else colors.textTertiary,
                                    fontSize = 12.sp
                                )
                            }
                        }
                }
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
                    color = colors.textTertiary, fontSize = 13.sp
                )
            },
            singleLine = true,
            textStyle = TextStyle(fontSize = 13.sp, color = colors.textPrimary),
            shape = RoundedCornerShape(10.dp)
        )

        // 等级筛选
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            LogLevel.entries.filter { it != LogLevel.UNKNOWN }.forEach { lv ->
                val on = lv in activeLevels
                FilterChip(
                    selected = on,
                    onClick = { activeLevels = if (on) activeLevels - lv else activeLevels + lv },
                    label = {
                        Text(
                            "${lv.letter} ${if (langZh) lv.labelZh else lv.labelEn}",
                            fontSize = 11.sp
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = colors.accentContainer,
                        selectedLabelColor = colors.accent
                    )
                )
            }
            FilterChip(
                selected = showDiagOnly,
                onClick = { showDiagOnly = !showDiagOnly },
                label = { Text(T("仅诊断", "Diag only", langZh), fontSize = 11.sp) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = colors.accentContainer,
                    selectedLabelColor = colors.accent
                )
            )
        }

        // 操作行
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = {
                clipboard.setText(AnnotatedString(filtered.joinToString("\n") { it.raw }))
            }) {
                Text(T("复制", "Copy", langZh), fontSize = 12.sp, color = colors.accent)
            }
            TextButton(onClick = { exportLauncher.launch("orbit-logs.txt") }) {
                Text(T("导出", "Export", langZh), fontSize = 12.sp, color = colors.accent)
            }
            TextButton(onClick = { autoScroll = !autoScroll }) {
                Text(
                    if (autoScroll) T("自动滚动 开", "Auto-scroll on", langZh)
                    else T("自动滚动 关", "Auto-scroll off", langZh),
                    fontSize = 12.sp,
                    color = if (autoScroll) colors.accent else colors.textTertiary
                )
            }
            TextButton(onClick = { AppLogger.clear(); rawText = "" }) {
                Text(T("清空", "Clear", langZh), fontSize = 12.sp, color = colors.statusBad)
            }
        }

        // 日志正文
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .orbitGlassCard(radius = 12.dp)
                .padding(12.dp)
        ) {
            when {
                entries.isEmpty() -> Text(
                    T("暂无日志", "No logs yet", langZh),
                    color = colors.textTertiary, fontSize = 13.sp
                )
                filtered.isEmpty() -> Text(
                    T("没有符合条件的日志", "No matching logs", langZh),
                    color = colors.textTertiary, fontSize = 13.sp
                )
                else -> Text(
                    text = filtered.joinToString("\n") { it.raw },
                    color = colors.textSecondary,
                    fontSize = 10.sp,
                    lineHeight = 15.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        Spacer(Modifier.height(80.dp))
    }
}
