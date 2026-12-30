package com.easytier.ui.glass

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import com.easytier.ui.HarmonyEasing

/** Orbit motion tokens. Durations are milliseconds before system scaling. */
object GlassMotion {
    const val Press = 80
    const val Icon = 140
    const val Color = 160
    const val Focus = 150
    const val Switch = 180
    const val Menu = 180
    const val Expand = 220
    const val Collapse = 180
    const val Dialog = 220
    const val Tab = 220
    const val Settings = 260
    const val Sheet = 260
    const val Result = 160
    const val ResultHold = 1200L
    const val ShortFade = 120
    const val Detail = 180
    const val Connection = 220
    const val Spin = 1000
    val selectionSpring = spring<Float>(0.8f, 600f)
    val jellySpring = spring<Float>(0.76f, 420f)

    const val ButtonScale = 0.965f
    const val CardScale = 0.988f
    const val RowScale = 0.992f
    const val IconScale = 0.92f
    const val DangerScale = 0.975f

    val releaseSpring = spring<Float>(0.76f, 650f, 0.001f)
    val cardSpring = spring<Float>(0.82f, 520f, 0.001f)
    val iconSpring = spring<Float>(0.72f, 700f, 0.001f)
    val pillSpring = spring<Float>(0.80f, 460f)
    val segmentSpring = spring<Float>(0.88f, 440f)
    val successSpring = spring<Float>(0.72f, 560f)
    fun <T> sheetSpring(): SpringSpec<T> = spring(0.86f, 420f)

    /** Nav indicator / segmented thumb: no wobble. */
    val indicatorSpring: SpringSpec<Float> = spring(
        dampingRatio = 0.88f,
        stiffness = 340f,
        visibilityThreshold = 0.001f
    )

    /** Standard spatial move. */
    val spatial: TweenSpec<Float> = tween(280, easing = HarmonyEasing)

    /** Small state colour / alpha change. */
    val quick: TweenSpec<Float> = tween(Color, easing = HarmonyEasing)

    /** Reduced-motion substitute: short, linear, no overshoot. */
    val reduced: TweenSpec<Float> = tween(80, easing = LinearEasing)

    /** Swap [spec] for the reduced-motion one for reduced motion only. */
    @Suppress("UNCHECKED_CAST")
    fun <T> adapt(spec: AnimationSpec<T>, reducedMotion: Boolean): AnimationSpec<T> =
        if (reducedMotion) reduced as AnimationSpec<T> else spec

    // ── Generic variants (colour / Dp / offset animations need AnimationSpec<T>, not <Float>) ──

    /** 160ms eased change for any animatable type. */
    fun <T> quickEase(): TweenSpec<T> = tween(Color, easing = HarmonyEasing)

    /** Spring settle for any animatable type (indicator travel, thumb offsets). */
    fun <T> settleSpring(): SpringSpec<T> = spring(
        dampingRatio = 0.88f,
        stiffness = 340f
    )

    /** Overshoot spring for any animatable type (entrances). */
    fun <T> appear(): SpringSpec<T> = spring(
        dampingRatio = 0.55f,
        stiffness = Spring.StiffnessMediumLow
    )
}
