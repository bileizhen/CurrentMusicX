// QQ lyric matching informed by Folia Major, AGPL-3.0, aecd330b720eb8fc728e6b10ebcec261b144d683.
// Original Folia contributors retain attribution. Uses QQ's public web catalogue and lyric endpoints.
package io.github.currencortex.music.feature.lyrics.data

import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Cookie-free QQ matching. QRC supplies real word timing; public LRC remains the fallback. */
class QqLyricsMatchSource(
    client: OkHttpClient = OkHttpClient(),
    baseUrl: String = "https://c.y.qq.com/",
    musicuUrl: String = "https://u.y.qq.com/cgi-bin/musicu.fcg",
    private val log: (String) -> Unit = {},
) {
    private val base = baseUrl.toHttpUrl()
    private val musicu = musicuUrl.toHttpUrl()
    private val client = client.newBuilder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(4, TimeUnit.SECONDS)
        .callTimeout(6, TimeUnit.SECONDS).cookieJar(CookieJar.NO_COOKIES).authenticator(Authenticator.NONE)
        .proxyAuthenticator(Authenticator.NONE).followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .apply { interceptors().clear(); networkInterceptors().clear() }.build()

    suspend fun search(query: String): List<LyricsCandidate> = bounded {
        val text = query.trim()
        if (text.isEmpty()) return@bounded emptyList()
        require(text.length <= OnlineLyricsMatcher.MAX_QUERY_LENGTH) { "搜索关键词过长" }
        // The album remains candidate-ranking evidence; including it in QQ's keyword can hide
        // the right recording, especially for long editions and soundtrack catalogue names.
        val parts = text.split(Regex("\\s+-\\s+"))
        val keyword = parts.take(2).joinToString(" ")
        var allowLite = true
        val results = searchCatalogue(keyword, allowLite) { allowLite = false }
        // Multiple artists can over-constrain QQ's keyword search. Keep the original metadata
        // for the matcher's assessment, but offer title-only candidates when the catalogue is empty.
        val title = parts.first().trim()
        if (results.isNotEmpty() || title.isEmpty() || title == keyword) results
        else searchCatalogue(title, allowLite) {}
    }

    private suspend fun searchCatalogue(
        keyword: String,
        allowLite: Boolean,
        onLiteUnavailable: () -> Unit,
    ): List<LyricsCandidate> {
        if (allowLite) {
            var timedOut = false
            val lite = try {
                withTimeoutOrNull(LITE_SEARCH_TIMEOUT_MS) { searchLite(keyword) }.also {
                    if (it == null) timedOut = true
                }
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                log("QQ lite search failed, falling back to legacy search: ${e.message}")
                null
            }
            if (lite != null) return lite
            onLiteUnavailable()
            if (timedOut) {
                log("QQ lite search timed out after ${LITE_SEARCH_TIMEOUT_MS}ms, falling back to legacy search")
            }
        }
        return searchLegacyCatalogue(keyword)
    }

    private suspend fun searchLite(keyword: String): List<LyricsCandidate> {
        val comm = buildJsonObject {
            put("ct", 11)
            put("cv", "1003006")
            put("v", "1003006")
            put("tmeAppID", "qqmusiclight")
            put("nettype", "NETWORK_WIFI")
            put("udid", "0")
            put("uid", "0")
        }
        val param = buildJsonObject {
            put("search_id", ThreadLocalRandom.current().nextLong(10_000_000_000_000_000L, 99_999_999_999_999_999L).toString())
            put("remoteplace", "search.android.keyboard")
            put("query", keyword)
            put("search_type", 7)
            put("num_per_page", OnlineLyricsMatcher.MAX_RESULTS)
            put("page_num", 1)
            put("highlight", 0)
            put("nqc_flag", 0)
            put("page_id", 1)
            put("grp", 1)
        }
        val data = postMusicu("music.search.SearchCgiService", "DoSearchForQQMusicLite", param, comm, "okhttp/3.14.9")
        val body = data["body"] as? JsonObject ?: throw LyricsMatchException("QQ 音乐响应缺少 body")
        val songs = (body["item_song"] as? JsonArray).orEmpty()
        return songs.asSequence().mapNotNull { value ->
            val row = value as? JsonObject ?: return@mapNotNull null
            val mid = row.string("mid").ifBlank { row.string("songmid") }.takeIf { it.matches(SONG_MID) }
                ?: return@mapNotNull null
            val title = cleanLabel(row.string("name").ifBlank { row.string("title") }.ifBlank { row.string("songname") })
            if (title.isBlank()) return@mapNotNull null
            val artists = (row["singer"] as? JsonArray).orEmpty().mapNotNull { singer ->
                (singer as? JsonObject)?.string("name")?.let(::cleanLabel)?.takeIf(String::isNotBlank)
            }.joinToString(", ").take(1024)
            val album = row["album"] as? JsonObject
            val albumName = cleanLabel(album?.string("name").orEmpty().ifBlank { row.string("albumname") })
            val albumMid = album?.string("mid").orEmpty().ifBlank { row.string("albummid") }
                .takeIf { it.matches(SONG_MID) }.orEmpty()
            val seconds = row.number("interval")?.takeIf { it in 0..604_800 } ?: 0
            val id = (row.number("id") ?: row.number("songid"))?.takeIf { it > 0 }?.toString().orEmpty()
            LyricsCandidate(
                LyricsMatchSource.QQ_MUSIC,
                mid,
                title,
                artists,
                albumName,
                seconds * 1000,
                id.ifEmpty { mid },
                cover = if (albumMid.isNotEmpty()) "https://y.gtimg.cn/music/photo_new/T002R300x300M000$albumMid.jpg" else "",
            )
        }.distinctBy { it.id }.take(OnlineLyricsMatcher.MAX_RESULTS).toList()
    }

    private suspend fun searchLegacyCatalogue(keyword: String): List<LyricsCandidate> {
        val root = request("soso/fcgi-bin/search_for_qq_cp", mapOf("w" to keyword, "format" to "json", "p" to "1",
            "n" to OnlineLyricsMatcher.MAX_RESULTS.toString(), "ct" to "24", "qqmusic_ver" to "1298"))
        // QQ's public catalogue returns code=0/subcode=10003 with an empty song list for
        // "no results". Only that validated search shape is empty; other refusals remain errors.
        val noResults = root.number("code") == 0L && (root.number("retcode") ?: 0L) == 0L &&
            root.number("subcode") == 10003L &&
            (((root["data"] as? JsonObject)?.get("song") as? JsonObject)?.get("list") as? JsonArray)?.isEmpty() == true
        if (!noResults) checkBusiness(root, "搜索")
        val songs = root.obj("data").obj("song").array("list")
        return songs.asSequence().mapNotNull { value ->
            val row = value as? JsonObject ?: return@mapNotNull null
            val mid = row.string("songmid").takeIf { it.matches(SONG_MID) } ?: return@mapNotNull null
            val title = cleanLabel(row.string("songname"))
            if (title.isBlank()) return@mapNotNull null
            val artists = (row["singer"] as? JsonArray).orEmpty().mapNotNull { singer ->
                (singer as? JsonObject)?.string("name")?.let(::cleanLabel)?.takeIf(String::isNotBlank)
            }.joinToString(", ").take(1024)
            val seconds = row.number("interval")?.takeIf { it in 0..604_800 } ?: 0
            val id = row.number("songid")?.takeIf { it > 0 }?.toString().orEmpty()
            val albumMid = row.string("albummid").takeIf { it.matches(SONG_MID) }.orEmpty()
            LyricsCandidate(LyricsMatchSource.QQ_MUSIC, mid, title, artists, cleanLabel(row.string("albumname")),
                seconds * 1000, id.ifEmpty { mid },
                cover = if (albumMid.isNotEmpty()) "https://y.gtimg.cn/music/photo_new/T002R300x300M000$albumMid.jpg" else "")
        }.distinctBy { it.id }.take(OnlineLyricsMatcher.MAX_RESULTS).toList()
    }

    suspend fun load(candidate: LyricsCandidate): LyricsDocument = bounded {
        require(candidate.source == LyricsMatchSource.QQ_MUSIC && candidate.id.matches(SONG_MID)) { "QQ 音乐歌曲编号无效" }
        val playLyric = try {
            withTimeoutOrNull(PLAY_LYRIC_TIMEOUT_MS) { loadPlayLyricInfo(candidate) }
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            log("QQ PlayLyricInfo ${candidate.id} unavailable: ${e.message}")
            null
        }
        if (playLyric != null) {
            log("QQ PlayLyricInfo ${candidate.id}: lines=${playLyric.lines.size} wordTags=${playLyric.lines.sumOf { it.words.size }} format=${playLyric.metadata.format}")
            return@bounded withMetadata(playLyric, candidate, source = playLyric.metadata.source)
        }

        val qrc = try {
            withTimeoutOrNull(QRC_TIMEOUT_MS) { loadQrc(candidate) }
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            log("QQ QRC ${candidate.id} unavailable: ${e.message}")
            null
        }
        if (qrc != null) {
            log("QQ QRC ${candidate.id}: lines=${qrc.lines.size} wordTags=${qrc.lines.sumOf { it.words.size }}")
            return@bounded withMetadata(qrc, candidate)
        }

        val root = request("lyric/fcgi-bin/fcg_query_lyric_new.fcg", mapOf("songmid" to candidate.id,
            "format" to "json", "nobase64" to "1", "g_tk" to "5381"))
        checkBusiness(root, "歌词")
        val main = QqLyricsDecoder.decodeTrack(root.string("lyric"))
        if (main.isBlank()) throw LyricsMatchException("QQ 音乐未提供这首歌的公开歌词")
        if (!QqLyricsDecoder.hasTimestamp(main)) {
            throw LyricsMatchException("QQ 音乐未提供可用的时间轴歌词，请切换其他来源")
        }
        val parsed = QqLyricsDecoder.parseDocument(
            mainRaw = main,
            transRaw = root.string("trans"),
            romaRaw = root.string("roma").ifBlank { root.string("romalrc") },
            source = "QQ Music",
        ).withoutEstimatedTiming()
        if (parsed.lines.isEmpty()) throw LyricsMatchException("QQ 音乐没有可识别的歌词时间轴")
        LyricsFileCodec.validate(parsed)
        log("QQ LRC ${candidate.id}: lines=${parsed.lines.size} wordTags=${parsed.lines.sumOf { it.words.size }}")
        withMetadata(parsed, candidate, source = "QQ Music")
    }

    private suspend fun loadPlayLyricInfo(candidate: LyricsCandidate): LyricsDocument {
        val numericId = candidate.id.takeIf { it.isNotEmpty() && it[0] != '0' }?.toLongOrNull()?.takeIf { it > 0 }
        val param = buildJsonObject {
            if (numericId != null) {
                put("songID", numericId)
            } else {
                put("songMID", candidate.id)
                candidate.reference.toLongOrNull()?.takeIf { it > 0 }?.let { put("songID", it) }
            }
            put("crypt", 0)
            put("qrc", 1)
            put("trans", 1)
            put("roma", 1)
        }
        val comm = buildJsonObject {
            put("ct", 24)
            put("cv", 0)
        }
        val data = postMusicu("music.musichallSong.PlayLyricInfo", "GetPlayLyricInfo", param, comm, "Mozilla/5.0")
        val rawLyric = data.string("lyric")
        if (rawLyric.isBlank()) throw LyricsMatchException("QQ 音乐未提供歌词")
        val document = QqLyricsDecoder.parseDocument(
            mainRaw = rawLyric,
            transRaw = data.string("trans"),
            romaRaw = data.string("roma"),
            source = "QQ Music",
        ).withoutEstimatedTiming()
        if (document.lines.isEmpty()) throw LyricsMatchException("QQ 音乐没有可识别的歌词时间轴")
        val resolvedSource = if (document.metadata.format == "QRC") "QQ Music QRC" else "QQ Music"
        val resolved = document.copy(metadata = document.metadata.copy(source = resolvedSource))
        LyricsFileCodec.validate(resolved)
        return resolved
    }

    private suspend fun loadQrc(candidate: LyricsCandidate): LyricsDocument {
        val musicId = candidate.reference.toLongOrNull()?.takeIf { it > 0 }
            ?: throw LyricsMatchException("QQ 音乐缺少 QRC 歌曲编号")
        val xml = requestText("qqmusic/fcgi-bin/lyric_download.fcg", mapOf(
            "version" to "15", "miniversion" to "82", "lrctype" to "4", "musicid" to musicId.toString()))
        val main = xmlCdata(xml, "content")
        if (main.isBlank()) throw LyricsMatchException("QQ 音乐未提供 QRC 歌词")
        val merged = QqLyricsDecoder.parseDocument(
            mainRaw = main,
            transRaw = xmlCdata(xml, "contentts"),
            romaRaw = xmlCdata(xml, "contentroma").ifBlank { xmlCdata(xml, "contentromalrc") },
            source = "QQ Music QRC",
        )
        if (merged.lines.isEmpty()) throw LyricsMatchException("QQ 音乐 QRC 没有可识别的时间轴")
        LyricsFileCodec.validate(merged)
        return merged
    }

    private suspend fun postMusicu(
        module: String,
        method: String,
        param: JsonObject,
        comm: JsonObject,
        userAgent: String,
    ): JsonObject = suspendCancellableCoroutine { continuation ->
        val payload = buildJsonObject {
            put("comm", comm)
            put("req", buildJsonObject {
                put("module", module)
                put("method", method)
                put("param", param)
            })
        }
        val req = Request.Builder()
            .url(musicu)
            .header("Accept", "application/json")
            .header("User-Agent", userAgent)
            .header("Referer", "https://y.qq.com/")
            .header("Origin", "https://y.qq.com")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val call = client.newCall(req)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) {
                    continuation.resumeWithException(LyricsMatchException("QQ 音乐网络请求失败", e))
                }
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val data = response.use {
                        if (!it.isSuccessful) throw LyricsMatchException("QQ 音乐请求失败（HTTP ${it.code}）")
                        val body = it.body
                        if (body.contentLength() > MAX_RESPONSE_BYTES) throw LyricsMatchException("QQ 音乐响应过大")
                        val source = body.source()
                        source.request(MAX_RESPONSE_BYTES.toLong() + 1)
                        if (source.buffer.size > MAX_RESPONSE_BYTES) throw LyricsMatchException("QQ 音乐响应过大")
                        val root = try {
                            Json.parseToJsonElement(source.readUtf8()) as? JsonObject
                                ?: throw IOException("Expected an object")
                        } catch (e: Exception) {
                            throw LyricsMatchException("QQ 音乐响应格式无效", e)
                        }
                        val rootCode = root.number("code") ?: throw LyricsMatchException("QQ 音乐响应缺少状态码")
                        if (rootCode != 0L) throw LyricsMatchException("QQ 音乐请求失败（$rootCode）")
                        val node = root.obj("req")
                        val nodeCode = node.number("code") ?: throw LyricsMatchException("QQ 音乐响应缺少状态码")
                        if (nodeCode != 0L) throw LyricsMatchException("QQ 音乐请求失败（$nodeCode）")
                        node.obj("data")
                    }
                    if (continuation.isActive) continuation.resume(data)
                } catch (e: Exception) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(
                            if (e is LyricsMatchException) e else LyricsMatchException("QQ 音乐响应读取失败", e)
                        )
                    }
                }
            }
        })
    }

    private fun xmlCdata(xml: String, tag: String): String =
        Regex("<$tag\\b[^>]*>\\s*<!\\[CDATA\\[(.*?)]]>\\s*</$tag>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(xml)?.groupValues?.get(1).orEmpty()

    private fun withMetadata(document: LyricsDocument, candidate: LyricsCandidate,
        source: String = "QQ Music QRC") = document.copy(metadata = document.metadata.copy(source = source,
        values = document.metadata.values + ("qqMusicId" to listOf(candidate.id))))

    private suspend fun requestText(path: String, params: Map<String, String>): String =
        suspendCancellableCoroutine { continuation ->
            val url = base.newBuilder().addPathSegments(path)
                .apply { params.forEach { (key, value) -> addQueryParameter(key, value) } }.build()
            val call = client.newCall(Request.Builder().url(url).header("Accept", "text/xml, */*")
                .header("User-Agent", "Mozilla/5.0").header("Referer", "https://y.qq.com/")
                .header("Origin", "https://y.qq.com").build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(
                        LyricsMatchException("QQ 音乐 QRC 网络请求失败", e))
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val text = response.use {
                            if (!it.isSuccessful) throw LyricsMatchException("QQ 音乐 QRC 请求失败（HTTP ${it.code}）")
                            val body = it.body ?: throw LyricsMatchException("QQ 音乐 QRC 返回了空响应")
                            if (body.contentLength() > MAX_RESPONSE_BYTES) throw LyricsMatchException("QQ 音乐 QRC 响应过大")
                            val source = body.source()
                            source.request(MAX_RESPONSE_BYTES.toLong() + 1)
                            if (source.buffer.size > MAX_RESPONSE_BYTES) throw LyricsMatchException("QQ 音乐 QRC 响应过大")
                            source.readUtf8()
                        }
                        if (continuation.isActive) continuation.resume(text)
                    } catch (e: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(
                            if (e is LyricsMatchException) e else LyricsMatchException("QQ 音乐 QRC 响应读取失败", e))
                    }
                }
            })
        }

    private suspend fun request(path: String, params: Map<String, String>): JsonObject = suspendCancellableCoroutine { continuation ->
        val url = base.newBuilder().addPathSegments(path).apply { params.forEach { (key, value) -> addQueryParameter(key, value) } }.build()
        val call = client.newCall(Request.Builder().url(url).header("Accept", "application/json")
            .header("User-Agent", "Mozilla/5.0").header("Referer", "https://y.qq.com/").header("Origin", "https://y.qq.com").build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(LyricsMatchException("QQ 音乐网络请求失败", e))
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val root = response.use {
                        if (!it.isSuccessful) throw LyricsMatchException("QQ 音乐请求失败（HTTP ${it.code}）")
                        val body = it.body ?: throw LyricsMatchException("QQ 音乐返回了空响应")
                        if (body.contentLength() > MAX_RESPONSE_BYTES) throw LyricsMatchException("QQ 音乐响应过大")
                        val source = body.source()
                        source.request(MAX_RESPONSE_BYTES.toLong() + 1)
                        if (source.buffer.size > MAX_RESPONSE_BYTES) throw LyricsMatchException("QQ 音乐响应过大")
                        try { Json.parseToJsonElement(source.readUtf8()) as? JsonObject ?: throw IOException("Expected an object") }
                        catch (e: Exception) { throw LyricsMatchException("QQ 音乐响应格式无效", e) }
                    }
                    if (continuation.isActive) continuation.resume(root)
                } catch (e: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(if (e is LyricsMatchException) e else LyricsMatchException("QQ 音乐响应读取失败", e))
                }
            }
        })
    }

    private suspend fun <T> bounded(block: suspend () -> T): T = try { withTimeout(7_000) { block() } }
    catch (e: TimeoutCancellationException) {
        currentCoroutineContext().ensureActive()
        throw LyricsMatchException("QQ 音乐歌词请求超时", e)
    }

    companion object {
        private const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024
        private const val LITE_SEARCH_TIMEOUT_MS = 1_800L
        private const val PLAY_LYRIC_TIMEOUT_MS = 2_500L
        private const val QRC_TIMEOUT_MS = 1_500L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val SONG_MID = Regex("[A-Za-z0-9_-]{1,128}")
        private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
        private fun JsonObject.number(key: String) = (get(key) as? JsonPrimitive)?.longOrNull
        private fun JsonObject.obj(key: String) = get(key) as? JsonObject ?: throw LyricsMatchException("QQ 音乐响应缺少 $key")
        private fun JsonObject.array(key: String) = get(key) as? JsonArray ?: throw LyricsMatchException("QQ 音乐响应缺少 $key")
        private fun checkBusiness(root: JsonObject, action: String) {
            val code = root.number("code") ?: throw LyricsMatchException("QQ 音乐${action}响应缺少状态码")
            val rejected = listOf(code, root.number("retcode") ?: 0, root.number("subcode") ?: 0).firstOrNull { it != 0L }
            if (rejected != null) throw LyricsMatchException("QQ 音乐${action}请求失败（$rejected），请切换来源或稍后重试")
        }
        private fun cleanLabel(value: String) = QqLyricsDecoder.entities(value).replace(Regex("<[^>]{1,80}>"), "").trim().take(512)
    }
}
