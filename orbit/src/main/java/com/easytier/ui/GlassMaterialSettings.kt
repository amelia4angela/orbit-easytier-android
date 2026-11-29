package com.easytier.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.glass.GlassMaterialConfig
import com.easytier.ui.glass.GlassRadius
import com.easytier.ui.glass.orbitGlassCard
import com.easytier.ui.theme.AppColors
import com.easytier.ui.theme.ThemePreferencesRepository

/**
 * 「外观与材质」设置区 —— 全局材质引擎（GlassMaterialConfig）的唯一 UI 入口。
 *
 * 设计要点：
 *  1. **全部是倍率**（0.4x ~ 1.8x），不是绝对值 —— 五档材质（Clear/Regular/Frosted/
 *     Tinted/Interactive）之间的相对差异完整保留，用户只是整体调浓/调淡。
 *  2. **实时预览**：滑块 onValueChange 直接写 [GlassMaterialConfig] 的 snapshot state →
 *     读它的所有 `orbitGlass` 卡片当场重组，不需要重启、不需要点确认。
 *  3. **即时落盘**：每次改动 `apply()` 一次（SharedPreferences.apply 是内存写 + 异步落盘，
 *     拖动滑块几十次的量级可以忽略）。没有防抖是因为它比一次重组还便宜。
 *  4. **恢复默认**只重置材质倍率，不动主题模式 / 深浅色 / 壁纸延伸。
 */
