package io.github.currencortex.music.data.song

import io.github.currencortex.music.bilibiliAudioIdentity
import io.github.currencortex.music.core.download.canDiscoverSongDownload
import io.github.currencortex.music.core.download.songDownloadKey
import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.media.AudioRequest
import io.github.currencortex.music.core.media.AutoSkipPolicy
import io.github.currencortex.music.core.media.CachedPlay
import io.github.currencortex.music.core.media.PlaybackQueue
import io.github.currencortex.music.core.media.RecentPlaybackTracker
import io.github.currencortex.music.core.media.listeningHistorySong
import io.github.currencortex.music.core.media.recentCachedPlays
import io.github.currencortex.music.core.media.trackLoudnessKey
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.data.settings.AudioProvider
import io.github.currencortex.music.data.settings.AudioSourceAccess
import io.github.currencortex.music.feature.download.queueDownloadSongs
import io.github.currencortex.music.trackUsesDetachedServerSource
import io.github.currencortex.music.validateQqAudioRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectPlaybackRoutingTest {
    @Test
    fun directDownloadsCannotReuseLegacyWorkRecordsOrUnverifiedFiles() {
        for (source in listOf(MusicSource.NETEASE, MusicSource.QQ_MUSIC, MusicSource.KUGOU, MusicSource.QISHUI)) {
            val song = Song(42L, "Track", musicSource = source)
            val direct = song.copy(directPlaybackOnly = true)
            val owner = if (source == MusicSource.NETEASE) "" else "account"
            val legacy = "song-download-${source.name}-42" + if (owner.isEmpty()) "" else "-$owner"
            assertEquals(legacy, songDownloadKey(song, owner))
            assertNotEquals(legacy, songDownloadKey(direct, owner))
            assertEquals(songDownloadKey(direct, owner), songDownloadKey(direct.copy(name = "Updated"), owner))
            assertNotEquals(songDownloadKey(direct, owner), songDownloadKey(direct, "another-account"))
            assertFalse(canDiscoverSongDownload(direct, owner))
            assertEquals(source == MusicSource.NETEASE, canDiscoverSongDownload(song, owner))
        }
    }

    @Test
    fun directPlaybackOnlyNeverUsesDetachedServerSource() {
        val serverSource = ServerAudioSource(
            id = "currentmusic-engine",
            name = "流声引擎",
            platforms = listOf("netease", "qqmusic", "kugou", "ytmusic"),
        )
        val access = AudioSourceAccess(
            provider = AudioProvider.SERVER,
            serverSource = serverSource,
            serverSourceOwner = ServerAudioSourceOwner("https://music.20110208.xyz/cm", 1L),
        )
        val normalQq = Song(1L, "QQ", musicSource = MusicSource.QQ_MUSIC, directPlaybackOnly = false)
        val directQq = Song(1L, "QQ", musicSource = MusicSource.QQ_MUSIC, directPlaybackOnly = true)
        val directNetease = Song(2L, "NCM", musicSource = MusicSource.NETEASE, directPlaybackOnly = true)
        val directKugou = Song(3L, "KG", musicSource = MusicSource.KUGOU, directPlaybackOnly = true)
        val directQishui = Song(4L, "QS", musicSource = MusicSource.QISHUI, directPlaybackOnly = true)

        assertTrue(trackUsesDetachedServerSource(normalQq, access))
        assertFalse(trackUsesDetachedServerSource(directQq, access))
        assertFalse(trackUsesDetachedServerSource(directNetease, access))
        assertFalse(trackUsesDetachedServerSource(directKugou, access))
        assertFalse(trackUsesDetachedServerSource(directQishui, access))
    }

    @Test
    fun validateQqAudioRequestAcceptsDirectRequestEvenUnderServerOrLxProvider() {
        val qqSession = RequestSession("https://y.qq.com/", null, 7L)
        val projectSession = RequestSession("https://music.20110208.xyz/cm", "token", 1L)
        val serverSource = ServerAudioSource(
            id = "currentmusic-engine",
            name = "流声引擎",
            platforms = listOf("netease", "qqmusic"),
        )
        val serverAccess = AudioSourceAccess(
            provider = AudioProvider.SERVER,
            serverSource = serverSource,
            serverSourceOwner = ServerAudioSourceOwner("https://music.20110208.xyz/cm", 1L),
        )
        val lxAccess = AudioSourceAccess(provider = AudioProvider.LX, lxSourceId = "a".repeat(64))
        val directSong = Song(
            id = 10L,
            name = "QQ Direct",
            musicSource = MusicSource.QQ_MUSIC,
            qqMusic = QqMusicTrackRef(mid = "001Mid"),
            directPlaybackOnly = true,
        )
        val request = AudioRequest(
            songId = directSong.id,
            quality = AudioQuality.AUTO,
            accountId = 1L,
            session = qqSession,
            providerIdentity = "qqmusic:direct-owner",
            song = directSong,
        )

        assertTrue(
            validateQqAudioRequest(
                request = request,
                projectSession = projectSession,
                accountId = 1L,
                access = serverAccess,
                usesServerForQq = { true },
                qqMusicSession = { qqSession },
                qqAccountIdentity = { "qqmusic:direct-owner" },
                resolveIdentity = { id, _ -> "qqmusic:${serverAccess.identity}" },
            )
        )
        assertTrue(
            validateQqAudioRequest(
                request = request,
                projectSession = projectSession,
                accountId = 1L,
                access = lxAccess,
                usesServerForQq = { false },
                qqMusicSession = { qqSession },
                qqAccountIdentity = { "qqmusic:direct-owner" },
                resolveIdentity = { id, _ -> "$id:${lxAccess.identity}" },
            )
        )
    }

    @Test
    fun queueReusePreservesDirectPlaybackOnlyRestriction() {
        val other = Song(1L, "Other", musicSource = MusicSource.NETEASE)
        val normalQq = Song(2L, "QQ", musicSource = MusicSource.QQ_MUSIC, directPlaybackOnly = false)
        val directQq = normalQq.copy(directPlaybackOnly = true)

        val nextQueue = PlaybackQueue().apply {
            replace(listOf(other, normalQq), index = 0, completeCacheOnly = true)
            addAll(listOf(directQq), next = true)
        }
        assertTrue(nextQueue.state.value.songs[1].directPlaybackOnly)
        assertFalse(nextQueue.state.value.completeCacheOnly)

        val playQueue = PlaybackQueue().apply {
            replace(listOf(other, normalQq), index = 0)
            playSong(directQq)
        }
        assertEquals(1, playQueue.state.value.index)
        assertTrue(playQueue.state.value.songs[1].directPlaybackOnly)
    }

    @Test
    fun deduplicationKeepsDirectOnlyCopiesInTheQueueAndBatchDownloads() {
        val other = Song(1L, "Other", musicSource = MusicSource.NETEASE)
        val normalQq = Song(2L, "QQ", musicSource = MusicSource.QQ_MUSIC, directPlaybackOnly = false)
        val directQq = normalQq.copy(directPlaybackOnly = true)
        val bilibili = Song(3L, "Video", musicSource = MusicSource.BILIBILI)
        val queue = PlaybackQueue().apply {
            replace(listOf(other, normalQq, directQq), index = 0)
            addAll(listOf(normalQq), next = true)
        }
        assertEquals(listOf(other, directQq), queue.state.value.songs)
        queue.replace(listOf(normalQq, other, directQq), index = 0)
        queue.addAll(listOf(normalQq), next = true)
        assertEquals(listOf(directQq, other), queue.state.value.songs)
        assertEquals(listOf(directQq, other), queueDownloadSongs(listOf(normalQq, other, directQq, bilibili)))
        assertEquals(listOf(directQq, other), queueDownloadSongs(listOf(directQq, other, normalQq)))
    }

    @Test
    fun bilibiliAudioIdentitySeparatesMultiPartCids() {
        val p1 = Song(99L, "Bili P1", musicSource = MusicSource.BILIBILI,
            externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD", bilibiliCid = "101"))
        val p2 = p1.copy(name = "Bili P2", externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD", bilibiliCid = "102"))
        val plain = p1.copy(externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD"))

        val id1 = bilibiliAudioIdentity(7L, "rev1", p1)
        val id2 = bilibiliAudioIdentity(7L, "rev1", p2)
        val idPlain = bilibiliAudioIdentity(7L, "rev1", plain)

        assertNotEquals(id1, id2)
        assertEquals("bilibili:7:rev1", idPlain)
        assertFalse(p1.samePlaybackTrack(p2))
        assertFalse(p1.samePlaybackTrack(plain))
        assertTrue(p1.samePlaybackTrack(p1.copy(name = "Updated")))
        assertNotEquals(trackLoudnessKey(p1), trackLoudnessKey(p2))
        assertNotEquals(trackLoudnessKey(p1), trackLoudnessKey(plain))
    }

    @Test
    fun recentCachedPlaysSeparatesBilibiliMultiPartCids() {
        val p1 = Song(99L, "Bili P1", musicSource = MusicSource.BILIBILI,
            externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD", bilibiliCid = "101"))
        val p2 = p1.copy(name = "Bili P2", externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD", bilibiliCid = "102"))

        val grouped = recentCachedPlays(sequenceOf(
            CachedPlay(p1, playedAt = 100L, complete = true),
            CachedPlay(p2, playedAt = 200L, complete = false),
        ))
        assertEquals(2, grouped.size)
        assertFalse(grouped.first { it.song.externalIds.bilibiliCid == "102" }.complete)
        assertTrue(grouped.first { it.song.externalIds.bilibiliCid == "101" }.complete)

        val lxQs = Song(77L, "QS", musicSource = MusicSource.QISHUI, directPlaybackOnly = false)
        val directQs = lxQs.copy(directPlaybackOnly = true)
        val qsGrouped = recentCachedPlays(sequenceOf(
            CachedPlay(lxQs, playedAt = 100L, complete = true),
            CachedPlay(directQs, playedAt = 200L, complete = false),
        ))
        assertEquals(2, qsGrouped.size)
        assertFalse(qsGrouped.first { it.song.directPlaybackOnly }.complete)
        assertTrue(qsGrouped.first { !it.song.directPlaybackOnly }.complete)
    }

    @Test
    fun recentPlaybackTrackerSeparatesBilibiliMultiPartCids() {
        val recorded = mutableListOf<String?>()
        val tracker = RecentPlaybackTracker { recorded += it.externalIds.bilibiliCid }
        val session = RequestSession("https://api.bilibili.com/", null, 1L)
        val p1 = Song(99L, "Bili P1", musicSource = MusicSource.BILIBILI,
            externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD", bilibiliCid = "101"))
        val p2 = p1.copy(name = "Bili P2", externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD", bilibiliCid = "102"))

        tracker.onTrackPrepared(p1, session, forceReset = false)
        tracker.onPlaybackUpdate(p1, session, isPlaying = true)
        tracker.onTrackPrepared(p2, session, forceReset = false)
        tracker.onPlaybackUpdate(p2, session, isPlaying = true)

        assertEquals(listOf("101", "102"), recorded)
    }

    @Test
    fun autoSkipPolicyAndListeningHistorySeparateBilibiliMultiPartCids() {
        val p1 = Song(
            99L, "Bili P1", musicSource = MusicSource.BILIBILI,
            externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD", bilibiliCid = "101"),
        )
        val p2 = p1.copy(
            name = "Bili P2",
            externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD", bilibiliCid = "102"),
        )
        val plain = p1.copy(
            name = "Bili Plain",
            externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD"),
        )

        val policy = AutoSkipPolicy { true }
        policy.markFailed(p1)
        policy.learnShort(p1)
        assertTrue(policy.alreadyFailed(p1))
        assertTrue(policy.skips(p1))
        assertFalse(policy.alreadyFailed(p2))
        assertFalse(policy.skips(p2))
        assertFalse(policy.alreadyFailed(plain))
        assertFalse(policy.skips(plain))

        val k1 = listeningHistorySong(p1).key
        val k2 = listeningHistorySong(p2).key
        val kPlain = listeningHistorySong(plain).key
        assertNotEquals(k1, k2)
        assertNotEquals(k1, kPlain)
        assertNotEquals(k2, kPlain)
    }

    @Test
    fun autoSkipSeparatesDirectPlaybackOnlyFromServerRouting() {
        val normal = Song(42L, "Track", durationMs = 180_000L, musicSource = MusicSource.QQ_MUSIC)
        val direct = normal.copy(directPlaybackOnly = true)

        val policy = AutoSkipPolicy { true }
        policy.markFailed(normal)
        policy.learnShort(normal)
        assertTrue(policy.alreadyFailed(normal))
        assertTrue(policy.skips(normal))
        assertFalse(policy.alreadyFailed(direct))
        assertFalse(policy.skips(direct))

        policy.learnShort(direct)
        policy.reset()
        // reset() clears failures but learned short clips survive for their own routing.
        assertFalse(policy.alreadyFailed(normal))
        assertTrue(policy.skips(normal))
        assertTrue(policy.skips(direct))
    }
}
