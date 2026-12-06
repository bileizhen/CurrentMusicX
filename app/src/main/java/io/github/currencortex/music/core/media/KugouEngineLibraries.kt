package io.github.currencortex.music.core.media

import android.content.Context
import android.net.Uri
import android.os.Build
import io.github.currencortex.music.core.update.UpdateSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipFile

/** Version-bound unmodified Kugou 20.9.2 arm64 DSP libraries installed on demand. */
internal object KugouEngineLibraries {
    const val DOWNLOAD_SIZE = 3_156_038L
    private const val EFFECT0_NAME = "libeffect0.so"
    private const val V4A_NAME = "libviper4android.so"
    private const val VPF_NAME = "3d_output2.vpf"
    private const val EFFECT0_HASH = "648b76c0d1b8ea4590f26674ee5f5ea251e83e199a9e7f46dbb73e153a6a60b4"
    private const val V4A_HASH = "de5f26c7f257bab6e4c525d1eb669a3cfd69a62ae3a036facd54c8bdc44feafc"
    private const val VPF_HASH = "ef9cdd54bea9bee041c3272cde4c942e7cb502e790b68d7b9a83d0ffee2ae52f"
    private const val MAX_APK = 600L * 1024 * 1024
    private const val MAX_REMOTE_FILE = 16L * 1024 * 1024
    private const val REPOSITORY_FILES_PATH = "/external/kugou-original-effects/20.9.2/arm64-v8a"
    private const val BRIDGE_LIBRARY = "currentmusic_kugou_bridge"
    private const val KUGOU_PACKAGE = "com.kugou.android"

    internal data class RemoteFile(val name: String, val sha256: String, val size: Long, val apkEntry: String)

    internal val remoteFiles = listOf(
        RemoteFile(EFFECT0_NAME, EFFECT0_HASH, 2_264_088L, "lib/arm64-v8a/libeffect0.so"),
        RemoteFile(V4A_NAME, V4A_HASH, 891_136L, "lib/arm64-v8a/libviper4android.so"),
        RemoteFile(VPF_NAME, VPF_HASH, 814L, "assets/soundeffect/3d_output2.vpf"),
    )

    private var context: Context? = null
    @Volatile private var loaded = false
    private var attempted = false

    @Synchronized fun configure(value: Context) { context = value.applicationContext }

