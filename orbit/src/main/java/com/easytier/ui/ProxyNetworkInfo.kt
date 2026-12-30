package com.easytier.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URL

/**
 * Physical transport the app is currently on.
 *
 * [OTHER] exists because a VPN (our own EasyTier TUN, or another app's) can be the active
 * network while no Wi-Fi/Cellular/Ethernet transport can be resolved — labelling that "无网络"
 * would be a lie, so it gets its own neutral label instead.
 */
enum class NetworkType(val labelZh: String, val labelEn: String) {
    WIFI("Wi-Fi", "Wi-Fi"),
    CELLULAR("移动网络", "Cellular"),
    ETHERNET("以太网", "Ethernet"),
    OTHER("其他网络", "Other"),
    NONE("无网络", "No network")
}

/**
 * What the launch card / 出站 IP 面板 shows about the exit node.
 *
 * Every field is nullable on purpose: `null` means "unknown right now", and the UI renders `--`
 * (card) or 未知 / 暂无数据 (sheet). Nothing is invented: a field the source API did not answer
 * stays `null` and the UI says so.
 *
 * [organization] [asn] [ipType] [riskTags] [apiSource] [level] are only filled by the detailed
 * probe ([fetchDetailedNetworkInfo]); the lightweight 60 s card probe leaves them `null`.
 */
data class ProxyNetworkInfo(
    val countryCode: String? = null,
    val ip: String? = null,
    val ipv6: String? = null,
    val networkType: NetworkType = NetworkType.NONE,
    /** ISP / 组织名，如 `Chinanet SN`。 */
    val organization: String? = null,
    /** `AS4134` 形式；源只给数字时补 `AS` 前缀。 */
    val asn: String? = null,
    /** 规范化 token：`residential` / `datacenter` / `mobile` / `proxy`；见 [ipTypeLabel]。 */
    val ipType: String? = null,
    /** 命中标记 token：`proxy` / `hosting` / `mobile` / `vpn` / `tor`；见 [riskTagLabel]。 */
    val riskTags: List<String> = emptyList(),
    /** 本次数据来源（如 `ip-api.com`），UI 显示「采用来源」。 */
    val apiSource: String? = null,
    /** IP 质量等级。当前免费源都不提供 → 保持 null，UI 显示「暂无数据」。 */
    val continent: String? = null,
    val continentCode: String? = null,
    val country: String? = null,
    val regionCode: String? = null,
    val regionName: String? = null,
    val city: String? = null,
    val district: String? = null,
    val postal: String? = null,
    val latitude: String? = null,
    val longitude: String? = null,
    val timezone: String? = null,
    val utcOffset: String? = null,
    val currency: String? = null,
    val isp: String? = null,
    val asName: String? = null,
    val reverse: String? = null,
    val mobile: Boolean? = null,
    val proxy: Boolean? = null,
    val hosting: Boolean? = null,
    val level: String? = null,
    val network: Network? = null,
    val ipv6Unavailable: Boolean = false
)

// 同一传输类型也可能切换网络。链路信息缺失时，不能据此判定 IPv6 不可用。
private fun networkSnapshot(context: Context): ProxyNetworkInfo {
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return ProxyNetworkInfo()
    val network = cm.activeNetwork
    val addresses = network?.let { cm.getLinkProperties(it)?.linkAddresses }
    return ProxyNetworkInfo(
        networkType = networkTypeOf(context),
        network = network,
        ipv6Unavailable = addresses?.none {
            val address = it.address
            address is Inet6Address && !address.isLinkLocalAddress
        } == true
    )
}

internal fun ProxyNetworkInfo.ipv6OrPrevious(old: ProxyNetworkInfo): String? =
    ipv6 ?: old.ipv6.takeIf {
        !ipv6Unavailable && network != null && network == old.network &&
            networkType != NetworkType.NONE && networkType == old.networkType
    }

/** [ProxyNetworkInfo.ipType] 的 token → 文案。未知 token 原样返回。 */
fun ipTypeLabel(token: String?, langZh: Boolean): String? = when (token) {
    null -> null
    "residential" -> T("住宅/企业", "Residential", langZh)
    "datacenter" -> T("机房", "Datacenter", langZh)
    "mobile" -> T("移动网络", "Mobile", langZh)
    "proxy" -> T("代理", "Proxy", langZh)
    else -> token
}

