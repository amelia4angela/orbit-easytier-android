// Adapted from liquid-glass (https://github.com/ntvien/liquid-glass) — Apache-2.0, Copyright ntvien
// and contributors
// Modified for Orbit (Compose 1.12 / minSdk 23): the tier is derived from Build.VERSION.SDK_INT plus
// the device's own low-RAM / battery-saver flags instead of library-internal render probing, and the
// FULL channel is reserved (no AGSL in this module yet) so every tier is served by the same
// pure-Canvas renderer until the refraction stage lands.

package com.easytier.glass

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager

/**
 * Rendering budget for the glass layer.
 *
 * Ordered from most to least capable: [FULL] > [LITE] > [MINIMAL] (`ordinal` grows as the budget
 * shrinks, so `tier.ordinal <= other.ordinal` means "at least as capable").
 */
enum class GlassQualityTier {
    /** API 33+: reserved for the refraction/dispersion channel (AGSL RuntimeShader) in a later stage. */
    FULL,

    /** API 29+: full multi-layer Canvas composition (all six layers). */
    LITE,

    /** API 23–28: flat gradient + rim only; decorative highlights/inner shadow are skipped. */
    MINIMAL
}

/**
 * Decides which [GlassQualityTier] this device runs.
 *
 * Rules, in order:
 *  1. [Build.VERSION.SDK_INT] picks the *ceiling* (33+ → FULL, 29+ → LITE, else MINIMAL).
 *  2. A low-RAM device (`ActivityManager.isLowRamDevice`) drops one tier — the 2015-era phones that
 *     still run minSdk 23 hardware are exactly the ones that cannot afford per-frame gradient work.
 *  3. Android's battery saver drops one tier as well (fewer animations + fewer layers).
 *
 * This is the **only** place in the module allowed to read `SDK_INT`: everything downstream just
 * asks for a tier, so no 33+ API can leak into a minSdk 23 code path by accident.
 */
object GlassQuality {

    /** Pure decision function — no Context, so it is trivially testable. */
    fun resolve(sdkInt: Int, lowRamDevice: Boolean, powerSaveMode: Boolean): GlassQualityTier {
        val ceiling = when {
            sdkInt >= 33 -> GlassQualityTier.FULL
            sdkInt >= 29 -> GlassQualityTier.LITE
            else -> GlassQualityTier.MINIMAL
        }
        var tier = ceiling
        if (lowRamDevice) tier = tier.degraded()
        if (powerSaveMode) tier = tier.degraded()
        return tier
    }

    /** Tier for the current device. Cheap enough to call once per screen, not per frame. */
    fun current(context: Context): GlassQualityTier {
        val app = context.applicationContext
        val activityManager = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val powerManager = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
        return resolve(
            sdkInt = Build.VERSION.SDK_INT,
            // isLowRamDevice: API 19, isPowerSaveMode: API 21 — both safe at minSdk 23.
            lowRamDevice = activityManager?.isLowRamDevice == true,
            powerSaveMode = powerManager?.isPowerSaveMode == true
        )
    }
}

/** One step down, saturating at [GlassQualityTier.MINIMAL]. */
fun GlassQualityTier.degraded(): GlassQualityTier = when (this) {
    GlassQualityTier.FULL -> GlassQualityTier.LITE
    GlassQualityTier.LITE -> GlassQualityTier.MINIMAL
    GlassQualityTier.MINIMAL -> GlassQualityTier.MINIMAL
}

/** `true` when this device can afford everything [required] asks for. */
fun GlassQualityTier.meets(required: GlassQualityTier): Boolean = ordinal <= required.ordinal
