// SPDX-License-Identifier: GPL-3.0-only
// 哔哩哔哩扫码登录：generate 拿二维码 URL + qrcode_key → 轮询 poll → 成功后 Set-Cookie 存会话。
// 登录后可读 nav（头像/昵称/等级）、收藏夹（当作歌单）、以及「我喜欢」收藏夹。
package io.github.currencortex.music.core.alt

import android.content.Context
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

internal suspend fun loadBiliSubtitle(fetch: suspend (signed: Boolean) -> String?): String? {
    repeat(2) { attempt ->
        if (attempt == 1) kotlinx.coroutines.delay(700)
        try {
            fetch(attempt == 0)?.takeIf { it.isNotBlank() }?.let { return it }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The second endpoint is the only fallback.
        }
    }
    return null
}

internal data class BiliSubtitleTrack(val code: String, val label: String, val url: String)

internal fun parseBiliTracks(body: String): List<BiliSubtitleTrack> {
    val tracks = kotlinx.serialization.json.Json.parseToJsonElement(body).jsonObject["data"]
        ?.jsonObject?.get("subtitle")?.jsonObject?.get("subtitles")?.jsonArray ?: return emptyList()
    return tracks.mapNotNull { entry ->
        val item = entry as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
        val code = item["lan"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
            ?: return@mapNotNull null
        val raw = item["subtitle_url"]?.jsonPrimitive?.contentOrNull?.trim() ?: return@mapNotNull null
        val url = if (raw.startsWith("//")) "https:$raw" else raw
        if (!url.startsWith("https://")) return@mapNotNull null
        val ai = code.startsWith("ai-") || item["ai_type"]?.jsonPrimitive?.intOrNull == 1
        val key = if (ai && !code.startsWith("ai-")) "ai-$code" else code
        val language = java.util.Locale.forLanguageTag(key.removePrefix("ai-").replace('_', '-'))
        val label = item["lan_doc"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            .ifBlank { language.getDisplayName(java.util.Locale.SIMPLIFIED_CHINESE) }.ifBlank { code }
        BiliSubtitleTrack(key, label, url)
    }.distinctBy { it.code }
}

internal fun selectBiliTrack(tracks: List<BiliSubtitleTrack>, code: String, preferCjk: Boolean): BiliSubtitleTrack? {
    if (code.isNotEmpty()) return tracks.firstOrNull { it.code == code }
    return tracks.maxByOrNull {
        val preferred = it.code.removePrefix("ai-").substringBefore('-') == if (preferCjk) "zh" else "en"
        (if (preferred) 2 else 0) + (if (it.code.startsWith("ai-")) 0 else 1)
    }
}

object BiliAuth {
    private const val UA =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126 Mobile Safari/537.36"

    data class QrCode(val url: String, val key: String)
    enum class Poll { WAITING, SCANNED, EXPIRED, SUCCESS, UNKNOWN }
    data class PollResult(val state: Poll, val cookies: Map<String, String> = emptyMap(), val message: String = "")

    data class Profile(val uname: String, val face: String, val level: Int, val mid: Long)

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Referer", "https://www.bilibili.com/")
            connectTimeout = 12000; readTimeout = 15000
        }

    private fun readCookies(c: HttpURLConnection): Map<String, String> {
        val out = mutableMapOf<String, String>()
        c.headerFields.forEach { (k, v) ->
            if (k.equals("Set-Cookie", ignoreCase = true)) v.forEach { raw ->
                val pair = raw.substringBefore(';')
                val name = pair.substringBefore('=').trim()
                val value = pair.substringAfter('=', "").trim()
                if (name.isNotEmpty() && value.isNotEmpty()) out[name] = value
            }
        }
        return out
    }

    fun generate(): QrCode? = runCatching {
        val c = open("https://passport.bilibili.com/x/passport-login/web/qrcode/generate")
        val body = c.inputStream.bufferedReader().use { it.readText() }
        val obj = kotlinx.serialization.json.Json.parseToJsonElement(body).jsonObject
        val data = obj["data"]?.jsonObject ?: return null
        val url = data["url"]?.jsonPrimitive?.content ?: return null
        val key = data["qrcode_key"]?.jsonPrimitive?.content ?: return null
        QrCode(url, key)
    }.getOrNull()

    fun poll(key: String): PollResult = runCatching {
        val c = open("https://passport.bilibili.com/x/passport-login/web/qrcode/poll?qrcode_key=$key")
        val body = c.inputStream.bufferedReader().use { it.readText() }
        val cookies = readCookies(c)
        val data = kotlinx.serialization.json.Json.parseToJsonElement(body).jsonObject["data"]?.jsonObject
        val code = data?.get("code")?.jsonPrimitive?.content?.toIntOrNull() ?: -1
        when (code) {
            0 -> PollResult(Poll.SUCCESS, cookies, "登录成功")
            86101 -> PollResult(Poll.WAITING, message = "等待扫码")
            86090 -> PollResult(Poll.SCANNED, message = "已扫码，请在手机上确认")
            86038 -> PollResult(Poll.EXPIRED, message = "二维码已失效")
            else -> PollResult(Poll.UNKNOWN, message = data?.get("message")?.jsonPrimitive?.content ?: "")
        }
    }.getOrElse { PollResult(Poll.UNKNOWN, message = it.message ?: "网络错误") }

    /** 登录后补全 Cookie：bili_jct / DedeUserID 等由其它域下发，需要额外请求首页与 nav 收集 */
    fun completeCookies(cookies: Map<String, String>): Map<String, String> {
        val merged = cookies.toMutableMap()
        val header = cookieHeader(cookies)
        listOf("https://www.bilibili.com/", "https://api.bilibili.com/x/web-interface/nav").forEach { url ->
            runCatching {
                val c = open(url).apply {
                    setRequestProperty("Cookie", header)
                    instanceFollowRedirects = false
                }
                runCatching { c.inputStream?.close(); c.errorStream?.close() }
                c.headerFields.forEach { (k, v) ->
                    if (k.equals("Set-Cookie", ignoreCase = true)) v.forEach { raw ->
                        val pair = raw.substringBefore(';')
                        val name = pair.substringBefore('=').trim()
                        val value = pair.substringAfter('=', "").trim()
                        if (name.isNotEmpty() && value.isNotEmpty()) merged[name] = value
                    }
                }
            }
        }
        return merged
    }

    internal fun cookieHeader(cookies: Map<String, String>) = cookies.entries.joinToString("; ") { it.key + "=" + it.value }

    /** 登录后读取账号信息（昵称/头像/等级） */
    fun profile(cookieHeader: String): Profile? = runCatching {
        val c = open("https://api.bilibili.com/x/web-interface/nav").apply {
            setRequestProperty("Cookie", cookieHeader)
        }
        val body = c.inputStream.bufferedReader().use { it.readText() }
        val data = kotlinx.serialization.json.Json.parseToJsonElement(body).jsonObject["data"]?.jsonObject ?: return null
        if (data["isLogin"]?.jsonPrimitive?.content?.toBoolean() != true) return null
        Profile(
            uname = data["uname"]?.jsonPrimitive?.content ?: "",
            face = data["face"]?.jsonPrimitive?.content ?: "",
            // nav 的等级在 level_info.current_level，顶层 level 常常是 0
            level = data["level_info"]?.jsonObject?.get("current_level")?.jsonPrimitive?.content?.toIntOrNull()
                ?: data["level"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
            mid = data["mid"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
        )
    }.getOrNull()

    internal fun subtitleTracks(cookieHeader: String, bvid: String, cid: String, signed: Boolean): List<BiliSubtitleTrack> {
        val body = if (signed) {
            BiliWbi.get("/x/player/wbi/v2", mapOf("bvid" to bvid, "cid" to cid), cookieHeader)
        } else {
            val connection = open("https://api.bilibili.com/x/player/v2?bvid=$bvid&cid=$cid").apply {
                if (cookieHeader.isNotBlank()) setRequestProperty("Cookie", cookieHeader)
                setRequestProperty("Referer", "https://www.bilibili.com/video/$bvid")
            }
            connection.inputStream.bufferedReader().use { it.readText() }
        } ?: return emptyList()
        return parseBiliTracks(body)
    }

    /** 两次尝试共用同一预算，空轨、正文为空和网络异常都算一次失败。 */
    internal suspend fun subtitleLrc(cookieHeader: String, bvid: String, cid: String, preferCjk: Boolean,
        code: String, onTracks: (List<BiliSubtitleTrack>) -> Unit): String? =
        loadBiliSubtitle { signed ->
            val tracks = subtitleTracks(cookieHeader, bvid, cid, signed)
            if (tracks.isNotEmpty()) onTracks(tracks)
            val track = selectBiliTrack(tracks, code, preferCjk) ?: return@loadBiliSubtitle null
            val json = open(track.url).inputStream.bufferedReader().use { it.readText() }
            val lines = kotlinx.serialization.json.Json.parseToJsonElement(json).jsonObject["body"]?.jsonArray
                ?: return@loadBiliSubtitle null
            subtitleRows(lines).also { BiliPlayback.lastSubtitleInfo = track.label }
        }

    internal fun subtitleRows(lines: kotlinx.serialization.json.JsonArray): String = buildString {
        for (line in lines) {
            val item = line.jsonObject
            val from = item["from"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: continue
            if (!from.isFinite() || from < 0) continue
            val content = item["content"]?.jsonPrimitive?.contentOrNull?.lineSequence()
                ?.map { it.trim() }?.filter { it.isNotEmpty() }?.joinToString(" ").orEmpty()
            if (content.isEmpty()) continue
            val ticks = Math.round(from * 100)
            appendLine(String.format(java.util.Locale.ROOT, "[%02d:%02d.%02d]%s",
                ticks / 6000, ticks / 100 % 60, ticks % 100, content))
        }
    }

    /** 哔哩哔哩红心是视频点赞，不是收藏夹。读不到时返回 null，避免把网络失败当成取消喜欢。 */
    fun isLiked(cookieHeader: String, bvid: String): Boolean? = runCatching {
        if (!bvid.matches(Regex("[A-Za-z0-9]{8,32}"))) return null
        val c = open("https://api.bilibili.com/x/web-interface/archive/relation?bvid=$bvid").apply {
            setRequestProperty("Cookie", cookieHeader)
            setRequestProperty("Referer", "https://www.bilibili.com/video/$bvid")
        }
        val root = kotlinx.serialization.json.Json.parseToJsonElement(
            c.inputStream.bufferedReader().use { it.readText() }).jsonObject
        if (root["code"]?.jsonPrimitive?.intOrNull != 0) return null
        val value = root["data"]?.jsonObject?.get("like") ?: return null
        value.jsonPrimitive.booleanOrNull ?: when (value.jsonPrimitive.content) {
            "1", "true" -> true
            "0", "false" -> false
            else -> null
        }
    }.getOrNull()

    /** 写一次视频点赞接口；平台已接收后用关系接口做短轮询确认。 */
    fun setLiked(cookieHeader: String, bvid: String, liked: Boolean, csrf: String): Boolean = runCatching {
        if (!bvid.matches(Regex("[A-Za-z0-9]{8,32}")) || csrf.isBlank()) return false
        if (isLiked(cookieHeader, bvid) == liked) return true
        val c = open("https://api.bilibili.com/x/web-interface/archive/like").apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Cookie", cookieHeader)
            setRequestProperty("Referer", "https://www.bilibili.com/video/$bvid")
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        }
        val body = "bvid=" + URLEncoder.encode(bvid, "UTF-8") +
            "&like=" + (if (liked) "1" else "2") +
            "&csrf=" + URLEncoder.encode(csrf, "UTF-8")
        c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val text = c.inputStream.bufferedReader().use { it.readText() }
        val code = kotlinx.serialization.json.Json.parseToJsonElement(text).jsonObject["code"]
            ?.jsonPrimitive?.intOrNull
        if (code != 0) return false
        repeat(4) { attempt ->
            if (isLiked(cookieHeader, bvid) == liked) return true
            if (attempt < 3) Thread.sleep(250)
        }
        // API 已明确接收写入。短暂缓存未收敛时保留本地确认，稍后由关系接口纠正。
        true
    }.getOrDefault(false)

}

/** 哔哩哔哩的会话（Cookie + 账号信息） */
class BiliSessionStore internal constructor(private val tokenStore: io.github.currencortex.music.core.security.TokenStore) {
    constructor(context: Context, storageSuffix: String = "") : this(
        io.github.currencortex.music.core.security.SecureTokenStore(context.applicationContext, ".bilibili$storageSuffix")
    )
    @Volatile private var session = readSession()
    private val mutableRevision = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val revision: kotlinx.coroutines.flow.StateFlow<Long> = mutableRevision

    val cookies get() = session.cookies
    val profile get() = session.profile
    val loggedIn get() = profile != null && cookies.isNotEmpty()
    fun cookieHeader(): String = BiliAuth.cookieHeader(cookies)

    @Synchronized internal fun login(expectedRevision: Long, cookies: Map<String, String>, profile: BiliAuth.Profile): Boolean {
        if (revision.value != expectedRevision || cookies.isEmpty() || profile.mid <= 0) return false
        updateSession(Session(cookies.toMap(), profile))
        return true
    }

    @Synchronized internal fun refreshProfile(expectedRevision: Long, profile: BiliAuth.Profile): Boolean {
        if (revision.value != expectedRevision || !loggedIn || session.profile?.mid != profile.mid) return false
        updateSession(session.copy(profile = profile))
        return true
    }

    val audioIdentity: String get() {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(cookieHeader().toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it.toInt() and 255) }
        return if (loggedIn) "account:${profile?.mid}:$digest" else "guest"
    }

    fun mediaHeaders(url: okhttp3.HttpUrl): Map<String, String> =
        BiliPlayback.mediaHeaders(url.host, url.isHttps, ::cookieHeader)

    @Synchronized fun clear() {
        tokenStore.clear()
        session = Session()
        mutableRevision.value++
    }

    @Synchronized private fun updateSession(value: Session) {
        val payload = org.json.JSONObject().apply {
            put("cookies", org.json.JSONObject(value.cookies))
            value.profile?.let { profile ->
                put("profile", org.json.JSONObject().apply {
                    put("uname", profile.uname)
                    put("face", profile.face)
                    put("level", profile.level)
                    put("mid", profile.mid)
                })
            }
        }
        tokenStore.write(payload.toString())
        session = value
        mutableRevision.value++
    }

    private fun readSession(): Session = runCatching {
        val payload = tokenStore.read()?.let { org.json.JSONObject(it) } ?: return Session()
        val cookies = payload.optJSONObject("cookies")?.let { objectValue ->
            objectValue.keys().asSequence().mapNotNull { key -> objectValue.optString(key).takeIf(String::isNotBlank)?.let { key to it } }.toMap()
        }.orEmpty()
        val profile = payload.optJSONObject("profile")?.let { value ->
            BiliAuth.Profile(value.optString("uname"), value.optString("face"), value.optInt("level"), value.optLong("mid"))
        }
        if (cookies.isEmpty() || profile == null) Session() else Session(cookies, profile)
    }.getOrDefault(Session())

    private data class Session(val cookies: Map<String, String> = emptyMap(), val profile: BiliAuth.Profile? = null)
}
