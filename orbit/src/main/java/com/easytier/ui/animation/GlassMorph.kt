package com.easytier.ui.animation

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp as lerpDp
import androidx.compose.ui.util.lerp as lerpFloat
import com.easytier.ui.glass.backdrop.GlassMaterialPaint
import com.easytier.ui.glass.backdrop.GlassMaterialSpec
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow

/**
 * 形状 / 材质的连续过渡。
 *
 * 旧实现里「按下去的玻璃变厚」是靠两层静态渐变叠出来的假象；Backdrop 之后这件事可以真的做：
 * 把 [GlassMaterialSpec] 当成一个向量去插值 —— 模糊半径、透镜高度/强度、底色 α、高光 α
 * 都是连续的，所以中间任何一帧都是一个合法的材质。
 *
 * 只插值**数值**，不插值 shape / style：
 *  - `Highlight.style` 是接口（Default / Ambient / Plain 三套 shader），没有中间态；
 *  - 形状由调用方给（Capsule / RoundedCornerShape），变形走 `Modifier.graphicsLayer`。
 */
object GlassMorph {

    /** 线性插值两个材质；`fraction` 0 = [start]，1 = [stop]。 */
    fun lerp(start: GlassMaterialSpec, stop: GlassMaterialSpec, fraction: Float): GlassMaterialSpec {
        if (fraction <= 0f) return start
        if (fraction >= 1f) return stop
        val f = fraction.coerceIn(0f, 1f)
        return GlassMaterialSpec(
            // 材质名取「占多数」的那一侧，纯用于日志 / 调试
            material = if (f < 0.5f) start.material else stop.material,
            blurDp = lerpDp(start.blurDp, stop.blurDp, f),
            lensHeightDp = lerpDp(start.lensHeightDp, stop.lensHeightDp, f),
            lensAmountDp = lerpFloat(start.lensAmountDp.value, stop.lensAmountDp.value, f).dp,
            chromaticAberration = if (f < 0.5f) start.chromaticAberration else stop.chromaticAberration,
            vibrancy = if (f < 0.5f) start.vibrancy else stop.vibrancy,
            tint = lerpColor(start.tint, stop.tint, f),
            highlight = lerpHighlight(start.highlight, stop.highlight, f),
            innerShadow = lerpInnerShadow(start.innerShadow, stop.innerShadow, f)
        )
    }

    /**
     * 按压态：透镜带变宽（默认 24dp → 40dp）、底色与高光略微加深。
     *
     * 这是 [com.easytier.ui.glass.backdrop.GlassMaterial.Interactive] 的「按压放大」语义：
     * 手指按下时折射范围扩大，玻璃看起来被压厚了一层 —— 与缩放反馈叠加在一起读作「软」。
     */
    fun pressed(
        spec: GlassMaterialSpec,
        progress: Float,
        lensGrowth: Dp = 16.dp
    ): GlassMaterialSpec {
        val p = progress.coerceIn(0f, 1f)
        if (p <= 0f) return spec
        return spec.copy(
            lensHeightDp = spec.lensHeightDp + lensGrowth * p,
            lensAmountDp = spec.lensAmountDp + lensGrowth * 0.5f * p,
            tint = spec.tint.copy(alpha = (spec.tint.alpha * (1f + 0.18f * p)).coerceIn(0f, 0.92f)),
            highlight = spec.highlight?.copy(
                alpha = (spec.highlight.alpha * (1f + 0.25f * p)).coerceIn(0f, 1f)
            ),
            innerShadow = spec.innerShadow?.copy(
                alpha = (spec.innerShadow.alpha * (1f + 0.4f * p)).coerceIn(0f, 1f)
            )
        )
    }

    /** 按压进度（0..1）。减动效时直接跳变，不做弹簧。 */
    @Composable
    fun rememberPressProgress(pressed: Boolean, reducedMotion: Boolean = false): Float {
        val progress by animateFloatAsState(
            targetValue = if (pressed) 1f else 0f,
            animationSpec = GlassSpring.adapt(GlassSpring.lens, reducedMotion),
            label = "glassMorphPress"
        )
        return progress
    }

    /**
     * 把「基准 paint + 按压进度」折成一个新的 [GlassMaterialPaint]。
     *
     * 只在按压过程中（进度真变了）重建，松手归零后 spec 与基准相等，`remember` 命中缓存。
     */
    @Composable
    fun rememberMorphedPaint(
        base: GlassMaterialPaint,
        progress: Float,
        lensGrowth: Dp = 16.dp
    ): GlassMaterialPaint {
        val spec = remember(base.spec, progress, lensGrowth) {
            pressed(base.spec, progress, lensGrowth)
        }
        return remember(spec) {
            if (spec === base.spec) base else GlassMaterialPaint(spec)
        }
    }

    /** 高光插值：任一侧为 null 时取另一侧（不画的那一侧不参与过渡）。 */
    private fun lerpHighlight(start: Highlight?, stop: Highlight?, fraction: Float): Highlight? {
        if (start == null) return stop
        if (stop == null) return start
        return Highlight(
            width = lerpDp(start.width, stop.width, fraction),
            blurRadius = lerpDp(start.blurRadius, stop.blurRadius, fraction),
            alpha = lerpFloat(start.alpha, stop.alpha, fraction),
            style = if (fraction < 0.5f) start.style else stop.style
        )
    }

    /** 内阴影插值：同上。 */
    private fun lerpInnerShadow(start: InnerShadow?, stop: InnerShadow?, fraction: Float): InnerShadow? {
        if (start == null) return stop
        if (stop == null) return start
        return InnerShadow(
            radius = lerpDp(start.radius, stop.radius, fraction),
            offset = androidx.compose.ui.unit.lerp(start.offset, stop.offset, fraction),
            color = lerpColor(start.color, stop.color, fraction),
            alpha = lerpFloat(start.alpha, stop.alpha, fraction),
            blendMode = if (fraction < 0.5f) start.blendMode else stop.blendMode
        )
    }
}
