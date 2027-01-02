package io.github.currencortex.music.feature.style

import io.github.currencortex.music.core.network.*
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.style.*
import io.github.currencortex.music.feature.library.LibraryDetailState
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope

data class StyleCatalogState(val loading: Boolean = true, val styles: List<MusicStyle> = emptyList(), val error: String? = null,
    val covers: Map<Long, String> = emptyMap())

data class StylePlaylist(
    val children: List<MusicStyle> = emptyList(),
    val english: String = "",
    val sort: Int = 0,
    val cursor: Int = 0,
    val total: Int = 0,
    val detailError: String? = null,
)

internal fun MusicStyle.validChildren() = childrenTags.orEmpty()
    .filter { it.tagId > 0 && it.tagId != tagId && it.tagName.isNotBlank() }
    .distinctBy { it.tagId }

internal fun LibraryDetailState.withStyleSongs(page: StyleSongsPage, append: Boolean): LibraryDetailState {
    val tracks = ((if (append) songs else emptyList()) + page.songs).distinctBy(Song::id)
    val current = style ?: StylePlaylist()
    return copy(
        songs = tracks,
        cover = tracks.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty(),
        style = current.copy(cursor = page.nextCursor, total = page.total),
        more = page.more && tracks.isNotEmpty() &&
            (!append || (tracks.size > songs.size && page.nextCursor > current.cursor)),
    )
}

internal suspend fun MusicStyleRepository.fetchStylePlaylist(
    id: Long, previous: LibraryDetailState, more: Boolean, fresh: Boolean,
    publishMetadata: (LibraryDetailState) -> Unit,
): LibraryDetailState {
    if (id <= 0) throw ApiException(ErrorKind.NotFound)
    val style = previous.style ?: StylePlaylist()
    if (more) return previous.withStyleSongs(songs(id, style.sort, style.cursor, fresh = fresh), true)
    return loadStyleFirstPage(
        tracks = { songs(id, style.sort, fresh = fresh) },
        metadata = { fetchStyleMetadata(id, previous, fresh) },
        publishMetadata = publishMetadata,
    )
}

// A failed track request must not cancel the title and subcategory requests.
internal suspend fun loadStyleFirstPage(
    tracks: suspend () -> StyleSongsPage,
    metadata: suspend () -> LibraryDetailState,
    publishMetadata: (LibraryDetailState) -> Unit,
): LibraryDetailState = supervisorScope {
    val page = async { tracks() }
    val header = metadata()
    publishMetadata(header)
    header.withStyleSongs(page.await(), false)
}

private suspend fun MusicStyleRepository.fetchStyleMetadata(
    id: Long, previous: LibraryDetailState, fresh: Boolean,
): LibraryDetailState = kotlinx.coroutines.coroutineScope {
    val style = previous.style ?: StylePlaylist()
    val catalog = async { appResult { list(fresh).firstNotNullOfOrNull { it.find(id) } } }
    val detail = appResult { detail(id, fresh) }
    val entry = (catalog.await() as? AppResult.Success)?.value
    val info = (detail as? AppResult.Success)?.value
    previous.copy(
        title = info?.name?.takeIf(String::isNotBlank) ?: entry?.tagName ?: previous.title,
        description = info?.desc ?: previous.description,
        style = style.copy(
            english = info?.enName?.takeIf(String::isNotBlank) ?: entry?.enName ?: style.english,
            children = entry?.validChildren() ?: style.children,
            detailError = (detail as? AppResult.Failure)?.kind?.message,
        ),
    )
}
