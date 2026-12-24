package io.github.currencortex.music.feature.lyrics.parser

import io.github.currencortex.music.feature.lyrics.data.LyricsFileCodec
import io.github.currencortex.music.feature.lyrics.model.LyricLine
import io.github.currencortex.music.feature.lyrics.model.LyricWord
import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A word whose start equals its end, usually punctuation, must not cost the whole line its word timing. */
class LrcZeroLengthWordsTest {
    private fun line(source: String) = LrcParser.parse(source).lines.first()
    private fun LyricLine.cues() = words.map { Triple(it.text, it.startTimeMs, it.endTimeMs) }

    @Test fun punctuationJoinsThePreviousWord() {
        val line = line("[00:01.000]<00:01.000>你<00:01.500>，<00:01.500>好<00:02.000>")
        assertEquals("你，好", line.text)
        assertEquals(listOf(Triple("你，", 1_000L, 1_500L), Triple("好", 1_500L, 2_000L)), line.cues())
    }

    @Test fun trailingPunctuationJoinsTheLastWord() {
        val line = line("[00:01.000]<00:01.000>你<00:01.500><00:01.500>好<00:02.000><00:02.000>！<00:02.000>")
        assertEquals("你好！", line.text)
        assertEquals(listOf(Triple("你", 1_000L, 1_500L), Triple("好！", 1_500L, 2_000L)), line.cues())
    }

    @Test fun openingPunctuationJoinsTheNextWord() {
        val line = line("[00:01.000]<00:01.000>“<00:01.000>你<00:01.500>好<00:02.000>")
        assertEquals("“你好", line.text)
        assertEquals(listOf(Triple("“你", 1_000L, 1_500L), Triple("好", 1_500L, 2_000L)), line.cues())
    }

    @Test fun openingZeroLengthWordsCrossExplicitStartTags() {
        val single = line("[00:01.000]<00:01.000>“<00:01.000><00:01.500>你<00:02.000>")
        assertEquals("“你", single.text)
        assertEquals(listOf(Triple("“你", 1_500L, 2_000L)), single.cues())

        val multiple = line("[00:01.000]<00:01.000>（<00:01.000><00:01.200>“<00:01.200><00:01.500>你<00:02.000>")
        assertEquals("（“你", multiple.text)
        assertEquals(listOf(Triple("（“你", 1_500L, 2_000L)), multiple.cues())
    }

    @Test fun wordAfterASpaceJoinsTheNextWord() {
        val line = line("[00:01.000]<00:01.000>hello<00:01.500> <00:01.500>(<00:01.500>world<00:02.000>")
        assertEquals("hello (world", line.text)
        assertEquals(listOf(Triple("hello", 1_000L, 1_500L), Triple("(world", 1_500L, 2_000L)), line.cues())

        val withGap = line("[00:01.000]<00:01.000>hello<00:01.500> <00:01.500>(<00:01.500><00:01.800>world<00:02.000>")
        assertEquals("hello (world", withGap.text)
        assertEquals(listOf(Triple("hello", 1_000L, 1_500L), Triple("(world", 1_800L, 2_000L)), withGap.cues())
    }

    @Test fun exportedZeroLengthWordKeepsTheOtherWords() {
        val words = listOf(LyricWord("你", 1_000, 1_500, 0, 1), LyricWord("，", 1_500, 1_500, 1, 2),
            LyricWord("好", 1_500, 2_000, 2, 3))
        val source = LyricsFileCodec.encodeLrc(LyricsDocument(listOf(LyricLine(1_000, 2_000, "你，好", words))))
        val line = LyricsFileCodec.decode(source.toByteArray(), "song.lrc").document.lines.single()
        assertEquals(listOf(Triple("你，", 1_000L, 1_500L), Triple("好", 1_500L, 2_000L)), line.cues())

        val leadingGapWords = listOf(LyricWord("“", 1_000, 1_000, 0, 1), LyricWord("你", 1_500, 2_000, 1, 2))
        val leadingGapSource = LyricsFileCodec.encodeLrc(LyricsDocument(listOf(LyricLine(1_000, 2_000, "“你", leadingGapWords))))
        val leadingGapLine = LyricsFileCodec.decode(leadingGapSource.toByteArray(), "song.lrc").document.lines.single()
        assertEquals(listOf(Triple("“你", 1_500L, 2_000L)), leadingGapLine.cues())
    }

