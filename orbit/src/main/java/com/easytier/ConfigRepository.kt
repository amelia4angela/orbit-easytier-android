package com.easytier

import android.content.Context
import com.easytier.ui.ConfigState
import java.io.File
import org.json.JSONObject

internal object ConfigRepository {
    private fun files(context: Context): ConfigFiles {
        val dir = File(context.filesDir, "configs").apply { mkdirs() }
        return ConfigFiles(dir, context.getExternalFilesDir("configs") ?: dir)
    }

    @Synchronized
    fun read(context: Context, name: String) = files(context).read(name)

    @Synchronized
    fun save(context: Context, name: String, state: ConfigState) {
        write(files(context), sanitizeName(name), TomlUtils.configStateToJson(state))
    }

    private fun write(files: ConfigFiles, base: String, json: JSONObject) {
        files.write(base, json.toString())?.let {
            AppLogger.w("ConfigRepository", "External config save failed: ${it.message}")
        }
    }

    // 读、补密钥和持久化必须在同一把锁内。界面可能还持有补全前的旧快照。
    @Synchronized
    fun prepare(context: Context, name: String, draft: ConfigState? = null): ConfigState? {
        val files = files(context)
        val file = files.resolve(name)
        val json = file?.let { JSONObject(it.readText()) }
        val saved = json?.let { TomlUtils.jsonToConfigState(it) }
        val cfg = draft ?: saved ?: return null
        if (!cfg.vpnPortalEnabled || WireGuardKey.isValid(cfg.vpnPortalPrivateKey)) return cfg
        val key = saved?.vpnPortalPrivateKey?.takeIf { WireGuardKey.isValid(it) }
            ?: WireGuardKey.generatePrivateKey()
        val fixed = cfg.copy(vpnPortalPrivateKey = key)
        if (draft == null) {
            // 磁贴仅补缺失字段，保留历史配置中当前版本不认识的字段。
            write(files, checkNotNull(file).nameWithoutExtension,
                checkNotNull(json).put("vpnPortalPrivateKey", key))
        } else {
            write(files, sanitizeName(name), TomlUtils.configStateToJson(fixed))
        }
        return fixed
    }
}
