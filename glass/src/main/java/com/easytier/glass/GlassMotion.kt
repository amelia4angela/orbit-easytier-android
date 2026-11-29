// Adapted from AndroidLiquidGlass (https://github.com/Kyant0/AndroidLiquidGlass) — Apache-2.0,
// Copyright Kyant and contributors
// Modified for Orbit (Compose 1.12 / minSdk 23): the motion vocabulary now lives inside :glass so the
// module has no dependency on the app's com.easytier.ui.glass.GlassMotion; the constants are the same
// values (press 0.42/780, release 0.62/460) plus a stretch spring for the drag deformation.

package com.easytier.glass

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween

/**
 * One motion vocabulary for the glass library.
 *
 * Deliberately identical in shape to the app's `com.easytier.ui.glass.GlassMotion` (press / release /
 * appear / indicator + reduced-motion substitution) so the two layers cannot drift apart. :glass is
 * the lower module — it cannot import the app — so the values are duplicated here rather than wired
 * through. When the app's glass components start delegating to this module, that copy can simply
 * re-export these.
 */
object GlassMotion {

    /** Press-down: quick, slightly under-damped. */
    val pressSpring: SpringSpec<Float> = spring(
        dampingRatio = 0.42f,
        stiffness = 780f,
        visibilityThreshold = 0.001f
    )

    /** Release: gentler so the surface settles without a second bounce. */
    val releaseSpring: SpringSpec<Float> = spring(
        dampingRatio = 0.62f,
        stiffness = 460f,
        visibilityThreshold = 0.001f
    )

    /** Drag deformation: enough overshoot to read as "liquid", still inside 0.55–0.75 / 250–450. */
    val stretchSpring: SpringSpec<Float> = spring(
        dampingRatio = 0.62f,
        stiffness = 380f,
        visibilityThreshold = 0.05f
    )

    /** Floating elements (dialogs, sheets): visible overshoot, then settle. */
    val appearSpring: SpringSpec<Float> = spring(
        dampingRatio = 0.55f,
        stiffness = Spring.StiffnessMediumLow,
        visibilityThreshold = 0.001f
    )

    /** Nav indicator / segmented thumb: no wobble. */
    val indicatorSpring: SpringSpec<Float> = spring(
        dampingRatio = 0.88f,
        stiffness = 340f,
        visibilityThreshold = 0.001f
    )

    /** Standard spatial move. */
    val spatial: TweenSpec<Float> = tween(280)

    /** Small state colour / alpha change. */
    val quick: TweenSpec<Float> = tween(160)

    /** Reduced-motion substitute: short, linear, no overshoot. */
    val reduced: TweenSpec<Float> = tween(80, easing = LinearEasing)

    /** Swap [spec] for the reduced-motion one when motion is disabled. */
    @Suppress("UNCHECKED_CAST")
    fun <T> adapt(spec: AnimationSpec<T>, reducedMotion: Boolean): AnimationSpec<T> =
        if (reducedMotion) reduced as AnimationSpec<T> else spec
}
