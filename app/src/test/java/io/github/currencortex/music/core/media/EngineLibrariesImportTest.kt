package io.github.currencortex.music.core.media

import io.github.currencortex.music.data.effects.NcaeDecoder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EngineLibrariesImportTest {

    private fun arm64Elf(tag: String): ByteArray {
        val header = ByteArray(64)
        header[0] = 0x7F
        header[1] = 'E'.code.toByte()
        header[2] = 'L'.code.toByte()
        header[3] = 'F'.code.toByte()
        header[4] = 2 // ELFCLASS64
        header[5] = 1 // ELFDATA2LSB
        header[18] = 183.toByte() // EM_AARCH64 (0xB7)
        header[19] = 0
        val payload = tag.toByteArray(Charsets.UTF_8)
        return header + payload
    }

    private fun encodeNcae(payload: ByteArray, type: Int = 1): ByteArray {
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        val compressedOut = ByteArrayOutputStream()
        try {
            deflater.setInput(payload)
            deflater.finish()
            val buf = ByteArray(1024)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                compressedOut.write(buf, 0, n)
            }
        } finally {
            deflater.end()
        }
        val compressed = compressedOut.toByteArray()
        val keyRaw = byteArrayOf(11, 22, 33, 44, 55) // length 5: (5 + 3) % 4 == 0
        val key = (0 until keyRaw.size).filter { it != 4 }.map { (keyRaw[it].toInt() and 255) xor (keyRaw[4].toInt() and 255) }
        val box = IntArray(256) { it }
        var j = 0
        repeat(256) { i ->
            j = (j + box[i] + key[i % key.size]) and 255
            val swap = box[i]; box[i] = box[j]; box[j] = swap
        }
        val encrypted = ByteArray(compressed.size) { i ->
            val index = (i + 1) and 255
            ((compressed[i].toInt() and 255) xor box[(box[(box[index] + index) and 255] + box[index]) and 255]).toByte()
        }
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(78, 67, 65, 69)) // "NCAE"
        val len = encrypted.size.toLong()
        repeat(4) { i -> out.write(((len shr (8 * i)) and 0xFF).toInt()) }
        out.write(ByteArray(6)) // reserved bytes 8..13
        out.write(type and 0xFF)
        out.write((type shr 8) and 0xFF)
        out.write(keyRaw.size)
        out.write(keyRaw)
        out.write(encrypted)
        return out.toByteArray()
    }

    private fun writeZip(dir: File, name: String, entries: Map<String, ByteArray>): File {
        val file = File(dir, name)
        ZipOutputStream(file.outputStream()).use { zos ->
            entries.forEach { (entryName, data) ->
                zos.putNextEntry(ZipEntry(entryName))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return file
    }

    @Test
    fun `netease import accepts arbitrary arm64 engine version and variant smartae filename`() {
        val tmp = Files.createTempDirectory("netease-import-test").toFile()
        try {
            val smartPayload = """{"preset":"v9.6.0"}""".toByteArray(Charsets.UTF_8)
            val smartNcae = encodeNcae(smartPayload, type = 1)
            assertEquals(1, NcaeDecoder.decode(smartNcae).type)

            val apk = writeZip(
                tmp,
                "netease-9.6.0.apk",
                mapOf(
                    "lib/arm64-v8a/libneaudioeffects.so" to arm64Elf("netease-9.6.0-engine"),
                    "lib/arm64-v8a/libc++_shared.so" to arm64Elf("netease-9.6.0-cpp"),
                    "lib/arm64-v8a/libMNN.so" to arm64Elf("netease-9.6.0-mnn"),
                    "lib/arm64-v8a/libMNN_Express.so" to arm64Elf("netease-9.6.0-mnn-express"),
                    "lib/arm64-v8a/libCore_MNN_JNI.so" to arm64Elf("netease-9.6.0-mnn-jni"),
                    "assets/audioeffect/preinstall/smartae/-110#6#deadbeef000000000000000000000000" to smartNcae,
                ),
            )

            val extracted = NeteaseEngineLibraries.extractFromApks(listOf(apk), requireRuntime = true)
            assertTrue("libneaudioeffects.so" in extracted)
            assertTrue("libc++_shared.so" in extracted)
            assertTrue("libMNN.so" in extracted)
            assertTrue("libMNN_Express.so" in extracted)
            assertTrue("libCore_MNN_JNI.so" in extracted)
            assertArrayEquals(smartPayload, NcaeDecoder.decode(extracted.getValue("smartae.ncae")).bytes)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `netease import supports split apks and optional runtime when app packages libc++`() {
        val tmp = Files.createTempDirectory("netease-split-test").toFile()
        try {
            val baseApk = writeZip(
                tmp,
                "base.apk",
                mapOf(
                    "assets/audioeffect/preinstall/smartae/-110#6#1234567890abcdef" to encodeNcae("""{"ok":true}""".toByteArray()),
                ),
            )
            val abiSplitApk = writeZip(
                tmp,
                "split_config.arm64_v8a.apk",
                mapOf(
                    "lib/arm64-v8a/libneaudioeffects.so" to arm64Elf("split-engine"),
                    "lib/arm64-v8a/libMNN.so" to arm64Elf("split-mnn"),
                    "lib/arm64-v8a/libMNN_Express.so" to arm64Elf("split-mnn-express"),
                    "lib/arm64-v8a/libCore_MNN_JNI.so" to arm64Elf("split-mnn-jni"),
                ),
            )

            val extracted = NeteaseEngineLibraries.extractFromApks(listOf(baseApk, abiSplitApk), requireRuntime = false)
            assertTrue("libneaudioeffects.so" in extracted)
            assertFalse("libc++_shared.so" in extracted)
            assertTrue("smartae.ncae" in extracted)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `netease import rejects non-arm64 native library`() {
        val tmp = Files.createTempDirectory("netease-invalid-elf").toFile()
        try {
            val apk = writeZip(
                tmp,
                "bad.apk",
                mapOf(
                    "lib/arm64-v8a/libneaudioeffects.so" to "not-an-elf".toByteArray(),
                    "lib/arm64-v8a/libMNN.so" to arm64Elf("mnn"),
                    "lib/arm64-v8a/libMNN_Express.so" to arm64Elf("mnn-express"),
                    "lib/arm64-v8a/libCore_MNN_JNI.so" to arm64Elf("mnn-jni"),
                ),
            )
            try {
                NeteaseEngineLibraries.extractFromApks(listOf(apk), requireRuntime = false)
                fail("Expected IllegalArgumentException for non-ELF library")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message.orEmpty().contains("格式无效"))
            }
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `kugou import accepts arbitrary arm64 version without obfuscated ui resources`() {
        val tmp = Files.createTempDirectory("kugou-import-test").toFile()
        val installDir = File(tmp, "installed")
        try {
            val apk = writeZip(
                tmp,
                "kugou-21.0.0.apk",
                mapOf(
                    "lib/arm64-v8a/libeffect0.so" to arm64Elf("kugou-21-effect0"),
                    "lib/arm64-v8a/libviper4android.so" to arm64Elf("kugou-21-v4a"),
                    "lib/arm64-v8a/libvipercreativecore.so" to arm64Elf("kugou-21-cc"),
                    "assets/soundeffect/3d_output2.vpf" to "vpf-data".toByteArray(),
                ),
            )
            KugouEngineLibraries.extractAndInstall(installDir, listOf(apk))
            assertTrue(KugouEngineLibraries.filesPresentAndVerified(installDir))
            assertTrue(File(installDir, "3d_output2.vpf").isFile)
        } finally {
            tmp.deleteRecursively()
        }
    }
}
