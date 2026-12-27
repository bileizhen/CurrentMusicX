import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.core.config.ServerDefaults
import io.github.currencortex.music.core.download.MediaDownloadTransfer
import io.github.currencortex.music.core.network.CurrentMusicServer
import io.github.currencortex.music.core.network.ServerUrl
import io.github.currencortex.music.data.lx.desktopTrust
import io.github.currencortex.music.feature.update.MarkdownText
import io.github.currencortex.music.ui.component.nativeui.GlassSwitch
import io.github.currencortex.music.ui.component.nativeui.SettingsSegmentedControl
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.*
import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Properties
import java.util.concurrent.TimeUnit

internal const val currentDesktopVersion = "1.6.31"
private const val updateOrigin = "bileizhen/CurrentMusicX"
private const val maxInstallerBytes = 600L * 1024 * 1024
private val ciTagRegex = Regex("^v[0-9]+\\.[0-9]+\\.[0-9]+-ci\\.([1-9][0-9]*)$")
private val desktopCommitsRegex = Regex("<!--\\s*desktop-commits:\\s*macos=([a-f0-9]{40})\\s+windows=([a-f0-9]{40})\\s*-->")
private val htmlCommentRegex = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
private val sha256HexRegex = Regex("^[0-9a-f]{64}$")
private val commitShaRegex = Regex("^[0-9a-f]{40}$")

private val metadataHttp by lazy {
    OkHttpClient.Builder()
        .desktopTrust()
        .followSslRedirects(false)
        .cookieJar(CookieJar.NO_COOKIES)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
}

private val downloadHttp by lazy {
    OkHttpClient.Builder()
        .desktopTrust()
        .followSslRedirects(false)
        .cookieJar(CookieJar.NO_COOKIES)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .build()
}

enum class DesktopUpdateChannel(val label: String) {
    STABLE("正式版"),
    CI("CI 预发布版"),
}

enum class DesktopUpdateSource(val label: String, val prefix: String) {
    GITHUB("GitHub 原站", ""),
    TBAP("github.tbap.top", "https://github.tbap.top/"),
    GH_PROXY("gh-proxy.com", "https://gh-proxy.com/"),
    GEEKERTAO("ghfile.geekertao.top", "https://ghfile.geekertao.top/"),
    DPIK("github.dpik.top", "https://github.dpik.top/");

    /** Try preferred source first, then other mirrors, with GitHub origin as final fallback. */
    fun fallbacks(): List<DesktopUpdateSource> = when (this) {
        GITHUB -> listOf(GITHUB) + entries.filter { it != GITHUB }
        else -> listOf(this) + entries.filter { it != this && it != GITHUB } + GITHUB
    }

    internal fun downloadUrl(release: DesktopRelease): String {
        val officialPrefix = "https://github.com/$updateOrigin/releases/download/"
        require(release.url.startsWith(officialPrefix) && release.url.endsWith("/${release.name}")) {
            "更新下载地址来源不匹配"
        }
        val officialUri = URI(release.url)
        require(officialUri.scheme == "https" && officialUri.host == "github.com" && officialUri.rawUserInfo == null) {
            "更新下载地址协议非法"
        }
        if (prefix.isNotEmpty()) require(prefix.startsWith("https://")) { "镜像源必须使用 HTTPS" }
        val result = prefix + release.url
        val uri = URI(result)
        require(uri.scheme == "https" && uri.rawUserInfo == null) { "最终下载链接必须使用 HTTPS" }
        return result
    }
}

