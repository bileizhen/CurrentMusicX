package io.github.currencortex.music.feature.lyrics.data

import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import io.github.currencortex.music.feature.lyrics.model.LyricLine
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.KeyNotFoundException
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagTextField
import org.jaudiotagger.tag.wav.WavTag
import java.io.IOException
import java.util.Locale

internal class EmbeddedLyricsReadException(cause: Throwable) :
    IOException("无法读取音频文件中的歌词标签", cause)

internal class EmbeddedLyricsDecodeException :
    IOException("音频文件包含歌词，但格式或时间轴无法识别")

/** Keep extraction separate from parsing: a damaged first tag must not hide a valid later tag. */
internal fun embeddedLyricsCandidates(audioTag: Tag?): List<String> {
    val tag = (audioTag as? WavTag)?.getID3Tag() ?: audioTag ?: return emptyList()
    val candidates = linkedSetOf<String>()
    fun add(value: String) {
        if (candidates.size < MAX_EMBEDDED_CANDIDATES && value.isNotBlank()) candidates.add(value)
    }
    // The generic key handles container-specific ID3/MP4 fields and multiple language entries.
    try {
        tag.getAll(FieldKey.LYRICS).asSequence().filterNotNull().take(MAX_EMBEDDED_CANDIDATES).forEach(::add)
    } catch (_: KeyNotFoundException) {
        // Some containers only expose their custom textual keys.
    }
    val fields = tag.fields
    while (fields.hasNext() && candidates.size < MAX_EMBEDDED_CANDIDATES) {
        val field = fields.next()
        if (field is TagTextField && field.id?.uppercase(Locale.ROOT)?.filterNot {
                it == ' ' || it == '_' || it == '-'
            } in EMBEDDED_LYRIC_KEYS) field.content?.let(::add)
    }
    return candidates.toList()
}

/** Prefer a usable time axis to a plain-text copy, while preserving tag order among equal candidates. */
internal fun decodeEmbeddedLyricsCandidates(candidates: List<String>, durationMs: Long,
    checkActive: () -> Unit = {}): LyricsDocument? {
    var plain: LyricsDocument? = null
    var timed: LyricsDocument? = null
    var sawContent = false
    for (raw in candidates.take(MAX_EMBEDDED_CANDIDATES)) {
        checkActive()
        if (raw.isBlank()) continue
        // Check character length first so a huge tag is not copied just to reject it.
        if (raw.length > LyricsFileCodec.MAX_BYTES) { sawContent = true; continue }
        if (raw.lineSequence().all {
                val row = it.removePrefix("\uFEFF").trim()
                row.isBlank() || embeddedHeader.matches(row) || emptyBackground.matches(row)
            }) continue
        sawContent = true
        val bytes = raw.toByteArray(Charsets.UTF_8)
        if (bytes.size > LyricsFileCodec.MAX_BYTES) continue
        val parsed = runCatching { LyricsFileCodec.decode(bytes, "embedded.lrc").document }.getOrNull()
        checkActive()
        if (parsed != null && parsed.lines.isNotEmpty()) {
            if (parsed.hasWordTiming) return parsed
            if (timed == null) timed = parsed
        } else if (plain == null) {
            plain = decodeUntimedEmbeddedLyrics(raw, durationMs)
        }
    }
    checkActive()
    return timed ?: plain ?: if (sawContent) throw EmbeddedLyricsDecodeException() else null
}

/** Untimed tags remain one static block; no artificial line or word timestamps. */
internal fun decodeEmbeddedLyrics(raw: String, durationMs: Long): LyricsDocument? {
    if (raw.isBlank() || raw.length > LyricsFileCodec.MAX_BYTES ||
        raw.toByteArray(Charsets.UTF_8).size > LyricsFileCodec.MAX_BYTES) return null
    val timed = runCatching { LyricsFileCodec.decode(raw.toByteArray(Charsets.UTF_8), "embedded.lrc").document }.getOrNull()
    return timed?.takeIf { it.lines.isNotEmpty() } ?: decodeUntimedEmbeddedLyrics(raw, durationMs)
}

private fun decodeUntimedEmbeddedLyrics(raw: String, durationMs: Long): LyricsDocument? {
    val text = raw.removePrefix("\uFEFF").trim()
    // A malformed timed document should fall back to other sources, not display markup as lyrics.
    if (timedEmbeddedMarkup.containsMatchIn(text) || text.contains("\"folia-lyricdata\"")) return null
    val plain = text.lineSequence().filterNot { embeddedHeader.matches(it.trim()) }.joinToString("\n").trim()
    if (plain.isBlank()) return null
    return runCatching {
        LyricsDocument(listOf(LyricLine(0, durationMs.coerceAtLeast(1), plain))).also(LyricsFileCodec::validate)
    }.getOrNull()
}

