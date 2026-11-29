// Adapted from AndroidLiquidGlass / Capsule / Shapes (Kyant0) — Apache-2.0, Copyright Kyant and contributors
// plus androidx.graphics.shapes' RoundedPolygon corner smoothing (Apache-2.0, Copyright The Android Open
// Source Project) — https://cs.android.com/androidx/platform/frameworks/support
// Modified for Orbit (Compose 1.12 / minSdk 23): keeps only the axis-aligned rounded rectangle case,
// re-derives the corner in float vectors (no polygon/feature-mapping machinery), caches the Path per
// (size, radius) inside the Shape, and uses Path.arcTo for the corner arc so nothing above API 1 is used.

package com.easytier.glass.shape

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.min
import kotlin.math.sqrt

/** Default continuity: iOS uses ~0.6 for its app-icon and card corners. */
const val DefaultCornerSmoothing = 0.6f

/**
 * A rectangle whose corners are **continuous** (G2 / "squircle"), not circular arcs.
 *
 * Why a plain [androidx.compose.foundation.shape.RoundedCornerShape] is not enough:
 * a circular corner has constant curvature `1/r` while the straight edge next to it has curvature
 * `0`. That curvature step is what the eye reads as the "kink" where the arc meets the edge.
 * A continuous corner replaces the step with a ramp: curvature rises from `0` at the straight edge,
 * through a flanking cubic, to `1/r` on the (shortened) arc in the middle of the corner.
 *
 * ## Geometry (per 90° corner)
 *
 * With `r = cornerRadius` and `s = smoothing ∈ [0,1]`:
 *
 * ```
 *   cut      = r                       // tangent length of the circle (90° corner: tan(45°) = 1)
 *   shoulder = cut * (1 + s)           // where the straight edge actually ends
 *   center   = corner + bisector * r√2 // the rounding circle, radius r
 * ```
 *
 * The corner is built as **three segments**: `flanking → arc → flanking`, mirrored about the 45°
 * bisector.
 *
 * * The flanking cubic starts at `shoulder` on the edge and ends on the circle at
 *   `s`-interpolated position between the edge tangency point and the 45° apex
 *   (`s = 0` → tangency point, `s = 1` → apex, i.e. the arc shrinks to a point).
 * * Its first two control points lie **on the edge line** (`P1` solved along the edge, `P2` on the
 *   edge line), so the cubic leaves the straight edge with exactly zero curvature; and `P1`'s
 *   position along that line is solved so the cubic *arrives* with curvature `1/r`, matching the
 *   arc. Both joins are therefore curvature-continuous (G2), and curvature ramps 0 → ~1.35/r → 1/r
 *   across the corner — the signature of a squircle.
 * * `s = 0` degenerates exactly to a circular corner (both flanking curves collapse to a point),
 *   `s = 1` consumes the whole corner with two cubics and no arc.
 *
 * All of it is `Path` + `Outline` only: no API 33+ feature, no shader, no RenderEffect.
 * Works on minSdk 23 (and lower).
 *
 * @param cornerRadius visual corner radius before smoothing. A corner may not consume more than
 *   half of the shorter side, so the radius is clamped to `min(width, height) / 2`; a shape with
 *   `radius >= min/2` is a capsule/full round.
 * @param smoothing 0 = plain circular corner (same look as `RoundedCornerShape`),
 *   0.6 = iOS-like default ramp, 1 = maximum continuity (the straight edge gives up `2r`, the
 *   corner reads as a very soft superellipse). Values outside `[0,1]` are clamped.
 *
 *   The value is a *request*: the shoulder a continuous corner adds is `r·s` long, so continuity is
 *   only possible while `r·(1+s) <= min(width, height)/2`. On small surfaces (a 40dp-high chip with
 *   a 20dp radius, any capsule) the effective smoothing is reduced automatically — the radius is
 *   never traded away for continuity.
 *
 * ```kotlin
 * Box(Modifier.clip(continuousRounded(24.dp)))          // 24dp iOS-ish card corner
 * Box(Modifier.clip(continuousRounded(16.dp, 1f)))      // softer, more "liquid"
 * Box(Modifier.clip(continuousCapsule()))               // pill, fully rounded short side
 * ```
 */