internal data class DesktopBuildInfo(
    val version: String = currentDesktopVersion,
    val channel: DesktopUpdateChannel = DesktopUpdateChannel.STABLE,
    val ciBuild: Int = 0,
    val commit: String = "",
) {
    val defaultChannel: DesktopUpdateChannel get() = channel

    fun displayLabel(): String = buildString {
        append(version)
        if (channel == DesktopUpdateChannel.CI && ciBuild > 0) append(" · CI #$ciBuild")
        if (commit.length >= 7) append(" (${commit.take(7)})")
    }

    companion object {
        val current: DesktopBuildInfo by lazy { loadFromClasspath() }

        internal fun parse(props: Properties, version: String = currentDesktopVersion): DesktopBuildInfo {
            val rawChannel = props.getProperty("channel")?.trim()?.lowercase().orEmpty()
            val ciBuild = props.getProperty("ciBuild")?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: 0
            val channel = if (rawChannel == "ci" && ciBuild > 0) DesktopUpdateChannel.CI else DesktopUpdateChannel.STABLE
            val rawCommit = props.getProperty("commit")?.trim()?.lowercase().orEmpty()
            val commit = if (commitShaRegex.matches(rawCommit)) rawCommit else ""
            return DesktopBuildInfo(version = version, channel = channel, ciBuild = if (channel == DesktopUpdateChannel.CI) ciBuild else 0, commit = commit)
        }

        private fun loadFromClasspath(): DesktopBuildInfo = runCatching {
            val stream = DesktopBuildInfo::class.java.getResourceAsStream("/desktop-build.properties") ?: return DesktopBuildInfo()
            stream.use { input ->
                val props = Properties().apply { load(input) }
                parse(props)
            }
        }.getOrDefault(DesktopBuildInfo())
    }
}

internal data class DesktopRelease(
    val version: String,
    val tagName: String,
    val title: String,
    val notes: String,
    val pageUrl: String,
    val prerelease: Boolean,
    val ciBuild: Int,
    val desktopCommit: String?,
    val publishedAt: String,
    val name: String,
    val url: String,
    val sha: String,
    val size: Long,
) {
    val updateKey: String get() = if (prerelease && ciBuild > 0) "$version-ci.$ciBuild" else "$version@$tagName"
    val displayVersion: String get() = if (prerelease && ciBuild > 0) "$version · CI #$ciBuild" else version
    val cacheFileName: String get() = "${sha.take(12)}-$name"
}

internal fun compareDesktopVersions(a: String, b: String): Int {
    val pa = a.split('.').map { it.toLongOrNull() ?: 0L }
    val pb = b.split('.').map { it.toLongOrNull() ?: 0L }
    val count = maxOf(pa.size, pb.size)
    for (i in 0 until count) {
        val va = pa.getOrElse(i) { 0L }
        val vb = pb.getOrElse(i) { 0L }
        if (va != vb) return va.compareTo(vb)
    }
    return 0
}

internal fun cleanReleaseNotes(raw: String): String =
    htmlCommentRegex.replace(raw, "").trim().take(12_000)

internal fun extractDesktopCommit(body: String, windows: Boolean): String? {
    val match = desktopCommitsRegex.find(body) ?: return null
    val sha = if (windows) match.groupValues[2] else match.groupValues[1]
    return sha.takeIf { commitShaRegex.matches(it) }
}

internal fun desktopRelease(
    data: JsonArray,
    windows: Boolean,
    channel: DesktopUpdateChannel = DesktopUpdateChannel.STABLE,
): DesktopRelease? {
    val suffix = if (windows) "Windows-x64-Setup.exe" else "arm64.dmg"
    val filename = Regex("CurrentMusic-([0-9]{1,5}\\.[0-9]{1,5}\\.[0-9]{1,5})-" + Regex.escape(suffix))
    val candidates = data.flatMap { entry ->
        val r = entry as? JsonObject ?: return@flatMap emptyList()
        if (r.v("draft") != "false") return@flatMap emptyList()
        val isPre = r.v("prerelease") == "true"
        val tagName = r.v("tag_name")
        val ciBuild = when (channel) {
            DesktopUpdateChannel.STABLE -> {
                if (isPre) return@flatMap emptyList()
                0
            }
            DesktopUpdateChannel.CI -> {
                if (!isPre) return@flatMap emptyList()
                ciTagRegex.matchEntire(tagName)?.groupValues?.get(1)?.toIntOrNull() ?: return@flatMap emptyList()
            }
        }
        val rawBody = r.v("body")
        val desktopCommit = extractDesktopCommit(rawBody, windows)
        val notes = cleanReleaseNotes(rawBody)
        val title = r.v("name").ifBlank { tagName }
        val pageUrl = r.v("html_url").takeIf { it.startsWith("https://github.com/$updateOrigin/releases/tag/") }
            ?: "https://github.com/$updateOrigin/releases/tag/$tagName"
        val publishedAt = r.v("published_at").take(10)
        r["assets"]?.jsonArray.orEmpty().mapNotNull { item ->
            val asset = item as? JsonObject ?: return@mapNotNull null
            val name = asset.v("name")
            val version = filename.matchEntire(name)?.groupValues?.get(1) ?: return@mapNotNull null
            val size = asset.v("size").toLongOrNull() ?: return@mapNotNull null
            val url = asset.v("browser_download_url")
            val hash = asset.v("digest").removePrefix("sha256:").lowercase()
            if (size !in 1..maxInstallerBytes || !sha256HexRegex.matches(hash) ||
                !url.startsWith("https://github.com/$updateOrigin/releases/download/") || !url.endsWith("/$name")
            ) return@mapNotNull null
            DesktopRelease(
                version = version,
                tagName = tagName,
                title = title,
                notes = notes,
                pageUrl = pageUrl,
                prerelease = isPre,
                ciBuild = ciBuild,
                desktopCommit = desktopCommit,
                publishedAt = publishedAt,
                name = name,
                url = url,
                sha = hash,
                size = size,
            )
        }
    }
    return candidates.maxWithOrNull(
        Comparator { a, b ->
            val vCmp = compareDesktopVersions(a.version, b.version)
            if (vCmp != 0) vCmp else a.ciBuild.compareTo(b.ciBuild)
        },
    )
}