    internal fun digest(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it.toInt() and 255) }

    internal fun directory(context: Context): File = context.getDir("kugou-original-2092", Context.MODE_PRIVATE)

    internal fun filesPresentAndVerified(folder: File): Boolean = remoteFiles.all { file ->
        verified(File(folder, file.name), file.sha256)
    }

    @Synchronized fun available(): Boolean {
        val owner = context ?: return false
        val folder = directory(owner)
        if (loaded) return filesPresentAndVerified(folder)
        if (attempted || "arm64-v8a" !in Build.SUPPORTED_ABIS.orEmpty()) return false
        attempted = true
        try {
            if (!filesPresentAndVerified(folder)) return false
            val packagedCpp = File(owner.applicationInfo.nativeLibraryDir, "libc++_shared.so")
            if (packagedCpp.isFile) {
                System.loadLibrary("c++_shared")
            }
            System.load(File(folder, EFFECT0_NAME).absolutePath)
            System.load(File(folder, V4A_NAME).absolutePath)
            System.loadLibrary(BRIDGE_LIBRARY)
            loaded = true
        } catch (_: LinkageError) {
            loaded = false
        } catch (_: Exception) {
            loaded = false
        }
        return loaded
    }

    @Synchronized fun speakerVpfBytes(): ByteArray? = runCatching {
        val owner = context ?: return null
        val file = File(directory(owner), VPF_NAME)
        file.takeIf { verified(it, VPF_HASH) }?.readBytes()
    }.getOrNull()

    suspend fun remove(context: Context): Unit = withContext(Dispatchers.IO) {
        synchronized(this@KugouEngineLibraries) {
            attempted = false
            check(directory(context).deleteRecursively()) { "无法删除酷狗音效引擎，请重试" }
        }
    }

    private fun verified(file: File, expected: String): Boolean =
        file.isFile && file.length() in 1..MAX_REMOTE_FILE && digest(file.readBytes()) == expected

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
        installFromUrls(
            directory = directory(context),
            client = client,
            urlsFor = { remote ->
                source.repositoryFileFallbacks().map { candidate ->
                    candidate.label to candidate.repositoryFileUrl("$REPOSITORY_FILES_PATH/${remote.name}")
                }
            },
            onProgress = onProgress,
        )
        activateAfterInstall(context)
    }

    internal fun installFromUrls(
        directory: File,
        client: OkHttpClient,
        urlsFor: (RemoteFile) -> List<Pair<String, String>>,
        onProgress: (received: Long, total: Long) -> Unit = { _, _ -> },
    ) {
        directory.mkdirs()
        val total = remoteFiles.sumOf { it.size }
        var received = 0L
        val downloaded = remoteFiles.associate { remote ->
            val bytes = download(client, remote, urlsFor(remote))
            received += bytes.size.toLong()
            onProgress(received, total)
            remote.name to bytes
        }
        writeVerifiedFiles(directory, downloaded)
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
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                failures += "$label: ${failure.message?.take(80)}"
            }
        }
        throw IOException("音效文件下载失败：${remote.name}。${failures.joinToString("；")}")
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
            throw IllegalArgumentException("请先安装兼容的酷狗音乐，或选择安装包导入")
        }
        val apks = (listOfNotNull(info.sourceDir) + info.splitSourceDirs.orEmpty()).distinct().map(::File)
        installFiles(context, apks)
    }

    @Synchronized internal fun installFiles(context: Context, apks: List<File>) {
        configure(context)
        extractAndInstall(directory(context), apks)
        activateAfterInstall(context)
    }

    internal fun extractAndInstall(directory: File, apks: List<File>) {
        directory.mkdirs()
        val found = mutableMapOf<String, ByteArray>()
        try {
            for (apk in apks) {
                if (!apk.isFile) continue
                ZipFile(apk).use { archive ->
                    for (remote in remoteFiles) {
                        if (remote.name in found) continue
                        val entry = archive.getEntry(remote.apkEntry) ?: continue
                        require(entry.size in 1..MAX_REMOTE_FILE) { "酷狗音效文件大小无效：${remote.name}" }
                        found[remote.name] = archive.getInputStream(entry).use { bounded(it, MAX_REMOTE_FILE.toInt()) }
                    }
                }
            }
        } catch (failure: IllegalArgumentException) {
            throw failure
        } catch (_: Exception) {
            throw IOException("无法读取酷狗音乐安装包，请选择完整 APK 文件")
        }
        if (found.size != remoteFiles.size) {
            throw IllegalArgumentException("安装包不含兼容的 arm64 酷狗音效引擎或配置文件")
        }
        remoteFiles.forEach { remote ->
            val bytes = found.getValue(remote.name)
            require(digest(bytes) == remote.sha256) {
                "目前兼容酷狗音乐 20.9.2 的 arm64 音效引擎，此安装包版本尚未适配"
            }
        }
        writeVerifiedFiles(directory, found)
    }

    @Synchronized private fun writeVerifiedFiles(folder: File, files: Map<String, ByteArray>) {
        remoteFiles.forEach { remote ->
            val target = File(folder, remote.name)
            if (!verified(target, remote.sha256)) {
                writeReadOnly(target, files.getValue(remote.name))
            }
        }
    }

    @Synchronized private fun activateAfterInstall(context: Context) {
        configure(context)
        attempted = false
        check(available()) { "当前系统未能加载酷狗音效引擎，已保留本机音效" }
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
