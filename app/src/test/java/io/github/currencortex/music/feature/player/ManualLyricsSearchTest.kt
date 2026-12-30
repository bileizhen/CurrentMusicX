package io.github.currencortex.music.feature.player

import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.lyrics.data.LyricsCandidate
import io.github.currencortex.music.feature.lyrics.data.LyricsMatchSource
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ManualLyricsSearchTest {
    private val song = Song(42, "01. Song", "Artist", "Album")
    private val query = manualLyricsQuery(song)
    private val netease = LyricsMatchSource.NETEASE
    private val qq = LyricsMatchSource.QQ_MUSIC

    @Test fun exactIdDoesNotWaitForAProviderOrScore() = runTest {
        assertEquals("Song - Artist", query)
        val hit = manualLyricsSearch(song, null, query, { _, _ -> error("should not wait") },
            { _, _ -> error("identity is known") }, StandardTestDispatcher(testScheduler)).first().single()
        assertEquals("42", hit.candidate.id)
        assertNull(hit.score)
    }

    @Test fun streamsFastResultsAndIsolatesSlowOrBrokenSources() = runTest {
        val times = mutableListOf<Long>()
        val batches = manualLyricsSearch(song, null, "edited", { source, _ ->
            when (source) {
                netease -> delay(200)
                qq -> delay(25)
                LyricsMatchSource.AMLL -> awaitCancellation()
                else -> error("offline")
            }
            listOf(LyricsCandidate(source, "42", "Song"))
        }, { _, hit -> if (hit.source == netease) 98 else 90 }, StandardTestDispatcher(testScheduler))
            .onEach { times.add(currentTime) }.toList()
        assertEquals(listOf(25L, 200L), times)
        assertEquals(listOf(qq), batches.first().map { it.candidate.source })
        assertEquals(listOf(netease, qq), batches.last().map { it.candidate.source })
        assertEquals(4500L, currentTime)
    }

    @Test fun stoppingSearchCancelsAllLiveSources() = runTest {
        val stopped = mutableSetOf<LyricsMatchSource>()
        val job = launch {
            manualLyricsSearch(song, null, "new", { provider, _ ->
                try { awaitCancellation() } finally { stopped.add(provider) }
            }, worker = StandardTestDispatcher(testScheduler)).collect()
        }
        runCurrent()
        job.cancelAndJoin()
        assertEquals(LyricsMatchSource.entries.toSet(), stopped)
    }

    @Test fun singleSourceDoesNotFanOutOrDuplicateTheExactTrack() = runTest {
        val calls = mutableListOf<LyricsMatchSource>()
        val hits = manualLyricsSearch(song, netease, query, { provider, _ ->
            calls.add(provider)
            listOf(LyricsCandidate(provider, "42", "Song"), LyricsCandidate(provider, "43", "Other"))
        }, { _, _ -> 90 }, StandardTestDispatcher(testScheduler)).last()
        assertEquals(listOf(netease), calls)
        assertEquals(listOf("42", "43"), hits.map { it.candidate.id })
    }

    @Test fun privateMetadataNeedsAnExplicitSearch() {
        assertTrue(song.canStartLyricsSearch())
        assertFalse(song.copy(neteaseCloud = true).canStartLyricsSearch())
        for (source in listOf(MusicSource.LOCAL, MusicSource.NAVIDROME, MusicSource.EMBY)) {
            assertFalse(song.copy(musicSource = source).canStartLyricsSearch())
        }
    }
}