/** [ProxyNetworkInfo.riskTags] 的 token → 短标签。未知 token 原样返回。 */
fun riskTagLabel(tag: String, langZh: Boolean): String = when (tag) {
    "proxy" -> T("代理", "Proxy", langZh)
    "hosting" -> T("机房", "Hosting", langZh)
    "mobile" -> T("移动", "Mobile", langZh)
    "vpn" -> T("VPN", "VPN", langZh)
    "tor" -> T("Tor", "Tor", langZh)
    else -> tag
}

/**
 * 隐藏 IP（脱敏显示）。
 *
 * 只改**显示**，[ProxyNetworkInfo] 里的真实 IP 与代理链路完全不受影响。
 * IPv4 按段隐藏，IPv6 按字符隐藏。
 */
object IpMask {

    private const val PREFS_STATE = "easytier_state"

    /** 与 auto_check_update 同一个 prefs 文件。 */
    const val KEY_HIDE_IP = "hide_ip"

    fun isHidden(context: Context): Boolean =
        context.getSharedPreferences(PREFS_STATE, Context.MODE_PRIVATE)
            .getBoolean(KEY_HIDE_IP, false)

    fun setHidden(context: Context, hidden: Boolean) {
        context.getSharedPreferences(PREFS_STATE, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_HIDE_IP, hidden)
            .apply()
    }

    /**
     * `null` 进 `null` 出。
     *
     * IPv4 按「段」脱敏（而不是按字符），否则 `8.8.8.8` 会变成难看的 `8.8....8`：
     *   113.5.6.60 → 113...60     8.8.8.8 → 8...8     1.81.129.30 → 1...30
     * IPv6 或其它形式退回按字符：240e:359:…:e15 → 240...15
     */
    fun mask(ip: String?): String? {
        val value = ip?.trim().orEmpty()
        if (value.isEmpty()) return ip
        if (value.contains('.') && !value.contains(':')) {
            val parts = value.split('.')
            if (parts.size == 4) {
                val last = parts[3]
                return parts[0] + "..." + if (last.length > 2) last.takeLast(2) else last
            }
        }
        if (value.length <= 6) return value.take(1) + "..."
        return value.take(3) + "..." + value.takeLast(2)
    }
}

/**
 * Real exit-IP probe.
 *
 * No OkHttp in this project (and none is being added): plain [HttpURLConnection] on
 * [Dispatchers.IO]. Every request is capped at 5 s connect + 5 s read, and the endpoint list is
 * abandoned after a 12 s soft deadline, so a hostile network can delay the row but never freeze
 * the UI — the card simply keeps showing `--`.
 */
object ProxyNetworkProbe {

    /** Per-request socket timeout (connect and read). */
    private const val TIMEOUT_MS = 5_000

    /** Stop trying further endpoints after this long, even if none answered. */
    private const val DEADLINE_MS = 12_000L

    /**
     * IP sources, tried in order. The first two are plain text (one IP per body); ipip.net
     * answers JSON with `data.ip`, which [parseIp] also understands.
     */
    private val IP_ENDPOINTS = listOf(
        "https://api.ipify.org",
        "https://myip.ipip.net/json",
        "https://api.ip.sb/ip"
    )

    /**
     * Country-code sources (`%s` = the IP we just resolved). Both are HTTPS-only.
     */
    private val COUNTRY_ENDPOINTS = listOf(
        "https://ipapi.co/%s/json/",
        "https://ipwho.is/%s"
    )

    /**
     * 明细源（IP + 组织 / ASN / 类型 / 风险标记），按「字段丰富度」排序，逐个尝试、首个成功即用。
     *
     * `ip-api.com` 免费版**只有 HTTP**（HTTPS 需付费），所以 Android 9+ 的明文限制靠
     * `res/xml/network_security_config.xml` 里**只对 ip-api.com 域名**开白名单解决 ——
     * 不设 `android:usesCleartextTraffic="true"`，其它域名仍然禁明文。
     */
    private val DETAIL_SOURCES: List<DetailSource> = listOf(
        DetailSource("http://ip-api.com/json/?fields=status,message,continent,continentCode,country,countryCode,region,regionName,city,district,zip,lat,lon,timezone,offset,currency,isp,org,as,asname,reverse,mobile,proxy,hosting,query", ::parseIpApi),
        DetailSource("https://ipapi.co/json/", ::parseIpApiCo),
        DetailSource("https://ipwho.is/", ::parseIpWhoIs)
    )

