package io.github.currencortex.music.feature.lyrics.parser

import org.junit.Assert.assertEquals
import org.junit.Test

/** YRC timing tags and lyric text both use ASCII parentheses; only the tags are syntax. */
class YrcParenthesesTest {
    private fun line(source: String) = LyricsParser.yrc(source).lines.single()

    @Test fun parenthesizedWordKeepsItsTextAndTiming() {
        val line = line("[16180,900](16180,350,0)(Oh) (16530,300,0)baby")
        assertEquals("(Oh) baby", line.text)
        assertEquals(listOf("(Oh) ", "baby"), line.words.map { it.text })
        assertEquals(listOf(16_180L to 16_530L, 16_530L to 16_830L), line.words.map { it.startTimeMs to it.endTimeMs })
    }

    @Test fun parenthesesSplitAcrossWordsSurvive() {
        val line = line("[1000,900](1000,300,0)Hello (1300,300,0)(feat. (1600,300,0)A)")
        assertEquals("Hello (feat. A)", line.text)
        assertEquals(listOf("Hello ", "(feat. ", "A)"), line.words.map { it.text })
    }

    @Test fun lineMadeOnlyOfParenthesizedWordsIsNotDropped() {
        assertEquals("(Yeah)", line("[1000,300](1000,300,0)(Yeah)").text)
    }

    @Test fun plainWordsAndEmptyTokensAreUnchanged() {
        val line = line("[1000,900](1000,300,0)你(1300,300,0)(1600,300,0)好")
        assertEquals("你好", line.text)
        assertEquals(listOf("你" to 0, "好" to 1), line.words.map { it.text to it.startOffset })
    }
}
