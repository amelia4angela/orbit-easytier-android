package com.easytier

import java.io.File

private val reserved = Regex("""[/\\:*?"<>|]""")

internal fun sanitizeName(name: String): String = name.replace(reserved, "_").take(64)

internal class ConfigFiles(private val internal: File, private val external: File) {
    fun resolve(name: String): File? {
        // 只兼容未截断的原名。空格、中文等替换成下划线后，即使只有一个文件也无法确认来源。
        val candidates = linkedSetOf(sanitizeName(name), name.replace(reserved, "_"))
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

    // 在同一目录写完临时文件再替换内容，写入中断时保留原件和原文件名。
    private fun save(dir: File, base: String, json: String) {
        val temp = File.createTempFile("config-", ".tmp", dir)
        try {
            temp.writeText(json)
            check(temp.renameTo(File(dir, "$base.json"))) { "Cannot save profile: $base" }
        } finally {
            temp.delete()
        }
    }

    fun write(base: String, json: String): Throwable? {
        save(internal, base, json)
        return runCatching {
            if (external != internal) save(external, base, json)
        }.exceptionOrNull()
    }
}