    /** 明细链整体软截止：三个源都不答也只是让面板继续显示旧值。 */
    private const val DETAIL_DEADLINE_MS = 16_000L

    /** 非强制刷新时，这份缓存能复用多久（面板反复开关不重复打 API）。 */
    private const val DETAIL_CACHE_MS = 20_000L

    /** IP literal guard: hex digits + '.'/':' only, so a captive-portal HTML page is rejected. */
    private val IP_LITERAL = Regex("^[0-9A-Fa-f:.]+$")

    /** `AS4134` 形式校验。 */
    private val ASN_LITERAL = Regex("^AS\\d{1,10}$")

    /** 上一次成功拿到的明细（只在内存里；刷新失败时原样返回，UI 不闪空）。 */
    @Volatile
    private var lastGood: ProxyNetworkInfo? = null

    @Volatile
    private var lastGoodAt: Long = 0L

    suspend fun probe(context: Context): ProxyNetworkInfo = withContext(Dispatchers.IO) {
        val snapshot = networkSnapshot(context)
        if (snapshot.networkType == NetworkType.NONE) {
            return@withContext snapshot
        }
        val ipv6 = async { fetchIpv6() }
        val ip = fetchIp()
        // Country only makes sense together with an IP; skip the extra request if we have none.
        val country = if (ip != null) fetchCountryCode(ip) else null
        snapshot.copy(countryCode = country, ip = ip, ipv6 = ipv6.await())
    }

    /**
     * 明细探测（面板用）。与 [probe] 共用同一套 [httpGet] / IP 校验，不是第二条请求链路。
     *
     * 降级链：ip-api.com → ipapi.co → ipwho.is → 原有 IP 端点（只拿 IP）。
     * 失败时由面板按地址族保留上一次成功值。
     *
     * @param forceRefresh true = 跳过 20 s 内存缓存（下拉/点刷新）
     */
    suspend fun probeDetailed(context: Context, forceRefresh: Boolean): ProxyNetworkInfo =
        withContext(Dispatchers.IO) {
            val snapshot = networkSnapshot(context)
            val transport = snapshot.networkType
            fun withSnapshot(info: ProxyNetworkInfo, ipv6: String?) = info.copy(
                networkType = transport, network = snapshot.network,
                ipv6Unavailable = snapshot.ipv6Unavailable, ipv6 = ipv6
            )
            val cached = lastGood
            if (!forceRefresh && cached != null &&
                System.currentTimeMillis() - lastGoodAt < DETAIL_CACHE_MS
            ) {
                return@withContext withSnapshot(cached, snapshot.ipv6OrPrevious(cached))
            }
            if (transport == NetworkType.NONE) {
                // 无网时由面板保留当前显示值，避免旧缓存覆盖新地址。
                return@withContext snapshot
            }

            val ipv6 = async { fetchIpv6() }
            val details = fetchDetailed()
            val v6 = ipv6.await()
            if (details != null) {
                val result = withSnapshot(details, v6)
                lastGood = result
                lastGoodAt = System.currentTimeMillis()
                return@withContext result
            }

            // 明细源全挂 → 最后兜底只拿 IP（原有三个端点）。
            val legacy = fetchIpWithSource()
            if (legacy != null) {
                val (ip, source) = legacy
                // 同一个 IP：保留旧的组织/ASN（它们来自更丰富的源），只更新网络类型。
                val sameIp = cached?.takeIf { it.ip == ip }
                val result = if (sameIp != null) {
                    withSnapshot(sameIp, v6)
                } else {
                    snapshot.copy(ip = ip, ipv6 = v6, apiSource = source)
                }
                lastGood = result
                lastGoodAt = System.currentTimeMillis()
                return@withContext result
            }

            snapshot.copy(ipv6 = v6)
        }

