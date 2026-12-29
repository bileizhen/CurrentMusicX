package io.github.currencortex.music.feature.lyrics.data

import io.github.currencortex.music.feature.lyrics.model.LyricLine
import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import io.github.currencortex.music.feature.lyrics.model.LyricsMetadata
import io.github.currencortex.music.feature.lyrics.model.withoutTranslationPlaceholder
import io.github.currencortex.music.feature.lyrics.parser.LrcParser
import io.github.currencortex.music.feature.lyrics.parser.LyricsParser
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Base64
import kotlin.math.abs

/**
 * Shared cookie-free QQ Music lyric decoding and auxiliary-track alignment.
 * Keeps placeholder lines ("//") during timestamp alignment so credit rows do not
 * steal the next lyric's translation, while stripping copyright notices up front.
 */
internal object QqLyricsDecoder {
    private const val QRC_AUX_TOLERANCE_MS = 100L
    private const val LRC_AUX_TOLERANCE_MS = 350L
    private const val MAX_TIME_MS = 7L * 24 * 60 * 60 * 1000
    private const val MAX_LINES = 20_000
    private const val MAX_LINE_TEXT = 100_000
    private const val MAX_DP_CELLS = 262_144L
    private val QRC_HEX = Regex("[0-9A-Fa-f]+")
    private val TIMESTAMP = Regex("\\[\\d{1,4}:\\d{1,2}(?:\\.\\d{1,3})?]")
    private val COLON_FRACTION_TIMESTAMP = Regex("\\[(\\d{1,4}:[0-5]?\\d):(\\d{1,3})]")
    private val LRC_LEADING_TIMESTAMP = Regex("\\[(\\d+):(\\d+)(?:[.:](\\d+))?]")
    private val LRC_INLINE_TIMESTAMP = Regex("\\[\\d+:\\d+(?:[.:]\\d+)?]|<\\d+:\\d+(?:[.:]\\d+)?>")
    private val OFFSET_TAG = Regex("\\[offset:([+-]?\\d+)]", RegexOption.IGNORE_CASE)
    private val ENTITY = Regex("&(#(?:x[0-9a-fA-F]{1,6}|[0-9]{1,7})|amp|lt|gt|quot|apos|nbsp);")
    private val QRC_ROW = Regex("^[ \\t]*\\[\\d+,\\d+]", RegexOption.MULTILINE)
    private val SLASH_PLACEHOLDER = Regex("^[/／]{2,}$")
    private val COPYRIGHT_MARKERS = listOf(
        "TME享有本翻译作品的著作权",
        "腾讯音乐享有本翻译作品的著作权",
    )

    fun hasTimestamp(value: String): Boolean = TIMESTAMP.containsMatchIn(value)

    fun isCopyrightNotice(text: String): Boolean = COPYRIGHT_MARKERS.any { text.contains(it) }

    fun cleanTranslation(text: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ""
        if (isCopyrightNotice(trimmed)) return ""
        if (SLASH_PLACEHOLDER.matches(trimmed.filterNot(Char::isWhitespace))) return ""
        return trimmed.withoutTranslationPlaceholder()
    }

    fun cleanRomanization(text: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ""
        if (isCopyrightNotice(trimmed)) return ""
        if (SLASH_PLACEHOLDER.matches(trimmed.filterNot(Char::isWhitespace))) return ""
        return trimmed.withoutTranslationPlaceholder()
    }

    fun entities(value: String): String = ENTITY.replace(value) { match ->
        when (val name = match.groupValues[1]) {
            "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"; "nbsp" -> " "
            else -> {
                val code = if (name.startsWith("#x")) name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()
                code?.takeIf { it in 1..0x10ffff && it !in 0xd800..0xdfff }
                    ?.let { String(Character.toChars(it)) } ?: match.value
            }
        }
    }

    private fun stripLeadingBom(value: String): String {
        val firstNonWs = value.indexOfFirst { !it.isWhitespace() }
        if (firstNonWs < 0 || value[firstNonWs] != '\uFEFF') return value
        var end = firstNonWs
        while (end < value.length && value[end] == '\uFEFF') end++
        return value.removeRange(firstNonWs, end)
    }

