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

/** 许可证按来源分组，组标题注明各条目的核实依据。 */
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
            subtitle = T("依据：仓库根目录 LICENSE 与 README", "Source: root LICENSE and README", langZh)
        ) {
            LicenseEntry(
                name = "Orbit © Orbit contributors",
                license = "GPL-3.0-only",
                note = T(
                    "可依 GPL 第 3 版复制、修改和再分发。法律允许范围内不提供担保。第三方组件保留各自许可。",
                    "You may copy, modify and redistribute under GPL v3 only. No warranty to the extent permitted by law. Third-party licenses apply separately.",
                    langZh
                )
            )
        }

        LicenseSection(
            title = T("原生核心组件", "Native core", langZh),
            subtitle = T(
                "依据：上游 LICENSE、仓库 JNI 库及提交 4c17818",
                "Source: upstream LICENSE, JNI libraries and Orbit commit 4c17818",
                langZh
            )
        ) {
            LicenseEntry(
                name = "EasyTier 2.7.2 · JNI / FFI",
                license = "LGPL-3.0",
                note = T(
                    "预编译库。x86 的提交、各架构补丁和 Rust 传递依赖许可未核实。",
                    "Prebuilt libraries. The x86 revision, patches per ABI and Rust dependency licenses are unverified.",
                    langZh
                ) + "\nhttps://github.com/EasyTier/EasyTier/tree/2d5d1c9ee8538dbed4e3111f4f19e73a279a7d3c"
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
                name = "Haze 2.1.0 · haze / haze-blur / haze-glass / haze-utils",
                license = "Apache-2.0",
                note = T(
                    "背景模糊与玻璃材质，含间接引入的工具库。",
                    "Blur and glass effects, including the transitive utility library.",
                    langZh
                )
            )
            LicenseEntry(
                name = "kotlinx-coroutines-core / android 1.9.0",
                license = "Apache-2.0",
                note = T("协程及 Android 调度支持。", "Coroutines and Android dispatchers.", langZh)
            )
            LicenseEntry(
                name = "Material Icons Core / Extended 1.7.8",
                license = "Apache-2.0",
                note = T("Compose 矢量图标。", "Compose vector icons.", langZh)
            )
            LicenseEntry(
                name = "AndroidX Compose · BOM 2026.09.00",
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
                "依据：glass/NOTICE 与上游 LICENSE 或版权头。提交号为核对快照，实际移植版本未核实。",
                "Source: glass/NOTICE and upstream licenses or headers. Revisions are review snapshots. Original import revisions are unverified.",
                langZh
            )
        ) {
            LicenseEntry(
                name = "Kyant0 / AndroidLiquidGlass eb4a0ea2 · Capsule 91766517 · Shapes 032af02e",
                license = "Apache-2.0",
                note = T(
                    "连续圆角（squircle）几何、玻璃光学计算。",
                    "Continuous rounded corner geometry, glass optics math.",
                    langZh
                )
            )
            LicenseEntry(
                name = "ntvien / liquid-glass 0f7bffe5",
                license = "Apache-2.0",
                note = T(
                    "多层高光 / 边缘描边 / 内外阴影合成、玻璃质量档位。",
                    "Multi-layer highlight, edge stroke, shadow composition, quality tiers.",
                    langZh
                )
            )
            LicenseEntry(
                name = "NEORUAA / Glasmio 7a2ef85c",
                license = "Apache-2.0",
                note = T(
                    "组件组合方式参考（玻璃偏好项 / 面板 / 弹窗）。",
                    "Component composition reference (glass preference / sheet / dialog).",
                    langZh
                )
            )
            LicenseEntry(
                name = "androidx.graphics.shapes b02fe454",
                license = "Apache-2.0",
                note = T(
                    "圆角平滑的 flanking-curve 构造。",
                    "Flanking-curve construction for corner smoothing.",
                    langZh
                )
            )
        }

        Spacer(Modifier.height(8.dp))
        Text(
            T(
                "解压 APK，在 assets/licenses/ 查看许可证全文、NOTICE、第三方清单与对应源码说明。",
                "Extract the APK and open assets/licenses/ for full licenses, notices, the dependency list and source instructions.",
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
