package com.easytier.ui

internal const val MAVEN_NOTICE = "THIRD_PARTY_LICENSES.md"
internal const val SOURCE_NOTICE = "SOURCE_AVAILABILITY.md"

internal data class LicenseEntry(
    val name: String,
    val license: String,
    val modified: Boolean,
    val coordinate: String? = null,
    val homepage: String? = null
)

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
        val (group, artifact) = parts
        val name = if (group.startsWith("org.jetbrains.androidx.") ||
            group.startsWith("org.jetbrains.compose.")) "JetBrains / $artifact" else artifact
        LicenseEntry(name, "Apache-2.0", false, coordinate)
    }.sortedBy { it.name.lowercase() }

    val native = LicenseEntry(
        "EasyTier 2.7.2 · JNI / FFI", "LGPL-3.0", true,
        homepage = "https://github.com/EasyTier/EasyTier/tree/2d5d1c9ee8538dbed4e3111f4f19e73a279a7d3c"
    )
    val adaptations = listOf(
        "Kyant0/AndroidLiquidGlass", "Kyant0/Capsule", "Kyant0/Shapes",
        "ntvien/liquid-glass", "NEORUAA/Glasmio", "androidx.graphics.shapes"
    ).map { name ->
        val url = if (name == "androidx.graphics.shapes") {
            "https://github.com/androidx/androidx/tree/b02fe45471656462d4975afbbd6ff4b3814f23b1/graphics/graphics-shapes"
        } else "https://github.com/$name"
        LicenseEntry(name, "Apache-2.0", true, homepage = url)
    }
    return listOf(native) + adaptations + modules
}
