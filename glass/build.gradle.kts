import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.library")
    // Compose compiler; version is pinned once in the root build (2.4.10).
    id("org.jetbrains.kotlin.plugin.compose")
}

/**
 * Orbit Glass Design System.
 *
 * Pure-Canvas glass rendering: every surface is drawn with Path + Brush inside DrawScope.
 * No third-party AAR (they ship minSdk 26/31), no native .so, no Modifier.blur, no AGSL in the
 * minSdk 23 path. Anything that needs API 33+ is gated behind GlassQuality.
 */
android {
    namespace = "com.easytier.glass"
    compileSdk = 37
    buildToolsVersion = "36.0.0"

    defaultConfig {
        // Hard floor: the app ships to Android 6. Everything in this module must work there.
        minSdk = 23
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // api(): the app consumes these types directly (Shape, Brush, Modifier extensions).
    api(platform("androidx.compose:compose-bom:2026.09.00"))

    api("androidx.compose.ui:ui")
    api("androidx.compose.foundation:foundation")
    api("androidx.compose.material3:material3")
    api("androidx.compose.animation:animation")
}
