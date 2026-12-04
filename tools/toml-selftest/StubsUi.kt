package com.easytier.ui

/**
 * 桩：真实 `AclConfig` 在 ui/AclState.kt。自测只跑 TOML 生成，只需要
 * `enabled` 这一个被 TomlUtils 读到的字段。
 */
class AclConfig {
    val enabled: Boolean = false
}

/** 桩：真实实现见 ui/AclToml.kt（依赖 Compose）。ACL 段由 Gradle 单测覆盖。 */
object AclToml {
    fun toToml(config: AclConfig): String = ""
    fun parse(raw: String): AclConfig = AclConfig()
}
