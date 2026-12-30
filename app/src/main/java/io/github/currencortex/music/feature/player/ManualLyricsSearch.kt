package io.github.currencortex.music.feature.player

import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.lyrics.data.LyricsCandidate
import io.github.currencortex.music.feature.lyrics.data.LyricsMatchException
import io.github.currencortex.music.feature.lyrics.data.LyricsMatchSource
import io.github.currencortex.music.feature.lyrics.data.OnlineLyricsMatcher
import io.github.currencortex.music.feature.lyrics.domain.LyricsMatcher
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal data class ManualLyricsHit(val candidate: LyricsCandidate, val score: Int?) {
    val key get() = candidate.source to candidate.reference.ifEmpty { candidate.id }
}

// Keep the desktop title/artist query short. Album and duration still participate in ranking.
internal fun manualLyricsQuery(song: Song): String {
    val title = song.name.trim().replace(Regex("""^\d{1,3}[.、_-]\s+"""), "").ifBlank { song.name.trim() }
    val artist = song.artists.trim().takeUnless { it == "未知艺人" || title.contains(it, ignoreCase = true) }
    return listOfNotNull(title, artist).filter(String::isNotBlank).joinToString(" - ")
        .take(OnlineLyricsMatcher.MAX_QUERY_LENGTH)
}

internal fun Song.canStartLyricsSearch() =
    !privateLibrary && !neteaseCloud && musicSource != MusicSource.LOCAL && !video

/** Each search owns its children. Closing the panel, changing a tab or picking a hit cancels the rest. */
internal fun manualLyricsSearch(
    song: Song,
    source: LyricsMatchSource?,
    query: String,
    search: suspend (LyricsMatchSource, String) -> List<LyricsCandidate>,
    score: (Song, LyricsCandidate) -> Int = OnlineLyricsMatcher.Companion::metadataMatchPercent,
    worker: CoroutineDispatcher = Dispatchers.Default,
): Flow<List<ManualLyricsHit>> = flow {
    val sources = source?.let { listOf(it) } ?: LyricsMatchSource.entries
    val hits = linkedMapOf<Pair<LyricsMatchSource, String>, ManualLyricsHit>()
    // A known id can already be previewed while alternative versions are still being searched.
    if (LyricsMatchSource.NETEASE in sources && query == manualLyricsQuery(song) && !song.privateLibrary) {
        val id = LyricsMatcher.candidates(song).firstOrNull { it.source == MusicSource.NETEASE }
            ?.songId?.toLongOrNull()?.takeIf { it > 0 }?.toString()
        if (id != null) {
            val direct = ManualLyricsHit(LyricsCandidate(LyricsMatchSource.NETEASE, id, song.name,
                song.artists, song.album, song.durationMs, id, song.cover), null)
            hits[direct.key] = direct
            emit(listOf(direct))
        }
    }
    val hasDirect = hits.isNotEmpty()
    var failures = 0
    channelFlow<List<ManualLyricsHit>?> {
        for (provider in sources) launch(worker) {
            val batch = try {
                val candidates = withTimeoutOrNull(if (source == null) 4_500L else 8_000L) {
                    search(provider, query)
                } ?: throw LyricsMatchException("${provider.shortLabel}搜索超时")
                candidates.map {
                    ensureActive()
                    ManualLyricsHit(it, score(song, it))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                if (source != null && !hasDirect) throw e
                null
            }
            send(batch)
        }
    }.collect { batch ->
        if (batch == null) failures++ else if (batch.isNotEmpty()) {
            for (hit in batch) hits.putIfAbsent(hit.key, hit)
            emit(hits.values.sortedByDescending { it.score ?: 101 })
        }
    }
    if (failures == sources.size && hits.isEmpty()) throw LyricsMatchException("各来源搜索失败，请检查网络后重试")
}
