package io.github.currencortex.music.feature.style

import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.style.MusicStyle
import io.github.currencortex.music.data.style.StyleSongsPage
import io.github.currencortex.music.feature.library.LibraryDetailState
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class StylePlaylistTest {
    private val first = Song(1, "一")
    private val second = Song(2, "二", cover = "cover")
    private val initial = LibraryDetailState(style = StylePlaylist(sort = 1))

    @Test fun filtersInvalidDuplicateAndSelfLinks() {
        val child = MusicStyle(2, "子分类")
        val root = MusicStyle(1, "分类", childrenTags = listOf(
            MusicStyle(0, "无效"), MusicStyle(1, "自身"), MusicStyle(3, " "), child, child,
        ))
        assertEquals(listOf(child), root.validChildren())
    }

    @Test fun appendPreservesSortAndUsesServerCursor() {
        val page = initial.withStyleSongs(StyleSongsPage(listOf(first), 30, true, 90), false)
        val next = page.withStyleSongs(StyleSongsPage(listOf(first, second), 60, true, 90), true)
        assertEquals(listOf(first, second), next.songs)
        assertEquals("cover", next.cover)
        assertEquals(StylePlaylist(sort = 1, cursor = 60, total = 90), next.style)
        assertTrue(next.more)
    }

    @Test fun stopsOnRepeatedPageOrStalledCursor() {
        val page = initial.withStyleSongs(StyleSongsPage(listOf(first), 30, true, 90), false)
        assertFalse(page.withStyleSongs(StyleSongsPage(listOf(first), 60, true, 90), true).more)
        assertFalse(page.withStyleSongs(StyleSongsPage(listOf(second), 30, true, 90), true).more)
    }

    @Test fun refreshReplacesTracksAndClearsEmptyCover() {
        val page = initial.withStyleSongs(StyleSongsPage(listOf(second), 30, true, 90), false)
        val empty = page.withStyleSongs(StyleSongsPage(emptyList(), 0, false, 0), false)
        assertTrue(empty.songs.isEmpty())
        assertFalse(empty.more)
        assertEquals("", empty.cover)
    }

    @Test fun failedTracksStillPublishMetadataAndAllowRetry() = runBlocking {
        val header = initial.copy(title = "电子", description = "简介",
            style = StylePlaylist(children = listOf(MusicStyle(2, "Phonk"))))
        var visible = initial
        val failure = java.io.IOException("offline")
        val result = runCatching {
            loadStyleFirstPage({ throw failure }, { yield(); header }) { visible = it }
        }
        assertEquals(failure.javaClass, result.exceptionOrNull()?.javaClass)
        assertEquals(failure.message, result.exceptionOrNull()?.message)
        assertEquals(header, visible)
        val retry = loadStyleFirstPage({ StyleSongsPage(listOf(first), 1, false, 1) }, { visible }) {}
        assertEquals(listOf(first), retry.songs)
        assertEquals(header.title, retry.title)
    }
}
