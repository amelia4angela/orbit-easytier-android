// Adapted from Glasmio (https://github.com/NEORUAA/Glasmio) — Apache-2.0, Copyright 2026 NEORUAA
// (glass card composition) and AndroidLiquidGlass (https://github.com/Kyant0/AndroidLiquidGlass) —
// Apache-2.0, Copyright Kyant and contributors (catalog component shapes).
// Modified for Orbit (Compose 1.12 / minSdk 23): the card is a thin wrapper over OrbitGlassSurface —
// one material, one continuous corner, no blur and no third-party AAR.

package com.easytier.glass

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Glass card: the everyday container of the design system.
 *
 * A [OrbitGlassSurface] with a continuous 20dp corner and a column of content. Use [materials]
 * with more body ([GlassMaterial.Frosted]) when the card sits on top of busy content, and
 * [GlassMaterial.Clear] when it floats over a wallpaper and should almost disappear.
 *
 * ```kotlin
 * OrbitGlassCard {
 *     Text("节点延迟")
 *     Text("38 ms")
 * }
 * ```
 */
@Composable
fun OrbitGlassCard(
    modifier: Modifier = Modifier,
    material: GlassMaterial = GlassMaterial.Regular,
    radius: Dp = 20.dp,
    accent: Color = GlassDefaults.Accent,
    dark: Boolean = isSystemInDarkTheme(),
    contentPadding: PaddingValues = PaddingValues(20.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    OrbitGlassSurface(
        material = material,
        modifier = modifier,
        radius = radius,
        accent = accent,
        dark = dark,
        contentPadding = contentPadding,
        contentAlignment = Alignment.TopStart
    ) {
        Column(content = content)
    }
}
