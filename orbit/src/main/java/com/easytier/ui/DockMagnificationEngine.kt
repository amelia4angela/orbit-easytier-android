package com.easytier.ui

import kotlin.math.abs
import kotlin.math.exp

/**
 * Liquid Glass Dock —— 连锁放大引擎。
 *
 * 只做**纯计算**：手指位置 → 每个图标的缩放比例 + 补偿后的中心位置。
 * 不持有任何 Compose 状态、不绘制、不申请手势，方便单独验证与调参。
 *
 * 设计取舍：
 *  - 缩放用高斯衰减（`exp(-d²/2σ²)`）而不是线性，这样焦点两侧过渡是连续可导的，
 *    手指连续移动时不会出现"某两个图标之间忽然跳一下"的观感。
 *  - σ 以「图标宽度」为单位，因此换屏幕宽度、换 Tab 数量都不用改参数。
 *  - 位置补偿单独算：`graphicsLayer` 放大不会撑开布局，不补偿就会互相压住。
 */
object DockMagnificationEngine {

    /**
     * 统一参数表。**所有数值只在这里出现一次**，任何调用点不得硬编码。
     *
     * @param idle 普通图标倍率
     * @param focus 焦点图标倍率
     * @param maxScale 硬上限（防止参数配置过大时溢出底栏）
     * @param sigma 高斯衰减宽度，单位是「一个图标宽度」。越小越"只放大焦点"，
     *              越大越"一串一起放大"。1.0 大约影响左右各一个图标。
     * @param edgeGuardPx 距底栏左右边缘多少像素内不算焦点（手指贴边时不放大最外侧图标）
     */
    data class Spec(
        val idle: Float = 1.0f,
        val focus: Float = 1.45f,
        val maxScale: Float = 1.55f,
        val sigma: Float = 1.0f,
        val edgeGuardPx: Float = 0f
    ) {
        init {
            require(focus >= idle) { "focus($focus) 不能小于 idle($idle)" }
            require(sigma > 0f) { "sigma 必须为正" }
        }

        /** 把算出来的倍率夹到 [idle, maxScale]。 */
        fun clamp(scale: Float): Float = scale.coerceIn(idle, maxScale)
    }

    /**
     * 计算每个图标的缩放倍率。
     *
     * @param pointerXPx 手指/焦点在底栏容器内的 x 坐标（像素，左边缘为 0）
     * @param itemCount 图标数量
     * @param itemWidthPx 单个图标的等分布局宽度（像素）
     * @param spec 参数表
     * @return 长度 = itemCount 的倍率数组
     */
    fun scales(
        pointerXPx: Float,
        itemCount: Int,
        itemWidthPx: Float,
        spec: Spec = Spec()
    ): FloatArray {
        if (itemCount <= 0 || itemWidthPx <= 0f) return FloatArray(itemCount.coerceAtLeast(0))
        val out = FloatArray(itemCount)
        val sigmaPx = spec.sigma * itemWidthPx
        val denom = 2f * sigmaPx * sigmaPx
        for (i in 0 until itemCount) {
            val centerX = (i + 0.5f) * itemWidthPx
            val d = abs(pointerXPx - centerX)
            // 高斯：d=0 时权重 1（满额 focus），d 增大平滑衰减到 idle
            val w = exp(-(d * d) / denom)
            out[i] = spec.clamp(spec.idle + (spec.focus - spec.idle) * w)
        }
        return out
    }

