package com.easytier.ui.nav

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import com.easytier.ui.DockMagnificationEngine
import androidx.compose.ui.input.pointer.pointerInput

/**
 * 长按 Dock 放大的状态与手势。
 *
 * 语义（按确认结果）：**只有长按触发**放大；点击与滑动只做普通反馈。
 *
 * 手势与点击的协调：
 *  - 按住不动满 [HOLD_MS] 且未越过 touchSlop → 进入 Dock；
 *  - 在此之前抬手 → 交给子项的 clickable 正常导航；
 *  - 越过 slop → 不接管（本组件只服务长按，滑动留给调用方的横向切页逻辑）；
 *  - 进入 Dock 后 `drag()` 跟随手指并 consume，避免误触导航；
 *  - `try/finally` 覆盖抬手 / 取消 / 组件销毁，绝不残留放大态。
 *
 * 玻璃关闭（[enabled] = false）时：**不注册任何手势**，不产生任何计算与动画。
 */
@Composable
internal fun rememberDockMagnificationState(
    enabled: Boolean,
    itemCount: Int,
    itemWidthPx: Float,
    haptics: HapticFeedback
): DockMagState {
    val state = remember { DockMagState() }
    // Dock 进入/退出的整体进度，用于驱动胶囊与图标的视觉过渡
    val progress by animateFloatAsState(
        targetValue = if (state.active) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 200f),
        label = "dockMagProgress"
    )
    state.progress = progress

    // 关闭玻璃时彻底复位，不留残留
    LaunchedEffect(enabled) {
        if (!enabled) {
            state.active = false
            state.pointerX = 0f
        }
    }

    // 计算每个图标当前倍率：只在放大态下算，其余一律 1f（关闭后连乘法都不做）
    state.magnifications = if (enabled && progress > 0.01f && itemCount > 0 && itemWidthPx > 0f) {
        val raw = DockMagnificationEngine.scales(
            pointerXPx = state.pointerX,
            itemCount = itemCount,
            itemWidthPx = itemWidthPx
        )
        FloatArray(itemCount) { i -> 1f + (raw[i] - 1f) * progress }
    } else {
        EMPTY
    }
    return state
}

private val EMPTY = FloatArray(0)

/** 长按 Dock 的可变状态容器（跨重组持有）。 */
internal class DockMagState {
    var active by mutableStateOf(false)
    var pointerX by mutableFloatStateOf(0f)
    var progress: Float = 0f
    var magnifications: FloatArray = EMPTY

    fun magAt(index: Int): Float = magnifications.getOrNull(index) ?: 1f
}

/**
 * 挂在底栏容器上的长按手势 modifier。
 * 玻璃关闭或设备降级（[GlassPerformance] 减少动效）时返回空 Modifier —— 不注册协程、不监听事件。
 */
@Composable
internal fun Modifier.dockLongPress(
    enabled: Boolean,
    state: DockMagState,
    haptics: HapticFeedback
): Modifier {
    if (!enabled) return this
    val curState = rememberUpdatedState(state)
    return this.pointerInput(enabled) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var longPressed = false
            val t0 = android.os.SystemClock.uptimeMillis()
            // 等长按成立：抬手 / 越过 slop / 满时长，三者先到者结束等待
            while (true) {
                val ev = awaitPointerEvent()
                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                if (!ch.pressed) break
                if ((ch.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                if (android.os.SystemClock.uptimeMillis() - t0 >= HOLD_MS) {
                    longPressed = true
                    break
                }
            }
            if (!longPressed) return@awaitEachGesture

            val s = curState.value
            s.pointerX = down.position.x
            s.active = true
            haptics.performHapticFeedback(
                androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress
            )
            try {
                drag(down.id) { change ->
                    s.pointerX = change.position.x
                    change.consume()   // 占住事件，避免长按期间误触导航
                }
            } finally {
                // 抬手 / 取消 / 组件销毁都走这里，保证一定复位
                s.active = false
            }
        }
    }
}

/** 长按阈值（ms）。任务书建议 300~400。 */
private const val HOLD_MS = 340L
