package io.github.currencortex.music.data.qishui

import io.github.currencortex.music.core.download.DownloadCover
import io.github.currencortex.music.core.download.SongTagWriter
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import org.jaudiotagger.audio.mp4.Mp4TagReader
import org.jaudiotagger.tag.FieldKey
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class QishuiCencDecryptionTest {
    @Test
    fun decodesLiveSpadeATokensToExpectedAes128Keys() {
        assertEquals(
            "e424d740a7f1a9fcc5a1a9bfdaf408e9",
            QishuiCencCrypto.decodeSpadeKey("oLwu9me8HPJQtCj6VrIv41CaKtZTnirPUbIty1KHG9ZkmSyEhA==")
                ?.joinToString("") { "%02x".format(it) },
        )
        assertEquals(
            "a3f24e4644d44ca4b359029adfe575dd",
            QishuiCencCrypto.decodeSpadeKey("rLwi9V+9FMFYjRPGb40j9lm8IPZtpiXsd5QL6nWnJelbkxOxsQ==")
                ?.joinToString("") { "%02x".format(it) },
        )
        assertNull(QishuiCencCrypto.decodeSpadeKey(""))
        assertNull(QishuiCencCrypto.decodeSpadeKey("not-valid-base64!!!"))
        assertNull(QishuiCencCrypto.decodeSpadeKey("AAAA"))
    }

    @Test
    fun decryptRangeHandlesFullStreamMisalignedChunksAndRandomAccessSeek() {
        val key = ByteArray(16) { (it + 1).toByte() }
        val sample0 = ByteArray(43) { (it * 7 + 3).toByte() }
        val sample1 = ByteArray(61) { (it * 11 + 5).toByte() }
        val sample2 = ByteArray(35) { (it * 13 + 9).toByte() }
        val iv0 = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08)
        val iv1 = byteArrayOf(0x11, 0x12, 0x13, 0x14, 0x15, 0x16, 0x17, 0x18)
        val iv2 = byteArrayOf(0x21, 0x22, 0x23, 0x24, 0x25, 0x26, 0x27, 0x28)

        val (encryptedMp4, plaintextMp4, moovOffset, moovSize) = buildSyntheticCencMp4(
            origFormat = "fLaC",
            key = key,
            samples = listOf(sample0, sample1, sample2),
            ivs = listOf(iv0, iv1, iv2),
            useSubsamples = false,
            useCo64 = false,
        )

        val moovBytes = encryptedMp4.copyOfRange(moovOffset, moovOffset + moovSize)
        val plan = QishuiCencMp4Decryptor.parseMoov(moovBytes, moovOffset.toLong())
        assertNotNull(plan)
        plan!!

        // 1. Full single-pass decryption matches expected plaintext MP4 byte-for-byte
        val singlePass = encryptedMp4.copyOf()
        plan.decryptRange(0L, singlePass, 0, singlePass.size, key)
        assertArrayEquals(plaintextMp4, singlePass)

        // 2. Arbitrary misaligned small chunks across header patches, sample edges, and AES blocks
        for (chunkSize in listOf(7, 13, 19, 37)) {
            val chunked = encryptedMp4.copyOf()
            var pos = 0
            while (pos < chunked.size) {
                val n = minOf(chunkSize, chunked.size - pos)
                plan.decryptRange(pos.toLong(), chunked, pos, n, key)
                pos += n
            }
            assertArrayEquals("Chunk size $chunkSize failed", plaintextMp4, chunked)
        }

        // 3. Random-access seek directly into the middle of sample 2 (non-16-byte-aligned offset)
        val sample2Start = plaintextMp4.size - sample2.size
        val seekOffset = sample2Start + 19 // offset 19 inside sample 2 (block 1, byte 3)
        val sliceLen = sample2.size - 19
        val seekSlice = encryptedMp4.copyOfRange(seekOffset, seekOffset + sliceLen)
        plan.decryptRange(seekOffset.toLong(), seekSlice, 0, sliceLen, key)
        assertArrayEquals(
            sample2.copyOfRange(19, sample2.size),
            seekSlice,
        )
    }

    @Test
    fun decryptFileInPlaceAndSubsampleCo64Work() {
        val key = ByteArray(16) { (0xA0 + it).toByte() }
        val sample0 = ByteArray(50) { (it * 3 + 1).toByte() }
        val sample1 = ByteArray(48) { (it * 5 + 2).toByte() }
        val iv0 = byteArrayOf(0x31, 0x32, 0x33, 0x34, 0x35, 0x36, 0x37, 0x38)
        val iv1 = byteArrayOf(0x41, 0x42, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48)

        val (encryptedMp4, plaintextMp4, _, _) = buildSyntheticCencMp4(
            origFormat = "mp4a",
            key = key,
            samples = listOf(sample0, sample1),
            ivs = listOf(iv0, iv1),
            useSubsamples = true,
            useCo64 = true,
        )

        val temp: File = Files.createTempFile("qishui-cenc-test-", ".m4a").toFile()
        try {
            temp.writeBytes(encryptedMp4)
            QishuiCencMp4Decryptor.decryptFileInPlace(temp, key)
            assertArrayEquals(plaintextMp4, temp.readBytes())
        } finally {
            temp.delete()
        }
    }

    @Test
    fun songTagWriterTagsDecryptedQishuiFlacInMp4WithoutNpe() {
        val key = ByteArray(16) { (0x10 + it).toByte() }
        val sample0 = ByteArray(48) { (it * 3 + 7).toByte() }
        val sample1 = ByteArray(64) { (it * 5 + 11).toByte() }
        val iv0 = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08)
        val iv1 = byteArrayOf(0x11, 0x12, 0x13, 0x14, 0x15, 0x16, 0x17, 0x18)

        val (encryptedMp4, _, _, _) = buildSyntheticCencMp4(
            origFormat = "fLaC",
            key = key,
            samples = listOf(sample0, sample1),
            ivs = listOf(iv0, iv1),
            useSubsamples = false,
            useCo64 = false,
        )

        val song = Song(
            id = 7001L,
            name = "测试汽水无损",
            artists = "测试歌手",
            album = "测试专辑",
            musicSource = MusicSource.QISHUI,
        )
        val lrc = "[00:00.000]测试歌词\n"
        val cover = DownloadCover(
            bytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()),
            width = 1,
            height = 1,
        )

        val temp: File = Files.createTempFile("qishui-flac-mp4-tag-", ".m4a").toFile()
        try {
            temp.writeBytes(encryptedMp4)
            QishuiCencMp4Decryptor.decryptFileInPlace(temp, key)
            SongTagWriter.write(temp, song, lrc, cover)

            val saved = Mp4TagReader().read(temp.toPath())
            assertEquals("测试汽水无损", saved.getFirst(FieldKey.TITLE))
            assertEquals("测试歌手", saved.getFirst(FieldKey.ARTIST))
            assertEquals("测试专辑", saved.getFirst(FieldKey.ALBUM))
            assertEquals(lrc, saved.getFirst(FieldKey.LYRICS))
            assertArrayEquals(cover.bytes, saved.firstArtwork?.binaryData)
        } finally {
            temp.delete()
        }
    }

    private data class SyntheticMp4(
        val encrypted: ByteArray,
        val plaintext: ByteArray,
        val moovOffset: Int,
        val moovSize: Int,
    )

    private fun buildSyntheticCencMp4(
        origFormat: String,
        key: ByteArray,
        samples: List<ByteArray>,
        ivs: List<ByteArray>,
        useSubsamples: Boolean,
        useCo64: Boolean,
    ): SyntheticMp4 {
        fun box(type: String, payload: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            val dos = DataOutputStream(out)
            dos.writeInt(8 + payload.size)
            dos.writeBytes(type)
            dos.write(payload)
            return out.toByteArray()
        }

        fun fullBox(type: String, version: Int, flags: Int, payload: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            val dos = DataOutputStream(out)
            dos.writeInt((version shl 24) or (flags and 0xFFFFFF))
            dos.write(payload)
            return box(type, out.toByteArray())
        }

        val ftyp = box("ftyp", "isom\u0000\u0000\u0002\u0000isomiso2mp41".toByteArray(Charsets.ISO_8859_1))

        fun buildMoov(chunkOffset: Long, encryptedVariant: Boolean): ByteArray {
            val frma = box("frma", origFormat.toByteArray(Charsets.ISO_8859_1))
            val schm = fullBox("schm", 0, 0, "cenc\u0000\u0001\u0000\u0000".toByteArray(Charsets.ISO_8859_1))
            val tencPayload = ByteArrayOutputStream().apply {
                write(byteArrayOf(0, 0, 1, 8))
                write(ByteArray(16) { 0x55 })
            }.toByteArray()
            val tenc = fullBox("tenc", 0, 0, tencPayload)
            val schi = box("schi", tenc)
            val sinf = box(if (encryptedVariant) "sinf" else "free", frma + schm + schi)

            val encaPayload = ByteArray(28) + sinf
            val sampleEntry = box(if (encryptedVariant) "enca" else origFormat, encaPayload)
            val stsd = fullBox("stsd", 0, 0, ByteArrayOutputStream().apply {
                DataOutputStream(this).writeInt(1)
                write(sampleEntry)
            }.toByteArray())

            val stsc = fullBox("stsc", 0, 0, ByteArrayOutputStream().apply {
                val dos = DataOutputStream(this)
                dos.writeInt(1)
                dos.writeInt(1)
                dos.writeInt(samples.size)
                dos.writeInt(1)
            }.toByteArray())

            val stsz = fullBox("stsz", 0, 0, ByteArrayOutputStream().apply {
                val dos = DataOutputStream(this)
                dos.writeInt(0)
                dos.writeInt(samples.size)
                samples.forEach { dos.writeInt(it.size) }
            }.toByteArray())

            val stcoOrCo64 = if (useCo64) {
                fullBox("co64", 0, 0, ByteArrayOutputStream().apply {
                    val dos = DataOutputStream(this)
                    dos.writeInt(1)
                    dos.writeLong(chunkOffset)
                }.toByteArray())
            } else {
                fullBox("stco", 0, 0, ByteArrayOutputStream().apply {
                    val dos = DataOutputStream(this)
                    dos.writeInt(1)
                    dos.writeInt(chunkOffset.toInt())
                }.toByteArray())
            }

            val sencPayload = ByteArrayOutputStream().apply {
                val dos = DataOutputStream(this)
                dos.writeInt(samples.size)
                samples.forEachIndexed { idx, s ->
                    dos.write(ivs[idx])
                    if (useSubsamples) {
                        dos.writeShort(2)
                        val clear0 = 6
                        val enc0 = 18
                        val clear1 = 4
                        val enc1 = s.size - clear0 - enc0 - clear1
                        dos.writeShort(clear0); dos.writeInt(enc0)
                        dos.writeShort(clear1); dos.writeInt(enc1)
                    }
                }
            }.toByteArray()
            val senc = fullBox(if (encryptedVariant) "senc" else "free", if (useSubsamples) 0 else 0, if (useSubsamples) 2 else 0, sencPayload)
            val saio = fullBox(if (encryptedVariant) "saio" else "free", 0, 0, ByteArray(8))
            val saiz = fullBox(if (encryptedVariant) "saiz" else "free", 0, 0, ByteArray(9))

            val stbl = box("stbl", stsd + stsc + stsz + stcoOrCo64 + senc + saio + saiz)
            val minf = box("minf", stbl)
            val mdia = box("mdia", minf)
            val trak = box("trak", mdia)
            return box("moov", trak)
        }

        val dummyMoov = buildMoov(0L, encryptedVariant = true)
        val mdatOffset = ftyp.size + dummyMoov.size
        val chunkOffset = (mdatOffset + 8).toLong()
        val encMoov = buildMoov(chunkOffset, encryptedVariant = true)
        val plainMoov = buildMoov(chunkOffset, encryptedVariant = false)
        assertEquals(encMoov.size, plainMoov.size)

        val keySpec = SecretKeySpec(key, "AES")
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        val encMdatPayload = ByteArrayOutputStream()
        val plainMdatPayload = ByteArrayOutputStream()
        samples.forEachIndexed { idx, sample ->
            plainMdatPayload.write(sample)
            val iv16 = ivs[idx] + ByteArray(8)
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, IvParameterSpec(iv16))
            if (!useSubsamples) {
                encMdatPayload.write(cipher.doFinal(sample))
            } else {
                val clear0 = 6
                val enc0 = 18
                val clear1 = 4
                val enc1 = sample.size - clear0 - enc0 - clear1
                encMdatPayload.write(sample, 0, clear0)
                val encStream = sample.copyOfRange(clear0, clear0 + enc0) +
                    sample.copyOfRange(clear0 + enc0 + clear1, sample.size)
                val encryptedStream = cipher.doFinal(encStream)
                encMdatPayload.write(encryptedStream, 0, enc0)
                encMdatPayload.write(sample, clear0 + enc0, clear1)
                encMdatPayload.write(encryptedStream, enc0, enc1)
            }
        }

        val encMdat = box("mdat", encMdatPayload.toByteArray())
        val plainMdat = box("mdat", plainMdatPayload.toByteArray())
        return SyntheticMp4(
            encrypted = ftyp + encMoov + encMdat,
            plaintext = ftyp + plainMoov + plainMdat,
            moovOffset = ftyp.size,
            moovSize = encMoov.size,
        )
    }
}