    /**
     * 位置补偿：算出每个图标**放大后**应在的中心 x。
     *
     * 关键取舍 —— **焦点优先，其余项让位**：
     * 4 个 Tab 的底栏总宽有限（1080px 屏幕上每个约 248px），焦点放大到 1.45x 就要 360px，
     * 剩下的宽度根本不够让邻居也放大。早先的做法是「全部按比例压回容器宽」，
     * 结果把缩放本身也压没了（1.27x 算出来、实际画出来还是 1.0x），完全是白算。
     *
     * 现在改为：
     *  1. 焦点项按**满额**宽度占位，一点不压；
     *  2. 其余项平分剩余宽度，允许被压到 `minShrink * itemWidth`（默认 0.80）为止；
     *  3. 仍然放不下时（极端窄屏 / 多 Tab）才整体等比压回，保证不溢出容器。
     *
     * 这样视觉上焦点显著变大、邻居略收紧 —— 这正是 macOS Dock 放大时的观感。
     *
     * @param minShrink 非焦点项最多被压到 itemWidth 的多少倍（防止被压成一条缝）
     * @return 长度 = scales.size 的中心 x 数组（像素）；同时可通过 [lastWidths] 取实际宽度
     */
    fun layoutCenters(
        scales: FloatArray,
        containerWidthPx: Float,
        itemWidthPx: Float,
        spec: Spec = Spec(),
        // 邻居最多被压到 0.94x：4 Tab 的底栏宽度不足以同时支撑「焦点大 + 邻居也大」，
        // 压太多会明显看出其他图标在缩水，0.94 是"看不出缩、又够容纳焦点"的折中。
        minShrink: Float = 0.94f
    ): FloatArray {
        val n = scales.size
        if (n == 0 || itemWidthPx <= 0f) { lastWidths = FloatArray(0); return FloatArray(0) }

        val clamped = FloatArray(n) { spec.clamp(scales[it]) }
        // 焦点 = 倍率最大的那一个（通常唯一）
        var focusIdx = 0
        for (i in 1 until n) if (clamped[i] > clamped[focusIdx]) focusIdx = i

        val focusW = itemWidthPx * clamped[focusIdx]
        val others = (0 until n).filter { it != focusIdx }
        val othersTarget = others.sumOf { (itemWidthPx * clamped[it]).toDouble() }.toFloat()

        val widths = FloatArray(n)
        widths[focusIdx] = focusW

        if (others.isEmpty()) {
            // 只有一个图标：居中即可
        } else {
            val remain = (containerWidthPx - focusW).coerceAtLeast(0f)
            if (othersTarget <= remain) {
                // 富余：按各自目标宽度放
                for (i in others) widths[i] = itemWidthPx * clamped[i]
            } else {
                // 不够：先按比例缩，但不低于 minShrink * itemWidth
                val minTotal = minShrink * itemWidthPx * others.size
                if (remain >= minTotal) {
                    val k = remain / othersTarget
                    for (i in others) widths[i] = itemWidthPx * clamped[i] * k
                } else {
                    // 连下限都放不下（极窄屏）：全部压到下限，再整体等比塞进容器
                    for (i in others) widths[i] = minShrink * itemWidthPx
                }
            }
        }

        // 兜底：允许最多 6% 的轻微溢出 —— 底栏自身有水平 padding，图标贴边再多一点
        // 正是 Dock 放大时"压出边界"的层叠感；只有超过 6%（极窄屏/多 Tab）才整体压回。
        val total = widths.sum()
        val tolerance = containerWidthPx * OVERFLOW_TOLERANCE
        if (total > tolerance && total > 0f) {
            val k = tolerance / total
            for (i in 0 until n) widths[i] *= k
        }

        lastWidths = widths.copyOf()
        val effectiveTotal = widths.sum()
        var cursor = (containerWidthPx - effectiveTotal) / 2f
        val centers = FloatArray(n)
        for (i in 0 until n) {
            // 焦点项视觉上超出自身槽位一点是刻意的（Dock 的层叠感由 z-order 解决）
            centers[i] = cursor + widths[i] / 2f
            cursor += widths[i]
        }
        return centers
    }

    /** [layoutCenters] 上一次实际采用的各项宽度（像素）。给绘制层做圆角/高光用，避免重复算。 */
    var lastWidths: FloatArray = FloatArray(0)
        private set

    /** 底栏允许的最大横向溢出比例。超过这个数才整体压缩，否则保留 Dock 的贴边层叠感。 */
    private const val OVERFLOW_TOLERANCE = 1.06f

    /**
     * 焦点索引：哪一项离手指最近。用于决定长按后初始选中的放大目标。
     * 手指在底栏外时返回 -1。
     */
    fun focusIndex(
        pointerXPx: Float,
        itemCount: Int,
        itemWidthPx: Float,
        containerWidthPx: Float,
        spec: Spec = Spec()
    ): Int {
        if (itemCount <= 0 || itemWidthPx <= 0f) return -1
        if (pointerXPx < -spec.edgeGuardPx || pointerXPx > containerWidthPx + spec.edgeGuardPx) return -1
        val idx = (pointerXPx / itemWidthPx).toInt()
        return idx.coerceIn(0, itemCount - 1)
    }
}
