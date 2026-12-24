package io.github.currencortex.music.feature.lyrics.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Base64

/** Blank timed rows must neither be shown nor shift the translation and romanization tracks. */
class KrcBlankRowTest {
    private fun decode(blankRow: String) = LyricsFileCodec.decode(
        ("[language:$language]\n[1000,500]<0,500,0>你好\n$blankRow\n[3000,500]<0,500,0>世界").toByteArray(),
        "song.krc").document.lines

    @Test fun untaggedBlankRowKeepsAuxiliaryTracksAligned() = assertAligned("[2000,500]")

    @Test fun taggedBlankRowIsHiddenAndKeepsAuxiliaryTracksAligned() = assertAligned("[2000,500]<0,500,0>")

    @Test fun whitespaceTaggedBlankRowIsHiddenAndKeepsAuxiliaryTracksAligned() =
        assertAligned("[2000,500]<0,250,0> <250,250,0>")

    @Test fun zeroLengthWordsDoNotLeakTimingTags() {
        val lines = LyricsFileCodec.decode(
            "[1000,500]<0,0,0>你<0,0,0>好\n[3000,500]<0,500,0>世界".toByteArray(), "song.krc").document.lines
        assertEquals(listOf("你好", "世界"), lines.map { it.text })
        assertEquals(listOf(0, 1), lines.map { it.words.size })
    }

    private fun assertAligned(blankRow: String) {
        val lines = decode(blankRow)
        assertEquals(listOf("你好", "世界"), lines.map { it.text })
        assertEquals(listOf("hello", "world"), lines.map { it.translation })
        assertEquals(listOf("ni hao", "shi jie"), lines.map { it.romanization })
    }

    private companion object {
        // The translation track (type 1) carries an entry for the blank row; the romanization track (type 0) does not.
        val language: String = Base64.getEncoder().encodeToString(
            """{"content":[{"type":0,"lyricContent":[["ni ","hao"],["shi ","jie"]]},{"type":1,"lyricContent":[["hello"],[""],["world"]]}],"version":1}"""
                .toByteArray())
    }
}
