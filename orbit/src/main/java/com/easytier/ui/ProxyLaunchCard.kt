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
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.ui.glass.GlassColors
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
    Box(modifier.fillMaxWidth().orbitGlassCard(tier = GlassTier.PRIMARY)) {
        TrafficBackdrop(traffic, Modifier.matchParentSize().clip(glassShape(GlassTier.PRIMARY.radius)))
        Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 16.dp)) {
            LaunchBody(state.status, networkInfo, onStart, onStop, langZh, hideIp, onIpClick)
            Spacer(Modifier.height(6.dp))
            LaunchFooter(uptimeText, orgName, langZh)
        }
    }
}

@Composable
private fun LaunchBody(
    status: ConnectionStatus,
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

    val running = status == ConnectionStatus.RUNNING ||
        status == ConnectionStatus.NO_TUN
    val starting = status == ConnectionStatus.STARTING
    val failed = status == ConnectionStatus.ERROR ||
        status == ConnectionStatus.REVOKED
    val noTun = status == ConnectionStatus.NO_TUN

    // ── Stop progress (UI only) ──────────────────────────────────────────────
    // Tapping Stop does not flip ConnectionButtonState synchronously — the manager callback owns
    // that. Keep a short-lived local flag so the button shows a spinner instead of a dead press.
    var stopping by remember { mutableStateOf(false) }
    LaunchedEffect(running) { if (!running) stopping = false }
    LaunchedEffect(stopping) {
        if (stopping) {
            delay(8_000)
            stopping = false
        }
    }
    val busy = starting || stopping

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
    val tone = when {
        busy -> colors.statusWarn
        running -> colors.statusGood
        failed -> colors.statusBad
        else -> null
    }
    val ink = colors.textPrimary
    val fill = tone?.copy(alpha = 0.14f) ?: when {
        universal -> glass.universalFillLift
        isDark -> Color.White.copy(alpha = 0.07f)
        else -> Color.White.copy(alpha = 0.60f)
    }
    val border = tone?.copy(alpha = 0.22f) ?: if (universal) glass.universalBorder else glass.border
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        StatusPill(
            text = statusText,
            textColor = ink,
            background = fill,
            borderColor = border,
            mark = when {
                busy -> StatusMark.Hollow
                running -> StatusMark.RingedDot
                failed -> StatusMark.Broken
                else -> StatusMark.Dot
            }
        )
        Spacer(Modifier.weight(1f))
        if (noTun) {
            TunBadge(T("无 TUN", "No TUN", langZh), colors.statusWarn, universal, isDark)
        } else {
            Spacer(Modifier.size(7.dp).background(downloadColor(isDark), CircleShape))
            Text(T(" 下行", " Down", langZh), color = ink, fontSize = 11.sp, maxLines = 1)
            Spacer(Modifier.width(10.dp))
            Spacer(Modifier.size(7.dp).background(uploadColor(isDark), CircleShape))
            Text(T(" 上行", " Up", langZh), color = ink, fontSize = 11.sp, maxLines = 1)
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

        LaunchButton(
            running = running,
            busy = busy,
            langZh = langZh,
            universal = universal,
            scale = pop.asState(),
            tint = if (running) Color(0xFF7335CA) else Color(0xFF007565),
            onClick = {
                if (!busy) {
                    if (running) {
                        stopping = true
                        onStop()
                    } else {
                        onStart()
                    }
                }
            }
        )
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
    color: Color,
    universal: Boolean,
    isDark: Boolean
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(
                color.copy(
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
            color = currentColors().textPrimary,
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
    val waveColor = if (running) currentColors().statusBad else currentColors().statusGood
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val halo = tint.copy(alpha = if (LocalIsDarkTheme.current) 0.12f else 0.16f)
    val discBrush = remember(tint) {
        Brush.verticalGradient(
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
        if (LocalOrbitMotion.current == OrbitMotionMode.Full) {
            RunningHalo(currentColors().statusGood, running && !busy)
        }
        Box(
            modifier = Modifier
                .size(LaunchDiscSize)
                .graphicsLayer {
                    alpha = if (busy) 0.74f else 1f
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
                .glassPress(!busy, if (running) GlassMotion.DangerScale else GlassMotion.ButtonScale) {
                    val anchor = coordinates
                    if (waves != null && anchor != null && anchor.isAttached) {
                        val center = Offset(anchor.size.width / 2f, anchor.size.height / 2f)
                        waves.value = LaunchWave(anchor.localToRoot(center), waveColor, contracting = running)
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
                        tint = Color.White,
                        modifier = Modifier.size(26.dp)
                    )
                    else -> Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = label,
                        tint = Color.White,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun RunningHalo(color: Color, visible: Boolean) {
    // Keep the layer mounted. A clock-based phase resumes without an idle frame loop.
    val angle = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    LaunchedEffect(visible) {
        if (visible) while (true) {
            androidx.compose.runtime.withFrameMillis { angle.floatValue = (it % 2800L) * (360f / 2800f) }
        }
    }
    Spacer(
        Modifier.size(LaunchHaloSize)
            .graphicsLayer {
                rotationZ = angle.floatValue
                compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
                alpha = if (visible) 1f else 0f
            }
            .drawWithCache {
                val clear = color.copy(alpha = 0f)
                val trail = Brush.sweepGradient(
                    0f to clear,
                    0.28f to color.copy(alpha = 0.42f),
                    0.39f to color.copy(alpha = 0.76f),
                    0.43f to clear,
                    0.54f to clear,
                    0.83f to color.copy(alpha = 0.68f),
                    0.96f to color,
                    1f to clear
                )
                val stroke = Stroke(3.dp.toPx())
                val glow = Stroke(6.dp.toPx())
                val radius = (size.minDimension - glow.width) / 2f
                onDrawBehind {
                    drawCircle(trail, radius, alpha = 0.36f, style = glow)
                    drawCircle(trail, radius, style = stroke)
                }
            }
    )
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
                    drawCircle(Color.White.copy(alpha = 0.28f), bounds.width / 2, style = stroke)
                    drawArc(Color.White, -90f, 96f, false, Offset(inset, inset), bounds, style = stroke)
                }
            }
    )
}
