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
    compileSdkMinorVersion = 2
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
    api(platform("androidx.compose:compose-bom:2026.11.01"))

    api("androidx.compose.ui:ui")
    api("androidx.compose.foundation:foundation")
    api("androidx.compose.material3:material3")
    api("androidx.compose.animation:animation")

    // Haze 2.1.0 —— 真·背景采样模糊（hazeSource 记录内容 → hazeBlur/hazeGlass 采样后绘制）。
    // 审计结论：haze-android 2.1.0 的 AAR manifest 是 minSdkVersion=23，与本项目一致；
    // 它要求 Compose 1.12 + AGP 9 + Kotlin 2.4，本模块（AGP 9.3.2 / Compose BOM 2026.09.00）满足。
    // 三个 artifact 必须同版本：
    //   haze        核心（状态 + 源捕获 + 自定义 effect API）
    //   haze-blur   模糊（hazeBlur / HazeMaterials 预设）
    //   haze-glass  折射玻璃（hazeGlass / GlassStyle，本质是带折射的模糊）
    api("dev.chrisbanes.haze:haze:2.1.0")
    api("dev.chrisbanes.haze:haze-blur:2.1.0")
    api("dev.chrisbanes.haze:haze-glass:2.1.0")
}
