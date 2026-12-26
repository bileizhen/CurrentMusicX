package io.github.currencortex.music.data.feedback

import io.github.currencortex.music.core.network.readResponse
import io.github.currencortex.music.core.update.Version
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

@Serializable
internal data class FeedbackProgress(
    val status: FeedbackResolution,
    val reply: String? = null,
    val pullRequest: Int? = null,
    /** Target milestone only, even after closure. No release is implied. */
    val version: String? = null,
    // A write in the same millisecond can otherwise omit the dynamic default.
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault
    val checkedAt: Long = System.currentTimeMillis(),
    val releaseTag: String? = null,
    val releaseLookupFailed: Boolean = false,
)

@Serializable
internal enum class FeedbackResolution {
    OPEN, INVESTIGATING, IN_PROGRESS, BLOCKED, NEEDS_INFO, VERIFYING, COMPLETED, CLOSED,
}

private const val REPO = "https://api.github.com/repos/bileizhen/CurrentMusicX"
private const val MAX_BYTES = 2L * 1024 * 1024
private val lastPage = Regex("[?&]page=([1-9][0-9]*)(?:&[^>]*)?>;\\s*rel=\"last\"")
private val team = setOf("OWNER", "MEMBER", "COLLABORATOR")
private val closedWithoutCompletion = setOf("重复", "无效", "不处理", "不予处理", "自动关闭待补充")

internal class FeedbackProgressClient(private val calls: Call.Factory = http) {
    suspend fun fetch(issueNumber: Int): FeedbackProgress = withContext(Dispatchers.IO) {
        require(issueNumber > 0)
        val url = "$REPO/issues/$issueNumber"
        val issue = FeedbackIssue(issueNumber, get(url).json.jsonObject)
        val timeline = "$url/timeline?per_page=100"
        val first = get(timeline)
        // Only reuse a page number, never follow a URL supplied in a header or event.
        val end = first.last?.takeIf { it > 1 }?.let { get("$timeline&page=$it").json.jsonArray }
        val progress = issue.progress(first.json.jsonArray + end.orEmpty())
        val pr = progress.pullRequest ?: return@withContext progress
        val releases = releases()
        progress.copy(releaseTag = releases?.get(pr), releaseLookupFailed = releases == null)
    }

    private val releaseLock = Mutex()
    private var nextCheck = 0L
    // Null also covers the retry window after a failed fetch. An empty index is a valid result.
    private var tagsByPr: Map<Int, String>? = null

    // One index for all reports. A failure here must not hide the issue status or team reply.
    private suspend fun releases(): Map<Int, String>? = releaseLock.withLock {
        val now = System.currentTimeMillis()
        if (now >= nextCheck) {
            try {
                tagsByPr = feedbackReleases(get("$REPO/releases?per_page=10").json.jsonArray)
                nextCheck = now + TimeUnit.HOURS.toMillis(1)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                tagsByPr = null
                nextCheck = now + RELEASE_RETRY_MS
            }
        }
        tagsByPr
    }

    private data class Page(val json: JsonElement, val last: Int?)

    private suspend fun get(url: String): Page {
        if (System.currentTimeMillis() < retryAt.get()) throw IOException("GitHub 请求过于频繁，请稍后再试")
        val request = Request.Builder().url(url)
            .header("User-Agent", "CurrentMusicX-Android")
            .header("Accept", "application/vnd.github+json")
            .build()
        return calls.newCall(request).readResponse { response ->
            val exhausted = response.header("X-RateLimit-Remaining") == "0"
            if (exhausted || response.code == 403 || response.code == 429) {
                val now = System.currentTimeMillis()
                val reset = response.header("X-RateLimit-Reset")?.toLongOrNull()?.takeIf { exhausted }
                val delay = response.header("Retry-After")?.toLongOrNull()?.takeIf { it > 0 } ?: 60L
                retryAt.updateAndGet { maxOf(it, now + delay * 1000, (reset ?: 0L) * 1000) }
            }
            if (response.code != 200) throw IOException("GitHub HTTP ${response.code}")
            val source = requireNotNull(response.body).source()
            if (source.request(MAX_BYTES + 1)) throw IOException("GitHub 响应过大")
            val last = lastPage.find(response.header("Link").orEmpty())?.groupValues?.get(1)?.toIntOrNull()
            Page(Json.parseToJsonElement(source.readUtf8()), last)
        }
    }