    @Test fun stillRejectsBackwardsOrUntimedWords() {
        listOf(
            // A word ends before it starts.
            "[00:01.000]<00:01.500>你<00:01.200>好<00:02.000>",
            // Nothing in the line has a duration.
            "[00:01.000]<00:01.000>你<00:01.000>好<00:01.000>",
            // Zero-length words at different start times must not gain fabricated durations.
            "[00:01.000]<00:01.000>你<00:01.000><00:01.500>好<00:01.500>",
            // A trailing closing stamp must not fabricate a duration for a zero-length word.
            "[00:01.000]<00:01.000>你好<00:01.000><00:02.000>",
            // A pending zero-length word cannot be followed by a backwards start stamp.
            "[00:01.000]<00:01.500>你<00:01.500><00:01.200>好<00:02.000>",
            // The word starts before its line.
            "[00:01.000]<00:00.500>你<00:00.500>好<00:02.000>",
        ).forEach { source ->
            val line = line(source)
            assertTrue(source, line.words.isEmpty())
            assertEquals(source, "你好", line.text)
        }

        val trailingDetached = line("[00:01.000]<00:01.000>hello<00:01.500> <00:01.500>!<00:01.500><00:02.000>")
        assertTrue(trailingDetached.words.isEmpty())
        assertEquals("hello !", trailingDetached.text)
    }

    @Test fun timedInlineTranslationDoesNotGiveDurationToZeroLengthWords() {
        listOf(
            "[00:01.000]<00:01.000>你<00:01.000>[tr]hello[/tr]<00:02.000>" to "你",
            "[00:01.000]<00:01.000>你<00:01.000>[tr]hel<00:01.500>lo[/tr]<00:02.000>" to "你",
            "[00:01.000]<00:01.000>[tr]hello[/tr]<00:01.500>你<00:01.500>" to "你",
            "[00:01.000]<00:01.000>你<00:01.000> [tr]hello[/tr]<00:01.500>好<00:01.500>" to "你 好",
        ).forEach { (source, expectedText) ->
            val doc = LrcParser.parse(source)
            val line = doc.lines.single()
            assertEquals(source, "LRC", doc.metadata.format)
            assertEquals(source, expectedText, line.text)
            assertEquals(source, "hello", line.translation)
            assertTrue(source, line.words.isEmpty())
        }
    }

    @Test fun zeroLengthWordSkipsTimedInlineTranslationToJoinRealWord() {
        listOf(
            "[00:01.000]<00:01.000>“<00:01.000>[tr]hello[/tr]<00:01.500>你<00:02.000>",
            "[00:01.000]<00:01.000>[tr]hello[/tr]<00:01.500>“<00:01.500>你<00:02.000>",
        ).forEach { source ->
            val doc = LrcParser.parse(source)
            val line = doc.lines.single()
            assertEquals(source, "ELRC", doc.metadata.format)
            assertEquals(source, "“你", line.text)
            assertEquals(source, "hello", line.translation)
            assertEquals(source, listOf(Triple("“你", 1_500L, 2_000L)), line.cues())
        }
    }

    @Test fun manyAdjacentZeroLengthWordsMergeInLinearTime() {
        val count = 20_000
        val source = buildString(count * 12 + 32) {
            append("[00:01.000]<00:01.000>a<00:01.500>")
            repeat(count) { append("b<00:01.500>") }
        }
        val line = line(source)
        val expected = "a" + "b".repeat(count)
        assertEquals(expected, line.text)
        assertEquals(listOf(Triple(expected, 1_000L, 1_500L)), line.cues())
        assertEquals(0, line.words.single().startOffset)
        assertEquals(expected.length, line.words.single().endOffset)
    }
}
