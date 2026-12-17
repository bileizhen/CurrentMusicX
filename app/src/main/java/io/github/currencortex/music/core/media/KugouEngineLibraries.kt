package io.github.currencortex.music.core.media

import android.content.Context
import android.net.Uri
import android.os.Build
import com.kugou.common.player.kugouplayer.ViPERCreativeCore
import com.kugou.common.player.kugouplayer.effect.EffectInstanceCreator
import io.github.currencortex.music.core.update.UpdateSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Unmodified Kugou arm64 DSP libraries downloaded on demand or imported from any compatible APK. */
internal object KugouEngineLibraries {
    const val DOWNLOAD_SIZE = 4_555_544L
    private const val EFFECT0_NAME = "libeffect0.so"
    private const val V4A_NAME = "libviper4android.so"
    private const val CREATIVE_CORE_NAME = "libvipercreativecore.so"
    private const val SAUDIO_NAME = "libSAudio.so"
    private const val VPF_NAME = "3d_output2.vpf"
    private const val SPATIAL_LOWER_VPF_NAME = "3d_spatial_lower.vpf"
    private const val BLACK_DIAMOND_IRS_NAME = "viper_blackdiamond.irs"
    private const val BLACK_DIAMOND_HEADSET_IRS_NAME = "viper_blackdiamond_headset.irs"
    const val UI_SVIP_BADGE_NAME = "viper_svip_badge.webp"
    const val UI_VIP_BADGE_NAME = "viper_vip_badge.webp"
    const val UI_DTS_BADGE_NAME = "viper_dts_badge.webp"
    const val UI_CARD_DOTS_BG_NAME = "viper_card_dots_bg.webp"
    const val UI_PANEL_BG_NAME = "viper_panel_bg.webp"
    const val UI_DEFAULT_ICON_NAME = "viper_default_icon.webp"

    private const val EFFECT0_HASH = "648b76c0d1b8ea4590f26674ee5f5ea251e83e199a9e7f46dbb73e153a6a60b4"
    private const val V4A_HASH = "de5f26c7f257bab6e4c525d1eb669a3cfd69a62ae3a036facd54c8bdc44feafc"
    private const val CREATIVE_CORE_HASH = "97b979d5f810a19cab2cd7b4bbd8fad31adfe359c1341eeffc48ba05059db477"
    private const val SAUDIO_HASH = "4e9dce869fa3591d8998469132e303e5f3867a706f82b053c62ba3db947b5d92"
    private const val VPF_HASH = "ef9cdd54bea9bee041c3272cde4c942e7cb502e790b68d7b9a83d0ffee2ae52f"
    private const val SPATIAL_LOWER_VPF_HASH = "79e94303a5c77e68df52d200893737268539f0df4c96828dc9c15ea0106bd45e"
    private const val BLACK_DIAMOND_IRS_HASH = "0260934cedd16b2ea95660dbc5f468714783f1a0a48e6d032bc187f8361ac5bd"
    private const val BLACK_DIAMOND_HEADSET_IRS_HASH = "f914c3adc2143b71428d8fbbc0933e6275205f7bd5aef3c5d1a41243a4dfdd28"
    private const val UI_SVIP_BADGE_HASH = "08921673a0e9e4b2dd6fe1f461158101222aca9b70eaebd7120abd2288b5f1e4"
    private const val UI_VIP_BADGE_HASH = "059f83d0f736d6ce9bdc43a478f7900f3b3e4425792113801672e0c4e596466f"
    private const val UI_DTS_BADGE_HASH = "82774be9d98bb902a2f1cafc67e169419fac2cbe18dd012f889518f2cc4b0f24"
    private const val UI_CARD_DOTS_BG_HASH = "aa2bc0f45a790372a78695ea2b54544ac38e54be358ff3edb6fd5b1b3d5a87bd"
    private const val UI_PANEL_BG_HASH = "674ddf8af9db4fee9589171f2710a0b24d3c872f5cb0ebe8ef1b5be03dade9a1"
    private const val UI_DEFAULT_ICON_HASH = "bab751bc9c2042b84be66b977e6b533c7877cac5205e86ef5f0f2fe4f1f15c86"

    const val DTS_SO_FILE_NAME = "c3ef2115c4229eb4dc8c6b76b55bd7c5.so"
    private const val DTS_SO_MD5 = "c3ef2115c4229eb4dc8c6b76b55bd7c5"
    private const val DTS_LIC_FILE_NAME = "c35f04a6419530c9b727ea7de0d4daa8.lic"
    private const val DTS_LIC_URL = "https://soundbssdlbig.cloud.kugou.com/c35f04a6419530c9b727ea7de0d4daa8.lic"
    private const val DTS_LIC_MD5 = "c35f04a6419530c9b727ea7de0d4daa8"

