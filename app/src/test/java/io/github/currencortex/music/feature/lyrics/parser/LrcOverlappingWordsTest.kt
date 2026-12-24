package io.github.currencortex.music.feature.lyrics.parser

import io.github.currencortex.music.feature.lyrics.data.LyricsFileCodec
import io.github.currencortex.music.feature.lyrics.model.LyricLine
import io.github.currencortex.music.feature.lyrics.model.LyricWord
import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** `<end><start>` between two words may step back when the next word begins before the last one ends. */
class LrcOverlappingWordsTest {
    private fun line(source: String) = LrcParser.parse(source).lines.first()
    private fun LyricLine.cues() = words.map { Triple(it.text, it.startTimeMs, it.endTimeMs) }

    @Test fun keepsWordsThatOverlapTheNextWord() {
        val line = line("[00:01.000]<00:01.000>你<00:01.600><00:01.500>好<00:02.000>")
        assertEquals("你好", line.text)
        assertEquals(listOf(Triple("你", 1_000L, 1_600L), Triple("好", 1_500L, 2_000L)), line.cues())
        assertEquals(2_000L, line.endTimeMs)
    }

    @Test fun keepsOverlappingWordsSeparatedBySpace() {
        val line = line("[00:01.000]<00:01.000>hello<00:01.600> <00:01.500>world<00:02.000>")
        assertEquals("hello world", line.text)
        assertEquals(listOf(Triple("hello", 1_000L, 1_600L), Triple("world", 1_500L, 2_000L)), line.cues())
    }

    @Test fun exportedOverlappingWordsSurviveReimport() {
        val words = listOf(LyricWord("你", 1_000, 1_600, 0, 1), LyricWord("好", 1_500, 2_000, 1, 2))
        val source = LyricsFileCodec.encodeLrc(LyricsDocument(listOf(LyricLine(1_000, 2_000, "你好", words))))
        assertEquals(words, LyricsFileCodec.decode(source.toByteArray(), "song.lrc").document.lines.single().words)
    }

    @Test fun keepsContiguousAndSeparatedWords() {
        assertEquals(listOf(Triple("你", 1_000L, 1_500L), Triple("好", 1_500L, 2_000L)),
            line("[00:01.000]<00:01.000>你<00:01.500>好<00:02.000>").cues())
        assertEquals(listOf(Triple("你", 1_000L, 1_400L), Triple("好", 1_500L, 2_000L)),
            line("[00:01.000]<00:01.000>你<00:01.400><00:01.500>好<00:02.000>").cues())
    }

    @Test fun stillRejectsWordsThatRunBackwards() {
        listOf(
            // The second word would start before the first one.
            "[00:01.000]<00:01.200>你<00:01.600><00:01.100>好<00:02.000>",
            // A word ends before it starts.
            "[00:01.000]<00:01.500>你<00:01.200>好<00:02.000>",
            // Two leading stamps step back with no word between them.
            "[00:01.000]<00:01.600><00:01.500>你<00:02.000>",
        ).forEach { source ->
            val line = line(source)
            assertTrue(source, line.words.isEmpty())
            assertTrue(source, line.text.startsWith("你"))
        }
    }
}