    fun normalizeTrack(value: String): String {
        val text = stripLeadingBom(value).replace("\r\n", "\n").replace('\r', '\n')
        // Keep XML entities intact inside QRC XML so LyricFileCodec.parseQrc extracts
        // LyricContent="..." safely and unescapes XML entities exactly once.
        if (text.contains("LyricContent=")) return text
        val unescaped = stripLeadingBom(entities(text))
        return COLON_FRACTION_TIMESTAMP.replace(unescaped) { "[${it.groupValues[1]}.${it.groupValues[2]}]" }
    }

    fun isEncryptedQrcHex(value: String): Boolean {
        val compact = stripLeadingBom(value).filterNot(Char::isWhitespace)
        return compact.length >= 16 && compact.length % 16 == 0 &&
            compact.length <= LyricsFileCodec.MAX_BYTES * 2 && QRC_HEX.matches(compact)
    }

    /**
     * Decodes a Base64-encoded lyric track with strict UTF-8 validation while leaving
     * plain timed lyrics, QRC XML, and encrypted QRC hex payloads untouched.
     */
    fun decodeBase64Strict(value: String): String {
        val clean = stripLeadingBom(value)
        if (clean.isBlank()) return ""
        if (isEncryptedQrcHex(clean)) return clean
        if (TIMESTAMP.containsMatchIn(clean) || clean.contains("LyricContent=") || QRC_ROW.containsMatchIn(clean)) {
            return clean
        }
        val compact = clean.filterNot(Char::isWhitespace)
        val bytes = try {
            Base64.getDecoder().decode(compact)
        } catch (_: IllegalArgumentException) {
            return clean
        }
        if (bytes.size > LyricsFileCodec.MAX_BYTES) return clean
        return try {
            stripLeadingBom(
                Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString()
            )
        } catch (_: CharacterCodingException) {
            clean
        }
    }

