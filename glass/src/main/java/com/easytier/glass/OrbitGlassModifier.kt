// Adapted from liquid-glass (https://github.com/ntvien/liquid-glass) — Apache-2.0, Copyright ntvien
// and contributors (six-layer composition), and from AndroidLiquidGlass
// (https://github.com/Kyant0/AndroidLiquidGlass) — Apache-2.0, Copyright Kyant and contributors
// (glass optics math).
// Modified for Orbit (Compose 1.12 / minSdk 23): a **Modifier** form of the same six painted layers,
// so an existing `Box(Modifier.clip(shape).background(fill).glassSurface(...))` can be replaced by a
// single call without touching the layout. No blur, no shader, no RenderEffect, no AGSL.

package com.easytier.glass

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.easytier.glass.shape.continuousRounded

/**
 * Paints Orbit glass **behind an existing composable's content**, without owning a layout.
 *
 * This is the migration entry point: [OrbitGlassSurface] replaces a `Box(...) { content() }`
 * (it adds its own padding and content scope), whereas this modifier is dropped into any modifier
 * chain, so the call site keeps its exact `Modifier.background / .padding / .clickable` order,
 * its measurement, its scroll behaviour and its children.
 *
 * ```kotlin
 * Box(
 *     Modifier
 *         .fillMaxWidth()
 *         .orbitGlass(material = GlassMaterial.Regular, radius = 12.dp)
 *         .padding(16.dp)
 * ) { /* unchanged content */ }
 * ```
 *
 * Guarantees that make it a safe in-place swap:
 * * **Draw-only.** Neither the shadow layer, the clip layer nor `drawWithCache` change the measured
 *   size, so card dimensions are identical before and after the migration.
 * * **One cached path.** The outline `Path` is built once per (size, shape) inside `drawWithCache`;
 *   pressing only invalidates the draw phase (the interaction state is read inside `onDrawBehind`).
 * * **Quality-aware.** [GlassLayerBudget] decides how many layers this device gets; nothing here
 *   reads `SDK_INT` (only [GlassQuality] does).
 * * **Switchable.** `enabled = false` returns `this` untouched — no shadow, no clip, no fill — so a
 *   call site can fall back to its legacy material for A/B comparison.
 *
 * Layer order (bottom → top), all inside one draw pass:
 *
 *  1. outer shadow (`Modifier.shadow` with the same continuous shape, skipped on MINIMAL)
 *  2. base fill: white gradient [GlassMaterialSpec.fillTopAlpha] → [GlassMaterialSpec.fillBottomAlpha]
 *     plus the material's accent wash
 *  3. inner ambient light: radial white glow anchored above the top edge
 *  4. rim: gradient stroke, brightest top-left
 *  5. top arc highlight (skipped on MINIMAL)
 *  6. inner shadow along the bottom fifth — the thickness cue (skipped on MINIMAL)
 *
 * @param material which of the five materials ([GlassMaterial.spec]) to paint
 * @param shape outline to paint. `null` → [continuousRounded]`(radius, spec.cornerSmoothing)`
 * @param radius corner radius used when [shape] is null
 * @param enabled `false` → this modifier is a no-op (transparent), for A/B comparison
 * @param accent brand colour the material's tint is derived from
 * @param dark whether the surrounding theme is dark; affects fill gain, shadow tint and rim
 * @param interaction optional press/drag state (see [orbitGlassInteraction]); the surface brightens
 *   while pressed
 * @param clipContent clip the content (and this modifier's own fill) to [shape]. Default `true` —
 *   same contract as the `clip(shape)` that the legacy chain applies.
 */
@Composable
fun Modifier.orbitGlass(
    material: GlassMaterial = GlassMaterial.Regular,
    shape: Shape? = null,
    radius: Dp = GlassDefaults.Radius,
    enabled: Boolean = true,
    accent: Color = GlassDefaults.Accent,
    dark: Boolean = isSystemInDarkTheme(),
    interaction: GlassInteractionState? = null,
    clipContent: Boolean = true
): Modifier {
    // ── 材质引擎插桩点（全模块唯一一处）──
    // 全局倍率在这里一次性解析成具体 spec：绘制代码一行不动，
    // 所有 orbitGlass / orbitGlassCard 调用者自动跟随全局参数实时变化。
    // 倍率默认 1.0 时 resolve() 返回逐字段相同的 spec —— 引入本层零行为变化。
    val spec = GlassMaterialConfig.resolve(material.spec)
    val appliedRadius = GlassMaterialConfig.resolveRadius(radius)
    val resolvedShape: Shape = shape ?: remember(appliedRadius, spec.cornerSmoothing) {
        continuousRounded(appliedRadius, spec.cornerSmoothing)
    }
    val tier = rememberGlassQualityTier()
    // Two gates, in this order: the device tier picks the parameter ladder, and a material that
    // declares a higher tier than the device (e.g. Interactive needs FULL) drops to fill + rim —
    // same rule OrbitGlassSurface applies, so both entry points agree on what a device may draw.
    val budget = if (tier.meets(spec.quality)) tier.layers() else GlassLayerBudget.Minimal

    // Fully transparent when switched off: no shadow, no clip, no draw — the caller falls back to
    // its legacy chain in that case.
    if (!enabled) return this

    val tint = spec.tint(accent)
    val fillGain = if (dark) 1f else GlassDefaults.LightFillGain
    val shadowColor = Color.Black.copy(alpha = if (dark) 0.55f else 0.16f)

    var result = this
    if (budget.outerShadow) {
        result = result.shadow(
            elevation = spec.shadowElevationDp * budget.shadowGain,
            shape = resolvedShape,
            clip = false,
            ambientColor = shadowColor,
            spotColor = shadowColor
        )
    }
    if (clipContent) result = result.clip(resolvedShape)

    return result.drawWithCache {
        val path = resolvedShape.toOutlinePath(size, layoutDirection, this)
        val rimWidth = spec.strokeWidthDp.toPx()
        val arcWidth = 1.4.dp.toPx()

        onDrawBehind {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@onDrawBehind

            val press = interaction?.pressFraction ?: 0f
            val lift = 1f + press * 0.9f

            // ── 2. base fill (every tier) ──
            val fillTop = Color.White.copy(
                alpha = (spec.fillTopAlpha * fillGain * lift).coerceIn(0f, 0.95f)
            )
            val fillBottom = Color.White.copy(
                alpha = (spec.fillBottomAlpha * fillGain * lift).coerceIn(0f, 0.95f)
            )
            drawPath(path, Brush.verticalGradient(listOf(fillTop, fillBottom), 0f, h))

            if (tint.alpha > 0.001f) {
                drawPath(
                    path,
                    Brush.verticalGradient(
                        listOf(tint, tint.copy(alpha = tint.alpha * 0.55f)),
                        0f,
                        h
                    )
                )
            }

            // ── 3. inner ambient light (LITE and up) ──
            if (budget.ambient) {
                val ambient = (spec.highlightAlpha * budget.highlightGain * (1f + press * 0.6f))
                    .coerceIn(0f, 1f)
                if (ambient > 0.005f) {
                    drawPath(
                        path,
                        Brush.radialGradient(
                            0f to Color.White.copy(alpha = ambient * 0.55f),
                            0.6f to Color.White.copy(alpha = ambient * 0.10f),
                            1f to Color.Transparent,
                            center = Offset(w / 2f, h * 0.05f),
                            radius = maxOf(w, h) * 0.85f
                        )
                    )
                }
            }

            // ── 4. rim (every tier: the edge is what defines the pane) ──
            val rim = (spec.strokeAlpha * (1f + press * 0.45f)).coerceIn(0f, 1f)
            drawPath(
                path,
                Brush.linearGradient(
                    0f to Color.White.copy(alpha = rim),
                    0.4f to Color.White.copy(alpha = rim * 0.55f),
                    1f to Color.White.copy(alpha = rim * 0.22f),
                    start = Offset.Zero,
                    end = Offset(w, h)
                ),
                style = Stroke(width = rimWidth)
            )

            // ── 5. top arc highlight (LITE and up) ──
            if (budget.topArc) {
                val arcAlpha = (spec.highlightAlpha * budget.highlightGain *
                    (0.65f + 0.35f * press)).coerceIn(0f, 1f)
                if (arcAlpha > 0.01f && w > rimWidth * 6f) {
                    // A very wide, very tall ellipse whose apex touches the top edge:
                    // 250°..290° of it is a shallow arc that follows the top.
                    val rx = w * 0.42f
                    val ry = h * 0.90f
                    val apexY = h * 0.90f + rimWidth
                    drawArc(
                        brush = Brush.horizontalGradient(
                            0f to Color.Transparent,
                            0.35f to Color.Transparent,
                            0.5f to Color.White.copy(alpha = arcAlpha),
                            0.65f to Color.Transparent,
                            1f to Color.Transparent
                        ),
                        startAngle = 250f,
                        sweepAngle = 40f,
                        useCenter = false,
                        topLeft = Offset(w / 2f - rx, apexY - ry),
                        size = Size(rx * 2f, ry * 2f),
                        style = Stroke(width = arcWidth, cap = StrokeCap.Round)
                    )
                }
            }

            // ── 6. inner shadow: the glass has thickness (LITE and up) ──
            if (budget.innerShadow) {
                val inner = (spec.innerShadowAlpha * budget.innerShadowGain * (1f + press * 0.5f))
                    .coerceIn(0f, 1f)
                if (inner > 0.005f) {
                    drawPath(
                        path,
                        Brush.verticalGradient(
                            0.55f to Color.Transparent,
                            1f to Color.Black.copy(alpha = inner),
                            startY = 0f,
                            endY = h
                        )
                    )
                }
            }
        }
    }
}

/**
 * How many painted layers a [GlassQualityTier] may draw.
 *
 * This is the **only** place the three tiers turn into concrete draw parameters, so "what does
 * MINIMAL actually skip" has exactly one answer:
 *
 * | tier    | SDK  | outer shadow | ambient | top arc | inner shadow | highlight gain |
 * |---------|------|--------------|---------|---------|--------------|----------------|
 * | FULL    | 33+  | yes          | yes     | yes     | yes          | 1.35 (maxed)   |
 * | LITE    | 29–32| yes          | yes     | yes     | yes          | 0.50 (halved)  |
 * | MINIMAL | 23–28| no           | no      | no      | no           | 0.00           |
 *
 * Until the refraction channel lands, FULL runs the same pure-Canvas renderer with every parameter
 * pushed to its ceiling; it is the shape the future AGSL stage will replace, not a different look
 * today.
 */
internal data class GlassLayerBudget(
    val outerShadow: Boolean,
    val ambient: Boolean,
    val topArc: Boolean,
    val innerShadow: Boolean,
    val highlightGain: Float,
    val innerShadowGain: Float,
    val shadowGain: Float
) {
    companion object {
        /** 33+: every layer, parameters maxed. */
        val Full = GlassLayerBudget(
            outerShadow = true,
            ambient = true,
            topArc = true,
            innerShadow = true,
            highlightGain = 1.35f,
            innerShadowGain = 1.35f,
            shadowGain = 1f
        )

        /** 29–32: same layers, highlights and inner shadow at half strength, lighter drop shadow. */
        val Lite = GlassLayerBudget(
            outerShadow = true,
            ambient = true,
            topArc = true,
            innerShadow = true,
            highlightGain = 0.5f,
            innerShadowGain = 0.5f,
            shadowGain = 0.85f
        )

        /** 23–28: fill + rim only. No shadow layer, no gradients beyond the base one. */
        val Minimal = GlassLayerBudget(
            outerShadow = false,
            ambient = false,
            topArc = false,
            innerShadow = false,
            highlightGain = 0f,
            innerShadowGain = 0f,
            shadowGain = 0f
        )
    }
}

/** The draw budget for this tier. */
internal fun GlassQualityTier.layers(): GlassLayerBudget = when (this) {
    GlassQualityTier.FULL -> GlassLayerBudget.Full
    GlassQualityTier.LITE -> GlassLayerBudget.Lite
    GlassQualityTier.MINIMAL -> GlassLayerBudget.Minimal
}

/** Resolves any [Shape] to a [Path] so it can be painted directly. */
private fun Shape.toOutlinePath(size: Size, layoutDirection: LayoutDirection, density: Density): Path =
    when (val outline = createOutline(size, layoutDirection, density)) {
        is Outline.Generic -> outline.path
        is Outline.Rounded -> Path().apply { addRoundRect(outline.roundRect) }
        is Outline.Rectangle -> Path().apply { addRect(outline.rect) }
    }
