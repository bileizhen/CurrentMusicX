package io.github.currencortex.music.core.media

import android.content.Context
import android.net.Uri
import android.os.Build
import com.netease.cloudmusic.media.audiofx.effects.AudioEffects
import io.github.currencortex.music.data.effects.NcaeDecoder
import io.github.currencortex.music.core.update.UpdateSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.zip.ZipFile

/** Native NetEase audio engine libraries downloaded on demand or imported from any compatible arm64 APK. */
internal object NeteaseEngineLibraries {
    const val DOWNLOAD_SIZE = 4_409_305L
    private const val ENGINE_NAME = "libneaudioeffects.so"
    private const val RUNTIME_NAME = "libc++_shared.so"
    private const val SMART_NAME = "smartae.ncae"
    private const val STAGED_READY_MARKER = ".ready"
    private const val BACKUP_READY_MARKER = ".backup_ready"
    private const val RESTORE_IN_PROGRESS_MARKER = ".restoring"
    private const val ENGINE_HASH = "3f8e2eec659080cb8e90bbfc672d327a180e4e0b6c051818e38625c5f01fcbd1"
    private const val SMART_HASH = "b4b927b0d494e9e726a7eac3ed0a81777eea3c0543a203879c6bf3898ec20e78"
    private const val SMART_ENTRY = "assets/audioeffect/preinstall/smartae/-110#6#81f3b6dfa9b6052500be01120678bbeb"
    private const val SMART_ENTRY_PREFIX = "assets/audioeffect/preinstall/smartae/"
    private const val MAX_APK = 400L * 1024 * 1024
    private const val MAX_REMOTE_FILE = 16L * 1024 * 1024
    private const val MAX_SMART_FILE = 256 * 1024
    private const val REPOSITORY_FILES_PATH = "/external/netease-original-effects/9.5.30/arm64-v8a"

    private data class RemoteFile(val name: String, val sha256: String, val size: Long)

    private val moodLibraries = linkedMapOf(
        "libMNN.so" to "be7ad29454cfeecfb30399e32c3f600f963e69c7dd914f0001021fc78435249d",
        "libMNN_Express.so" to "e095c40a22d3dbb83894c74b3735db857e5137079109cab25797864921d4de57",
        "libCore_MNN_JNI.so" to "fec5363885343072c9aaf395a8560b217def8600404fa2ab9c940509215e0bef")
    private val remoteFiles = listOf(
        RemoteFile("libneaudioeffects.so", ENGINE_HASH, 1_446_928),
        RemoteFile("libMNN.so", moodLibraries.getValue("libMNN.so"), 2_167_032),
        RemoteFile("libMNN_Express.so", moodLibraries.getValue("libMNN_Express.so"), 743_640),
        RemoteFile("libCore_MNN_JNI.so", moodLibraries.getValue("libCore_MNN_JNI.so"), 51_232),
        RemoteFile("smartae.ncae", SMART_HASH, 473))

    private var context: Context? = null
    @Volatile private var loaded = false
    @Volatile private var moodLoaded = false
    @Volatile private var processTainted = false
    private var loadedEngineHash: String? = null
    private var loadedRuntimeHash: String? = null
    private val loadedMoodHashes = mutableMapOf<String, String>()
    private var attempted = false

    @Synchronized fun configure(value: Context) { context = value.applicationContext }
    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun directory(context: Context) = context.getDir("netease-original-9530", Context.MODE_PRIVATE)
    private fun pendingDirectory(context: Context) = context.getDir("netease-original-9530-pending", Context.MODE_PRIVATE)
    private fun backupDirectory(context: Context) = context.getDir("netease-original-9530-backup", Context.MODE_PRIVATE)

    @Synchronized fun hasPendingUpdate(context: Context): Boolean =
        File(pendingDirectory(context), STAGED_READY_MARKER).isFile

    @Synchronized fun moodAvailable(): Boolean {
        val owner = context ?: return false
        return moodLibraries.keys.all { name -> present(File(directory(owner), name)) }
    }

