// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.data.qishui

import java.io.File
import java.io.RandomAccessFile
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-Kotlin ISO/IEC 23001-7 (`cenc-aes-ctr`) in-place MP4 decryptor.
 * Preserves exact file size and byte offsets so `stco`/`co64` chunk offsets remain valid
 * for both random-access streaming and full-file download decryption.
 */
object QishuiCencMp4Decryptor {
    const val MAX_MOOV_BYTES = 16 * 1024 * 1024
    private val FREE_TYPE = byteArrayOf('f'.code.toByte(), 'r'.code.toByte(), 'e'.code.toByte(), 'e'.code.toByte())

    data class TopBox(val type: String, val offset: Long, val size: Long, val headerSize: Int) {
        override fun equals(other: Any?): Boolean = other is TopBox &&
            type == other.type && offset == other.offset && size == other.size && headerSize == other.headerSize
        override fun hashCode(): Int = type.hashCode() * 31 + offset.hashCode()
    }

    data class HeaderPatch(val fileOffset: Long, val replacement: ByteArray) {
        override fun equals(other: Any?): Boolean = other is HeaderPatch &&
            fileOffset == other.fileOffset && replacement.contentEquals(other.replacement)
        override fun hashCode(): Int = fileOffset.hashCode() * 31 + replacement.contentHashCode()
    }

    class Mp4CencPlan(
        val headerPatches: List<HeaderPatch>,
        val sampleOffsets: LongArray,
        val sampleSizes: IntArray,
        val ivSize: Int,
        val ivs: ByteArray,
        val subsamples: Array<IntArray?>? = null,
    ) {
        fun decryptRange(fileOffset: Long, buffer: ByteArray, offset: Int, length: Int, key: ByteArray) {
            if (length <= 0) return
            require(key.size == 16) { "AES-128 key must be 16 bytes" }
            val rangeEnd = fileOffset + length

            for (patch in headerPatches) {
                val pStart = patch.fileOffset
                val pEnd = pStart + patch.replacement.size
                val ovStart = maxOf(fileOffset, pStart)
                val ovEnd = minOf(rangeEnd, pEnd)
                if (ovStart < ovEnd) {
                    val srcPos = (ovStart - pStart).toInt()
                    val dstPos = offset + (ovStart - fileOffset).toInt()
                    System.arraycopy(patch.replacement, srcPos, buffer, dstPos, (ovEnd - ovStart).toInt())
                }
            }

            if (sampleOffsets.isEmpty()) return
            var idx = findFirstSample(fileOffset)
            if (idx < 0) return

            val keySpec = SecretKeySpec(key, "AES")
            val iv16 = ByteArray(16)
            val cipher = Cipher.getInstance("AES/CTR/NoPadding")

            while (idx < sampleOffsets.size) {
                val sampleStart = sampleOffsets[idx]
                if (sampleStart >= rangeEnd) break
                val sampleSize = sampleSizes[idx]
                val sampleEnd = sampleStart + sampleSize
                if (sampleEnd > fileOffset && sampleSize > 0) {
                    System.arraycopy(ivs, idx * ivSize, iv16, 0, ivSize)
                    if (ivSize == 8) iv16.fill(0, 8, 16)

                    val subs = subsamples?.get(idx)
                    if (subs == null || subs.isEmpty()) {
                        val ovStart = maxOf(fileOffset, sampleStart)
                        val ovEnd = minOf(rangeEnd, sampleEnd)
                        if (ovStart < ovEnd) {
                            decryptSlice(
                                cipher = cipher,
                                keySpec = keySpec,
                                sampleIv16 = iv16,
                                encStreamPos = ovStart - sampleStart,
                                buffer = buffer,
                                bufOffset = offset + (ovStart - fileOffset).toInt(),
                                sliceLen = (ovEnd - ovStart).toInt(),
                            )
                        }
                    } else {
                        var cursor = sampleStart
                        var encStreamBase = 0L
                        var pairIdx = 0
                        while (pairIdx + 1 < subs.size) {
                            val clearLen = subs[pairIdx]
                            val encLen = subs[pairIdx + 1]
                            cursor += clearLen
                            val encStart = cursor
                            val encEnd = encStart + encLen
                            if (encLen > 0) {
                                val ovStart = maxOf(fileOffset, encStart)
                                val ovEnd = minOf(rangeEnd, encEnd)
                                if (ovStart < ovEnd) {
                                    decryptSlice(
                                        cipher = cipher,
                                        keySpec = keySpec,
                                        sampleIv16 = iv16,
                                        encStreamPos = encStreamBase + (ovStart - encStart),
                                        buffer = buffer,
                                        bufOffset = offset + (ovStart - fileOffset).toInt(),
                                        sliceLen = (ovEnd - ovStart).toInt(),
                                    )
                                }
                                encStreamBase += encLen
                            }
                            cursor = encEnd
                            pairIdx += 2
                        }
                    }
                }
                idx++
            }
        }

        private fun findFirstSample(fileOffset: Long): Int {
            var lo = 0
            var hi = sampleOffsets.size - 1
            var ans = -1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val end = sampleOffsets[mid] + sampleSizes[mid]
                if (end > fileOffset) {
                    ans = mid
                    hi = mid - 1
                } else {
                    lo = mid + 1
                }
            }
            return ans
        }

