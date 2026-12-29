package io.github.currencortex.music.data.song

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecentPlaybackStoreTest {
    private class MemoryPersistence : RecentPlaybackPersistence {
        val entries = linkedMapOf<String, String>()
        var readCount = 0
        var writeCount = 0

        override fun read(key: String): String? {
            readCount++
            return entries[key]
        }

        override fun write(key: String, value: String) {
            writeCount++
            entries[key] = value
        }

        override fun remove(key: String) {
            writeCount++
            entries.remove(key)
        }
    }

    private fun song(id: Long, source: MusicSource = MusicSource.QQ_MUSIC, video: Boolean = false) =
        Song(id = id, name = "Song $id", artists = "Artist", musicSource = source, video = video)

    @Test
    fun partitionsByAccountDeduplicatesAndIgnoresWrongSourceOrVideo() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val persistence = MemoryPersistence()
        val store = RecentPlaybackStore(persistence, MusicSource.QQ_MUSIC, TestScope(dispatcher), dispatcher)

        store.add(song(1), "u1")
        store.add(song(2), "u1")
        store.add(song(1), "u1")
        store.add(song(99, source = MusicSource.KUGOU), "u1")
        store.add(song(98, video = true), "u1")
        store.add(song(3), "u2")
        store.add(song(4), "")
        advanceUntilIdle()

        assertEquals(listOf(1L, 2L), store.loadSongs("u1").map(Song::id))
        assertEquals(listOf(3L), store.loadSongs("u2").map(Song::id))
        assertEquals(listOf(4L), store.loadSongs("").map(Song::id))
        assertTrue(persistence.entries.containsKey("songs:u1"))
        assertTrue(persistence.entries.containsKey("songs:u2"))
        assertTrue(persistence.entries.containsKey("songs:guest"))
    }

    @Test
    fun enforces200EntryCapKeepingMostRecent() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val persistence = MemoryPersistence()
        val store = RecentPlaybackStore(persistence, MusicSource.KUGOU, TestScope(dispatcher), dispatcher)

        for (id in 1L..250L) {
            store.add(song(id, source = MusicSource.KUGOU), "42")
        }
        advanceUntilIdle()

        val loaded = store.loadSongs("42")
        assertEquals(RecentPlaybackStore.MAX_ENTRIES, loaded.size)
        assertEquals(250L, loaded.first().id)
        assertEquals(51L, loaded.last().id)

        val reloaded = RecentPlaybackStore(persistence, MusicSource.KUGOU, TestScope(dispatcher), dispatcher)
        assertEquals(loaded.map(Song::id), reloaded.loadSongs("42").map(Song::id))
    }

    @Test
    fun preservesLegacyQishuiPreferenceNameAndJsonFormat() = runTest {
        assertEquals("qishui-recent", RecentPlaybackStore.preferenceName(MusicSource.QISHUI))
        assertEquals("qishui-recent.test", RecentPlaybackStore.preferenceName(MusicSource.QISHUI, ".test"))
        assertEquals("qqmusic-recent", RecentPlaybackStore.preferenceName(MusicSource.QQ_MUSIC))
        assertEquals("kugou-recent", RecentPlaybackStore.preferenceName(MusicSource.KUGOU))

        val dispatcher = StandardTestDispatcher(testScheduler)
        val persistence = MemoryPersistence()
        val legacyGuest = listOf(song(10, MusicSource.QISHUI), song(11, MusicSource.QISHUI))
        val legacyUser = listOf(song(20, MusicSource.QISHUI))
        persistence.entries["songs:guest"] = Json.encodeToString(legacyGuest)
        persistence.entries["songs:777"] = Json.encodeToString(legacyUser)

        val store = RecentPlaybackStore(persistence, MusicSource.QISHUI, TestScope(dispatcher), dispatcher)
        assertEquals(listOf(10L, 11L), store.loadSongs("").map(Song::id))
        assertEquals(listOf(20L), store.loadSongs("777").map(Song::id))
    }

    @Test
    fun addDoesNotPerformSynchronousDiskIoOnCallerThread() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val persistence = MemoryPersistence()
        persistence.entries["songs:u1"] = Json.encodeToString(listOf(song(1)))
        val store = RecentPlaybackStore(persistence, MusicSource.QQ_MUSIC, TestScope(dispatcher), dispatcher)

        store.add(song(2), "u1")
        // Nothing touched persistence synchronously during add().
        assertEquals(0, persistence.readCount)
        assertEquals(0, persistence.writeCount)
        assertEquals(listOf(2L), store.cachedSongs("u1").map(Song::id))

        // Background IO hydrates existing history underneath the new entry and writes asynchronously.
        advanceUntilIdle()
        assertEquals(1, persistence.readCount)
        assertEquals(1, persistence.writeCount)
        assertEquals(listOf(2L, 1L), store.cachedSongs("u1").map(Song::id))
    }

    @Test
    fun mergeGuestIntoMigratesOnceAndDoesNotLeakToAnotherAccount() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val persistence = MemoryPersistence()
        val store = RecentPlaybackStore(persistence, MusicSource.QQ_MUSIC, TestScope(dispatcher), dispatcher)

        store.add(song(1), "u1")
        store.add(song(2), "u1")
        store.add(song(2), "")
        store.add(song(3), "")
        advanceUntilIdle()

        val revisionBefore = store.revision.value
        store.mergeGuestInto("u1")
        assertTrue(store.revision.value > revisionBefore)
        assertEquals(listOf(3L, 2L, 1L), store.loadSongs("u1").map(Song::id))
        assertEquals(emptyList<Long>(), store.loadSongs("").map(Song::id))
        assertNull(persistence.entries["songs:guest"])

        // Idempotent second call and switching to u2 does not leak u1's migrated guest tracks.
        val revisionAfterFirstMerge = store.revision.value
        store.mergeGuestInto("u1")
        store.mergeGuestInto("u2")
        assertEquals(revisionAfterFirstMerge, store.revision.value)
        assertEquals(emptyList<Long>(), store.loadSongs("u2").map(Song::id))
    }

    @Test
    fun separatesBilibiliMultiPartTracksByCid() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val persistence = MemoryPersistence()
        val store = RecentPlaybackStore(persistence, MusicSource.BILIBILI, TestScope(dispatcher), dispatcher)

        val p1 = Song(
            id = 42L,
            name = "Bili P1",
            musicSource = MusicSource.BILIBILI,
            externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD", bilibiliCid = "101"),
        )
        val p2 = p1.copy(
            name = "Bili P2",
            externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD", bilibiliCid = "102"),
        )

        store.add(p1, "u1")
        store.add(p2, "u1")
        advanceUntilIdle()
        assertEquals(listOf("102", "101"), store.loadSongs("u1").map { it.externalIds.bilibiliCid })

        // Re-playing P1 moves only P1 to front and preserves P2.
        store.add(p1, "u1")
        advanceUntilIdle()
        assertEquals(listOf("101", "102"), store.loadSongs("u1").map { it.externalIds.bilibiliCid })

        // Reloading from persistence keeps both parts separate.
        val reloaded = RecentPlaybackStore(persistence, MusicSource.BILIBILI, TestScope(dispatcher), dispatcher)
        assertEquals(listOf("101", "102"), reloaded.loadSongs("u1").map { it.externalIds.bilibiliCid })
    }
}
