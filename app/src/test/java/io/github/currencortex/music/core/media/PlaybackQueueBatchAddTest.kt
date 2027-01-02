package io.github.currencortex.music.core.media

import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackQueueBatchAddTest {
    private val s1 = Song(1, "One")
    private val s2 = Song(2, "Two")
    private val s3 = Song(3, "Three")
    private val s4 = Song(4, "Four")
    private val s5 = Song(5, "Five")

    @Test fun searchPreviewUsesQueuedMetadataAndMergesPlaybackPolicy() {
        val queue = PlaybackQueue()
        queue.replace(listOf(s1, s2), 0)
        val incoming = s2.copy(name = "Two (search)", directPlaybackOnly = true)
        val preview = queue.previewPlaySong(incoming)
        assertEquals(s1, queue.state.value.current)
        assertEquals(s2.copy(directPlaybackOnly = true), preview)
        queue.playSong(incoming)
        assertEquals(preview, queue.state.value.current)
        assertEquals(s3, queue.previewPlaySong(s3))
    }

    @Test
    fun addAllNextInsertsSelectedSongsInExactOrderAfterCurrent() {
        val queue = PlaybackQueue()
        queue.replace(listOf(s1, s5), 0)

        assertTrue(queue.addAll(listOf(s2, s3, s4), next = true))
        assertEquals(listOf(s1, s2, s3, s4, s5), queue.state.value.songs)
        assertEquals(0, queue.state.value.index)
        assertEquals(s1, queue.state.value.current)
    }

    @Test
    fun addAllNextOnEmptyQueuePreservesOrderAndPointsToFirst() {
        val queue = PlaybackQueue()

        assertTrue(queue.addAll(listOf(s1, s2, s3), next = true))
        assertEquals(listOf(s1, s2, s3), queue.state.value.songs)
        assertEquals(0, queue.state.value.index)
        assertEquals(s1, queue.state.value.current)
    }

    @Test
    fun addAllNextDeduplicatesIncomingMovesExistingAndKeepsCurrentInPlace() {
        val queue = PlaybackQueue()
        queue.replace(listOf(s4, s1, s2, s5), 1) // currently playing s1 at index 1

        assertTrue(queue.addAll(listOf(s4, s1, s3, s2, s3), next = true))
        // s4 was removed from before current, so current (s1) moves to index 0;
        // s4, s3, s2 follow s1 in exact selection order, and s5 remains at the tail.
        assertEquals(listOf(s1, s4, s3, s2, s5), queue.state.value.songs)
        assertEquals(0, queue.state.value.index)
        assertEquals(s1, queue.state.value.current)
    }

    @Test
    fun addAllNextReturnsFalseWhenOnlyCurrentSongSelected() {
        val queue = PlaybackQueue()
        queue.replace(listOf(s1, s2), 0)

        assertFalse(queue.addAll(listOf(s1), next = true))
        assertEquals(listOf(s1, s2), queue.state.value.songs)
        assertEquals(0, queue.state.value.index)
    }

    @Test
    fun addAllAppendPreservesOrderAndHandlesEmptyAndCachedQueues() {
        val empty = PlaybackQueue()
        assertFalse(empty.addAll(emptyList(), next = false))
        assertTrue(empty.addAll(listOf(s1, s2, s3), next = false))
        assertEquals(listOf(s1, s2, s3), empty.state.value.songs)
        assertEquals(0, empty.state.value.index)

        val cached = PlaybackQueue()
        cached.replace(listOf(s1, s2), 0, completeCacheOnly = true)
        assertTrue(cached.addAll(listOf(s1, s2), next = false))
        assertTrue(cached.state.value.completeCacheOnly)
        assertEquals(listOf(s1, s2, s1, s2), cached.state.value.songs)

        assertTrue(cached.addAll(listOf(s1, s3), next = false))
        assertFalse(cached.state.value.completeCacheOnly)
    }

    @Test
    fun addAllNextTreatsDifferentMusicSourcesWithSameIdAsDistinct() {
        val qqOne = s1.copy(musicSource = MusicSource.QQ_MUSIC)
        val queue = PlaybackQueue()
        queue.replace(listOf(s1, s2), 0)

        assertTrue(queue.addAll(listOf(qqOne, s3), next = true))
        assertEquals(listOf(s1, qqOne, s3, s2), queue.state.value.songs)
    }
}