    private fun fetchDetailed(): ProxyNetworkInfo? {
        val deadline = System.currentTimeMillis() + DETAIL_DEADLINE_MS
        for (source in DETAIL_SOURCES) {
            if (System.currentTimeMillis() >= deadline) break
            val body = httpGet(source.url) ?: continue
            val parsed = source.parse(body) ?: continue
            if (parsed.ip != null) return parsed
        }
        return null
    }

    private fun fetchIpv6(): String? {
        val value = httpGet("https://api6.ipify.org")?.trim() ?: return null
        // Only numeric literals reach InetAddress, never a hostname.
        if (value.length !in 3..45 || ':' !in value || !IP_LITERAL.matches(value)) return null
        return value.takeIf { runCatching { InetAddress.getByName(it) is Inet6Address }.getOrDefault(false) }
    }

    private fun fetchIp(): String? = fetchIpWithSource()?.first

    /** IP + 应答它的端点主机名（用于 apiSource）。 */
    private fun fetchIpWithSource(): Pair<String, String>? {
        val deadline = System.currentTimeMillis() + DEADLINE_MS
        for (endpoint in IP_ENDPOINTS) {
            if (System.currentTimeMillis() >= deadline) break
            val body = httpGet(endpoint) ?: continue
            val ip = parseIp(body) ?: continue
            val host = runCatching { URL(endpoint).host }.getOrDefault(endpoint)
            return ip to host
        }
        return null
    }

    private fun fetchCountryCode(ip: String): String? {
        for (template in COUNTRY_ENDPOINTS) {
            val body = httpGet(String.format(template, ip)) ?: continue
            val code = runCatching {
                val json = JSONObject(body)
                json.optString("country_code").ifBlank { json.optString("countryCode") }
            }.getOrNull()
            if (!code.isNullOrBlank() && code.length == 2 && code.all { it.isLetter() }) {
                return code.uppercase()
            }
        }
        return null
    }

    // ── 明细源解析（字段容错：缺字段 = null / 空列表，绝不补默认值）────────────────

    private fun JSONObject.field(key: String): String? =
        optString(key).trim().takeUnless { isNull(key) || it.isEmpty() || it == "null" }

    private fun JSONObject.coordinate(key: String, limit: Double): String? =
        field(key)?.takeIf { it.toDoubleOrNull()?.let { n -> n in -limit..limit } == true }

    private fun JSONObject.offsetText(): String? {
        val seconds = field("offset")?.toIntOrNull()?.takeIf { it in -64800..64800 } ?: return null
        val minutes = kotlin.math.abs(seconds) / 60
        val sign = if (seconds < 0) "-" else "+"
        return String.format(java.util.Locale.ROOT, "%s%02d:%02d", sign, minutes / 60, minutes % 60)
    }

    /**
     * ip-api.com（首选，字段最全）。真实应答（2026-11 实测）：
     * `{"status":"success","countryCode":"CN","isp":"Chinanet","org":"Chinanet SN",
     *   "as":"AS4134 CHINANET BACKBONE","mobile":false,"proxy":false,"hosting":false,
     *   "query":"1.81.129.30"}`
     *
     * 免费版**不提供** IP 质量等级（`level` 恒为 null）与风险评分，只有三个布尔标记。
     */
    private fun parseIpApi(body: String): ProxyNetworkInfo? {
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (json.optString("status") != "success") return null
        val ip = json.optString("query").takeIf { isIpv4(it) } ?: return null
        val mobile = json.opt("mobile") as? Boolean
        val hosting = json.opt("hosting") as? Boolean
        val proxy = json.opt("proxy") as? Boolean
        val tags = buildList {
            if (proxy == true) add("proxy")
            if (hosting == true) add("hosting")
            if (mobile == true) add("mobile")
        }
        return ProxyNetworkInfo(
            countryCode = normalizeCountryCode(json.optString("countryCode")),
            ip = ip,
            organization = json.field("org"),
            asn = normalizeAsn(json.optString("as").substringBefore(' ')),
            ipType = when {
                mobile == true -> "mobile"
                hosting == true -> "datacenter"
                proxy == true -> "proxy"
                else -> null
            },
            riskTags = tags,
            continent = json.field("continent"),
            continentCode = json.field("continentCode"),
            country = json.field("country"),
            regionCode = json.field("region"),
            regionName = json.field("regionName"),
            city = json.field("city"),
            district = json.field("district"),
            postal = json.field("zip"),
            latitude = json.coordinate("lat", 90.0),
            longitude = json.coordinate("lon", 180.0),
            timezone = json.field("timezone"),
            utcOffset = json.offsetText(),
            currency = json.field("currency"),
            isp = json.field("isp"),
            asName = json.field("asname"),
            reverse = json.field("reverse"),
            mobile = mobile,
            proxy = proxy,
            hosting = hosting,
            apiSource = "ip-api.com"
        )
    }

