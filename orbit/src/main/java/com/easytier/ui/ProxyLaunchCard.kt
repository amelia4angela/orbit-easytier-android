package com.easytier.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apartment
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.SettingsEthernet
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.glass.GlassMaterial
import com.easytier.ui.glass.GlassColors
import com.easytier.ui.glass.rememberOrbitGlassActive
import com.easytier.ui.glass.GlassMotion
import com.easytier.ui.glass.GlassTier
import com.easytier.ui.glass.components.glassPress
import com.easytier.ui.glass.glassColors
import com.easytier.ui.glass.glassShape
import com.easytier.ui.glass.orbitGlassCard
import com.easytier.ui.theme.AppColors
import com.easytier.ui.theme.LocalIsDarkTheme
import com.easytier.ui.theme.LocalThemeMode
import com.easytier.ui.theme.ThemeMode
import com.easytier.ui.theme.currentColors
import kotlinx.coroutines.delay

private val LaunchDiscSize = 84.dp
private val LaunchHaloSize = 96.dp

internal class LaunchPalette(val tint: Color, val ink: Color, val upload: Color)

private val idleLight = LaunchPalette(Color(0xFF10A7E8), Color(0xFF005984), Color(0xFF00656B))
private val idleDark = LaunchPalette(Color(0xFF53CEFF), Color(0xFF98DEFF), Color(0xFF76EEE3))
private val runningLight = LaunchPalette(Color(0xFF12B76A), Color(0xFF006136), Color(0xFF00635D))
private val runningDark = LaunchPalette(Color(0xFF47DF90), Color(0xFF91F5AF), Color(0xFF68EDDB))
private val failedLight = LaunchPalette(Color(0xFFE33748), Color(0xFFA5192E), Color(0xFF92204A))
private val failedDark = LaunchPalette(Color(0xFFFF626B), Color(0xFFFFB3B6), Color(0xFFFF9FC3))
private val warningLight = LaunchPalette(Color(0xFFFFC62B), Color(0xFF704B00), Color(0xFF804000))
private val warningDark = LaunchPalette(Color(0xFFFFD75A), Color(0xFFFFE389), Color(0xFFFFC378))

@Composable
fun ProxyLaunchCard(
    state: ConnectionButtonState,
    traffic: State<FloatArray>,
    networkInfo: ProxyNetworkInfo,
    uptimeText: State<String>,
    orgName: String,
    onStart: () -> Unit,
    onStop: () -> Unit,
    langZh: Boolean,
    hideIp: Boolean = false,
    onIpClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val running = state.status == ConnectionStatus.RUNNING || state.status == ConnectionStatus.NO_TUN
    // ── Stop progress (UI only) ──────────────────────────────────────────────
    // Tapping Stop does not flip ConnectionButtonState synchronously — the manager callback owns
    // that. Keep a short-lived local flag so the button shows a spinner instead of a dead press.
    var stopping by remember(running) { mutableStateOf(false) }
    LaunchedEffect(stopping) {
        if (stopping) {
            delay(8_000)
            stopping = false
        }
    }
    val dark = LocalIsDarkTheme.current
    val warning = if (dark) warningDark else warningLight
    val palette = when {
        stopping || state.status == ConnectionStatus.STARTING -> warning
        state.status == ConnectionStatus.ERROR || state.status == ConnectionStatus.REVOKED ->
            if (dark) failedDark else failedLight
        running -> if (dark) runningDark else runningLight
        else -> if (dark) idleDark else idleLight
    }
    val radius = GlassTier.PRIMARY.radius
    val shape = glassShape(radius)
    val card = if (rememberOrbitGlassActive()) {
        Modifier.orbitGlassCard(radius = radius, material = GlassMaterial.Regular)
    } else {
        val glass = glassColors()
        Modifier.clip(shape)
            .background(glass.stableFill.copy(alpha = if (LocalIsDarkTheme.current) 0.52f else 0.56f))
            .border(1.dp, glass.border, shape)
    }
    Box(modifier.fillMaxWidth().then(card)) {
        TrafficBackdrop(traffic, running, palette, Modifier.matchParentSize().clip(shape))
        Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 16.dp)) {
            LaunchBody(
                state.status, running, stopping, palette, traffic, networkInfo, onStart,
                onStop = {
                    stopping = true
                    onStop()
                },
                langZh = langZh, hideIp = hideIp, onIpClick = onIpClick
            )
            Spacer(Modifier.height(6.dp))
            LaunchFooter(uptimeText, orgName, langZh)
        }
    }
}