    fun decodeTrack(value: String): String {
        val stripped = stripLeadingBom(value)
        if (stripped.isBlank()) return ""
        if (isEncryptedQrcHex(stripped)) {
            val decrypted = runCatching { QqQrcDecoder.decrypt(stripped) }.getOrNull()
            if (decrypted != null) return normalizeTrack(decrypted)
        }
        val plain = normalizeTrack(stripped)
        if (plain.toByteArray(Charsets.UTF_8).size > LyricsFileCodec.MAX_BYTES) {
            throw LyricsMatchException("QQ 音乐歌词文件过大")
        }
        if (TIMESTAMP.containsMatchIn(plain) || plain.contains("LyricContent=") || QRC_ROW.containsMatchIn(plain)) {
            return plain
        }
        val bytes = try {
            Base64.getDecoder().decode(plain.replace(Regex("\\s+"), ""))
        } catch (_: IllegalArgumentException) {
            return plain
        }
        if (bytes.size > LyricsFileCodec.MAX_BYTES) {
            throw LyricsMatchException("QQ 音乐歌词文件过大")
        }
        val decoded = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            return plain
        }
        return normalizeTrack(decoded)
    }

    fun decodeAuxiliary(value: String): LyricsDocument? {
        val raw = runCatching { decodeTrack(value) }.getOrNull().orEmpty()
        if (raw.isBlank()) return null
        val trimmed = raw.trimStart()
        val isQrcAux = trimmed.contains("LyricContent=") || QRC_ROW.containsMatchIn(trimmed)
        return try {
            if (isQrcAux) {
                LyricsFileCodec.decode(raw.toByteArray(Charsets.UTF_8), "auxiliary.qrc").document
            } else {
                // Parse auxiliary LRC without deduplicating identical timestamp/text rows so
                // simultaneous vocal lines keep their 1-to-1 translation/romanization multiplicity.
                val lines = parseAuxiliaryLrc(raw)
                lines.takeIf { it.isNotEmpty() }?.let { LyricsDocument(it) }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseAuxiliaryLrc(source: String): List<LyricLine> {
        if (source.length > LyricsFileCodec.MAX_BYTES) return emptyList()
        val offset = OFFSET_TAG.find(source)?.groupValues?.get(1)?.toLongOrNull()
            ?.coerceIn(-MAX_TIME_MS, MAX_TIME_MS) ?: 0L
        val entries = mutableListOf<LyricLine>()
        var expandedText = 0L
        for (rawLine in source.lineSequence()) {
            val text = rawLine.removePrefix("\uFEFF").trim()
            if (text.isEmpty()) continue
            // Keep background vocal cues out of primary-line alignment, matching LrcParser.
            if (text.startsWith("[bg:", ignoreCase = true) && text.endsWith(']')) continue
            val starts = mutableListOf<Long>()
            var cursor = 0
            var validRow = true
            while (cursor < text.length) {
                val match = LRC_LEADING_TIMESTAMP.matchAt(text, cursor) ?: break
                val time = parseLrcTime(match)
                if (time == null) {
                    validRow = false
                    break
                }
                starts += time
                cursor = match.range.last + 1
                var next = cursor
                while (next < text.length && text[next].isWhitespace()) next++
                if (next < text.length && text[next] == '[') cursor = next else break
            }
            if (!validRow || starts.isEmpty()) continue
            val body = LRC_INLINE_TIMESTAMP.replace(text.substring(cursor), "").trim()
            if (body.isEmpty()) continue
            if (body.length > MAX_LINE_TEXT) return emptyList()
            expandedText += body.length.toLong() * starts.size
            if (expandedText > LyricsFileCodec.MAX_BYTES || entries.size + starts.size > MAX_LINES) {
                return emptyList()
            }
            for (start in starts) {
                val shifted = shiftTime(start, -offset)
                entries += LyricLine(shifted, shifted, body)
            }
        }
        return entries.sortedBy { it.startTimeMs }
    }

    private fun parseLrcTime(match: MatchResult): Long? {
        val minutes = match.groupValues[1].toLongOrNull() ?: return null
        val seconds = match.groupValues[2].toLongOrNull() ?: return null
        val fraction = match.groupValues[3].take(3).padEnd(3, '0').toLongOrNull() ?: return null
        if (minutes > MAX_TIME_MS / 60_000 || seconds > MAX_TIME_MS / 1_000) return null
        return (minutes * 60_000 + seconds * 1_000 + fraction).takeIf { it in 0..MAX_TIME_MS }
    }

    private fun shiftTime(value: Long, delta: Long): Long = when {
        delta > 0 && delta > MAX_TIME_MS - value -> MAX_TIME_MS
        delta < 0 && delta < -value -> 0L
        else -> value + delta
    }

    fun parseDocument(
        mainRaw: String,
        transRaw: String,
        romaRaw: String,
        source: String,
    ): LyricsDocument {
        val main = decodeTrack(mainRaw)
        if (main.isBlank()) return LyricsDocument(metadata = LyricsMetadata(source = source))
        val isQrc = main.contains("LyricContent=") || QRC_ROW.containsMatchIn(main)
        val (document, deduplicatedMainDropCounts) = if (isQrc) {
            val qrcDoc = try {
                LyricsFileCodec.decode(main.toByteArray(Charsets.UTF_8), "lyrics.qrc").document
            } catch (_: IllegalArgumentException) {
                LyricsDocument(metadata = LyricsMetadata(source = source, format = "QRC"))
            }
            qrcDoc to emptyMap()
        } else {
            val parsed = LrcParser.parseDetailed(main)
            parsed.document to parsed.deduplicatedDropCounts
        }
        if (document.lines.isEmpty()) {
            return document.copy(metadata = document.metadata.copy(source = source))
        }

        val toleranceMs = if (isQrc) QRC_AUX_TOLERANCE_MS else LRC_AUX_TOLERANCE_MS
        val transLines = decodeAuxiliary(transRaw)?.lines.orEmpty()
            .filterNot { isCopyrightNotice(it.text) }
        val romaLines = decodeAuxiliary(romaRaw)?.lines.orEmpty()
            .filterNot { isCopyrightNotice(it.text) }

        val transMatches = alignAuxiliary(
            document.lines,
            transLines,
            toleranceMs,
            deduplicatedMainDropCounts,
            ::cleanTranslation,
        )
        val romaMatches = alignAuxiliary(
            document.lines,
            romaLines,
            toleranceMs,
            deduplicatedMainDropCounts,
            ::cleanRomanization,
        )
        val mergedLines = document.lines.mapIndexed { index, line ->
            val trans = line.translation.ifBlank {
                transMatches[index].takeIf { it >= 0 }
                    ?.let { cleanTranslation(transLines[it].text) }.orEmpty()
            }
            val roma = line.romanization.ifBlank {
                romaMatches[index].takeIf { it >= 0 }
                    ?.let { cleanRomanization(romaLines[it].text) }.orEmpty()
            }
            line.copy(translation = trans, romanization = roma)
        }
        val format = if (isQrc) "QRC" else document.metadata.format.ifBlank { "LRC" }
        return LyricsDocument(mergedLines, document.metadata.copy(source = source, format = format))
    }

    /**
     * Parses responses from either CurrentMusic server proxy (normalized `lines` array)
     * or QqDirectMusicClient (`qrc` / `lrc` + `tlyric` + `romalrc`).
     */
    fun parseDirectPayload(payload: JsonObject): LyricsDocument {
        val pure = (listOf(payload) + listOf("lrc", "yrc", "ytlrc", "tlyric").mapNotNull { payload[it] as? JsonObject })
            .any { (it["pureMusic"] as? JsonPrimitive)?.booleanOrNull == true } ||
            (payload["instrumental"] as? JsonPrimitive)?.booleanOrNull == true ||
            raw(payload["source"]) == "ncm:inst"
        if (payload["lines"] is JsonArray || raw(payload["yrc"]).isNotBlank() || pure) {
            return LyricsParser.parse(payload)
        }
        val qrc = raw(payload["qrc"])
        val lrc = raw(payload["lrc"])
        val tlyric = raw(payload["tlyric"]).ifBlank { raw(payload["ytlrc"]) }
        val romalrc = raw(payload["romalrc"]).ifBlank { raw(payload["yromalrc"]) }
        val source = raw(payload["source"]).ifBlank { "QQ 音乐直连" }
        if (qrc.isNotBlank()) {
            val qrcDoc = parseDocument(qrc, tlyric, romalrc, source = source)
                .withoutEstimatedTiming()
            if (qrcDoc.lines.isNotEmpty() || lrc.isBlank()) return qrcDoc
        }
        if (lrc.isNotBlank()) {
            return parseDocument(lrc, tlyric, romalrc, source = source)
                .withoutEstimatedTiming()
        }
        return LyricsParser.parse(payload)
    }

    private fun raw(element: JsonElement?): String = when (element) {
        is JsonPrimitive -> element.contentOrNull.orEmpty()
        is JsonObject -> (element["lyric"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        else -> ""
    }

    /**
     * Aligns auxiliary lines to main lines chronologically without crossings:
     * 1. Locks exact timestamp matches (`delta == 0`) first in order (1-to-1), including main
     *    lines that already carry inline annotations so their auxiliary anchors are reserved.
     * 2. Reserves shared uniform exact-timestamp anchors across simultaneous main lines before
     *    tolerance matching, and suppresses surplus duplicate auxiliary rows only at timestamps
     *    where `LyricsParser.lrc` actually deduplicated identical main rows.
     * 3. Aligns each remaining gap between consecutive exact anchors using non-crossing
     *    monotonic DP (maximizing matches, then minimizing total timestamp delta within [toleranceMs]).
     */
    private fun alignAuxiliary(
        mainLines: List<LyricLine>,
        auxLines: List<LyricLine>,
        toleranceMs: Long,
        deduplicatedMainDropCounts: Map<Long, Int>,
        normalizeAux: (String) -> String,
    ): IntArray {
        val matched = IntArray(mainLines.size) { -1 }
        if (mainLines.isEmpty() || auxLines.isEmpty()) return matched

        val anchors = mutableListOf<Pair<Int, Int>>()
        val auxReserved = BooleanArray(auxLines.size)

        // Pass 1: exact timestamp matches first, 1-to-1 in chronological order.
        var mainIdx = 0
        var auxIdx = 0
        while (mainIdx < mainLines.size && auxIdx < auxLines.size) {
            val mainTime = mainLines[mainIdx].startTimeMs
            val auxTime = auxLines[auxIdx].startTimeMs
            when {
                mainTime < auxTime -> mainIdx++
                mainTime > auxTime -> auxIdx++
                else -> {
                    matched[mainIdx] = auxIdx
                    auxReserved[auxIdx] = true
                    anchors += mainIdx to auxIdx
                    mainIdx++
                    auxIdx++
                }
            }
        }

        // Pass 2: reserve exact-timestamp multiplicity mismatches before running tolerance DP:
        // - If more main lines than auxiliary rows share an exact timestamp with uniform auxiliary
        //   text, share that exact anchor across the remaining simultaneous main lines.
        // - If LyricsParser.lrc deduplicated identical main rows at this exact timestamp, reserve
        //   up to that dropped count of surplus duplicate auxiliary rows so they cannot leak onto
        //   an adjacent main line while keeping distinct QRC rounded-time duplicates intact.
        val exactUniformAux = HashMap<Long, Int>()
        var auxStart = 0
        while (auxStart < auxLines.size) {
            val time = auxLines[auxStart].startTimeMs
            var auxEnd = auxStart + 1
            while (auxEnd < auxLines.size && auxLines[auxEnd].startTimeMs == time) auxEnd++
            val firstText = normalizeAux(auxLines[auxStart].text)
            var uniform = true
            var matchedTextsAtTime: MutableSet<String>? = null
            for (j in auxStart until auxEnd) {
                val normalized = normalizeAux(auxLines[j].text)
                if (normalized != firstText) uniform = false
                if (auxReserved[j]) {
                    val bucket = matchedTextsAtTime ?: mutableSetOf<String>().also { matchedTextsAtTime = it }
                    bucket.add(normalized)
                }
            }
            if (uniform) exactUniformAux[time] = auxStart
            val matchedAtTime = matchedTextsAtTime
            val dropBudget = deduplicatedMainDropCounts[time] ?: 0
            if (matchedAtTime != null && dropBudget > 0) {
                var remainingDrops = dropBudget
                for (j in auxStart until auxEnd) {
                    if (remainingDrops <= 0) break
                    if (!auxReserved[j] && normalizeAux(auxLines[j].text) in matchedAtTime) {
                        auxReserved[j] = true
                        remainingDrops--
                    }
                }
            }
            auxStart = auxEnd
        }
        for (i in mainLines.indices) {
            if (matched[i] < 0) {
                exactUniformAux[mainLines[i].startTimeMs]?.let { matched[i] = it }
            }
        }

        // Pass 3: non-crossing monotonic tolerance alignment inside each gap between exact anchors.
        if (toleranceMs > 0L) {
            var prevMain = -1
            var prevAux = -1
            for (anchorIndex in 0..anchors.size) {
                val nextMain = if (anchorIndex < anchors.size) anchors[anchorIndex].first else mainLines.size
                val nextAux = if (anchorIndex < anchors.size) anchors[anchorIndex].second else auxLines.size
                alignGapMonotonically(
                    mainLines = mainLines,
                    auxLines = auxLines,
                    mainFrom = prevMain + 1,
                    mainUntil = nextMain,
                    auxFrom = prevAux + 1,
                    auxUntil = nextAux,
                    toleranceMs = toleranceMs,
                    auxReserved = auxReserved,
                    deduplicatedMainDropCounts = deduplicatedMainDropCounts,
                    normalizeAux = normalizeAux,
                    matched = matched,
                )
                prevMain = nextMain
                prevAux = nextAux
            }
        }

        return matched
    }

    private fun alignGapMonotonically(
        mainLines: List<LyricLine>,
        auxLines: List<LyricLine>,
        mainFrom: Int,
        mainUntil: Int,
        auxFrom: Int,
        auxUntil: Int,
        toleranceMs: Long,
        auxReserved: BooleanArray,
        deduplicatedMainDropCounts: Map<Long, Int>,
        normalizeAux: (String) -> String,
        matched: IntArray,
    ) {
        if (mainFrom >= mainUntil || auxFrom >= auxUntil) return
        val gapMain = mutableListOf<Int>()
        for (i in mainFrom until mainUntil) {
            if (matched[i] < 0) gapMain += i
        }
        if (gapMain.isEmpty()) return

        // Suppress non-exact duplicate auxiliary rows only when LrcParser actually dropped
        // duplicate main rows for unmatched timestamps in this gap.
        val gapDropCounts = if (deduplicatedMainDropCounts.isEmpty()) {
            emptyMap()
        } else {
            val gapMainTimes = HashSet<Long>(gapMain.size)
            for (i in gapMain) gapMainTimes.add(mainLines[i].startTimeMs)
            deduplicatedMainDropCounts.filterKeys { it in gapMainTimes }
        }
        val gapMainCountAtTime = if (gapDropCounts.isEmpty()) {
            emptyMap()
        } else {
            HashMap<Long, Int>(gapMain.size).also { counts ->
                for (i in gapMain) {
                    val t = mainLines[i].startTimeMs
                    counts[t] = (counts[t] ?: 0) + 1
                }
            }
        }
        val gapAux = mutableListOf<Int>()
        var auxRunStart = auxFrom
        while (auxRunStart < auxUntil) {
            val time = auxLines[auxRunStart].startTimeMs
            var auxRunEnd = auxRunStart + 1
            while (auxRunEnd < auxUntil && auxLines[auxRunEnd].startTimeMs == time) auxRunEnd++
            val available = mutableListOf<Int>()
            for (j in auxRunStart until auxRunEnd) {
                if (!auxReserved[j]) available += j
            }
            if (available.size > 1 && gapDropCounts.isNotEmpty()) {
                var nearbyDrops = 0
                for ((dropTime, drops) in gapDropCounts) {
                    if (abs(dropTime - time) <= toleranceMs) nearbyDrops += drops
                }
                var nearestMainTime = Long.MIN_VALUE
                var nearestDelta = Long.MAX_VALUE
                var nearestMainCount = 0
                for ((mainTime, count) in gapMainCountAtTime) {
                    val delta = abs(mainTime - time)
                    if (delta < nearestDelta || (delta == nearestDelta && count > nearestMainCount)) {
                        nearestDelta = delta
                        nearestMainTime = mainTime
                        nearestMainCount = count
                    }
                }
                val nearestHasDrops = (gapDropCounts[nearestMainTime] ?: 0) > 0
                val shouldSuppress = nearbyDrops > 0 && (nearestHasDrops || available.size > nearestMainCount)
                if (shouldSuppress) {
                    val grouped = LinkedHashMap<String, MutableList<Int>>()
                    for (j in available) {
                        grouped.getOrPut(normalizeAux(auxLines[j].text)) { mutableListOf() }.add(j)
                    }
                    val kept = mutableListOf<Int>()
                    var remainingDrops = nearbyDrops
                    for (indices in grouped.values) {
                        val surplus = (indices.size - 1).coerceAtMost(remainingDrops)
                        remainingDrops -= surplus
                        val keepCount = indices.size - surplus
                        for (k in 0 until keepCount) kept += indices[k]
                    }
                    kept.sort()
                    gapAux += kept
                } else {
                    gapAux += available
                }
            } else {
                gapAux += available
            }
            auxRunStart = auxRunEnd
        }
        if (gapAux.isEmpty()) return

        // Split the gap into independent clusters whenever consecutive timestamps differ by > toleranceMs.
        val clusterMain = mutableListOf<Int>()
        val clusterAux = mutableListOf<Int>()
        var m = 0
        var a = 0
        var lastTime = Long.MIN_VALUE
        while (m < gapMain.size || a < gapAux.size) {
            val pickMain = when {
                a >= gapAux.size -> true
                m >= gapMain.size -> false
                else -> mainLines[gapMain[m]].startTimeMs <= auxLines[gapAux[a]].startTimeMs
            }
            val nextTime = if (pickMain) mainLines[gapMain[m]].startTimeMs else auxLines[gapAux[a]].startTimeMs
            if ((clusterMain.isNotEmpty() || clusterAux.isNotEmpty()) && nextTime - lastTime > toleranceMs) {
                solveClusterMonotonically(clusterMain, clusterAux, mainLines, auxLines, toleranceMs, matched)
                clusterMain.clear()
                clusterAux.clear()
            }
            if (pickMain) {
                clusterMain += gapMain[m++]
            } else {
                clusterAux += gapAux[a++]
            }
            lastTime = nextTime
        }
        if (clusterMain.isNotEmpty() && clusterAux.isNotEmpty()) {
            solveClusterMonotonically(clusterMain, clusterAux, mainLines, auxLines, toleranceMs, matched)
        }
    }

    private fun solveClusterMonotonically(
        clusterMain: List<Int>,
        clusterAux: List<Int>,
        mainLines: List<LyricLine>,
        auxLines: List<LyricLine>,
        toleranceMs: Long,
        matched: IntArray,
    ) {
        val mSize = clusterMain.size
        val aSize = clusterAux.size
        if (mSize == 0 || aSize == 0) return

        // Bounded-memory fallback for pathological clusters with hundreds of simultaneous lines.
        if (mSize.toLong() * aSize.toLong() > MAX_DP_CELLS) {
            var i = 0
            var j = 0
            while (i < mSize && j < aSize) {
                val mTime = mainLines[clusterMain[i]].startTimeMs
                val aTime = auxLines[clusterAux[j]].startTimeMs
                when {
                    abs(mTime - aTime) <= toleranceMs -> {
                        matched[clusterMain[i]] = clusterAux[j]
                        i++
                        j++
                    }
                    mTime < aTime -> i++
                    else -> j++
                }
            }
            return
        }

        val cols = aSize + 1
        val dpCount = IntArray((mSize + 1) * cols)
        val dpCost = LongArray((mSize + 1) * cols)
        val dpChoice = ByteArray((mSize + 1) * cols)

        for (i in mSize - 1 downTo 0) {
            val mTime = mainLines[clusterMain[i]].startTimeMs
            val row = i * cols
            val nextRow = (i + 1) * cols
            for (j in aSize - 1 downTo 0) {
                var bestCount = dpCount[nextRow + j]
                var bestCost = dpCost[nextRow + j]
                var bestChoice: Byte = 0 // skip main

                val skipAuxCount = dpCount[row + j + 1]
                val skipAuxCost = dpCost[row + j + 1]
                if (skipAuxCount > bestCount || (skipAuxCount == bestCount && skipAuxCost < bestCost)) {
                    bestCount = skipAuxCount
                    bestCost = skipAuxCost
                    bestChoice = 1 // skip aux
                }

                val delta = abs(mTime - auxLines[clusterAux[j]].startTimeMs)
                if (delta <= toleranceMs) {
                    val matchCount = 1 + dpCount[nextRow + j + 1]
                    val matchCost = delta + dpCost[nextRow + j + 1]
                    if (matchCount > bestCount || (matchCount == bestCount && matchCost <= bestCost)) {
                        bestCount = matchCount
                        bestCost = matchCost
                        bestChoice = 2 // match (i, j)
                    }
                }

                dpCount[row + j] = bestCount
                dpCost[row + j] = bestCost
                dpChoice[row + j] = bestChoice
            }
        }

        var i = 0
        var j = 0
        while (i < mSize && j < aSize) {
            when (dpChoice[i * cols + j].toInt()) {
                2 -> {
                    matched[clusterMain[i]] = clusterAux[j]
                    i++
                    j++
                }
                0 -> i++
                else -> j++
            }
        }
    }
}