        private fun decryptSlice(
            cipher: Cipher,
            keySpec: SecretKeySpec,
            sampleIv16: ByteArray,
            encStreamPos: Long,
            buffer: ByteArray,
            bufOffset: Int,
            sliceLen: Int,
        ) {
            if (sliceLen <= 0) return
            val blockIndex = encStreamPos ushr 4
            val innerOffset = (encStreamPos and 0x0FL).toInt()
            val ctrIv = addCounter(sampleIv16, blockIndex)
            cipher.init(Cipher.DECRYPT_MODE, keySpec, IvParameterSpec(ctrIv))
            if (innerOffset == 0) {
                cipher.doFinal(buffer, bufOffset, sliceLen, buffer, bufOffset)
            } else {
                val tmp = ByteArray(innerOffset + sliceLen)
                System.arraycopy(buffer, bufOffset, tmp, innerOffset, sliceLen)
                val dec = cipher.doFinal(tmp)
                System.arraycopy(dec, innerOffset, buffer, bufOffset, sliceLen)
            }
        }
    }

    fun nextTopBox(buf: ByteArray, pos: Int, end: Int): TopBox? {
        if (pos + 8 > end) return null
        val size32 = u32(buf, pos)
        val type = ascii4(buf, pos + 4)
        return when (size32) {
            1L -> {
                if (pos + 16 > end) return null
                val size64 = u64(buf, pos + 8)
                if (size64 < 16L) return null
                TopBox(type, pos.toLong(), size64, 16)
            }
            0L -> TopBox(type, pos.toLong(), (end - pos).toLong(), 8)
            else -> {
                if (size32 < 8L) return null
                TopBox(type, pos.toLong(), size32, 8)
            }
        }
    }

    fun parseMoov(moovBytes: ByteArray, moovFileOffset: Long): Mp4CencPlan? {
        val moovBox = nextTopBox(moovBytes, 0, moovBytes.size) ?: return null
        if (moovBox.type != "moov") return null
        val moovEnd = minOf(moovBytes.size, moovBox.size.toInt())

        val patches = mutableListOf<HeaderPatch>()
        var foundProtectedTrack = false
        var ivSize = 0
        var sampleOffsets: LongArray? = null
        var sampleSizes: IntArray? = null
        var ivs: ByteArray? = null
        var subsamples: Array<IntArray?>? = null

        walkBoxes(moovBytes, moovBox.headerSize, moovEnd) { type, start, end, hdr ->
            when (type) {
                "pssh" -> patches += HeaderPatch(moovFileOffset + start + 4, FREE_TYPE)
                "trak" -> {
                    val parsed = parseTrak(moovBytes, start + hdr, end, moovFileOffset, patches)
                    if (parsed != null) {
                        foundProtectedTrack = true
                        ivSize = parsed.ivSize
                        sampleOffsets = parsed.sampleOffsets
                        sampleSizes = parsed.sampleSizes
                        ivs = parsed.ivs
                        subsamples = parsed.subsamples
                    }
                }
            }
        }

        if (!foundProtectedTrack) return null
        val offsets = sampleOffsets ?: return null
        val sizes = sampleSizes ?: return null
        val ivData = ivs ?: return null
        return Mp4CencPlan(
            headerPatches = patches,
            sampleOffsets = offsets,
            sampleSizes = sizes,
            ivSize = ivSize,
            ivs = ivData,
            subsamples = subsamples,
        )
    }

    fun decryptFileInPlace(file: File, key: ByteArray) {
        require(key.size == 16) { "AES-128 key must be 16 bytes" }
        RandomAccessFile(file, "rw").use { raf ->
            val fileLen = raf.length()
            if (fileLen < 16L) return
            var pos = 0L
            val hdrBuf = ByteArray(16)
            var moovOffset = -1L
            var moovSize = -1L
            while (pos + 8 <= fileLen) {
                raf.seek(pos)
                val toRead = minOf(16L, fileLen - pos).toInt()
                raf.readFully(hdrBuf, 0, toRead)
                val size32 = u32(hdrBuf, 0)
                val type = ascii4(hdrBuf, 4)
                val (boxSize, hdrSize) = when (size32) {
                    1L -> {
                        if (toRead < 16) return
                        u64(hdrBuf, 8) to 16
                    }
                    0L -> (fileLen - pos) to 8
                    else -> size32 to 8
                }
                if (boxSize < hdrSize || pos + boxSize > fileLen) break
                if (type == "moov") {
                    moovOffset = pos
                    moovSize = boxSize
                    break
                }
                pos += boxSize
            }
            if (moovOffset < 0 || moovSize <= 8 || moovSize > MAX_MOOV_BYTES) return
            val moovBytes = ByteArray(moovSize.toInt())
            raf.seek(moovOffset)
            raf.readFully(moovBytes)

            val plan = parseMoov(moovBytes, moovOffset) ?: return
            for (patch in plan.headerPatches) {
                raf.seek(patch.fileOffset)
                raf.write(patch.replacement)
            }
            val chunk = ByteArray(64 * 1024)
            var filePos = 0L
            while (filePos < fileLen) {
                val n = minOf(chunk.size.toLong(), fileLen - filePos).toInt()
                raf.seek(filePos)
                raf.readFully(chunk, 0, n)
                plan.decryptRange(filePos, chunk, 0, n, key)
                raf.seek(filePos)
                raf.write(chunk, 0, n)
                filePos += n
            }
        }
    }

    private class ParsedTrack(
        val ivSize: Int,
        val sampleOffsets: LongArray,
        val sampleSizes: IntArray,
        val ivs: ByteArray,
        val subsamples: Array<IntArray?>?,
    )

    private fun parseTrak(
        buf: ByteArray,
        start: Int,
        end: Int,
        baseOffset: Long,
        patches: MutableList<HeaderPatch>,
    ): ParsedTrack? {
        var stblStart = -1
        var stblEnd = -1
        walkBoxes(buf, start, end) { type, bStart, bEnd, hdr ->
            when (type) {
                "pssh" -> patches += HeaderPatch(baseOffset + bStart + 4, FREE_TYPE)
                "mdia" -> walkBoxes(buf, bStart + hdr, bEnd) { mType, mStart, mEnd, mHdr ->
                    if (mType == "minf") walkBoxes(buf, mStart + mHdr, mEnd) { nType, nStart, nEnd, nHdr ->
                        if (nType == "stbl") {
                            stblStart = nStart + nHdr
                            stblEnd = nEnd
                        }
                    }
                }
            }
        }
        if (stblStart < 0) return null

        var origFormat: ByteArray? = null
        var schemeType: String? = null
        var isProtected = 0
        var ivSize = 0
        var stszRange: Pair<Int, Int>? = null
        var stscRange: Pair<Int, Int>? = null
        var stcoRange: Pair<Int, Int>? = null
        var co64Range: Pair<Int, Int>? = null
        var sencRange: Pair<Int, Int>? = null

        walkBoxes(buf, stblStart, stblEnd) { type, bStart, bEnd, hdr ->
            val pStart = bStart + hdr
            when (type) {
                "stsd" -> if (pStart + 8 <= bEnd) {
                    walkBoxes(buf, pStart + 8, bEnd) { eType, eStart, eEnd, eHdr ->
                        if (eType == "enca" && eStart + eHdr + 28 <= eEnd) {
                            val entryVersion = u16(buf, eStart + eHdr + 8)
                            val extra = when (entryVersion) { 1 -> 16; 2 -> 36; else -> 0 }
                            val childStart = eStart + eHdr + 28 + extra
                            if (childStart <= eEnd) {
                                walkBoxes(buf, childStart, eEnd) { cType, cStart, cEnd, cHdr ->
                                    if (cType == "sinf") {
                                        patches += HeaderPatch(baseOffset + cStart + 4, FREE_TYPE)
                                        walkBoxes(buf, cStart + cHdr, cEnd) { sType, sStart, sEnd, sHdr ->
                                            val sp = sStart + sHdr
                                            when (sType) {
                                                "frma" -> if (sp + 4 <= sEnd) {
                                                    origFormat = buf.copyOfRange(sp, sp + 4)
                                                }
                                                "schm" -> if (sp + 8 <= sEnd) {
                                                    schemeType = ascii4(buf, sp + 4)
                                                }
                                                "schi" -> walkBoxes(buf, sp, sEnd) { tType, tStart, tEnd, tHdr ->
                                                    val tp = tStart + tHdr
                                                    if (tType == "tenc" && tp + 8 <= tEnd) {
                                                        isProtected = buf[tp + 6].toInt() and 0xFF
                                                        ivSize = buf[tp + 7].toInt() and 0xFF
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            origFormat?.let { orig ->
                                patches += HeaderPatch(baseOffset + eStart + 4, orig)
                            }
                        }
                    }
                }
                "stsz" -> stszRange = pStart to bEnd
                "stsc" -> stscRange = pStart to bEnd
                "stco" -> stcoRange = pStart to bEnd
                "co64" -> co64Range = pStart to bEnd
                "senc" -> {
                    sencRange = pStart to bEnd
                    patches += HeaderPatch(baseOffset + bStart + 4, FREE_TYPE)
                }
                "saio", "saiz" -> patches += HeaderPatch(baseOffset + bStart + 4, FREE_TYPE)
            }
        }

        if (origFormat == null || schemeType != "cenc" || isProtected == 0) return null
        if (ivSize != 8 && ivSize != 16) return null

        val sampleSizes = stszRange?.let { parseStsz(buf, it.first, it.second) } ?: return null
        val chunkOffsets = co64Range?.let { parseCo64(buf, it.first, it.second) }
            ?: stcoRange?.let { parseStco(buf, it.first, it.second) }
            ?: return null
        val stsc = stscRange?.let { parseStsc(buf, it.first, it.second) } ?: return null
        val sampleOffsets = computeSampleOffsets(sampleSizes, chunkOffsets, stsc) ?: return null
        val (ivs, subsamples) = sencRange?.let { parseSenc(buf, it.first, it.second, sampleSizes.size, ivSize) }
            ?: return null

        return ParsedTrack(ivSize, sampleOffsets, sampleSizes, ivs, subsamples)
    }

    private fun parseStsz(buf: ByteArray, start: Int, end: Int): IntArray? {
        if (start + 12 > end) return null
        val uniformSize = u32(buf, start + 4).toInt()
        val count = u32(buf, start + 8).toInt()
        if (count < 0 || count > 2_000_000) return null
        if (uniformSize != 0) return IntArray(count) { uniformSize }
        if (start + 12L + count * 4L > end) return null
        return IntArray(count) { i -> u32(buf, start + 12 + i * 4).toInt() }
    }

    private fun parseStco(buf: ByteArray, start: Int, end: Int): LongArray? {
        if (start + 8 > end) return null
        val count = u32(buf, start + 4).toInt()
        if (count < 0 || start + 8L + count * 4L > end) return null
        return LongArray(count) { i -> u32(buf, start + 8 + i * 4) }
    }

    private fun parseCo64(buf: ByteArray, start: Int, end: Int): LongArray? {
        if (start + 8 > end) return null
        val count = u32(buf, start + 4).toInt()
        if (count < 0 || start + 8L + count * 8L > end) return null
        return LongArray(count) { i -> u64(buf, start + 8 + i * 8) }
    }

    private class StscEntry(val firstChunk: Long, val samplesPerChunk: Int)

    private fun parseStsc(buf: ByteArray, start: Int, end: Int): List<StscEntry>? {
        if (start + 8 > end) return null
        val count = u32(buf, start + 4).toInt()
        if (count <= 0 || start + 8L + count * 12L > end) return null
        return List(count) { i ->
            val off = start + 8 + i * 12
            StscEntry(u32(buf, off), u32(buf, off + 4).toInt())
        }
    }

    private fun computeSampleOffsets(
        sampleSizes: IntArray,
        chunkOffsets: LongArray,
        stsc: List<StscEntry>,
    ): LongArray? {
        val sampleCount = sampleSizes.size
        val offsets = LongArray(sampleCount)
        var sampleIdx = 0
        var stscIdx = 0
        for (chunkIdx in chunkOffsets.indices) {
            if (sampleIdx >= sampleCount) break
            val oneBasedChunk = chunkIdx + 1L
            while (stscIdx + 1 < stsc.size && oneBasedChunk >= stsc[stscIdx + 1].firstChunk) {
                stscIdx++
            }
            val spc = stsc[stscIdx].samplesPerChunk
            if (spc < 0) return null
            var cur = chunkOffsets[chunkIdx]
            for (j in 0 until spc) {
                if (sampleIdx >= sampleCount) break
                offsets[sampleIdx] = cur
                cur += sampleSizes[sampleIdx]
                sampleIdx++
            }
        }
        return if (sampleIdx == sampleCount) offsets else null
    }

    private fun parseSenc(
        buf: ByteArray,
        start: Int,
        end: Int,
        sampleCount: Int,
        ivSize: Int,
    ): Pair<ByteArray, Array<IntArray?>?>? {
        if (start + 8 > end) return null
        val flags = u32(buf, start) and 0x00FFFFFFL
        val useSubsamples = (flags and 0x02L) != 0L
        val sencCount = u32(buf, start + 4).toInt()
        if (sencCount != sampleCount) return null
        val ivs = ByteArray(sampleCount * ivSize)
        val subs = if (useSubsamples) arrayOfNulls<IntArray>(sampleCount) else null
        var cur = start + 8
        for (i in 0 until sampleCount) {
            if (cur + ivSize > end) return null
            System.arraycopy(buf, cur, ivs, i * ivSize, ivSize)
            cur += ivSize
            if (useSubsamples) {
                if (cur + 2 > end) return null
                val subCount = u16(buf, cur)
                cur += 2
                if (cur + subCount * 6L > end) return null
                val pairs = IntArray(subCount * 2)
                for (k in 0 until subCount) {
                    pairs[k * 2] = u16(buf, cur)
                    pairs[k * 2 + 1] = u32(buf, cur + 2).toInt()
                    cur += 6
                }
                subs!![i] = pairs
            }
        }
        return ivs to subs
    }

    private inline fun walkBoxes(
        buf: ByteArray,
        start: Int,
        end: Int,
        onBox: (type: String, boxStart: Int, boxEnd: Int, headerSize: Int) -> Unit,
    ) {
        var pos = start
        while (pos + 8 <= end) {
            val size32 = u32(buf, pos)
            val type = ascii4(buf, pos + 4)
            val (boxSize, hdrSize) = when (size32) {
                1L -> {
                    if (pos + 16 > end) return
                    u64(buf, pos + 8) to 16
                }
                0L -> (end - pos).toLong() to 8
                else -> size32 to 8
            }
            if (boxSize < hdrSize) return
            val boxEnd = (pos + boxSize).coerceAtMost(end.toLong()).toInt()
            onBox(type, pos, boxEnd, hdrSize)
            if (boxEnd <= pos) return
            pos = boxEnd
        }
    }

    private fun addCounter(iv16: ByteArray, blockOffset: Long): ByteArray {
        val counter = iv16.copyOf()
        var carry = blockOffset
        var idx = 15
        while (idx >= 0 && carry != 0L) {
            val sum = (counter[idx].toInt() and 0xFF) + (carry and 0xFFL)
            counter[idx] = (sum and 0xFF).toByte()
            carry = (carry ushr 8) + (sum ushr 8)
            idx--
        }
        return counter
    }

    private fun ascii4(buf: ByteArray, pos: Int): String =
        String(buf, pos, 4, Charsets.ISO_8859_1)

    private fun u16(buf: ByteArray, pos: Int): Int =
        ((buf[pos].toInt() and 0xFF) shl 8) or (buf[pos + 1].toInt() and 0xFF)

    private fun u32(buf: ByteArray, pos: Int): Long =
        ((buf[pos].toLong() and 0xFF) shl 24) or
            ((buf[pos + 1].toLong() and 0xFF) shl 16) or
            ((buf[pos + 2].toLong() and 0xFF) shl 8) or
            (buf[pos + 3].toLong() and 0xFF)

    private fun u64(buf: ByteArray, pos: Int): Long =
        (u32(buf, pos) shl 32) or u32(buf, pos + 4)
}
