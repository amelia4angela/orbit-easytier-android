package com.easytier.ui

import androidx.compose.foundation.background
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.AppLogger
import com.easytier.RuntimeTuning
import com.easytier.ui.glass.components.glassCard
import com.easytier.ui.theme.currentColors
import kotlinx.coroutines.delay

/**
 * 日志 Tab（从 `MainScreen.kt` 拆出，EasyTier Next 阶段 A-2 架构地基）。
 *
 * 行为、刷新节奏、玻璃材质、文案一字未改 —— 只是搬了个文件。
 * 可见性从 `private` 提到 `internal`，供 `MainScreen` 的路由继续调用。
 *
 * 下一阶段（B）会在这里加：等级筛选 / 搜索 / 复制 / 导出 / 诊断摘要。
 */
@Composable
internal fun LogsTab(langZh: Boolean) {
    val colors = currentColors()
    var collectionOn by remember { mutableStateOf(AppLogger.enabled) }
    var logs by remember { mutableStateOf(if (collectionOn) AppLogger.getLogs() else "") }
    LaunchedEffect(Unit) {
        while (true) {
            collectionOn = AppLogger.enabled
            logs = if (collectionOn) AppLogger.getLogs() else ""
            // 内存限制「严格」档把刷新从 2s 放慢到 5s
            delay(RuntimeTuning.logsRefreshMs)
        }
    }
    val scroll = rememberScrollState()
    LaunchedEffect(logs) { scroll.animateScrollTo(scroll.maxValue) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .verticalScroll(scroll)
            .padding(bottom = liquidGlassNavBarBottomPadding()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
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
                    if (collectionOn) T("自动刷新", "Auto-refresh", langZh)
                    else T("已关闭", "Off", langZh),
                    color = colors.textTertiary, fontSize = 11.sp
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                // 日志面板：内容卡玻璃材质（等宽字号密集，保持高强度可读填充）
                .glassCard(radius = 12.dp)
                .padding(12.dp)
        ) {
            when {
                !collectionOn -> Text(
                    T(
                        "日志收集已关闭，请到「设置 → 常规」开启",
                        "Log collection is off — enable it in Settings → General",
                        langZh
                    ),
                    color = colors.textTertiary,
                    fontSize = 13.sp
                )
                logs.isEmpty() -> Text(
                    T("暂无日志", "No logs yet", langZh),
                    color = colors.textTertiary,
                    fontSize = 13.sp
                )
                else -> Text(
                    text = logs,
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