private const val MAX_EMBEDDED_CANDIDATES = 16
private val EMBEDDED_LYRIC_KEYS = setOf("LYRICS", "UNSYNCEDLYRICS", "SYNCEDLYRICS")

/**
 * Read FLAC lyric comments straight from the VORBIS_COMMENT block. jaudiotagger decodes the
 * PICTURE block with javax.imageio while constructing FlacTag, which Android does not provide,
 * so tagged FLACs with cover art fail there even though the lyrics are perfectly readable.
 */
internal fun flacEmbeddedLyricsCandidates(file: java.io.File): List<String> {
    val candidates = linkedSetOf<String>()
    try {
        java.io.RandomAccessFile(file, "r").use { raf ->
            val magic = ByteArray(4)
            raf.readFully(magic)
            if (!magic.contentEquals("fLaC".toByteArray(Charsets.US_ASCII))) return emptyList()
            while (candidates.size < MAX_EMBEDDED_CANDIDATES) {
                val header = raf.read()
                if (header < 0) break
                val last = header and 0x80 != 0
                val type = header and 0x7F
                val length = (raf.read() shl 16) or (raf.read() shl 8) or raf.read()
                // Only the comment block is read into memory; a larger cover before it is skipped.
                if (length < 0 || type == 4 && length > LyricsFileCodec.MAX_BYTES) break
                if (type == 4) {
                    val data = ByteArray(length)
                    raf.readFully(data)
                    readVorbisLyrics(data, candidates)
                } else {
                    raf.seek(raf.filePointer + length)
                }
                if (last) break
            }
        }
    } catch (_: Exception) {
        return candidates.toList()
    }
    return candidates.toList()
}

private fun readVorbisLyrics(data: ByteArray, candidates: LinkedHashSet<String>) {
    var offset = 0
    fun le32(): Int {
        if (offset + 4 > data.size) throw IOException("truncated vorbis comment")
        val value = (data[offset].toInt() and 255) or ((data[offset + 1].toInt() and 255) shl 8) or
            ((data[offset + 2].toInt() and 255) shl 16) or ((data[offset + 3].toInt() and 255) shl 24)
        offset += 4
        return value
    }
    val vendorLength = le32()
    offset += vendorLength
    val count = le32()
    repeat(count) {
        val length = le32()
        if (length < 0 || offset + length > data.size) throw IOException("truncated vorbis comment")
        val entry = String(data, offset, length, Charsets.UTF_8)
        offset += length
        val key = entry.substringBefore('=').uppercase(Locale.ROOT)
        if (key in EMBEDDED_LYRIC_KEYS && candidates.size < MAX_EMBEDDED_CANDIDATES) {
            val value = entry.substringAfter('=', "")
            if (value.isNotBlank()) candidates.add(value)
        }
    }
}

/**
 * Read lyric comments from the OpusTags packet of an Ogg Opus file; null when the file is not one.
 * jaudiotagger only understands Ogg Vorbis, so every Opus file failed there.
 */
internal fun opusEmbeddedLyricsCandidates(file: java.io.File): List<String>? {
    val candidates = linkedSetOf<String>()
    val isOpus = readOpusComments(file, EMBEDDED_LYRIC_KEYS, LyricsFileCodec.MAX_BYTES) { _, value ->
        if (value.isNotBlank()) candidates.add(value)
        candidates.size < MAX_EMBEDDED_CANDIDATES
    }
    return if (isOpus) candidates.toList() else null
}

/**
 * Passes the comments named in [keys] (upper case) to [onComment] until it returns false; the result
 * is false when the file is not Ogg Opus. The packet usually also holds the cover as base64 and then
 * spans many pages: other comments, and those longer than [maxBytes], are skipped unread.
 */
internal fun readOpusComments(file: java.io.File, keys: Set<String>, maxBytes: Int,
    onComment: (key: String, value: String) -> Boolean): Boolean =
    java.io.FileInputStream(file).buffered().use { input ->
        val packets = OggPacketReader(java.io.DataInputStream(input))
        val isOpus = try {
            packets.nextPacket()
            packets.read(8).contentEquals("OpusHead".toByteArray(Charsets.US_ASCII))
        } catch (_: IOException) { false }
        if (!isOpus) return false
        val longestKey = keys.maxOf(String::length)
        try {
            packets.nextPacket()
            if (packets.read(8).contentEquals("OpusTags".toByteArray(Charsets.US_ASCII))) {
                packets.skip(packets.le32()) // vendor string
                val count = packets.le32()
                var index = 0
                while (index++ < count) {
                    val length = packets.le32()
                    val head = packets.read(minOf(length, longestKey + 1))
                    val rest = length - head.size
                    val separator = head.indexOf('='.code.toByte())
                    val key = if (separator < 0) "" else
                        String(head, 0, separator, Charsets.US_ASCII).uppercase(Locale.ROOT)
                    if (key in keys && length <= maxBytes) {
                        val bytes = head.copyOfRange(separator + 1, head.size) + packets.read(rest)
                        if (!onComment(key, String(bytes, Charsets.UTF_8))) break
                    } else packets.skip(rest)
                }
            }
        } catch (_: IOException) {
            // A truncated packet still yields the comments read so far.
        }
        true
    }

