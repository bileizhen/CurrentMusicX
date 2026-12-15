package io.github.currencortex.music.data.bilibili

import io.github.currencortex.music.core.alt.loadBiliSubtitle
import io.github.currencortex.music.data.roaming.roamingTracks
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.library.PlaylistCategory
import io.github.currencortex.music.feature.lyrics.data.*
import io.github.currencortex.music.feature.roaming.*
import io.github.currencortex.music.feature.player.playerCountText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class BiliIntegrationTest {
    private fun track(id: Long) = Song(id, "歌$id", "UP$id", musicSource = MusicSource.BILIBILI)

    @Test fun actionCountBoundaries() {
        assertNull(playerCountText(null, null))
        assertNull(playerCountText(0, null))
        assertNull(playerCountText(null, "0"))
        assertEquals("1", playerCountText(1, null))
        assertEquals("9", playerCountText(9, null))
        assertEquals("10", playerCountText(10, null))
        assertEquals("99", playerCountText(99, null))
        assertEquals("100", playerCountText(100, null))
        assertEquals("1w+", playerCountText(10500, null))
        assertEquals("1.2万", playerCountText(null, "1.2万"))
    }

    @Test fun stopOnFirstSubtitle() = runBlocking {
        val attempts = mutableListOf<Boolean>()
        assertEquals("ok", loadBiliSubtitle { attempts.add(it); "ok" })
        assertEquals(listOf(true), attempts)
    }

    @Test fun secondEndpointCanRecover() = runBlocking {
        val attempts = mutableListOf<Boolean>()
        assertEquals("ok", loadBiliSubtitle { attempts.add(it); if (it) error("timeout") else "ok" })
        assertEquals(listOf(true, false), attempts)
    }

    @Test fun twoFailuresNeverMatchAnotherSong() = runBlocking {
        val forbidden = LyricsProvider { throw AssertionError("unrelated lyrics") }
        val repository = LyricsRepository(forbidden, forbidden, LyricsCache(File("unused")),
            autoMatch = { throw AssertionError("auto match") })
        val attempts = mutableListOf<Boolean>()
        repository.directBili = {
            loadBiliSubtitle { attempts.add(it); if (it) " " else error("network") }
            null
        }
        val result = repository.load(track(1))
        assertEquals(listOf(true, false), attempts)
        assertTrue(result.document.lines.isEmpty())
        assertEquals("暂无字幕", result.error)
    }

    @Test(expected = CancellationException::class)
    fun cancelStopsImmediately() {
        runBlocking { loadBiliSubtitle { throw CancellationException() } }
    }

    @Test fun distinguishFoldersAndSeasons() {
        val own = BiliFolder(7, "原创", 5, false).playlist(true)
        val saved = BiliFolder(7, "精选", 6, false, season = true).playlist(false)
        assertNotEquals(own.id, saved.id)
        assertEquals("bili/folder/7", own.remoteId)
        assertEquals("bili/season/7", saved.remoteId)
        assertTrue(PlaylistCategory.CREATED.includes(own, 0))
        assertFalse(PlaylistCategory.COLLECTED.includes(own, 0))
        assertTrue(PlaylistCategory.COLLECTED.includes(saved, 0))
    }

    @Test fun roamingUsesItsOwnModesAndSkipsPlayedTracks() {
        assertTrue(isRoamingEntryRoute("bili/roaming"))
        val feed = BiliHome(listOf(track(1)), listOf(track(2), track(1)), listOf(track(3), track(2)))
        assertEquals(1L, feed.roamingTracks("DEFAULT", emptyList()).first().id)
        assertEquals(2L, feed.roamingTracks("CHART", emptyList()).first().id)
        assertEquals(3L, feed.roamingTracks("EXPLORE", emptyList()).first().id)
        assertEquals(listOf(3L, 2L), feed.roamingTracks("DEFAULT", listOf(1L)).map { it.id })
        assertTrue(feed.roamingTracks("CHART", listOf(1L, 2L, 3L)).isEmpty())
    }
}
