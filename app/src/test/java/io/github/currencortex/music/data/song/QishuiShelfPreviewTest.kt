package io.github.currencortex.music.data.song

import io.github.currencortex.music.core.network.ApiClient
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class QishuiShelfPreviewTest {
    private val repository = MusicRepository(ApiClient({ "https://unused.invalid" }, { null }, {}))
    private val song = Song(1, "Fixture", durationMs = 180_000, musicSource = MusicSource.QISHUI)

    @Test fun shortPreviewUsesStreamCoordinatesInsteadOfFullSongCoordinates() = runBlocking {
        val source = AudioSource("https://unused.invalid/preview", "standard", 0, 0,
            durationMs = 15_000, preview = true, clipStartMs = 60_000)
        val clip = repository.previewClip(song, source)
        assertEquals(0L, clip.startMs)
        assertEquals(15_000L, clip.endMs)
    }

    @Test fun fullSourceKeepsTheSongSampleRange() = runBlocking {
        val source = AudioSource("https://unused.invalid/full", "standard", 0, 0,
            durationMs = 180_000)
        val clip = repository.previewClip(song, source)
        assertEquals(songPreviewClip(emptyList(), song.durationMs), clip)
    }

    @Test fun previewCanUseExpectedStreamDuration() = runBlocking {
        val source = AudioSource("https://unused.invalid/preview", "standard", 0, 0,
            expectedDurationMs = 10_000, preview = true, clipStartMs = 60_000)
        val clip = repository.previewClip(song, source)
        assertEquals(0L, clip.startMs)
        assertEquals(10_000L, clip.endMs)
    }
}
