// Adapted from liquid-glass (https://github.com/ntvien/liquid-glass) — Apache-2.0, Copyright ntvien
// and contributors, and Glasmio (https://github.com/NEORUAA/Glasmio) — Apache-2.0, Copyright 2026
// NEORUAA.
// Modified for Orbit (Compose 1.12 / minSdk 23): the material table is pure data expressed as alpha
// values over a white glass base (the library never owns a palette for the host app), each tier
// declares the minimum GlassQualityTier its full look needs, and the specs are pre-built singletons
// so a material lookup never allocates during composition.

package com.easytier.glass

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The five glass materials of the Orbit design system.
 *
 * They are not "levels of blur" (this module never blurs): they are five densities of the same six
 * painted layers, plus one interaction behaviour. Pick by role:
 *
 * | material      | role                                                              |
 * |---------------|-------------------------------------------------------------------|
 * | [Clear]       | floating chrome over busy wallpaper: top bars, nav pills, hints     |
 * | [Regular]     | default card / panel glass                                          |
 * | [Frosted]     | dialogs, sheets, anything that must stay legible over content       |
 * | [Tinted]      | brand-coloured surfaces: primary actions, selected states           |
 * | [Interactive] | anything pressable: buttons, toggles (brighter when pressed)        |
 */
enum class GlassMaterial {

    /** Thinnest glass: mostly the backdrop, a hairline rim, a faint top light. */
    Clear,

    /** The house default: milky white gradient with a visible top highlight. */
    Regular,

    /** Dense, low-transmission white — text on it never fights the backdrop. */
    Frosted,

    /** Regular density + the accent colour mixed into the fill. */
    Tinted,

    /** Regular density with a thicker rim and a highlight that reacts to press/drag. */
    Interactive;

    /** The whole material table lives here — one line per material, no rendering code. */
    val spec: GlassMaterialSpec
        get() = when (this) {
            Clear -> ClearSpec
            Regular -> RegularSpec
            Frosted -> FrostedSpec
            Tinted -> TintedSpec
            Interactive -> InteractiveSpec
        }
}

// ─────────────────────────── the material table ───────────────────────────
// Alpha values are calibrated for a **dark** backdrop; OrbitGlassSurface lifts them by
// GlassDefaults.LightFillGain on a light theme (white glass over a light backdrop needs more body).

private val ClearSpec = GlassMaterialSpec(
    fillTopAlpha = 0.10f,
    fillBottomAlpha = 0.04f,
    tint = { _ -> Color.White.copy(alpha = 0.03f) },   // 中性：不随 accent 染色
    strokeAlpha = 0.20f,
    strokeWidthDp = 0.7.dp,
    highlightAlpha = 0.10f,
    shadowElevationDp = 6.dp,
    innerShadowAlpha = 0.05f,
    cornerSmoothing = 0.55f,
    quality = GlassQualityTier.LITE
)

private val RegularSpec = GlassMaterialSpec(
    fillTopAlpha = 0.22f,
    fillBottomAlpha = 0.13f,
    tint = { _ -> Color.White.copy(alpha = 0.04f) },   // 中性：普通卡片不带任何色相
    strokeAlpha = 0.26f,
    strokeWidthDp = 1.dp,
    highlightAlpha = 0.20f,
    shadowElevationDp = 10.dp,
    innerShadowAlpha = 0.08f,
    cornerSmoothing = 0.60f,
    quality = GlassQualityTier.LITE
)

private val FrostedSpec = GlassMaterialSpec(
    fillTopAlpha = 0.42f,
    fillBottomAlpha = 0.30f,
    tint = { _ -> Color.White.copy(alpha = 0.05f) },   // 中性：密实档也不染色
    strokeAlpha = 0.30f,
    strokeWidthDp = 1.dp,
    highlightAlpha = 0.26f,
    shadowElevationDp = 12.dp,
    innerShadowAlpha = 0.10f,
    cornerSmoothing = 0.65f,
    quality = GlassQualityTier.LITE
)

