package io.github.currencortex.music.feature.lyrics.data

import io.github.currencortex.music.feature.lyrics.model.LyricLine
import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import io.github.currencortex.music.feature.lyrics.model.LyricsMetadata
import io.github.currencortex.music.feature.lyrics.model.withoutTranslationPlaceholder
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
import java.util.PriorityQueue
import kotlin.math.abs

/**
 * Shared cookie-free QQ Music lyric decoding and auxiliary-track alignment.
 * Keeps placeholder lines ("//") during timestamp alignment so credit rows do not
 * steal the next lyric's translation, while stripping copyright notices up front.
 */
internal object QqLyricsDecoder {
    private const val QRC_AUX_TOLERANCE_MS = 100L
    private const val LRC_AUX_TOLERANCE_MS = 350L
    private val QRC_HEX = Regex("[0-9A-Fa-f]+")
    private val TIMESTAMP = Regex("\\[\\d{1,4}:\\d{1,2}(?:\\.\\d{1,3})?]")
    private val COLON_FRACTION_TIMESTAMP = Regex("\\[(\\d{1,4}:[0-5]?\\d):(\\d{1,3})]")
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

    fun normalizeTrack(value: String): String {
        val text = value.replace("\r\n", "\n").replace('\r', '\n')
        // Keep XML entities intact inside QRC XML so LyricFileCodec.parseQrc extracts
        // LyricContent="..." safely and unescapes XML entities exactly once.
        if (text.contains("LyricContent=")) return text
        val unescaped = entities(text)
        return COLON_FRACTION_TIMESTAMP.replace(unescaped) { "[${it.groupValues[1]}.${it.groupValues[2]}]" }
    }

    fun isEncryptedQrcHex(value: String): Boolean {
        val compact = value.filterNot(Char::isWhitespace)
        return compact.length >= 16 && compact.length % 16 == 0 &&
            compact.length <= LyricsFileCodec.MAX_BYTES * 2 && QRC_HEX.matches(compact)
    }

