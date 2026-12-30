package com.easytier.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.easytier.ui.glass.GlassMotion

@Composable
internal fun OrbitExpandableContent(
    expanded: Boolean,
    spacing: Dp = 0.dp,
    fadeOnly: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val mode = LocalOrbitMotion.current
    if (!expanded && mode == OrbitMotionMode.Off) return
    val resize = mode == OrbitMotionMode.Full && !fadeOnly
    val enter = when {
        mode == OrbitMotionMode.Off -> EnterTransition.None
        !resize -> fadeIn(tween(100, easing = HarmonyEasing))
        else -> expandVertically(tween(GlassMotion.Expand, easing = HarmonyEasing), Alignment.Top) +
            fadeIn(tween(160, 35, HarmonyEasing))
    }
    val exit = when {
        mode == OrbitMotionMode.Off -> ExitTransition.None
        !resize -> fadeOut(tween(100, easing = HarmonyEasing))
        else -> shrinkVertically(tween(GlassMotion.Collapse, easing = HarmonyEasing), Alignment.Top) +
            fadeOut(tween(100, easing = HarmonyEasing))
    }
    // Keep a stable content call site when changing modes with a field focused.
    AnimatedVisibility(visible = expanded, enter = enter, exit = exit) {
        Column(verticalArrangement = Arrangement.spacedBy(spacing), content = content)
    }
}

@Composable
internal fun Modifier.expansionArrow(expanded: Boolean): Modifier {
    val target = if (expanded) 180f else 0f
    val angle = if (LocalOrbitMotion.current == OrbitMotionMode.Full) animateFloatAsState(
        target, tween(180, easing = HarmonyEasing), label = "expandArrow"
    ) else null
    return graphicsLayer { rotationZ = angle?.value ?: target }
}

/** Keep the last message readable during exit, even if typing clears validation immediately. */
@Composable
internal fun OrbitValidationMessage(error: String?, content: @Composable (String) -> Unit) {
    OrbitExpandableContent(error != null) {
        var previous by remember { mutableStateOf(error.orEmpty()) }
        if (error != null) SideEffect { previous = error }
        content(error ?: previous)
    }
}