internal fun isNewerDesktopRelease(
    candidate: DesktopRelease,
    current: DesktopBuildInfo = DesktopBuildInfo.current,
    channel: DesktopUpdateChannel,
): Boolean {
    val cmp = compareDesktopVersions(candidate.version, current.version)
    return when (channel) {
        DesktopUpdateChannel.STABLE -> cmp > 0 || (cmp == 0 && current.channel == DesktopUpdateChannel.CI)
        DesktopUpdateChannel.CI -> when {
            cmp > 0 -> true
            cmp < 0 -> false
            current.channel != DesktopUpdateChannel.CI || current.ciBuild <= 0 ->
                !(current.commit.isNotEmpty() && candidate.desktopCommit != null && candidate.desktopCommit == current.commit)
            candidate.ciBuild <= current.ciBuild -> false
            current.commit.isNotEmpty() && candidate.desktopCommit != null && candidate.desktopCommit == current.commit -> false
            else -> true
        }
    }
}

internal fun ciMetadataUrl(server: String?): String {
    val normalized = runCatching { server?.let(ServerUrl::normalize) }.getOrNull()
    val base = if (normalized != null && CurrentMusicServer.builtIn(normalized)) normalized else ServerDefaults.URL
    return base + "x/releases?channel=ci"
}

private fun fetchJsonArray(url: String, isGitHubApi: Boolean): JsonArray {
    val builder = Request.Builder()
        .url(url)
        .header("Cache-Control", "no-cache, no-store")
        .header("Pragma", "no-cache")
        .header("User-Agent", "CurrentMusic-Desktop/$currentDesktopVersion")
        .header("Accept", if (isGitHubApi) "application/vnd.github+json" else "application/json")
    metadataHttp.newCall(builder.build()).execute().use { response ->
        if (isGitHubApi && response.code == 403 && response.header("X-RateLimit-Remaining") == "0") {
            throw IOException("GitHub API 频率受限，请稍后再试或切换 CI 通道")
        }
        check(response.isSuccessful) { "更新服务返回 HTTP ${response.code}" }
        val body = requireNotNull(response.body).string()
        val parsed = Json.parseToJsonElement(body)
        return parsed as? JsonArray ?: throw IOException("更新元数据格式异常")
    }
}

internal fun checkDesktopRelease(
    channel: DesktopUpdateChannel = DesktopUpdateChannel.STABLE,
    windows: Boolean = System.getProperty("os.name").startsWith("Windows"),
    serverUrl: String? = null,
): DesktopRelease? {
    if (channel == DesktopUpdateChannel.CI) {
        val mirrorData = runCatching { fetchJsonArray(ciMetadataUrl(serverUrl), isGitHubApi = false) }.getOrNull()
        if (mirrorData != null) {
            desktopRelease(mirrorData, windows, channel)?.let { return it }
        }
    }
    val ghData = fetchJsonArray("https://api.github.com/repos/$updateOrigin/releases?per_page=30", isGitHubApi = true)
    return desktopRelease(ghData, windows, channel)
}

