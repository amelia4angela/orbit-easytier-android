// Global runtime configuration layer for the Orbit glass material engine.
// Copyright 2026 Orbit contributors. Apache-2.0.

package com.easytier.glass

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 全局玻璃材质配置中心 —— 材质引擎的**唯一**运行时参数源。
 *
 * ## 为什么是「倍率」而不是「绝对值」
 *
 * [GlassMaterial] 的五档（Clear/Regular/Frosted/Tinted/Interactive）是**语义化密度**：
 * Clear 是"薄得只剩背景"，Frosted 是"密实到文字绝不打架"。如果这里给 opacity 一个
 * 绝对值，用户一拖滑块五档就被拉平成同一个数字 —— 材质等级体系当场失效。
 *
 * 所以这里全部是**倍率**（默认 1.0）：作用在每一档自己的基准值上，档与档之间的相对
 * 差异完整保留，用户只是把整套玻璃"整体调浓/调淡"。
 *
 * ## 默认值 = 行为完全不变
 *
 * 所有倍率默认 `1.0f`，[resolve] 在 1.0 时返回**逐字段相同**的 spec —— 引入本层不会
 * 改变任何现有渲染结果。这是"零风险插入"的前提。
 *
 * ## 状态为什么用 mutableStateOf
 *
 * 滑块拖动要**实时预览**：倍率写进 Compose snapshot state，读它的 composable 自动重组，
 * 不需要重启、不需要重建 Activity。`resolve()` 只在 `orbitGlass()` 入口调用一次，
 * 不在每个绘制帧里跑。
 *
 * ## 模糊的真相（改动前必读）
 *
 * **卡片玻璃不含模糊**。`:glass` 模块从第一天起就是纯 Canvas 手绘六层（填充/描边/高光/
 * 内阴影/外阴影/连续圆角），源码多处明写 "no blur, no RenderEffect, no AGSL"。
 * 全库唯一真正做背景模糊的是**底部导航栏**（Haze 的 `hazeBlur`）。
 *
 * 因此：
 *  - [blurEnabled] / [blurMul] 只作用于**导航栏**，对卡片无影响（卡片本来没有模糊可关）。
 *  - 这是架构选择（API 23 兼容 + 长列表性能），不是缺功能。
 *  - 给卡片加真模糊是另一项工程（Haze + hazeSource + 性能回归测试），不在本层范围。
 */
object GlassMaterialConfig {

    // ── 全局开关 ──────────────────────────────────────────────────────────────

    /** 总开关：关闭后所有 `orbitGlass*` 走调用方的轻量回退路径（等价于原 `enabled=false`）。 */
    var glassEnabled by mutableStateOf(true)

    /**
     * 背景模糊开关。**只影响底部导航栏的 Haze**（卡片玻璃是手绘材质，无模糊）。
     * 关闭后导航栏改用不透明底色 + 描边，省掉采样与模糊的 GPU 开销。
     */
    var blurEnabled by mutableStateOf(true)

    // ── 倍率（默认全 1.0 = 与引入本层之前完全一致）───────────────────────────

    /** 玻璃填充浓度倍率（同时作用于 fillTopAlpha 与 fillBottomAlpha）。 */
    var opacityMul by mutableFloatStateOf(1f)

    /** 模糊强度倍率（只影响导航栏 Haze 半径）。 */
    var blurMul by mutableFloatStateOf(1f)

    /** 阴影强度倍率（外阴影高度 + 内阴影透明度）。 */
    var shadowMul by mutableFloatStateOf(1f)

    /** 边缘描边强度倍率。 */
    var borderMul by mutableFloatStateOf(1f)

    /** 边缘高光强度倍率。 */
    var highlightMul by mutableFloatStateOf(1f)

    /** 圆角倍率（作用在调用方传入的 radius 上，保留各卡片自己的圆角体系）。 */
    var cornerMul by mutableFloatStateOf(1f)

    // ── 取值范围（UI 滑块与 resolve 共用，避免两处各写一套 clamp）───────────

