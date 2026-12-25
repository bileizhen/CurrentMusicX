package io.github.currencortex.music.feature.lyrics.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** QQ Music does not escape quotes in LyricContent; a quoted lyric must not end the attribute early. */
class QrcUnescapedQuotesTest {
    private fun lines(source: String) = LyricsFileCodec.decode(source.toByteArray(), "song.qrc").document.lines

    private fun wrap(content: String, before: String = "LyricType=\"1\" ", after: String = "") =
        "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<QrcInfos>\n<LyricInfo LyricCount=\"1\">\n" +
            "<Lyric_1 ${before}LyricContent=\"$content\"$after/>\n</LyricInfo>\n</QrcInfos>"

    @Test fun quotedLyricDoesNotCutOffTheRest() {
        val lines = lines(wrap("[ti:Song]\n[1000,500]你(1000,250)好(1250,250)\n" +
            "[2000,600]\"(2000,100)Hi(2100,300)\"(2400,200)\n[3000,500]世(3000,250)界(3250,250)\n"))
        assertEquals(listOf("你好", "\"Hi\"", "世界"), lines.map { it.text })
        assertEquals(listOf(2, 3, 2), lines.map { it.words.size })
    }

    @Test fun quoteInTheTitleTagDoesNotHideTheLyrics() {
        val lines = lines(wrap("[ti:\"Heroes\"]\n[1000,500]你(1000,250)好(1250,250)\n"))
        assertEquals(listOf("你好"), lines.map { it.text })
        assertEquals(2, lines.single().words.size)
    }

    @Test fun quoteEndingTheLastLyricIsKept() {
        val lines = lines(wrap("[1000,500]\"你(1000,250)好\"(1250,250)"))
        assertEquals(listOf("\"你好\""), lines.map { it.text })
    }

    @Test fun contentStillEndsBeforeAnotherAttribute() {
        val lines = lines(wrap("[1000,500]你(1000,250)好(1250,250)", before = "", after = " LyricType=\"1\""))
        assertEquals(listOf("你好"), lines.map { it.text })
    }

    @Test fun escapedAndSingleQuotedContentStillWork() {
        assertEquals(listOf("\"你好\""), lines(wrap("[1000,500]&quot;你(1000,250)好&quot;(1250,250)")).map { it.text })
        assertEquals(listOf("你好"), lines("<Lyric_1 LyricContent='[1000,500]你(1000,250)好(1250,250)'/>").map { it.text })
    }
}