@Composable
private fun LaunchBody(
    status: ConnectionStatus,
    running: Boolean,
    stopping: Boolean,
    palette: LaunchPalette,
    traffic: State<FloatArray>,
    networkInfo: ProxyNetworkInfo,
    onStart: () -> Unit,
    onStop: () -> Unit,
    langZh: Boolean,
    hideIp: Boolean,
    onIpClick: (() -> Unit)?
) {
    val colors = currentColors()
    val glass = glassColors()
    val isDark = LocalIsDarkTheme.current
    val universal = LocalThemeMode.current == ThemeMode.UNIVERSAL
    val reducedMotion = LocalOrbitMotion.current != OrbitMotionMode.Full

    val starting = status == ConnectionStatus.STARTING
    val failed = status == ConnectionStatus.ERROR ||
        status == ConnectionStatus.REVOKED
    val noTun = status == ConnectionStatus.NO_TUN

    val pop = remember { Animatable(1f) }
    var wasRunning by remember { mutableStateOf(running) }
    LaunchedEffect(running, reducedMotion) {
        val connected = running && !wasRunning
        wasRunning = running
        if (connected && !reducedMotion) {
            pop.snapTo(0.96f)
            pop.animateTo(1f, GlassMotion.successSpring)
        } else pop.snapTo(1f)
    }

    val statusText = when {
        stopping -> T("正在停止", "Stopping", langZh)
        starting -> T("正在启动", "Starting", langZh)
        running -> T("运行中", "Running", langZh)
        // REVOKED = the tunnel was torn down by the system / another VPN, not a start failure.
        status == ConnectionStatus.REVOKED -> T("已中断", "Interrupted", langZh)
        failed -> T("启动失败", "Failed", langZh)
        status == ConnectionStatus.STOPPED -> T("已停止", "Stopped", langZh)
        else -> T("未运行", "Idle", langZh)
    }
    val busy = starting || stopping
    val tint = palette.tint
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        StatusPill(
            text = statusText,
            textColor = palette.ink,
            background = colors.surface.copy(alpha = 0.78f),
            borderColor = tint.copy(alpha = 0.48f),
            mark = when {
                busy -> StatusMark.Hollow
                running -> StatusMark.RingedDot
                failed -> StatusMark.Broken
                else -> StatusMark.Dot
            }
        )
        Spacer(Modifier.weight(1f))
        if (noTun) {
            TunBadge(T("无 TUN", "No TUN", langZh), universal, isDark)
        }
    }
    Spacer(Modifier.height(4.dp))

    val ipText = (if (hideIp) IpMask.mask(networkInfo.ip) else networkInfo.ip) ?: "--"
    val ipv6Text = (if (hideIp) IpMask.mask(networkInfo.ipv6) else networkInfo.ipv6) ?: "--"
    val networkLabel = T(
        networkInfo.networkType.labelZh,
        networkInfo.networkType.labelEn,
        langZh
    )
    // 节点类型 / 质量：只有明细探测填过才有值；null = 不渲染，绝不留空标签占位。
    val nodeTypeLabel = ipTypeLabel(networkInfo.ipType, langZh)
    val levelLabel = networkInfo.level?.let { T("质量 $it", "Level $it", langZh) }

    val networkIcon = when (networkInfo.networkType) {
        NetworkType.WIFI -> Icons.Rounded.Wifi
        NetworkType.CELLULAR -> Icons.Rounded.SignalCellularAlt
        NetworkType.ETHERNET -> Icons.Rounded.SettingsEthernet
        NetworkType.OTHER -> Icons.Rounded.Public
        NetworkType.NONE -> Icons.Rounded.WifiOff
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 10.dp)
                // 点这块（含 IP）打开出站 IP 详情面板；press = glassPress（缩放反馈 + 独立
                // interactionSource），与右侧启动按钮的 clickable 完全隔离。
                .then(
                    if (onIpClick != null) {
                        Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .glassPress(pressScale = GlassMotion.RowScale, onClick = onIpClick)
                    } else {
                        Modifier
                    }
                )
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CountryChip(
                    code = networkInfo.countryCode,
                    colors = colors,
                    glass = glass,
                    isDark = isDark,
                    universal = universal
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    T("出口 IP", "Exit IP", langZh),
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
                Icon(Icons.Rounded.ChevronRight, null, Modifier.size(14.dp), colors.textSecondary)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = ipText,
                color = colors.textPrimary,
                fontSize = 28.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 34.sp,
                letterSpacing = 0.2.sp,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().resultFade(if (hideIp) null else ipText)
            )
            Text(
                text = T("IPv6  $ipv6Text", "IPv6  $ipv6Text", langZh),
                color = colors.textSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(networkIcon, null, Modifier.size(15.dp), colors.textSecondary)
                Spacer(Modifier.width(5.dp))
                Text(
                    text = networkLabel,
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1
                )
                if (nodeTypeLabel != null) {
                    Spacer(Modifier.width(6.dp))
                    MetaChip(
                        text = nodeTypeLabel,
                        colors = colors,
                        glass = glass,
                        isDark = isDark,
                        universal = universal
                    )
                }
                if (levelLabel != null) {
                    Spacer(Modifier.width(6.dp))
                    MetaChip(
                        text = levelLabel,
                        colors = colors,
                        glass = glass,
                        isDark = isDark,
                        universal = universal
                    )
                }
            }
        }

        TrafficSpeeds(traffic, running, palette, langZh, Modifier.width(LaunchHaloSize)) {
            LaunchButton(
                running = running,
                busy = busy,
                langZh = langZh,
                universal = universal,
                scale = pop.asState(),
                tint = tint,
                onClick = if (running) onStop else onStart
            )
        }
    }
}