    val MUL_MIN = 0.4f
    val MUL_MAX = 1.8f

    /** 圆角倍率的额外上限：太大时连续圆角的 smoothing 会算出负控制点。 */
    private const val CORNER_MUL_MAX = 1.6f

    // ── 解析 ──────────────────────────────────────────────────────────────────

    /**
     * 把当前倍率应用到某一档材质的基准参数上。
     *
     * alpha 类字段必须 clamp 到 0..1（超过 1 会被 Canvas 当非法值）；
     * 阴影高度只做非负保护（框架自己对 elevation 有上限）。
     *
     * 倍率全为 1.0 时返回的字段与 [base] 完全相同。
     */
    fun resolve(base: GlassMaterialSpec): GlassMaterialSpec {
        if (!glassEnabled) return base
        return GlassMaterialSpec(
            fillTopAlpha = (base.fillTopAlpha * opacityMul).coerceIn(0f, 1f),
            fillBottomAlpha = (base.fillBottomAlpha * opacityMul).coerceIn(0f, 1f),
            tint = base.tint,
            strokeAlpha = (base.strokeAlpha * borderMul).coerceIn(0f, 1f),
            strokeWidthDp = base.strokeWidthDp,
            highlightAlpha = (base.highlightAlpha * highlightMul).coerceIn(0f, 1f),
            shadowElevationDp = (base.shadowElevationDp.value * shadowMul).coerceAtLeast(0f).dp,
            innerShadowAlpha = (base.innerShadowAlpha * shadowMul).coerceIn(0f, 1f),
            cornerSmoothing = base.cornerSmoothing,
            quality = base.quality
        )
    }

    /** 圆角倍率作用到调用方传入的 radius 上（各卡片自己的圆角体系保留，只整体缩放）。 */
    fun resolveRadius(base: Dp): Dp =
        (base.value * cornerMul.coerceIn(MUL_MIN, CORNER_MUL_MAX)).dp

    /** 导航栏 Haze 的实际模糊半径。 */
    fun resolveBlurRadius(base: Dp): Dp =
        if (!blurEnabled) 0.dp
        else (base.value * blurMul.coerceIn(MUL_MIN, MUL_MAX)).dp

    // ── 快照 / 恢复 ───────────────────────────────────────────────────────────

    /** 一份可持久化 / 可比较的配置快照（不含 Compose state 包装）。 */
    @Immutable
    data class Snapshot(
        val glassEnabled: Boolean = true,
        val blurEnabled: Boolean = true,
        val opacityMul: Float = 1f,
        val blurMul: Float = 1f,
        val shadowMul: Float = 1f,
        val borderMul: Float = 1f,
        val highlightMul: Float = 1f,
        val cornerMul: Float = 1f
    )

    fun snapshot(): Snapshot = Snapshot(
        glassEnabled = glassEnabled,
        blurEnabled = blurEnabled,
        opacityMul = opacityMul,
        blurMul = blurMul,
        shadowMul = shadowMul,
        borderMul = borderMul,
        highlightMul = highlightMul,
        cornerMul = cornerMul
    )

    /** 从快照恢复（启动时读盘 / 点「恢复默认」都走这里）。 */
    fun apply(s: Snapshot) {
        glassEnabled = s.glassEnabled
        blurEnabled = s.blurEnabled
        opacityMul = s.opacityMul.coerceIn(MUL_MIN, MUL_MAX)
        blurMul = s.blurMul.coerceIn(MUL_MIN, MUL_MAX)
        shadowMul = s.shadowMul.coerceIn(MUL_MIN, MUL_MAX)
        borderMul = s.borderMul.coerceIn(MUL_MIN, MUL_MAX)
        highlightMul = s.highlightMul.coerceIn(MUL_MIN, MUL_MAX)
        cornerMul = s.cornerMul.coerceIn(MUL_MIN, CORNER_MUL_MAX)
    }

    /** 恢复出厂材质（不影响主题模式 / 深浅色 / 壁纸延伸）。 */
    fun reset() {
        apply(Snapshot())
    }
}
