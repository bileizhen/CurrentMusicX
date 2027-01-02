package io.github.currencortex.music.feature.mv

import io.github.currencortex.music.data.song.MusicSource
import org.junit.Test
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.settings.MusicSettings
import io.github.currencortex.music.core.media.PlaybackNetworkKind
import org.junit.Assert.assertEquals

class MvSourceQualityTest {
    @Test fun qqTries4kBefore1080() {
        assertEquals(listOf(2160, 1080, 720, 480, 360), mvQualityLadder(MusicSource.QQ_MUSIC, 2160))
    }

    @Test fun neteaseDoesNotAskUnsupported4k() {
        assertEquals(listOf(1080, 720, 480, 240), mvQualityLadder(MusicSource.NETEASE, 1080))
    }

    @Test fun preferredQualityIsTriedFirstWithoutDuplicates() {
        assertEquals(listOf(720, 480, 360), mvQualityLadder(MusicSource.QQ_MUSIC, 720))
    }

    @Test fun cleanOfficialHighQualityWins() {
        val selected = chooseBestMvSource(listOf(
            MvSourceCandidate(MusicSource.QQ_MUSIC, 1080, "https://cdn.test/video?watermark=1", height = 1080),
            MvSourceCandidate(MusicSource.NETEASE, 1080, "https://cdn.test/clean.mp4", height = 1080),
        ))
        assertEquals("https://cdn.test/clean.mp4", selected?.url)
    }

    @Test fun separateNetworkLimits() {
        val settings = MusicSettings(mvMobileQuality = 480, mvWirelessQuality = 2160)
        assertEquals(480, settings.mvQualityFor(PlaybackNetworkKind.UNKNOWN))
        assertEquals(480, settings.mvQualityFor(PlaybackNetworkKind.MOBILE))
        assertEquals(2160, settings.mvQualityFor(PlaybackNetworkKind.WIRELESS))
        assertEquals(1080, mvQualityLadder(MusicSource.KUGOU, 2160).first())
    }

    @Test fun excludesVersionsAndDifferentPerformers() {
        val song = Song(1, "Test", "Singer", durationMs = 200000)
        assertEquals(true, song.matchesMvTrack(song.copy(name = " TEST ")))
        assertEquals(false, song.matchesMvTrack(song.copy(name = "Test (Live)")))
        assertEquals(false, song.matchesMvTrack(song.copy(artists = "Other")))
        assertEquals(false, song.matchesMvTrack(song.copy(durationMs = 230000)))
    }

    @Test fun measuredSizeBeatsInflatedQualityLabel() {
        val low = MvSourceCandidate(MusicSource.QQ_MUSIC, 2160, "https://test/1", 480)
        val high = MvSourceCandidate(MusicSource.KUGOU, 720, "https://test/2?wm=0", 720)
        assertEquals(high, chooseBestMvSource(listOf(low, high)))
    }

    @Test fun persistentCornerRequiresChangingScene() {
        val frames = List(3) { frame -> IntArray(96 * 96) { frame * 40 shl 8 } }
        assertEquals(false, persistentCorner(frames, 96))
        frames.forEach { pixels -> for (i in 1..10) pixels[i * 96 + 6] = 0xffffff }
        assertEquals(true, persistentCorner(frames, 96))
        assertEquals(false, persistentCorner(List(3) { frames.first() }, 96))
    }

    @Test fun lowCapCannotRequestHigherQqTier() {
        assertEquals(emptyList<Int>(), mvQualityLadder(MusicSource.QQ_MUSIC, 240))
        assertEquals(listOf(240), mvQualityLadder(MusicSource.NETEASE, 240))
    }

    @Test fun cropFindsBarsBeyondThePreviousQuarterFrameLimit() {
        val frame = IntArray(96 * 96) { if (it / 96 in 31..64) 0xaaaaaa else 0 }
        val bars = detectMvBlackBars(frame, 96, 96)
        assertEquals(31, (bars?.vertical?.times(96))?.toInt())
    }

    @Test fun textureProbeCoversTheLastBlackRow() {
        val pixels = IntArray(1600) { if (it / 40 in 10..29) 0x99aaff else 0 }
        val bars = requireNotNull(detectMvBlackBars(pixels, 40, 40))
        assertEquals(true, bars.vertical in .25f.. .26f)
        assertEquals(null, detectMvBlackBars(IntArray(1600) { 0x171717 }, 40, 40))
    }

    @Test fun cropRequiresStableBordersAndRejectsBlackScenes() {
        val frame = IntArray(96 * 96) { if (it / 96 in 12..83) 0xaaaaaa else 0 }
        val bars = detectMvBlackBars(frame, 96, 96)
        val consensus = MvBlackBarConsensus()
        assertEquals(null, consensus.add(bars))
        assertEquals(null, consensus.add(bars))
        assertEquals(true, (consensus.add(bars)?.vertical ?: 0f) > .1f)
        assertEquals(null, detectMvBlackBars(IntArray(96 * 96), 96, 96))
    }
}
