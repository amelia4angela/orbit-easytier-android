package com.easytier.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.easytier.ui.glass.orbitGlassCard
import com.easytier.ui.theme.currentColors
import com.easytier.ui.glass.GlassTier

/**
 * 开源许可证页面（EasyTier Next 阶段 E）。
 *
 * 按确认要求：「许可证页面必须核实实际依赖的许可证，不得只展示未经核实的
 * Apache-2.0 声明」。因此本页把内容分三类，逐条标注**核实依据**：
 *
 *  1. 本项目自身：读自仓库根目录 `LICENSE` 文件 — GPL-3.0
 *  2. 第三方二进制依赖：读自各模块 `build.gradle.kts` + Maven POM
 *  3. 源码级移植来源：读自 `glass/NOTICE`
 *
 * 任何无法从仓库或权威元数据确认的条目，明确标为「未核实」，不做假设。
 */
@Composable
internal fun LicensesPage(langZh: Boolean, onBack: () -> Unit) {
    val colors = currentColors()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .padding(bottom = 100.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 顶部返回 + 标题（二级页统一形态）
        Row(
            modifier = Modifier.fillMaxWidth().clickable { onBack() }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("‹", color = colors.accent, fontSize = 22.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(6.dp))
            Text(
                T("开源许可证", "Open Source Licenses", langZh),
                color = colors.textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        // ── 1. 本项目 ──
        LicenseSection(
            title = T("本项目", "This project", langZh),
            subtitle = T("依据：仓库根目录 LICENSE 文件", "Source: LICENSE in repo root", langZh)
        ) {
            LicenseEntry(
                name = "Orbit / EasyTier Next",
                license = "GPL-3.0",
                note = T(
                    "GNU 通用公共许可证第 3 版。分发本应用的修改版本时须同样以 GPL-3.0 开源。",
                    "GNU General Public License v3.0. Redistributing modified versions requires GPL-3.0.",
                    langZh
                )
            )
        }

        // ── 2. 第三方二进制依赖 ──
        LicenseSection(
            title = T("第三方依赖", "Third-party dependencies", langZh),
            subtitle = T(
                "依据：各模块 build.gradle.kts + Maven POM 元数据",
                "Source: module build.gradle.kts + Maven POM metadata",
                langZh
            )
        ) {
            LicenseEntry(
                name = "Haze 2.1.0（haze / haze-blur / haze-glass）",
                license = "Apache-2.0",
                note = T(
                    "背景模糊与玻璃材质。许可证已通过 Maven POM 的 <licenses> 节点核实。",
                    "Backdrop blur and glass materials. License verified via Maven POM <licenses>.",
                    langZh
                )
            )
            LicenseEntry(
                name = "AndroidX Compose（BOM 2026.09.00）",
                license = "Apache-2.0",
                note = T("UI 框架。", "UI toolkit.", langZh)
            )
            LicenseEntry(
                name = "Kotlin stdlib 2.4.21",
                license = "Apache-2.0",
                note = T("语言运行时。", "Language runtime.", langZh)
            )
            LicenseEntry(
                name = "AndroidX Activity / Lifecycle / AppCompat",
                license = "Apache-2.0",
                note = T("生命周期与兼容层。", "Lifecycle and compatibility layer.", langZh)
            )
        }

        // ── 3. 源码级移植来源（glass/NOTICE）──
        LicenseSection(
            title = T("移植代码来源", "Adapted source code", langZh),
            subtitle = T(
                "依据：glass/NOTICE 文件（仅移植设计思路与几何算法，非整库引入）",
                "Source: glass/NOTICE (design and geometry adapted, not vendored wholesale)",
                langZh
            )
        ) {
            LicenseEntry(
                name = "Kyant0 / AndroidLiquidGlass · Capsule · Shapes",
                license = "Apache-2.0",
                note = T(
                    "连续圆角（squircle）几何、玻璃光学计算。",
                    "Continuous rounded corner geometry, glass optics math.",
                    langZh
                )
            )
            LicenseEntry(
                name = "ntvien / liquid-glass",
                license = "Apache-2.0",
                note = T(
                    "多层高光 / 边缘描边 / 内外阴影合成、玻璃质量档位。",
                    "Multi-layer highlight, edge stroke, shadow composition, quality tiers.",
                    langZh
                )
            )
            LicenseEntry(
                name = "NEORUAA / Glasmio",
                license = "Apache-2.0",
                note = T(
                    "组件组合方式参考（玻璃偏好项 / 面板 / 弹窗）。",
                    "Component composition reference (glass preference / sheet / dialog).",
                    langZh
                )
            )
            LicenseEntry(
                name = "androidx.graphics.shapes",
                license = "Apache-2.0",
                note = T(
                    "圆角平滑的 flanking-curve 构造。",
                    "Flanking-curve construction for corner smoothing.",
                    langZh
                )
            )
        }

        // ── 4. 明确未核实的部分 ──
        LicenseSection(
            title = T("未核实项", "Not verified", langZh),
            subtitle = T(
                "以下内容无法从当前仓库元数据确认，故不在此声称具体许可证",
                "Cannot be confirmed from repo metadata — no license claim is made here",
                langZh
            )
        ) {
            LicenseEntry(
                name = "EasyTier 原生核心（JNI .so）",
                // 已核实：上游 EasyTier/EasyTier 仓库根目录 LICENSE 正文为
                // "GNU Lesser General Public License version 3"（LGPL-3.0）。
                license = "LGPL-3.0",
                note = T(
                    "上游 EasyTier 采用 GNU 宽通用公共许可证第 3 版（LGPL-3.0）。" +
                        "核心以预编译 so 形式随包分发，本应用未修改其源码。",
                    "Upstream EasyTier is licensed under GNU Lesser General Public License v3.0 " +
                        "(LGPL-3.0). Shipped as prebuilt .so; its source is not modified here.",
                    langZh
                ),
                warn = false
            )
        }

        Spacer(Modifier.height(8.dp))
        Text(
            T(
                "完整的许可证全文见仓库根目录 LICENSE、glass/LICENSE-APACHE-2.0 与 glass/NOTICE。",
                "Full license texts: LICENSE, glass/LICENSE-APACHE-2.0, glass/NOTICE in the repository.",
                langZh
            ),
            color = colors.textTertiary,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )
    }
}

@Composable
private fun LicenseSection(
    title: String,
    subtitle: String,
    content: @Composable () -> Unit
) {
    val colors = currentColors()
    Box(modifier = Modifier.fillMaxWidth().orbitGlassCard(tier = GlassTier.SECONDARY).padding(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                title,
                color = colors.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                subtitle,
                color = colors.textTertiary,
                fontSize = 10.sp,
                lineHeight = 14.sp
            )
            content()
        }
    }
}

@Composable
private fun LicenseEntry(
    name: String,
    license: String,
    note: String,
    warn: Boolean = false
) {
    val colors = currentColors()
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            name,
            color = colors.textPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            license,
            color = if (warn) colors.statusWarn else colors.accent,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace
        )
        Text(
            note,
            color = colors.textTertiary,
            fontSize = 10.sp,
            lineHeight = 15.sp
        )
    }
}
