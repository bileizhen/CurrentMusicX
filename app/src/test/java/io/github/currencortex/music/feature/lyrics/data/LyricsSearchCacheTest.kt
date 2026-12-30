package io.github.currencortex.music.feature.lyrics.data

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class LyricsSearchCacheTest {
    private val source = LyricsMatchSource.QQ_MUSIC
    private val hits = listOf(LyricsCandidate(source, "id", "歌名"))

    @Test fun tabsAndConcurrentLookupsShareOneRequest() = runTest {
        var requests = 0
        val cache = LyricsSearchCache()
        suspend fun lookup() = cache.search(source, "song", { 1 }) {
            requests++
            delay(500)
            hits
        }
        val results = List(6) { async { lookup() } }.awaitAll()
        assertTrue(results.all { it == hits })
        assertEquals(hits, lookup())
        assertEquals(1, requests)
    }

    @Test fun pickerReusesAutomaticTitleAndArtistButKeepsOtherArtistsSeparate() = runTest {
        val cache = LyricsSearchCache()
        assertEquals(hits, cache.search(source, "歌名 - 歌手 - 专辑", { 0 }) { hits })
        assertEquals(hits, cache.search(source, "歌名 - 歌手", { 0 }) { error("duplicate query") })
        assertTrue(cache.search(source, "歌名 - 另一歌手", { 0 }) { emptyList() }.isEmpty())
    }

    @Test fun cancelledOwnerDoesNotCancelOtherWaiters() = runTest {
        val cache = LyricsSearchCache()
        val owner = launch(start = CoroutineStart.UNDISPATCHED) {
            cache.search(source, "song", { 1 }) { awaitCancellation() }
        }
        val other = async(start = CoroutineStart.UNDISPATCHED) {
            cache.search(source, "song", { 1 }) { hits }
        }
        owner.cancelAndJoin()
        assertEquals(hits, other.await())
    }

    @Test fun emptyFailureAndSessionChangesAllowFreshRequests() = runTest {
        var now = 0L
        var session = 1
        val cache = LyricsSearchCache { now }
        suspend fun lookup(fetch: suspend () -> List<LyricsCandidate>) =
            cache.search(source, "song", { session }, fetch)
        assertTrue(lookup { emptyList() }.isEmpty())
        assertTrue(runCatching { lookup { error("temporary") } }.isFailure)
        assertTrue(runCatching { lookup { session++; hits } }.exceptionOrNull() is LyricsMatchException)
        assertEquals(hits, lookup { hits })
        session++
        assertTrue(lookup { emptyList() }.isEmpty())
        assertEquals(hits, lookup { hits })
        now += 46_000_000_000L
        assertTrue(lookup { emptyList() }.isEmpty())
        assertEquals(hits, lookup { hits })
        assertTrue(cache.search(LyricsMatchSource.AMLL, "song", { session }) { emptyList() }.isEmpty())
        assertTrue(cache.search(source, "another", { session }) { emptyList() }.isEmpty())
    }
}
