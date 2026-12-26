// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.ui.component

import androidx.compose.ui.graphics.Color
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
            navidrome = NavidromeTrackRef(id = "nav-1", identity = "nav-account-hash"),
        )
        val emby = Song(
            id = 20L,
            name = "E1",
            musicSource = MusicSource.EMBY,
            emby = EmbyTrackRef(id = "emby-1", identity = "emby-account-hash"),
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
    fun embyTracksOnSameServerProduceDistinctKeysAndDeduplicateOnlyDuplicates() {
        val serverIdentity = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        val emby1 = Song(
            id = -101L,
            name = "Emby 1",
            musicSource = MusicSource.EMBY,
            emby = EmbyTrackRef(id = "item-1", identity = serverIdentity),
        )
        val emby2 = Song(
            id = -102L,
            name = "Emby 2",
            musicSource = MusicSource.EMBY,
            emby = EmbyTrackRef(id = "item-2", identity = serverIdentity),
        )
        val emby3 = Song(
            id = -103L,
            name = "Emby 3",
            musicSource = MusicSource.EMBY,
            emby = EmbyTrackRef(id = "item-3", identity = serverIdentity),
        )
        val emby1Dup = emby1.copy(name = "Emby 1 (duplicate)")
        val otherServerSameItem = Song(
            id = -201L,
            name = "Other Server Item 1",
            musicSource = MusicSource.EMBY,
            emby = EmbyTrackRef(id = "item-1", identity = "ffffffffffffffffffffffffffffffff"),
        )

        assertNotEquals(songTrackDedupeKey(emby1), songTrackDedupeKey(emby2))
        assertNotEquals(songTrackDedupeKey(emby2), songTrackDedupeKey(emby3))
        assertNotEquals(songTrackDedupeKey(emby1), songTrackDedupeKey(otherServerSameItem))
        assertEquals(songTrackDedupeKey(emby1), songTrackDedupeKey(emby1Dup))

        val list = listOf(emby1, emby2, emby3, emby1Dup, otherServerSameItem)
        val keys = buildSongSelectionKeys(list)
        assertEquals(5, keys.toSet().size)
        assertTrue(keys[0].endsWith("#0"))
        assertTrue(keys[1].endsWith("#0"))
        assertTrue(keys[2].endsWith("#0"))
        assertTrue(keys[3].endsWith("#1"))
        assertTrue(keys[4].endsWith("#0"))

        assertEquals(
            listOf(emby1, emby2, emby3, otherServerSameItem),
            distinctSelectedTracks(list),
        )

        // Blank emby.id falls back to song.id so distinct songs never collapse.
        val blankId1 = Song(
            id = -301L,
            name = "Fallback 1",
            musicSource = MusicSource.EMBY,
            emby = EmbyTrackRef(id = "", identity = serverIdentity),
        )
        val blankId2 = Song(
            id = -302L,
            name = "Fallback 2",
            musicSource = MusicSource.EMBY,
            emby = EmbyTrackRef(id = "", identity = serverIdentity),
        )
        val nullRef1 = Song(id = -401L, name = "NullRef 1", musicSource = MusicSource.EMBY)
        val nullRef2 = Song(id = -402L, name = "NullRef 2", musicSource = MusicSource.EMBY)
        assertNotEquals(songTrackDedupeKey(blankId1), songTrackDedupeKey(blankId2))
        assertNotEquals(songTrackDedupeKey(nullRef1), songTrackDedupeKey(nullRef2))

        // Delimiter safety: ("a:b", "c") must not collide with ("a", "b:c").
        val split1 = Song(
            id = -501L,
            name = "Split 1",
            musicSource = MusicSource.EMBY,
            emby = EmbyTrackRef(id = "c", identity = "a:b"),
        )
        val split2 = Song(
            id = -501L,
            name = "Split 2",
            musicSource = MusicSource.EMBY,
            emby = EmbyTrackRef(id = "b:c", identity = "a"),
        )
        assertNotEquals(songTrackDedupeKey(split1), songTrackDedupeKey(split2))
    }

    @Test
    fun navidromeTracksOnSameServerProduceDistinctKeysAndDeduplicateOnlyDuplicates() {
        val serverIdentity = "0123456789abcdef0123456789abcdef"
        val nav1 = Song(
            id = -101L,
            name = "Nav 1",
            musicSource = MusicSource.NAVIDROME,
            navidrome = NavidromeTrackRef(id = "tr-1", identity = serverIdentity),
        )
        val nav2 = Song(
            id = -102L,
            name = "Nav 2",
            musicSource = MusicSource.NAVIDROME,
            navidrome = NavidromeTrackRef(id = "tr-2", identity = serverIdentity),
        )
        val nav3 = Song(
            id = -103L,
            name = "Nav 3",
            musicSource = MusicSource.NAVIDROME,
            navidrome = NavidromeTrackRef(id = "tr-3", identity = serverIdentity),
        )
        val nav1Dup = nav1.copy(name = "Nav 1 (duplicate)")
        val otherServerSameTrack = Song(
            id = -201L,
            name = "Other Server Nav 1",
            musicSource = MusicSource.NAVIDROME,
            navidrome = NavidromeTrackRef(id = "tr-1", identity = "fedcba9876543210fedcba9876543210"),
        )

        assertNotEquals(songTrackDedupeKey(nav1), songTrackDedupeKey(nav2))
        assertNotEquals(songTrackDedupeKey(nav2), songTrackDedupeKey(nav3))
        assertNotEquals(songTrackDedupeKey(nav1), songTrackDedupeKey(otherServerSameTrack))
        assertEquals(songTrackDedupeKey(nav1), songTrackDedupeKey(nav1Dup))

        val list = listOf(nav1, nav2, nav3, nav1Dup, otherServerSameTrack)
        val keys = buildSongSelectionKeys(list)
        assertEquals(5, keys.toSet().size)
        assertTrue(keys[0].endsWith("#0"))
        assertTrue(keys[1].endsWith("#0"))
        assertTrue(keys[2].endsWith("#0"))
        assertTrue(keys[3].endsWith("#1"))
        assertTrue(keys[4].endsWith("#0"))

        assertEquals(
            listOf(nav1, nav2, nav3, otherServerSameTrack),
            distinctSelectedTracks(list),
        )

        // Blank navidrome.id falls back to song.id.
        val blankId1 = Song(
            id = -301L,
            name = "Nav Fallback 1",
            musicSource = MusicSource.NAVIDROME,
            navidrome = NavidromeTrackRef(id = "", identity = serverIdentity),
        )
        val blankId2 = Song(
            id = -302L,
            name = "Nav Fallback 2",
            musicSource = MusicSource.NAVIDROME,
            navidrome = NavidromeTrackRef(id = "", identity = serverIdentity),
        )
        assertNotEquals(songTrackDedupeKey(blankId1), songTrackDedupeKey(blankId2))

        // Delimiter safety: ("a:b", "c") must not collide with ("a", "b:c").
        val split1 = Song(
            id = -501L,
            name = "Split 1",
            musicSource = MusicSource.NAVIDROME,
            navidrome = NavidromeTrackRef(id = "c", identity = "a:b"),
        )
        val split2 = Song(
            id = -501L,
            name = "Split 2",
            musicSource = MusicSource.NAVIDROME,
            navidrome = NavidromeTrackRef(id = "b:c", identity = "a"),
        )
        assertNotEquals(songTrackDedupeKey(split1), songTrackDedupeKey(split2))
    }

    @Test
    fun allOtherPlatformsProduceDistinctKeysPerTrackAndCollapseDuplicates() {
        // NetEase catalog & cloud
        val ncm1 = Song(id = 1001L, name = "NCM 1", musicSource = MusicSource.NETEASE)
        val ncm2 = Song(id = 1002L, name = "NCM 2", musicSource = MusicSource.NETEASE)
        val ncmCloud1 = Song(id = 1001L, name = "Cloud 1", musicSource = MusicSource.NETEASE, neteaseCloud = true)
        val ncmCloud2 = Song(id = 1002L, name = "Cloud 2", musicSource = MusicSource.NETEASE, neteaseCloud = true)
        assertNotEquals(songTrackDedupeKey(ncm1), songTrackDedupeKey(ncm2))
        assertNotEquals(songTrackDedupeKey(ncmCloud1), songTrackDedupeKey(ncmCloud2))
        assertNotEquals(songTrackDedupeKey(ncm1), songTrackDedupeKey(ncmCloud1))
        assertEquals(listOf(ncm1, ncm2, ncmCloud1, ncmCloud2), distinctSelectedTracks(listOf(ncm1, ncm2, ncm1.copy(), ncmCloud1, ncmCloud2, ncmCloud1.copy())))

        // QQ Music: distinct mid, distinct songId when mid is blank, externalIds.qqMusicId alias
        val qq1 = Song(id = -1L, name = "QQ 1", musicSource = MusicSource.QQ_MUSIC, qqMusic = QqMusicTrackRef(mid = "001aaa", songId = 10L))
        val qq2 = Song(id = -2L, name = "QQ 2", musicSource = MusicSource.QQ_MUSIC, qqMusic = QqMusicTrackRef(mid = "002bbb", songId = 20L))
        val qq1ExternalOnly = Song(id = -99L, name = "QQ 1 ext", musicSource = MusicSource.QQ_MUSIC, externalIds = SongExternalIds(qqMusicId = "001aaa"))
        val qqSongId1 = Song(id = -3L, name = "QQ sid 1", musicSource = MusicSource.QQ_MUSIC, qqMusic = QqMusicTrackRef(mid = "", songId = 301L))
        val qqSongId2 = Song(id = -3L, name = "QQ sid 2", musicSource = MusicSource.QQ_MUSIC, qqMusic = QqMusicTrackRef(mid = "", songId = 302L))
        assertNotEquals(songTrackDedupeKey(qq1), songTrackDedupeKey(qq2))
        assertEquals(songTrackDedupeKey(qq1), songTrackDedupeKey(qq1ExternalOnly))
        assertNotEquals(songTrackDedupeKey(qqSongId1), songTrackDedupeKey(qqSongId2))
        assertEquals(listOf(qq1, qq2, qqSongId1, qqSongId2), distinctSelectedTracks(listOf(qq1, qq2, qq1ExternalOnly, qqSongId1, qqSongId2)))

        // KuGou: distinct hash, case-insensitive hash dedupe, distinct fileId selection keys, fallback albumAudioId / mvHash
        val kg1 = Song(id = 10L, name = "KG 1", musicSource = MusicSource.KUGOU, kugou = KugouTrackRef(hash = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", fileId = 1))
        val kg2 = Song(id = 20L, name = "KG 2", musicSource = MusicSource.KUGOU, kugou = KugouTrackRef(hash = "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB", fileId = 2))
        val kg1LowerOtherFile = Song(id = 10L, name = "KG 1 dup", musicSource = MusicSource.KUGOU, kugou = KugouTrackRef(hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", fileId = 99))
        val kgAaid1 = Song(id = 0L, name = "KG aaid 1", musicSource = MusicSource.KUGOU, kugou = KugouTrackRef(hash = "", albumAudioId = 5001L))
        val kgAaid2 = Song(id = 0L, name = "KG aaid 2", musicSource = MusicSource.KUGOU, kugou = KugouTrackRef(hash = "", albumAudioId = 5002L))
        val kgMv1 = Song(id = -1L, name = "KG mv 1", musicSource = MusicSource.KUGOU, video = true, kugou = KugouTrackRef(hash = "", mvHash = "CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC"))
        val kgMv2 = Song(id = -1L, name = "KG mv 2", musicSource = MusicSource.KUGOU, video = true, kugou = KugouTrackRef(hash = "", mvHash = "DDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDD"))
        assertNotEquals(songTrackDedupeKey(kg1), songTrackDedupeKey(kg2))
        assertEquals(songTrackDedupeKey(kg1), songTrackDedupeKey(kg1LowerOtherFile))
        assertNotEquals(songSelectionIdentity(kg1), songSelectionIdentity(kg1LowerOtherFile))
        assertNotEquals(songTrackDedupeKey(kgAaid1), songTrackDedupeKey(kgAaid2))
        assertNotEquals(songTrackDedupeKey(kgMv1), songTrackDedupeKey(kgMv2))
        assertEquals(listOf(kg1, kg2, kgAaid1, kgAaid2), distinctSelectedTracks(listOf(kg1, kg2, kg1LowerOtherFile, kgAaid1, kgAaid2)))

        // Qishui: distinct qishui.id even with colliding song.id, externalIds.qishuiId alias
        val qs1 = Song(id = 1L, name = "QS 1", musicSource = MusicSource.QISHUI, qishui = QishuiTrackRef(id = "7312345678901234567"))
        val qs2 = Song(id = 1L, name = "QS 2", musicSource = MusicSource.QISHUI, qishui = QishuiTrackRef(id = "7312345678901234568"))
        val qs1ExternalOnly = Song(id = 99L, name = "QS 1 ext", musicSource = MusicSource.QISHUI, externalIds = SongExternalIds(qishuiId = "7312345678901234567"))
        assertNotEquals(songTrackDedupeKey(qs1), songTrackDedupeKey(qs2))
        assertEquals(songTrackDedupeKey(qs1), songTrackDedupeKey(qs1ExternalOnly))
        assertEquals(listOf(qs1, qs2), distinctSelectedTracks(listOf(qs1, qs2, qs1ExternalOnly)))

        // Bilibili: distinct bvid, distinct cid on same bvid, fallback to song.id
        val bili1 = Song(id = 10L, name = "Bili 1", musicSource = MusicSource.BILIBILI, externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD"))
        val bili2 = Song(id = 20L, name = "Bili 2", musicSource = MusicSource.BILIBILI, externalIds = SongExternalIds(bilibiliBvid = "BV1yy411c7mE"))
        val bili1P1 = bili1.copy(externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD", bilibiliCid = "101"))
        val bili1P2 = bili1.copy(externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD", bilibiliCid = "102"))
        val biliFallback1 = Song(id = 301L, name = "Bili fb 1", musicSource = MusicSource.BILIBILI)
        val biliFallback2 = Song(id = 302L, name = "Bili fb 2", musicSource = MusicSource.BILIBILI)
        assertNotEquals(songTrackDedupeKey(bili1), songTrackDedupeKey(bili2))
        assertNotEquals(songTrackDedupeKey(bili1P1), songTrackDedupeKey(bili1P2))
        assertNotEquals(songTrackDedupeKey(biliFallback1), songTrackDedupeKey(biliFallback2))
        assertEquals(
            listOf(bili1, bili2, bili1P1, bili1P2),
            distinctSelectedTracks(listOf(bili1, bili2, bili1.copy(), bili1P1, bili1P2, bili1P1.copy())),
        )

        // Local: distinct localUri even with same song.id, fallback to song.id
        val local1 = Song(id = -1L, name = "Local 1", musicSource = MusicSource.LOCAL, localUri = "content://media/external/audio/media/1")
        val local2 = Song(id = -1L, name = "Local 2", musicSource = MusicSource.LOCAL, localUri = "content://media/external/audio/media/2")
        val localFallback1 = Song(id = -11L, name = "Local fb 1", musicSource = MusicSource.LOCAL)
        val localFallback2 = Song(id = -12L, name = "Local fb 2", musicSource = MusicSource.LOCAL)
        assertNotEquals(songTrackDedupeKey(local1), songTrackDedupeKey(local2))
        assertNotEquals(songTrackDedupeKey(localFallback1), songTrackDedupeKey(localFallback2))
        assertEquals(listOf(local1, local2), distinctSelectedTracks(listOf(local1, local2, local1.copy())))

        // Apple Music & Spotify externalIds
        val apple1 = Song(id = 0L, name = "Apple 1", musicSource = MusicSource.APPLE_MUSIC, externalIds = SongExternalIds(appleMusicId = "am-1"))
        val apple2 = Song(id = 0L, name = "Apple 2", musicSource = MusicSource.APPLE_MUSIC, externalIds = SongExternalIds(appleMusicId = "am-2"))
        val spotify1 = Song(id = 0L, name = "Spotify 1", musicSource = MusicSource.SPOTIFY, externalIds = SongExternalIds(spotifyId = "sp-1"))
        val spotify2 = Song(id = 0L, name = "Spotify 2", musicSource = MusicSource.SPOTIFY, externalIds = SongExternalIds(spotifyId = "sp-2"))
        assertNotEquals(songTrackDedupeKey(apple1), songTrackDedupeKey(apple2))
        assertNotEquals(songTrackDedupeKey(spotify1), songTrackDedupeKey(spotify2))
        assertEquals(listOf(apple1, apple2, spotify1, spotify2), distinctSelectedTracks(listOf(apple1, apple2, apple1.copy(), spotify1, spotify2, spotify2.copy())))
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
        val sharedServerIdentity = "navidrome-server-account-hash"
        fun navSong(id: String, name: String) = Song(
            id = id.hashCode().toLong(),
            name = name,
            musicSource = MusicSource.NAVIDROME,
            navidrome = NavidromeTrackRef(id = id, identity = sharedServerIdentity),
        )
        val a0 = navSong("tr-a", "A")
        val b0 = navSong("tr-b", "B")
        val a1 = navSong("tr-a", "A")
        val c0 = navSong("tr-c", "C")
        val a2 = navSong("tr-a", "A")
        val playlist = listOf(a0, b0, a1, c0, a2)
        val keys = buildSongSelectionKeys(playlist)

        assertTrue(keys[0].endsWith("#0"))
        assertTrue(keys[1].endsWith("#0"))
        assertTrue(keys[2].endsWith("#1"))
        assertTrue(keys[3].endsWith("#0"))
        assertTrue(keys[4].endsWith("#2"))

        val state = MultiSelectState()
        state.enter(keys[2]) // 2nd occurrence of tr-a
        state.toggle(keys[3]) // 1st occurrence of tr-c
        state.toggle(keys[4]) // 3rd occurrence of tr-a

        val targets = state.selectedOccurrenceTargets(playlist, keys) { it.navidrome?.id }
        assertEquals(
            listOf("tr-a" to 1, "tr-c" to 0, "tr-a" to 2),
            targets,
        )
        assertEquals(listOf(a1, c0), distinctSelectedTracks(state.selectedSongs(playlist, keys)))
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

    @Test
    fun multiSelectCornerRadiiGroupsConsecutiveSelectedRowsWithoutNotches() {
        // Unchecked rows always keep outer corners regardless of neighbor selection.
        assertEquals(
            MultiSelectRowCornerRadii(16.dp, 16.dp),
            multiSelectCornerRadii(checked = false, prevChecked = true, nextChecked = true),
        )
        // Single isolated selected row keeps rounded top and bottom corners.
        assertEquals(
            MultiSelectRowCornerRadii(16.dp, 16.dp),
            multiSelectCornerRadii(checked = true, prevChecked = false, nextChecked = false),
        )
        // First row of a consecutive selected run rounds top only.
        assertEquals(
            MultiSelectRowCornerRadii(16.dp, 0.dp),
            multiSelectCornerRadii(checked = true, prevChecked = false, nextChecked = true),
        )
        // Middle row of a consecutive selected run flattens both edges to merge seamlessly.
        assertEquals(
            MultiSelectRowCornerRadii(0.dp, 0.dp),
            multiSelectCornerRadii(checked = true, prevChecked = true, nextChecked = true),
        )
        // Last row of a consecutive selected run rounds bottom only.
        assertEquals(
            MultiSelectRowCornerRadii(0.dp, 16.dp),
            multiSelectCornerRadii(checked = true, prevChecked = true, nextChecked = false),
        )
        // Spaced lists can soften inner edges with a custom innerCorner.
        assertEquals(
            MultiSelectRowCornerRadii(16.dp, 4.dp),
            multiSelectCornerRadii(
                checked = true,
                prevChecked = false,
                nextChecked = true,
                outerCorner = 16.dp,
                innerCorner = 4.dp,
            ),
        )
        assertEquals(
            MultiSelectRowCornerRadii(4.dp, 4.dp),
            multiSelectCornerRadii(
                checked = true,
                prevChecked = true,
                nextChecked = true,
                outerCorner = 16.dp,
                innerCorner = 4.dp,
            ),
        )
    }

    @Test
    fun multiSelectCheckmarkForegroundEnsuresContrastOnLightPrimary() {
        val posterBackground = Color(0xFF2B2A2F)
        val posterPrimary = Color(0xFFE3E2E5) // near-white PosterTheme primary
        val darkBluePrimary = Color(0xFF1A6BFF)

        // PosterTheme near-white primary on dark surface switches checkmark to dark background ink.
        assertEquals(
            posterBackground,
            multiSelectCheckmarkForeground(
                primary = posterPrimary,
                onPrimary = Color.White,
                background = posterBackground,
            ),
        )
        // High-luminance primary on a light surface falls back to dark neutral ink.
        assertEquals(
            Color(0xFF1C1C1E),
            multiSelectCheckmarkForeground(
                primary = Color.White,
                onPrimary = Color.White,
                background = Color(0xFFF7F7F7),
            ),
        )
        // Saturated accent primary preserves standard COUI onPrimary ink.
        assertEquals(
            Color.White,
            multiSelectCheckmarkForeground(
                primary = darkBluePrimary,
                onPrimary = Color.White,
                background = Color.White,
            ),
        )
    }
}
