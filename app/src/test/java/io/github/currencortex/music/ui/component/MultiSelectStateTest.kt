// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.ui.component

import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.data.song.EmbyTrackRef
import io.github.currencortex.music.data.song.KugouTrackRef
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.NavidromeTrackRef
import io.github.currencortex.music.data.song.QishuiTrackRef
import io.github.currencortex.music.data.song.QqMusicTrackRef
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.SongExternalIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiSelectStateTest {

    @Test
    fun songIdentityCoversAllPlatformSourcesAndPerPlaylistFileId() {
        val netease = Song(id = 100L, name = "A", musicSource = MusicSource.NETEASE)
        val neteaseCloud = netease.copy(neteaseCloud = true)
        val neteaseVideo = netease.copy(video = true)
        val qq = Song(
            id = 100L,
            name = "A",
            musicSource = MusicSource.QQ_MUSIC,
            qqMusic = QqMusicTrackRef(mid = "001abc"),
        )
        val kugouEntry1 = Song(
            id = 100L,
            name = "A",
            musicSource = MusicSource.KUGOU,
            kugou = KugouTrackRef(hash = "HASH1", fileId = 11),
        )
        val kugouEntry2 = kugouEntry1.copy(kugou = KugouTrackRef(hash = "HASH1", fileId = 22))
        val qishui1 = Song(
            id = 1L,
            name = "Q1",
            musicSource = MusicSource.QISHUI,
            qishui = QishuiTrackRef(id = "7312345678901234567"),
        )
        val qishui2 = Song(
            id = 1L,
            name = "Q2",
            musicSource = MusicSource.QISHUI,
            qishui = QishuiTrackRef(id = "7312345678901234568"),
        )
        val biliP1 = Song(
            id = 10L,
            name = "B1",
            musicSource = MusicSource.BILIBILI,
            externalIds = SongExternalIds(bilibiliBvid = "BV1xx", bilibiliCid = "101"),
        )
        val biliP2 = biliP1.copy(externalIds = SongExternalIds(bilibiliBvid = "BV1xx", bilibiliCid = "102"))
        val nav = Song(
            id = 20L,
            name = "N1",
            musicSource = MusicSource.NAVIDROME,
            navidrome = NavidromeTrackRef(id = "nav-1", identity = "srv:nav-1"),
        )
        val emby = Song(
            id = 20L,
            name = "E1",
            musicSource = MusicSource.EMBY,
            emby = EmbyTrackRef(id = "emby-1", identity = "srv:emby-1"),
        )
        val local1 = Song(id = -1L, name = "L1", musicSource = MusicSource.LOCAL, localUri = "content://a/1")
        val local2 = Song(id = -1L, name = "L2", musicSource = MusicSource.LOCAL, localUri = "content://a/2")

        assertNotEquals(songSelectionIdentity(netease), songSelectionIdentity(neteaseCloud))
        assertNotEquals(songSelectionIdentity(netease), songSelectionIdentity(neteaseVideo))
        assertNotEquals(songSelectionIdentity(netease), songSelectionIdentity(qq))
        assertNotEquals(songSelectionIdentity(qishui1), songSelectionIdentity(qishui2))
        assertNotEquals(songSelectionIdentity(biliP1), songSelectionIdentity(biliP2))
        assertNotEquals(songSelectionIdentity(nav), songSelectionIdentity(emby))
        assertNotEquals(songSelectionIdentity(local1), songSelectionIdentity(local2))

        // KuGou playlist entries with different fileId have distinct selection identities,
        // but share the same canonical track dedupe key for track-level operations.
        assertNotEquals(songSelectionIdentity(kugouEntry1), songSelectionIdentity(kugouEntry2))
        assertEquals(songTrackDedupeKey(kugouEntry1), songTrackDedupeKey(kugouEntry2))
    }

    @Test
    fun buildSongSelectionKeysSupportsDuplicateTracksIndependently() {
        val songA = Song(id = 1L, name = "A")
        val songB = Song(id = 2L, name = "B")
        val songs = listOf(songA, songB, songA, songA)

        val keys = buildSongSelectionKeys(songs)
        assertEquals(4, keys.size)
        assertEquals(4, keys.toSet().size)
        assertTrue(keys[0].endsWith("#0"))
        assertTrue(keys[1].endsWith("#0"))
        assertTrue(keys[2].endsWith("#1"))
        assertTrue(keys[3].endsWith("#2"))

        val state = MultiSelectState()
        state.enter(keys[2])
        assertEquals(listOf(IndexedValue(2, songA)), state.selectedEntries(songs, keys))
        assertEquals(listOf(songA), state.selectedSongs(songs, keys))
    }

    @Test
    fun distinctSelectedTracksPreservesOrderAndDeduplicatesAcrossFileIdsAndDuplicates() {
        val kugou1 = Song(
            id = 1L,
            name = "K1",
            musicSource = MusicSource.KUGOU,
            kugou = KugouTrackRef(hash = "SAME", fileId = 1),
        )
        val other = Song(id = 2L, name = "Other", musicSource = MusicSource.NETEASE)
        val kugou2 = kugou1.copy(kugou = KugouTrackRef(hash = "SAME", fileId = 2))
        val otherDup = other.copy()

        val result = distinctSelectedTracks(listOf(kugou1, other, kugou2, otherDup))
        assertEquals(listOf(kugou1, other), result)
    }

    @Test
    fun selectedOccurrenceTargetsMapsDuplicateNavidromeTracksAccurately() {
        fun navSong(id: String, name: String) = Song(
            id = id.hashCode().toLong(),
            name = name,
            musicSource = MusicSource.NAVIDROME,
            navidrome = NavidromeTrackRef(id = id, identity = "server:$id"),
        )
        val a0 = navSong("tr-a", "A")
        val b0 = navSong("tr-b", "B")
        val a1 = navSong("tr-a", "A")
        val c0 = navSong("tr-c", "C")
        val a2 = navSong("tr-a", "A")
        val playlist = listOf(a0, b0, a1, c0, a2)
        val keys = buildSongSelectionKeys(playlist)

        val state = MultiSelectState()
        state.enter(keys[2]) // 2nd occurrence of tr-a
        state.toggle(keys[3]) // 1st occurrence of tr-c
        state.toggle(keys[4]) // 3rd occurrence of tr-a

        val targets = state.selectedOccurrenceTargets(playlist, keys) { it.navidrome?.id }
        assertEquals(
            listOf("tr-a" to 1, "tr-c" to 0, "tr-a" to 2),
            targets,
        )
    }

    @Test
    fun multiSelectStateTransitionsAndBusyGuard() {
        val state = MultiSelectState()
        val keys = listOf("k1", "k2", "k3")

        assertFalse(state.active)
        assertEquals(0, state.selectedCount)
        assertEquals(ToggleableState.Off, state.selectAllToggleState(keys))

        state.enter("k1")
        assertTrue(state.active)
        assertTrue(state.isSelected("k1"))
        assertFalse(state.allSelected(keys))
        assertEquals(ToggleableState.Indeterminate, state.selectAllToggleState(keys))

        state.toggleSelectAll(keys)
        assertTrue(state.allSelected(keys))
        assertEquals(3, state.selectedCount)
        assertEquals(ToggleableState.On, state.selectAllToggleState(keys))

        state.toggleSelectAll(keys)
        assertEquals(0, state.selectedCount)
        assertEquals(ToggleableState.Off, state.selectAllToggleState(keys))

        state.selectAll(listOf("k1", "k2"))
        assertEquals(setOf("k1", "k2"), state.selectedKeys)

        state.retain(setOf("k2", "k3"))
        assertEquals(setOf("k2"), state.selectedKeys)

        // Busy state blocks mutating user toggles until cleared.
        state.setBusy(true, "正在处理 1 / 2 首")
        assertTrue(state.busy)
        assertEquals("正在处理 1 / 2 首", state.busyMessage)
        state.toggle("k3")
        state.clearSelection()
        state.toggleSelectAll(keys)
        assertEquals(setOf("k2"), state.selectedKeys)

        state.setBusy(false)
        assertFalse(state.busy)
        assertNull(state.busyMessage)

        state.clearSelection()
        assertEquals(0, state.selectedCount)
        assertTrue(state.active)

        state.exit()
        assertFalse(state.active)
        assertEquals(0, state.selectedCount)
        assertFalse(state.busy)
        assertNull(state.busyMessage)
    }

    @Test
    fun multiSelectChromeRegistryLifoBackDispatchAndCleanup() {
        val registry = MultiSelectChromeRegistry()
        val tokenA = Any()
        val tokenB = Any()
        val events = mutableListOf<String>()

        assertFalse(registry.hasActiveSuppression)
        assertFalse(registry.hasBackHandler)
        assertEquals(0.dp, registry.activeBottomBarHeight)
        assertFalse(registry.dispatchBack())

        registry.register(tokenA, hideMiniPlayer = true, bottomBarHeight = 88.dp) {
            events += "A"
        }
        assertTrue(registry.hasActiveSuppression)
        assertTrue(registry.hasBackHandler)
        assertEquals(88.dp, registry.activeBottomBarHeight)

        registry.register(tokenB, hideMiniPlayer = true, bottomBarHeight = 96.dp) {
            events += "B"
        }
        assertEquals(96.dp, registry.activeBottomBarHeight)

        // LIFO: B handles back before A.
        assertTrue(registry.dispatchBack())
        assertEquals(listOf("B"), events)

        // Updating tokenA in place keeps tokenB at the top.
        registry.register(tokenA, hideMiniPlayer = true, bottomBarHeight = 72.dp) {
            events += "A-updated"
        }
        assertTrue(registry.dispatchBack())
        assertEquals(listOf("B", "B"), events)

        // Unregistering B restores A's height and makes A the active back handler.
        registry.unregister(tokenB)
        assertTrue(registry.hasActiveSuppression)
        assertEquals(72.dp, registry.activeBottomBarHeight)
        assertTrue(registry.dispatchBack())
        assertEquals(listOf("B", "B", "A-updated"), events)

        // Unregistering A restores MiniPlayer completely.
        registry.unregister(tokenA)
        assertFalse(registry.hasActiveSuppression)
        assertFalse(registry.hasBackHandler)
        assertEquals(0.dp, registry.activeBottomBarHeight)
        assertFalse(registry.dispatchBack())
    }
}
