import io.github.currencortex.music.feature.lyrics.parser.LyricsParser

private fun lrcLine(source: String) = LyricsParser.lrc(source).lines.first()
private fun lrcCues(source: String) = lrcLine(source).words.map { Triple(it.text, it.startTimeMs, it.endTimeMs) }

/** One overlapping or zero-length word must not cost an enhanced LRC line its word timing. */
internal fun lrcWordTimingCheck() {
    // `<end><start>` may step back when the next word begins before the last one ends.
    val overlap = lrcCues("[00:01.000]<00:01.000>你<00:01.600><00:01.500>好<00:02.000>")
    check(overlap == listOf(Triple("你", 1_000L, 1_600L), Triple("好", 1_500L, 2_000L))) { "overlap: $overlap" }

    // A word without duration, usually punctuation, joins the word it touches, else the next one.
    val previous = lrcCues("[00:01.000]<00:01.000>你<00:01.500>，<00:01.500>好<00:02.000>")
    check(previous == listOf(Triple("你，", 1_000L, 1_500L), Triple("好", 1_500L, 2_000L))) { "previous: $previous" }
    val opening = lrcCues("[00:01.000]<00:01.000>“<00:01.000>你<00:01.500>好<00:02.000>")
    check(opening == listOf(Triple("“你", 1_000L, 1_500L), Triple("好", 1_500L, 2_000L))) { "opening: $opening" }

    // Ordinary lines parse as before.
    val plain = lrcCues("[00:01.000]<00:01.000>你<00:01.400><00:01.500>好<00:02.000>")
    check(plain == listOf(Triple("你", 1_000L, 1_400L), Triple("好", 1_500L, 2_000L))) { "plain: $plain" }

    // Timing that runs backwards, or that has no duration at all, still falls back to line timing.
    listOf(
        "[00:01.000]<00:01.200>你<00:01.600><00:01.100>好<00:02.000>",
        "[00:01.000]<00:01.500>你<00:01.200>好<00:02.000>",
        "[00:01.000]<00:01.000>你<00:01.000>好<00:01.000>",
    ).forEach { source ->
        val line = lrcLine(source)
        check(line.text == "你好" && line.words.isEmpty()) { "$source: $line" }
    }
    println("PASS LrcWordTimingCheck")
}
