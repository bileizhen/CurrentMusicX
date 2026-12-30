package io.github.currencortex.music.feature.lyrics.data

import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.lyrics.domain.*
import io.github.currencortex.music.feature.lyrics.model.*
import io.github.currencortex.music.feature.lyrics.ttml.TtmlParser
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class LyricsLoadChannel(val label: String) {
    ONLINE("在线"),
    CACHE("本地缓存"),
    AUTO_MATCH("在线匹配"),
    MANUAL_MATCH("手动匹配"),
    IMPORTED("导入文件"),
    LOCAL_EMBEDDED("内嵌歌词"),
    LOCAL_FILE("本地文件"),
}

data class LyricsIssue(val code: LyricsErrorCode, val detail: String)
data class LyricsResult(val document: LyricsDocument = LyricsDocument(), val error: String? = null,
    val issues: List<LyricsIssue> = emptyList(), val origin: LyricsOrigin? = null,
    val sourceDocument: LyricsDocument? = null, val timingAlignment: LyricsTimingAlignment? = null,
    val channel: LyricsLoadChannel? = null)
data class LyricsSelection(val identity: List<Any?>, val provider: LyricsProvider, val origin: LyricsOrigin? = null,
    val automatic: Boolean = false)

class LyricsRepository(private val ttml: LyricsProvider, private val fallback: LyricsProvider,
    private val cache: LyricsCache, private val log: (String) -> Unit = {},
    private val selection: (() -> LyricsSelection)? = null,
    private val overrides: SongLyricsStore? = null,
    private val autoMatch: (suspend (Song) -> SavedLyrics?)? = null,
    private val alignMatch: (suspend (Song, SavedLyrics) -> SavedLyrics)? = null,
    private val localLyrics: (suspend (Song) -> SavedLyrics?)? = null,
    private val matchedCache: MatchedLyricsCache? = null,
    private val now: () -> Long = System::currentTimeMillis) {
    var directBili: (suspend (Song) -> LyricsDocument?)? = null
    // Downloads of other tracks must not queue playback behind slow network calls.
    private class SongLock(val mutex: Mutex = Mutex(), var users: Int = 0)
    private val locks = mutableMapOf<String, SongLock>()
    private suspend fun <T> withSongLock(song: Song, block: suspend () -> T): T {
        val key = SongLyricsStore.identity(song)
        val lock = synchronized(locks) { locks.getOrPut(key) { SongLock() }.also { it.users++ } }
        return try { lock.mutex.withLock { block() } } finally {
            synchronized(locks) { if (--lock.users == 0) locks.remove(key) }
        }
    }

    /** Optional first paint only. The normal load still refreshes and re-ranks every source. */
    internal suspend fun cachedPreview(song: Song): LyricsResult? = withContext(Dispatchers.IO) {
        if (song.video || song.musicSource == io.github.currencortex.music.data.song.MusicSource.BILIBILI ||
            song.musicSource == io.github.currencortex.music.data.song.MusicSource.LOCAL ||
            selection?.invoke()?.automatic != true || overrides?.settings(song)?.activeOrigin != null) return@withContext null
        val saved = matchedCache?.read(song) ?: return@withContext null
        val document = saved.document.withInlineTranslationBlocks()
        LyricsResult(saved.timingAlignment?.applyTo(document) ?: document, origin = saved.origin,
            sourceDocument = document, timingAlignment = saved.timingAlignment, channel = LyricsLoadChannel.CACHE)
    }

    private data class MemoryEntry(val result: LyricsResult, val savedAtMillis: Long, val expiresAtMillis: Long?)
    private val memory = linkedMapOf<Pair<List<Any?>, List<LyricsKey>>, MemoryEntry>()
    suspend fun load(song: Song): LyricsResult = withContext(Dispatchers.IO) { withSongLock(song) {
        // User-selected files/matches are authoritative, including explicit instrumental results.
        overrides?.active(song)?.let { saved ->
            val aligned = if (saved.timingAlignment == null && saved.origin.provider in
                setOf("amll", "qq_music", "qishui", "current_music", "kugou")) alignMatch?.invoke(song, saved) ?: saved else saved
            val channel = if (aligned.origin.provider == "imported") LyricsLoadChannel.IMPORTED else LyricsLoadChannel.MANUAL_MATCH
            return@withSongLock LyricsResult(aligned.timingAlignment?.applyTo(aligned.document) ?: aligned.document,
                origin = aligned.origin, sourceDocument = aligned.document, timingAlignment = aligned.timingAlignment,
                channel = channel)
        }
        if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.BILIBILI) {
            val document = try { directBili?.invoke(song) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
            return@withSongLock if (document?.lines?.isNotEmpty() == true) {
                val origin = LyricsOrigin("哔哩哔哩字幕", "bilibili", song.externalIds.bilibiliBvid.orEmpty())
                LyricsResult(document, origin = origin, sourceDocument = document)
            } else LyricsResult(error = "暂无字幕")
        }
        // Local metadata belongs to this exact recording and works without an online reference.
        // Manual imports above remain authoritative. Read afresh so edited file tags are visible.
        val issues = mutableListOf<LyricsIssue>()
        fun issue(code: LyricsErrorCode, detail: String) { issues.add(LyricsIssue(code, detail)); log("$code: $detail") }
        var localFailure: String? = null
        if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.LOCAL) {
            val local = try { localLyrics?.invoke(song) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                localFailure = if (e is EmbeddedLyricsDecodeException) "本地内嵌歌词格式暂不支持" else "本地内嵌歌词暂时无法读取"
                issue(LyricsErrorCode.PARSE_ERROR, "$localFailure (${e.javaClass.simpleName})")
                null
            }
            local?.takeIf { it.document.lines.isNotEmpty() }?.let {
                val channel = if (it.origin.label.contains("内嵌")) LyricsLoadChannel.LOCAL_EMBEDDED else LyricsLoadChannel.LOCAL_FILE
                return@withSongLock LyricsResult(it.document, origin = it.origin, sourceDocument = it.document, channel = channel)
            }
        }
        val keys = LyricsMatcher.candidates(song)
        val selected = selection?.invoke()
        val platformLyricsProvider = song.musicSource in setOf(
            io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC,
            io.github.currencortex.music.data.song.MusicSource.QISHUI,
        )
        val qqMusic = song.musicSource == io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC
        val qishui = song.musicSource == io.github.currencortex.music.data.song.MusicSource.QISHUI
        val selectedOrigin = if (qqMusic) LyricsOrigin("QQ 音乐", "qq_music", song.externalIds.qqMusicId.orEmpty())
            else if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.QISHUI)
                LyricsOrigin("汽水音乐", "qishui", song.externalIds.qishuiId.orEmpty())
            else if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.EMBY)
            LyricsOrigin("Emby", "emby") else if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.NAVIDROME)
            LyricsOrigin("Navidrome", "navidrome") else selected?.origin
        val memoryKey = (selected?.identity.orEmpty() + listOf(selected?.automatic == true, SongLyricsStore.identity(song))) to keys
        fun remember(document: LyricsDocument, origin: LyricsOrigin? = selectedOrigin,
            source: LyricsDocument? = null, alignment: LyricsTimingAlignment? = null,
            expiresAtMillis: Long? = null, channel: LyricsLoadChannel? = LyricsLoadChannel.ONLINE): LyricsResult {
            val result = LyricsResult(document, issues = issues.toList(), origin = origin,
                sourceDocument = source, timingAlignment = alignment, channel = channel)
            if (keys.isNotEmpty()) synchronized(memory) {
                memory[memoryKey] = MemoryEntry(result, now(), expiresAtMillis)
                if (memory.size > 16) memory.remove(memory.keys.first())
            }
            return result
        }
        var automaticFailed = false
        suspend fun matchAutomatically(): LyricsResult? = try {
            autoMatch?.invoke(song)?.takeIf { it.document.lines.isNotEmpty() }?.let {
                // Keep the winner on disk so the next load can fall back without a network.
                currentCoroutineContext().ensureActive()
                matchedCache?.let { cache -> synchronized(cache) { cache.write(song, it) } }
                remember(it.timingAlignment?.applyTo(it.document) ?: it.document, it.origin, it.document, it.timingAlignment,
                    channel = LyricsLoadChannel.AUTO_MATCH)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            automaticFailed = true
            issue(LyricsErrorCode.NETWORK_ERROR, "Automatic matching: ${e.javaClass.simpleName}")
            null
        }
        fun cachedAutomaticMatch(): LyricsResult? = matchedCache?.read(song)?.let {
            remember(it.timingAlignment?.applyTo(it.document) ?: it.document,
                it.origin, it.document, it.timingAlignment, channel = LyricsLoadChannel.CACHE)
        }
        fun unavailable() = LyricsResult(error = localFailure ?: if (automaticFailed) "歌词暂时无法读取，请稍后重试" else "暂无歌词",
            issues = issues.toList())
        // Automatic selection is a fresh comparison on every load. A previous
        // provider/cache result must not take precedence over the current winner.
        // QQ still gets the direct provider fallback below when auto matching finds nothing.
        // Qishui returns exact lyrics with the track. Try that first so the player does
        // not wait for every cross-platform matcher before showing its native lyrics.
        var automaticMatchAttempted = false
        if (selected?.automatic == true && !qishui) {
            automaticMatchAttempted = true
            matchAutomatically()?.let { return@withSongLock it }
            // Matching compares providers afresh every load; only when it fails is the last
            // winner used, so an offline session still shows lyrics.
            cachedAutomaticMatch()?.let { return@withSongLock it }
            if (!qqMusic) return@withSongLock unavailable()
        }
        synchronized(memory) {
            memory[memoryKey]?.takeIf { keys.isNotEmpty() }?.let { entry ->
                val at = now()
                if (entry.expiresAtMillis == null || at >= entry.savedAtMillis && at < entry.expiresAtMillis)
                    return@withSongLock entry.result
                memory.remove(memoryKey)
            }
        }
        fun parse(raw: String, key: LyricsKey): LyricsDocument {
            val document = TtmlParser.parse(raw)
            if (!LyricsMatcher.matches(document.metadata.values, key)) throw LyricsException(LyricsErrorCode.UNSUPPORTED_FORMAT, "TTML platform metadata does not match ${key.source}/${key.songId}")
            return document
        }
        // An explicitly selected source must not be overridden by cached AMLL TTML.
        for (key in if (selected == null) keys else emptyList()) synchronized(cache) {
            try {
                cache.read(key)?.let {
                    return@withSongLock remember(parse(it, key), LyricsOrigin("AMLL 逐字歌词", "amll", key.songId),
                        channel = LyricsLoadChannel.CACHE)
                }
            } catch (e: LyricsException) {
                issue(e.code, "Cached ${key.cacheName}: ${e.message}")
                try { cache.remove(key) } catch (e: Exception) { issue(LyricsErrorCode.PARSE_ERROR, "Cache removal: ${e.javaClass.simpleName}") }
            } catch (e: Exception) { issue(LyricsErrorCode.PARSE_ERROR, "Cache read: ${e.javaClass.simpleName}") }
        }
        for (provider in if (platformLyricsProvider) listOf(ttml, fallback)
            else selected?.let { listOf(it.provider) } ?: listOf(ttml, fallback)) {
            val result = try { provider.findLyrics(song) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { issue(LyricsErrorCode.NETWORK_ERROR, "Provider: ${e.javaClass.simpleName}"); continue }
            when (result) {
                is LyricsProviderResult.Failure -> issue(result.code, result.detail)
                is LyricsProviderResult.Parsed -> if (result.document.lines.isNotEmpty())
                    return@withSongLock remember(result.document, expiresAtMillis = result.expiresAtMillis,
                        channel = if (result.fromCache) LyricsLoadChannel.CACHE else LyricsLoadChannel.ONLINE)
                    else issue(LyricsErrorCode.NO_LYRICS, "Provider returned an empty document")
                is LyricsProviderResult.Ttml -> try {
                    val document = parse(result.text, result.key)
                    try { synchronized(cache) { cache.write(result.key, result.text) } } catch (e: Exception) { issue(LyricsErrorCode.PARSE_ERROR, "Cache write: ${e.javaClass.simpleName}") }
                    return@withSongLock remember(document, LyricsOrigin("AMLL 逐字歌词", "amll", result.key.songId),
                        channel = LyricsLoadChannel.ONLINE)
                } catch (e: LyricsException) { issue(e.code, e.message.orEmpty()) }
            }
        }
        // A failed default lookup may still have a reliable match on another platform.
        // Cache that document as a lookup result, separately from durable manual choices.
        if (!automaticMatchAttempted) matchAutomatically()?.let { return@withSongLock it }
        // Qishui checks native lyrics before automatic matching, so its offline fallback is
        // reached here rather than through the early AUTO path above.
        if (qishui && selected?.automatic == true) cachedAutomaticMatch()?.let { return@withSongLock it }
        unavailable()
    }.let { result -> result.copy(document = result.document.withInlineTranslationBlocks(),
        sourceDocument = result.sourceDocument?.withInlineTranslationBlocks()) } }
}
