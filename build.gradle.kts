plugins {
    id("com.android.application") version "9.5.3" apply false
    // AGP 9 has built-in Kotlin support (android.builtInKotlin defaults to true); the
    // org.jetbrains.kotlin.android plugin is incompatible with AGP 9's new DSL and is gone.
    // The Compose compiler plugin keeps the Kotlin compiler version pinned: a Kotlin plugin
    // loaded anywhere in the build (this one, at 2.4.10) overrides AGP's bundled KGP.
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}
