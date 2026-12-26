package io.github.currencortex.music.core.media

import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Songs queued from outside the cached playlist may have no complete cache, so they must be allowed online. */
class CachedQueueAddTest {
    private val first = Song(1, "A")
    private val second = Song(2, "B")
    private val online = Song(3, "C")

    private fun cachedQueue() = PlaybackQueue().apply {
        replace(listOf(first, second), 0, completeCacheOnly = true)
    }

    @Test fun playingANewSongNextLiftsTheCacheOnlyRestriction() {
        val queue = cachedQueue()
        assertTrue(queue.add(online, next = true))
        assertEquals(listOf(first, online, second), queue.state.value.songs)
        assertEquals(first, queue.state.value.current)
        assertFalse(queue.state.value.completeCacheOnly)
    }

    @Test fun appendingANewSongLiftsTheCacheOnlyRestriction() {
        val queue = cachedQueue()
        assertTrue(queue.add(online))
        assertEquals(listOf(first, second, online), queue.state.value.songs)
        assertFalse(queue.state.value.completeCacheOnly)
    }

    @Test fun sameIdFromAnotherSourceCountsAsANewSong() {
        val queue = cachedQueue()
        queue.add(second.copy(musicSource = MusicSource.QQ_MUSIC), next = true)
        assertFalse(queue.state.value.completeCacheOnly)
    }

    @Test fun requeueingACachedSongKeepsTheRestriction() {
        val queue = cachedQueue()
        queue.add(first)
        assertTrue(queue.state.value.completeCacheOnly)
        queue.replace(listOf(first, second, online), 0, completeCacheOnly = true)
        assertTrue(queue.add(online, next = true))
        assertEquals(listOf(first, online, second), queue.state.value.songs)
        assertTrue(queue.state.value.completeCacheOnly)
    }

    @Test fun ordinaryQueueStaysOrdinary() {
        val queue = PlaybackQueue()
        queue.replace(listOf(first), 0)
        queue.add(online, next = true)
        assertFalse(queue.state.value.completeCacheOnly)
    }
}