    @Synchronized fun moodDefinition(): ByteArray? = runCatching {
        val owner = context ?: return null
        owner.assets.open("netease-original/mood-codec.js").use { bounded(it, 1_048_576) }
    }.getOrNull()

    @Synchronized fun loadMoodLibraries() {
        if (moodLoaded) return
        check(available()) { "请先下载兼容的网易云原版引擎" }
        val owner = checkNotNull(context)
        check(moodAvailable()) { "请重新下载网易云音效引擎以补充原版情绪模型" }
        val folder = directory(owner)
        moodLibraries.keys.forEach { name ->
            if (name in loadedMoodHashes) return@forEach
            val file = File(folder, name)
            val hash = digest(file.readBytes())
            System.load(file.absolutePath)
            loadedMoodHashes[name] = hash
        }
        moodLoaded = true
    }

    @Synchronized fun smartDefinition(): ByteArray? = runCatching {
        val owner = context ?: return null
        val file = File(directory(owner), SMART_NAME)
        val bytes = file.takeIf { present(it) }?.readBytes() ?: return null
        NcaeDecoder.decode(bytes).also { require(it.type == 1) }.bytes
    }.getOrNull()

    private enum class LoadOutcome { LOADED, FAILED_CLEAN, FAILED_DIRTY }

    @Synchronized fun available(): Boolean {
        if (processTainted) return false
        if (loaded) return context?.let { present(File(directory(it), ENGINE_NAME)) } == true
        if (attempted || "arm64-v8a" !in Build.SUPPORTED_ABIS.orEmpty()) return false
        attempted = true
        val owner = context ?: return false.also { attempted = false }
        val folder = directory(owner)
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
        val effects = AudioEffects()
        try {
            check(effects.nativeInstance != 0L) { "原版音效实例创建失败" }
            check(NeteasePcmBridge.initialize(effects.nativeInstance, 48_000, 2)) { "原版音效桥接初始化失败" }
            val input = ByteBuffer.allocateDirect(1024)
            val output = ByteBuffer.allocateDirect(8192)
            check(NeteasePcmBridge.process(effects.nativeInstance, input, 0, input.capacity(), output, output.capacity()) >= 0) {
                "原版音效桥接处理失败"
            }
            check(NeteasePcmBridge.drain(effects.nativeInstance, output, output.capacity()) >= 0) {
                "原版音效桥接刷新失败"
            }
        } finally {
            effects.close()
        }
    }

    private fun loadFromFolder(owner: Context, folder: File): LoadOutcome {
        var vendorLibraryLoaded = false
        try {
            val engine = File(folder, ENGINE_NAME)
            if (!present(engine)) return LoadOutcome.FAILED_CLEAN
            val runtime = runtime(owner) ?: return LoadOutcome.FAILED_CLEAN
            val helper = owner.assets.open("audiofx/arm64-v8a/libcurrentmusic_netease_bridge.so").use { it.readBytes() }
            val bridge = File(folder, "bridge-${digest(helper)}.so")
            if (!bridge.isFile) writeReadOnly(bridge, helper)
            check(verified(bridge, digest(helper)))
            val packagedRuntime = runtime.parentFile?.absolutePath == owner.applicationInfo.nativeLibraryDir
            val runtimeHash = if (packagedRuntime) null else digest(runtime.readBytes())
            val engineHash = digest(engine.readBytes())
            if (packagedRuntime) {
                System.loadLibrary("c++_shared")
            } else {
                System.load(runtime.absolutePath)
                vendorLibraryLoaded = true
            }
            System.load(engine.absolutePath)
            vendorLibraryLoaded = true
            System.load(bridge.absolutePath)
            verifyBridgeAbi()
            loadedEngineHash = engineHash
            loadedRuntimeHash = runtimeHash
            loaded = true
            return LoadOutcome.LOADED
        } catch (_: LinkageError) {
            loaded = false
        } catch (_: Exception) {
            loaded = false
        }
        return if (vendorLibraryLoaded) LoadOutcome.FAILED_DIRTY else LoadOutcome.FAILED_CLEAN
    }