    private const val MNN_DL_ZIP_URL = "https://webfile.yun.kugou.com/a108d06c3fbaf8d687c9cf64619e0dc0.zip"
    private const val MNN_DL_ZIP_MD5 = "a108d06c3fbaf8d687c9cf64619e0dc0"
    private const val MNN_DL_SO_NAME = "libMNN_dl.so"
    private const val MNN_DL_SO_MD5 = "70dc92cad0405acc252427bb44a08b6b"
    private const val LIYIN_PLUS_MODEL_ZIP_NAME = "09b291e3fc3f929df4bef78096f4b5e0.zip"
    private const val LIYIN_PLUS_MODEL_ZIP_MD5 = "09b291e3fc3f929df4bef78096f4b5e0"
    private const val LIYIN_PLUS_MODEL_VERSION = 2

    private const val MAX_APK = 600L * 1024 * 1024
    private const val MAX_REMOTE_FILE = 32L * 1024 * 1024
    private const val REPOSITORY_FILES_PATH = "/external/kugou-original-effects/20.9.2/arm64-v8a"
    private const val BRIDGE_LIBRARY = "currentmusic_kugou_bridge"
    private const val KUGOU_PACKAGE = "com.kugou.android"
    private const val STAGED_READY_MARKER = ".ready"
    private const val BACKUP_READY_MARKER = ".backup_ready"
    private const val RESTORE_IN_PROGRESS_MARKER = ".restoring"

    internal data class ThreeDLiyinPlusPaths(
        val modelPath: String,
        val mnnSoPath: String,
        val sAudioPath: String,
    )

    internal data class RemoteFile(val name: String, val sha256: String, val size: Long, val apkEntry: String)

    internal val remoteFiles = listOf(
        RemoteFile(EFFECT0_NAME, EFFECT0_HASH, 2_264_088L, "lib/arm64-v8a/libeffect0.so"),
        RemoteFile(V4A_NAME, V4A_HASH, 891_136L, "lib/arm64-v8a/libviper4android.so"),
        RemoteFile(CREATIVE_CORE_NAME, CREATIVE_CORE_HASH, 1_184_672L, "lib/arm64-v8a/libvipercreativecore.so"),
        RemoteFile(SAUDIO_NAME, SAUDIO_HASH, 186_848L, "lib/arm64-v8a/libSAudio.so"),
        RemoteFile(VPF_NAME, VPF_HASH, 814L, "assets/soundeffect/3d_output2.vpf"),
        RemoteFile(SPATIAL_LOWER_VPF_NAME, SPATIAL_LOWER_VPF_HASH, 814L, "assets/soundeffect/3d_spatial_lower.vpf"),
        RemoteFile(BLACK_DIAMOND_IRS_NAME, BLACK_DIAMOND_IRS_HASH, 4_034L, "assets/soundeffect/viper_blackdiamond.irs"),
        RemoteFile(BLACK_DIAMOND_HEADSET_IRS_NAME, BLACK_DIAMOND_HEADSET_IRS_HASH, 9_852L, "assets/soundeffect/viper_blackdiamond_headset.irs"),
        RemoteFile(UI_SVIP_BADGE_NAME, UI_SVIP_BADGE_HASH, 1_392L, "res/f/bw_.webp"),
        RemoteFile(UI_VIP_BADGE_NAME, UI_VIP_BADGE_HASH, 1_426L, "res/f/bwa.webp"),
        RemoteFile(UI_DTS_BADGE_NAME, UI_DTS_BADGE_HASH, 516L, "res/f/e6k.webp"),
        RemoteFile(UI_CARD_DOTS_BG_NAME, UI_CARD_DOTS_BG_HASH, 4_642L, "res/f/e7c.webp"),
        RemoteFile(UI_PANEL_BG_NAME, UI_PANEL_BG_HASH, 3_942L, "res/f/e6q.webp"),
        RemoteFile(UI_DEFAULT_ICON_NAME, UI_DEFAULT_ICON_HASH, 1_368L, "res/f/e4s.webp"),
    )

    private val requiredEngineFiles = setOf(EFFECT0_NAME, V4A_NAME, CREATIVE_CORE_NAME)
    private val uiAssetNames = setOf(
        UI_SVIP_BADGE_NAME,
        UI_VIP_BADGE_NAME,
        UI_DTS_BADGE_NAME,
        UI_CARD_DOTS_BG_NAME,
        UI_PANEL_BG_NAME,
        UI_DEFAULT_ICON_NAME,
    )

    private var context: Context? = null
    @Volatile private var loaded = false
    @Volatile private var processTainted = false
    private var loadedLibraryHashes: Map<String, String> = emptyMap()
    @Volatile private var dtsLoaded = false
    private val dtsLock = Any()
    private var attempted = false

    @Synchronized fun configure(value: Context) { context = value.applicationContext }

