package com.easytier.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.graphics.Color
import com.easytier.ui.glass.GlassMotion
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.easytier.ui.glass.effects.animatorDurationScale
import com.easytier.ui.glass.effects.isPowerSaveMode
import com.easytier.ui.theme.PerformanceMode
import com.easytier.ui.theme.ThemePreferencesRepository

enum class OrbitMotionMode { Full, Reduced, Off }

val LocalOrbitMotion = compositionLocalOf { OrbitMotionMode.Full }

private fun Context.motionMode(): OrbitMotionMode = when {
    !ThemePreferencesRepository.isAnimationEnabled(this) -> OrbitMotionMode.Off
    animatorDurationScale(this) == 0f -> OrbitMotionMode.Off
    ThemePreferencesRepository.performanceMode(this) == PerformanceMode.POWER_SAVE -> OrbitMotionMode.Off
    isPowerSaveMode(this) || (getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).isLowRamDevice ->
        OrbitMotionMode.Reduced
    else -> OrbitMotionMode.Full
}

internal fun ComponentActivity.setOrbitContent(content: @Composable () -> Unit) {
    setContent {
        var mode by remember { mutableStateOf(motionMode()) }
        DisposableEffect(this@setOrbitContent) {
            fun refresh() { mode = motionMode() }
            val prefs = ThemePreferencesRepository.prefs(this@setOrbitContent)
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refresh() }
            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = refresh()
            }
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = refresh()
            }
            val resume = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) refresh()
            }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            contentResolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer
            )
            ContextCompat.registerReceiver(
                this@setOrbitContent, receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            lifecycle.addObserver(resume)
            refresh()
            onDispose {
                lifecycle.removeObserver(resume)
                unregisterReceiver(receiver)
                contentResolver.unregisterContentObserver(observer)
                prefs.unregisterOnSharedPreferenceChangeListener(listener)
            }
        }
        CompositionLocalProvider(LocalOrbitMotion provides mode, content = content)
    }
}

@Composable
internal fun <T> motionSpec(full: FiniteAnimationSpec<T>): FiniteAnimationSpec<T> =
    when (LocalOrbitMotion.current) {
        OrbitMotionMode.Full -> full
        OrbitMotionMode.Reduced -> tween(80, easing = HarmonyEasing)
        OrbitMotionMode.Off -> snap()
    }

@Composable
internal fun motionColor(target: Color, duration: Int = GlassMotion.Icon): Color {
    if (LocalOrbitMotion.current == OrbitMotionMode.Off) return target
    return animateColorAsState(
        target, motionSpec(tween(duration, easing = HarmonyEasing)), label = "orbitColor"
    ).value
}

/** Fade only the new result, without retaining a previous value (e.g. an unmasked IP). */
@Composable
internal fun Modifier.resultFade(revision: Any?): Modifier {
    val mode = LocalOrbitMotion.current
    if (mode == OrbitMotionMode.Off || revision == null) return this
    val opacity = remember(revision) { Animatable(0.45f) }
    val spec = motionSpec(GlassMotion.quick)
    LaunchedEffect(opacity, mode) { opacity.animateTo(1f, spec) }
    return graphicsLayer { alpha = opacity.value }
}