    private fun runtime(context: Context): File? {
        val packaged = File(context.applicationInfo.nativeLibraryDir, RUNTIME_NAME)
        if (packaged.isFile) return packaged
        return File(directory(context), RUNTIME_NAME).takeIf { present(it) }
    }

    suspend fun remove(context: Context): Unit = withContext(Dispatchers.IO) {
        synchronized(this@NeteaseEngineLibraries) {
            attempted = false
            pendingDirectory(context).deleteRecursively()
            backupDirectory(context).deleteRecursively()
            check(directory(context).deleteRecursively()) { "无法删除网易云音效引擎，请重试" }
        }
    }

    private fun present(file: File): Boolean = file.isFile && file.length() in 1..MAX_REMOTE_FILE

    private fun verified(file: File, expected: String): Boolean =
        present(file) && digest(file.readBytes()) == expected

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

    private fun writeReadOnly(file: File, bytes: ByteArray) {
        val temporary = File(file.parentFile, "${file.name}.downloading")
        try {
            temporary.setWritable(true, true)
            temporary.writeBytes(bytes)
            check(temporary.setReadOnly()) { "无法保护音效库文件" }
            if (file.isFile) file.delete()
            if (!temporary.renameTo(file)) throw IOException("无法保存音效引擎")
        } finally { temporary.delete() }
    }

    suspend fun installFromRepository(context: Context, client: OkHttpClient,
        source: UpdateSource,
        onProgress: (received: Long, total: Long) -> Unit = { _, _ -> }) = withContext(Dispatchers.IO) {
        require("arm64-v8a" in Build.SUPPORTED_ABIS.orEmpty()) { "当前设备暂不支持此原版引擎" }
        val total = remoteFiles.sumOf { it.size }
        var received = 0L
        val downloaded = remoteFiles.associate { remote ->
            val bytes = download(client, source, remote)
            received += bytes.size.toLong()
            onProgress(received, total)
            remote.name to bytes
        }
        installBytes(context, downloaded)
    }

