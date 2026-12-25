package io.github.currencortex.music.feature.lyrics.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** `[offset:+ms]` makes lyrics appear sooner, `[offset:-ms]` later. */
class LrcOffsetTest {
    private fun starts(source: String) = LyricsParser.lrc(source).lines.map { it.startTimeMs }

    @Test fun positiveOffsetShowsLyricsSooner() {
        assertEquals(listOf(9_500L, 19_500L), starts("[offset:+500]\n[00:10.00]你好\n[00:20.00]世界"))
        assertEquals(listOf(9_500L), starts("[offset:500]\n[00:10.00]你好"))
    }

    @Test fun negativeOffsetShowsLyricsLater() {
        assertEquals(listOf(10_500L, 20_500L), starts("[offset:-500]\n[00:10.00]你好\n[00:20.00]世界"))
    }

    @Test fun wordTimesMoveWithTheirLine() {
        val line = LyricsParser.lrc("[offset:500]\n[00:10.00]<00:10.00>你<00:10.40>好<00:11.00>").lines.single()
        assertEquals(9_500L to 10_500L, line.startTimeMs to line.endTimeMs)
        assertEquals(listOf(9_500L to 9_900L, 9_900L to 10_500L), line.words.map { it.startTimeMs to it.endTimeMs })
    }

    @Test fun positiveOffsetNeverMovesALineBeforeZero() {
        val lines = LyricsParser.lrc("[offset:500]\n[00:00.20]<00:00.20>你<00:00.80>好<00:01.00>\n[00:10.00]世界").lines
        assertEquals(listOf(0L, 9_500L), lines.map { it.startTimeMs })
        assertEquals("你好", lines.first().text)
        assertTrue(lines.first().words.isEmpty())
    }

    @Test fun zeroAndExtremeOffsetsAreSafe() {
        assertEquals(listOf(10_000L), starts("[offset:0]\n[00:10.00]你好"))
        assertEquals(listOf(0L), starts("[offset:${Long.MAX_VALUE}]\n[00:10.00]你好"))
        assertEquals(listOf(7L * 24 * 60 * 60 * 1000), starts("[offset:${Long.MIN_VALUE}]\n[00:10.00]你好"))
    }
}
