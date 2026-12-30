// SPDX-License-Identifier: GPL-3.0-only
// 哔哩哔哩 播放与评论：把「视频」当作音源时最容易踩的两个坑都在这里处理
//   1) 部分视频没有 dash 音轨 → 回退到 durl 的 mp4（ExoPlayer 能直接解出音轨）
//   2) 评论要按「aid（数字）」查，不是 bvid
package io.github.currencortex.music.core.alt

import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream

private inline fun <T> mediaRequest(block: () -> T): T = try {
    block()
} catch (cancelled: kotlinx.coroutines.CancellationException) {
    throw cancelled
} catch (e: ApiException) {
    throw e
} catch (_: java.net.SocketTimeoutException) {
    throw ApiException(ErrorKind.Timeout)
} catch (_: java.io.IOException) {
    throw ApiException(ErrorKind.Network)
} catch (_: IllegalArgumentException) {
    throw ApiException(ErrorKind.Server)
}

internal class BiliMediaApi(
    private val signedGet: (String, Map<String, String>, String) -> String? = BiliWbi::getOrThrow,
) {
    private fun data(path: String, params: Map<String, String>, cookie: String): JsonObject = mediaRequest {
        val body = signedGet(path, params, cookie) ?: throw ApiException(ErrorKind.Server)
        val response = kotlinx.serialization.json.Json.parseToJsonElement(body).jsonObject
        val code = response["code"]?.jsonPrimitive?.content?.toIntOrNull() ?: throw ApiException(ErrorKind.Server)
        when (code) {
            0 -> response["data"] as? JsonObject ?: throw ApiException(ErrorKind.Server)
            -404, 62002 -> throw ApiException(ErrorKind.NotFound, code)
            -101 -> throw ApiException(ErrorKind.Unauthorized, code, "请登录哔哩哔哩后重试")
            -403 -> throw ApiException(ErrorKind.Forbidden, code)
            else -> throw ApiException(ErrorKind.Server, code)
        }
    }

    fun cid(bvid: String, cookie: String): String =
        (view(bvid, cookie)["cid"] as? JsonPrimitive)?.contentOrNull?.takeIf { (it.toLongOrNull() ?: 0L) > 0 }
            ?: throw ApiException(ErrorKind.Server, userMessage = "哔哩哔哩视频信息暂时无法读取")

    fun view(bvid: String, cookie: String) =
        data("/x/web-interface/wbi/view", mapOf("bvid" to bvid), cookie)

    fun play(bvid: String, cid: String, cookie: String, fnval: String,
        qn: Int = 80, platform: String = "pc") = data("/x/player/wbi/playurl", mapOf(
            "bvid" to bvid, "cid" to cid, "fnval" to fnval, "fnver" to "0",
            "fourk" to "1", "qn" to qn.toString(), "platform" to platform,
        ), cookie)
}

object BiliPlayback {
    private val media = BiliMediaApi()
    internal fun playbackCid(bvid: String, cookie: String) = media.cid(bvid, cookie)

    /** 最近一次字幕抓取的诊断信息（bvid / 语言 / 行数），显示在歌词管理里 */
    @Volatile var lastSubtitleInfo: String = ""

    // Bilibili UPOS and PCDN media nodes reject Mobile/Android User-Agents with HTTP 403,
    // and www.bilibili.com redirects Mobile UAs to m.bilibili.com without issuing buvid3.
    internal const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    private const val UA = DESKTOP_UA

