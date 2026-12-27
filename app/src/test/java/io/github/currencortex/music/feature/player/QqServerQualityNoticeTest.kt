package io.github.currencortex.music.feature.player

import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.media.AudioStreamInfo
import io.github.currencortex.music.data.song.AudioSource
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A server source reports QQ tiers under its own names, which must not read as a fallback. */
class QqServerQualityNoticeTest {
    private fun notice(selected: AudioQuality, level: String, requested: String = selected.value) =
        shouldShowQqQualityFallbackNotice(true, selected, AudioStreamInfo.from(
            AudioSource("https://music.example.test/a", level, 0, 0, requestedLevel = requested)))

    @Test fun servedTierUnderItsServerNameIsNotAFallback() {
        assertFalse(notice(AudioQuality.QQ_MASTER, "master"))
        assertFalse(notice(AudioQuality.QQ_STUDIO, "atmos2"))
        assertFalse(notice(AudioQuality.QQ_SURROUND, "atmos"))
        assertFalse(notice(AudioQuality.EXHIGH, "ogg320"))
        assertFalse(notice(AudioQuality.STANDARD, "m4a"))
    }

    @Test fun higherServedAsEitherOggTierIsNotAFallback() {
        assertFalse(notice(AudioQuality.HIGHER, "ogg192"))
        assertFalse(notice(AudioQuality.HIGHER, "ogg320"))
    }

    @Test fun lowerTierUnderItsServerNameIsStillAFallback() {
        assertTrue(notice(AudioQuality.QQ_MASTER, "ogg320"))
        assertTrue(notice(AudioQuality.LOSSLESS, "m4a"))
    }

    @Test fun requestEchoedUnderItsServerNameStillReportsAFallback() {
        assertTrue(notice(AudioQuality.QQ_MASTER, "lossless", requested = "master"))
        assertFalse(notice(AudioQuality.QQ_MASTER, "master", requested = "master"))
    }

    @Test fun resultOfAnEarlierSelectionShowsNothing() {
        assertFalse(notice(AudioQuality.QQ_MASTER, "ogg320", requested = "exhigh"))
    }
}