@Immutable
class ContinuousRoundedShape(
    val cornerRadius: Dp,
    val smoothing: Float = DefaultCornerSmoothing
) : Shape {

    private var cachedWidth = Float.NaN
    private var cachedHeight = Float.NaN
    private var cachedRadiusPx = Float.NaN
    private var cachedPath: Path? = null

    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        if (size.width <= 0f || size.height <= 0f) {
            return Outline.Rectangle(Rect(Offset.Zero, size))
        }
        val radiusPx = with(density) { cornerRadius.toPx() }
        return Outline.Generic(pathFor(size, radiusPx))
    }

    /**
     * Paths are rebuilt only when the *resolved* geometry changes. `createOutline` is called on
     * every measure/layout pass (and on every scroll frame for shapes used in lists), and building
     * 4 corners × 3 curves each frame is measurable on a 2015-era device.
     */
    @Synchronized
    private fun pathFor(size: Size, radiusPx: Float): Path {
        val cached = cachedPath
        if (cached != null &&
            cachedWidth == size.width &&
            cachedHeight == size.height &&
            cachedRadiusPx == radiusPx
        ) {
            return cached
        }
        val path = buildContinuousPath(size, radiusPx, smoothing)
        cachedPath = path
        cachedWidth = size.width
        cachedHeight = size.height
        cachedRadiusPx = radiusPx
        return path
    }

    override fun equals(other: Any?): Boolean =
        other is ContinuousRoundedShape &&
            other.cornerRadius == cornerRadius &&
            other.smoothing == smoothing

    override fun hashCode(): Int = 31 * cornerRadius.hashCode() + smoothing.hashCode()

    override fun toString(): String =
        "ContinuousRoundedShape(radius=$cornerRadius, smoothing=$smoothing)"
}

/**
 * Capsule with continuous ends: the short side is always fully rounded (`radius = min(w,h)/2`),
 * so the "radius" parameter is not needed — pass this to chips, pills, nav indicators, buttons.
 *
 * A capsule has no straight edge on its short axis, so the smoothing shoulder has nowhere to go and
 * the shape resolves to a plain stadium (semicircular ends). [smoothing] is kept for API symmetry
 * with [ContinuousRoundedShape]; it only takes effect on a capsule whose ends are short enough to
 * leave a straight run, which in practice never happens.
 */
@Immutable
class ContinuousCapsuleShape(
    val smoothing: Float = DefaultCornerSmoothing
) : Shape {

    private var cachedWidth = Float.NaN
    private var cachedHeight = Float.NaN
    private var cachedPath: Path? = null

    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        if (size.width <= 0f || size.height <= 0f) {
            return Outline.Rectangle(Rect(Offset.Zero, size))
        }
        return Outline.Generic(pathFor(size))
    }

    @Synchronized
    private fun pathFor(size: Size): Path {
        val cached = cachedPath
        if (cached != null && cachedWidth == size.width && cachedHeight == size.height) {
            return cached
        }
        val path = buildContinuousPath(size, min(size.width, size.height) / 2f, smoothing)
        cachedPath = path
        cachedWidth = size.width
        cachedHeight = size.height
        return path
    }

    override fun equals(other: Any?): Boolean =
        other is ContinuousCapsuleShape && other.smoothing == smoothing

    override fun hashCode(): Int = smoothing.hashCode() * 17 + 1

    override fun toString(): String = "ContinuousCapsuleShape(smoothing=$smoothing)"
}

/** Continuous-corner rounded rectangle. Shorthand for `ContinuousRoundedShape(radius, smoothing)`. */
fun continuousRounded(
    radius: Dp,
    smoothing: Float = DefaultCornerSmoothing
): Shape = ContinuousRoundedShape(radius, smoothing)

/** Continuous capsule (pill). */
fun continuousCapsule(smoothing: Float = DefaultCornerSmoothing): Shape =
    ContinuousCapsuleShape(smoothing)

/** Continuous-corner square: `cornerRadius` in dp, maximum smoothing. Handy for icon tiles. */
fun continuousSquircle(size: Dp, smoothing: Float = 0.8f): Shape =
    ContinuousRoundedShape(size * 0.28f, smoothing)

// ───────────────────────────── geometry ─────────────────────────────

/**
 * Builds the closed outline. Traversal is clockwise on screen (y down):
 * top-right → bottom-right → bottom-left → top-left, each corner emitting
 * `lineTo(shoulder) → flanking cubic → arc → flanking cubic`.
 */
