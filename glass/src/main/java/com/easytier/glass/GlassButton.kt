// Adapted from AndroidLiquidGlass (https://github.com/Kyant0/AndroidLiquidGlass) — Apache-2.0,
// Copyright Kyant and contributors (LiquidButton form factor).
// Modified for Orbit (Compose 1.12 / minSdk 23): re-implemented on top of OrbitGlassSurface with a
// press/drag spring state instead of shader uniforms; the click handling is plain Modifier.clickable.

package com.easytier.glass

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.easytier.glass.shape.continuousCapsule

/**
 * Capsule glass button.
 *
 * Press behaviour comes from [orbitGlassInteraction]: the pane squashes to 97%, brightens, and
 * stretches slightly along the drag axis before springing back. No ripple — the glass itself is the
 * feedback.
 *
 * ```kotlin
 * OrbitGlassButton(onClick = { connect() }) {
 *     Icon(Icons.Default.Power, null)
 *     Text("连接")
 * }
 * ```
 */
@Composable
fun OrbitGlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    material: GlassMaterial = GlassMaterial.Interactive,
    accent: Color = GlassDefaults.Accent,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    content: @Composable RowScope.() -> Unit
) {
    val state = rememberGlassInteractionState()
    val interactionSource = remember { MutableInteractionSource() }

    OrbitGlassSurface(
        material = material,
        modifier = modifier
            .alpha(if (enabled) 1f else 0.5f)
            .orbitGlassInteraction(state, enabled = enabled)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            ),
        shape = continuousCapsule(),
        accent = accent,
        interaction = state,
        contentPadding = contentPadding,
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = content
        )
    }
}
