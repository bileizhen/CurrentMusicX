package io.github.currencortex.music.data.song

import io.github.currencortex.music.bilibiliAudioIdentity
import io.github.currencortex.music.core.download.canDiscoverSongDownload
import io.github.currencortex.music.core.download.songDownloadKey
import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.media.AudioRequest
import io.github.currencortex.music.core.media.AutoSkipPolicy
import io.github.currencortex.music.core.media.CachedPlay
import io.github.currencortex.music.core.media.PlaybackQueue
import io.github.currencortex.music.core.media.listeningHistorySong
import io.github.currencortex.music.core.media.recentCachedPlays
import io.github.currencortex.music.core.media.trackLoudnessKey
import io.github.currencortex.music.core.network.ApiJson
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.data.settings.AudioProvider
import io.github.currencortex.music.data.settings.AudioSourceAccess
import io.github.currencortex.music.feature.download.queueDownloadSongs
import io.github.currencortex.music.feature.library.RecentPlaybackFeed
import io.github.currencortex.music.feature.library.playlistSongKeys
import io.github.currencortex.music.feature.lyrics.data.SongLyricsStore
import io.github.currencortex.music.trackUsesDetachedServerSource
import io.github.currencortex.music.validateQqAudioRequest
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectPlaybackRoutingTest {
    private val serverSource = ServerAudioSource(
        id = "cm-engine",
        name = "流声引擎",
        platforms = listOf("netease", "qqmusic", "kugou"),
    )
    private val serverAccess = AudioSourceAccess(
        provider = AudioProvider.SERVER,
        serverSource = serverSource,
    )
    private val lxAccess = AudioSourceAccess(
        provider = AudioProvider.LX,
        lxSourceId = "lx-plugin",
    )

    @Test
    fun detachedServerSourceSkipsDirectPlaybackOnlyTracks() {
        val qqNormal = Song(1L, "QQ 常规", musicSource = MusicSource.QQ_MUSIC, qqMusic = QqMusicTrackRef("001abc"))
        val qqDirect = qqNormal.copy(directPlaybackOnly = true)
        val ncmNormal = Song(2L, "网易云常规", musicSource = MusicSource.NETEASE)
        val ncmDirect = ncmNormal.copy(directPlaybackOnly = true)
        val kgNormal = Song(3L, "酷狗常规", musicSource = MusicSource.KUGOU, kugou = KugouTrackRef("a".repeat(32)))
        val kgDirect = kgNormal.copy(directPlaybackOnly = true)

        assertTrue(trackUsesDetachedServerSource(qqNormal, serverAccess))
        assertFalse(trackUsesDetachedServerSource(qqDirect, serverAccess))
        assertTrue(trackUsesDetachedServerSource(ncmNormal, serverAccess))
        assertFalse(trackUsesDetachedServerSource(ncmDirect, serverAccess))
        assertTrue(trackUsesDetachedServerSource(kgNormal, serverAccess))
        assertFalse(trackUsesDetachedServerSource(kgDirect, serverAccess))
    }

    @Test
    fun validateQqAudioRequestEnforcesNativeIdentityForDirectOnlyTracks() {
        val projectSession = RequestSession("https://cm.example/", "project-token")
        val qqSession = RequestSession("https://cm.example/", "qq-token", 7L)
        val directSong = Song(
            id = 10L,
            name = "QQ 直连",
            musicSource = MusicSource.QQ_MUSIC,
            qqMusic = QqMusicTrackRef("002xyz"),
            directPlaybackOnly = true,
        )

        val validDirect = AudioRequest(
            songId = directSong.id,
            quality = AudioQuality.AUTO,
            accountId = 42L,
            session = qqSession,
            providerIdentity = "qqmusic:uin:999",
            song = directSong,
        )
        assertTrue(
            validateQqAudioRequest(
                request = validDirect,
                projectSession = projectSession,
                accountId = 42L,
                access = serverAccess,
                usesServerForQq = { true },
                qqMusicSession = { qqSession },
                qqAccountIdentity = { "qqmusic:uin:999" },
                resolveIdentity = { base, access -> "$base:${access.identity}" },
            ),
        )
        assertTrue(
            validateQqAudioRequest(
                request = validDirect,
                projectSession = projectSession,
                accountId = 42L,
                access = lxAccess,
                usesServerForQq = { false },
                qqMusicSession = { qqSession },
                qqAccountIdentity = { "qqmusic:uin:999" },
                resolveIdentity = { base, access -> "$base:${access.identity}" },
            ),
        )

        val wrongServerRequest = validDirect.copy(
            session = projectSession,
            providerIdentity = "qqmusic:${serverAccess.identity}",
        )
        assertFalse(
            validateQqAudioRequest(
                request = wrongServerRequest,
                projectSession = projectSession,
                accountId = 42L,
                access = serverAccess,
                usesServerForQq = { true },
                qqMusicSession = { qqSession },
                qqAccountIdentity = { "qqmusic:uin:999" },
                resolveIdentity = { base, access -> "$base:${access.identity}" },
            ),
        )
    }

    @Test
    fun downloadKeyAndFolderDiscoveryIsolateDirectPlaybackOnly() {
        val ncmNormal = Song(100L, "网易云", musicSource = MusicSource.NETEASE)
        val ncmDirect = ncmNormal.copy(directPlaybackOnly = true)
        assertNotEquals(songDownloadKey(ncmNormal, ""), songDownloadKey(ncmDirect, ""))
        assertTrue(canDiscoverSongDownload(ncmNormal, ""))
        assertFalse(canDiscoverSongDownload(ncmDirect, ""))

        val qqNormal = Song(200L, "QQ", musicSource = MusicSource.QQ_MUSIC, qqMusic = QqMusicTrackRef("mid1"))
        val qqDirect = qqNormal.copy(directPlaybackOnly = true)
        assertNotEquals(songDownloadKey(qqNormal, "owner-hash"), songDownloadKey(qqDirect, "owner-hash"))
        assertFalse(canDiscoverSongDownload(qqNormal, "owner-hash"))
        assertFalse(canDiscoverSongDownload(qqDirect, "owner-hash"))
    }

    @Test
    fun queueDownloadSongsDeduplicatesWhilePreservingDirectOnly() {
        val normal = Song(10L, "曲目", musicSource = MusicSource.QISHUI, qishui = QishuiTrackRef("7001"))
        val direct = normal.copy(directPlaybackOnly = true)
        val bili = Song(20L, "B站视频", musicSource = MusicSource.BILIBILI, externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD"))

        val selected = queueDownloadSongs(listOf(normal, direct, bili))
        assertEquals(1, selected.size)
        assertTrue(selected.single().directPlaybackOnly)

        val reversed = queueDownloadSongs(listOf(direct, normal))
        assertEquals(1, reversed.size)
        assertTrue(reversed.single().directPlaybackOnly)
    }

    @Test
    fun playbackQueuePreservesDirectOnlyAndSeparatesBilibiliParts() {
        val queue = PlaybackQueue()
        val normal = Song(1L, "同曲", musicSource = MusicSource.QQ_MUSIC, qqMusic = QqMusicTrackRef("mid1"))
        val direct = normal.copy(directPlaybackOnly = true)
        queue.replace(listOf(normal), 0, completeCacheOnly = true)
        assertFalse(queue.state.value.current!!.directPlaybackOnly)
        assertTrue(queue.state.value.completeCacheOnly)

        // Adding the direct-only version next upgrades the current track and clears completeCacheOnly.
        queue.addAll(listOf(direct), next = true)
        assertTrue(queue.state.value.current!!.directPlaybackOnly)
        assertFalse(queue.state.value.completeCacheOnly)

        // Playing a non-direct copy never downgrades an already direct-only entry.
        queue.playSong(normal)
        assertTrue(queue.state.value.current!!.directPlaybackOnly)

        // Different Bilibili cids are distinct playback tracks.
        val part1 = Song(50L, "P1", musicSource = MusicSource.BILIBILI, externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD", bilibiliCid = "101"))
        val part2 = Song(50L, "P2", musicSource = MusicSource.BILIBILI, externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD", bilibiliCid = "102"))
        queue.replace(listOf(part1), 0)
        queue.playSong(part2)
        assertEquals(2, queue.state.value.songs.size)
        assertEquals("102", queue.state.value.current?.externalIds?.bilibiliCid)
    }

    @Test
    fun autoSkipSeparatesDirectPlaybackOnlyAndBilibiliParts() {
        val policy = AutoSkipPolicy { true }
        val normal = Song(7L, "短音频误判", durationMs = 240_000L, musicSource = MusicSource.NETEASE)
        val direct = normal.copy(directPlaybackOnly = true)

        policy.learnShort(normal)
        policy.markFailed(normal)
        assertTrue(policy.skips(normal))
        assertTrue(policy.alreadyFailed(normal))
        assertFalse(policy.skips(direct))
        assertFalse(policy.alreadyFailed(direct))

        val p1 = Song(8L, "P1", durationMs = 240_000L, musicSource = MusicSource.BILIBILI, externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD", bilibiliCid = "1"))
        val p2 = p1.copy(externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD", bilibiliCid = "2"))
        policy.learnShort(p1)
        assertTrue(policy.skips(p1))
        assertFalse(policy.skips(p2))
    }

    @Test
    fun bilibiliPartsStayDistinctAcrossAudioIdentityCacheLyricsLoudnessAndHistory() {
        val p1 = Song(99L, "分P1", musicSource = MusicSource.BILIBILI, externalIds = SongExternalIds(bilibiliBvid = "BV1ab411c7mD", bilibiliCid = "111"))
        val p2 = Song(99L, "分P2", musicSource = MusicSource.BILIBILI, externalIds = SongExternalIds(bilibiliBvid = "BV1ab411c7mD", bilibiliCid = "222"))
        val base = Song(99L, "主视频", musicSource = MusicSource.BILIBILI, externalIds = SongExternalIds(bilibiliBvid = "BV1ab411c7mD"))

        assertNotEquals(bilibiliAudioIdentity(1L, "bili", p1), bilibiliAudioIdentity(1L, "bili", p2))
        assertNotEquals(bilibiliAudioIdentity(1L, "bili", p1), bilibiliAudioIdentity(1L, "bili", base))
        assertNotEquals(SongLyricsStore.identity(p1), SongLyricsStore.identity(p2))
        assertNotEquals(trackLoudnessKey(p1), trackLoudnessKey(p2))
        assertNotEquals(listeningHistorySong(p1).key, listeningHistorySong(p2).key)
        assertEquals(2, RecentPlaybackFeed.merge(listOf(p1), listOf(p2)).size)
        assertEquals(2, recentCachedPlays(sequenceOf(CachedPlay(p1, 2L), CachedPlay(p2, 1L))).size)
        assertEquals(2, playlistSongKeys(listOf(p1, p2)).distinct().size)

        // Cached plays also separate directPlaybackOnly from non-direct.
        val ncm = Song(5L, "歌", musicSource = MusicSource.NETEASE)
        assertEquals(2, recentCachedPlays(sequenceOf(CachedPlay(ncm, 2L), CachedPlay(ncm.copy(directPlaybackOnly = true), 1L))).size)
    }

    @Test
    fun songSerializationDefaultsDirectPlaybackOnlyToFalseForLegacyPayloads() {
        val legacyJson = """{"id":123,"name":"旧队列曲目"}"""
        val decoded = ApiJson.decodeFromString<Song>(legacyJson)
        assertFalse(decoded.directPlaybackOnly)

        val direct = Song(123L, "直连曲目", directPlaybackOnly = true)
        val roundTripped = ApiJson.decodeFromString<Song>(ApiJson.encodeToString(direct))
        assertTrue(roundTripped.directPlaybackOnly)
    }
}