    /** ipapi.co（HTTPS 兜底）：`ip` / `country_code` / `org`（"AS15169 Google LLC"）/ `asn` / `type`。 */
    private fun parseIpApiCo(body: String): ProxyNetworkInfo? {
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (json.optBoolean("error", false)) return null
        val ip = json.optString("ip").takeIf { isIpv4(it) } ?: return null
        val org = json.field("org")
        val asn = normalizeAsn(
            json.optString("asn").ifBlank { org?.substringBefore(' ').orEmpty() }
        )
        return ProxyNetworkInfo(
            countryCode = normalizeCountryCode(json.optString("country_code")),
            ip = ip,
            organization = org,
            asn = asn,
            ipType = mapApiTypeToken(json.optString("type")),
            continentCode = json.field("continent_code"),
            country = json.field("country_name"),
            regionCode = json.field("region_code"),
            regionName = json.field("region"),
            city = json.field("city"),
            postal = json.field("postal"),
            latitude = json.coordinate("latitude", 90.0),
            longitude = json.coordinate("longitude", 180.0),
            timezone = json.field("timezone"),
            utcOffset = json.field("utc_offset"),
            currency = json.field("currency"),
            apiSource = "ipapi.co"
        )
    }

    /**
     * ipwho.is（HTTPS 兜底）：`ip` / `country_code` / `connection.{asn,org,isp}`，
     * 部分线路还会给 `security.{proxy,vpn,hosting,tor}`。
     * 注意它的顶层 `type` 是 **IP 版本**（IPv4/IPv6），不是机房/住宅类型，不能当 ipType 用。
     */
    private fun parseIpWhoIs(body: String): ProxyNetworkInfo? {
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (!json.optBoolean("success", true)) return null
        val ip = json.optString("ip").takeIf { isIpv4(it) } ?: return null
        val connection = json.optJSONObject("connection")
        val asnNumber = connection?.optInt("asn", 0) ?: 0
        val asn = if (asnNumber > 0) "AS$asnNumber" else normalizeAsn(connection?.optString("asn").orEmpty())
        val security = json.optJSONObject("security")
        val tags = buildList {
            if (security?.optBoolean("proxy", false) == true) add("proxy")
            if (security?.optBoolean("vpn", false) == true) add("vpn")
            if (security?.optBoolean("hosting", false) == true) add("hosting")
            if (security?.optBoolean("tor", false) == true) add("tor")
        }
        return ProxyNetworkInfo(
            countryCode = normalizeCountryCode(json.optString("country_code")),
            ip = ip,
            organization = connection?.field("org"),
            asn = asn,
            ipType = when {
                security?.optBoolean("hosting", false) == true -> "datacenter"
                security?.optBoolean("proxy", false) == true ||
                    security?.optBoolean("vpn", false) == true ||
                    security?.optBoolean("tor", false) == true -> "proxy"
                else -> null
            },
            riskTags = tags,
            continent = json.field("continent"),
            continentCode = json.field("continent_code"),
            country = json.field("country"),
            regionCode = json.field("region_code"),
            regionName = json.field("region"),
            city = json.field("city"),
            postal = json.field("postal"),
            latitude = json.coordinate("latitude", 90.0),
            longitude = json.coordinate("longitude", 180.0),
            timezone = json.optJSONObject("timezone")?.field("id"),
            utcOffset = json.optJSONObject("timezone")?.offsetText(),
            currency = json.optJSONObject("currency")?.field("code"),
            isp = connection?.field("isp"),
            proxy = security?.opt("proxy") as? Boolean,
            hosting = security?.opt("hosting") as? Boolean,
            apiSource = "ipwho.is"
        )
    }

