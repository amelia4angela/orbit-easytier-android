package com.easytier.ui

internal const val MAVEN_NOTICE = "THIRD_PARTY_LICENSES.md"
internal const val SOURCE_NOTICE = "SOURCE_AVAILABILITY.md"

internal data class LicenseEntry(
    val name: String,
    val license: String,
    val modified: Boolean,
    val coordinate: String? = null,
    val homepage: String,
    val glass: GlassAttribution? = null
)

internal data class GlassAttribution(val snapshot: String, val useZh: String, val useEn: String)

private fun glassEntry(
    name: String, snapshot: String, useZh: String, useEn: String
): LicenseEntry {
    val url = if (name == "androidx.graphics.shapes") {
        "https://github.com/androidx/androidx/blob/$snapshot/graphics/graphics-shapes/" +
            "src/commonMain/kotlin/androidx/graphics/shapes/RoundedPolygon.kt"
    } else "https://github.com/$name/tree/$snapshot"
    return LicenseEntry(
        name, "Apache-2.0", true, homepage = url,
        glass = GlassAttribution(snapshot, useZh, useEn)
    )
}

internal fun licenseUrl(id: String): String? = when (id) {
    "Apache-2.0" -> "https://www.apache.org/licenses/LICENSE-2.0"
    "GPL-3.0", "GPL-3.0-only" -> "https://www.gnu.org/licenses/gpl-3.0.html"
    "LGPL-3.0" -> "https://www.gnu.org/licenses/lgpl-3.0.html"
    else -> null
}

private fun projectUrl(group: String, artifact: String, version: String): String = when {
    group == "androidx.compose" && artifact == "compose-bom" ->
        "https://developer.android.com/develop/ui/compose/bom"
    group.startsWith("androidx.") -> {
        val family = group.removePrefix("androidx.").replace('.', '-')
        "https://developer.android.com/jetpack/androidx/releases/$family"
    }
    group.startsWith("org.jetbrains.androidx.") || group.startsWith("org.jetbrains.compose.") ->
        "https://github.com/JetBrains/compose-multiplatform"
    group == "org.jetbrains.kotlin" -> "https://github.com/JetBrains/kotlin"
    group == "org.jetbrains.kotlinx" && artifact.startsWith("kotlinx-coroutines-") ->
        "https://github.com/Kotlin/kotlinx.coroutines"
    group == "org.jetbrains.kotlinx" && artifact.startsWith("kotlinx-serialization-") ->
        "https://github.com/Kotlin/kotlinx.serialization"
    group == "org.jetbrains" && artifact == "annotations" -> "https://github.com/JetBrains/java-annotations"
    group == "com.google.guava" -> "https://github.com/google/guava"
    group == "dev.chrisbanes.haze" -> "https://github.com/chrisbanes/haze"
    group == "org.jspecify" -> "https://github.com/jspecify/jspecify"
    else -> "https://search.maven.org/artifact/$group/$artifact/$version"
}

// The releaseRuntimeClasspath block in the bundled notice declares Apache-2.0
// for every coordinate, including BOMs and inherited POM declarations.
internal fun licenseInventory(notice: String): List<LicenseEntry> {
    val coordinates = notice.substringAfter("## Android releaseRuntimeClasspath", "")
        .substringAfter("```", "").substringBefore("```", "")
        .lines().map { it.trim() }.filter { it.isNotEmpty() }
    require(coordinates.isNotEmpty() && "All entries below declare Apache-2.0" in notice)
    val modules = coordinates.map { coordinate ->
        val parts = coordinate.split(':')
        require(parts.size == 3 && parts.none { it.isBlank() })
        val (group, artifact, version) = parts
        val name = if (group.startsWith("org.jetbrains.androidx.") ||
            group.startsWith("org.jetbrains.compose.")) "JetBrains / $artifact" else artifact
        LicenseEntry(name, "Apache-2.0", false, coordinate, projectUrl(group, artifact, version))
    }.sortedBy { it.name.lowercase() }

    val native = LicenseEntry(
        "EasyTier 2.7.2 · JNI / FFI", "LGPL-3.0", true,
        homepage = "https://github.com/EasyTier/EasyTier"
    )
    // Review snapshots from glass-NOTICE.txt
    val adaptations = listOf(
        glassEntry(
            "Kyant0/AndroidLiquidGlass", "eb4a0ea2e17542ea28c2e71088f7dd9acf77aad5",
            "连续圆角几何与玻璃光学计算。",
            "Continuous corner geometry and glass optics calculations."
        ),
        glassEntry(
            "Kyant0/Capsule", "917665171fb10183660b50631c24d13df28bd773",
            "胶囊形状的连续圆角几何。",
            "Continuous corner geometry for capsule shapes."
        ),
        glassEntry(
            "Kyant0/Shapes", "032af02e0ee88bd050d77997f25dd8adc2c49e1d",
            "连续圆角矩形的几何构造。",
            "Geometry of continuous rounded rectangles."
        ),
        glassEntry(
            "ntvien/liquid-glass", "0f7bffe5779305fd15072790463c1d6be1db70d5",
            "多层高光、边缘描边、内外阴影合成与玻璃质量档位。",
            "Layered highlights, edge strokes, inner and outer shadows, and glass quality tiers."
        ),
        glassEntry(
            "NEORUAA/Glasmio", "7a2ef85c3f4db7b82a138d480dbe0525af8a98da",
            "玻璃偏好项、面板和弹窗的组件组合参考。",
            "Composition reference for glass preferences, sheets and dialogs."
        ),
        glassEntry(
            "androidx.graphics.shapes", "b02fe45471656462d4975afbbd6ff4b3814f23b1",
            "参考 RoundedPolygon 的过渡曲线构造，平滑连接直边与圆角。",
            "RoundedPolygon flanking curves for smooth joins between straight edges and corner arcs."
        )
    )
    return listOf(native) + adaptations + modules
}