    internal fun digest(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it.toInt() and 255) }

    internal fun md5(bytes: ByteArray): String = MessageDigest.getInstance("MD5").digest(bytes)
        .joinToString("") { "%02x".format(it.toInt() and 255) }

    internal fun directory(context: Context): File = context.getDir("kugou-original-2092", Context.MODE_PRIVATE)

    internal fun pendingDirectory(context: Context): File = context.getDir("kugou-original-2092-pending", Context.MODE_PRIVATE)

    internal fun backupDirectory(context: Context): File = context.getDir("kugou-original-2092-backup", Context.MODE_PRIVATE)

    @Synchronized fun hasPendingUpdate(context: Context): Boolean =
        File(pendingDirectory(context), STAGED_READY_MARKER).isFile

    internal fun dtsDirectory(context: Context): File = context.getDir("kugou-dts-2092", Context.MODE_PRIVATE)

    internal fun threeDLiyinPlusDirectory(context: Context): File =
        context.getDir("kugou-3dplus-2092", Context.MODE_PRIVATE)

    private val liyinPlusLock = Any()

    internal fun filesPresentAndVerified(folder: File): Boolean = requiredEngineFiles.all { name ->
        present(File(folder, name))
    }

    private enum class LoadOutcome { LOADED, FAILED_CLEAN, FAILED_DIRTY }

    @Synchronized fun available(): Boolean {
        if (processTainted) return false
        val owner = context ?: return false
        val folder = directory(owner)
        if (loaded) return filesPresentAndVerified(folder)
        if (attempted || "arm64-v8a" !in Build.SUPPORTED_ABIS.orEmpty()) return false
        attempted = true
        val pending = pendingDirectory(owner)
        val backup = backupDirectory(owner)
        try {
            if (isRestoreInProgress(backup)) {
                restoreBackup(folder, backup)
            }
            val promoted = applyPendingUpdate(folder, pending, backup)
            val hasBackup = hasReadyBackup(backup)
            val outcome = loadFromFolder(owner, folder)
            if (outcome == LoadOutcome.LOADED) {
                if (promoted || hasBackup) backup.deleteRecursively()
                return true
            }
            if (outcome == LoadOutcome.FAILED_DIRTY) {
                processTainted = true
            }
            if ((promoted || hasBackup) && restoreBackup(folder, backup)) {
                if (outcome == LoadOutcome.FAILED_CLEAN) {
                    val retry = loadFromFolder(owner, folder)
                    if (retry == LoadOutcome.FAILED_DIRTY) processTainted = true
                    return retry == LoadOutcome.LOADED
                }
            }
        } catch (_: Exception) {
            loaded = false
        }
        return false
    }

    private fun hasReadyBackup(backupFolder: File): Boolean =
        File(backupFolder, BACKUP_READY_MARKER).isFile

    internal fun isRestoreInProgress(backupFolder: File): Boolean =
        File(backupFolder, RESTORE_IN_PROGRESS_MARKER).isFile

    private fun verifyBridgeAbi() {
        check(ViPERCreativeCore.nativeGetInterface() != 0L) { "ViPERCreativeCore 原生接口校验失败" }
        var bassHandle = 0L
        var v4aHandle = 0L
        var session = 0L
        try {
            bassHandle = EffectInstanceCreator.createEffectInstance0(1, null)
            check(bassHandle != 0L) { "libeffect0 原生实例创建失败" }
            v4aHandle = EffectInstanceCreator.createEffectInstance_viper4android(17, null)
            check(v4aHandle != 0L) { "libviper4android 原生实例创建失败" }
            val bass = bassHandle
            val v4a = v4aHandle
            bassHandle = 0L
            v4aHandle = 0L
            session = KugouPcmBridge.createSession(
                sampleRate = 48_000,
                inputChannels = 2,
                procChannels = 2,
                eq10Handle = 0L,
                eqGains = IntArray(0),
                surroundPreHandle = 0L,
                surroundEnable = 0,
                surroundVal = 0f,
                volEnable = 0,
                volRatio = 1f,
                volMaxGain = 8f,
                bassHandle = bass,
                dynamicBassEnable = 1,
                clearVoiceEnable = 0,
                virtualizerHandle = 0L,
                v4aHandle = v4a,
                vpfCommands = IntArray(0),
                v4aIrsPath = null,
                viper3dHandle = 0L,
                surroundPost3dHandle = 0L,
                atomsHandle = 0L,
                atomsSpeakerMode = 0,
                vinylHandle = 0L,
                vinylStyle = 0f,
                vinylYear = 2000f,
                vinylDiscYear = 2010f,
                vinylRpm = 78f,
                isolateHandle = 0L,
                arFactoryHandle = 0L,
                arRoomSize = 0,
                arSpeakers = FloatArray(0),
                ccInterfacePtr = 0L,
                ccCoreVersionPacked = 0,
                ccCode = null,
                ccPipeMain = null,
                dtsInterfacePtr = 0L,
                dtsMode = -1,
                dtsLicense = null,
                liyinPlusInterfacePtr = 0L,
                liyinPlusModelPath = null,
                liyinPlusMnnPath = null,
                liyinPlusSAudioPath = null,
            )
            check(session != 0L) { "酷狗桥接会话创建失败" }
            val input = ByteBuffer.allocateDirect(1024)
            val output = ByteBuffer.allocateDirect(8192)
            check(KugouPcmBridge.process(session, input, 0, input.capacity(), output, output.capacity()) >= 0) {
                "酷狗桥接处理失败"
            }
            check(KugouPcmBridge.drain(session, output, output.capacity()) >= 0) {
                "酷狗桥接刷新失败"
            }
        } finally {
            if (session != 0L) KugouPcmBridge.destroySession(session)
            if (bassHandle != 0L) KugouPcmBridge.releaseRawHandle(bassHandle, false)
            if (v4aHandle != 0L) KugouPcmBridge.releaseRawHandle(v4aHandle, false)
        }
    }

    private fun loadFromFolder(owner: Context, folder: File): LoadOutcome {
        var vendorLibraryLoaded = false
        try {
            if (!filesPresentAndVerified(folder)) return LoadOutcome.FAILED_CLEAN
            val packagedCpp = File(owner.applicationInfo.nativeLibraryDir, "libc++_shared.so")
            if (packagedCpp.isFile) {
                System.loadLibrary("c++_shared")
            }
            val hashes = requiredEngineFiles.associateWith { name ->
                digest(File(folder, name).readBytes())
            }
            System.load(File(folder, EFFECT0_NAME).absolutePath)
            vendorLibraryLoaded = true
            System.load(File(folder, V4A_NAME).absolutePath)
            System.load(File(folder, CREATIVE_CORE_NAME).absolutePath)
            System.loadLibrary(BRIDGE_LIBRARY)
            runCatching { ViPERCreativeCore.nativeSetHardwareFtzEnabled(true) }
            verifyBridgeAbi()
            loadedLibraryHashes = hashes
            loaded = true
            return LoadOutcome.LOADED
        } catch (_: LinkageError) {
            loaded = false
        } catch (_: Exception) {
            loaded = false
        }
        return if (vendorLibraryLoaded) LoadOutcome.FAILED_DIRTY else LoadOutcome.FAILED_CLEAN
    }

    @Synchronized fun speakerVpfBytes(): ByteArray? = runCatching {
        val owner = context ?: return null
        val file = File(directory(owner), VPF_NAME)
        file.takeIf { present(it) }?.readBytes()
    }.getOrNull()

    @Synchronized fun spatial3dLowerVpfBytes(): ByteArray? = runCatching {
        val owner = context ?: return null
        val file = File(directory(owner), SPATIAL_LOWER_VPF_NAME)
        file.takeIf { present(it) }?.readBytes()
    }.getOrNull()

    @Synchronized fun blackDiamondIrsFile(speaker: Boolean): File? = runCatching {
        val owner = context ?: return null
        val name = if (speaker) BLACK_DIAMOND_IRS_NAME else BLACK_DIAMOND_HEADSET_IRS_NAME
        File(directory(owner), name).takeIf { present(it) }
    }.getOrNull()

    @Synchronized fun uiAssetFile(name: String): File? = runCatching {
        val owner = context ?: return null
        if (name !in uiAssetNames) return null
        File(directory(owner), name).takeIf { present(it) }
    }.getOrNull()

    @Synchronized fun sAudioFile(): File? = runCatching {
        val owner = context ?: return null
        File(directory(owner), SAUDIO_NAME).takeIf { present(it) }
    }.getOrNull()

    fun dtsAvailable(): Boolean = synchronized(dtsLock) { dtsLoaded }

    @Synchronized fun dtsLicenseBytes(): ByteArray? = runCatching {
        val owner = context ?: return null
        val file = File(dtsDirectory(owner), DTS_LIC_FILE_NAME)
        file.takeIf { verifiedMd5(it, DTS_LIC_MD5) }?.readBytes()
    }.getOrNull()

    suspend fun ensureDtsReady(
        context: Context,
        client: OkHttpClient,
        resolveSoUrls: suspend (String) -> List<String>,
    ): ByteArray = withContext(Dispatchers.IO) {
        check(available()) { "请先安装酷狗原版音效引擎" }
        require("arm64-v8a" in Build.SUPPORTED_ABIS.orEmpty()) { "DTS 音效仅支持 ARM64 设备" }
        val dir = dtsDirectory(context).apply { mkdirs() }
        val soFile = File(dir, DTS_SO_FILE_NAME)
        val licFile = File(dir, DTS_LIC_FILE_NAME)

        val licBytes = if (verifiedMd5(licFile, DTS_LIC_MD5)) {
            licFile.readBytes()
        } else {
            val downloaded = downloadExactMd5(client, listOf(DTS_LIC_URL), DTS_LIC_MD5, "DTS 授权文件")
            writeReadOnly(licFile, downloaded)
            downloaded
        }

        if (!verifiedMd5(soFile, DTS_SO_MD5)) {
            val soUrls = resolveSoUrls(DTS_SO_FILE_NAME)
            val downloaded = downloadExactMd5(client, soUrls, DTS_SO_MD5, "DTS 音效引擎")
            writeReadOnly(soFile, downloaded)
        }

        synchronized(dtsLock) {
            if (!dtsLoaded) {
                check(verifiedMd5(soFile, DTS_SO_MD5)) { "DTS 音效引擎校验失败" }
                System.load(soFile.absolutePath)
                dtsLoaded = true
            }
        }
        licBytes
    }

    suspend fun ensureThreeDLiyinPlusReady(
        context: Context,
        client: OkHttpClient,
        resolveModelUrls: suspend (String) -> List<String>,
    ): ThreeDLiyinPlusPaths = withContext(Dispatchers.IO) {
        check(available()) { "请先安装酷狗原版音效引擎" }
        require("arm64-v8a" in Build.SUPPORTED_ABIS.orEmpty()) { "3D 丽音 Plus 仅支持 ARM64 设备" }
        val sAudio = sAudioFile()
            ?: throw IllegalStateException("未找到 3D 丽音 Plus 音频组件 (libSAudio.so)，请在“酷狗音效”页更新音效包")
        val dir = threeDLiyinPlusDirectory(context).apply { mkdirs() }
        val mnnFile = File(dir, MNN_DL_SO_NAME)
        val modelDir = File(dir, "model_v$LIYIN_PLUS_MODEL_VERSION")

        if (!verifiedMd5(mnnFile, MNN_DL_SO_MD5)) {
            val zipBytes = downloadExactMd5(client, listOf(MNN_DL_ZIP_URL), MNN_DL_ZIP_MD5, "3D 丽音 Plus 推理库")
            val soBytes = extractSingleEntryFromZip(zipBytes, MNN_DL_SO_NAME)
            require(md5(soBytes).equals(MNN_DL_SO_MD5, ignoreCase = true)) { "libMNN_dl.so MD5 校验失败" }
            writeReadOnly(mnnFile, soBytes)
        }

        var modelFile = synchronized(liyinPlusLock) { findVerifiedLiyinPlusModel(modelDir) }
        if (modelFile == null) {
            val urls = resolveModelUrls(LIYIN_PLUS_MODEL_ZIP_NAME)
            val modelZip = downloadExactMd5(client, urls, LIYIN_PLUS_MODEL_ZIP_MD5, "3D 丽音 Plus 声学模型")
            modelFile = synchronized(liyinPlusLock) {
                findVerifiedLiyinPlusModel(modelDir) ?: run {
                    val staging = File(dir, "model_v$LIYIN_PLUS_MODEL_VERSION.tmp")
                    staging.deleteRecursively()
                    try {
                        unzipSafely(modelZip, staging)
                        val verified = findVerifiedLiyinPlusModel(staging)
                            ?: throw IOException("3D 丽音 Plus 模型清单校验失败")
                        modelDir.deleteRecursively()
                        if (!staging.renameTo(modelDir)) {
                            throw IOException("保存 3D 丽音 Plus 模型失败")
                        }
                        findVerifiedLiyinPlusModel(modelDir)
                            ?: File(modelDir, verified.relativeTo(staging).path)
                    } finally {
                        staging.deleteRecursively()
                    }
                }
            }
        }

        ThreeDLiyinPlusPaths(
            modelPath = modelFile.absolutePath,
            mnnSoPath = mnnFile.absolutePath,
            sAudioPath = sAudio.absolutePath,
        )
    }

    internal fun findVerifiedLiyinPlusModel(dir: File): File? {
        if (!dir.isDirectory) return null
        val manifest = File(dir, "manifest.json")
        if (!manifest.isFile || manifest.length() !in 1..1024L * 1024L) return null
        val root = runCatching {
            Json.parseToJsonElement(manifest.readText(Charsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return null
        val version = (root["version"] as? JsonPrimitive)?.intOrNull ?: 0
        if (version <= 0) return null
        val files = root["files"] as? JsonObject ?: return null
        if (files.isEmpty()) return null
        val baseCanonical = dir.canonicalFile
        var firstModel: File? = null
        for ((rawRel, rawMd5) in files) {
            val rel = rawRel.trim()
            val expectedMd5 = (rawMd5 as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (rel.isEmpty() || expectedMd5.isEmpty()) return null
            val candidate = File(baseCanonical, rel).canonicalFile
            val basePrefix = baseCanonical.path.let { if (it.endsWith(File.separator)) it else it + File.separator }
            if (!candidate.path.startsWith(basePrefix)) return null
            if (!verifiedMd5(candidate, expectedMd5)) return null
            if (firstModel == null) firstModel = candidate
        }
        return firstModel
    }

    private fun extractSingleEntryFromZip(zipBytes: ByteArray, entryName: String): ByteArray {
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                try {
                    if (!entry.isDirectory && File(entry.name).name == entryName) {
                        return bounded(zis, MAX_REMOTE_FILE.toInt())
                    }
                } finally {
                    zis.closeEntry()
                }
            }
        }
        throw IOException("压缩包中缺少 $entryName")
    }

    private fun unzipSafely(zipBytes: ByteArray, targetDir: File) {
        check(targetDir.mkdirs() || targetDir.isDirectory) { "无法创建模型目录" }
        val baseCanonical = targetDir.canonicalFile
        val basePrefix = baseCanonical.path.let { if (it.endsWith(File.separator)) it else it + File.separator }
        var totalExtracted = 0L
        val buffer = ByteArray(8192)
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                try {
                    val outFile = File(baseCanonical, entry.name).canonicalFile
                    if (outFile != baseCanonical && !outFile.path.startsWith(basePrefix)) {
                        throw IOException("非法压缩包路径: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        outFile.outputStream().use { out ->
                            while (true) {
                                val count = zis.read(buffer)
                                if (count < 0) break
                                totalExtracted += count
                                require(totalExtracted <= MAX_REMOTE_FILE) { "模型解压体积超出限制" }
                                out.write(buffer, 0, count)
                            }
                        }
                    }
                } finally {
                    zis.closeEntry()
                }
            }
        }
    }

    suspend fun remove(context: Context): Unit = withContext(Dispatchers.IO) {
        synchronized(this@KugouEngineLibraries) {
            attempted = false
            dtsLoaded = false
            pendingDirectory(context).deleteRecursively()
            backupDirectory(context).deleteRecursively()
            val baseRemoved = directory(context).deleteRecursively()
            dtsDirectory(context).deleteRecursively()
            threeDLiyinPlusDirectory(context).deleteRecursively()
            context.getDir("kugou-presets", Context.MODE_PRIVATE).deleteRecursively()
            File(context.filesDir, "kugou-presets").deleteRecursively()
            check(baseRemoved) { "无法删除酷狗音效引擎，请重试" }
        }
    }

    private fun present(file: File): Boolean =
        file.isFile && file.length() in 1..MAX_REMOTE_FILE

    private fun sameContent(file: File, bytes: ByteArray): Boolean =
        file.isFile && file.length() == bytes.size.toLong() && digest(file.readBytes()) == digest(bytes)

    internal fun isArm64Elf(bytes: ByteArray): Boolean =
        bytes.size >= 20 &&
            bytes[0] == 0x7F.toByte() &&
            bytes[1] == 'E'.code.toByte() &&
            bytes[2] == 'L'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[4] == 2.toByte() &&
            bytes[5] == 1.toByte() &&
            ((bytes[18].toInt() and 0xFF) or ((bytes[19].toInt() and 0xFF) shl 8)) == 183

    private fun verifiedMd5(file: File, expectedMd5: String): Boolean =
        present(file) && md5(file.readBytes()).equals(expectedMd5, ignoreCase = true)

    private fun writeReadOnly(file: File, bytes: ByteArray) {
        val temporary = File(file.parentFile, "${file.name}.downloading")
        try {
            temporary.setWritable(true, true)
            temporary.writeBytes(bytes)
            check(temporary.setReadOnly()) { "无法保护音效库文件" }
            if (file.isFile) file.delete()
            if (!temporary.renameTo(file)) throw IOException("无法保存音效引擎")
        } finally {
            temporary.delete()
        }
    }

    suspend fun installFromRepository(
        context: Context,
        client: OkHttpClient,
        source: UpdateSource,
        onProgress: (received: Long, total: Long) -> Unit = { _, _ -> },
    ) = withContext(Dispatchers.IO) {
        require("arm64-v8a" in Build.SUPPORTED_ABIS.orEmpty()) { "当前设备暂不支持酷狗原版音效引擎" }
        val activatedNow = installFromUrls(
            directory = directory(context),
            pendingFolder = pendingDirectory(context),
            client = client,
            urlsFor = { remote ->
                source.repositoryFileFallbacks().map { candidate ->
                    candidate.label to candidate.repositoryFileUrl("$REPOSITORY_FILES_PATH/${remote.name}")
                }
            },
            onProgress = onProgress,
        )
        if (activatedNow) activateAfterInstall(context)
    }

    internal fun installFromUrls(
        directory: File,
        client: OkHttpClient,
        urlsFor: (RemoteFile) -> List<Pair<String, String>>,
        onProgress: (received: Long, total: Long) -> Unit = { _, _ -> },
        pendingFolder: File? = null,
    ): Boolean {
        val total = remoteFiles.sumOf { it.size }
        var received = 0L
        val downloaded = remoteFiles.associate { remote ->
            val bytes = download(client, remote, urlsFor(remote))
            received += bytes.size.toLong()
            onProgress(received, total)
            remote.name to bytes
        }
        return writeVerifiedFiles(directory, downloaded, pendingFolder = pendingFolder)
    }

    private fun download(client: OkHttpClient, remote: RemoteFile, urls: List<Pair<String, String>>): ByteArray {
        val failures = mutableListOf<String>()
        for ((label, url) in urls) {
            try {
                val request = Request.Builder().url(url).build()
                client.newCall(request).execute().use { response ->
                    require(response.isSuccessful) { "HTTP ${response.code}" }
                    val body = response.body ?: throw IOException("下载内容为空")
                    val bytes = body.byteStream().use { bounded(it, remote.size.toInt()) }
                    require(digest(bytes) == remote.sha256) { "文件 SHA-256 校验失败" }
                    return bytes
                }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                failures += "$label: ${failure.message?.take(80)}"
            }
        }
        throw IOException("音效文件下载失败：${remote.name}。${failures.joinToString("；")}")
    }

    private suspend fun downloadExactMd5(
        client: OkHttpClient,
        urls: List<String>,
        expectedMd5: String,
        label: String,
    ): ByteArray {
        val failures = mutableListOf<String>()
        for (url in urls) {
            try {
                val request = Request.Builder().url(url).get().build()
                val response = suspendCancellableCoroutine<Response> { cont ->
                    val call = client.newCall(request)
                    cont.invokeOnCancellation { call.cancel() }
                    call.enqueue(object : Callback {
                        override fun onFailure(call: Call, e: IOException) {
                            if (cont.isActive) cont.resumeWithException(e)
                        }

                        override fun onResponse(call: Call, response: Response) {
                            cont.resume(response, onCancellation = { _, value, _ -> value.close() })
                        }
                    })
                }
                return response.use {
                    if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
                    val body = it.body ?: throw IOException("下载内容为空")
                    val bytes = body.byteStream().use { stream -> bounded(stream, MAX_REMOTE_FILE.toInt()) }
                    require(md5(bytes).equals(expectedMd5, ignoreCase = true)) { "MD5 校验失败" }
                    bytes
                }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                failures += failure.message?.take(80) ?: "unknown"
            }
        }
        throw IOException("$label 下载失败：${failures.joinToString("；")}")
    }

    suspend fun installFromApk(context: Context, uri: Uri) = withContext(Dispatchers.IO) {
        require("arm64-v8a" in Build.SUPPORTED_ABIS.orEmpty()) { "当前设备暂不支持酷狗原版音效引擎" }
        val copy = File.createTempFile("kugou-engine-", ".apk", context.cacheDir)
        try {
            val stream = context.contentResolver.openInputStream(uri) ?: throw IOException("无法读取安装包")
            stream.use { input ->
                copy.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_APK) { "安装包超过导入大小限制" }
                        output.write(buffer, 0, count)
                    }
                }
            }
            installFiles(context, listOf(copy))
        } finally {
            copy.delete()
        }
    }

    suspend fun installFromInstalled(context: Context) = withContext(Dispatchers.IO) {
        val info = try {
            context.packageManager.getApplicationInfo(KUGOU_PACKAGE, 0)
        } catch (_: Exception) {
            throw IllegalArgumentException("请先安装酷狗音乐，或选择安装包导入")
        }
        val apks = (listOfNotNull(info.sourceDir) + info.splitSourceDirs.orEmpty()).distinct().map(::File)
        installFiles(context, apks)
    }

    @Synchronized internal fun installFiles(context: Context, apks: List<File>) {
        configure(context)
        val activatedNow = extractAndInstall(directory(context), apks, pendingFolder = pendingDirectory(context))
        if (activatedNow) activateAfterInstall(context)
    }

    @Synchronized internal fun applyPendingUpdate(
        folder: File,
        pendingFolder: File,
        backupFolder: File? = null,
    ): Boolean {
        val marker = File(pendingFolder, STAGED_READY_MARKER)
        if (!marker.isFile) return false
        if (!filesPresentAndVerified(pendingFolder)) {
            pendingFolder.deleteRecursively()
            return false
        }
        folder.mkdirs()
        if (backupFolder != null && !hasReadyBackup(backupFolder)) {
            backupFolder.deleteRecursively()
            backupFolder.mkdirs()
            remoteFiles.forEach { remote ->
                val current = File(folder, remote.name)
                if (current.isFile) writeReadOnly(File(backupFolder, remote.name), current.readBytes())
            }
            writeReadOnly(File(backupFolder, BACKUP_READY_MARKER), byteArrayOf(1))
        }
        remoteFiles.forEach { remote ->
            val staged = File(pendingFolder, remote.name)
            val target = File(folder, remote.name)
            if (staged.isFile) {
                writeReadOnly(target, staged.readBytes())
            } else if (target.isFile) {
                target.delete()
            }
        }
        pendingFolder.deleteRecursively()
        return true
    }

    internal fun restoreBackup(folder: File, backupFolder: File): Boolean {
        if (!backupFolder.isDirectory) return false
        writeReadOnly(File(backupFolder, RESTORE_IN_PROGRESS_MARKER), byteArrayOf(1))
        folder.mkdirs()
        var restoredAny = false
        remoteFiles.forEach { remote ->
            val backup = File(backupFolder, remote.name)
            val target = File(folder, remote.name)
            if (backup.isFile) {
                writeReadOnly(target, backup.readBytes())
                restoredAny = true
            } else if (target.isFile) {
                target.delete()
            }
        }
        backupFolder.deleteRecursively()
        return restoredAny
    }

    internal fun extractAndInstall(
        directory: File,
        apks: List<File>,
        pendingFolder: File? = null,
        activeLibraryHashes: Map<String, String> = if (loaded) loadedLibraryHashes else emptyMap(),
        forceStage: Boolean = processTainted,
    ): Boolean {
        val found = mutableMapOf<String, ByteArray>()
        try {
            for (apk in apks) {
                if (!apk.isFile) continue
                ZipFile(apk).use { archive ->
                    for (remote in remoteFiles) {
                        if (remote.name in found) continue
                        val entry = archive.getEntry(remote.apkEntry) ?: continue
                        require(entry.size in 1..MAX_REMOTE_FILE) { "酷狗音效文件大小无效：${remote.name}" }
                        val bytes = archive.getInputStream(entry).use { bounded(it, MAX_REMOTE_FILE.toInt()) }
                        if (remote.name.endsWith(".so")) {
                            require(isArm64Elf(bytes)) { "酷狗音效引擎文件格式无效：${remote.name}" }
                        }
                        found[remote.name] = bytes
                    }
                }
            }
        } catch (failure: IllegalArgumentException) {
            throw failure
        } catch (_: Exception) {
            throw IOException("无法读取酷狗音乐安装包，请选择完整 APK 文件")
        }
        if (requiredEngineFiles.any { it !in found }) {
            throw IllegalArgumentException("安装包不含兼容的 arm64 酷狗音效引擎")
        }
        return writeVerifiedFiles(directory, found, pendingFolder, activeLibraryHashes, forceStage)
    }

    @Synchronized private fun writeVerifiedFiles(
        folder: File,
        files: Map<String, ByteArray>,
        pendingFolder: File? = null,
        activeLibraryHashes: Map<String, String> = if (loaded) loadedLibraryHashes else emptyMap(),
        forceStage: Boolean = processTainted,
    ): Boolean {
        val engineChanged = activeLibraryHashes.isNotEmpty() && requiredEngineFiles.any { name ->
            digest(files.getValue(name)) != activeLibraryHashes[name]
        }
        if (forceStage || engineChanged) {
            val staging = pendingFolder
                ?: throw IllegalStateException("当前进程已加载其他版本的酷狗音效引擎，请重启应用后再导入新版本")
            staging.deleteRecursively()
            staging.mkdirs()
            writeFilesInto(staging, files)
            writeReadOnly(File(staging, STAGED_READY_MARKER), byteArrayOf(1))
            return false
        }
        pendingFolder?.deleteRecursively()
        folder.mkdirs()
        writeFilesInto(folder, files)
        return true
    }

    private fun writeFilesInto(folder: File, files: Map<String, ByteArray>) {
        remoteFiles.forEach { remote ->
            val target = File(folder, remote.name)
            val bytes = files[remote.name]
            if (bytes != null) {
                if (!sameContent(target, bytes)) {
                    writeReadOnly(target, bytes)
                }
            } else if (target.isFile) {
                target.delete()
            }
        }
    }

    @Synchronized private fun activateAfterInstall(context: Context) {
        configure(context)
        val wasLoaded = loaded
        attempted = false
        if (!available()) {
            if (!wasLoaded) directory(context).deleteRecursively()
            error("当前系统未能加载酷狗音效引擎，已保留本机音效")
        }
    }

    private fun bounded(input: InputStream, maximum: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val scratch = ByteArray(8192)
        while (true) {
            val count = input.read(scratch)
            if (count < 0) break
            require(output.size().toLong() + count <= maximum) { "音效文件过大" }
            output.write(scratch, 0, count)
        }
        return output.toByteArray()
    }
}