    /** ipapi.co 的 `type` 只认已知取值，别的字符串一律忽略（不猜）。 */
    private fun mapApiTypeToken(raw: String): String? = when (raw.trim().lowercase()) {
        "residential" -> "residential"
        "business" -> "residential"
        "hosting" -> "datacenter"
        "datacenter" -> "datacenter"
        "mobile" -> "mobile"
        "proxy" -> "proxy"
        else -> null
    }

    private fun normalizeCountryCode(raw: String): String? {
        val code = raw.trim()
        return code.takeIf { it.length == 2 && it.all { ch -> ch.isLetter() } }?.uppercase()
    }

    private fun normalizeAsn(raw: String): String? {
        val value = raw.trim().uppercase()
        if (value.isEmpty()) return null
        val withPrefix = if (value.startsWith("AS")) value else "AS$value"
        return withPrefix.takeIf { ASN_LITERAL.matches(it) }
    }

    private fun httpGet(url: String): String? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                requestMethod = "GET"
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Orbit/Android")
                setRequestProperty("Accept", "application/json, text/plain, */*")
            }
            if (connection.responseCode !in 200..299) return null
            connection.inputStream.bufferedReader().use { it.readText() }
        } catch (_: Throwable) {
            // Any network/parse/DNS failure is "unknown", never an exception the UI must handle.
            null
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    /** Plain IP body first, then the JSON shapes ipip.net / ipify-style services return. */
    private fun parseIp(raw: String): String? {
        val body = raw.trim()
        if (body.isEmpty()) return null
        if (isIpv4(body)) return body
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        json.optString("ip").takeIf { isIpv4(it) }?.let { return it }
        json.optJSONObject("data")?.optString("ip")?.takeIf { isIpv4(it) }?.let { return it }
        return null
    }

    private fun isIpv4(value: String): Boolean {
        if (value.length !in 7..15) return false
        val parts = value.split('.')
        return parts.size == 4 && parts.all { part ->
            part.length in 1..3 && part.all { it in '0'..'9' } && part.toInt() <= 255
        }
    }
}

/**
 * Current transport, API-gated:
 *  - [ConnectivityManager.getNetworkCapabilities] (API 21+) is the transport source;
 *  - while EasyTier's TUN is up the *active* network is a VPN, whose capabilities do not name a
 *    physical transport, so we fall back to scanning `allNetworks` for the real uplink;
 *  - `activeNetwork` needs API 23 — minSdk is 23, so there is no lower branch to guard.
 */
@Suppress("DEPRECATION") // allNetworks is deprecated on API 31 but still the only way to look through a VPN.
fun networkTypeOf(context: Context): NetworkType {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        ?: return NetworkType.NONE
    val active = cm.activeNetwork ?: return NetworkType.NONE
    val activeCaps = cm.getNetworkCapabilities(active)
    if (activeCaps != null && !activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
        transportOf(activeCaps)?.let { return it }
    }
    for (network in cm.allNetworks) {
        val caps = cm.getNetworkCapabilities(network) ?: continue
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
        transportOf(caps)?.let { return it }
    }
    return NetworkType.OTHER
}

private fun transportOf(caps: NetworkCapabilities): NetworkType? = when {
    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkType.WIFI
    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkType.CELLULAR
    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkType.ETHERNET
    else -> null
}

private const val IP_REFRESH_INTERVAL_MS = 60_000L

/** 未启动代理时的慢速刷新：仍然跟踪设备出口 IP，只是不每分钟打一次第三方 API。 */
private const val IP_IDLE_REFRESH_INTERVAL_MS = 180_000L

/** 切网时合并 NetworkCallback 连发事件的抖动窗口。 */
private const val NETWORK_CHANGE_DEBOUNCE_MS = 600L

/** 一个明细端点 + 它自己的解析器（每个源的 JSON 形状都不一样，解析器不外置）。 */
private class DetailSource(
    val url: String,
    val parse: (String) -> ProxyNetworkInfo?
)

