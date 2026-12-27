package io.github.currencortex.music.feature.lyrics.parser

import io.github.currencortex.music.feature.lyrics.model.*
import kotlinx.serialization.json.*

/** Accepts CurrentMusic's normalized response and upstream raw lyrics without inventing timing. */
object LyricsParser {
    private val yrcLine = Regex("^\\[(\\d+),(\\d+)\\](.*)$")
    /** Word text runs up to the next timing tag, so parentheses that belong to the lyric survive. */
    private val yrcWord = Regex("\\((\\d+),(\\d+),\\d+\\)(.*?)(?=\\(\\d+,\\d+,\\d+\\)|$)")

    fun parse(payload: JsonElement): LyricsDocument {
        if (payload is JsonArray) return normalized(payload)
        val obj = payload as? JsonObject ?: return LyricsDocument()
        val rawYrc = raw(obj["yrc"])
        val rawLrc = raw(obj["lrc"])
        val (lines, detectedFormat) = when {
            rawYrc.isNotBlank() -> {
                val parsedYrc = yrc(rawYrc).lines
                if (parsedYrc.isNotEmpty()) parsedYrc to "YRC"
                else {
                    val parsedLrc = lrc(rawLrc)
                    parsedLrc.lines to parsedLrc.metadata.format.ifBlank { "LRC" }
                }
            }
            obj["lines"] is JsonArray -> {
                val parsedNorm = normalized(obj["lines"] as JsonArray)
                val src = obj.string("source").lowercase()
                val fmt = when {
                    "ttml" in src -> "TTML"
                    "qrc" in src -> "QRC"
                    "krc" in src -> "KRC"
                    "yrc" in src -> "YRC"
                    parsedNorm.hasWordTiming -> "YRC"
                    else -> "LRC"
                }
                parsedNorm.lines to fmt
            }
            else -> {
                val parsedLrc = lrc(rawLrc)
                parsedLrc.lines to parsedLrc.metadata.format.ifBlank { "LRC" }
            }
        }
        val ytlrcMap = mergeAuxiliaryLines(lines, lrc(raw(obj["ytlrc"])).lines, cleanTranslation = true)
        val tlyricMap = mergeAuxiliaryLines(lines, lrc(raw(obj["tlyric"])).lines, cleanTranslation = true)
        val yromalrcMap = mergeAuxiliaryLines(lines, lrc(raw(obj["yromalrc"])).lines, cleanTranslation = false)
        val romalrcMap = mergeAuxiliaryLines(lines, lrc(raw(obj["romalrc"])).lines, cleanTranslation = false)
        val merged = lines.mapIndexed { index, line ->
            line.copy(
                translation = line.translation.ifBlank { ytlrcMap[index] ?: tlyricMap[index].orEmpty() },
                romanization = line.romanization.ifBlank { yromalrcMap[index] ?: romalrcMap[index].orEmpty() },
            )
        }
        // Preserve an explicit provider verdict; an empty lyric alone never means instrumental.
        val pure = (listOf(obj) + listOf("lrc", "yrc", "ytlrc", "tlyric").mapNotNull { obj[it] as? JsonObject })
            .any { (it["pureMusic"] as? JsonPrimitive)?.booleanOrNull == true } ||
            (obj["instrumental"] as? JsonPrimitive)?.booleanOrNull == true || obj.string("source") == "ncm:inst"
        val metadata = LyricsMetadata(
            values = if (pure) mapOf("pureMusic" to listOf("true")) else emptyMap(),
            source = obj.string("source").ifBlank { "CurrentMusic" },
            wordLevel = (obj["wordLevel"] as? JsonPrimitive)?.booleanOrNull,
            instrumental = if (pure) true else (obj["instrumental"] as? JsonPrimitive)?.booleanOrNull,
            format = detectedFormat)
        return if (pure) LyricsDocument(merged.ifEmpty { listOf(LyricLine(0, 5000, "纯音乐，请欣赏")) },
            metadata) else LyricsDocument(merged, metadata)
    }

