package com.easytier.ui

import com.easytier.ui.glass.GlassMotion
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.List
import androidx.compose.material.icons.automirrored.outlined.Subject
import androidx.compose.material.icons.automirrored.rounded.Subject
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.easytier.AppLogger
import com.easytier.ui.glass.GlassRadius
import com.easytier.ui.glass.GlassSize
import com.easytier.ui.glass.GlassTheme
import com.easytier.ui.glass.LocalGlassBoost
import com.easytier.ui.glass.components.GlassSurface
import com.easytier.ui.glass.orbitGlassCard
import com.easytier.ui.glass.components.glassPress
import com.easytier.ui.glass.effects.GlassSky
import com.easytier.ui.glass.effects.glassSurface
import com.easytier.ui.glass.glassColors
import com.easytier.ui.glass.glassShape
import com.easytier.ui.glass.rememberGlassLevel
import com.easytier.ui.theme.*
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import com.easytier.ui.glass.GlassTier
import com.easytier.ui.glass.components.GlassDialog
import androidx.compose.material.icons.outlined.ExpandMore

/**
 * 配置 Tab（从 MainScreen.kt 拆出，EasyTier Next 阶段 A-2）。
 * 行为零改动：字段锁定逻辑（RUNNING/NO_TUN/STARTING）、3 秒防抖自动保存、
 * 运行中提示、配置管理栏全部原样。阶段 C 会重构成分组折叠结构。
 */

