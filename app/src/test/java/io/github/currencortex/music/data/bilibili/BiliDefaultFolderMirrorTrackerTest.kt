package io.github.currencortex.music.data.bilibili

import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.SongExternalIds
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BiliDefaultFolderMirrorTrackerTest {
    private fun biliSong(bvid: String, cid: String? = null) = Song(
        id = BilibiliRepository.stableId(bvid),
        name = bvid,
        musicSource = MusicSource.BILIBILI,
        externalIds = SongExternalIds(bilibiliBvid = bvid, bilibiliCid = cid),
    )

    @Test
    fun defaultFolderIdPrefersAttrBitZeroAndFallsBackToFirst() {
        val withAttr = Json.parseToJsonElement(
            """{"list":[{"id":200,"attr":22},{"id":100,"attr":0}]}""",
        ).jsonObject
        assertEquals(100L, defaultBiliFolderIdFromList(withAttr))

        val withoutAttr = Json.parseToJsonElement(
            """{"list":[{"id":300},{"id":400}]}""",
        ).jsonObject
        assertEquals(300L, defaultBiliFolderIdFromList(withoutAttr))

        val empty = Json.parseToJsonElement("""{"list":[]}""").jsonObject
        assertNull(defaultBiliFolderIdFromList(empty))
    }

    @Test
    fun nonDefaultFolderWriteDoesNotTriggerMirrorOrClobberDeferredDefaultRemoval() {
        val tracker = BiliDefaultFolderMirrorTracker()
        val song = biliSong("BV1xx411c7mD")
        val events = mutableListOf<Pair<String, Boolean>>()
        val mirror: (Song, Boolean) -> Unit = { s, selected -> events += s.externalIds.bilibiliBvid!! to selected }

        // Default folder (100) lookup fails; user removes from 100, then adds to non-default 200.
        tracker.record(revision = 1L, bvid = "BV1xx411c7mD", song = song, folderStates = mapOf(100L to false), mirror = mirror, defaultFolderId = null)
        tracker.record(revision = 1L, bvid = "BV1xx411c7mD", song = song, folderStates = mapOf(200L to true), mirror = mirror, defaultFolderId = null)
        assertTrue(events.isEmpty())
        assertTrue(tracker.hasPendingFor(1L))

        // Lookup recovers (default=100): flushing replays the removal from 100 and ignores 200.
        tracker.flush(revision = 1L, defaultFolderId = 100L)
        assertEquals(listOf("BV1xx411c7mD" to false), events)
        assertFalse(tracker.hasPendingFor(1L))
    }

    @Test
    fun laterNonDefaultWriteAfterRecoveryStillFlushesEarlierDeferredDefaultRemoval() {
        val tracker = BiliDefaultFolderMirrorTracker()
        val song = biliSong("BV1xx411c7mD")
        val events = mutableListOf<Pair<String, Boolean>>()
        val mirror: (Song, Boolean) -> Unit = { s, selected -> events += s.externalIds.bilibiliBvid!! to selected }

        tracker.record(revision = 1L, bvid = "BV1xx411c7mD", song = song, folderStates = mapOf(100L to false), mirror = mirror, defaultFolderId = null)
        // Lookup recovers; user edits only non-default folder 200 via saveFolders.
        tracker.record(revision = 1L, bvid = "BV1xx411c7mD", song = song, folderStates = mapOf(200L to true), mirror = mirror, defaultFolderId = 100L)
        assertEquals(listOf("BV1xx411c7mD" to false), events)
        assertFalse(tracker.hasPendingFor(1L))
    }

    @Test
    fun newerDefaultFolderWriteSupersedesDeferredOppositeIntent() {
        val tracker = BiliDefaultFolderMirrorTracker()
        val song = biliSong("BV1xx411c7mD")
        val events = mutableListOf<Pair<String, Boolean>>()
        val mirror: (Song, Boolean) -> Unit = { s, selected -> events += s.externalIds.bilibiliBvid!! to selected }

        tracker.record(revision = 1L, bvid = "BV1xx411c7mD", song = song, folderStates = mapOf(100L to false), mirror = mirror, defaultFolderId = null)
        // Lookup recovers and user re-adds the same video to default folder 100.
        tracker.record(revision = 1L, bvid = "BV1xx411c7mD", song = song, folderStates = mapOf(100L to true), mirror = mirror, defaultFolderId = 100L)
        // Only the superseding true intent is emitted; old false is not replayed after it.
        assertEquals(listOf("BV1xx411c7mD" to true), events)
        assertFalse(tracker.hasPendingFor(1L))
    }

    @Test
    fun deferredMirrorPinsOriginalProjectSessionCallbackAcrossAccountSwitch() {
        val tracker = BiliDefaultFolderMirrorTracker()
        val song = biliSong("BV1xx411c7mD")
        val accountAEvents = mutableListOf<Boolean>()
        val accountBEvents = mutableListOf<Boolean>()

        var activeAccount = "A"
        fun captureMirrorFor(owner: String): (Song, Boolean) -> Unit = { _, selected ->
            if (activeAccount == owner) {
                if (owner == "A") accountAEvents += selected else accountBEvents += selected
            }
        }

        // Recorded while CurrentMusic account A was active.
        tracker.record(1L, "BV1xx411c7mD", song, mapOf(100L to false), captureMirrorFor("A"), defaultFolderId = null)

        // User switches ONLY CurrentMusic account to B (Bilibili revision stays 1).
        activeAccount = "B"
        tracker.flush(revision = 1L, defaultFolderId = 100L)

        // Account A's pinned callback rejects the stale session; account B receives nothing.
        assertTrue(accountAEvents.isEmpty())
        assertTrue(accountBEvents.isEmpty())
    }

    @Test
    fun dropStaleClearsDeferredChangesAndCacheOnBilibiliAccountSwitch() {
        val tracker = BiliDefaultFolderMirrorTracker()
        val song = biliSong("BV1xx411c7mD")
        val events = mutableListOf<Boolean>()
        val mirror: (Song, Boolean) -> Unit = { _, selected -> events += selected }

        tracker.rememberDefaultFolderId(revision = 1L, mid = 999L, folderId = 100L)
        assertEquals(100L, tracker.cachedDefaultFolderId(1L, 999L))
        tracker.record(1L, "BV1xx411c7mD", song, mapOf(100L to false), mirror, defaultFolderId = null)

        tracker.dropStale(currentRevision = 2L)
        assertNull(tracker.cachedDefaultFolderId(1L, 999L))
        assertFalse(tracker.hasPendingFor(1L))

        tracker.flush(revision = 2L, defaultFolderId = 100L)
        assertTrue(events.isEmpty())
    }
}
