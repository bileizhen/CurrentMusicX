package io.github.currencortex.music.core.download

import io.github.currencortex.music.data.song.AudioSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SongDownloadEngineTest {
    @Test
    fun `preview source is rejected before download starts`() {
        val error = assertThrows(IllegalStateException::class.java) {
            requireDownloadableSource(AudioSource(
                url = "https://example.test/preview.m4a",
                level = "standard",
                sampleRate = 0,
                channelCount = 0,
                preview = true,
                clipStartMs = 30_000,
            ))
        }

        assertEquals("当前音源仅提供试听片段，暂不支持下载", error.message)
    }
}
