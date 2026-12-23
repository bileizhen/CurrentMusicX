// QQ lyric matching informed by Folia Major, AGPL-3.0, aecd330b720eb8fc728e6b10ebcec261b144d683.
// Original Folia contributors retain attribution. Uses QQ's public web catalogue and lyric endpoints.
package io.github.currencortex.music.feature.lyrics.data

import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import io.github.currencortex.music.feature.lyrics.model.LyricLine
import io.github.currencortex.music.feature.lyrics.model.withoutTranslationPlaceholder
import io.github.currencortex.music.feature.lyrics.parser.LyricsParser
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
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

/** Cookie-free QQ matching. QRC supplies real word timing; public LRC remains the fallback. */
class QqLyricsMatchSource(client: OkHttpClient = OkHttpClient(), baseUrl: String = "https://c.y.qq.com/",
    private val log: (String) -> Unit = {}) {
    private val base = baseUrl.toHttpUrl()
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
        val results = searchCatalogue(keyword)
        // Multiple artists can over-constrain QQ's keyword search. Keep the original metadata
        // for the matcher's assessment, but offer title-only candidates when the catalogue is empty.
        val title = parts.first().trim()
        if (results.isNotEmpty() || title.isEmpty() || title == keyword) results else searchCatalogue(title)
    }

    private suspend fun searchCatalogue(keyword: String): List<LyricsCandidate> {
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
        val main = decodeTrack(root.string("lyric"))
        if (main.isBlank()) throw LyricsMatchException("QQ 音乐未提供这首歌的公开歌词")
        if (!TIMESTAMP.containsMatchIn(main)) {
            throw LyricsMatchException("QQ 音乐未提供可用的时间轴歌词，请切换其他来源")
        }
        val translation = decodeTrack(root.string("trans"))
        val romanization = decodeTrack(root.string("roma").ifBlank { root.string("romalrc") })
        val parsed = LyricsParser.parse(buildJsonObject {
            put("lrc", main); put("tlyric", translation); put("romalrc", romanization)
        }).withoutEstimatedTiming()
        if (parsed.lines.isEmpty()) throw LyricsMatchException("QQ 音乐没有可识别的歌词时间轴")
        LyricsFileCodec.validate(parsed)
        log("QQ LRC ${candidate.id}: lines=${parsed.lines.size} wordTags=${parsed.lines.sumOf { it.words.size }}")
        withMetadata(parsed, candidate, source = "QQ Music")
    }

    private suspend fun loadQrc(candidate: LyricsCandidate): LyricsDocument {
        val musicId = candidate.reference.toLongOrNull()?.takeIf { it > 0 }
            ?: throw LyricsMatchException("QQ 音乐缺少 QRC 歌曲编号")
        val xml = requestText("qqmusic/fcgi-bin/lyric_download.fcg", mapOf(
            "version" to "15", "miniversion" to "82", "lrctype" to "4", "musicid" to musicId.toString()))
        val main = decodeQrc(xmlCdata(xml, "content"))
        if (main.isBlank()) throw LyricsMatchException("QQ 音乐未提供 QRC 歌词")
        val document = LyricsFileCodec.decode(main.toByteArray(Charsets.UTF_8), "lyrics.qrc").document
        if (document.lines.isEmpty()) throw LyricsMatchException("QQ 音乐 QRC 没有可识别的时间轴")
        val translation = decodeAuxiliary(xmlCdata(xml, "contentts"))
        val romanization = decodeAuxiliary(xmlCdata(xml, "contentroma").ifBlank { xmlCdata(xml, "contentromalrc") })
        val merged = document.copy(lines = document.lines.map { line ->
            line.copy(
                translation = line.translation.ifBlank {
                    nearestLine(translation, line.startTimeMs)?.text.orEmpty().withoutTranslationPlaceholder()
                },
                romanization = line.romanization.ifBlank {
                    nearestLine(romanization, line.startTimeMs)?.text.orEmpty()
                })
        })
        LyricsFileCodec.validate(merged)
        return merged
    }

    private fun decodeAuxiliary(value: String): LyricsDocument? {
        val raw = decodeQrc(value)
        if (raw.isBlank()) return null
        val trimmed = raw.trimStart()
        val extension = if (trimmed.contains("LyricContent=") ||
            Regex("^\\[\\d+,\\d+\\]", RegexOption.MULTILINE).containsMatchIn(trimmed)) "qrc" else "lrc"
        return try {
            LyricsFileCodec.decode(raw.toByteArray(Charsets.UTF_8), "auxiliary.$extension").document
        } catch (_: Exception) {
            null
        }
    }

    /** Auxiliary tracks commonly differ from the main timeline by a few milliseconds. */
    private fun nearestLine(document: LyricsDocument?, timeMs: Long): LyricLine? {
        val lines = document?.lines ?: return null
        if (lines.isEmpty()) return null
        var low = 0
        var high = lines.lastIndex
        while (low <= high) {
            val middle = (low + high) ushr 1
            val delta = lines[middle].startTimeMs - timeMs
            when {
                delta < 0 -> low = middle + 1
                delta > 0 -> high = middle - 1
                else -> return lines[middle]
            }
        }
        val before = lines.getOrNull(high)
        val after = lines.getOrNull(low)
        return listOfNotNull(before, after)
            .filter { abs(it.startTimeMs - timeMs) <= AUXILIARY_TIME_TOLERANCE_MS }
            .minByOrNull { abs(it.startTimeMs - timeMs) }
    }

    private fun decodeQrc(value: String): String {
        val text = value.trim()
        if (text.isEmpty()) return ""
        return if (QRC_HEX.matches(text.replace(Regex("\\s+"), ""))) QqQrcDecoder.decrypt(text) else text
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
        private const val QRC_TIMEOUT_MS = 1_500L
        private const val AUXILIARY_TIME_TOLERANCE_MS = 100L
        private val SONG_MID = Regex("[A-Za-z0-9_-]{1,128}")
        private val QRC_HEX = Regex("[0-9A-Fa-f]+")
        private val TIMESTAMP = Regex("\\[\\d{1,4}:\\d{1,2}(?:\\.\\d{1,3})?]")
        private val COLON_FRACTION_TIMESTAMP = Regex("\\[(\\d{1,4}:[0-5]?\\d):(\\d{1,3})]")
        private val ENTITY = Regex("&(#(?:x[0-9a-fA-F]{1,6}|[0-9]{1,7})|amp|lt|gt|quot|apos|nbsp);")
        private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
        private fun JsonObject.number(key: String) = (get(key) as? JsonPrimitive)?.longOrNull
        private fun JsonObject.obj(key: String) = get(key) as? JsonObject ?: throw LyricsMatchException("QQ 音乐响应缺少 $key")
        private fun JsonObject.array(key: String) = get(key) as? JsonArray ?: throw LyricsMatchException("QQ 音乐响应缺少 $key")
        private fun checkBusiness(root: JsonObject, action: String) {
            val code = root.number("code") ?: throw LyricsMatchException("QQ 音乐${action}响应缺少状态码")
            val rejected = listOf(code, root.number("retcode") ?: 0, root.number("subcode") ?: 0).firstOrNull { it != 0L }
            if (rejected != null) throw LyricsMatchException("QQ 音乐${action}请求失败（$rejected），请切换来源或稍后重试")
        }
        private fun cleanLabel(value: String) = entities(value).replace(Regex("<[^>]{1,80}>"), "").trim().take(512)
        private fun entities(value: String): String = ENTITY.replace(value) { match ->
            when (val name = match.groupValues[1]) {
                "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"; "nbsp" -> " "
                else -> {
                    val code = if (name.startsWith("#x")) name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()
                    code?.takeIf { it in 1..0x10ffff && it !in 0xd800..0xdfff }?.let { String(Character.toChars(it)) } ?: match.value
                }
            }
        }
        private fun decodeTrack(value: String): String {
            if (value.isBlank()) return ""
            val plain = normalizeTrack(value)
            if (plain.toByteArray(Charsets.UTF_8).size > LyricsFileCodec.MAX_BYTES) throw LyricsMatchException("QQ 音乐歌词文件过大")
            if (TIMESTAMP.containsMatchIn(plain)) return plain
            val bytes = try { Base64.getDecoder().decode(plain.replace(Regex("\\s+"), "")) }
            // nobase64=1 can return ordinary text without timestamps. Missing timing is
            // not an encoding error; the caller requires timing only for the main track.
            catch (_: IllegalArgumentException) { return plain }
            if (bytes.size > LyricsFileCodec.MAX_BYTES) throw LyricsMatchException("QQ 音乐歌词文件过大")
            val decoded = try { Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString() }
            // Plain ASCII lyrics can also look like Base64. Only a decoded timed track
            // is usable; otherwise the untimed text remains subject to the caller's check.
            catch (_: CharacterCodingException) { return plain }
            return normalizeTrack(decoded)
        }

        private fun normalizeTrack(value: String): String {
            // QQ also emits [mm:ss:ff], including [00:00:00] for its instrumental notice.
            // Preserve the fraction's precision and the source timing; this is plain LRC, not Base64/QRC.
            val text = entities(value).replace("\r\n", "\n").replace('\r', '\n')
            return COLON_FRACTION_TIMESTAMP.replace(text) { "[${it.groupValues[1]}.${it.groupValues[2]}]" }
        }
    }
}
