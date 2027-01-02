import com.android.build.api.variant.FilterConfiguration
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    // Kotlin compilation is built into AGP 9 (no org.jetbrains.kotlin.android here).
    id("org.jetbrains.kotlin.plugin.compose")
}

// Single source of truth for the APK file name / release pipeline artifact name.
val appVersionName = "1.0.32"

val licenseAssets = layout.buildDirectory.dir("generated/licenseAssets")
val generateLicenseAssets = tasks.register<Sync>("generateLicenseAssets") {
    val version = appVersionName
    inputs.property("appVersionName", version)
    from("src/main/licenseTemplates")
    into(licenseAssets)
    filteringCharset = "UTF-8"
    filter { line: String -> line.replace("{{VERSION}}", version) }
}

tasks.named("preBuild") { dependsOn(generateLicenseAssets) }

tasks.withType<Test>().configureEach {
    dependsOn(generateLicenseAssets)
    inputs.dir(licenseAssets)
    systemProperty("licenseAssets", licenseAssets.get().dir("licenses").asFile.absolutePath)
}

android {
    sourceSets.getByName("main").assets.srcDir(licenseAssets.get().asFile)

    namespace = "com.easytier"
    compileSdk = 37
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.easytier.easytiervpn"
        minSdk = 23
        targetSdk = 34
        versionCode = 102
        versionName = appVersionName

        // 「检查更新」的默认通道 —— 跟随这个包本身的性质：
        //   稳定版包（1.0.0）      → "stable"，默认只提示正式版
        //   开发版包（1.1.0-beta） → "dev"，默认提示最新 prerelease
        // 用户在设置里手动切换后以用户选择为准（存在 SharedPreferences）。
        // **发不同性质的包时改这一行即可**，不用动 Kotlin 代码。
        buildConfigField("String", "DEFAULT_UPDATE_CHANNEL", "\"stable\"")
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

    // 按 ABI 拆包：单 ABI 包只带一份 .so（约 30MB），通用包带四份（约 92MB）。
    // 老设备（armeabi-v7a / x86 32 位）装单包能省一半体积和安装时间。
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
            // 同时产出一个全 ABI 的通用包，兼容「不确定设备架构」的分发场景
            isUniversalApk = true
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
        // 与 :glass 模块保持一致（那边是 17）。两模块 jvmTarget 不一致时，
        // :orbit 消费 :glass 的 17 字节码要依赖 AGP 的 desugar 兜底，
        // 一旦 :glass 用到 Java 17 语言特性就可能出现校验错误。
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    // jniLibs keeps its default location (src/main/jniLibs); the old sourceSets.jniLibs.srcDirs()
    // call is deprecated in AGP 9's DSL and was a no-op, so it's gone.
}

// AGP 9 removed the `applicationVariants` / ApkVariantOutputImpl internal API that used to
// rename the APK. The variant API replacement is onVariants { outputs.forEach { outputFileName } }.
//
// **必须按 ABI 加后缀**：开了 abi splits 之后每个 split 都是一个独立 output，
// 全设成同一个 `Orbit-v<ver>.apk` 会让它们互相抢文件，packageDebug 直接报
//   `Location not within channel boundaries`
//   `Failed to create '.../Orbit-v<ver>.apk'`
// 通用包（universal）没有 ABI filter，suffix 为空 → 名字仍是 `Orbit-v<ver>.apk`，
// 单 ABI 包则是 `Orbit-v<ver>-<abi>.apk`。
androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            val abi = output.filters
                .firstOrNull { it.filterType == FilterConfiguration.FilterType.ABI }
                ?.identifier
            output.outputFileName.set(
                if (abi.isNullOrBlank()) "Orbit-v$appVersionName.apk"
                else "Orbit-v$appVersionName-$abi.apk"
            )
        }
    }
}

// KGP 2.x: `android.kotlinOptions.jvmTarget` (String) is a hard error, use the compilerOptions DSL.
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("org.jetbrains.kotlin:kotlin-stdlib:2.4.21")

    // 纯 JVM 单测（ACL 序列化的 round-trip 校验）。不需要设备，assembleDebug 不会跑，
    // 用 ./gradlew testDebugUnitTest 触发。
    testImplementation("junit:junit:4.13.2")
    // Android 的 org.json 在 JVM 单测里是抛 "not mocked" 的 stub，
    // 而 TomlUtils 的 JSON 往返是本次要测的重点 —— 补一份真实实现。
    testImplementation("org.json:json:20240303")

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

    // Orbit Glass Design System (pure-Canvas, minSdk 23, no third-party glass AAR).
    implementation(project(":glass"))
}
