package com.easytier.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.easytier.ui.glass.GlassMotion
import com.easytier.ui.theme.motionMs

internal enum class OverlayKind { Dialog, Confirm, Menu, Sheet }

@Composable
internal fun rememberOverlay(visible: Boolean): MutableTransitionState<Boolean> {
    val off = LocalOrbitMotion.current == OrbitMotionMode.Off
    // Drop a pending exit immediately in Off without resetting a visible editor.
    val state = remember(off && !visible) { MutableTransitionState(off && visible) }
    state.targetState = visible
    return state
}

internal val MutableTransitionState<Boolean>.mounted: Boolean
    get() = targetState || currentState || !isIdle

@Composable
internal fun OrbitOverlay(
    state: MutableTransitionState<Boolean>,
    kind: OverlayKind = OverlayKind.Dialog,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val mode = LocalOrbitMotion.current
    val density = LocalDensity.current
    val enter = when {
        mode == OrbitMotionMode.Off -> EnterTransition.None
        mode == OrbitMotionMode.Reduced -> fadeIn(tween(100, easing = HarmonyEasing))
        kind == OverlayKind.Menu -> fadeIn(tween(motionMs(130), easing = HarmonyEasing)) +
            slideInVertically(tween(motionMs(GlassMotion.Menu), easing = HarmonyEasing)) {
                with(density) { -6.dp.roundToPx() }
            }
        kind == OverlayKind.Sheet -> fadeIn(tween(motionMs(160), easing = HarmonyEasing)) +
            slideInVertically(GlassMotion.sheetSpring()) { it }
        else -> {
            val confirm = kind == OverlayKind.Confirm
            fadeIn(tween(motionMs(160), easing = HarmonyEasing)) + scaleIn(
                tween(motionMs(if (confirm) 200 else GlassMotion.Dialog), easing = HarmonyEasing),
                initialScale = if (confirm) 0.97f else 0.96f
            )
        }
    }
    val exit = when {
        mode == OrbitMotionMode.Off -> ExitTransition.None
        mode == OrbitMotionMode.Reduced -> fadeOut(tween(100, easing = HarmonyEasing))
        kind == OverlayKind.Menu -> fadeOut(tween(motionMs(120), easing = HarmonyEasing)) +
            slideOutVertically(tween(motionMs(120), easing = HarmonyEasing)) {
                with(density) { -4.dp.roundToPx() }
            }
        kind == OverlayKind.Sheet -> fadeOut(tween(motionMs(200), easing = HarmonyEasing)) +
            slideOutVertically(tween(motionMs(200), easing = HarmonyEasing)) { it }
        else -> fadeOut(tween(motionMs(140), easing = HarmonyEasing)) +
            scaleOut(tween(motionMs(140), easing = HarmonyEasing), targetScale = 0.98f)
    }
    // During exit the retained content must not submit the same action twice.
    val guard = if (state.targetState) Modifier else Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
    }
    AnimatedVisibility(state, modifier.then(guard), enter, exit) { content() }
}

@Composable
internal fun Modifier.overlayScrim(visible: Boolean, brush: Brush): Modifier {
    val mode = LocalOrbitMotion.current
    if (mode == OrbitMotionMode.Off) return drawBehind { drawRect(brush) }
    val alpha = remember { Animatable(0f) }
    val duration = if (mode == OrbitMotionMode.Reduced) 100 else motionMs(if (visible) 160 else 140)
    LaunchedEffect(visible, duration) {
        alpha.animateTo(if (visible) 1f else 0f, tween(duration, easing = HarmonyEasing))
    }
    return drawBehind { drawRect(brush, alpha = alpha.value) }
}