    companion object {
        const val RELEASE_RETRY_MS = 5L * 60 * 1000
        private val retryAt = AtomicLong()
        private val http by lazy {
            OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .connectTimeout(5, TimeUnit.SECONDS)
                .callTimeout(10, TimeUnit.SECONDS)
                .build()
        }
    }
}

internal class FeedbackIssue(issueNumber: Int, issue: JsonObject) {
    private val status: FeedbackResolution
    private val version = (issue["milestone"] as? JsonObject)?.text("title")?.trim()
        ?.takeIf { Version.parse(it) != null }

    init {
        require(
            issue["number"] == JsonPrimitive(issueNumber) && issue.text("repository_url") == REPO &&
                "pull_request" !in issue
        ) { "GitHub Issue 不匹配" }
        val labels = (issue["labels"] as? JsonArray).orEmpty().mapNotNull {
            (it as? JsonObject)?.text("name") ?: (it as? JsonPrimitive)?.content
        }
        status = when (issue.text("state")) {
            "closed" -> if (issue.text("state_reason") == "completed" && labels.none(closedWithoutCompletion::contains)) {
                FeedbackResolution.COMPLETED
            } else FeedbackResolution.CLOSED
            "open" -> when {
                "状态：阻塞" in labels -> FeedbackResolution.BLOCKED
                "等待补充信息" in labels -> FeedbackResolution.NEEDS_INFO
                "状态：待验证" in labels -> FeedbackResolution.VERIFYING
                "状态：进行中" in labels -> FeedbackResolution.IN_PROGRESS
                "状态：排查中" in labels -> FeedbackResolution.INVESTIGATING
                "待平台支持" in labels -> FeedbackResolution.BLOCKED
                else -> FeedbackResolution.OPEN
            }
            else -> throw IOException("GitHub Issue 状态无效")
        }
    }

    fun progress(timeline: List<JsonElement>): FeedbackProgress {
        val events = timeline.asReversed().filterIsInstance<JsonObject>()
        return FeedbackProgress(
            status = status,
            reply = events.firstNotNullOfOrNull { it.teamReply() },
            pullRequest = events.firstNotNullOfOrNull { it.relatedPullRequest() },
            version = version,
        )
    }
}

private fun JsonObject.teamReply(): String? {
    if (text("event") != "commented" || text("author_association") !in team) return null
    val user = this["user"] as? JsonObject ?: return null
    val login = user.text("login") ?: return null
    if (user.text("type") != "User" || login.isBlank() || login.endsWith("[bot]", ignoreCase = true) ||
        this["minimized"] == JsonPrimitive(true)
    ) return null
    val body = text("body")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return if (body.length <= 1000) body else body.take(999).dropLastWhile { it.isHighSurrogate() } + "…"
}

private fun JsonObject.relatedPullRequest(): Int? {
    if (text("event") != "cross-referenced") return null
    val source = this["source"] as? JsonObject ?: return null
    val issue = source["issue"] as? JsonObject ?: return null
    val pr = issue["pull_request"] as? JsonObject ?: return null
    val number = (issue["number"] as? JsonPrimitive)?.intOrNull ?: return null
    return number.takeIf {
        it > 0 && source.text("type") == "issue" && issue.text("repository_url") == REPO &&
            pr.text("url") == "$REPO/pulls/$it"
    }
}

private fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

// Match the repository's generated changelog entries, never arbitrary version mentions in comments.
private val releaseEntry = Regex("""^\* .+ by @[A-Za-z0-9-]+ in https://github\.com/bileizhen/CurrentMusicX/pull/([1-9][0-9]*)$""")

internal fun feedbackReleases(releases: JsonArray): Map<Int, String> = buildMap {
    val stable = mutableSetOf<Int>()
    for (release in releases.filterIsInstance<JsonObject>()) {
        if (release["draft"] != JsonPrimitive(false)) continue
        val tag = release.text("tag_name") ?: continue
        if (!tag.startsWith("v") || tag.trim() != tag || Version.parse(tag) == null) continue
        val final = release["prerelease"] == JsonPrimitive(false) && '-' !in tag
        for (line in release.text("body").orEmpty().lineSequence()) {
            val number = releaseEntry.matchEntire(line.trim())?.groupValues?.get(1)?.toIntOrNull() ?: continue
            if (number !in this || (final && number !in stable)) put(number, tag)
            if (final) stable += number
        }
    }
}
