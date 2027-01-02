package io.github.currencortex.music.feature.mv

import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.feature.player.PlayerMvSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class MvRaceTest {
    private val sources = listOf(MusicSource.NETEASE, MusicSource.QQ_MUSIC)
    private fun stream(source: MusicSource, tier: Int) =
        PlayerMvSource("https://example.test/$source", "").copy(rendition = MvRendition(source, "1", tier))

    @Test fun playsBeforeSlowProviderFinishes() = runTest {
        val times = mutableListOf<Long>()
        raceMvSources(sources, 720, null, {
            times.add(testScheduler.currentTime)
            assertEquals(sources.first(), it.first().rendition?.source)
        }) {
            delay(if (it == sources.first()) 100 else 3000)
            stream(it, 720)
        }
        assertEquals(listOf(100L, 3000L), times)
    }

    @Test fun higherTierWithinGracePeriodWins() = runTest {
        raceMvSources(sources, 1080, null, {
            assertEquals(1080, it.first().rendition?.quality)
        }) {
            if (it == sources.first()) stream(it, 480) else { delay(120); stream(it, 1080) }
        }
    }

    @Test fun preferredSourceWinsEvenIfSlower() = runTest {
        raceMvSources(sources, 1080, sources.last(), {
            assertEquals(sources.last(), it.first().rendition?.source)
        }) {
            if (it == sources.last()) delay(450)
            stream(it, 1080)
        }
    }
}
