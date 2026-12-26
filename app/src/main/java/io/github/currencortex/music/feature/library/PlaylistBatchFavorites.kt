package io.github.currencortex.music.feature.library

import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.ui.component.distinctSelectedTracks
import io.github.currencortex.music.ui.component.songTrackDedupeKey

private val BATCH_LIKE_SOURCES = setOf(
    MusicSource.NETEASE,
    MusicSource.QQ_MUSIC,
    MusicSource.KUGOU,
    MusicSource.QISHUI,
    MusicSource.BILIBILI,
    MusicSource.NAVIDROME,
    MusicSource.EMBY,
)

private val ADD_TO_PLAYLIST_SOURCES = setOf(
    MusicSource.NETEASE,
    MusicSource.QQ_MUSIC,
    MusicSource.KUGOU,
    MusicSource.QISHUI,
    MusicSource.BILIBILI,
    MusicSource.NAVIDROME,
)

private val MULTI_SELECT_ROUTE_PREFIXES = listOf(
    "lib/",
    "qq/",
    "kugou/",
    "qishui/",
    "bili/",
    "navidrome",
    "emby",
)

internal fun favoriteSelectionKey(song: Song): String = songTrackDedupeKey(song)

fun supportsBatchLike(song: Song): Boolean =
    !song.video && song.musicSource in BATCH_LIKE_SOURCES

internal fun supportsBatchFavorite(song: Song): Boolean = supportsBatchLike(song)

fun supportsAddToPlaylist(song: Song): Boolean =
    !song.video && song.musicSource in ADD_TO_PLAYLIST_SOURCES

/**
 * Returns the common [MusicSource] when [songs] is non-empty, every track supports adding to a
 * playlist, and all tracks share the same source; otherwise `null` (e.g. mixed-source selections
 * in `lib/cached` or unsupported sources such as LOCAL / EMBY / video).
 */
fun singlePlaylistTargetSource(songs: List<Song>): MusicSource? {
    if (songs.isEmpty()) return null
    if (songs.any { !supportsAddToPlaylist(it) }) return null
    val source = songs.first().musicSource
    return source.takeIf { songs.all { it.musicSource == source } }
}

fun isLikesCollectionRoute(route: String): Boolean {
    val normalized = route.trim().trimEnd('/')
    return normalized.endsWith("/likes") && normalized.length > "/likes".length
}

fun playlistSupportsMultiSelect(route: String): Boolean {
    val normalized = route.trim()
    if (normalized.isEmpty()) return false
    val segment = normalized.split('/').getOrNull(1)
    if (segment == "mv") return false
    return MULTI_SELECT_ROUTE_PREFIXES.any { prefix ->
        if (prefix.endsWith('/')) normalized.startsWith(prefix)
        else normalized == prefix || normalized.startsWith("$prefix/")
    }
}

data class BatchFavoriteState(
    val running: Boolean = false,
    val completed: Int = 0,
    val total: Int = 0,
    val label: String = "",
    val error: String? = null,
)

/** Stop at the first failed write. Retrying repeats the same explicit desired state. */
internal suspend fun setBatchFavorites(
    songs: List<Song>,
    liked: Boolean,
    checkOwner: suspend () -> Unit,
    write: suspend (Song, Boolean) -> Unit,
    progress: (Int) -> Unit,
): AppResult<Unit> = appResult {
    val unique = distinctSelectedTracks(songs)
    require(unique.all(::supportsBatchLike))
    unique.forEachIndexed { index, song ->
        checkOwner()
        write(song, liked)
        checkOwner()
        progress(index + 1)
    }
}

/**
 * Deduplicates and filters [songs] to batch-likeable tracks, groups them by [MusicSource], and
 * dispatches each platform group sequentially while aggregating cumulative progress.
 */
internal suspend fun dispatchBatchLikeBySource(
    songs: List<Song>,
    liked: Boolean,
    dispatchGroup: suspend (source: MusicSource, group: List<Song>, reportGroupDone: (Int) -> Unit) -> Unit,
    onProgress: (completed: Int, total: Int) -> Unit,
): AppResult<Int> = appResult {
    val unique = distinctSelectedTracks(songs).filter(::supportsBatchLike)
    if (unique.isEmpty()) return@appResult 0
    val total = unique.size
    var completedBase = 0
    val groups = unique.groupBy { it.musicSource }
    for ((source, group) in groups) {
        dispatchGroup(source, group) { doneInGroup ->
            val cumulative = (completedBase + doneInGroup.coerceIn(0, group.size)).coerceAtMost(total)
            onProgress(cumulative, total)
        }
        completedBase += group.size
        onProgress(completedBase.coerceAtMost(total), total)
    }
    total
}