@Composable
private fun LaunchFooter(uptimeText: State<String>, orgName: String, langZh: Boolean) {
    val colors = currentColors()
    val edge = if (LocalIsDarkTheme.current) Color.White.copy(alpha = 0.14f)
        else Color.Black.copy(alpha = 0.09f)
    val line = remember(edge) {
        Brush.horizontalGradient(0f to Color.Transparent, 0.25f to edge, 0.75f to edge, 1f to Color.Transparent)
    }
    Spacer(Modifier.fillMaxWidth().height(0.5.dp).background(line))
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth().heightIn(min = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(T("时长", "Uptime", langZh), color = colors.textSecondary, fontSize = 12.sp, maxLines = 1)
            Spacer(Modifier.width(6.dp))
            Text(
                uptimeText.value.ifEmpty { "--" },
                color = colors.textSecondary,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(1.dp).height(12.dp).background(edge))
        Row(
            Modifier.weight(1f).padding(start = 6.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.Apartment, null, Modifier.size(15.dp), colors.textSecondary)
            Spacer(Modifier.width(5.dp))
            Text(
                orgName.ifBlank { "--" },
                color = colors.textSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private enum class StatusMark { Dot, Hollow, RingedDot, Broken }

@Composable
private fun StatusPill(
    text: String,
    textColor: Color,
    background: Color,
    borderColor: Color,
    mark: StatusMark
) {
    Row(
        Modifier.heightIn(min = 26.dp)
            .background(background, CircleShape)
            .border(0.5.dp, borderColor, CircleShape)
            .padding(start = 8.dp, end = 10.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Spacer(Modifier.size(16.dp).drawWithCache {
            val stroke = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round)
            val inset = stroke.width / 2
            val bounds = Size(size.width - stroke.width, size.height - stroke.width)
            onDrawBehind {
                if (mark == StatusMark.Dot || mark == StatusMark.RingedDot) {
                    drawCircle(textColor, 4.dp.toPx())
                }
                when (mark) {
                    StatusMark.Broken -> drawArc(
                        textColor, 0f, 285f, false, Offset(inset, inset), bounds, style = stroke
                    )
                    StatusMark.Hollow, StatusMark.RingedDot ->
                        drawCircle(textColor, bounds.width / 2, style = stroke)
                    StatusMark.Dot -> Unit
                }
            }
        })
        Spacer(Modifier.width(5.dp))
        Crossfade(text, animationSpec = motionSpec(GlassMotion.quickEase()), label = "launchStatusText") {
            Text(it, color = textColor, fontSize = 13.sp, lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
private fun TunBadge(
    text: String,
    universal: Boolean,
    isDark: Boolean
) {
    val warning = if (isDark) warningDark else warningLight
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(
                warning.tint.copy(
                    alpha = when {
                        universal -> 0.12f
                        isDark -> 0.16f
                        else -> 0.11f
                    }
                ),
                shape
            )
            .padding(horizontal = 7.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            color = warning.ink,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

/** 节点类型 / 质量的小标签（数据缺失时调用方根本不渲染）。 */
@Composable
private fun MetaChip(
    text: String,
    colors: AppColors,
    glass: GlassColors,
    isDark: Boolean,
    universal: Boolean
) {
    val shape = RoundedCornerShape(7.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(
                when {
                    universal -> glass.universalFillLift
                    isDark -> Color.White.copy(alpha = 0.10f)
                    else -> Color.White.copy(alpha = 0.60f)
                },
                shape
            )
            .border(
                width = 0.5.dp,
                color = if (universal) glass.universalBorder else glass.border,
                shape = shape
            )
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            color = colors.textSecondary,
            fontSize = 9.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

/** Country / region chip. Falls back to `--` when the probe has no country code. */
@Composable
private fun CountryChip(
    code: String?,
    colors: AppColors,
    glass: GlassColors,
    isDark: Boolean,
    universal: Boolean
) {
    val shape = RoundedCornerShape(7.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(
                when {
                    universal -> glass.universalFill
                    isDark -> Color.White.copy(alpha = 0.10f)
                    else -> Color.White.copy(alpha = 0.66f)
                },
                shape
            )
            .border(
                width = if (universal) 0.8.dp else 0.5.dp,
                color = if (universal) glass.universalBorder else glass.border,
                shape = shape
            )
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = code?.uppercase() ?: "--",
            color = colors.textSecondary,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun LaunchButton(
    running: Boolean,
    busy: Boolean,
    langZh: Boolean,
    universal: Boolean,
    scale: State<Float>,
    tint: Color,
    onClick: () -> Unit
) {
    val label = when {
        running -> T("停止", "Stop", langZh)
        else -> T("启动", "Start", langZh)
    }

    val waves = LocalLaunchWave.current
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val halo = tint.copy(alpha = if (LocalIsDarkTheme.current) 0.12f else 0.16f)
    val iconColor = if (lerp(tint, Color.Black, 0.22f).luminance() > 0.18f) Color.Black else Color.White
    val discBrush = remember(tint, busy) {
        if (busy) Brush.verticalGradient(listOf(lerp(tint, Color.White, 0.24f), tint))
        else Brush.verticalGradient(
            0f to lerp(tint, Color.White, 0.24f),
            0.32f to lerp(tint, Color.Black, 0.12f),
            0.58f to lerp(tint, Color.Black, 0.28f),
            1f to lerp(tint, Color.Black, 0.22f)
        )
    }
    val discRim = remember {
        Brush.verticalGradient(
            listOf(Color.White.copy(alpha = 0.72f), Color.White.copy(alpha = 0.12f))
        )
    }

    Box(
        Modifier.size(LaunchHaloSize)
            .then(
                if (waves != null) Modifier.onGloballyPositioned { coordinates = it }
                else Modifier
            )
            .background(halo, CircleShape)
            .border(1.dp, tint.copy(alpha = 0.20f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        when (LocalOrbitMotion.current) {
            OrbitMotionMode.Full -> RunningRipples(tint, running && !busy)
            OrbitMotionMode.Reduced -> if (running && !busy) {
                Spacer(Modifier.size(LaunchHaloSize).border(2.dp, tint, CircleShape))
            }
            OrbitMotionMode.Off -> Unit
        }
        Box(
            modifier = Modifier
                .size(LaunchDiscSize)
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                }
                .shadow(
                    elevation = 5.dp,
                    shape = CircleShape,
                    clip = false,
                    ambientColor = if (universal) Color(0x33000000)
                    else tint.copy(alpha = 0.22f),
                    spotColor = if (universal) Color(0x33000000)
                    else tint.copy(alpha = 0.26f)
                )
                .glassPress(!busy, if (running) GlassMotion.DangerScale else GlassMotion.ButtonScale, tint) {
                    val anchor = coordinates
                    if (waves != null && anchor != null && anchor.isAttached) {
                        val center = Offset(anchor.size.width / 2f, anchor.size.height / 2f)
                        waves.value = LaunchWave(anchor.localToRoot(center), tint, contracting = running)
                    }
                    onClick()
                }
                .clip(CircleShape)
                .background(discBrush)
                .border(width = 1.dp, brush = discRim, shape = CircleShape),
            contentAlignment = Alignment.Center
        ) {
            // 0 = start icon, 1 = stop icon, 2 = spinner — one Crossfade so every state change
            // (including icon ↔ spinner and stop ↔ play) fades instead of popping.
            val iconState = when {
                busy -> 2
                running -> 1
                else -> 0
            }
            Crossfade(
                targetState = iconState,
                animationSpec = motionSpec(tween(if (running || busy) GlassMotion.Result else GlassMotion.Detail, easing = HarmonyEasing)),
                label = "launchIcon"
            ) { which ->
                when (which) {
                    2 -> LaunchSpinner(active = busy)
                    1 -> Icon(
                        imageVector = Icons.Rounded.Stop,
                        contentDescription = label,
                        tint = iconColor,
                        modifier = Modifier.size(26.dp)
                    )
                    else -> Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = label,
                        tint = iconColor,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun RunningRipples(color: Color, active: Boolean) {
    var phase by remember { mutableFloatStateOf(0f) }
    var strength by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(active) {
        if (!active && strength == 0f) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (active || strength > 0f) {
            withFrameNanos { now ->
                val dt = (now - last) / 1_000_000f
                last = now
                if (active) {
                    phase = (phase + dt / 2400f) % 1f
                    strength = (strength + dt / 320f).coerceAtMost(1f)
                } else {
                    strength = (strength - dt / 420f).coerceAtLeast(0f)
                }
            }
        }
    }
    // Keep the same unclipped layer even at rest. Only the card clips the outer edges.
    Spacer(Modifier.size(LaunchHaloSize).graphicsLayer().drawWithCache {
        val stroke = Stroke(1.6.dp.toPx())
        val glow = Stroke(4.dp.toPx())
        val start = LaunchDiscSize.toPx() / 2
        val travel = 28.dp.toPx()
        onDrawBehind {
            val gain = strength
            if (gain == 0f) return@onDrawBehind
            val spread = gain * gain * (3f - 2f * gain)
            for (i in 0..2) {
                val t = (phase + i / 3f) % 1f
                val envelope = 4f * t * (1f - t)
                val alpha = envelope * envelope * spread
                val radius = start + travel * t * spread
                drawCircle(color, radius, alpha = alpha * 0.12f, style = glow)
                drawCircle(color, radius, alpha = alpha * 0.62f, style = stroke)
            }
        }
    })
}

@Composable
private fun LaunchSpinner(active: Boolean) {
    val full = LocalOrbitMotion.current == OrbitMotionMode.Full
    val angle = remember(active) { Animatable(0f) }
    LaunchedEffect(active, full) {
        if (!full) angle.snapTo(360f)
        if (active && full && angle.value == 0f) angle.animateTo(360f, tween(GlassMotion.Spin, easing = LinearEasing))
    }
    Spacer(
        Modifier.size(26.dp)
            .graphicsLayer { rotationZ = if (full && active) angle.value else 0f }
            .drawWithCache {
                val stroke = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round)
                val inset = stroke.width / 2
                val bounds = Size(size.width - stroke.width, size.height - stroke.width)
                onDrawBehind {
                    drawCircle(Color(0xFF402C00).copy(alpha = 0.28f), bounds.width / 2, style = stroke)
                    drawArc(Color(0xFF402C00), -90f, 96f, false, Offset(inset, inset), bounds, style = stroke)
                }
            }
    )
}
