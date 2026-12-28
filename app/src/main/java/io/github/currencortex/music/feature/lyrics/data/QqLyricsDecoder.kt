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
    private val QRC_HEX = Regex("[0-9A-Fa-f]+")
    private val TIMESTAMP = Regex("\\[\\d{1,4}:\\d{1,2}(?:\\.\\d{1,3})?]")
    private val COLON_FRACTION_TIMESTAMP = Regex("\\[(\\d{1,4}:[0-5]?\\d):(\\d{1,3})]")
    private val ENTITY = Regex("&(#(?:x[0-9a-fA-F]{1,6}|[0-9]{1,7})|amp|lt|gt|quot|apos|nbsp);")
    private val QRC_ROW = Regex("^\\[\\d+,\\d+]", RegexOption.MULTILINE)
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
        val text = entities(value).replace("\r\n", "\n").replace('\r', '\n')
        return COLON_FRACTION_TIMESTAMP.replace(text) { "[${it.groupValues[1]}.${it.groupValues[2]}]" }
    }

    fun isEncryptedQrcHex(value: String): Boolean {
        val compact = value.filterNot(Char::isWhitespace)
        return compact.length >= 16 && compact.length % 16 == 0 &&
            compact.length <= LyricsFileCodec.MAX_BYTES * 2 && QRC_HEX.matches(compact)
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
        val extension = if (trimmed.contains("LyricContent=") || QRC_ROW.containsMatchIn(trimmed)) "qrc" else "lrc"
        return try {
            LyricsFileCodec.decode(raw.toByteArray(Charsets.UTF_8), "auxiliary.$extension").document
        } catch (_: Exception) {
            null
        }
    }

    fun parseDocument(
        mainRaw: String,
        transRaw: String,
        romaRaw: String,
        isQrcHint: Boolean,
        source: String,
    ): LyricsDocument {
        val main = decodeTrack(mainRaw)
        if (main.isBlank()) return LyricsDocument(metadata = LyricsMetadata(source = source))
        val isQrc = isQrcHint || main.contains("LyricContent=") || QRC_ROW.containsMatchIn(main)
        val document = if (isQrc) {
            LyricsFileCodec.decode(main.toByteArray(Charsets.UTF_8), "lyrics.qrc").document
        } else {
            LyricsParser.lrc(main)
        }
        if (document.lines.isEmpty()) return document

        val toleranceMs = if (isQrc) QRC_AUX_TOLERANCE_MS else LRC_AUX_TOLERANCE_MS
        val transLines = decodeAuxiliary(transRaw)?.lines.orEmpty()
            .filterNot { isCopyrightNotice(it.text) }
        val romaLines = decodeAuxiliary(romaRaw)?.lines.orEmpty()

        val usedTrans = if (isQrc) null else mutableSetOf<Int>()
        val usedRoma = if (isQrc) null else mutableSetOf<Int>()
        val mergedLines = document.lines.map { line ->
            val trans = line.translation.ifBlank {
                nearestLine(transLines, line.startTimeMs, toleranceMs, usedTrans)
                    ?.let { cleanTranslation(it.text) }.orEmpty()
            }
            val roma = line.romanization.ifBlank {
                nearestLine(romaLines, line.startTimeMs, toleranceMs, usedRoma)
                    ?.text?.trim().orEmpty()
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
        if (payload["lines"] is JsonArray || raw(payload["yrc"]).isNotBlank()) {
            return LyricsParser.parse(payload)
        }
        val qrc = raw(payload["qrc"])
        val lrc = raw(payload["lrc"])
        val tlyric = raw(payload["tlyric"])
        val romalrc = raw(payload["romalrc"])
        val source = raw(payload["source"]).ifBlank { "QQ 音乐直连" }
        return when {
            qrc.isNotBlank() -> parseDocument(qrc, tlyric, romalrc, isQrcHint = true, source = source)
                .withoutEstimatedTiming()
            lrc.isNotBlank() -> parseDocument(lrc, tlyric, romalrc, isQrcHint = false, source = source)
                .withoutEstimatedTiming()
            else -> LyricsParser.parse(payload)
        }
    }

    private fun raw(element: JsonElement?): String = when (element) {
        is JsonPrimitive -> element.contentOrNull.orEmpty()
        is JsonObject -> (element["lyric"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        else -> ""
    }

    private fun nearestLine(
        lines: List<LyricLine>,
        timeMs: Long,
        toleranceMs: Long,
        used: MutableSet<Int>?,
    ): LyricLine? {
        if (lines.isEmpty()) return null
        var low = 0
        var high = lines.lastIndex
        while (low <= high) {
            val middle = (low + high) ushr 1
            val delta = lines[middle].startTimeMs - timeMs
            when {
                delta < 0 -> low = middle + 1
                delta > 0 -> high = middle - 1
                else -> {
                    if (used == null || used.add(middle)) return lines[middle]
                    low = middle + 1
                    high = middle - 1
                    break
                }
            }
        }
        var bestIdx = -1
        var bestDelta = toleranceMs + 1
        var left = high
        while (left >= 0) {
            val delta = abs(lines[left].startTimeMs - timeMs)
            if (delta > toleranceMs) break
            if (used == null || left !in used) {
                if (delta < bestDelta) {
                    bestDelta = delta
                    bestIdx = left
                }
                break
            }
            left--
        }
        var right = low
        while (right < lines.size) {
            val delta = abs(lines[right].startTimeMs - timeMs)
            if (delta > toleranceMs) break
            if (used == null || right !in used) {
                if (delta < bestDelta) {
                    bestDelta = delta
                    bestIdx = right
                }
                break
            }
            right++
        }
        if (bestIdx < 0) return null
        used?.add(bestIdx)
        return lines[bestIdx]
    }
}
