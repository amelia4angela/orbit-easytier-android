package com.easytier

import java.io.File

internal fun sanitizeName(name: String): String =
    name.replace(Regex("[/\\\\:*?\"<>|]"), "_").take(64)

internal class ConfigFiles(private val internal: File, private val external: File) {
    fun resolve(name: String): File? {
        // 先比较文件名，再比较目录，避免旧磁贴别名抢在外部原件之前。
        val candidates = linkedSetOf(
            sanitizeName(name),
            name.replace(Regex("[/\\\\:*?\"<>|]"), "_"),
            name.replace(Regex("[^\\w.-]"), "_")
        )
        for (base in candidates) {
            val local = File(internal, "$base.json")
            if (local.isFile) return local
            val backup = File(external, local.name)
            if (backup.isFile) return backup
        }
        return null
    }

    fun read(name: String): String? {
        val file = resolve(name) ?: return null
        val json = file.readText()
        if (file.parentFile != internal) {
            runCatching { file.copyTo(File(internal, file.name)) }
        }
        return json
    }

    fun write(base: String, json: String): Throwable? {
        File(internal, "$base.json").writeText(json)
        return runCatching {
            if (external != internal) File(external, "$base.json").writeText(json)
        }.exceptionOrNull()
    }
}
