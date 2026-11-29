package com.easytier.ui

import android.content.Context
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Wallhaven 高清壁纸源（官方 API v1）。
 *
 * 为什么要有这个文件：原来的背景源是三个「随机图端点」（t.alcy.cc / loliapi / waifu.pics），
 * **分辨率完全不可控** —— 返回 800×1200 也照用，这就是「背景不高清」的直接原因。
 *
 * 本文件只做一件事：**问 API 要一张竖屏、SFW、够大的图的「原图** [path] **地址」**，
 * 并把它自带的元数据（尺寸 / 字节数 / 详情页 / 作者）一起带回来给上层落盘。
 *
 * 关键约束（对应 API 文档 https://wallhaven.cc/help/api）：
 * - **只用 `path`（原图）**，`thumbs.small` / `thumbs.large` / `thumbs.original` 是缩略图，禁止当背景。
 * - `purity=100` = 仅 SFW；NSFW 需要 API key，本项目不需要也不传。
 * - `categories=010` = 只 anime（general/anime/people 三位开关）。
 * - `ratios=9x16` = 竖屏；`atleast=WxH` = 最低分辨率。
 * - 限流 **45 次/分钟**，超了返回 429 —— 这里遇到 429 直接放弃（不重试、不拖长首屏）。
 * - 每页固定 24 条。
 */
object WallhavenSource {

    /** 一张候选壁纸。字段全部来自 API 响应，不做臆造。 */
    data class Wallpaper(
        val id: String,
        /** 原图直链（API 的 `path` 字段）。绝不使用 thumbs.* */
        val imageUrl: String,
        /** 作品详情页，用于追溯来源 / 作者 */
        val pageUrl: String,
        val width: Int,
        val height: Int,
        val fileSizeBytes: Long,
        val fileType: String,
        val category: String,
        val uploader: String?,
        val source: String,
        val colors: List<String>
    ) {
        val megapixels: Double get() = (width.toLong() * height.toLong()) / 1_000_000.0
        val ratio: Float get() = if (height > 0) width.toFloat() / height else 0f
    }

    private const val API = "https://wallhaven.cc/api/v1/search"

    // 移动端友好 UA：API 是公开的，但带上身份便于对方识别（不伪造浏览器）
    private const val UA = "OrbitEasytier/0.1.9 (Android; +https://github.com/amelia4angela/orbit-easytier-android)"

    private const val TIMEOUT_MS = 12_000
    /** 响应体上限：24 条元数据最多几十 KB，1MB 足够，防止被塞大响应 */
    private const val MAX_JSON_BYTES = 1_048_576

    /** 竖屏目标比例窗口：0.48 (9:18.75) ~ 0.72 (3:4.16)，覆盖 9:16 / 9:19.5 / 9:20 等常见手机比例 */
    private const val MIN_RATIO = 0.45f
    private const val MAX_RATIO = 0.75f

    /**
     * 搜一张可用的竖屏高清图。
     *
     * 分三档降级（宁可给稍小的竖屏图，也不给被拉伸的糊图）：
     * 1. ≥1440×2560 + 9:16 —— 用户要求的首选规格
     * 2. ≥1080×1920 + 9:16 —— 主流手机原生分辨率
     * 3. ≥1080×1920 不限比例 —— 只要求够大，最后仍按比例窗口筛竖屏
     *
     * @param tag 可选标签（如 "landscape"），null 表示不限 tag，按 toplist 取
     * @return 选中的原图信息；网络失败 / 429 / 无合格结果 → null（调用方回退旧端点）
     */
    fun search(tag: String? = null, page: Int = 1): Wallpaper? {
        val tiers = listOf(
            "atleast=1440x2560&ratios=9x16" to "首选 1440x2560 竖屏",
            "atleast=1080x1920&ratios=9x16" to "降级 1080x1920 竖屏",
            "atleast=1080x1920" to "兜底 1080x1920 不限比例"
        )
        for ((spec, _) in tiers) {
            val list = queryOnce(tag, spec, page) ?: continue
            pick(list)?.let { return it }
        }
        return null
    }

    private fun queryOnce(tag: String?, spec: String, page: Int): List<Wallpaper>? {
        val sb = StringBuilder(API)
        sb.append("?categories=010")   // 只 anime
        sb.append("&purity=100")       // 只 SFW
        sb.append("&sorting=toplist&order=desc")
        sb.append("&page=").append(page.coerceAtLeast(1))
        if (spec.isNotEmpty()) sb.append('&').append(spec)
        if (!tag.isNullOrBlank()) sb.append("&q=").append(encode(tag))

        val body = get(sb.toString()) ?: return null
        return parse(body)
    }

    /**
     * 解析 `{ "data": [ {...}, ... ] }`。
     * 单条解析失败不影响其它条（API 偶尔会缺 uploader / source）。
     */
    private fun parse(json: ByteArray): List<Wallpaper> = runCatching {
        val arr = JSONObject(String(json, Charsets.UTF_8)).optJSONArray("data")
            ?: return@runCatching emptyList()
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                // path 才是原图；thumbs.* 一律不碰
                val path = o.optString("path").orEmpty()
                if (!path.startsWith("https://")) continue
                val w = o.optInt("dimension_x", 0)
                val h = o.optInt("dimension_y", 0)
                if (w <= 0 || h <= 0) continue
                add(
                    Wallpaper(
                        id = o.optString("id").orEmpty(),
                        imageUrl = path,
                        pageUrl = o.optString("url").orEmpty(),
                        width = w,
                        height = h,
                        fileSizeBytes = o.optLong("file_size", 0L),
                        fileType = o.optString("file_type").orEmpty(),
                        category = o.optString("category").orEmpty(),
                        uploader = o.optJSONObject("uploader")?.optString("username")
                            ?.takeIf { it.isNotBlank() },
                        source = o.optString("source").orEmpty(),
                        colors = runCatching {
                            val c = o.optJSONArray("colors") ?: return@runCatching emptyList<String>()
                            (0 until c.length()).map { c.optString(it) }
                        }.getOrDefault(emptyList())
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    /**
     * 从候选里挑一张：
     * 1. 先按竖屏比例窗口过滤（避免把 16:9 横图拿来 Crop 掉两边）
     * 2. 再按像素数取最大（真·高清优先）
     * 3. 同像素数时取字节数大的（细节更多）
     */
    private fun pick(list: List<Wallpaper>): Wallpaper? =
        list.filter { it.ratio in MIN_RATIO..MAX_RATIO }
            .maxWithOrNull(compareBy({ it.megapixels }, { it.fileSizeBytes }))

    // ── HTTP ────────────────────────────────────────────────────────────────

    private fun get(url: String): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            // 429 = 超过 45 次/分钟，401 = key 无效（本项目不传 key，只可能是被限流波及）
            if (code != HttpURLConnection.HTTP_OK) return null

            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream(16 * 1024)
                val buf = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_JSON_BYTES) return null   // 异常大响应，放弃
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun encode(s: String): String =
        java.net.URLEncoder.encode(s, "UTF-8")
}
