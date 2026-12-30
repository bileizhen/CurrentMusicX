package io.github.currencortex.music.feature.lyrics.data

import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import io.github.currencortex.music.feature.lyrics.model.LyricsTimingAlignment
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class PlaybackLyricsState(val document: LyricsDocument = LyricsDocument(), val loading: Boolean = false,
    val error: String? = null, val issues: List<LyricsIssue> = emptyList(), val songId: Long? = null,
    val songKey: String? = null, val origin: LyricsOrigin? = null, val songOffsetMs: Long = 0,
    val sourceDocument: LyricsDocument? = null, val timingAlignment: LyricsTimingAlignment? = null,
    val channel: LyricsLoadChannel? = null) {
    fun matches(song: Song?): Boolean = song != null &&
        if (songKey != null) songKey == SongLyricsStore.identity(song) else songId == song.id
}
data class LyricsRequest(val song: Song?, val session: List<Any?> = emptyList())

/** Content changes reload the current song; timing-only edits update the clock without a fetch. */
fun managedLyricsRequests(requests: Flow<LyricsRequest>, settings: Flow<Map<String, LyricsSongSettings>>): Flow<LyricsRequest> =
    combine(requests, settings) { request, choices ->
        val revision = request.song?.let { choices[SongLyricsStore.identity(it)]?.contentRevision } ?: 0L
        request.copy(session = request.session + revision)
    }.distinctUntilChanged()

/** Application-owned data, not tied to an Activity, renderer, or PlayerViewModel subscriber. */
class PlaybackLyrics(requests: Flow<LyricsRequest>, private val load: suspend (Song) -> LyricsResult,
    scope: CoroutineScope, songSettings: StateFlow<Map<String, LyricsSongSettings>>? = null,
    previewStartMs: Flow<Long> = flowOf(0L),
    cachedPreview: (suspend (Song) -> LyricsResult?)? = null) {
    private val mutable = MutableStateFlow(PlaybackLyricsState())
    val state: StateFlow<PlaybackLyricsState> = combine(mutable,
        songSettings ?: flowOf(emptyMap()), previewStartMs) { lyrics, settings, clipStartMs ->
        val userOffset = settings[lyrics.songKey]?.offsetMs ?: 0
        // Preview audio starts at 0 in the player but represents a later point in the song.
        lyrics.copy(songOffsetMs = userOffset - clipStartMs.coerceAtLeast(0))
    }.stateIn(scope, SharingStarted.Eagerly, PlaybackLyricsState())
    private var epoch = 0L
    private var pending: Job? = null
    init { scope.launch {
        try { requests.distinctUntilChanged().collect { request ->
            val current = ++epoch
            pending?.cancel()
            val song = request.song?.takeUnless { it.video }
            val key = song?.let(SongLyricsStore::identity)
            mutable.value = if (song == null) PlaybackLyricsState() else PlaybackLyricsState(loading = true, songId = song.id, songKey = key)
            if (song != null) pending = launch {
                fun publish(result: LyricsResult) {
                    ensureActive()
                    if (epoch == current) mutable.value = PlaybackLyricsState(result.document, error = result.error,
                        issues = result.issues, songId = song.id, songKey = key, origin = result.origin,
                        sourceDocument = result.sourceDocument, timingAlignment = result.timingAlignment,
                        channel = result.channel)
                }
                val preview = try { cachedPreview?.invoke(song)?.takeIf { it.document.lines.isNotEmpty() } }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { null }
                if (preview != null) publish(preview)
                try {
                    val result = load(song)
                    if (preview == null || result.document.lines.isNotEmpty()) publish(result)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    if (preview == null) publish(LyricsResult(error = "歌词暂时无法读取"))
                }
            }
        } } finally { pending?.cancel() }
    } }
}
