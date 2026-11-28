import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    // Kotlin compilation is built into AGP 9 (no org.jetbrains.kotlin.android here).
    id("org.jetbrains.kotlin.plugin.compose")
}

// Single source of truth for the APK file name / release pipeline artifact name.
val appVersionName = "0.1.7"

android {
    namespace = "com.easytier"
    compileSdk = 37
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.easytier.easytiervpn"
        minSdk = 33
        targetSdk = 34
        versionCode = 9
        versionName = appVersionName
    }

    signingConfigs {
        create("orbit") {
            // Signed with the project's own keystore (see ~/.gradle/gradle.properties)
            storeFile = file(project.findProperty("orbitStoreFile") as String? ?: "/root/.orbit.keystore")
            storePassword = project.findProperty("orbitStorePassword") as String?
            keyAlias = project.findProperty("orbitKeyAlias") as String? ?: "orbit"
            keyPassword = project.findProperty("orbitKeyPassword") as String?
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("orbit")
        }
        debug {
            signingConfig = signingConfigs.getByName("orbit")
        }
    }

    compileOptions {
        // AGP 9 defaults to Java 11 (was 8); AndroidX/Compose 1.12 artifacts are compiled to
        // JVM target 11, so Kotlin cannot inline their bytecode while targeting 1.8.
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        compose = true
    }

    // jniLibs keeps its default location (src/main/jniLibs); the old sourceSets.jniLibs.srcDirs()
    // call is deprecated in AGP 9's DSL and was a no-op, so it's gone.
}

// AGP 9 removed the `applicationVariants` / ApkVariantOutputImpl internal API that used to
// rename the APK. The variant API replacement is onVariants { outputs.forEach { outputFileName } }.
// The APK must stay `Orbit-v<versionName>.apk` — the release pipeline depends on that name.
androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            output.outputFileName.set("Orbit-v$appVersionName.apk")
        }
    }
}

// KGP 2.x: `android.kotlinOptions.jvmTarget` (String) is a hard error, use the compilerOptions DSL.
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

dependencies {
    implementation("org.jetbrains.kotlin:kotlin-stdlib:2.4.10")

    // Compose BOM — single source of truth for all androidx.compose.* versions.
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)

    // Compose UI
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.13.0")
    // Liquid Glass rendering — Kyant0 Backdrop 2.0.1.
    //
    // The only third-party glass dependency. It is read from exactly one place
    // (ui/glass/backdrop/GlassMaterial.kt + ui/glass/effects/GlassRenderer.kt): the public
    // `glassSurface` / `glassCard` / `milkyGlass` / `GlassSurface` APIs of ui/glass are kept
    // unchanged and now render with `Modifier.drawBackdrop` (real backdrop sampling, blur, lens
    // refraction with chromatic dispersion, vibrancy, highlight) instead of the ad-hoc
    // blur + painted rim pipeline. Transitive: io.github.kyant0:shapes (shape SDF for the lens)
    // and org.jetbrains.compose.* 1.12 (Compose Multiplatform android artifacts, which resolve
    // onto the androidx.compose BOM above).
    implementation("io.github.kyant0:backdrop-android:2.0.1")
    // (The old cloudify note below is kept for history only — Backdrop supersedes it.)
    // Liquid Glass rendering (blur / refraction / dispersion) — skydoves/Cloudy
    //
    // DISABLED: cloudy 1.0.0-alpha01 is compiled against Kotlin 2.4.0 + Compose 1.11.x and
    // carries `minCompileSdk=37` AAR metadata. This project is pinned to Kotlin 1.9.22 /
    // Compose BOM 2024.02.00 / AGP 8.2.2 / compileSdk 34, so resolving it fails the build at
    // `checkDebugAarMetadata` (27 AAR-metadata violations) and its 2.4 Kotlin metadata is
    // unreadable by the 1.9.22 compiler anyway. Every published cloudy release (0.1.x -> 1.0.0)
    // needs a Kotlin 2.x toolchain. The glass layer therefore renders with Compose-native
    // primitives (Modifier.blur / RenderEffect on API 31+) behind the same
    // `Modifier.glassSurface(level, radius, intensity)` API, so the library can be dropped back
    // in unchanged once the toolchain is upgraded.
    // implementation("com.github.skydoves:cloudy:1.0.0-alpha01")

    // Lifecycle for Compose
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")

    // Existing deps
    implementation("androidx.appcompat:appcompat:1.6.1")
}
