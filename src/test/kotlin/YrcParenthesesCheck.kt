import io.github.currencortex.music.feature.lyrics.parser.LyricsParser

private fun line(source: String) = LyricsParser.yrc(source).lines.single()

/** YRC timing tags and lyric text both use ASCII parentheses; only the tags are syntax. */
internal fun yrcParenthesesCheck() {
    val whole = line("[16180,900](16180,350,0)(Oh) (16530,300,0)baby")
    check(whole.text == "(Oh) baby") { "whole word: $whole" }
    check(whole.words.map { it.text } == listOf("(Oh) ", "baby")) { "whole word: $whole" }
    check(whole.words.map { it.startTimeMs to it.endTimeMs } == listOf(16_180L to 16_530L, 16_530L to 16_830L))

    val split = line("[1000,900](1000,300,0)Hello (1300,300,0)(feat. (1600,300,0)A)")
    check(split.text == "Hello (feat. A)") { "split: $split" }
    check(split.words.map { it.text } == listOf("Hello ", "(feat. ", "A)")) { "split: $split" }

    // A line made only of bracketed words used to disappear.
    val only = LyricsParser.yrc("[1000,300](1000,300,0)(Yeah)").lines
    check(only.map { it.text } == listOf("(Yeah)")) { "only: $only" }

    // Lines without parentheses, and empty words, parse as before.
    val plain = line("[1000,900](1000,300,0)你(1300,300,0)(1600,300,0)好")
    check(plain.text == "你好" && plain.words.map { it.text to it.startOffset } == listOf("你" to 0, "好" to 1)) { "plain: $plain" }
    println("PASS YrcParenthesesCheck")
}