/**
 * 出站 IP 面板的数据入口。
 *
 * 与启动卡片的 [rememberProxyNetworkInfo] 共用 [ProxyNetworkProbe] 的 HTTP 与 IP 校验，
 * 只是走「字段丰富」的那条降级链。失败时由面板保留上一次成功值，
 * 所以面板刷新失败不会清空已有数据，也不会伪造任何字段。
 *
 * @param forceRefresh true = 用户点了刷新，跳过 20 s 缓存
 */
suspend fun fetchDetailedNetworkInfo(
    context: Context,
    forceRefresh: Boolean = false
): ProxyNetworkInfo = ProxyNetworkProbe.probeDetailed(context, forceRefresh)

/**
 * Wires [ProxyNetworkProbe] into composition.
 *
 * 语义（重要）：这里探测并展示的是**设备出口 IP**——手机浏览网页时在公网上露出的地址，
 * 与 EasyTier 隧道内的虚拟 IP（`10.144.144.x`）是两回事。所以「代理没启动却显示 IP」
 * 是正确行为，不是残留、也不是泄漏：用户随时能看到自己当前的公网出口。
 *
 * 既然语义与连接状态无关，[active] 就**不再决定有没有数据**，只决定两件事：
 *  - 刷新频率：运行中 60 s 一次；未运行 180 s 一次（仍跟踪出口，只是省流量/省电）
 *  - 提示含义：连接状态本身由启动卡片的状态行表达，网络行只描述「设备当前出口」
 *
 * 断开连接不清空：刷新失败（无网 / 端点全挂）时保留上一次成功结果，只更新网络类型。
 * 网络切换（Wi-Fi ↔ 移动数据、VPN 起落）由 [ConnectivityManager.NetworkCallback] 触发立即重查。
 */
@Composable
fun rememberProxyNetworkInfo(active: Boolean): ProxyNetworkInfo {
    val context = LocalContext.current

    // 初值只有网络类型（还没有 IP）；下面第一次 effect 立刻查一次，App 一起来就有数。
    var info by remember {
        mutableStateOf(ProxyNetworkInfo(networkType = networkTypeOf(context)))
    }

    // 网络切换代次：Wi-Fi ↔ 移动数据、VPN 起落都会 +1，用来立刻重查一次。
    var networkGeneration by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                networkGeneration++
            }

            override fun onLost(network: Network) {
                networkGeneration++
            }
        }
        if (cm == null) {
            onDispose { }
        } else {
            // registerNetworkCallback(NetworkRequest) 是 API 21+，minSdk 23 无需分支；
            // 注册失败（权限/系统限制）只是没有「切网即查」，不影响周期刷新。
            val registered = runCatching {
                cm.registerNetworkCallback(
                    NetworkRequest.Builder()
                        .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        .build(),
                    callback
                )
            }.isSuccess
            onDispose {
                if (registered) runCatching { cm.unregisterNetworkCallback(callback) }
            }
        }
    }

    // 分支说明：
    //  - 进入组合立刻查一次（不等 active，也不管上次是断开还是连接）
    //  - active 变化 / 网络切换 / 重进页面都会重启本 effect → 立即重查
    //  - 之后按 active 决定的周期继续刷新（运行中 60 s，未运行 180 s）
    LaunchedEffect(active, networkGeneration) {
        // 网络刚变化：等 600 ms 合并 onAvailable/onLost 的连发，避免一次切网打好几轮请求。
        if (networkGeneration > 0) delay(NETWORK_CHANGE_DEBOUNCE_MS)
        while (true) {
            val fresh = ProxyNetworkProbe.probe(context)
            // 两个地址族独立保留上次成功值，国家代码只跟随同一 IPv4。
            info = fresh.copy(
                ip = fresh.ip ?: info.ip,
                ipv6 = fresh.ipv6OrPrevious(info),
                countryCode = fresh.countryCode ?: info.countryCode.takeIf {
                    fresh.ip == null || fresh.ip == info.ip
                }
            )
            delay(if (active) IP_REFRESH_INTERVAL_MS else IP_IDLE_REFRESH_INTERVAL_MS)
        }
    }
    return info
}
