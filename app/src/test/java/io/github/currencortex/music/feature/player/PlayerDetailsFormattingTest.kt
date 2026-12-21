package io.github.currencortex.music.feature.player

import io.github.currencortex.music.core.media.AudioStreamInfo
import io.github.currencortex.music.core.media.engine.AudioDiagnosticsSnapshot
import io.github.currencortex.music.core.media.engine.AudioPcmFormat
import io.github.currencortex.music.core.media.engine.BitPerfectEvidence
import io.github.currencortex.music.data.settings.AudioProvider
import io.github.currencortex.music.data.song.EmbyTrackRef
import io.github.currencortex.music.data.song.KugouTrackRef
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.NavidromeTrackRef
import io.github.currencortex.music.data.song.QishuiTrackRef
import io.github.currencortex.music.data.song.QqMusicTrackRef
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.SongExternalIds
import io.github.currencortex.music.feature.lyrics.model.LyricLine
import io.github.currencortex.music.feature.lyrics.model.LyricWord
import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import io.github.currencortex.music.feature.lyrics.model.LyricsMetadata
import io.github.currencortex.music.feature.lyrics.model.displayFormatLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerDetailsFormattingTest {

    @Test
    fun `audio codec badge prefers real media3 mime and falls back cleanly`() {
        assertEquals("MP3", formatAudioCodecBadge("audio/mpeg", "flac"))
        assertEquals("FLAC", formatAudioCodecBadge("audio/flac", ""))
        assertEquals("AAC", formatAudioCodecBadge("audio/mp4a-latm", "m4a"))
        assertEquals("OGG", formatAudioCodecBadge("audio/vorbis", null))
        assertEquals("OPUS", formatAudioCodecBadge("audio/opus", null))
        assertEquals("ATMOS", formatAudioCodecBadge("audio/eac3-joc", "eac3"))
        assertEquals("FLAC", formatAudioCodecBadge(null, "flac"))
        assertEquals("DD+", formatAudioCodecBadge(null, "ec3"))
        assertEquals("ATMOS", formatAudioCodecBadge(null, "atmos"))
        assertEquals("AC-3", formatAudioCodecBadge(null, "ac3"))
        assertEquals("AC-4", formatAudioCodecBadge(null, "ac4"))
        assertNull(formatAudioCodecBadge(null, ""))
    }

    @Test
    fun `sample rate and bitrate formatting handle standard and high-res values`() {
        assertEquals("44.1", formatSampleRateKhz(44_100))
        assertEquals("48", formatSampleRateKhz(48_000))
        assertEquals("96", formatSampleRateKhz(96_000))
        assertEquals("176.4", formatSampleRateKhz(176_400))
        assertEquals("192", formatSampleRateKhz(192_000))
        assertNull(formatSampleRateKhz(0))
        assertNull(formatSampleRateKhz(null))

        assertEquals("320", formatBitrateKbps(320_000L))
        assertEquals("320", formatBitrateKbps(320L))
        assertEquals("999", formatBitrateKbps(999L))
        assertEquals("1411", formatBitrateKbps(1_411_200L))
        // Estimate from size & duration when explicit bitrate is absent
        assertEquals("320", formatBitrateKbps(0L, fileSizeBytes = 8_000_000L, durationMs = 200_000L))
        assertNull(formatBitrateKbps(0L, fileSizeBytes = 0L, durationMs = 200_000L))
    }

    @Test
    fun `channel decoder and output formatting stay honest`() {
        assertEquals("单声道", formatChannelLabel(1))
        assertEquals("立体声", formatChannelLabel(2))
        assertEquals("5.1 声道", formatChannelLabel(6))
        assertEquals("7.1 声道", formatChannelLabel(8))
        assertEquals("7.1.4 声道", formatChannelLabel(12))
        assertEquals("9.1.6 声道", formatChannelLabel(16))
        assertNull(formatChannelLabel(0))

        assertEquals("软解 · c2.android.mp3.decoder", formatDecoderOutput("c2.android.mp3.decoder", false))
        assertEquals("硬解 · c2.qti.flac.decoder", formatDecoderOutput("c2.qti.flac.decoder", true))
        assertEquals("custom.decoder", formatDecoderOutput("custom.decoder", null))
        assertNull(formatDecoderOutput("", false))

        val usbSnapshot = AudioDiagnosticsSnapshot(
            backend = "USB",
            output = AudioPcmFormat(sampleRate = 96_000, encoding = 21, channels = 2),
            device = "FiiO KA13",
            bitPerfect = BitPerfectEvidence.USB_HOST_BIT_EXACT,
        )
        assertEquals("USB 逐位直出 · 96 kHz / 24 bit · FiiO KA13", formatAudioOutputSummary(usbSnapshot))
    }

    @Test
    fun `platform song ids match each music source accurately`() {
        assertEquals(
            "7068138081588611073",
            songPlatformId(
                Song(
                    id = -1,
                    name = "红色高跟鞋",
                    musicSource = MusicSource.QISHUI,
                    qishui = QishuiTrackRef(id = "7068138081588611073"),
                )
            ),
        )
        assertEquals(
            "001ABC",
            songPlatformId(
                Song(
                    id = 2,
                    name = "QQ Song",
                    musicSource = MusicSource.QQ_MUSIC,
                    qqMusic = QqMusicTrackRef(mid = "001ABC"),
                )
            ),
        )
        assertEquals(
            "055a804b8a3ccc",
            songPlatformId(
                Song(
                    id = 3,
                    name = "Kugou Song",
                    musicSource = MusicSource.KUGOU,
                    kugou = KugouTrackRef(hash = "055a804b8a3ccc"),
                )
            ),
        )
        assertEquals(
            "186016",
            songPlatformId(
                Song(
                    id = 186016,
                    name = "Netease Song",
                    musicSource = MusicSource.NETEASE,
                    externalIds = SongExternalIds(neteaseId = "186016"),
                )
            ),
        )
        assertEquals("nav-1", songPlatformId(Song(1, "Nav", musicSource = MusicSource.NAVIDROME, navidrome = NavidromeTrackRef("nav-1", "id"))))
        assertEquals("emby-9", songPlatformId(Song(1, "Emby", musicSource = MusicSource.EMBY, emby = EmbyTrackRef("emby-9", "id"))))
        assertNull(songPlatformId(Song(99, "Local", musicSource = MusicSource.LOCAL, localUri = "content://media/1")))
    }

    @Test
    fun `resolve channel and stream status reflect download cache lx matched and direct`() {
        val song = Song(1, "Track", musicSource = MusicSource.QISHUI)
        assertEquals(
            "跨平台换源",
            formatResolveChannel(song, AudioStreamInfo("极高音质", matched = true), resolving = false),
        )
        assertEquals(
            "落雪音源",
            formatResolveChannel(song, AudioStreamInfo("极高音质", lxSourceId = "abc"), resolving = false),
        )
        assertEquals(
            "本地已下载",
            formatResolveChannel(song, AudioStreamInfo("无损", fromDownload = true), resolving = false),
        )
        assertEquals(
            "平台直连",
            formatResolveChannel(song, AudioStreamInfo("无损", provider = AudioProvider.NETEASE), resolving = false),
        )
        assertEquals("酷狗音乐", formatMatchPlatform("kugou"))
        assertEquals("QQ 音乐", formatMatchPlatform("tx"))
        assertEquals("本地缓存流", formatStreamStatusLabel(song, AudioStreamInfo("无损", fromCache = true), resolving = false, audioFullyCached = false))
        assertEquals("实时音频流", formatStreamStatusLabel(song, AudioStreamInfo("极高音质"), resolving = false, audioFullyCached = false))
    }

    @Test
    fun `lyrics display format label uses explicit metadata and falls back sensibly`() {
        val ttmlDoc = LyricsDocument(
            lines = listOf(LyricLine(0, 1000, "hello")),
            metadata = LyricsMetadata(source = "AMLL TTML DB", format = "TTML"),
        )
        assertEquals("TTML", ttmlDoc.displayFormatLabel())

        val legacyYrcDoc = LyricsDocument(
            lines = listOf(LyricLine(0, 1000, "hi", words = listOf(LyricWord("hi", 0, 1000, 0, 2)))),
            metadata = LyricsMetadata(source = "ncm:yrc"),
        )
        assertEquals("YRC", legacyYrcDoc.displayFormatLabel())

        val legacyLrcDoc = LyricsDocument(
            lines = listOf(LyricLine(0, 1000, "plain")),
            metadata = LyricsMetadata(source = "CurrentMusic"),
        )
        assertEquals("LRC", legacyLrcDoc.displayFormatLabel())
    }
}