/** Joins the packets of the first logical stream across pages; never reads past the current packet. */
private class OggPacketReader(private val input: java.io.DataInputStream) {
    private val scratch = ByteArray(255)
    private var serial: Int? = null
    private var lacing = ByteArray(0)
    private var segment = 0
    private var left = 0
    private var continues = false

    fun nextPacket() {
        while (advance()) skip(left)
        continues = true
    }

    fun read(length: Int): ByteArray {
        if (length < 0) throw IOException("invalid ogg packet length")
        val data = ByteArray(length)
        var offset = 0
        while (offset < length) {
            if (!advance()) throw IOException("truncated ogg packet")
            val count = minOf(left, length - offset)
            input.readFully(data, offset, count)
            left -= count
            offset += count
        }
        return data
    }

    fun skip(length: Int) {
        if (length < 0) throw IOException("invalid ogg packet length")
        var pending = length
        while (pending > 0) {
            if (!advance()) throw IOException("truncated ogg packet")
            val count = minOf(left, pending)
            input.readFully(scratch, 0, count)
            left -= count
            pending -= count
        }
    }

    fun le32(): Int = read(4).foldRight(0) { byte, value -> (value shl 8) or (byte.toInt() and 255) }

    /** Moves to the next unread byte of this packet, or returns false at its end. */
    private fun advance(): Boolean {
        while (left == 0) {
            if (!continues) return false
            while (segment == lacing.size) readPage()
            left = lacing[segment++].toInt() and 255
            continues = left == 255
        }
        return true
    }

    private fun readPage() {
        while (true) {
            val header = ByteArray(27)
            input.readFully(header)
            if (String(header, 0, 4, Charsets.US_ASCII) != "OggS") throw IOException("invalid ogg page")
            val table = ByteArray(header[26].toInt() and 255)
            input.readFully(table)
            val pageSerial = (14..17).fold(0) { value, at -> (value shl 8) or (header[at].toInt() and 255) }
            if (serial == null) serial = pageSerial
            if (pageSerial == serial) {
                lacing = table
                segment = 0
                return
            }
            // A page of another multiplexed stream.
            table.forEach { input.readFully(scratch, 0, it.toInt() and 255) }
        }
    }
}

private val timedEmbeddedMarkup = Regex(
    "(?:\\[|<)\\d+[:,]|\\[bg:|<(?:[\\w.-]+:)?tt(?:\\s|>)|WEBVTT|LyricContent=", RegexOption.IGNORE_CASE,
)
private val emptyBackground = Regex("\\[bg:\\s*]", RegexOption.IGNORE_CASE)
private val embeddedHeader = Regex(
    "\\[(?:ti|ar|al|by|offset|length|re|ve|tool|au|la|encoder|instrumental|x-[a-z0-9_-]+):.*]",
    RegexOption.IGNORE_CASE,
)

/** A small container hint for providers with neither a filename extension nor an audio MIME type. */
internal fun embeddedAudioExtension(header: ByteArray): String? {
    fun at(offset: Int, value: String): Boolean = offset + value.length <= header.size &&
        value.indices.all { header[offset + it].toInt() == value[it].code }
    return when {
        at(0, "fLaC") -> "flac"
        at(4, "ftyp") -> "m4a"
        at(0, "RIFF") && at(8, "WAVE") -> "wav"
        at(0, "FORM") && (at(8, "AIFF") || at(8, "AIFC")) -> "aiff"
        at(0, "OggS") -> if ((0..(header.size - 8)).any { at(it, "OpusHead") }) "opus" else "ogg"
        at(0, "ID3") -> "mp3"
        header.size >= 2 && header[0].toInt() and 0xff == 0xff &&
            header[1].toInt() and 0xe0 == 0xe0 && header[1].toInt() and 0x06 != 0 &&
            header[1].toInt() and 0x18 != 0x08 -> "mp3"
        else -> null
    }
}
