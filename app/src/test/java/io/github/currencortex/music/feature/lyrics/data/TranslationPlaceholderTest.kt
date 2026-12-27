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

    @Test fun alignsSlightlyShiftedAndSplitQqTranslationsAndFiltersCopyright() {
        val lines = LyricsParser.parse(buildJsonObject {
            put("lrc", "[00:27.76]瞳映る 静かな世界 なにを見てたんだろう\n[00:39.15]優しい思い出")
            put("tlyric", "[00:00.00]TME享有本翻译作品的著作权\n[00:19.49]//\n[00:27.99]静谧的世界映入眸中\n[00:34.06]依然在不懈地凝望着什么呢\n[00:39.20]温柔的回忆")
        }).lines
        assertEquals(listOf("静谧的世界映入眸中 依然在不懈地凝望着什么呢", "温柔的回忆"), lines.map { it.translation })
    }

    @Test fun mergesYtlrcAndFallsBackToTlyricForMissingLines() {
        val lines = LyricsParser.parse(buildJsonObject {
            put("yrc", "[1000,1000](1000,500,0)Hello (1500,500,0)world\n[3000,1000](3000,1000,0)Bye")
            put("ytlrc", "[00:01.00]你好世界")
            put("tlyric", "[00:01.00]旧译文\n[00:03.00]再见")
        }).lines
        assertEquals(listOf("你好世界", "再见"), lines.map { it.translation })
    }
}