internal fun DesktopRelease.verify(file: File) {
    require(file.isFile && file.length() == size) { "安装包大小与官方记录不一致" }
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buf = ByteArray(65536)
        while (true) {
            val count = input.read(buf)
            if (count < 0) break
            digest.update(buf, 0, count)
        }
    }
    val actual = digest.digest().joinToString("") { "%02x".format(it) }
    require(actual == sha) { "安装包 SHA-256 校验未通过" }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

private fun formatSpeed(bytesPerSec: Long): String = when {
    bytesPerSec >= 1024L * 1024L -> "%.1f MB/s".format(bytesPerSec / (1024.0 * 1024.0))
    bytesPerSec >= 1024L -> "%.0f KB/s".format(bytesPerSec / 1024.0)
    bytesPerSec > 0L -> "$bytesPerSec B/s"
    else -> ""
}

internal class DesktopUpdater(
    private val s: Library,
    private val findRelease: (DesktopUpdateChannel, Boolean, String?) -> DesktopRelease? = ::checkDesktopRelease,
) {
    private val windows = System.getProperty("os.name").startsWith("Windows")
    private var job: Job? = null
    private var launchChecked = false

    var checking by mutableStateOf(false); private set
    var downloading by mutableStateOf(false); private set
    var downloadedBytes by mutableStateOf(0L); private set
    var totalBytes by mutableStateOf(0L); private set
    var speedBytesPerSec by mutableStateOf(0L); private set
    var activeSourceLabel by mutableStateOf(""); private set
    var status by mutableStateOf(""); private set
    var error by mutableStateOf<String?>(null); private set
    var available by mutableStateOf<DesktopRelease?>(null); private set
    var readyFile by mutableStateOf<File?>(null); private set
    var checkedChannel by mutableStateOf(s.opt.updateChannel); private set
    var bannerDismissed by mutableStateOf(false); private set

    val busy: Boolean get() = checking || downloading

    val bannerRelease: DesktopRelease?
        get() {
            val rel = available ?: return null
            if (bannerDismissed) return null
            if (s.opt.ignoredUpdates[checkedChannel] == rel.updateKey) return null
            return rel
        }

    fun selectChannel(channel: DesktopUpdateChannel) {
        if (s.opt.updateChannel == channel) return
        cancel()
        s.opt.updateChannel = channel
        s.opt.updateChannelExplicit = true
        s.store()
        available = null
        readyFile = null
        status = ""
        error = null
        bannerDismissed = false
        checkedChannel = channel
        check(manual = true)
    }

    fun selectSource(source: DesktopUpdateSource) {
        if (s.opt.updateSource == source) return
        s.opt.updateSource = source
        s.store()
    }

    fun toggleAutoCheck(enabled: Boolean) {
        s.opt.autoCheckUpdates = enabled
        s.store()
    }

    fun dismissBanner() {
        bannerDismissed = true
    }

    fun ignoreAvailable() {
        val rel = available ?: return
        s.opt.ignoredUpdates[checkedChannel] = rel.updateKey
        s.store()
        bannerDismissed = true
        status = "已忽略版本 ${rel.displayVersion}"
    }

    fun cancel() {
        if (checking) status = "已取消检查" else if (downloading) status = "已取消下载"
        job?.cancel()
        job = null
        checking = false
        downloading = false
        speedBytesPerSec = 0L
        activeSourceLabel = ""
    }

    /** A blocking request outlives its cancellation, so a replaced job must not touch the newer one's state. */
    private fun CoroutineScope.isLatest(): Boolean = job === coroutineContext[Job]

    fun checkOnLaunch() {
        if (launchChecked || !s.opt.autoCheckUpdates) return
        launchChecked = true
        check(manual = false)
    }

    fun check(manual: Boolean = true) {
        if (downloading) return
        job?.cancel()
        val channel = s.opt.updateChannel
        checkedChannel = channel
        checking = true
        error = null
        if (manual) {
            status = if (channel == DesktopUpdateChannel.CI) "正在检查 CI 预发布版本…" else "正在检查正式版本…"
            bannerDismissed = false
        }
        job = s.scope.launch {
            try {
                val serverUrl = runCatching { s.desk.community.accounts.server }.getOrNull()
                val latest = withContext(Dispatchers.IO) { findRelease(channel, windows, serverUrl) }
                ensureActive()
                if (latest == null) {
                    available = null
                    readyFile = null
                    if (manual) status = if (channel == DesktopUpdateChannel.CI) "暂未找到本系统的 CI 安装包" else "上游暂无本系统的正式版安装包"
                } else if (!isNewerDesktopRelease(latest, DesktopBuildInfo.current, channel)) {
                    available = null
                    readyFile = null
                    if (manual) {
                        status = if (channel == DesktopUpdateChannel.CI) {
                            "已是最新桌面 CI 版本（${DesktopBuildInfo.current.displayLabel()}）"
                        } else {
                            "已是最新正式版本（${DesktopBuildInfo.current.version}）"
                        }
                    }
                } else {
                    available = latest
                    val cached = withContext(Dispatchers.IO) { findVerifiedCachedInstaller(latest) }
                    ensureActive()
                    readyFile = cached
                    if (cached != null) {
                        status = "发现新版本 ${latest.displayVersion}（本地已有校验通过的安装包，可直接安装）"
                    } else if (manual) {
                        status = "发现新版本 · ${latest.displayVersion}"
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (manual && isLatest()) {
                    error = describeUpdateError(e)
                    status = ""
                }
            } finally {
                if (isLatest()) {
                    checking = false
                    job = null
                }
            }
        }
    }

    fun download() {
        val targetRelease = available ?: return
        if (busy) return
        downloading = true
        error = null
        downloadedBytes = 0L
        totalBytes = targetRelease.size
        speedBytesPerSec = 0L
        val sources = s.opt.updateSource.fallbacks()
        job = s.scope.launch {
            try {
                val existing = withContext(Dispatchers.IO) { findVerifiedCachedInstaller(targetRelease) }
                if (existing != null) {
                    readyFile = existing
                    status = "本地安装包 SHA-256 校验通过，可直接安装"
                    return@launch
                }
                val verifiedFile = withContext(Dispatchers.IO) {
                    val folder = File(support, "Updates").apply { mkdirs() }
                    val target = File(folder, targetRelease.cacheFileName)
                    val part = Files.createTempFile(folder.toPath(), "update-", ".part").toFile()
                    val failures = mutableListOf<String>()
                    try {
                        var downloaded = false
                        for ((idx, source) in sources.withIndex()) {
                            ensureActive()
                            val url = source.downloadUrl(targetRelease)
                            withContext(Dispatchers.Main) {
                                activeSourceLabel = source.label
                                downloadedBytes = 0L
                                totalBytes = targetRelease.size
                                speedBytesPerSec = 0L
                                status = if (idx == 0) "正在从 ${source.label} 下载…" else "已自动切换至 ${source.label} 下载…"
                            }
                            var lastSampleTime = System.nanoTime()
                            var lastSampleBytes = 0L
                            try {
                                MediaDownloadTransfer(downloadHttp).fetch(url, part, targetRelease.size) { received, total ->
                                    val now = System.nanoTime()
                                    val elapsedNs = (now - lastSampleTime).coerceAtLeast(1L)
                                    val deltaBytes = (received - lastSampleBytes).coerceAtLeast(0L)
                                    val instSpeed = if (elapsedNs >= 250_000_000L) {
                                        lastSampleTime = now
                                        lastSampleBytes = received
                                        (deltaBytes * 1_000_000_000L) / elapsedNs
                                    } else {
                                        speedBytesPerSec
                                    }
                                    withContext(Dispatchers.Main) {
                                        downloadedBytes = received
                                        if (total > 0L) totalBytes = total
                                        speedBytesPerSec = instSpeed
                                    }
                                }
                                withContext(Dispatchers.Main) {
                                    status = "正在校验官方 SHA-256 摘要…"
                                    speedBytesPerSec = 0L
                                }
                                targetRelease.verify(part)
                                ensureActive()
                                Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                                pruneOldInstallers(folder, keep = target)
                                downloaded = true
                                break
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                part.delete()
                                failures += "${source.label}: ${describeUpdateError(e)}"
                            }
                        }
                        if (!downloaded) {
                            throw IOException("所有下载源均失败（${failures.firstOrNull().orEmpty()}）")
                        }
                        target
                    } finally {
                        if (part.exists()) part.delete()
                    }
                }
                readyFile = verifiedFile
                status = if (windows) {
                    "SHA-256 校验通过，点击下方按钮即可启动安装器并自动退出"
                } else {
                    "SHA-256 校验通过，点击下方按钮打开磁盘映像"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isLatest()) {
                    error = describeUpdateError(e)
                    status = ""
                }
            } finally {
                if (isLatest()) {
                    downloading = false
                    speedBytesPerSec = 0L
                    activeSourceLabel = ""
                    job = null
                }
            }
        }
    }

    fun install(d: TabletModel) {
        val rel = available ?: return
        val file = readyFile ?: return
        if (busy) return
        s.scope.launch {
            try {
                withContext(Dispatchers.IO) { rel.verify(file) }
                if (windows) {
                    status = "正在启动安装程序并退出流声音乐…"
                    withContext(Dispatchers.IO) {
                        val proc = ProcessBuilder(file.absolutePath).start()
                        delay(350)
                        if (!proc.isAlive && proc.exitValue() != 0) {
                            throw IOException("安装程序启动失败（退出码 ${proc.exitValue()}）")
                        }
                    }
                    d.requestQuit?.invoke() ?: run {
                        s.store()
                        Audio.cmd(7)
                    }
                } else {
                    d.openExternal(file.absolutePath)
                    status = "已打开磁盘映像，请将 CurrentMusic 拖入“应用程序”完成替换"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                readyFile = null
                error = "无法启动安装包：${describeUpdateError(e)}"
                status = ""
            }
        }
    }

    fun revealInFolder(d: TabletModel) {
        val file = readyFile ?: return
        if (!file.isFile) return
        runCatching {
            if (windows) {
                ProcessBuilder("explorer.exe", "/select,${file.absolutePath}").start()
            } else {
                ProcessBuilder("open", "-R", file.absolutePath).start()
            }
        }.onFailure {
            d.openExternal(file.parentFile.absolutePath)
        }
    }

    private fun findVerifiedCachedInstaller(release: DesktopRelease): File? {
        val folder = File(support, "Updates")
        val target = File(folder, release.cacheFileName)
        if (!target.isFile || target.length() != release.size) return null
        return runCatching { release.verify(target); target }.getOrNull()
    }

    private fun pruneOldInstallers(folder: File, keep: File) {
        folder.listFiles()?.forEach { child ->
            if (child.isFile && child != keep &&
                (child.name.endsWith(".dmg") || child.name.endsWith(".exe") || child.name.endsWith(".part"))
            ) {
                child.delete()
            }
        }
    }

    private fun describeUpdateError(e: Exception): String {
        val msg = e.message?.trim().orEmpty()
        return when {
            msg.isNotEmpty() && (msg.contains("GitHub") || msg.contains("SHA-256") || msg.contains("所有下载源") ||
                msg.contains("大小") || msg.contains("HTTP") || msg.contains("安装包") || msg.contains("下载")) -> msg
            e is java.net.SocketTimeoutException -> "连接超时，请尝试切换其他下载镜像源"
            e is java.net.UnknownHostException -> "无法解析服务器域名，请检查网络连接"
            e is IOException -> "网络连接异常，请切换下载源或稍后重试"
            else -> "检查或下载更新失败，请稍后重试"
        }
    }
}

@Composable
internal fun DesktopUpdateBanner(d: TabletModel, modifier: Modifier = Modifier) {
    val updater = d.updates
    val release = updater.bannerRelease ?: return
    if (d.page.kind == "关于") return
    val colors = COUITheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.primary.copy(alpha = 0.14f))
            .border(1.dp, colors.primary.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Label(
                "发现新版本 · ${release.displayVersion}" + if (release.prerelease) "（CI 预发布）" else "",
                14,
                white,
                bold,
            )
            val sub = if (updater.downloading && updater.totalBytes > 0L) {
                val pct = (updater.downloadedBytes * 100L / updater.totalBytes).coerceIn(0L, 100L)
                "正在后台下载 $pct% · ${formatBytes(updater.downloadedBytes)} / ${formatBytes(updater.totalBytes)}"
            } else if (updater.readyFile != null) {
                "安装包已校验就绪，前往「关于」立即安装"
            } else {
                "${release.name} · ${formatBytes(release.size)}"
            }
            Label(sub, 12, secondary)
        }
        TabletButton("查看更新", primary = true) { d.go("关于") }
        Pill("忽略") { updater.ignoreAvailable() }
        Pill("×") { updater.dismissBanner() }
    }
}

@Composable
internal fun DesktopUpdates(d: TabletModel) {
    val updater = d.updates
    val opt = d.s.opt
    val windows = remember { System.getProperty("os.name").startsWith("Windows") }
    val build = DesktopBuildInfo.current

    SettingsGroup {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Label("桌面版更新", 16, white, bold)
                    Label("当前构建：${build.displayLabel()}", 12, secondary)
                }
                if (updater.busy) {
                    TabletButton("取消") { updater.cancel() }
                } else {
                    TabletButton("检查更新", primary = true) { updater.check(manual = true) }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Label("更新通道", 13, secondary)
                SettingsSegmentedControl(
                    labels = DesktopUpdateChannel.entries.map { it.label },
                    selected = DesktopUpdateChannel.entries.indexOf(opt.updateChannel),
                    onSelect = { updater.selectChannel(DesktopUpdateChannel.entries[it]) },
                    tag = "desktop_update_channel",
                    enabled = !updater.downloading,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Label("优先下载源（失败自动回退备用镜像，强制校验官方 SHA-256）", 12, secondary)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DesktopUpdateSource.entries.take(3).forEach { source ->
                        Pill(source.label, selected = opt.updateSource == source) { updater.selectSource(source) }
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DesktopUpdateSource.entries.drop(3).forEach { source ->
                        Pill(source.label, selected = opt.updateSource == source) { updater.selectSource(source) }
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Label("启动时自动检查更新", 14, white)
                    Label("在首页顶部轻提示新版本，可按版本忽略", 12, secondary)
                }
                GlassSwitch(opt.autoCheckUpdates, { updater.toggleAutoCheck(it) })
            }

            updater.error?.let { err ->
                Label(err, 13, COUITheme.colorScheme.red)
            }
            if (updater.status.isNotBlank()) {
                Label(updater.status, 13, secondary)
            }

            updater.available?.let { release ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(white.copy(alpha = 0.06f))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Label("${release.title}  ·  ${release.displayVersion}", 15, white, bold)
                            val meta = buildList {
                                add(release.name)
                                add(formatBytes(release.size))
                                if (release.publishedAt.isNotBlank()) add(release.publishedAt)
                                release.desktopCommit?.take(7)?.let { add("commit $it") }
                            }.joinToString(" · ")
                            Label(meta, 12, secondary)
                        }
                    }

                    if (release.notes.isNotBlank()) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = 220.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(white.copy(alpha = 0.04f))
                                .verticalScroll(rememberScrollState())
                                .padding(10.dp),
                        ) {
                            MarkdownText(
                                markdown = release.notes,
                                onLinkClick = { d.openExternal(it) },
                                compact = true,
                                allowImages = false,
                            )
                        }
                    }

                    if (updater.downloading) {
                        val fraction = if (updater.totalBytes > 0L) {
                            (updater.downloadedBytes.toFloat() / updater.totalBytes.toFloat()).coerceIn(0f, 1f)
                        } else 0f
                        LinearProgressIndicator(
                            progress = fraction,
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                            color = COUITheme.colorScheme.primary,
                            backgroundColor = white.copy(alpha = 0.14f),
                        )
                        val speedText = formatSpeed(updater.speedBytesPerSec)
                        val detail = buildList {
                            add("${(fraction * 100f).toInt()}%")
                            add("${formatBytes(updater.downloadedBytes)} / ${formatBytes(updater.totalBytes)}")
                            if (speedText.isNotEmpty()) add(speedText)
                            if (updater.activeSourceLabel.isNotEmpty()) add("来源：${updater.activeSourceLabel}")
                        }.joinToString(" · ")
                        Label(detail, 12, secondary)
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        when {
                            updater.downloading -> TabletButton("取消下载") { updater.cancel() }
                            updater.readyFile != null -> {
                                TabletButton(
                                    if (windows) "安装更新并退出" else "打开磁盘映像 (.dmg)",
                                    primary = true,
                                ) { updater.install(d) }
                                Pill(if (windows) "在资源管理器显示" else "在访达中显示") { updater.revealInFolder(d) }
                            }
                            else -> {
                                TabletButton("下载更新 (${formatBytes(release.size)})", primary = true) { updater.download() }
                                Pill("忽略此版本") { updater.ignoreAvailable() }
                            }
                        }
                        Pill("查看 Release 页面") { d.openExternal(release.pageUrl) }
                    }
                }
            }
        }
    }
}