private val TintedSpec = GlassMaterialSpec(
    fillTopAlpha = 0.20f,
    fillBottomAlpha = 0.12f,
    tint = { accent -> accent.copy(alpha = 0.24f) },
    strokeAlpha = 0.28f,
    strokeWidthDp = 1.dp,
    highlightAlpha = 0.18f,
    shadowElevationDp = 10.dp,
    innerShadowAlpha = 0.09f,
    cornerSmoothing = 0.60f,
    quality = GlassQualityTier.LITE
)

private val InteractiveSpec = GlassMaterialSpec(
    fillTopAlpha = 0.26f,
    fillBottomAlpha = 0.16f,
    tint = { _ -> Color.White.copy(alpha = 0.06f) },   // 中性：按压高光用白，不用蓝
    strokeAlpha = 0.34f,
    strokeWidthDp = 1.2.dp,
    highlightAlpha = 0.32f,
    shadowElevationDp = 14.dp,
    innerShadowAlpha = 0.12f,
    cornerSmoothing = 0.70f,
    // Needs the FULL channel (AGSL refraction) to look complete; until then it renders as LITE.
    quality = GlassQualityTier.FULL
)

/**
 * One material, fully described as data.
 *
 * Deliberately free of Compose state and of the app's palette: the host passes its accent colour and
 * [OrbitGlassSurface] derives every colour from it, so the library cannot drift from the app theme.
 *
 * @param fillTopAlpha white fill alpha at the top edge of the surface (before the light-theme gain)
 * @param fillBottomAlpha white fill alpha at the bottom edge — always lower than the top: glass is
 *   lit from above, and the darker bottom sells the thickness
 * @param tint the accent colour `(accent) -> Color` mixed over the fill; return `Color.Transparent`
 *   for a pure-white material. It takes the accent as an argument because the material table must not
 *   capture a theme value at class-init time
 * @param strokeAlpha rim (edge) opacity. The rim is drawn as a *gradient* so this is the peak value,
 *   reached at the top-left
 * @param strokeWidthDp rim thickness. Below 1dp on a 3x screen the rim reads as a hairline; 1.2dp+
 *   reads as a bevelled edge
 * @param highlightAlpha peak opacity of the top ambient light + top arc highlight
 * @param shadowElevationDp elevation handed to `Modifier.shadow` (framework shadow, not a blur layer)
 * @param innerShadowAlpha darkening at the bottom inside edge — the "glass thickness" cue
 * @param cornerSmoothing continuity of the corner, fed to
 *   [com.easytier.glass.shape.continuousRounded]. Higher materials get smoother corners because they
 *   are also the physically thicker ones
 * @param quality the minimum [GlassQualityTier] at which the *full* look (all six layers) is drawn.
 *   Below it, [OrbitGlassSurface] keeps the fill + rim and skips the decorative layers
 */
@Immutable
data class GlassMaterialSpec(
    val fillTopAlpha: Float,
    val fillBottomAlpha: Float,
    val tint: (Color) -> Color,
    val strokeAlpha: Float,
    val strokeWidthDp: Dp,
    val highlightAlpha: Float,
    val shadowElevationDp: Dp,
    val innerShadowAlpha: Float,
    val cornerSmoothing: Float,
    val quality: GlassQualityTier
)

/** Library-level defaults, so :glass is usable without any app theme attached. */
object GlassDefaults {
    /** Apple system blue — the same accent the Orbit glass layer uses. */
    val Accent = Color(0xFF0A84FF)

    /** Default corner radius for panels and cards. */
    val Radius = 24.dp

    val ContentPadding = 16.dp

    /**
     * Light-theme fill multiplier. On a dark backdrop 22% white already reads as glass; on a light
     * backdrop the same 22% disappears into the background, so the fills are lifted.
     */
    const val LightFillGain = 1.6f
}