@Composable
internal fun ConfigTab(
    config: ConfigState,
    onConfigChange: (ConfigState) -> Unit,
    currentConfigName: String,
    langZh: Boolean,
    connectionStatus: ConnectionStatus,
    onConfigNameClick: () -> Unit,
    onSaveConfig: () -> Unit,
    onAutoSaveConfig: () -> Unit,
    onManageConfigs: () -> Unit,
    onImportToml: () -> Unit,
    onExportToml: () -> Unit,
    onDeleteConfig: () -> Unit,
    onLaunchConfigEditor: () -> Unit,
    onApplyConfig: () -> Unit,
    onStopService: () -> Unit
) {
    val colors = currentColors()
    val glass = glassColors()
    val scrollState = rememberScrollState()
    var saved by remember(currentConfigName) { mutableStateOf(false) }
    var hasUnsaved by remember { mutableStateOf(false) }
    var lastConfig by remember { mutableStateOf(config) }
    // 阶段 C：次要操作（管理/编辑器/删除）收进「更多」菜单后的展开状态
    var showMoreMenu by remember { mutableStateOf(false) }
    // 删除配置的二次确认（危险操作不当场执行）
    var showDeleteConfirm by remember { mutableStateOf(false) }

    // 运行中 / 启动中：配置字段全部锁定。NO_TUN 也是「内核在跑、只是没建 TUN」，
    // 同样属于运行态，一起锁。
    val running = connectionStatus == ConnectionStatus.RUNNING ||
            connectionStatus == ConnectionStatus.NO_TUN
    val starting = connectionStatus == ConnectionStatus.STARTING
    val locked = running || starting

    // ⏱ Debounced auto-save: when config text fields change, wait 3s idle then auto-save
    LaunchedEffect(config) {
        if (config != lastConfig) {
            saved = false
            hasUnsaved = true
            lastConfig = config
            delay(3000L)
            onAutoSaveConfig()
            hasUnsaved = false
            if (currentConfigName.isNotEmpty()) {
                saved = true
                delay(GlassMotion.ResultHold)
                saved = false
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // ── 冻结区 + 滚动区 ──────────────────────────────────────────────────
        // 「正在运行，停止服务后可重新编辑」提示条做成冻结：固定在顶部，
        // 下面的配置内容独立滚动。运行中被锁定时这条提示是关键信息，
        // 滚下去看不到会让人以为界面卡住了。
        Column(modifier = Modifier.fillMaxSize()) {

            // ── 运行中提示（锁定时才出现，未锁定时不占任何高度）──
            if (locked) {
                RunningIndicator(running = running, langZh = langZh)
                Spacer(Modifier.height(2.dp))
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(scrollState)
                    .padding(bottom = liquidGlassNavBarBottomPadding()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {

        // ── Config Management Bar ──
        Box(
            modifier = Modifier
                .fillMaxWidth()
                // 配置管理条：乳白玻璃卡（与启动卡片同一套填充/描边/阴影），
                // 内含的输入块与按钮再各自上低一层的材质。
                // 顶部操作面板：24dp 大圆角 + 中性乳白玻璃（材质参数由全局引擎控制）
                .orbitGlassCard(
                    tier = GlassTier.PRIMARY,
                    intensity = if (glass.isDark) 1.15f else 1.0f,
                    shadowElevation = 18.dp
                )
                .padding(14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Row 1: Config name selector + unsaved indicator
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val selectorShape = remember { glassShape(GlassRadius.sm) }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            // 内嵌输入块：stableFill 不透明底（乳白卡上必须够实，文件名才读得清）
                            .clip(selectorShape)
                            // 配置名块：薄一层玻璃填充（原来是 stableFill 不透明底，
                            // 在乳白卡上会显得厚重，和「液态玻璃面板」的气质不符）
                            .background(glass.fillGradient, selectorShape)
                            .border(GlassSize.hairline, glass.rimGradient, selectorShape)
                            .glassPress(!locked, GlassMotion.RowScale) { onConfigNameClick() }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Article,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = if (locked) colors.textTertiary else colors.textSecondary
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                currentConfigName,
                                color = if (locked) colors.textSecondary else colors.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.weight(1f))
                            if (hasUnsaved || saved) {
                                androidx.compose.animation.Crossfade(
                                    saved, animationSpec = motionSpec(GlassMotion.quickEase())
                                ) { done ->
                                    Text(
                                        if (done) T("已保存", "Saved", langZh)
                                        else "● ${T("未保存", "Unsaved", langZh)}",
                                        color = if (done) colors.statusGood else colors.accentLight,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Spacer(Modifier.width(6.dp))
                            }
                            if (!locked) {
                                Icon(
                                    imageVector = Icons.Outlined.UnfoldMore,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = colors.textTertiary
                                )
                            }
                        }
                    }
                }

                // Row 2: Action buttons (reflow on small screens)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ActionBtn(
                        text = T("导入", "Import", langZh),
                        icon = Icons.Outlined.FileDownload,
                        onClick = onImportToml,
                        colors = colors,
                        // 保存已移除（配置本来就 3 秒防抖自动保存），导入升为唯一强调操作
                        accent = true,
                        enabled = !locked,
                        modifier = Modifier.weight(1f)
                    )
                    ActionBtn(
                        text = T("导出", "Export", langZh),
                        icon = Icons.Outlined.FileUpload,
                        onClick = onExportToml,
                        colors = colors,
                        modifier = Modifier.weight(1f)
                    )

                    // 更多：与导入/导出同一行横排（三键等宽）
                    Box(modifier = Modifier.weight(1f)) {
                        ActionBtn(
                            text = T("更多", "More", langZh),
                            // 图标固定用 ExpandMore，**不随菜单开合切换**。
                            // 原来在 ExpandMore/ExpandLess 之间切换：两者是不同的 ImageVector，
                            // path 边界不一样，Icon 未固定尺寸时会按内容缩放，
                            // 造成按钮行高度出现亚像素差 —— 整张配置卡看着「被拉长一下」。
                            // 展开状态由弹出的菜单本身表达，按钮不必再翻箭头。
                            icon = Icons.Outlined.ExpandMore,
                            onClick = { showMoreMenu = !showMoreMenu },
                            colors = colors,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }   // ← 关闭三个按钮所在的 Row

                // 「更多」操作面板：锚定在按钮下方展开，与设置页「语言」下拉同一手法。
                // 之前用过居中 GlassDialog：三项动作占不满，却要整屏压暗 + 多点一次才能退出。
                // 锚定展开更贴近触发它的按钮，也不打断视线。
                // 「更多」= **卡片内折叠开关**，展开的三项与导入/导出同款（ActionBtn）。
                //
                // 改动理由：
                //  1) 之前是锚定 Popup 菜单，三项用自绘的小行样式，和上面那排按钮不是一套观感；
                //  2) Popup 浮在卡片之上，卡片本身不长高 —— 用户预期是「点更多，卡片展开」；
                //  3) 三项横排太挤（每个只占 1/3 宽，文字会被截），所以**竖排**。
                //
                // 「更多」按钮的 icon 固定朝下，展开后不再翻转（翻转会让按钮内容变化）。
                OrbitExpandableContent(showMoreMenu) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ActionBtn(
                            text = T("管理配置", "Manage configs", langZh),
                            onClick = {
                                showMoreMenu = false
                                onManageConfigs()
                            },
                            colors = colors,
                            modifier = Modifier.fillMaxWidth(),
                            icon = Icons.Outlined.List,
                            enabled = !locked
                        )
                        ActionBtn(
                            text = T("配置编辑器", "Config editor", langZh),
                            onClick = {
                                showMoreMenu = false
                                onLaunchConfigEditor()
                            },
                            colors = colors,
                            modifier = Modifier.fillMaxWidth(),
                            icon = Icons.Outlined.Edit,
                            enabled = !locked
                        )
                        ActionBtn(
                            text = T("删除配置", "Delete config", langZh),
                            onClick = {
                                // 危险操作不直接删，先弹二次确认
                                showMoreMenu = false
                                showDeleteConfirm = true
                            },
                            colors = colors,
                            modifier = Modifier.fillMaxWidth(),
                            icon = Icons.Outlined.Delete,
                            enabled = !locked,
                            danger = true
                        )
                    }
                }
            }
        }

        // ── Config Form（运行中整体只读：CompositionLocal 一处下发）──
        CompositionLocalProvider(LocalConfigEditable provides !locked) {
            ConfigForm(
                config = config,
                langZh = langZh,
                onConfigChange = onConfigChange
            )
        }

        // ── Apply / Stop Button ──
        // 运行中只剩「停止服务」可用（配置字段锁死，但必须能停）。
        val ctaShape = remember { glassShape(GlassRadius.sm) }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(ctaShape)
                .then(
                    // 未锁定（应用）：微玻璃 + 品牌色描边；锁定（停止服务）：保留实心危险色，
                    // 停止是破坏性操作，需要最高视觉权重。
                    if (locked) {
                        Modifier
                            .background(colors.dangerBg)
                            .glassSurface(radius = GlassRadius.sm, shape = ctaShape, intensity = 0.5f, paintFill = false)
                    } else {
                        val ctaGlass = com.easytier.ui.glass.glassColors()
                        Modifier
                            .background(ctaGlass.fillGradient)
                            .border(GlassSize.hairline, colors.accent.copy(alpha = 0.5f), ctaShape)
                    }
                )
                .glassPress(pressScale = if (locked) GlassMotion.DangerScale else GlassMotion.ButtonScale) {
                    if (locked) {
                        onStopService()
                    } else {
                        // Save before applying
                        onAutoSaveConfig()
                        onApplyConfig()
                    }
                }
                .padding(vertical = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (locked) {
                    "■ ${T("停止服务", "Stop Service", langZh)}"
                } else {
                    "▸ ${T("应用并启动", "Apply & Start", langZh)}"
                },
                // 背景已改成微玻璃（半透明乳白），白字在上面几乎看不见 —— 未锁定时用品牌色
                color = if (locked) colors.dangerText else colors.accent,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        // 底部留白：让最后几个控件能滚到悬浮导航栏**上方**，否则滚到极限时
        // 它们仍压在导航栏胶囊下面（y≈2027-2247 @1080x2340），看起来「点不动」。
        // 64dp 是实测够用且不会让页面尾部空太多的值。
        Spacer(Modifier.height(64.dp))
            }   // 滚动区 Column 结束
        }       // 冻结区 + 滚动区 外层 Column 结束
    }

    // ── 删除配置：二次确认（危险操作不当场执行）──
    HmDialog(
        visible = showDeleteConfirm,
        confirmation = true,
        onDismiss = { showDeleteConfirm = false },
        title = T("删除配置", "Delete config", langZh)
    ) {
        Text(
            T(
                "确定要删除当前配置吗？此操作不可撤销。",
                "Delete the current config? This cannot be undone.",
                langZh
            ),
            color = colors.textSecondary,
            fontSize = 13.sp,
            lineHeight = 19.sp
        )
        Spacer(Modifier.height(14.dp))
        HmDialogActionRow {
            HmDialogSecondaryButton(
                text = T("取消", "Cancel", langZh),
                onClick = { showDeleteConfirm = false }
            )
            Spacer(Modifier.width(10.dp))
            HmDialogPrimaryButton(
                text = T("删除", "Delete", langZh),
                danger = true,
                onClick = {
                    showDeleteConfirm = false
                    onDeleteConfig()
                }
            )
        }
    }
}


/** 配置页的操作按钮（从 MainScreen 拆出，与 ConfigTab 同文件 —— 只有它用）。 */
@Composable
private fun ActionBtn(
    text: String,
    onClick: () -> Unit,
    colors: AppColors,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    accent: Boolean = false,
    danger: Boolean = false,
    enabled: Boolean = true
) {
    val glass = glassColors()
    val shape = remember { glassShape(GlassRadius.sm) }
    val textColor = when {
        !enabled -> (if (accent) colors.accent else glass.textTertiary).copy(alpha = 0.6f)
        accent -> colors.accent
        danger -> colors.dangerText
        else -> glass.textSecondary
    }
    // 全部统一成**微玻璃**：半透明玻璃填充 + 0.5dp 语义色描边，强调只体现在
    // 文字/图标与描边的颜色上。
    // 原来 accent 走的是「实心品牌渐变 + 再补一层 glassSurface 高光」—— 实心色块上
    // 叠玻璃高光，两种质感打架，看起来又重又花，这三个小按钮不该抢卡片的视觉重量。
    val bgMod = when {
        !enabled && accent -> Modifier.background(colors.accent.copy(alpha = 0.35f), shape)
        accent -> Modifier
            .background(glass.fillGradient, shape)
            .border(GlassSize.hairline, colors.accent.copy(alpha = 0.5f), shape)
        danger -> Modifier
            .background(colors.dangerBg, shape)
            .glassSurface(radius = GlassRadius.sm, shape = shape, intensity = 0.35f, paintFill = false)
        !enabled -> Modifier
            // 禁用态：主题中性填充（与 HmSwitch 关闭轨道同一档）+ 玻璃描边，
            // 保持「按不动」的观感；浅色下若用白色系玻璃填充会直接看不见。
            .background(colors.inputBg.copy(alpha = 0.6f), shape)
            .border(GlassSize.hairline, glass.border, shape)
        else -> Modifier
            .background(glass.fillGradient, shape)
            .border(GlassSize.hairline, glass.rimGradient, shape)
    }
    Box(
        modifier = modifier
            .glassPress(enabled = enabled, pressScale = if (danger) GlassMotion.DangerScale else GlassMotion.ButtonScale, onClick = onClick)
            .clip(shape)
            .then(bgMod)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        // 图标 + 文字横排：图标用矢量（不再用 emoji），与文字基线居中对齐。
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = textColor
                )
                Spacer(Modifier.width(5.dp))
            }
            Text(
                text,
                color = textColor,
                fontSize = 12.sp,
                fontWeight = if (accent) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}
