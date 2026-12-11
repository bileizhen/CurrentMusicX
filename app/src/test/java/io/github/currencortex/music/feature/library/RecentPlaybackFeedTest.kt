package io.github.currencortex.music.feature.library

import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecentPlaybackFeedTest {
    private fun song(id: Long) = Song(id = id, name = "Song $id", musicSource = MusicSource.QQ_MUSIC)

    @Test
    fun resetClearsRemoteRecentWhenSwitchingAccounts() {
        val feed = RecentPlaybackFeed()
        val mergedA = feed.commit("accountA", local = listOf(song(1)), fetchedRemote = listOf(song(2), song(1)))
        assertEquals(listOf(1L, 2L), mergedA.map(Song::id))
        assertEquals(listOf(2L, 1L), feed.fallbackRemote("accountA").map(Song::id))

        feed.reset()
        assertEquals(emptyList<Song>(), feed.remote)
        assertNull(feed.loadedOwner)
        assertEquals(emptyList<Song>(), feed.fallbackRemote("accountA"))
        assertEquals(emptyList<Song>(), feed.fallbackRemote("accountB"))
        assertNull(feed.mergeIfCurrent("accountB", listOf(song(3))))
    }

    @Test
    fun refusesToMixOrFallbackToPreviousOwnerRemoteHistory() {
        val feed = RecentPlaybackFeed()
        feed.commit("accountA", local = listOf(song(1)), fetchedRemote = listOf(song(2)))

        // Local update for the same owner merges cleanly.
        assertEquals(
            listOf(9L, 1L, 2L),
            feed.mergeIfCurrent("accountA", listOf(song(9), song(1)))?.map(Song::id),
        )

        // Even before an explicit reset, another owner cannot read or fall back to accountA's remote list.
        assertEquals(emptyList<Song>(), feed.fallbackRemote("accountB"))
        assertNull(feed.mergeIfCurrent("accountB", listOf(song(3))))
    }
}
