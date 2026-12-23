package io.github.currencortex.music.feature.lyrics.data

import io.github.currencortex.music.feature.lyrics.parser.LyricsParser
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Base64

/** Providers mark untranslated lines with "//"; it must not be shown under the lyric. */
class TranslationPlaceholderTest {
    @Test fun lrcTranslationPlaceholderIsNotShown() {
        val lines = LyricsParser.parse(buildJsonObject {
            put("lrc", "[00:01.00]Oh oh\n[00:03.00]Hello\n[00:05.00]Bye")
            put("tlyric", "[00:01.00]//\n[00:03.00]你好\n[00:05.00]和//或")
        }).lines
        assertEquals(listOf("", "你好", "和//或"), lines.map { it.translation })
        assertEquals(listOf("Oh oh", "Hello", "Bye"), lines.map { it.text })
    }

    @Test fun krcTranslationPlaceholderIsNotShownAndKeepsAlignment() {
        val language = Base64.getEncoder().encodeToString(
            """{"content":[{"type":1,"lyricContent":[["//"],["你好"]]}],"version":1}""".toByteArray())
        val source = "[language:$language]\n[1000,500]<0,500,0>Oh\n[3000,500]<0,500,0>Hello"
        val lines = LyricsFileCodec.decode(source.toByteArray(), "song.krc").document.lines
        assertEquals(listOf("", "你好"), lines.map { it.translation })
    }
}
