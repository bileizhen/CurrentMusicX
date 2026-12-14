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

    @Test
    fun `netease writeInstallFiles clears stale smartae when new package omits it`() {
        val tmp = Files.createTempDirectory("netease-stale-smart").toFile()
        val installDir = File(tmp, "installed")
        try {
            val smartNcae = encodeNcae("""{"preset":"v1"}""".toByteArray(), type = 1)
            val v1Files = mapOf(
                "libneaudioeffects.so" to arm64Elf("netease-v1-engine"),
                "libMNN.so" to arm64Elf("netease-v1-mnn"),
                "libMNN_Express.so" to arm64Elf("netease-v1-mnn-express"),
                "libCore_MNN_JNI.so" to arm64Elf("netease-v1-mnn-jni"),
                "smartae.ncae" to smartNcae,
            )
            NeteaseEngineLibraries.writeInstallFiles(installDir, v1Files)
            assertTrue(File(installDir, "smartae.ncae").isFile)

            val v2Files = mapOf(
                "libneaudioeffects.so" to arm64Elf("netease-v2-engine"),
                "libMNN.so" to arm64Elf("netease-v2-mnn"),
                "libMNN_Express.so" to arm64Elf("netease-v2-mnn-express"),
                "libCore_MNN_JNI.so" to arm64Elf("netease-v2-mnn-jni"),
            )
            NeteaseEngineLibraries.writeInstallFiles(installDir, v2Files)
            assertFalse(File(installDir, "smartae.ncae").exists())
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `netease stages replacement when active engine is loaded and promotes on restart`() {
        val tmp = Files.createTempDirectory("netease-staged-restart").toFile()
        val installDir = File(tmp, "installed")
        val pendingDir = File(tmp, "pending")
        val backupDir = File(tmp, "backup")
        try {
            val v1Engine = arm64Elf("netease-v1-engine")
            val v1Smart = encodeNcae("""{"preset":"v1"}""".toByteArray(), type = 1)
            val v1Files = mapOf(
                "libneaudioeffects.so" to v1Engine,
                "libMNN.so" to arm64Elf("netease-v1-mnn"),
                "libMNN_Express.so" to arm64Elf("netease-v1-mnn-express"),
                "libCore_MNN_JNI.so" to arm64Elf("netease-v1-mnn-jni"),
                "smartae.ncae" to v1Smart,
            )
            assertTrue(NeteaseEngineLibraries.writeInstallFiles(installDir, v1Files, pendingFolder = pendingDir))

            val v2Engine = arm64Elf("netease-v2-engine")
            val v2Files = mapOf(
                "libneaudioeffects.so" to v2Engine,
                "libMNN.so" to arm64Elf("netease-v2-mnn"),
                "libMNN_Express.so" to arm64Elf("netease-v2-mnn-express"),
                "libCore_MNN_JNI.so" to arm64Elf("netease-v2-mnn-jni"),
            )
            val activatedNow = NeteaseEngineLibraries.writeInstallFiles(
                folder = installDir,
                files = v2Files,
                pendingFolder = pendingDir,
                activeEngineHash = KugouEngineLibraries.digest(v1Engine),
            )
            assertFalse(activatedNow)
            // Active directory remains untouched while v1 is loaded in-process.
            assertArrayEquals(v1Engine, File(installDir, "libneaudioeffects.so").readBytes())
            assertTrue(File(installDir, "smartae.ncae").isFile)
            assertTrue(File(pendingDir, ".ready").isFile)

            // Simulated next app launch promotes staged v2 before System.load and cleans stale smartae.
            assertTrue(NeteaseEngineLibraries.applyPendingUpdate(installDir, pendingDir, backupDir))
            assertArrayEquals(v2Engine, File(installDir, "libneaudioeffects.so").readBytes())
            assertFalse(File(installDir, "smartae.ncae").exists())
            assertFalse(pendingDir.exists())
            assertArrayEquals(v1Engine, File(backupDir, "libneaudioeffects.so").readBytes())

            // Simulated load failure on v2 rolls back to v1 and reports true so loader retries immediately.
            assertTrue(NeteaseEngineLibraries.restoreBackup(installDir, backupDir))
            assertArrayEquals(v1Engine, File(installDir, "libneaudioeffects.so").readBytes())
            assertTrue(File(installDir, "smartae.ncae").isFile)
            assertFalse(backupDir.exists())
            assertFalse(NeteaseEngineLibraries.restoreBackup(installDir, backupDir))
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `kugou stages replacement when active engine is loaded and promotes on restart`() {
        val tmp = Files.createTempDirectory("kugou-staged-restart").toFile()
        val installDir = File(tmp, "installed")
        val pendingDir = File(tmp, "pending")
        val backupDir = File(tmp, "backup")
        try {
            val v1Effect0 = arm64Elf("kugou-v1-effect0")
            val v1V4a = arm64Elf("kugou-v1-v4a")
            val v1Cc = arm64Elf("kugou-v1-cc")
            val v1Apk = writeZip(
                tmp,
                "kugou-v1.apk",
                mapOf(
                    "lib/arm64-v8a/libeffect0.so" to v1Effect0,
                    "lib/arm64-v8a/libviper4android.so" to v1V4a,
                    "lib/arm64-v8a/libvipercreativecore.so" to v1Cc,
                    "assets/soundeffect/3d_output2.vpf" to "v1-vpf".toByteArray(),
                ),
            )
            assertTrue(KugouEngineLibraries.extractAndInstall(installDir, listOf(v1Apk), pendingFolder = pendingDir))
            assertTrue(File(installDir, "3d_output2.vpf").isFile)

            val v2Effect0 = arm64Elf("kugou-v2-effect0")
            val v2Apk = writeZip(
                tmp,
                "kugou-v2.apk",
                mapOf(
                    "lib/arm64-v8a/libeffect0.so" to v2Effect0,
                    "lib/arm64-v8a/libviper4android.so" to arm64Elf("kugou-v2-v4a"),
                    "lib/arm64-v8a/libvipercreativecore.so" to arm64Elf("kugou-v2-cc"),
                ),
            )
            val activeHashes = mapOf(
                "libeffect0.so" to KugouEngineLibraries.digest(v1Effect0),
                "libviper4android.so" to KugouEngineLibraries.digest(v1V4a),
                "libvipercreativecore.so" to KugouEngineLibraries.digest(v1Cc),
            )
            val activatedNow = KugouEngineLibraries.extractAndInstall(
                directory = installDir,
                apks = listOf(v2Apk),
                pendingFolder = pendingDir,
                activeLibraryHashes = activeHashes,
            )
            assertFalse(activatedNow)
            assertArrayEquals(v1Effect0, File(installDir, "libeffect0.so").readBytes())
            assertTrue(File(installDir, "3d_output2.vpf").isFile)
            assertTrue(File(pendingDir, ".ready").isFile)

            // Simulated next app launch promotes staged v2 and cleans stale optional assets.
            assertTrue(KugouEngineLibraries.applyPendingUpdate(installDir, pendingDir, backupDir))
            assertArrayEquals(v2Effect0, File(installDir, "libeffect0.so").readBytes())
            assertFalse(File(installDir, "3d_output2.vpf").exists())
            assertFalse(pendingDir.exists())
            assertArrayEquals(v1Effect0, File(backupDir, "libeffect0.so").readBytes())

            // Simulated load failure on v2 rolls back to v1 and reports true so loader retries immediately.
            assertTrue(KugouEngineLibraries.restoreBackup(installDir, backupDir))
            assertArrayEquals(v1Effect0, File(installDir, "libeffect0.so").readBytes())
            assertTrue(File(installDir, "3d_output2.vpf").isFile)
            assertFalse(backupDir.exists())
            assertFalse(KugouEngineLibraries.restoreBackup(installDir, backupDir))
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `interrupted promotion preserves original known-good backup for netease and kugou`() {
        val tmp = Files.createTempDirectory("interrupted-promotion").toFile()
        try {
            // NetEase: backupDir already holds .backup_ready with v1, installDir has mixed v1/v2, pendingDir still has v2.
            val neInstall = File(tmp, "ne-install").apply { mkdirs() }
            val nePending = File(tmp, "ne-pending").apply { mkdirs() }
            val neBackup = File(tmp, "ne-backup").apply { mkdirs() }
            val neV1 = arm64Elf("ne-v1")
            val neV2 = arm64Elf("ne-v2")
            val neV1Mnn = arm64Elf("ne-v1-mnn")
            val neV2Mnn = arm64Elf("ne-v2-mnn")
            File(neBackup, "libneaudioeffects.so").writeBytes(neV1)
            File(neBackup, "libMNN.so").writeBytes(neV1Mnn)
            File(neBackup, "libMNN_Express.so").writeBytes(neV1Mnn)
            File(neBackup, "libCore_MNN_JNI.so").writeBytes(neV1Mnn)
            File(neBackup, ".backup_ready").writeBytes(byteArrayOf(1))
            // Simulate partial promotion crash: engine is already v2, mood lib is still v1.
            File(neInstall, "libneaudioeffects.so").writeBytes(neV2)
            File(neInstall, "libMNN.so").writeBytes(neV1Mnn)
            File(nePending, "libneaudioeffects.so").writeBytes(neV2)
            File(nePending, "libMNN.so").writeBytes(neV2Mnn)
            File(nePending, "libMNN_Express.so").writeBytes(neV2Mnn)
            File(nePending, "libCore_MNN_JNI.so").writeBytes(neV2Mnn)
            File(nePending, ".ready").writeBytes(byteArrayOf(1))

            assertTrue(NeteaseEngineLibraries.applyPendingUpdate(neInstall, nePending, neBackup))
            assertArrayEquals(neV2, File(neInstall, "libneaudioeffects.so").readBytes())
            assertArrayEquals(neV1, File(neBackup, "libneaudioeffects.so").readBytes())
            assertTrue(NeteaseEngineLibraries.restoreBackup(neInstall, neBackup))
            assertArrayEquals(neV1, File(neInstall, "libneaudioeffects.so").readBytes())
            assertArrayEquals(neV1Mnn, File(neInstall, "libMNN.so").readBytes())

            // Kugou: same interrupted promotion recovery.
            val kgInstall = File(tmp, "kg-install").apply { mkdirs() }
            val kgPending = File(tmp, "kg-pending").apply { mkdirs() }
            val kgBackup = File(tmp, "kg-backup").apply { mkdirs() }
            val kgV1 = arm64Elf("kg-v1")
            val kgV2 = arm64Elf("kg-v2")
            File(kgBackup, "libeffect0.so").writeBytes(kgV1)
            File(kgBackup, "libviper4android.so").writeBytes(kgV1)
            File(kgBackup, "libvipercreativecore.so").writeBytes(kgV1)
            File(kgBackup, ".backup_ready").writeBytes(byteArrayOf(1))
            File(kgInstall, "libeffect0.so").writeBytes(kgV2)
            File(kgInstall, "libviper4android.so").writeBytes(kgV1)
            File(kgPending, "libeffect0.so").writeBytes(kgV2)
            File(kgPending, "libviper4android.so").writeBytes(kgV2)
            File(kgPending, "libvipercreativecore.so").writeBytes(kgV2)
            File(kgPending, ".ready").writeBytes(byteArrayOf(1))

            assertTrue(KugouEngineLibraries.applyPendingUpdate(kgInstall, kgPending, kgBackup))
            assertArrayEquals(kgV2, File(kgInstall, "libeffect0.so").readBytes())
            assertArrayEquals(kgV1, File(kgBackup, "libeffect0.so").readBytes())
            assertTrue(KugouEngineLibraries.restoreBackup(kgInstall, kgBackup))
            assertArrayEquals(kgV1, File(kgInstall, "libeffect0.so").readBytes())
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `interrupted restore marker forces full restore before loading`() {
        val tmp = Files.createTempDirectory("interrupted-restore").toFile()
        try {
            val neInstall = File(tmp, "ne-install").apply { mkdirs() }
            val neBackup = File(tmp, "ne-backup").apply { mkdirs() }
            val v1Engine = arm64Elf("ne-v1")
            val v1Mnn = arm64Elf("ne-v1-mnn")
            val v2Mnn = arm64Elf("ne-v2-mnn")
            File(neBackup, "libneaudioeffects.so").writeBytes(v1Engine)
            File(neBackup, "libMNN.so").writeBytes(v1Mnn)
            File(neBackup, "libMNN_Express.so").writeBytes(v1Mnn)
            File(neBackup, "libCore_MNN_JNI.so").writeBytes(v1Mnn)
            File(neBackup, ".backup_ready").writeBytes(byteArrayOf(1))
            File(neBackup, ".restoring").writeBytes(byteArrayOf(1))
            // Simulate crash mid-restore: engine is v1, mood lib is still v2.
            File(neInstall, "libneaudioeffects.so").writeBytes(v1Engine)
            File(neInstall, "libMNN.so").writeBytes(v2Mnn)

            assertTrue(NeteaseEngineLibraries.isRestoreInProgress(neBackup))
            assertTrue(NeteaseEngineLibraries.restoreBackup(neInstall, neBackup))
            assertFalse(NeteaseEngineLibraries.isRestoreInProgress(neBackup))
            assertArrayEquals(v1Mnn, File(neInstall, "libMNN.so").readBytes())
            assertArrayEquals(v1Mnn, File(neInstall, "libMNN_Express.so").readBytes())

            val kgInstall = File(tmp, "kg-install").apply { mkdirs() }
            val kgBackup = File(tmp, "kg-backup").apply { mkdirs() }
            val kgV1 = arm64Elf("kg-v1")
            val kgV2 = arm64Elf("kg-v2")
            File(kgBackup, "libeffect0.so").writeBytes(kgV1)
            File(kgBackup, "libviper4android.so").writeBytes(kgV1)
            File(kgBackup, "libvipercreativecore.so").writeBytes(kgV1)
            File(kgBackup, ".backup_ready").writeBytes(byteArrayOf(1))
            File(kgBackup, ".restoring").writeBytes(byteArrayOf(1))
            File(kgInstall, "libeffect0.so").writeBytes(kgV1)
            File(kgInstall, "libviper4android.so").writeBytes(kgV2)

            assertTrue(KugouEngineLibraries.isRestoreInProgress(kgBackup))
            assertTrue(KugouEngineLibraries.restoreBackup(kgInstall, kgBackup))
            assertFalse(KugouEngineLibraries.isRestoreInProgress(kgBackup))
            assertArrayEquals(kgV1, File(kgInstall, "libviper4android.so").readBytes())
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `tainted process and partial mood load force staging instead of overwriting active dir`() {
        val tmp = Files.createTempDirectory("tainted-and-partial-mood").toFile()
        try {
            // NetEase: partial mood load (only libMNN.so loaded) forces staging when libMNN.so changes.
            val neInstall = File(tmp, "ne-install")
            val nePending = File(tmp, "ne-pending")
            val sharedEngine = arm64Elf("ne-engine-same")
            val v1Mnn = arm64Elf("ne-v1-mnn")
            val v2Mnn = arm64Elf("ne-v2-mnn")
            val v1Files = mapOf(
                "libneaudioeffects.so" to sharedEngine,
                "libMNN.so" to v1Mnn,
                "libMNN_Express.so" to arm64Elf("ne-v1-express"),
                "libCore_MNN_JNI.so" to arm64Elf("ne-v1-jni"),
            )
            assertTrue(NeteaseEngineLibraries.writeInstallFiles(neInstall, v1Files, pendingFolder = nePending))

            val v2Files = v1Files + ("libMNN.so" to v2Mnn)
            assertFalse(
                NeteaseEngineLibraries.writeInstallFiles(
                    folder = neInstall,
                    files = v2Files,
                    pendingFolder = nePending,
                    activeEngineHash = KugouEngineLibraries.digest(sharedEngine),
                    activeMoodHashes = mapOf("libMNN.so" to KugouEngineLibraries.digest(v1Mnn)),
                ),
            )
            assertArrayEquals(v1Mnn, File(neInstall, "libMNN.so").readBytes())
            assertTrue(File(nePending, ".ready").isFile)

            // Kugou: tainted process forces staging even when activeLibraryHashes is empty.
            val kgInstall = File(tmp, "kg-install")
            val kgPending = File(tmp, "kg-pending")
            val kgApk = writeZip(
                tmp,
                "kugou-tainted.apk",
                mapOf(
                    "lib/arm64-v8a/libeffect0.so" to arm64Elf("kg-new-effect0"),
                    "lib/arm64-v8a/libviper4android.so" to arm64Elf("kg-new-v4a"),
                    "lib/arm64-v8a/libvipercreativecore.so" to arm64Elf("kg-new-cc"),
                ),
            )
            assertFalse(
                KugouEngineLibraries.extractAndInstall(
                    directory = kgInstall,
                    apks = listOf(kgApk),
                    pendingFolder = kgPending,
                    activeLibraryHashes = emptyMap(),
                    forceStage = true,
                ),
            )
            assertFalse(File(kgInstall, "libeffect0.so").exists())
            assertTrue(File(kgPending, ".ready").isFile)
        } finally {
            tmp.deleteRecursively()
        }
    }
}
