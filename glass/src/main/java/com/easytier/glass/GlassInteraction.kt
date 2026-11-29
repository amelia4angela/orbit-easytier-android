// Adapted from liquid-glass (https://github.com/ntvien/liquid-glass) — Apache-2.0, Copyright ntvien
// and contributors, and AndroidLiquidGlass (https://github.com/Kyant0/AndroidLiquidGlass) — Apache-2.0,
// Copyright Kyant and contributors
// Modified for Orbit (Compose 1.12 / minSdk 23): press and drag state are plain Compose animation
// primitives (Animatable + spring) instead of shader uniforms, the deformation is a graphicsLayer
// scale, and gestures only write plain snapshot state — the springs are driven from LaunchedEffect
// because a pointer-input scope cannot host suspending animation calls.

package com.easytier.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * Press / drag state shared between a gesture surface and the glass renderer.
 *
 * The two animated channels are [Animatable]s (snapshot-backed), so reading them inside a
 * `drawWithCache` / `graphicsLayer` lambda only invalidates the draw phase — a press costs one
 * redraw per frame, not a recomposition.
 *
 * * [pressFraction] 0 → 1 while held. Drives the highlight and fill lift inside [OrbitGlassSurface].
 * * [dragStretchPx] extra elongation in px from drag travel + speed. Drives the `graphicsLayer`
 *   scale in [orbitGlassInteraction].
 */
@Stable
class GlassInteractionState {

    internal val pressAnim = Animatable(0f)
    internal val stretchAnim = Animatable(0f)

    /** Raw boolean, for callers that want to react in composition (labels, haptics, analytics). */
    var pressed: Boolean by mutableStateOf(false)
        internal set

    /** Dominant axis of the current drag — decides which way the surface stretches. */
    var dragAlongX: Boolean by mutableStateOf(true)
        internal set

    /** Raw (un-animated) elongation requested by the gesture, in px. */
    var dragPx: Float by mutableFloatStateOf(0f)
        internal set

    /** Animated 0 → 1 press amount. */
    val pressFraction: Float get() = pressAnim.value

    /** Animated elongation in px, 0 when idle. */
    val dragStretchPx: Float get() = stretchAnim.value
}

/** Creates a state remembered across recompositions. */
@Composable
fun rememberGlassInteractionState(): GlassInteractionState = remember { GlassInteractionState() }

/**
 * Press + drag deformation for a glass surface.
 *
 * Behaviour:
 * * down → [GlassInteractionState.pressFraction] springs to 1 (press spring); the layer squashes to
 *   97%
 * * drag → the layer elongates along the dominant axis — travel plus a speed term, because a fast
 *   flick should stretch more than a slow one — capped at [maxStretchDp]
 * * release / cancel → press and stretch spring back with [GlassMotion.releaseSpring] /
 *   [GlassMotion.stretchSpring]
 * * the gesture never consumes events, so `clickable` / `scrollable` above or below still work
 *
 * Springs all come from [GlassMotion]; there are no hard-coded curves here.
 *
 * @param maxStretchDp cap for the elongation. Larger values read as rubber, smaller as stiffness.
 */
@Composable
fun Modifier.orbitGlassInteraction(
    state: GlassInteractionState,
    maxStretchDp: Float = 14f,
    enabled: Boolean = true
): Modifier {
    if (!enabled) return this

    val maxStretchPx = with(LocalDensity.current) { maxStretchDp.dp.toPx() }

    // Springs live here, not in the pointer-input scope: awaitEachGesture is a restricted
    // suspending scope and may not start animations on outside objects.
    LaunchedEffect(state.pressed) {
        state.pressAnim.animateTo(
            targetValue = if (state.pressed) 1f else 0f,
            animationSpec = if (state.pressed) GlassMotion.pressSpring else GlassMotion.releaseSpring
        )
    }
    LaunchedEffect(state.dragPx) {
        state.stretchAnim.animateTo(state.dragPx, GlassMotion.stretchSpring)
    }

    return this
        .graphicsLayer {
            val pressAmount = state.pressFraction.coerceIn(0f, 1f)
            val stretchAmount = (state.dragStretchPx / maxStretchPx).coerceIn(0f, 1f)
            val squash = 1f - 0.03f * pressAmount
            if (state.dragAlongX) {
                scaleX = squash + 0.06f * stretchAmount
                scaleY = squash - 0.03f * stretchAmount
            } else {
                scaleY = squash + 0.06f * stretchAmount
                scaleX = squash - 0.03f * stretchAmount
            }
        }
        .pointerInput(state, maxStretchPx) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                state.dragPx = 0f
                state.pressed = true

                var dx = 0f
                var dy = 0f
                var lastUptime = down.uptimeMillis
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        val delta = change.positionChange()
                        dx += delta.x
                        dy += delta.y
                        val travelled = hypot(dx, dy)
                        if (travelled > 1f) {
                            state.dragAlongX = abs(dx) >= abs(dy)
                            // px/ms → px of extra stretch; a flick stretches further than a crawl.
                            val dt = (change.uptimeMillis - lastUptime).coerceAtLeast(1L)
                            val speedPxPerMs = hypot(delta.x, delta.y) / dt
                            state.dragPx = min(
                                travelled * 0.5f + speedPxPerMs * 12f,
                                maxStretchPx
                            )
                        }
                        lastUptime = change.uptimeMillis
                        if (!change.pressed) break
                    }
                } finally {
                    state.pressed = false
                    state.dragPx = 0f
                }
            }
        }
}