    private fun raw(element: JsonElement?): String = when (element) {
        is JsonPrimitive -> element.contentOrNull.orEmpty()
        is JsonObject -> (element["lyric"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        else -> ""
    }
    private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.time(key: String) = (get(key) as? JsonPrimitive)?.longOrNull

    private fun normalized(rows: JsonArray): LyricsDocument = finish(rows.mapNotNull { row ->
        val obj = row as? JsonObject ?: return@mapNotNull null
        val start = obj.time("t") ?: return@mapNotNull null
        val text = obj.string("txt")
        if (text.isBlank()) return@mapNotNull null
        var offset = 0
        var words = (obj["words"] as? JsonArray).orEmpty().mapNotNull { value ->
            val word = value as? JsonObject ?: return@mapNotNull null
            val token = word.string("text")
            val from = word.time("start") ?: return@mapNotNull null
            val to = word.time("end") ?: return@mapNotNull null
            val index = text.indexOf(token, offset)
            if (token.isEmpty() || index < 0 || to <= from) return@mapNotNull null
            offset = index + token.length
            LyricWord(token, from, to, index, offset)
        }.sortedBy { it.startTimeMs }
        val estimated = (obj["wSynth"] as? JsonPrimitive)?.booleanOrNull == true
        val next = rows.mapNotNull { (it as? JsonObject)?.time("t") }.filter { it > start }.minOrNull()
        val end = obj.time("end")?.takeIf { it > start } ?: next ?: (start + 5000)
        if (words.isEmpty() && !estimated) {
            val tokens = (obj["w"] as? JsonArray).orEmpty().mapNotNull { value ->
                val pair = value as? JsonArray ?: return@mapNotNull null
                val at = (pair.getOrNull(0) as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
                val token = (pair.getOrNull(1) as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                (at to token).takeIf { at >= start && token.isNotEmpty() }
            }
            if (tokens.joinToString("") { it.second } == text && tokens.zipWithNext().all { it.first.first < it.second.first }) {
                var cursor = 0
                words = tokens.mapIndexedNotNull { i, (at, token) ->
                    val until = tokens.getOrNull(i + 1)?.first ?: end
                    val offset = cursor; cursor += token.length
                    if (until <= at) null else LyricWord(token, at, until, offset, cursor)
                }
            }
        }
        LyricLine(start.coerceAtLeast(0), end, text, if (estimated) emptyList() else words,
            obj.string("trans"), obj.string("romanization").ifBlank { obj.string("roma") })
    })

    fun lrc(source: String): LyricsDocument = LrcParser.parse(source)

    fun yrc(source: String): LyricsDocument = finish(source.lineSequence().mapNotNull { row ->
        val line = yrcLine.matchEntire(row.trim()) ?: return@mapNotNull null
        val start = line.groupValues[1].toLongOrNull() ?: return@mapNotNull null
        val duration = line.groupValues[2].toLongOrNull() ?: return@mapNotNull null
        val text = StringBuilder()
        val words = yrcWord.findAll(line.groupValues[3]).mapNotNull { match ->
            val token = match.groupValues[3]
            val offset = text.length
            text.append(token)
            val from = match.groupValues[1].toLongOrNull() ?: return@mapNotNull null
            val length = match.groupValues[2].toLongOrNull() ?: return@mapNotNull null
            if (token.isEmpty() || length <= 0) null else LyricWord(token, from, from + length, offset, text.length)
        }.toList()
        LyricLine(start, start + duration, text.toString(), words)
    }.toList(), format = "YRC")

    private fun finish(lines: List<LyricLine>, format: String = ""): LyricsDocument {
        val sorted = lines.map { it.withInlineTranslationBlocks() }.filter { it.text.isNotBlank() }
            .distinctBy { it.startTimeMs to it.text }.sortedBy { it.startTimeMs }
        val nextStarts = sorted.map { it.startTimeMs }.distinct().zipWithNext().toMap()
        return LyricsDocument(sorted.map { line -> line.copy(
            // Partial enhanced/normalized word data must not leave the rest of the line dim forever.
            words = line.words.takeIf { words -> line.text.indices.all { offset ->
                line.text[offset].isWhitespace() || words.any { offset in it.startOffset until it.endOffset }
            } }.orEmpty(),
            endTimeMs =
            line.endTimeMs.takeIf { it > line.startTimeMs }
                ?: nextStarts[line.startTimeMs] ?: maxOf(line.startTimeMs + 5000, line.words.maxOfOrNull { it.endTimeMs } ?: 0)) },
            metadata = LyricsMetadata(format = format))
    }
}

internal fun mergeAuxiliaryLines(
    mainLines: List<LyricLine>,
    auxLines: List<LyricLine>,
    cleanTranslation: Boolean,
    toleranceMs: Long = 350L,
): Map<Int, String> {
    if (mainLines.isEmpty() || auxLines.isEmpty()) return emptyMap()
    val cleaned = auxLines.mapNotNull { row ->
        val raw = row.text.trim()
        val value = if (cleanTranslation) {
            val noPlaceholder = raw.withoutTranslationPlaceholder()
            if (noPlaceholder.isBlank() ||
                noPlaceholder.contains("TME享有本翻译作品的著作权") ||
                noPlaceholder.contains("腾讯音乐享有本翻译作品的著作权")
            ) "" else noPlaceholder
        } else {
            raw
        }
        if (value.isBlank()) null else row.startTimeMs to value
    }.sortedBy { it.first }
    if (cleaned.isEmpty()) return emptyMap()

    val used = BooleanArray(cleaned.size)
    val out = mutableMapOf<Int, String>()

    // Pass 1: exact timestamp matches.
    val byTime = mutableMapOf<Long, MutableList<Int>>()
    cleaned.forEachIndexed { idx, (time, _) -> byTime.getOrPut(time) { mutableListOf() }.add(idx) }
    mainLines.forEachIndexed { lineIndex, line ->
        val bucket = byTime[line.startTimeMs] ?: return@forEachIndexed
        val hit = bucket.firstOrNull { !used[it] } ?: return@forEachIndexed
        used[hit] = true
        out[lineIndex] = cleaned[hit].second
    }

    // Pass 2: window alignment (handles ±350ms drift and split-line QQ translations).
    mainLines.forEachIndexed { lineIndex, line ->
        if (out.containsKey(lineIndex)) return@forEachIndexed
        val lo = line.startTimeMs - toleranceMs
        val hi = mainLines.getOrNull(lineIndex + 1)?.let { it.startTimeMs - toleranceMs }
            ?: (line.startTimeMs + 5000L + toleranceMs)
        val parts = mutableListOf<String>()
        for (idx in cleaned.indices) {
            if (used[idx]) continue
            val t = cleaned[idx].first
            if (t < lo) continue
            if (t >= hi) break
            used[idx] = true
            parts += cleaned[idx].second
        }
        if (parts.isNotEmpty()) {
            out[lineIndex] = parts.joinToString(" ")
        }
    }
    return out
}
