package io.github.currencortex.music.feature.lyrics.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** One word outside its line must cost only that line its word timing, not the whole file. */
class LyricsFileWordRangeTest {
    @Test fun krcKeepsOtherLinesWhenOneWordOverrunsItsLine() {
        val lines = LyricsFileCodec.decode(
            "[1000,500]<0,300,0>你<300,260,0>好\n[3000,500]<0,250,0>世<250,250,0>界".toByteArray(),
            "song.krc").document.lines
        assertEquals(listOf("你好", "世界"), lines.map { it.text })
        assertEquals(listOf(0, 2), lines.map { it.words.size })
        assertEquals(1_500L, lines.first().endTimeMs)
    }

    @Test fun yrcKeepsOtherLinesWhenOneWordStartsBeforeItsLine() {
        val lines = LyricsFileCodec.decode(
            "[1000,500](990,300,0)你(1300,200,0)好\n[3000,500](3000,250,0)世(3250,250,0)界".toByteArray(),
            "song.yrc").document.lines
        assertEquals(listOf("你好", "世界"), lines.map { it.text })
        assertEquals(listOf(0, 2), lines.map { it.words.size })
    }
}
