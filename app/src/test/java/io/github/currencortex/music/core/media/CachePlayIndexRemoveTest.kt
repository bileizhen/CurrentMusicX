package io.github.currencortex.music.core.media

import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.data.song.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CachePlayIndexRemoveTest {
    private val song1 = Song(101L, "Alpha")
    private val song2 = Song(102L, "Beta")
    private val song3 = Song(103L, "Gamma")

    private fun inMemoryIndex(backing: Array<ByteArray?> = arrayOf(null)): CachePlayIndex =
        CachePlayIndex(
            readBytes = { backing[0] },
            writeBytes = { backing[0] = it },
            deleteFile = { backing[0] = null },
        )

    @Test
    fun removeAllDeletesMatchingPrefixesPersistsRemainingAndClearsWhenEmpty() {
        val storage = arrayOf<ByteArray?>(null)
        val index = inMemoryIndex(storage)
        val p1 = AudioCache.songKeyPrefix(song1, "https://example.com", 7L, "netease")
        val p2 = AudioCache.songKeyPrefix(song2, "https://example.com", 7L, "netease")
        val p3 = AudioCache.songKeyPrefix(song3, "https://example.com", 7L, "netease")

        index.record(p1, song1, 1000L)
        index.record(p2, song2, 2000L)
        index.record(p3, song3, 3000L)

        // Blank prefixes must never match anything.
        assertEquals(0, index.removeAll(setOf("", "nonexistent:")))
        assertEquals(3, index.snapshot().size)

        // Remove two prefixes, leaving p2 persisted.
        assertEquals(2, index.removeAll(setOf(p1, p3)))
        val reloaded = inMemoryIndex(storage)
        assertEquals(setOf(p2), reloaded.snapshot().keys)

        // Removing the last prefix deletes the index file cleanly.
        assertEquals(1, reloaded.removeAll(setOf(p2)))
        assertTrue(reloaded.snapshot().isEmpty())
        assertNull(storage[0])
    }

    @Test
    fun audioCachePrefixHelperMatchesMultipleQualitiesOfSameTrackOnly() {
        val session = RequestSession("https://music.163.com/", null, 1L)
        val request = AudioRequest(song1.id, AudioQuality.AUTO, 42L, session, "netease", song1)
        val prefix = AudioCache.songKeyPrefix(request)
        assertEquals(AudioCache.songKeyPrefix(song1, session.server, 42L, "netease"), prefix)

        val autoKey = AudioCache.key(session.server, 42L, song1.id, AudioQuality.AUTO, "netease", supportsDolby = true)
        val flacKey = AudioCache.key(session.server, 42L, song1.id, AudioQuality.LOSSLESS, "netease")
        val otherSongKey = AudioCache.key(session.server, 42L, song2.id, AudioQuality.AUTO, "netease")

        assertTrue(AudioCache.matchesAnyPrefix(autoKey, setOf(prefix)))
        assertTrue(AudioCache.matchesAnyPrefix(flacKey, setOf(prefix)))
        assertFalse(AudioCache.matchesAnyPrefix(otherSongKey, setOf(prefix)))
        assertFalse(AudioCache.matchesAnyPrefix(autoKey, setOf("", "   ")))
    }
}