@Composable
internal fun GlassMaterialSettingsSection(
    langZh: Boolean,
    colors: AppColors,
    prefsCtx: Context
) {
    // 本地镜像：滑块要一个能立刻响应的 Float，同时写进全局 Config。
    var glassOn by remember { mutableStateOf(GlassMaterialConfig.glassEnabled) }
    var blurOn by remember { mutableStateOf(GlassMaterialConfig.blurEnabled) }
    var opacity by remember { mutableFloatStateOf(GlassMaterialConfig.opacityMul) }
    var blurMul by remember { mutableFloatStateOf(GlassMaterialConfig.blurMul) }
    var shadow by remember { mutableFloatStateOf(GlassMaterialConfig.shadowMul) }
    var border by remember { mutableFloatStateOf(GlassMaterialConfig.borderMul) }
    var highlight by remember { mutableFloatStateOf(GlassMaterialConfig.highlightMul) }
    var corner by remember { mutableFloatStateOf(GlassMaterialConfig.cornerMul) }
    var tintMul by remember { mutableFloatStateOf(GlassMaterialConfig.tintMul) }

    /** 把当前六项 + 两开关写进全局引擎并落盘。 */
    fun push() {
        GlassMaterialConfig.glassEnabled = glassOn
        GlassMaterialConfig.blurEnabled = blurOn
        GlassMaterialConfig.opacityMul = opacity
        GlassMaterialConfig.blurMul = blurMul
        GlassMaterialConfig.shadowMul = shadow
        GlassMaterialConfig.borderMul = border
        GlassMaterialConfig.highlightMul = highlight
        GlassMaterialConfig.cornerMul = corner
        GlassMaterialConfig.tintMul = tintMul
        ThemePreferencesRepository.writeGlassMaterial(prefsCtx, GlassMaterialConfig.snapshot())
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            T("外观与材质", "Appearance & Material", langZh),
            color = colors.textPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            T(
                "全局玻璃材质参数，改动即时应用到所有页面与弹层",
                "Global glass parameters — changes apply to every screen and popup immediately",
                langZh
            ),
            color = colors.textTertiary,
            fontSize = 11.sp,
            lineHeight = 15.sp
        )

        // ── 两个开关 ──
        MaterialSwitchRow(
            title = T("玻璃材质", "Glass material", langZh),
            hint = T(
                "关闭后所有卡片切换为轻量实色材质，零玻璃绘制开销",
                "Off switches every card to the lightweight solid material — zero glass drawing cost",
                langZh
            ),
            checked = glassOn,
            colors = colors,
            onCheckedChange = { glassOn = it; push() }
        )
        MaterialSwitchRow(
            title = T("导航栏背景模糊", "Navigation bar blur", langZh),
            hint = T(
                "只影响底部悬浮导航栏的真实背景模糊；卡片玻璃是手绘材质，本身不含模糊",
                "Only affects the floating nav bar's real backdrop blur — card glass is hand-painted and never blurs",
                langZh
            ),
            checked = blurOn,
            colors = colors,
            onCheckedChange = { blurOn = it; push() }
        )

        // ── 六个倍率滑块 ──
        MaterialSliderRow(
            label = T("玻璃透明度", "Glass opacity", langZh),
            value = opacity,
            colors = colors,
            onValueChange = { opacity = it; push() }
        )
        MaterialSliderRow(
            label = T("模糊强度", "Blur strength", langZh),
            value = blurMul,
            colors = colors,
            onValueChange = { blurMul = it; push() }
        )
        MaterialSliderRow(
            label = T("阴影强度", "Shadow strength", langZh),
            value = shadow,
            colors = colors,
            onValueChange = { shadow = it; push() }
        )
        MaterialSliderRow(
            label = T("边缘描边", "Border strength", langZh),
            value = border,
            colors = colors,
            onValueChange = { border = it; push() }
        )
        MaterialSliderRow(
            label = T("边缘高光", "Highlight strength", langZh),
            value = highlight,
            colors = colors,
            onValueChange = { highlight = it; push() }
        )
        MaterialSliderRow(
            label = T("圆角大小", "Corner radius", langZh),
            value = corner,
            colors = colors,
            onValueChange = { corner = it; push() }
        )

        MaterialSliderRow(
            label = T("材质染色（0 = 完全中性）", "Material tint (0 = fully neutral)", langZh),
            value = tintMul,
            colors = colors,
            range = 0f..2f,
            onValueChange = { tintMul = it; push() }
        )

        // ── 恢复默认 ──
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .orbitGlassCard(radius = GlassRadius.sm)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    T("恢复默认材质", "Reset material defaults", langZh),
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    T(
                        "倍率全部回到 1.0，不影响主题模式与壁纸设置",
                        "All multipliers back to 1.0 — theme mode and wallpaper settings are untouched",
                        langZh
                    ),
                    color = colors.textTertiary,
                    fontSize = 10.sp
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                T("重置", "Reset", langZh),
                color = colors.statusBad,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .orbitGlassCard(radius = GlassRadius.sm)
                    .clickable {
                        // 全局引擎复位（倍率全回 1.0，不动主题/壁纸）
                        GlassMaterialConfig.reset()
                        ThemePreferencesRepository.writeGlassMaterial(
                            prefsCtx, GlassMaterialConfig.snapshot()
                        )
                        // 本地镜像同步回默认，否则滑块指针还停在旧位置
                        glassOn = GlassMaterialConfig.glassEnabled
                        blurOn = GlassMaterialConfig.blurEnabled
                        opacity = 1f
                        blurMul = 1f
                        shadow = 1f
                        border = 1f
                        highlight = 1f
                        corner = 1f
                        tintMul = 1f
                    }
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            )
        }
    }
}

/** 一行开关（标题 + 说明 + HmSwitch）。 */
@Composable
private fun MaterialSwitchRow(
    title: String,
    hint: String,
    checked: Boolean,
    colors: AppColors,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .orbitGlassCard(radius = GlassRadius.md)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(
                hint,
                color = colors.textTertiary,
                fontSize = 10.sp,
                lineHeight = 14.sp,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        Spacer(Modifier.width(10.dp))
        HmSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/** 一行倍率滑块（标签 + 当前倍率 + Slider）。 */
@Composable
private fun MaterialSliderRow(
    label: String,
    value: Float,
    colors: AppColors,
    range: ClosedFloatingPointRange<Float> = GlassMaterialConfig.MUL_MIN..GlassMaterialConfig.MUL_MAX,
    onValueChange: (Float) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .orbitGlassCard(radius = GlassRadius.md)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(
                "%.2fx".format(value),
                color = if (value > 1.0001f || value < 0.9999f) colors.accent else colors.textTertiary,
                fontSize = 11.sp
            )
        }
        Spacer(Modifier.height(2.dp))
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = colors.accent,
                activeTrackColor = colors.accent,
                inactiveTrackColor = colors.textTertiary.copy(alpha = 0.35f)
            )
        )
    }
}
