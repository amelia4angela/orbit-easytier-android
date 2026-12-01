package com.easytier

import android.util.Base64
import java.security.SecureRandom

/**
 * WireGuard 门户的私钥生成。
 *
 * ## 为什么必须由 App 生成
 * 核心侧 `portal_master_and_server_key()` 对私钥是**硬性要求**：
 * ```rust
 * let encoded = config.wireguard_private_key
 *     .as_deref()
 *     .filter(|key| !key.is_empty())
 *     .ok_or_else(|| anyhow!("WireGuard portal requires a dedicated private key"))?;
 * ```
 * proto 里虽然标成 `optional`，但只要启用门户，空私钥就会让实例启动失败
 * （真机日志：`error_msg: "WireGuard portal requires a dedicated private key"`）。
 *
 * ## 为什么不能每次启动随机生成
 * 每个客户端的密钥是用这个 master key 经 HKDF 派生的
 * （`derive_named_key(master, domain, name)`）。一换 master，之前发出去的所有
 * `.conf` 立刻全部失效。所以**生成一次就必须持久化进配置**，跨设备也得带着它。
 *
 * ## 格式
 * 32 字节随机数做 WireGuard/Curve25519 规定的 clamp，再 base64（44 字符）：
 * ```
 * key[0]  &= 248            // 清低 3 位
 * key[31] &= 127; |= 64     // 清最高位，置次高位
 * ```
 */
object WireGuardKey {

    private const val KEY_LEN = 32

    /** 生成一个新的 WireGuard 私钥（base64，44 字符）。 */
    fun generatePrivateKey(): String {
        val key = ByteArray(KEY_LEN)
        SecureRandom().nextBytes(key)
        key[0] = (key[0].toInt() and 248).toByte()
        key[31] = ((key[31].toInt() and 127) or 64).toByte()
        return Base64.encodeToString(key, Base64.NO_WRAP)
    }

    /**
     * 校验是不是一个能用的私钥：base64 能解开且正好 32 字节。
     *
     * 核心对长度有硬校验（`private key must be 32 bytes`），提前挡掉能给出更好的提示。
     */
    fun isValid(key: String): Boolean = try {
        val trimmed = key.trim()
        trimmed.isNotEmpty() && Base64.decode(trimmed, Base64.DEFAULT).size == KEY_LEN
    } catch (_: Throwable) {
        false
    }
}
