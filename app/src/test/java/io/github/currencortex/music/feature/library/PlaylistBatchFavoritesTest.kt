// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.feature.library

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.core.media.supportsRoomQueue
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.data.song.EmbyTrackRef
import io.github.currencortex.music.data.song.KugouTrackRef
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.NavidromeTrackRef
import io.github.currencortex.music.data.song.QishuiTrackRef
import io.github.currencortex.music.data.song.QqMusicTrackRef
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.SongExternalIds
import io.github.currencortex.music.ui.component.MultiSelectAction
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistBatchFavoritesTest {

    private fun song(
        id: Long,
        source: MusicSource,
        video: Boolean = false,
        kugouHash: String = "",
        kugouFileId: Int = 0,
    ): Song = Song(
        id = id,
        name = "Track $id",
        video = video,
        musicSource = source,
        localUri = if (source == MusicSource.LOCAL) "content://media/$id" else "",
        qqMusic = if (source == MusicSource.QQ_MUSIC) QqMusicTrackRef(mid = "qq_$id") else null,
        kugou = if (source == MusicSource.KUGOU) KugouTrackRef(hash = kugouHash.ifBlank { "H$id" }, fileId = kugouFileId) else null,
        qishui = if (source == MusicSource.QISHUI) QishuiTrackRef(id = "qs_$id") else null,
        externalIds = if (source == MusicSource.BILIBILI) SongExternalIds(bilibiliBvid = "BV1xx411c7m$id") else SongExternalIds(),
        navidrome = if (source == MusicSource.NAVIDROME) NavidromeTrackRef(id = "nav_$id", identity = "srv:nav_$id") else null,
        emby = if (source == MusicSource.EMBY) EmbyTrackRef(id = "emby_$id", identity = "srv:emby_$id") else null,
    )

    @Test
    fun supportsBatchLikeMatchesAllSupportedPlatformsAndRejectsUnsupported() {
        val supported = listOf(
            MusicSource.NETEASE,
            MusicSource.QQ_MUSIC,
            MusicSource.KUGOU,
            MusicSource.QISHUI,
            MusicSource.BILIBILI,
            MusicSource.NAVIDROME,
            MusicSource.EMBY,
        )
        supported.forEach { source ->
            assertTrue("Expected $source to support batch like", supportsBatchLike(song(1L, source)))
            assertFalse("Expected video on $source to be rejected", supportsBatchLike(song(1L, source, video = true)))
        }

        val unsupported = listOf(
            MusicSource.LOCAL,
            MusicSource.APPLE_MUSIC,
            MusicSource.SPOTIFY,
            MusicSource.SERVICE,
        )
        unsupported.forEach { source ->
            assertFalse("Expected $source not to support batch like", supportsBatchLike(song(2L, source)))
        }
    }

    @Test
    fun supportsAddToPlaylistExcludesLocalEmbyVideoAndUnknownSources() {
        val supported = listOf(
            MusicSource.NETEASE,
            MusicSource.QQ_MUSIC,
            MusicSource.KUGOU,
            MusicSource.QISHUI,
            MusicSource.BILIBILI,
            MusicSource.NAVIDROME,
        )
        supported.forEach { source ->
            assertTrue("Expected $source to support add to playlist", supportsAddToPlaylist(song(1L, source)))
            assertFalse("Expected video on $source to be rejected", supportsAddToPlaylist(song(1L, source, video = true)))
        }

        val unsupported = listOf(
            MusicSource.LOCAL,
            MusicSource.EMBY,
            MusicSource.APPLE_MUSIC,
            MusicSource.SPOTIFY,
            MusicSource.SERVICE,
        )
        unsupported.forEach { source ->
            assertFalse("Expected $source not to support add to playlist", supportsAddToPlaylist(song(2L, source)))
        }
    }

    @Test
    fun singlePlaylistTargetSourceHandlesSingleMixedAndUnsupportedSelections() {
        assertNull(singlePlaylistTargetSource(emptyList()))

        val netease1 = song(1L, MusicSource.NETEASE)
        val netease2 = song(2L, MusicSource.NETEASE)
        val qq1 = song(3L, MusicSource.QQ_MUSIC)
        val bili1 = song(4L, MusicSource.BILIBILI)
        val nav1 = song(5L, MusicSource.NAVIDROME)
        val emby1 = song(6L, MusicSource.EMBY)
        val local1 = song(7L, MusicSource.LOCAL)
        val video1 = song(8L, MusicSource.NETEASE, video = true)

        assertEquals(MusicSource.NETEASE, singlePlaylistTargetSource(listOf(netease1)))
        assertEquals(MusicSource.NETEASE, singlePlaylistTargetSource(listOf(netease1, netease2)))
        assertEquals(MusicSource.QQ_MUSIC, singlePlaylistTargetSource(listOf(qq1)))
        assertEquals(MusicSource.BILIBILI, singlePlaylistTargetSource(listOf(bili1)))
        assertEquals(MusicSource.NAVIDROME, singlePlaylistTargetSource(listOf(nav1)))

        // Mixed sources (e.g. lib/cached) must return null.
        assertNull(singlePlaylistTargetSource(listOf(netease1, qq1)))
        assertNull(singlePlaylistTargetSource(listOf(qq1, bili1)))

        // Unsupported sources must return null alone or mixed.
        assertNull(singlePlaylistTargetSource(listOf(emby1)))
        assertNull(singlePlaylistTargetSource(listOf(local1)))
        assertNull(singlePlaylistTargetSource(listOf(video1)))
        assertNull(singlePlaylistTargetSource(listOf(netease1, emby1)))
        assertNull(singlePlaylistTargetSource(listOf(netease1, video1)))
    }

    @Test
    fun isLikesCollectionRouteRecognizesAllPlatformLikesRoutes() {
        val likesRoutes = listOf(
            "lib/likes",
            "qq/likes",
            "kugou/likes",
            "qishui/likes",
            "emby/likes",
            "navidrome/likes",
            "lib/likes/",
        )
        likesRoutes.forEach { route ->
            assertTrue("Expected likes route: $route", isLikesCollectionRoute(route))
        }

        val nonLikesRoutes = listOf(
            "",
            "likes",
            "/likes",
            "lib/playlist/123",
            "lib/ncmplaylist/456",
            "qq/playlist/789",
            "lib/likes/extra",
            "lib/cached",
            "lib/local",
        )
        nonLikesRoutes.forEach { route ->
            assertFalse("Expected non-likes route: $route", isLikesCollectionRoute(route))
        }
    }

    @Test
    fun playlistSupportsMultiSelectCoversAllSongListRoutesAndExcludesMvRoutes() {
        val supportedRoutes = listOf(
            "lib/playlist/1",
            "lib/ncmplaylist/2",
            "lib/likes",
            "lib/daily",
            "lib/foryou",
            "lib/recent",
            "lib/cloud",
            "lib/album/3",
            "lib/local",
            "lib/cached",
            "qq/playlist/10",
            "qq/likes",
            "qq/daily",
            "qq/foryou",
            "qq/recent",
            "qq/recently-played",
            "qq/chart/4",
            "kugou/playlist/11",
            "kugou/user-playlist/12",
            "kugou/likes",
            "kugou/daily",
            "kugou/new",
            "kugou/recent",
            "kugou/rank/8888",
            "kugou/album/99",
            "qishui/playlist/p1",
            "qishui/likes",
            "qishui/explore",
            "qishui/foryou",
            "qishui/recent",
            "qishui/scene/s1",
            "qishui/artist/a1",
            "qishui/search/kw",
            "bili/folder/100",
            "bili/season/200",
            "bili/later",
            "bili/daily",
            "bili/chart",
            "bili/new",
            "bili/recent",
            "navidrome",
            "emby",
        )
        supportedRoutes.forEach { route ->
            assertTrue("Expected multi-select enabled for $route", playlistSupportsMultiSelect(route))
        }

        val unsupportedRoutes = listOf(
            "",
            "   ",
            "lib/mv/123",
            "qq/mv/vid_1",
            "kugou/mv/hash_1",
            "settings/about",
        )
        unsupportedRoutes.forEach { route ->
            assertFalse("Expected multi-select disabled for $route", playlistSupportsMultiSelect(route))
        }
    }

    @Test
    fun dispatchBatchLikeBySourceDeduplicatesFiltersGroupsAndAggregatesProgress() = runBlocking {
        val ncm1 = song(1L, MusicSource.NETEASE)
        val ncmDup = song(1L, MusicSource.NETEASE)
        val kg1 = song(2L, MusicSource.KUGOU, kugouHash = "SAME_HASH", kugouFileId = 10)
        val kgDupFile = song(2L, MusicSource.KUGOU, kugouHash = "SAME_HASH", kugouFileId = 20)
        val local = song(3L, MusicSource.LOCAL)
        val video = song(4L, MusicSource.QQ_MUSIC, video = true)
        val emby = song(5L, MusicSource.EMBY)

        val dispatched = mutableListOf<Pair<MusicSource, Int>>()
        val progressSteps = mutableListOf<Pair<Int, Int>>()

        val result = dispatchBatchLikeBySource(
            songs = listOf(ncm1, kg1, local, ncmDup, video, kgDupFile, emby),
            liked = true,
            dispatchGroup = { source, group, reportDone ->
                dispatched += source to group.size
                group.indices.forEach { idx -> reportDone(idx + 1) }
            },
            onProgress = { completed, total ->
                progressSteps += completed to total
            },
        )

        assertEquals(AppResult.Success(3), result)
        assertEquals(
            listOf(
                MusicSource.NETEASE to 1,
                MusicSource.KUGOU to 1,
                MusicSource.EMBY to 1,
            ),
            dispatched,
        )
        assertEquals(3 to 3, progressSteps.last())
        assertTrue(progressSteps.all { (done, total) -> total == 3 && done in 0..3 })
    }

    @Test
    fun dispatchBatchLikeBySourceStopsOnFirstGroupFailure() = runBlocking {
        val qq = song(1L, MusicSource.QQ_MUSIC)
        val bili = song(2L, MusicSource.BILIBILI)
        val called = mutableListOf<MusicSource>()

        val result = dispatchBatchLikeBySource(
            songs = listOf(qq, bili),
            liked = false,
            dispatchGroup = { source, _, _ ->
                called += source
                if (source == MusicSource.QQ_MUSIC) {
                    throw ApiException(ErrorKind.Unauthorized, userMessage = "请先登录 QQ 音乐")
                }
            },
            onProgress = { _, _ -> },
        )

        assertTrue(result is AppResult.Failure)
        val failure = result as AppResult.Failure
        assertEquals(ErrorKind.Unauthorized, failure.kind)
        assertEquals("请先登录 QQ 音乐", failure.message)
        assertEquals(listOf(MusicSource.QQ_MUSIC), called)
    }

    @Test
    fun buildMultiSelectActionGroupsAdaptsPrimaryAndOverflowLayoutsCleanly() {
        val stubIcon = ImageVector.Builder("stub", 24.dp, 24.dp, 24f, 24f).build()
        fun action(id: String, label: String = id) = MultiSelectAction(id, label, stubIcon) {}

        val play = action("play")
        val nextPrimary = action("play_next", "下一首")
        val nextOverflow = action("play_next", "下一首播放")
        val enqueue = action("enqueue")
        val like = action("like")
        val unlike = action("unlike")
        val playlist = action("add_playlist")
        val remove = action("remove")
        val download = action("download")

        // Local music: 3 primary buttons, no overflow menu.
        val (localPrimary, localOverflow) = buildMultiSelectActionGroups(
            play, nextPrimary, nextOverflow, enqueue,
            likeAction = null, secondaryUnlikeAction = null, playlistAction = null,
            removeAction = null, downloadAction = null,
        )
        assertEquals(listOf("play", "play_next", "enqueue"), localPrimary.map { it.id })
        assertTrue(localOverflow.isEmpty())

        // Owned playlist: destructive remove directly on primary bar (max 4), enqueue + play_next + download in overflow.
        val (ownedPrimary, ownedOverflow) = buildMultiSelectActionGroups(
            play, nextPrimary, nextOverflow, enqueue,
            likeAction = like, secondaryUnlikeAction = unlike, playlistAction = playlist,
            removeAction = remove, downloadAction = download,
        )
        assertEquals(listOf("play", "like", "add_playlist", "remove"), ownedPrimary.map { it.id })
        assertEquals(listOf("play_next", "enqueue", "unlike", "download"), ownedOverflow.map { it.id })

        // Read-only online playlist: Play / Queue / Like / Add to Playlist on primary bar.
        val (roPrimary, roOverflow) = buildMultiSelectActionGroups(
            play, nextPrimary, nextOverflow, enqueue,
            likeAction = like, secondaryUnlikeAction = null, playlistAction = playlist,
            removeAction = null, downloadAction = download,
        )
        assertEquals(listOf("play", "enqueue", "like", "add_playlist"), roPrimary.map { it.id })
        assertEquals(listOf("play_next", "download"), roOverflow.map { it.id })

        // Emby (no playlist picker, no remove): promotes download onto primary bar (4 items), play_next in overflow.
        val (embyPrimary, embyOverflow) = buildMultiSelectActionGroups(
            play, nextPrimary, nextOverflow, enqueue,
            likeAction = like, secondaryUnlikeAction = null, playlistAction = null,
            removeAction = null, downloadAction = download,
        )
        assertEquals(listOf("play", "enqueue", "like", "download"), embyPrimary.map { it.id })
        assertEquals(listOf("play_next"), embyOverflow.map { it.id })
    }

    @Test
    fun supportsRoomQueueAndMultiSelectQueueCapabilitiesEnforceRoomGuards() {
        val netease1 = song(1L, MusicSource.NETEASE)
        val netease2 = song(2L, MusicSource.NETEASE)
        val neteaseVideo = song(3L, MusicSource.NETEASE, video = true)
        val qq = song(4L, MusicSource.QQ_MUSIC)
        val kugou = song(5L, MusicSource.KUGOU)
        val qishui = song(6L, MusicSource.QISHUI)
        val bili = song(7L, MusicSource.BILIBILI)
        val nav = song(8L, MusicSource.NAVIDROME)
        val emby = song(9L, MusicSource.EMBY)
        val local = song(10L, MusicSource.LOCAL)

        assertTrue(netease1.supportsRoomQueue())
        listOf(neteaseVideo, qq, kugou, qishui, bili, nav, emby, local).forEach {
            assertFalse("Expected ${it.musicSource} (video=${it.video}) to be blocked in rooms", it.supportsRoomQueue())
        }

        // Local mode enables play / play_next / enqueue for all non-empty selections.
        val localCaps = resolveMultiSelectQueueCapabilities(
            selectedSongs = listOf(qq, emby),
            inRoom = false,
            roomAttached = false,
            roomSupportsNext = false,
        )
        assertEquals(MultiSelectQueueCapabilities(playEnabled = true, playNextEnabled = true, enqueueEnabled = true), localCaps)

        // NetEase Listen Together (roomSupportsNext = true): pure NetEase enables enqueue + play_next, disables play.
        val listenTogetherCaps = resolveMultiSelectQueueCapabilities(
            selectedSongs = listOf(netease1, netease2),
            inRoom = true,
            roomAttached = true,
            roomSupportsNext = true,
        )
        assertEquals(MultiSelectQueueCapabilities(playEnabled = false, playNextEnabled = true, enqueueEnabled = true), listenTogetherCaps)

        // CurrentMusic RoomSession (roomSupportsNext = false): pure NetEase enables enqueue only, disables play_next and play.
        val roomSessionCaps = resolveMultiSelectQueueCapabilities(
            selectedSongs = listOf(netease1, netease2),
            inRoom = true,
            roomAttached = true,
            roomSupportsNext = false,
        )
        assertEquals(MultiSelectQueueCapabilities(playEnabled = false, playNextEnabled = false, enqueueEnabled = true), roomSessionCaps)

        // Mixed selection (NetEase + QQ) or video/private in room mode disables all queue/play actions.
        val mixedCaps = resolveMultiSelectQueueCapabilities(
            selectedSongs = listOf(netease1, qq),
            inRoom = true,
            roomAttached = true,
            roomSupportsNext = true,
        )
        assertEquals(MultiSelectQueueCapabilities(playEnabled = false, playNextEnabled = false, enqueueEnabled = false), mixedCaps)

        val videoCaps = resolveMultiSelectQueueCapabilities(
            selectedSongs = listOf(neteaseVideo),
            inRoom = true,
            roomAttached = true,
            roomSupportsNext = true,
        )
        assertEquals(MultiSelectQueueCapabilities(playEnabled = false, playNextEnabled = false, enqueueEnabled = false), videoCaps)

        // Detached room transition never allows enqueueing into local queue.
        val detachedCaps = resolveMultiSelectQueueCapabilities(
            selectedSongs = listOf(netease1),
            inRoom = true,
            roomAttached = false,
            roomSupportsNext = false,
        )
        assertEquals(MultiSelectQueueCapabilities(playEnabled = false, playNextEnabled = false, enqueueEnabled = false), detachedCaps)
    }
}
