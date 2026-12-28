package io.github.currencortex.music.core.media

import io.github.currencortex.music.data.song.Song
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShufflePlayNextTest {
    private val songs = (1L..20L).map { Song(it, "Song $it") }
    private val a = Song(101, "A")
    private val b = Song(102, "B")

    private fun shuffled(index: Int = 5) = PlaybackQueue().apply {
        replace(songs, index)
        setMode(PlaybackMode.SHUFFLE)
    }

    private fun PlaybackQueue.advance(seed: Int): Long {
        next(automatic = true, random = Random(seed))
        return state.value.current!!.id
    }

    @Test
    fun requestedSongPlaysNextInShuffle() = repeat(20) { seed ->
        val queue = shuffled()
        assertTrue(queue.add(a, next = true))
        assertEquals(a, queue.previewNext(Random(seed)))
        assertEquals(a.id, queue.advance(seed))
    }

    @Test
    fun existingSongIsMovedAndPlaysNextInShuffle() = repeat(20) { seed ->
        val queue = shuffled()
        assertTrue(queue.add(songs[1], next = true))
        assertEquals(songs.size, queue.state.value.songs.size)
        assertEquals(songs[1].id, queue.advance(seed))
    }

    @Test
    fun songAlreadyBelowTheCurrentOneIsStillPlayedNext() = repeat(20) { seed ->
        val queue = shuffled()
        assertTrue(queue.add(songs[6], next = true))
        assertEquals(songs, queue.state.value.songs)
        assertEquals(songs[6].id, queue.advance(seed))
    }

    @Test
    fun batchPlaysInSelectionOrder() = repeat(20) { seed ->
        val queue = shuffled()
        assertTrue(queue.addAll(listOf(a, songs[2], b), next = true))
        assertEquals(listOf(a.id, songs[2].id, b.id), List(3) { queue.advance(seed + it) })
    }

    @Test
    fun laterRequestsKeepEarlierOnes() = repeat(20) { seed ->
        val queue = shuffled()
        queue.add(a, next = true)
        queue.add(b, next = true)
        queue.add(Song(103, "Appended"))
        assertEquals(listOf(b.id, a.id), List(2) { queue.advance(seed + it) })
    }

    @Test
    fun playedSongsCanStillBeRetraced() {
        val queue = shuffled()
        queue.advance(1)
        val current = queue.state.value.current!!
        queue.add(a, next = true)
        assertEquals(current, queue.state.value.current)
        assertEquals(a.id, queue.advance(2))
        queue.previous()
        assertEquals(current, queue.state.value.current)
        queue.previous()
        assertEquals(songs[5], queue.state.value.current)
    }

    /** Three songs played as C, B, A, so the current one is A and B is right below it. */
    private fun playedBackwards(): PlaybackQueue {
        val three = songs.take(3)
        return PlaybackQueue().apply {
            restore(QueueSnapshot(songs = three, index = 0, mode = PlaybackMode.SHUFFLE,
                shuffleHistory = listOf(2, 1, 0), shuffleHistoryIndex = 2))
        }
    }

    @Test
    fun requestingAPlayedSongKeepsItInThePastOrder() {
        val queue = playedBackwards()
        assertTrue(queue.add(songs[1], next = true))
        assertEquals(songs.take(3), queue.state.value.songs)
        queue.previous()
        assertEquals(songs[1], queue.state.value.current)
        queue.previous()
        assertEquals(songs[2], queue.state.value.current)
        assertEquals(listOf(2L, 1L, 2L), List(3) { queue.advance(it) })
    }

    @Test
    fun requestingAPlayedSongThatMovesKeepsItInThePastOrder() {
        val queue = playedBackwards()
        assertTrue(queue.addAll(listOf(a, songs[2]), next = true))
        assertEquals(listOf(1L, a.id, 3L, 2L), queue.state.value.songs.map { it.id })
        assertTrue(queue.previousSkipping({ false }))
        assertEquals(songs[1], queue.state.value.current)
        assertTrue(queue.previousSkipping({ false }))
        assertEquals(songs[2], queue.state.value.current)
        assertEquals(listOf(2L, 1L, a.id, 3L), List(4) { queue.advance(it) })
    }

    @Test
    fun movingAnEarlierSongKeepsTheRecordedOrderValid() = repeat(50) { seed ->
        val queue = shuffled()
        val random = Random(seed)
        repeat(8) { queue.next(random = random) }
        val current = queue.state.value.current
        queue.addAll(List(3) { songs[random.nextInt(songs.size)] } + a, next = true)
        val state = queue.state.value
        assertEquals(current, state.current)
        assertTrue(state.shuffleHistory.all { it in state.songs.indices })
        assertEquals(state.index, state.shuffleHistory[state.shuffleHistoryIndex])
    }

    @Test
    fun repeatingTheSameRequestChangesNothing() {
        val queue = shuffled()
        assertTrue(queue.add(a, next = true))
        val before = queue.state.value
        queue.add(a, next = true)
        assertEquals(before, queue.state.value)
        assertFalse(shuffled().add(songs[5], next = true))
    }

    @Test
    fun shuffleDrawsAgainAfterTheRequestedSong() {
        val drawn = (0 until 40).map { seed ->
            shuffled().run { add(a, next = true); advance(seed); advance(seed) }
        }.toSet()
        assertTrue(drawn.size > 5)
        assertFalse(a.id in drawn)
    }

    @Test
    fun listModeIsUnchanged() {
        val queue = PlaybackQueue().apply { replace(songs, 5) }
        queue.add(a, next = true)
        assertEquals(a.id, queue.advance(0))
        assertEquals(songs[6].id, queue.advance(0))
        assertTrue(queue.state.value.shuffleHistory.isEmpty())
    }
}