private fun buildContinuousPath(size: Size, radiusPx: Float, smoothing: Float): Path {
    val path = Path()
    val w = size.width
    val h = size.height
    val requestedSmoothing = smoothing.coerceIn(0f, 1f)

    // A corner may eat at most half of the shorter side (two corners share each edge).
    val allowedCut = min(w, h) / 2f
    val cut = min(radiusPx, allowedCut)
    // The smoothing shoulder is cut*(1+s) long, so continuity is only possible while that stays
    // inside the available space: s_eff = (allowedCut - cut) / cut, capped at the requested value.
    // A capsule request (radius >= half the short side) therefore collapses to a plain stadium —
    // it has no straight run left to ramp the curvature over.
    val s = if (cut <= 0f) 0f else min(requestedSmoothing, (allowedCut - cut) / cut)

    if (cut <= 0.01f) {
        path.addRect(Rect(0f, 0f, w, h))
        return path
    }

    // (corner vertex, unit direction to the previous vertex, unit direction to the next vertex)
    val corners = arrayOf(
        Corner(Offset(w, 0f), Offset(-1f, 0f), Offset(0f, 1f)),   // top-right
        Corner(Offset(w, h), Offset(0f, -1f), Offset(-1f, 0f)),   // bottom-right
        Corner(Offset(0f, h), Offset(1f, 0f), Offset(0f, -1f)),   // bottom-left
        Corner(Offset(0f, 0f), Offset(0f, 1f), Offset(1f, 0f))    // top-left
    ).map { it.rounded(cut, s) }

    val first = corners.first()
    path.moveTo(first.start.x, first.start.y)
    for (corner in corners) {
        path.lineTo(corner.start.x, corner.start.y)
        path.cubicTo(
            corner.incoming.c1.x, corner.incoming.c1.y,
            corner.incoming.c2.x, corner.incoming.c2.y,
            corner.incoming.end.x, corner.incoming.end.y
        )
        if (corner.sweepDeg != 0f) {
            path.arcTo(corner.oval, corner.startDeg, corner.sweepDeg, false)
        }
        path.cubicTo(
            corner.outgoing.c1.x, corner.outgoing.c1.y,
            corner.outgoing.c2.x, corner.outgoing.c2.y,
            corner.outgoing.end.x, corner.outgoing.end.y
        )
    }
    path.close()
    return path
}

/** One rectangle corner. [d0] / [d1] are unit vectors from the vertex along each edge. */
private class Corner(val vertex: Offset, val d0: Offset, val d1: Offset)

/** One flanking cubic. [start] → [end] with control points [c1] / [c2]. */
private class Flanking(val start: Offset, val c1: Offset, val c2: Offset, val end: Offset) {
    /** Same curve drawn the other way (for the corner's exit side). */
    fun reversed(): Flanking = Flanking(end, c2, c1, start)
}

private class RoundedCorner(
    val start: Offset,
    val incoming: Flanking,
    val outgoing: Flanking,
    val oval: Rect,
    val startDeg: Float,
    val sweepDeg: Float
)

/**
 * Rounds one corner: the flanking curves plus the arc between them.
 *
 * `cut` is the tangent length (for a 90° corner it equals the radius), so the circle centre sits
 * on the bisector at `r√2` from the vertex.
 */
private fun Corner.rounded(cut: Float, smoothing: Float): RoundedCorner {
    val r = cut
    val center = vertex + unit(d0 + d1) * sqrt(r * r + cut * cut)

    // Where each edge meets the rounding circle.
    val onD0 = vertex + d0 * cut
    val onD1 = vertex + d1 * cut

    val incoming = flanking(center, r, cut, smoothing, d0, onD0, onD1, vertex)
    // The exit side is the same construction drawn backwards: shoulder → circle becomes
    // circle → shoulder, which is the direction the outline travels.
    val outgoing = flanking(center, r, cut, smoothing, d1, onD1, onD0, vertex).reversed()

    val startDeg = angleDegrees(center, incoming.end)
    val endDeg = angleDegrees(center, outgoing.start)
    // A corner sweeps less than 90°, so take the short way round. Sign decides the arc direction,
    // which for a clockwise traversal is positive.
    var sweep = endDeg - startDeg
    while (sweep <= -180f) sweep += 360f
    while (sweep > 180f) sweep -= 360f
    if (abs(sweep) < 0.01f) sweep = 0f

    return RoundedCorner(
        start = incoming.start,
        incoming = incoming,
        outgoing = outgoing,
        oval = Rect(center.x - r, center.y - r, center.x + r, center.y + r),
        startDeg = startDeg,
        sweepDeg = sweep
    )
}