    private fun download(client: OkHttpClient, source: UpdateSource, remote: RemoteFile): ByteArray {
        val failures = mutableListOf<String>()
        for (candidate in source.repositoryFileFallbacks()) {
            try {
                val request = Request.Builder().url(candidate.repositoryFileUrl("$REPOSITORY_FILES_PATH/${remote.name}")).build()
                client.newCall(request).execute().use { response ->
                    require(response.isSuccessful) { "HTTP ${response.code}" }
                    val body = response.body ?: throw IOException("下载内容为空")
                    val bytes = body.byteStream().use { bounded(it, remote.size.toInt()) }
                    require(digest(bytes) == remote.sha256) { "文件 SHA-256 校验失败" }
                    return bytes
                }
            } catch (failure: Exception) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                failures += "${candidate.label}: ${failure.message?.take(80)}"
            }
        }
        throw IOException("音效文件下载失败：${remote.name}。${failures.joinToString("；")}")
    }

    suspend fun installFromApk(context: Context, uri: Uri) = withContext(Dispatchers.IO) {
        require("arm64-v8a" in Build.SUPPORTED_ABIS.orEmpty()) { "当前设备暂不支持此原版引擎" }
        val copy = File.createTempFile("netease-engine-", ".apk", context.cacheDir)
        try {
            val stream = context.contentResolver.openInputStream(uri) ?: throw IOException("无法读取安装包")
            stream.use { input -> copy.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024); var total = 0L
                while (true) {
                    val count = input.read(buffer); if (count < 0) break
                    total += count; require(total <= MAX_APK) { "安装包超过导入大小限制" }
                    output.write(buffer, 0, count)
                }
            } }
            installFile(context, copy)
        } finally { copy.delete() }
    }

    suspend fun installFromInstalled(context: Context) = withContext(Dispatchers.IO) {
        val info = try { context.packageManager.getApplicationInfo("com.netease.cloudmusic", 0) }
        catch (_: Exception) { throw IllegalArgumentException("请先安装网易云音乐，或选择安装包导入") }
        val apks = (listOfNotNull(info.sourceDir) + info.splitSourceDirs.orEmpty()).distinct().map(::File)
        installFiles(context, apks)
    }

    private fun readOptionalLibrary(archive: ZipFile, name: String): ByteArray? {
        val entry = archive.getEntry("lib/arm64-v8a/$name") ?: return null
        require(entry.size in 1..MAX_REMOTE_FILE) { "音效引擎文件大小无效：$name" }
        val bytes = archive.getInputStream(entry).use { bounded(it, MAX_REMOTE_FILE.toInt()) }
        require(isArm64Elf(bytes)) { "音效引擎文件格式无效：$name" }
        return bytes
    }

    private fun readSmartAsset(archive: ZipFile): ByteArray? {
        fun tryDecode(entryName: String): ByteArray? {
            val entry = archive.getEntry(entryName) ?: return null
            if (entry.isDirectory || entry.size !in 1..MAX_SMART_FILE.toLong()) return null
            val bytes = archive.getInputStream(entry).use { bounded(it, MAX_SMART_FILE) }
            return bytes.takeIf {
                runCatching { NcaeDecoder.decode(it).type == 1 }.getOrDefault(false)
            }
        }
        tryDecode(SMART_ENTRY)?.let { return it }
        val entries = archive.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            if (entry.isDirectory || !entry.name.startsWith(SMART_ENTRY_PREFIX) || entry.name == SMART_ENTRY) continue
            tryDecode(entry.name)?.let { return it }
        }
        return null
    }

    private fun bounded(input: InputStream, maximum: Int): ByteArray {
        val output = ByteArrayOutputStream(); val scratch = ByteArray(8192)
        while (true) {
            val count = input.read(scratch); if (count < 0) break
            require(output.size().toLong() + count <= maximum) { "音效文件过大" }
            output.write(scratch, 0, count)
        }
        return output.toByteArray()
    }

    private val managedFileNames: List<String> =
        listOf(ENGINE_NAME, RUNTIME_NAME, SMART_NAME) + moodLibraries.keys

    @Synchronized internal fun applyPendingUpdate(
        folder: File,
        pendingFolder: File,
        backupFolder: File? = null,
    ): Boolean {
        val marker = File(pendingFolder, STAGED_READY_MARKER)
        if (!marker.isFile) return false
        val stagedEngine = File(pendingFolder, ENGINE_NAME)
        if (!present(stagedEngine) || moodLibraries.keys.any { !present(File(pendingFolder, it)) }) {
            pendingFolder.deleteRecursively()
            return false
        }
        folder.mkdirs()
        if (backupFolder != null && !hasReadyBackup(backupFolder)) {
            backupFolder.deleteRecursively()
            backupFolder.mkdirs()
            managedFileNames.forEach { name ->
                val current = File(folder, name)
                if (current.isFile) writeReadOnly(File(backupFolder, name), current.readBytes())
            }
            writeReadOnly(File(backupFolder, BACKUP_READY_MARKER), byteArrayOf(1))
        }
        managedFileNames.forEach { name ->
            val staged = File(pendingFolder, name)
            val target = File(folder, name)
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
        managedFileNames.forEach { name ->
            val backup = File(backupFolder, name)
            val target = File(folder, name)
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

    @Synchronized internal fun writeInstallFiles(
        folder: File,
        files: Map<String, ByteArray>,
        pendingFolder: File? = null,
        activeEngineHash: String? = if (loaded) loadedEngineHash else null,
        activeRuntimeHash: String? = if (loaded) loadedRuntimeHash else null,
        activeMoodHashes: Map<String, String> = loadedMoodHashes.toMap(),
        forceStage: Boolean = processTainted,
    ): Boolean {
        val engineBytes = files.getValue(ENGINE_NAME)
        val runtimeBytes = files[RUNTIME_NAME]
        val engineChanged = activeEngineHash != null && digest(engineBytes) != activeEngineHash
        val runtimeChanged = activeRuntimeHash != null &&
            (runtimeBytes == null || digest(runtimeBytes) != activeRuntimeHash)
        val moodChanged = activeMoodHashes.any { (name, loadedHash) ->
            digest(files.getValue(name)) != loadedHash
        }
        if (forceStage || engineChanged || runtimeChanged || moodChanged) {
            val staging = pendingFolder
                ?: throw IllegalStateException("当前进程已加载其他版本的网易云音效引擎，请重启应用后再导入新版本")
            staging.deleteRecursively()
            staging.mkdirs()
            writeFilesInto(staging, files, deleteMissingRuntime = true)
            writeReadOnly(File(staging, STAGED_READY_MARKER), byteArrayOf(1))
            return false
        }

        pendingFolder?.deleteRecursively()
        folder.mkdirs()
        writeFilesInto(folder, files, deleteMissingRuntime = activeRuntimeHash == null)
        return true
    }

    private fun writeFilesInto(folder: File, files: Map<String, ByteArray>, deleteMissingRuntime: Boolean) {
        val runtimeFile = File(folder, RUNTIME_NAME)
        val runtimeBytes = files[RUNTIME_NAME]
        if (runtimeBytes != null) {
            if (!sameContent(runtimeFile, runtimeBytes)) writeReadOnly(runtimeFile, runtimeBytes)
        } else if (deleteMissingRuntime && runtimeFile.isFile) {
            runtimeFile.delete()
        }
        val engine = File(folder, ENGINE_NAME)
        val engineBytes = files.getValue(ENGINE_NAME)
        if (!sameContent(engine, engineBytes)) writeReadOnly(engine, engineBytes)
        moodLibraries.keys.forEach { name ->
            val library = File(folder, name)
            val bytes = files.getValue(name)
            if (!sameContent(library, bytes)) writeReadOnly(library, bytes)
        }
        val smart = File(folder, SMART_NAME)
        val smartBytes = files[SMART_NAME]
        if (smartBytes != null) {
            if (!sameContent(smart, smartBytes)) writeReadOnly(smart, smartBytes)
        } else if (smart.isFile) {
            smart.delete()
        }
    }

    @Synchronized private fun installBytes(context: Context, files: Map<String, ByteArray>) {
        configure(context)
        val folder = directory(context)
        val pending = pendingDirectory(context)
        val wasLoaded = loaded
        val activatedNow = writeInstallFiles(folder, files, pendingFolder = pending)
        if (!activatedNow) return
        attempted = false
        if (!available()) {
            if (!wasLoaded) folder.deleteRecursively()
            error("当前系统未能加载原版引擎，已保留本机音效")
        }
    }

    internal fun extractFromApks(apks: List<File>, requireRuntime: Boolean): Map<String, ByteArray> {
        val found = mutableMapOf<String, ByteArray>()
        val nativeNames = listOf(ENGINE_NAME, RUNTIME_NAME) + moodLibraries.keys
        try {
            for (apk in apks) {
                if (!apk.isFile) continue
                ZipFile(apk).use { archive ->
                    for (name in nativeNames) {
                        if (name in found) continue
                        readOptionalLibrary(archive, name)?.let { found[name] = it }
                    }
                    if (SMART_NAME !in found) {
                        readSmartAsset(archive)?.let { found[SMART_NAME] = it }
                    }
                }
            }
        } catch (failure: IllegalArgumentException) { throw failure }
        catch (_: Exception) { throw IOException("无法读取网易云安装包，请选择完整 APK 文件") }

        if (ENGINE_NAME !in found || (requireRuntime && RUNTIME_NAME !in found)) {
            throw IllegalArgumentException("安装包不含兼容的 arm64 音效引擎")
        }
        if (moodLibraries.keys.any { it !in found }) {
            throw IllegalArgumentException("安装包缺少原版情绪模型引擎")
        }
        return found
    }

    @Synchronized internal fun installFile(context: Context, apk: File) = installFiles(context, listOf(apk))

    @Synchronized internal fun installFiles(context: Context, apks: List<File>) {
        configure(context)
        val requireRuntime = !File(context.applicationInfo.nativeLibraryDir, RUNTIME_NAME).isFile
        val importedFiles = extractFromApks(apks, requireRuntime)
        installBytes(context, importedFiles)
    }
}
