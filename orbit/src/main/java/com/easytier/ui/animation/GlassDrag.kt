package com.easytier.ui.animation

import androidx.compose.ui.util.fastCoerceIn
import kotlin.math.abs

/**
 * 拖拽 / 回弹的通用数学。
 *
 * 原来这套手感（跟手 + 每帧把位移换算成速度 → 形变 → 松手 spring 回收）是写在
 * `LiquidGlassNavigationBar` 里的私有实现。抽出来只为了两件事：
 *   1. 数值集中在一处，改手感只改这里；
 *   2. 任何新的可拖胶囊（阶段 3/4 的 Sheet 抓手、分段控件）直接复用同一套物理。
 *
 * 所有函数都是纯函数（不碰快照状态），可以在 `withFrameNanos` 帧循环里每帧调用。
 */
object GlassDrag {

    /** 帧间隔下限：掉帧瞬间的 dt 不能当 0 用（会算出爆炸速度）。 */
    const val MinFrameSeconds = 0.008f

    /** 帧间隔上限：切后台回来时不要一口气补一大段位移。 */
    const val MaxFrameSeconds = 0.05f

    /** 满形变对应的水平速度（px/s）。约 900px/s ≈ 中速一划。 */
    const val FullSpeedPxPerSec = 900f

    /** 满速拉伸上限：scaleX = 1 + 0.12。 */
    const val MaxStretch = 0.12f

    /** 满速压扁上限：scaleY = 1 - 0.06。 */
    const val MaxSquash = 0.06f

    /** 每帧朝目标形变追赶的比例（0.45 ≈ 2–3 帧跟上，手指停住后同样速度回收）。 */
    const val ChasePerFrame = 0.45f

    /** 跟手阻尼最深处：拖动量只剩 45%。 */
    const val DetentMinScale = 0.45f

    /** 两帧之间的秒数，夹在 [MinFrameSeconds]..[MaxFrameSeconds]。 */
    fun frameSeconds(nowNanos: Long, lastNanos: Long): Float {
        if (lastNanos == 0L) return 1f / 60f
        return ((nowNanos - lastNanos) / 1_000_000_000f)
            .fastCoerceIn(MinFrameSeconds, MaxFrameSeconds)
    }

    /** 本帧位移 + 帧时长 → -1..1 的归一化速度（超过 [FullSpeedPxPerSec] 封顶）。 */
    fun normalizedVelocity(pxThisFrame: Float, seconds: Float): Float {
        if (seconds <= 0f) return 0f
        return (pxThisFrame / seconds / FullSpeedPxPerSec).fastCoerceIn(-1f, 1f)
    }

    /** 一阶追逐：朝着目标走 [ChasePerFrame] 的比例。 */
    fun chase(current: Float, target: Float): Float =
        current + (target - current) * ChasePerFrame

    /** 形变 → 横向拉伸（1 ± 0.12）。 */
    fun stretchScaleX(jelly: Float): Float = 1f + MaxStretch * jelly

    /** 形变 → 纵向压扁（1 − 0.06·|jelly|）。 */
    fun squashScaleY(jelly: Float): Float = 1f - MaxSquash * abs(jelly)

    /**
     * 经过 tab 中心时的阻尼系数（1 = 不阻尼，[DetentMinScale] = 正好压在中心）。
     *
     * @param distancePx 胶囊中心到最近槽位中心的距离
     * @param radiusPx 吸附半径（超出即不阻尼）
     */
    fun dampingFactor(distancePx: Float, radiusPx: Float): Float {
        if (radiusPx <= 0f || distancePx >= radiusPx) return 1f
        val near = 1f - distancePx / radiusPx
        return 1f - (1f - DetentMinScale) * near
    }

    /**
     * 胶囊左边缘 → 最近的槽位下标。
     *
     * 胶囊中心已经被夹在 `[slot/2, (n-0.5)·slot]` 内，所以 `floor(中心 / slot)` 就是最近槽位。
     */
    fun nearestSlot(offsetPx: Float, slotWidthPx: Float, slots: Int): Int {
        if (slotWidthPx <= 0f || slots <= 0) return 0
        return ((offsetPx + slotWidthPx / 2f) / slotWidthPx).toInt().coerceIn(0, slots - 1)
    }
}