    private val mediaHostsLock = Any()
    private val resolvedMediaHosts = object : LinkedHashMap<String, Boolean>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean = size > 64
    }

    internal fun isTrustedBilibiliHost(host: String): Boolean {
        val clean = host.trim().lowercase(Locale.ROOT).trimEnd('.')
        return clean == "bilibili.com" || clean.endsWith(".bilibili.com") ||
            clean.endsWith(".bilivideo.com") || clean.endsWith(".bilivideo.cn") ||
            clean.endsWith(".bilivideo.net") || clean.endsWith(".hdslb.com")
    }

    private fun isKnownMediaCdnHost(host: String): Boolean {
        val clean = host.trim().lowercase(Locale.ROOT).trimEnd('.')
        return clean.endsWith(".akamaized.net") || clean.endsWith(".akamaihd.net") ||
            clean.endsWith(".mountaintoys.cn") || clean.endsWith(".szbdyd.com")
    }

    private fun isRememberedMediaHost(host: String): Boolean {
        val clean = host.trim().lowercase(Locale.ROOT).trimEnd('.')
        if (clean.isEmpty()) return false
        synchronized(mediaHostsLock) { return resolvedMediaHosts[clean] == true }
    }

    internal fun rememberMediaHost(url: String) {
        val parsed = runCatching { URL(url) }.getOrNull() ?: return
        val scheme = parsed.protocol.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") return
        val host = parsed.host.trim().lowercase(Locale.ROOT).trimEnd('.')
        if (host.isEmpty() || isTrustedBilibiliHost(host) || isKnownMediaCdnHost(host)) return
        synchronized(mediaHostsLock) { resolvedMediaHosts[host] = true }
    }

    internal fun clearRememberedMediaHostsForTest() {
        synchronized(mediaHostsLock) { resolvedMediaHosts.clear() }
    }

    data class Creator(val mid: Long, val name: String, val avatar: String, val sign: String, val fans: Long, val videos: Int)
    data class RelatedVideo(val bvid: String, val title: String, val cover: String, val owner: String, val durationSec: Int)

    data class Page(val cid: String, val page: Int, val title: String, val durationSec: Int)

    data class VideoInfo(
        val cid: String,
        val aid: String,
        val durationSec: Int,
        val title: String,
        val cover: String = "",
        val owner: String = "",
        val ownerFace: String = "",
        val pages: List<Page> = emptyList(),
        val description: String = "",
        val publishedAt: Long = 0L,
        val ownerMid: Long = 0L,
        val category: String = "",
    )

    data class Danmaku(val timeMs: Long, val mode: Int, val fontScale: Float, val color: Int, val text: String)

    internal fun mediaHeaders(
        host: String,
        https: Boolean,
        cookie: () -> String,
        allowUnknownMediaCdn: Boolean = false,
    ): Map<String, String> {
        val bilibiliHost = isTrustedBilibiliHost(host)
        val mediaCdn = isKnownMediaCdnHost(host) || isRememberedMediaHost(host)
        if (!bilibiliHost && !mediaCdn && !allowUnknownMediaCdn) return emptyMap()
        return buildMap {
            put("User-Agent", UA)
            put("Referer", "https://www.bilibili.com/")
            if (https && bilibiliHost) cookie().takeIf(String::isNotBlank)?.let { put("Cookie", it) }
        }
    }

    private fun open(url: String, cookie: String = "", allowUnknownMediaCdn: Boolean = false): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            mediaHeaders(
                this.url.host.lowercase(Locale.ROOT),
                this.url.protocol.equals("https", ignoreCase = true),
                { cookie },
                allowUnknownMediaCdn = allowUnknownMediaCdn,
            ).forEach { (name, value) -> setRequestProperty(name, value) }
            connectTimeout = 12000; readTimeout = 15000
        }

    /** 哔哩哔哩 评论正文里带 HTML 实体（&#34; &amp; 等），显示前要还原 */
    private fun decodeEntities(text: String): String = text
        .replace("&#34;", "\"").replace("&quot;", "\"")
        .replace("&#39;", "'").replace("&apos;", "'")
        .replace("&lt;", "<").replace("&gt;", ">")
        .replace("&amp;", "&")

    private fun get(url: String, cookie: String = ""): String =
        open(url, cookie).inputStream.bufferedReader().use { it.readText() }

    /** bvid → cid / aid（播放与评论都要） */
    /** 观看历史（哔哩哔哩 的「最近播放」） */
    fun history(cookie: String = "", limit: Int = 30): List<RelatedVideo> = runCatching {
        val body = BiliWbi.get("/x/web-interface/history/cursor",
            mapOf("ps" to limit.toString(), "type" to "archive"), cookie) ?: return emptyList()
        val list = kotlinx.serialization.json.Json.parseToJsonElement(body).jsonObject["data"]
            ?.jsonObject?.get("list")?.jsonArray ?: return emptyList()
        list.mapNotNull { el ->
            val o = el.jsonObject
            val bvid = o["history"]?.jsonObject?.get("bvid")?.jsonPrimitive?.content
                ?: o["bvid"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val pic = (o["cover"]?.jsonPrimitive?.content ?: o["pic"]?.jsonPrimitive?.content ?: "")
                .let { if (it.startsWith("//")) "https:$it" else it }
            RelatedVideo(
                bvid = bvid,
                title = o["title"]?.jsonPrimitive?.content.orEmpty(),
                cover = pic,
                owner = o["author_name"]?.jsonPrimitive?.content
                    ?: o["owner"]?.jsonObject?.get("name")?.jsonPrimitive?.content.orEmpty(),
                durationSec = (o["duration"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0),
            )
        }
    }.getOrDefault(emptyList())

    /** UP 主空间信息（wbi 签名 + 登录态） */
    fun creator(mid: Long, cookie: String = ""): Creator? = runCatching {
        val body = BiliWbi.get("/x/space/wbi/acc/info", mapOf("mid" to mid.toString()), cookie) ?: return null
        val d = kotlinx.serialization.json.Json.parseToJsonElement(body).jsonObject["data"]?.jsonObject
            ?: return null
        if (d["name"]?.jsonPrimitive?.content.isNullOrBlank()) return null
        Creator(
            mid = d["mid"]?.jsonPrimitive?.content?.toLongOrNull() ?: mid,
            name = d["name"]?.jsonPrimitive?.content.orEmpty(),
            avatar = d["face"]?.jsonPrimitive?.content.orEmpty(),
            sign = d["sign"]?.jsonPrimitive?.content.orEmpty(),
            fans = d["follower"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
            videos = 0,
        )
    }.getOrNull()

    /** UP 主投稿列表 */
    fun creatorVideos(mid: Long, page: Int = 1, cookie: String = ""): List<RelatedVideo> = runCatching {
        val body = BiliWbi.get("/x/space/wbi/arc/search",
            mapOf("mid" to mid.toString(), "ps" to "30", "pn" to page.toString(), "order" to "pubdate"), cookie)
            ?: return emptyList()
        val list = kotlinx.serialization.json.Json.parseToJsonElement(body).jsonObject["data"]
            ?.jsonObject?.get("list")?.jsonObject?.get("vlist")?.jsonArray ?: return emptyList()
        list.mapNotNull { el ->
            val o = el.jsonObject
            val bvid = o["bvid"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val pic = (o["pic"]?.jsonPrimitive?.content ?: "").let { if (it.startsWith("//")) "https:$it" else it }
            RelatedVideo(bvid, o["title"]?.jsonPrimitive?.content.orEmpty(), pic,
                o["author"]?.jsonPrimitive?.content.orEmpty(),
                o["length"]?.jsonPrimitive?.content?.split(":")?.let { parts ->
                    parts.fold(0) { acc, v -> acc * 60 + (v.toIntOrNull() ?: 0) }
                } ?: 0)
        }
    }.getOrDefault(emptyList())

    /** 相关推荐（相似视频） */
    fun related(bvid: String, cookie: String = ""): List<RelatedVideo> = runCatching {
        val body = BiliWbi.get("/x/web-interface/archive/related", mapOf("bvid" to bvid), cookie)
            ?: return emptyList()
        val list = kotlinx.serialization.json.Json.parseToJsonElement(body).jsonObject["data"]?.jsonArray
            ?: return emptyList()
        list.mapNotNull { el ->
            val o = el.jsonObject
            val id = o["bvid"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val pic = (o["pic"]?.jsonPrimitive?.content ?: "").let { if (it.startsWith("//")) "https:$it" else it }
            RelatedVideo(id, o["title"]?.jsonPrimitive?.content.orEmpty(), pic,
                o["owner"]?.jsonObject?.get("name")?.jsonPrimitive?.content.orEmpty(),
                o["duration"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0)
        }
    }.getOrDefault(emptyList())

    /** UP 主 mid（视频详情里取） */
    fun uploaderMid(bvid: String, cookie: String = ""): Long = runCatching {
        media.view(bvid, cookie).get("owner")?.jsonObject?.get("mid")?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
    }.getOrDefault(0L)

    fun videoInfo(bvid: String, cookie: String = ""): VideoInfo? = runCatching {
        val data = media.view(bvid, cookie)
        val cid = data["cid"]?.jsonPrimitive?.content ?: return null
        val aid = data["aid"]?.jsonPrimitive?.content ?: return null
        val pages = data["pages"]?.jsonArray?.mapNotNull { el ->
            val page = el.jsonObject
            val pageCid = page["cid"]?.jsonPrimitive?.content ?: return@mapNotNull null
            Page(
                cid = pageCid,
                page = page["page"]?.jsonPrimitive?.content?.toIntOrNull() ?: 1,
                title = page["part"]?.jsonPrimitive?.content.orEmpty(),
                durationSec = page["duration"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
            )
        }.orEmpty()
        val owner = data["owner"]?.jsonObject
        VideoInfo(cid, aid,
            data["duration"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
            decodeEntities(data["title"]?.jsonPrimitive?.content ?: ""),
            (data["pic"]?.jsonPrimitive?.content ?: "").let { if (it.startsWith("//")) "https:$it" else it },
            decodeEntities(owner?.get("name")?.jsonPrimitive?.content.orEmpty()),
            (owner?.get("face")?.jsonPrimitive?.content.orEmpty())
                .let { if (it.startsWith("//")) "https:$it" else it },
            pages,
            decodeEntities(data["desc"]?.jsonPrimitive?.content.orEmpty()),
            data["pubdate"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
            owner?.get("mid")?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
            data["tname"]?.jsonPrimitive?.content.orEmpty(),
        )
    }.getOrNull()

    /** Real quality capabilities for this exact video/account instead of a hard-coded qn list. */
    fun qualityOptions(bvid: String, cid: String, cookie: String = ""): List<BiliQuality.Option> = runCatching {
        val data = media.play(bvid, cid, cookie, "4048", BiliQuality.preferredQn)
        BiliQuality.optionsFromPlayurl(data)
    }.getOrDefault(emptyList())

    /** Fetch and parse the public XML danmaku track for a CID. */
    fun danmaku(cid: String): List<Danmaku> = runCatching {
        if (cid.isBlank()) return@runCatching emptyList()
        val connection = open("https://comment.bilibili.com/$cid.xml").apply {
            setRequestProperty("Accept-Encoding", "gzip, deflate")
        }
        val bytes = connection.inputStream.use { it.readBytes() }
        val decoded = when {
            bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte() ->
                GZIPInputStream(ByteArrayInputStream(bytes)).bufferedReader().use { it.readText() }
            bytes.size >= 2 && bytes[0] == 0x78.toByte() ->
                InflaterInputStream(ByteArrayInputStream(bytes)).bufferedReader().use { it.readText() }
            else -> bytes.toString(Charsets.UTF_8)
        }
        Regex("<d p=\"([^\"]+)\">([\\s\\S]*?)</d>").findAll(decoded).mapNotNull { match ->
            val values = match.groupValues[1].split(',')
            if (values.size < 4) return@mapNotNull null
            val seconds = values[0].toDoubleOrNull() ?: return@mapNotNull null
            val mode = values[1].toIntOrNull() ?: return@mapNotNull null
            val size = values[2].toFloatOrNull() ?: 25f
            val color = values[3].toLongOrNull()?.toInt() ?: 0xFFFFFF
            val text = decodeEntities(match.groupValues[2]).trim()
            if (text.isBlank()) null else Danmaku((seconds * 1000).toLong(), mode, size, color, text)
        }.take(4_000).toList()
    }.getOrDefault(emptyList())

    internal enum class AudioTier(val quality: AudioQuality) {
        DOLBY(AudioQuality.DOLBY),
        HIRES(AudioQuality.HIRES),
        HIGH_192K(AudioQuality.EXHIGH),
        MID_132K(AudioQuality.HIGHER),
        LOW_64K(AudioQuality.STANDARD),
    }

    data class AudioCapabilities(
        val playable: Set<AudioQuality> = emptySet(),
        val videoHasDolby: Boolean = false,
        val dolbyType: Int = 0,
        val videoHasHiRes: Boolean = false,
    )

    internal data class DashAudioTrack(
        val tier: AudioTier,
        val id: Int,
        val codecs: String,
        val format: String,
        val bandwidth: Long,
        val size: Long,
        val urls: List<String>,
    )

    internal data class ParsedDashAudio(
        val tracks: List<DashAudioTrack> = emptyList(),
        val capabilities: AudioCapabilities = AudioCapabilities(),
    )

    /**
     * 取可播放地址：
     *  - 先以 fnval=4048 请求完整 DASH（含杜比全景声 / Hi-Res 无损 FLAC / 192K / 132K / 64K AAC）
     *  - 按目标音质与设备杜比能力排序，并在高音质不可读或未授权时逐级回退
     *  - 没有音轨（部分视频/直播回放）就退到 durl 的完整 mp4
     * 新版视频的地址绑定会话（x-upsig），不带登录 Cookie 会 403，所以要逐个探测再返回。
     */
    data class Resolved(
        val url: String?,
        val needsLogin: Boolean,
        val trackIdentity: String = "",
        val quality: AudioQuality = AudioQuality.STANDARD,
        val format: String = "aac",
        val bitrate: Long = 0L,
        val dolbyType: Int = 0,
        val capabilities: AudioCapabilities = AudioCapabilities(),
    )

    /** 探测地址是否可读：带桌面端请求头与必要 Cookie 请求第一个字节 */
    private fun probe(url: String, cookie: String): Int = mediaRequest {
        val c = open(url, cookie, allowUnknownMediaCdn = true).apply {
            setRequestProperty("Range", "bytes=0-1")
            requestMethod = "GET"
        }
        try { c.responseCode } finally { c.disconnect() }
    }

    private fun qualityLabelOf(id: Int): String = when (id) {
        6, 16 -> "360P"; 32 -> "480P"; 64, 74 -> "720P"; 80 -> "1080P"; 112, 116, 120 -> "1080P+"
        else -> "视频"
    }

    private fun qualityLabel(q: Int?): String = when (q) {
        6, 16 -> "360P"; 32 -> "480P"; 64, 74 -> "720P"; 80 -> "1080P"; 112, 116, 120 -> "1080P+"
        else -> "MP4"
    }

    // durl entries are sequential segments. Only backup_url within a segment is a mirror.
    private fun JsonObject.singleFile(): JsonObject? =
        (get("durl") as? JsonArray)?.singleOrNull() as? JsonObject

    private fun cdnPriority(url: String): Int {
        val host = runCatching { URL(url).host.lowercase(Locale.ROOT).trimEnd('.') }.getOrDefault("")
        if (host.isEmpty()) return 3
        val isMcdnOrPcdn = host.contains(".mcdn.") || host.contains(".pcdn.")
        return when {
            !isMcdnOrPcdn && (host.endsWith(".bilivideo.com") || host.endsWith(".bilivideo.net") ||
                host.endsWith(".hdslb.com") || host.endsWith(".bilivideo.cn")) -> 0
            host.endsWith(".akamaized.net") || host.endsWith(".akamaihd.net") -> 1
            isMcdnOrPcdn -> 2
            else -> 3
        }
    }

    private fun extractTrackUrls(track: JsonObject): List<String> {
        val primary = track["baseUrl"] ?: track["base_url"] ?: track["url"]
        val backups = (track["backupUrl"] ?: track["backup_url"]) as? JsonArray
        return (listOfNotNull((primary as? JsonPrimitive)?.contentOrNull) +
            backups.orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull })
            .filter(String::isNotBlank)
            .distinct()
            .sortedBy(::cdnPriority)
    }

    private fun jsonObjectsOf(element: kotlinx.serialization.json.JsonElement?): List<JsonObject> = when (element) {
        is JsonArray -> element.filterIsInstance<JsonObject>()
        is JsonObject -> listOf(element)
        else -> emptyList()
    }

    internal fun parseDashAudio(data: JsonObject): ParsedDashAudio {
        val dash = data["dash"] as? JsonObject ?: return ParsedDashAudio()
        val dolbyObj = dash["dolby"] as? JsonObject
        val dolbyType = dolbyObj?.get("type")?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
        val flacObj = dash["flac"] as? JsonObject
        val flacDisplay = flacObj?.get("display")?.jsonPrimitive?.booleanOrNull == true

        fun parseTrack(track: JsonObject, fromDolby: Boolean, fromFlac: Boolean): DashAudioTrack? {
            val urls = extractTrackUrls(track)
            if (urls.isEmpty()) return null
            val id = track["id"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
            val codecs = track["codecs"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val mimeType = (track["mimeType"] ?: track["mime_type"])?.jsonPrimitive?.contentOrNull.orEmpty()
            val bandwidth = track["bandwidth"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
            val size = track["size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
            val lowerCodec = codecs.trim().lowercase(Locale.ROOT)
            val lowerMime = mimeType.trim().lowercase(Locale.ROOT)
            val isFlacCodec = lowerCodec.contains("flac") || lowerMime.contains("flac")
            val isDolbyCodec = lowerCodec.startsWith("ec-3") || lowerCodec.startsWith("ec+3") ||
                lowerCodec.contains("eac3") || lowerCodec.startsWith("ac-3") ||
                lowerCodec.contains("ac3") || lowerCodec.startsWith("ac-4") || lowerCodec.contains("ac4")
            val tier = when {
                fromFlac || id == 30251 || isFlacCodec -> AudioTier.HIRES
                fromDolby || id == 30250 || id == 30255 || isDolbyCodec -> AudioTier.DOLBY
                id == 30280 -> AudioTier.HIGH_192K
                id == 30232 -> AudioTier.MID_132K
                id == 30216 -> AudioTier.LOW_64K
                bandwidth >= 160_000L -> AudioTier.HIGH_192K
                bandwidth >= 96_000L -> AudioTier.MID_132K
                else -> AudioTier.LOW_64K
            }
            val format = when {
                isFlacCodec || id == 30251 -> "flac"
                lowerCodec.startsWith("ec-3") || lowerCodec.startsWith("ec+3") || lowerCodec.contains("eac3") ->
                    if (dolbyType == 2 || id == 30250) "atmos" else "eac3"
                lowerCodec.startsWith("ac-3") || lowerCodec.contains("ac3") -> "ac3"
                lowerCodec.startsWith("ac-4") || lowerCodec.contains("ac4") -> "ac4"
                lowerCodec.startsWith("opus") || lowerMime.contains("opus") -> "opus"
                lowerCodec.startsWith("mp4a") || lowerMime.contains("aac") -> "aac"
                tier == AudioTier.HIRES -> "flac"
                tier == AudioTier.DOLBY -> if (dolbyType == 2 || id == 30250) "atmos" else "eac3"
                else -> "aac"
            }
            return DashAudioTrack(tier, id, codecs, format, bandwidth, size, urls)
        }

        val tracks = buildList {
            jsonObjectsOf(dolbyObj?.get("audio")).mapNotNullTo(this) { parseTrack(it, fromDolby = true, fromFlac = false) }
            jsonObjectsOf(flacObj?.get("audio")).mapNotNullTo(this) { parseTrack(it, fromDolby = false, fromFlac = true) }
            jsonObjectsOf(dash["audio"]).mapNotNullTo(this) { parseTrack(it, fromDolby = false, fromFlac = false) }
        }
        val playable = tracks.map { it.tier.quality }.toSet()
        return ParsedDashAudio(
            tracks = tracks,
            capabilities = AudioCapabilities(
                playable = playable,
                videoHasDolby = dolbyType > 0 || AudioQuality.DOLBY in playable,
                dolbyType = dolbyType,
                videoHasHiRes = flacDisplay || AudioQuality.HIRES in playable,
            ),
        )
    }

    internal fun orderDashAudioTracks(
        tracks: List<DashAudioTrack>,
        requested: AudioQuality,
        supportsDolby: Boolean,
    ): List<DashAudioTrack> {
        if (tracks.isEmpty()) return emptyList()
        val tierOrder = when (requested) {
            AudioQuality.AUTO -> if (supportsDolby) {
                listOf(AudioTier.DOLBY, AudioTier.HIRES, AudioTier.HIGH_192K, AudioTier.MID_132K, AudioTier.LOW_64K)
            } else {
                listOf(AudioTier.HIRES, AudioTier.HIGH_192K, AudioTier.MID_132K, AudioTier.LOW_64K)
            }
            AudioQuality.DOLBY -> listOf(
                AudioTier.DOLBY, AudioTier.HIRES, AudioTier.HIGH_192K, AudioTier.MID_132K, AudioTier.LOW_64K,
            )
            AudioQuality.HIRES, AudioQuality.LOSSLESS, AudioQuality.JYMASTER, AudioQuality.JYEFFECT -> listOf(
                AudioTier.HIRES, AudioTier.HIGH_192K, AudioTier.MID_132K, AudioTier.LOW_64K,
            )
            AudioQuality.EXHIGH -> listOf(
                AudioTier.HIGH_192K, AudioTier.MID_132K, AudioTier.LOW_64K, AudioTier.HIRES,
            )
            AudioQuality.HIGHER -> listOf(
                AudioTier.MID_132K, AudioTier.LOW_64K, AudioTier.HIGH_192K, AudioTier.HIRES,
            )
            AudioQuality.STANDARD -> listOf(
                AudioTier.LOW_64K, AudioTier.MID_132K, AudioTier.HIGH_192K, AudioTier.HIRES,
            )
            else -> listOf(
                AudioTier.HIRES, AudioTier.HIGH_192K, AudioTier.MID_132K, AudioTier.LOW_64K,
            )
        }
        val grouped = tracks.groupBy { it.tier }
        return tierOrder.flatMap { tier ->
            grouped[tier].orEmpty().sortedWith(
                compareBy<DashAudioTrack> { if (tier == AudioTier.DOLBY && it.id == 30250) 0 else 1 }
                    .thenByDescending { it.bandwidth }
                    .thenByDescending { it.id },
            )
        }
    }

    /** html5 通道：返回 mp4（自带音轨），哔哩哔哩 对这条通道的签名在本机可用 */
    private fun html5Mp4(bvid: String, cid: String, cookie: String, qn: Int = 80): Pair<String, String>? = runCatching {
        val data = media.play(bvid, cid, cookie, "0", qn, "html5")
        val url = data.singleFile()?.get("url")?.jsonPrimitive?.content
            ?: return null
        val q = data["quality"]?.jsonPrimitive?.content?.toIntOrNull()
        url to qualityLabel(q)
    }.getOrNull()

    fun resolve(
        bvid: String,
        cid: String,
        cookie: String = "",
        requested: AudioQuality = AudioQuality.AUTO,
        supportsDolby: Boolean = false,
    ): Resolved = resolveAudio(bvid, cid, cookie, media, requested, supportsDolby, ::probe)

    internal fun resolveAudio(
        bvid: String,
        cid: String,
        cookie: String,
        api: BiliMediaApi,
        requested: AudioQuality = AudioQuality.AUTO,
        supportsDolby: Boolean = false,
        checkUrl: (String, String) -> Int,
    ): Resolved {
        val checked = mutableSetOf<String>()
        var denied = false
        var failure: ApiException? = null
        var capabilities = AudioCapabilities()
        fun rememberFailure(error: ApiException) {
            // A transient failure on any viable route must not become a permanent cache denial.
            if (failure == null || error.kind in setOf(ErrorKind.Network, ErrorKind.Timeout, ErrorKind.Server))
                failure = error
        }
        // Request each fallback only when the previous format has no readable URL.
        var segmented = false
        for ((format, quality) in listOf("4048" to 127, "1" to 80, "0" to 80, "0" to 16)) {
            // A smaller HTML5 rendition may fit in one file even when the HD stream is split.
            if (quality == 16 && !segmented) continue
            val data = try {
                api.play(bvid, cid, cookie, format, qn = quality, platform = if (format == "0") "html5" else "pc")
            } catch (error: ApiException) {
                rememberFailure(error)
                continue
            }
            if (format == "4048") {
                val parsed = parseDashAudio(data)
                capabilities = parsed.capabilities
                val ordered = orderDashAudioTracks(parsed.tracks, requested, supportsDolby)
                for (track in ordered) {
                    val path = track.urls.firstOrNull()?.substringBefore('?')?.substringAfter("://")?.substringAfter('/')
                    val identity = listOf(
                        bvid, cid, format, track.tier.name, track.id, track.codecs,
                        track.bandwidth, track.size, path,
                    ).joinToString("|")
                    for (url in track.urls.asSequence().filter { checked.add(it) }.take(4)) {
                        val status = try {
                            mediaRequest { checkUrl(url, cookie) }
                        } catch (error: ApiException) {
                            rememberFailure(error)
                            continue
                        }
                        when (status) {
                            in 200..299 -> {
                                rememberMediaHost(url)
                                return Resolved(
                                    url = url,
                                    needsLogin = false,
                                    trackIdentity = identity,
                                    quality = track.tier.quality,
                                    format = track.format,
                                    bitrate = track.bandwidth,
                                    dolbyType = if (track.tier == AudioTier.DOLBY) capabilities.dolbyType else 0,
                                    capabilities = capabilities,
                                )
                            }
                            401, 403 -> denied = true
                            408, 504 -> rememberFailure(ApiException(ErrorKind.Timeout, status))
                            in 100..599 -> rememberFailure(ApiException(ErrorKind.Server, status))
                            else -> rememberFailure(ApiException(ErrorKind.Network))
                        }
                    }
                }
            } else {
                if (((data["durl"] as? JsonArray)?.size ?: 0) > 1) segmented = true
                val single = data.singleFile() ?: continue
                val urls = extractTrackUrls(single)
                val path = urls.firstOrNull()?.substringBefore('?')?.substringAfter("://")?.substringAfter('/')
                val identity = listOf(
                    bvid, cid, format, data["quality"], single["id"], single["codecs"],
                    single["bandwidth"], single["size"], path,
                ).joinToString("|")
                for (url in urls.asSequence().filter { checked.add(it) }.take(4)) {
                    val status = try {
                        mediaRequest { checkUrl(url, cookie) }
                    } catch (error: ApiException) {
                        rememberFailure(error)
                        continue
                    }
                    when (status) {
                        in 200..299 -> {
                            rememberMediaHost(url)
                            return Resolved(
                                url = url,
                                needsLogin = false,
                                trackIdentity = identity,
                                quality = AudioQuality.STANDARD,
                                format = if (url.contains(".mp4", ignoreCase = true)) "mp4" else "aac",
                                bitrate = 0L,
                                capabilities = capabilities,
                            )
                        }
                        401, 403 -> denied = true
                        408, 504 -> rememberFailure(ApiException(ErrorKind.Timeout, status))
                        in 100..599 -> rememberFailure(ApiException(ErrorKind.Server, status))
                        else -> rememberFailure(ApiException(ErrorKind.Network))
                    }
                }
            }
        }
        failure?.let { throw it }
        if (!denied) throw ApiException(ErrorKind.Server, userMessage = "哔哩哔哩暂时无法提供音频，请稍后重试")
        return Resolved(null, needsLogin = cookie.isBlank(), capabilities = capabilities)
    }

    fun playable(bvid: String, cid: String, cookie: String = ""): String? = resolve(bvid, cid, cookie).url

    /** 视频的互动数据：收藏 / 评论 / 点赞 / 播放 */
    data class Stats(
        val favorite: Long,
        val reply: Long,
        val like: Long,
        val view: Long,
        val danmaku: Long = 0L,
    )

    fun stats(bvid: String, cookie: String = ""): Stats? = runCatching {
        val st = media.view(bvid, cookie).get("stat") as? JsonObject ?: return null
        fun n(k: String) = st[k]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
        Stats(
            favorite = n("favorite"),
            reply = n("reply"),
            like = n("like"),
            view = n("view"),
            danmaku = n("danmaku"),
        )
    }.getOrNull()

    data class VideoSource(val url: String, val quality: String)

    /**
     * 视频模式取流：优先 dash 的最高画质视频轨（带音轨），没有 dash 就用 durl 的 mp4。
     */
    fun videoSource(bvid: String, cid: String, cookie: String = "", lowQuality: Boolean = false): VideoSource? = runCatching {
        // 先要 dash 的真画面（清晰度高、一定有视频轨），失败再退 html5 的 mp4
        runCatching {
            val data = media.play(bvid, cid, cookie, "4048")
            data class Track(val url: String, val id: Int, val band: Long, val codec: String)
            val tracks = data.get("dash")?.jsonObject?.get("video")?.jsonArray?.mapNotNull { el ->
                    val o = el.jsonObject
                    val u = extractTrackUrls(o).firstOrNull() ?: return@mapNotNull null
                    Track(u, o["id"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
                        o["bandwidth"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
                        o["codecs"]?.jsonPrimitive?.content ?: "")
                } ?: emptyList()
            val cap = if (lowQuality) 32 else 80
            val best = tracks.filter { it.codec.startsWith("avc1") && it.id <= cap }.maxByOrNull { it.band }
                ?: tracks.filter { it.id <= cap }.maxByOrNull { it.band }
            if (best != null && probe(best.url, cookie) in 200..299) {
                rememberMediaHost(best.url)
                return@runCatching VideoSource(best.url, qualityLabelOf(best.id))
            }
        }
        // html5 的 mp4 同时含画面与声音，且签名在本机可用
        html5Mp4(bvid, cid, cookie, if (lowQuality) 16 else 80)?.let { (url, label) ->
            if (probe(url, cookie) in 200..299) {
                rememberMediaHost(url)
                return@runCatching VideoSource(url, label)
            }
        }
        runCatching {
            val data = media.play(bvid, cid, cookie, "4048")
            val videos = data.get("dash")?.jsonObject?.get("video")?.jsonArray
            data class Track(val url: String, val id: Int, val band: Long, val codec: String)
            val tracks = videos?.mapNotNull { el ->
                val o = el.jsonObject
                val url = extractTrackUrls(o).firstOrNull() ?: return@mapNotNull null
                Track(url,
                    o["id"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
                    o["bandwidth"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
                    o["codecs"]?.jsonPrimitive?.content ?: "")
            } ?: emptyList()
            // H.264 兼容性最好（模拟器/低端机都能解），优先 AVC + ≤1080P；都不满足再退让
            val cap = if (lowQuality) 32 else 80
            val best = tracks.filter { it.codec.startsWith("avc1") && it.id <= cap }.maxByOrNull { it.band }
                ?: tracks.filter { it.id <= cap }.maxByOrNull { it.band }
                ?: tracks.maxByOrNull { it.band }
            if (best != null) {
                rememberMediaHost(best.url)
                val label = when (best.id) {
                    6, 16 -> "360P"; 32 -> "480P"; 64, 74 -> "720P"; 80 -> "1080P"; 112, 116, 120 -> "1080P+"
                    else -> "视频"
                }
                return@runCatching VideoSource(best.url, label + if (best.codec.startsWith("avc1")) "" else " · " + best.codec.take(9))
            }
        }
        runCatching {
            val durl = media.play(bvid, cid, cookie, "1").singleFile()
            durl?.get("url")?.jsonPrimitive?.content?.let {
                rememberMediaHost(it)
                VideoSource(it, "MP4")
            }
        }.getOrNull()
    }.getOrNull()

    /** 给 哔哩哔哩 评论点赞/取消（action=1 赞，0 取消），需要登录 + csrf */
    fun likeComment(aid: String, rpid: String, like: Boolean, cookie: String, csrf: String): Boolean {
        if (cookie.isBlank() || csrf.isBlank()) return false
        return postComment("/x/v2/reply/action", cookie, csrf, linkedMapOf(
            "oid" to aid, "type" to "1", "rpid" to rpid, "action" to if (like) "1" else "0",
        ))
    }

    // —— DASH composition follows the playback/parsedDashManifest model used by Bilimiao ——
    data class Track(val url: String, val id: Int, val codecs: String, val bandwidth: Long,
                     val indexRange: String, val initialization: String, val width: Int = 0, val height: Int = 0)

    data class Plan(
        val video: Track?,
        val audio: Track?,
        val mp4: String?,
        val durationSec: Double,
        val quality: String,
        val qualityQn: Int = 0,
        val availableQualities: List<BiliQuality.Option> = emptyList(),
    )

    private fun parseTrack(o: kotlinx.serialization.json.JsonObject): Track? {
        val url = extractTrackUrls(o).firstOrNull() ?: return null
        val seg = runCatching { o["SegmentBase"]?.jsonObject }.getOrNull()
            ?: runCatching { o["segment_base"]?.jsonObject }.getOrNull()
        val indexRange = seg?.get("indexRange")?.jsonPrimitive?.content
            ?: seg?.get("index_range")?.jsonPrimitive?.content ?: ""
        val initObj = runCatching { seg?.get("Initialization")?.jsonObject }.getOrNull()
        val init = initObj?.get("range")?.jsonPrimitive?.content
            ?: runCatching { seg?.get("initialization")?.jsonPrimitive?.content }.getOrNull().orEmpty()
        return Track(
            url = url,
            id = o["id"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
            codecs = o["codecs"]?.jsonPrimitive?.content ?: "",
            bandwidth = o["bandwidth"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
            indexRange = indexRange,
            initialization = init,
            width = o["width"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
            height = o["height"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
        )
    }

    /** wbi playurl: choose the DASH track at the user's permission-aware quality. */
    fun plan(bvid: String, cid: String, preferred: Int = 80, cookie: String = ""): Plan? {
        fun read(fnval: String): kotlinx.serialization.json.JsonObject? {
            return runCatching {
                media.play(bvid, cid, cookie, fnval, preferred, if (fnval == "1") "html5" else "pc")
            }.getOrNull()
        }

        fun fromDash(data: kotlinx.serialization.json.JsonObject): Plan? {
            val dash = data["dash"]?.jsonObject ?: return null
            val videos = dash["video"]?.jsonArray?.mapNotNull { parseTrack(it.jsonObject) } ?: emptyList()
            if (videos.isEmpty()) return null
            val audio = dash["audio"]?.jsonArray?.mapNotNull { parseTrack(it.jsonObject) }
                ?.filter { it.codecs.startsWith("mp4a") }
                ?.maxByOrNull { it.bandwidth }
            // Bilibili may return below the requested qn when the account lacks that tier.
            // Select the highest advertised id not above the request, then prefer H.264 among
            // codecs sharing that id so older hardware has the best chance of decoding it.
            val atOrBelow = videos.filter { it.id <= preferred }
            val selectedId = atOrBelow.maxOfOrNull { it.id } ?: videos.minOf { it.id }
            val video = videos.filter { it.id == selectedId }.sortedWith(compareBy<Track> {
                when {
                    it.codecs.startsWith("avc") -> 0
                    it.codecs.startsWith("hev") || it.codecs.startsWith("hvc") -> 1
                    else -> 2
                }
            }.thenByDescending { it.bandwidth }).firstOrNull() ?: return null
            val qualities = BiliQuality.optionsFromPlayurl(data)
            return Plan(
                video = video,
                audio = audio,
                mp4 = null,
                durationSec = dash["duration"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: 0.0,
                quality = BiliQuality.label(video.id),
                qualityQn = video.id,
                availableQualities = qualities,
            )
        }

        fun fromMp4(data: kotlinx.serialization.json.JsonObject): Plan? {
            val url = data.singleFile()?.get("url")?.jsonPrimitive?.content ?: return null
            if (!url.contains(".mp4")) return null
            val q = data["quality"]?.jsonPrimitive?.content?.toIntOrNull()
            val label = when (q) { 6, 16 -> "360P"; 32 -> "480P"; 64, 74 -> "720P"; 80 -> "1080P"; else -> "MP4" }
            return Plan(null, null, url, 0.0, label, q ?: 0)
        }

        // DASH preserves Bilibili's higher quality tiers, but playurl can still return signed
        // track URLs that reject this session. Probe both tracks before exposing them to ExoPlayer;
        // otherwise video mode fails with a late HTTP 403 instead of trying the progressive MP4.
        read("4048")?.let { d ->
            fromDash(d)?.takeIf { plan ->
                listOfNotNull(plan.video, plan.audio).all { probe(it.url, cookie) in 200..299 }
            }?.also { plan ->
                listOfNotNull(plan.video, plan.audio).forEach { rememberMediaHost(it.url) }
            }?.let { return it }
        }
        read("1")?.let { d ->
            fromMp4(d)?.takeIf { plan ->
                plan.mp4?.let { probe(it, cookie) in 200..299 } == true
            }?.also { plan ->
                plan.mp4?.let(::rememberMediaHost)
            }?.let { return it }
        }
        return null
    }

    /** 把分离的视频/音频轨拼成静态 MPD，交给 DashMediaSource（Bilight 的做法） */
    fun manifestOf(plan: Plan): String {
        fun xml(v: String) = v.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")
        fun adaptation(t: Track, video: Boolean): String {
            val dims = if (video) "width=\"${t.width}\" height=\"${t.height}\"" else "audioSamplingRate=\"48000\""
            val segBase = if (t.indexRange.isNotBlank() && t.initialization.isNotBlank())
                "<SegmentBase indexRange=\"${t.indexRange}\"><Initialization range=\"${t.initialization}\"/></SegmentBase>"
            else ""
            val mime = if (video) "video/mp4" else "audio/mp4"
            val kind = if (video) "video" else "audio"
            return "<AdaptationSet mimeType=\"$mime\" contentType=\"$kind\" segmentAlignment=\"true\">" +
                "<Representation id=\"${t.id}\" codecs=\"${xml(t.codecs)}\" bandwidth=\"${t.bandwidth}\" $dims>" +
                "<BaseURL>${xml(t.url)}</BaseURL>$segBase</Representation></AdaptationSet>"
        }
        val dur = plan.durationSec.takeIf { it > 0 }
        val video = plan.video?.let { adaptation(it, true) }.orEmpty()
        val audio = plan.audio?.let { adaptation(it, false) }.orEmpty()
        val durationAttribute = dur?.let { " mediaPresentationDuration=\"PT${it}S\"" }.orEmpty()
        val periodDuration = dur?.let { " duration=\"PT${it}S\"" }.orEmpty()
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
            "<MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\" type=\"static\" minBufferTime=\"PT1.5S\"" +
            durationAttribute + " profiles=\"urn:mpeg:dash:profile:isoff-on-demand:2011\">" +
            "<Period$periodDuration>$video$audio</Period></MPD>"
    }

    fun manifestDataUri(plan: Plan): String {
        val encoded = java.util.Base64.getEncoder().encodeToString(manifestOf(plan).toByteArray(Charsets.UTF_8))
        return "data:application/dash+xml;base64,$encoded"
    }

    data class Comment(val id: String, val user: String, val avatar: String, val content: String,
                       val likes: Long, val timeSec: Long, val level: Int = 0,
                       val userId: Long = 0, val likedByMe: Boolean = false, val replyCount: Int = 0,
                       val rootId: String? = null)
    data class CommentPage(val comments: List<Comment>, val total: Long, val more: Boolean,
        val nextCursor: String? = null)

    internal fun commentPage(body: String, page: Int, size: Int): CommentPage {
        val root = kotlinx.serialization.json.Json.parseToJsonElement(body).jsonObject
        val code = root["code"]?.jsonPrimitive?.content?.toIntOrNull() ?: throw ApiException(ErrorKind.Parse)
        if (code != 0) throw ApiException(when (code) {
            -101, 401 -> ErrorKind.Unauthorized
            403 -> ErrorKind.Forbidden
            412, 429 -> ErrorKind.RateLimited
            else -> ErrorKind.Server
        }, code)
        val data = root["data"]?.jsonObject ?: throw ApiException(ErrorKind.Parse)
        val replies = (data["replies"] as? JsonArray).orEmpty()
        val comments = replies.mapNotNull { el ->
            val o = el.jsonObject
            val content = o["content"]?.jsonObject?.get("message")?.jsonPrimitive?.content
                ?: return@mapNotNull null
            val member = o["member"] as? JsonObject
            Comment(
                id = o["rpid"]?.jsonPrimitive?.content ?: o["rpid_str"]?.jsonPrimitive?.content.orEmpty(),
                user = member?.get("uname")?.jsonPrimitive?.content ?: "哔哩哔哩用户",
                avatar = (member?.get("avatar")?.jsonPrimitive?.content ?: "")
                    .let { if (it.startsWith("//")) "https:$it" else it },
                content = decodeEntities(content).trim(),
                likes = o["like"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
                timeSec = o["ctime"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
                level = (member?.get("level_info") as? JsonObject)?.get("current_level")
                    ?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
                userId = member?.get("mid")?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
                likedByMe = o["action"]?.jsonPrimitive?.content?.toIntOrNull() == 1,
                replyCount = o["rcount"]?.jsonPrimitive?.content?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                rootId = o["root"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() && it != "0" },
            )
        }
        val cursor = data["cursor"] as? JsonObject
        if (cursor != null) {
            val pagination = cursor["pagination_reply"] as? JsonObject
            val offset = pagination?.get("next_offset")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val next = cursor["next"]?.jsonPrimitive?.contentOrNull?.takeIf { it.toLongOrNull()?.let { n -> n > 0 } == true }
            val token = offset ?: next
            val more = cursor["is_end"]?.jsonPrimitive?.content != "true" && token != null && comments.isNotEmpty()
            return CommentPage(comments, cursor["all_count"]?.jsonPrimitive?.content?.toLongOrNull()
                ?: comments.size.toLong(), more, token)
        }
        val pageInfo = data["page"] as? JsonObject
        val count = pageInfo?.get("count")?.jsonPrimitive?.content?.toLongOrNull()
        val total = pageInfo?.get("acount")?.jsonPrimitive?.content?.toLongOrNull() ?: count ?: comments.size.toLong()
        val more = replies.isNotEmpty() && (count?.let { page * size < it } ?: (replies.size >= size))
        return CommentPage(comments, total, more, if (more) "page:${page + 1}" else null)
    }

    fun comments(aid: String, hot: Boolean, page: Int = 1, size: Int = 20, cookie: String = "",
        cursor: String? = null): CommentPage {
        if (cursor?.startsWith("page:") != true) {
            val params = mutableMapOf(
                "oid" to aid, "type" to "1", "mode" to if (hot) "3" else "2",
                "plat" to "1", "web_location" to "1315875",
            )
            if (cursor?.toLongOrNull() != null) params["next"] = cursor
            else params["pagination_str"] = JsonObject(mapOf("offset" to JsonPrimitive(cursor.orEmpty()))).toString()
            val body = BiliWbi.get("/x/v2/reply/wbi/main", params, cookie)
            if (body != null) {
                val result = try { commentPage(body, page, size) } catch (error: ApiException) {
                    if (error.kind != ErrorKind.Server || cursor != null) throw error
                    null
                }
                if (result != null && (result.comments.isNotEmpty() || cursor != null)) return result
            }
            if (cursor != null) throw ApiException(ErrorKind.Network)
        }
        val sort = if (hot) 2 else 0
        val body = get("https://api.bilibili.com/x/v2/reply?type=1&oid=$aid&sort=$sort&ps=$size&pn=$page", cookie)
        return commentPage(body, page, size)
    }

    fun replies(aid: String, rootId: String, page: Int = 1, size: Int = 20,
        cookie: String = ""): CommentPage {
        val body = get("https://api.bilibili.com/x/v2/reply/reply?type=1&oid=$aid" +
            "&root=$rootId&ps=$size&pn=$page", cookie)
        return commentPage(body, page, size)
    }

    private fun postComment(path: String, cookie: String, csrf: String, fields: Map<String, String>): Boolean =
        runCatching {
            val connection = (URL("https://api.bilibili.com$path").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 12_000
                readTimeout = 15_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Referer", "https://www.bilibili.com/")
                if (cookie.isNotBlank()) setRequestProperty("Cookie", cookie)
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            }
            val body = (fields + ("csrf" to csrf)).entries.joinToString("&") { (key, value) ->
                "${java.net.URLEncoder.encode(key, "UTF-8")}=${java.net.URLEncoder.encode(value, "UTF-8")}"
            }
            try {
                connection.outputStream.use { it.write(body.toByteArray()) }
                val text = connection.inputStream.bufferedReader().use { it.readText() }
                kotlinx.serialization.json.Json.parseToJsonElement(text).jsonObject["code"]
                    ?.jsonPrimitive?.content?.toIntOrNull() == 0
            } finally {
                connection.disconnect()
            }
        }.getOrDefault(false)

    fun sendComment(aid: String, content: String, rootId: String?, parentId: String?, cookie: String, csrf: String): Boolean {
        if (cookie.isBlank() || csrf.isBlank()) return false
        val fields = linkedMapOf(
            "oid" to aid,
            "type" to "1",
            "message" to content,
            "plat" to "1",
        )
        if (!rootId.isNullOrBlank() && !parentId.isNullOrBlank()) {
            fields["root"] = rootId
            fields["parent"] = parentId
        }
        return postComment("/x/v2/reply/add", cookie, csrf, fields)
    }

    fun deleteComment(aid: String, rpid: String, cookie: String, csrf: String): Boolean {
        if (cookie.isBlank() || csrf.isBlank()) return false
        return postComment("/x/v2/reply/del", cookie, csrf,
            linkedMapOf("oid" to aid, "type" to "1", "rpid" to rpid))
    }
}