    /**
     * Decodes a Base64-encoded lyric track with strict UTF-8 validation while leaving
     * plain timed lyrics, QRC XML, and encrypted QRC hex payloads untouched.
     */
    fun decodeBase64Strict(value: String): String {
        if (value.isBlank()) return ""
        if (isEncryptedQrcHex(value)) return value
        if (TIMESTAMP.containsMatchIn(value) || value.contains("LyricContent=") || QRC_ROW.containsMatchIn(value)) {
            return value
        }
        val compact = value.filterNot(Char::isWhitespace)
        val bytes = try {
            Base64.getDecoder().decode(compact)
        } catch (_: IllegalArgumentException) {
            return value
        }
        if (bytes.size > LyricsFileCodec.MAX_BYTES) return value
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            value
        }
    }

    fun decodeTrack(value: String): String {
        if (value.isBlank()) return ""
        if (isEncryptedQrcHex(value)) {
            val decrypted = runCatching { QqQrcDecoder.decrypt(value) }.getOrNull()
            if (decrypted != null) return normalizeTrack(decrypted)
        }
        val plain = normalizeTrack(value)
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
                val parsed = LyricsParser.lrc(raw).withoutEstimatedTiming()
                LyricsFileCodec.validate(parsed)
                parsed.takeIf { it.lines.isNotEmpty() }
            }
        } catch (_: Exception) {
            null
        }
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
        val document = if (isQrc) {
            try {
                LyricsFileCodec.decode(main.toByteArray(Charsets.UTF_8), "lyrics.qrc").document
            } catch (_: IllegalArgumentException) {
                LyricsDocument(metadata = LyricsMetadata(source = source, format = "QRC"))
            }
        } else {
            LyricsParser.lrc(main)
        }
        if (document.lines.isEmpty()) {
            return document.copy(metadata = document.metadata.copy(source = source))
        }

        val toleranceMs = if (isQrc) QRC_AUX_TOLERANCE_MS else LRC_AUX_TOLERANCE_MS
        val transLines = decodeAuxiliary(transRaw)?.lines.orEmpty()
            .filterNot { isCopyrightNotice(it.text) }
        val romaLines = decodeAuxiliary(romaRaw)?.lines.orEmpty()
            .filterNot { isCopyrightNotice(it.text) }

        val transMatches = alignAuxiliary(document.lines, transLines, toleranceMs) { it.translation.isBlank() }
        val romaMatches = alignAuxiliary(document.lines, romaLines, toleranceMs) { it.romanization.isBlank() }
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
     * Aligns auxiliary lines to main lines 1-to-1:
     * 1. Locks exact timestamp matches (`delta == 0`) first in order.
     * 2. Matches remaining pairs by smallest timestamp distance within [toleranceMs]
     *    using an O((M + A) log (M + A)) adjacent-pair heap over the merged timeline.
     */
    private fun alignAuxiliary(
        mainLines: List<LyricLine>,
        auxLines: List<LyricLine>,
        toleranceMs: Long,
        isAvailable: (LyricLine) -> Boolean,
    ): IntArray {
        val matched = IntArray(mainLines.size) { -1 }
        if (mainLines.isEmpty() || auxLines.isEmpty()) return matched

        val auxUsedPass1 = BooleanArray(auxLines.size)
        val phase2Matched = BooleanArray(mainLines.size)

        // Pass 1: exact timestamp matches first, 1-to-1 in order.
        var mainIdx = 0
        var auxIdx = 0
        while (mainIdx < mainLines.size && auxIdx < auxLines.size) {
            if (!isAvailable(mainLines[mainIdx])) {
                mainIdx++
                continue
            }
            val mainTime = mainLines[mainIdx].startTimeMs
            val auxTime = auxLines[auxIdx].startTimeMs
            when {
                mainTime < auxTime -> mainIdx++
                mainTime > auxTime -> auxIdx++
                else -> {
                    matched[mainIdx] = auxIdx
                    auxUsedPass1[auxIdx] = true
                    mainIdx++
                    auxIdx++
                }
            }
        }

        if (toleranceMs <= 0L) return matched

        // Pass 2: globally closest 1-to-1 tolerance matches among remaining lines.
        val remainingMain = IntArray(mainLines.size)
        var mainCount = 0
        for (i in mainLines.indices) {
            if (matched[i] < 0 && isAvailable(mainLines[i])) {
                remainingMain[mainCount++] = i
            }
        }
        val remainingAux = IntArray(auxLines.size)
        var auxCount = 0
        for (j in auxLines.indices) {
            if (!auxUsedPass1[j]) {
                remainingAux[auxCount++] = j
            }
        }
        if (mainCount == 0 || auxCount == 0) return matched

        val total = mainCount + auxCount
        val nodeIsMain = BooleanArray(total)
        val nodeIndex = IntArray(total)
        val nodeTime = LongArray(total)
        var m = 0
        var a = 0
        var k = 0
        while (m < mainCount && a < auxCount) {
            val mTime = mainLines[remainingMain[m]].startTimeMs
            val aTime = auxLines[remainingAux[a]].startTimeMs
            if (mTime <= aTime) {
                nodeIsMain[k] = true
                nodeIndex[k] = remainingMain[m]
                nodeTime[k] = mTime
                m++
            } else {
                nodeIsMain[k] = false
                nodeIndex[k] = remainingAux[a]
                nodeTime[k] = aTime
                a++
            }
            k++
        }
        while (m < mainCount) {
            nodeIsMain[k] = true
            nodeIndex[k] = remainingMain[m]
            nodeTime[k] = mainLines[remainingMain[m]].startTimeMs
            m++
            k++
        }
        while (a < auxCount) {
            nodeIsMain[k] = false
            nodeIndex[k] = remainingAux[a]
            nodeTime[k] = auxLines[remainingAux[a]].startTimeMs
            a++
            k++
        }

        val prev = IntArray(total) { it - 1 }
        val next = IntArray(total) { if (it + 1 < total) it + 1 else -1 }
        val alive = BooleanArray(total) { true }

        data class Candidate(
            val delta: Long,
            val mainIdx: Int,
            val auxIdx: Int,
            val leftNode: Int,
            val rightNode: Int,
        ) : Comparable<Candidate> {
            override fun compareTo(other: Candidate): Int {
                val deltaCmp = delta.compareTo(other.delta)
                if (deltaCmp != 0) return deltaCmp
                val mainCmp = mainIdx.compareTo(other.mainIdx)
                if (mainCmp != 0) return mainCmp
                return auxIdx.compareTo(other.auxIdx)
            }
        }

        val queue = PriorityQueue<Candidate>()
        fun offerAdjacent(left: Int, right: Int) {
            if (left < 0 || right < 0 || nodeIsMain[left] == nodeIsMain[right]) return
            val delta = abs(nodeTime[left] - nodeTime[right])
            if (delta > toleranceMs) return
            val mIdx = if (nodeIsMain[left]) nodeIndex[left] else nodeIndex[right]
            val aIdx = if (nodeIsMain[left]) nodeIndex[right] else nodeIndex[left]
            queue.add(Candidate(delta, mIdx, aIdx, left, right))
        }

        for (i in 0 until total - 1) {
            offerAdjacent(i, i + 1)
        }

        while (queue.isNotEmpty()) {
            val best = queue.poll() ?: break
            val left = best.leftNode
            val right = best.rightNode
            if (!alive[left] || !alive[right]) continue
            matched[best.mainIdx] = best.auxIdx
            phase2Matched[best.mainIdx] = true
            alive[left] = false
            alive[right] = false
            val before = prev[left]
            val after = next[right]
            if (before >= 0) next[before] = after
            if (after >= 0) prev[after] = before
            offerAdjacent(before, after)
        }

        // Preserve monotonic order within equal-timestamp main groups for Pass-2 matches.
        var start = 0
        while (start < mainLines.size) {
            val time = mainLines[start].startTimeMs
            var end = start + 1
            while (end < mainLines.size && mainLines[end].startTimeMs == time) end++
            if (end - start > 1) {
                val availSlots = mutableListOf<Int>()
                val assignedAux = mutableListOf<Int>()
                for (i in start until end) {
                    if (isAvailable(mainLines[i]) && (matched[i] < 0 || phase2Matched[i])) {
                        availSlots += i
                        if (phase2Matched[i] && matched[i] >= 0) {
                            assignedAux += matched[i]
                        }
                    }
                }
                if (assignedAux.isNotEmpty()) {
                    assignedAux.sort()
                    for (slot in availSlots) {
                        matched[slot] = -1
                        phase2Matched[slot] = false
                    }
                    for (idx in assignedAux.indices) {
                        val slot = availSlots[idx]
                        matched[slot] = assignedAux[idx]
                        phase2Matched[slot] = true
                    }
                }
            }
            start = end
        }

        // Preserve monotonic order within equal-timestamp aux groups for Pass-2 matches.
        val auxToMain = IntArray(auxLines.size) { -1 }
        for (i in mainLines.indices) {
            if (phase2Matched[i] && matched[i] >= 0) {
                auxToMain[matched[i]] = i
            }
        }
        var auxStart = 0
        while (auxStart < auxLines.size) {
            val time = auxLines[auxStart].startTimeMs
            var auxEnd = auxStart + 1
            while (auxEnd < auxLines.size && auxLines[auxEnd].startTimeMs == time) auxEnd++
            if (auxEnd - auxStart > 1) {
                val availAux = mutableListOf<Int>()
                val pairedMains = mutableListOf<Int>()
                for (j in auxStart until auxEnd) {
                    if (!auxUsedPass1[j]) {
                        availAux += j
                        if (auxToMain[j] >= 0) {
                            pairedMains += auxToMain[j]
                        }
                    }
                }
                if (pairedMains.isNotEmpty()) {
                    pairedMains.sort()
                    for (idx in pairedMains.indices) {
                        matched[pairedMains[idx]] = availAux[idx]
                    }
                }
            }
            auxStart = auxEnd
        }

        return matched
    }
}
