// Adapted from liquid-glass (https://github.com/ntvien/liquid-glass) — Apache-2.0, Copyright ntvien
// and contributors (multi-layer highlight / rim / inner-outer shadow composition), and from
// AndroidLiquidGlass (https://github.com/Kyant0/AndroidLiquidGlass) — Apache-2.0, Copyright Kyant and
// contributors (glass optics math).
// Modified for Orbit (Compose 1.12 / minSdk 23): six layers are painted with Path + Brush in a single
// DrawScope pass (no shader, no blur, no RenderEffect, no AGSL), the Path is cached in drawWithCache,
// and layer 5/6 are gated on GlassQuality.

package com.easytier.glass

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.easytier.glass.shape.continuousRounded

/**
 * A pane of Orbit glass: six painted layers, no blur.
 *
 * Layer order (bottom → top), all inside one `drawWithCache` pass:
 *
 *  1. **Outer shadow** — `Modifier.shadow` with the same continuous shape. The framework shadow
 *     (not a blur layer) keeps this cheap on API 23 and gives the pane its float.
 *  2. **Base fill** — vertical white gradient [GlassMaterialSpec.fillTopAlpha] → [GlassMaterialSpec.fillBottomAlpha],
 *     then the material's accent tint washed over it.
 *  3. **Inner ambient light** — radial white glow anchored just above the top edge, so the upper half
 *     of the pane reads as "facing the light".
 *  4. **Rim** — a *gradient* stroke: full strength at the top-left, ~20% at the bottom-right. A flat
 *     stroke reads as an outline; a gradient stroke reads as a lit bevel.
 *  5. **Top arc highlight** — a shallow arc hugging the top edge, brightest in the middle, fading to
 *     nothing at both ends. Skipped below the material's quality tier.
 *  6. **Inner shadow** — a dark vertical gradient only in the bottom fifth, *inside* the shape. This
 *     is the thickness cue: without it glass looks like a sticker.
 *
 * Performance rules baked in:
 * * the `Path` is built once per (size, shape) inside `drawWithCache` — never per frame;
 * * pressing only invalidates the draw phase (the interaction state is read inside `onDrawBehind`);
 * * nothing here allocates a shader, a `RenderEffect` or a blur.
 *
 * @param material which of the five materials ([GlassMaterial.spec]) to paint
 * @param shape outline to paint. `null` → [continuousRounded]`(radius, material.spec.cornerSmoothing)`
 * @param radius corner radius used when [shape] is null
 * @param accent brand colour the material's `tint` is derived from
 * @param dark whether the surrounding theme is dark; only affects the fill gain, shadow tint and rim
 * @param interaction optional press/drag state (see [orbitGlassInteraction]) — the surface brightens
 *   as it is pressed
 */
@Composable
fun OrbitGlassSurface(
    material: GlassMaterial,
    modifier: Modifier = Modifier,
    radius: Dp = GlassDefaults.Radius,
    shape: Shape? = null,
    accent: Color = GlassDefaults.Accent,
    dark: Boolean = isSystemInDarkTheme(),
    interaction: GlassInteractionState? = null,
    contentPadding: PaddingValues = PaddingValues(GlassDefaults.ContentPadding),
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit
) {
    val spec = material.spec
    val resolvedShape: Shape = shape ?: remember(radius, spec.cornerSmoothing) {
        continuousRounded(radius, spec.cornerSmoothing)
    }
    val tier = rememberGlassQualityTier()
    // The *full* look (arc + inner shadow) only on devices that can afford this material.
    val fullLook = tier.meets(spec.quality)

    val tint = spec.tint(accent)
    val fillGain = if (dark) 1f else GlassDefaults.LightFillGain
    val shadowColor = Color.Black.copy(alpha = if (dark) 0.55f else 0.16f)

    Box(
        modifier = modifier
            .shadow(
                elevation = spec.shadowElevationDp,
                shape = resolvedShape,
                clip = false,
                ambientColor = shadowColor,
                spotColor = shadowColor
            )
            .clip(resolvedShape)
            .drawWithCache {
                val path = resolvedShape.toPath(size, layoutDirection, this)
                val rimWidth = spec.strokeWidthDp.toPx()
                val arcWidth = 1.4.dp.toPx()

                onDrawBehind {
                    val w = size.width
                    val h = size.height
                    if (w <= 0f || h <= 0f) return@onDrawBehind

                    val press = interaction?.pressFraction ?: 0f
                    val lift = 1f + press * 0.9f

                    // ── 2. base fill ──
                    val fillTop = Color.White.copy(
                        alpha = (spec.fillTopAlpha * fillGain * lift).coerceIn(0f, 0.95f)
                    )
                    val fillBottom = Color.White.copy(
                        alpha = (spec.fillBottomAlpha * fillGain * lift).coerceIn(0f, 0.95f)
                    )
                    drawPath(path, Brush.verticalGradient(listOf(fillTop, fillBottom), 0f, h))

                    // Brand wash over the fill (Transparent for the pure-white materials).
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

                    // ── 3. inner ambient light ──
                    val ambient = (spec.highlightAlpha * (1f + press * 0.6f)).coerceIn(0f, 1f)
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

                    // ── 4. rim: bright top-left, weak bottom-right ──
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

                    if (fullLook) {
                        // ── 5. top arc highlight ──
                        val arcAlpha = (spec.highlightAlpha * (0.65f + 0.35f * press))
                            .coerceIn(0f, 1f)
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

                        // ── 6. inner shadow: the glass has thickness ──
                        val inner = (spec.innerShadowAlpha * (1f + press * 0.5f)).coerceIn(0f, 1f)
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
    ) {
        Box(
            modifier = Modifier.padding(contentPadding),
            contentAlignment = contentAlignment
        ) {
            content()
        }
    }
}

/** The device's render budget, read once per composition. */
@Composable
fun rememberGlassQualityTier(): GlassQualityTier {
    val context = LocalContext.current
    return remember(context) { GlassQuality.current(context) }
}

/** Resolves any [Shape] to a [Path] so it can be painted/measured directly. */
private fun Shape.toPath(size: Size, layoutDirection: LayoutDirection, density: Density): Path =
    when (val outline = createOutline(size, layoutDirection, density)) {
        is Outline.Generic -> outline.path
        is Outline.Rounded -> Path().apply { addRoundRect(outline.roundRect) }
        is Outline.Rectangle -> Path().apply { addRect(outline.rect) }
    }
