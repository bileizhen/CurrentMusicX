package io.github.currencortex.music.feature.lyrics.data

import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.SongExternalIds
import io.github.currencortex.music.feature.lyrics.model.LyricLine
import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import io.github.currencortex.music.feature.lyrics.model.LyricsErrorCode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Files

class LyricsRepositoryTest {
    @Test
    fun `qishui automatic lyrics read the matched cache after native and online misses`() = runBlocking {
        val root = Files.createTempDirectory("lyrics-repository-test").toFile()
        try {
            val song = Song(
                id = -42,
                name = "Qishui track",
                artists = "Artist",
                musicSource = MusicSource.QISHUI,
                externalIds = SongExternalIds(qishuiId = "7000000000000000042"),
            )
            val matched = MatchedLyricsCache(root.resolve("matched"))
            matched.write(song, SavedLyrics(
                document = LyricsDocument(lines = listOf(LyricLine(1_000, 2_000, "cached line"))),
                origin = LyricsOrigin("QQ 音乐", "qq_music", "cached-reference"),
            ))

            val calls = mutableListOf<String>()
            val native = LyricsProvider {
                calls += "native"
                LyricsProviderResult.Failure(LyricsErrorCode.NETWORK_ERROR, "offline")
            }
            val repository = LyricsRepository(
                ttml = LyricsProvider {
                    calls += "amll"
                    LyricsProviderResult.Failure(LyricsErrorCode.NO_LYRICS, "missing")
                },
                fallback = native,
                cache = LyricsCache(root.resolve("ttml")),
                selection = {
                    LyricsSelection(emptyList(), native, LyricsOrigin("自动匹配", "auto"), automatic = true)
                },
                autoMatch = {
                    calls += "match"
                    null
                },
                matchedCache = matched,
            )

            val result = repository.load(song)

            assertEquals(listOf("amll", "native", "match"), calls)
            assertEquals("cached line", result.document.lines.single().text)
            assertEquals("qq_music", result.origin?.provider)
            assertEquals(LyricsLoadChannel.CACHE, result.channel)
        } finally {
            root.deleteRecursively()
        }
    }
}
