package io.github.currencortex.music.core.download

import io.github.currencortex.music.data.settings.MusicSettings
import io.github.currencortex.music.data.song.AudioSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun `downloaded song record infers level from quality label and file extension`() {
        val flacFromLabel = DownloadedSongRecord(
            uri = "content://media/external/downloads/10",
            name = "暧昧 - 薛之谦 [471385043].flac",
            qualityLabel = "无损",
        )
        assertEquals("lossless", flacFromLabel.inferredLevel())
        assertEquals("flac", flacFromLabel.inferredFormat())
        assertEquals("无损", flacFromLabel.toAudioSource().qualityLabel)

        val flacFromFolderScan = DownloadedSongRecord(
            uri = "content://media/external/downloads/11",
            name = "暧昧 - 薛之谦 [471385043].flac",
        )
        assertEquals("lossless", flacFromFolderScan.inferredLevel())

        val mp3UnknownQuality = DownloadedSongRecord(
            uri = "content://media/external/downloads/12",
            name = "测试 [123].mp3",
        )
        assertEquals("", mp3UnknownQuality.inferredLevel())
        assertEquals("local", mp3UnknownQuality.toAudioSource().level)
        assertEquals("已下载", mp3UnknownQuality.toAudioSource().qualityLabel)
    }

    @Test
    fun `companion lyrics and cover files default to off`() {
        val options = SongDownloadOptions()
        assertFalse(options.lyricsFile)
        assertFalse(options.coverFile)

        val settings = MusicSettings()
        assertFalse(settings.downloadLyricsFile)
        assertFalse(settings.downloadCoverFile)
    }
}