/**
 * Cubic that bridges the straight edge and the circle.
 *
 * * starts at `corner + sideDir * cut * (1 + smoothing)` — the shoulder (straight edge ends here)
 * * ends on the circle, at the point `smoothing` of the way from the edge tangency point to the
 *   45° apex
 * * its end control point is where the circle's tangent at that end point crosses the edge line,
 *   so the curve is tangent to the circle there
 * * its start control point stays **on the edge line** (parameterised by `k` along the edge), which
 *   is what makes the curvature exactly 0 where the cubic meets the straight edge
 * * `k` is *solved*, not guessed: for a cubic the curvature at the last anchor is
 *   `κ(1) = (2/3)·|A×B| / |A|³` with `A = P3-P2`, `B = P1-P2`, so demanding `κ(1) = 1/r` gives
 *   `|A×B| = 3|A|³/(2r)` — linear in `k`, hence a closed form. Both ends of the transition therefore
 *   have matching curvature (0 at the edge, 1/r at the arc): a true G2 join, not a tangent-only one.
 *   Between them curvature peaks at ~1.3–1.4/r, which is exactly what makes a squircle read as
 *   "smoother than a rounded rect".
 */
private fun flanking(
    center: Offset,
    r: Float,
    cut: Float,
    smoothing: Float,
    sideDir: Offset,
    edgePoint: Offset,
    otherEdgePoint: Offset,
    corner: Offset
): Flanking {
    val start = corner + sideDir * (cut * (1f + smoothing))
    val apexwards = lerp(edgePoint, (edgePoint + otherEdgePoint) * 0.5f, smoothing)
    val radiusDir = unit(apexwards - center)
    val end = center + radiusDir * r
    val tangent = Offset(-radiusDir.y, radiusDir.x)
    val endControl = lineIntersection(edgePoint, sideDir, end, tangent)
        ?: return Flanking(start, start, start, end) // smoothing ≈ 0: no transition segment

    // Solve k for κ(1) = 1/r, keeping P1 on the edge line (see the doc above). The target is
    // applied with the sign the un-solved geometry already has, otherwise the two flanks of a
    // corner would bend in opposite senses and the corner would come out asymmetric.
    val a = end - endControl
    val aLen = sqrt(a.x * a.x + a.y * a.y)
    val denom = cross(a, sideDir)
    val b0 = cross(a, start - endControl)
    var k = if (abs(denom) > 1e-6f) {
        val target = 3f * aLen * aLen * aLen / (2f * r) * (if (b0 >= 0f) 1f else -1f)
        (target - b0) / denom
    } else {
        0f
    }
    // Sanity: P1 must stay between the shoulder and the corner, otherwise fall back to the
    // "2/3 from the design tools" heuristic that both Kyant and androidx use.
    if (!k.isFinite() || k > 0f || k < -2f * cut * (1f + smoothing)) {
        k = -cut * (1f + smoothing) / 3f
    }
    return Flanking(start, start + sideDir * k, endControl, end)
}

private fun cross(a: Offset, b: Offset): Float = a.x * b.y - a.y * b.x

private fun lerp(a: Offset, b: Offset, t: Float): Offset =
    Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)

private fun unit(v: Offset): Offset {
    val len = sqrt(v.x * v.x + v.y * v.y)
    return if (len < 1e-6f) Offset.Zero else Offset(v.x / len, v.y / len)
}

private fun angleDegrees(center: Offset, point: Offset): Float =
    Math.toDegrees(atan2((point.y - center.y).toDouble(), (point.x - center.x).toDouble())).toFloat()

/** Intersection of the line through [p0] with direction [d0] and the line through [p1], dir [d1]. */
private fun lineIntersection(p0: Offset, d0: Offset, p1: Offset, d1: Offset): Offset? {
    val n = Offset(-d1.y, d1.x)
    val den = d0.x * n.x + d0.y * n.y
    if (abs(den) < 1e-4f) return null
    val num = (p1.x - p0.x) * n.x + (p1.y - p0.y) * n.y
    return p0 + d0 * (num / den)
}
