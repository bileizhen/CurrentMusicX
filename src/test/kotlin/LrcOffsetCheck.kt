import io.github.currencortex.music.feature.lyrics.parser.LyricsParser

private fun starts(source: String) = LyricsParser.lrc(source).lines.map { it.startTimeMs }

/** `[offset:+ms]` makes lyrics appear sooner, `[offset:-ms]` later. */
internal fun lrcOffsetCheck() {
    val rows = "[00:10.00]你好\n[00:20.00]世界"
    check(starts("[offset:0]\n$rows") == listOf(10_000L, 20_000L))
    check(starts("[offset:+500]\n$rows") == listOf(9_500L, 19_500L)) { "positive: ${starts("[offset:+500]\n$rows")}" }
    check(starts("[offset:500]\n$rows") == listOf(9_500L, 19_500L))
    check(starts("[offset:-500]\n$rows") == listOf(10_500L, 20_500L)) { "negative: ${starts("[offset:-500]\n$rows")}" }

    // Word times move with their line.
    val line = LyricsParser.lrc("[offset:500]\n[00:10.00]<00:10.00>你<00:10.40>好<00:11.00>").lines.single()
    check(line.startTimeMs to line.endTimeMs == 9_500L to 10_500L) { "line: $line" }
    check(line.words.map { it.startTimeMs to it.endTimeMs } == listOf(9_500L to 9_900L, 9_900L to 10_500L)) { "words: $line" }

    // A line never moves before zero, and extreme values do not overflow.
    check(starts("[offset:500]\n[00:00.20]你好\n[00:10.00]世界") == listOf(0L, 9_500L))
    check(starts("[offset:${Long.MAX_VALUE}]\n[00:10.00]你好") == listOf(0L))
    check(starts("[offset:${Long.MIN_VALUE}]\n[00:10.00]你好") == listOf(7L * 24 * 60 * 60 * 1000))
    println("PASS LrcOffsetCheck")
}
