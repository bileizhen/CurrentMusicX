package io.github.currencortex.music.core.polls

import io.github.currencortex.music.core.network.ApiClient
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.network.RequestSession
import kotlinx.serialization.json.*

data class PollCounts(val likes: Int, val dislikes: Int) {
    val total: Long get() = likes.toLong() + dislikes
}

data class FeaturePoll(
    val id: Long,
    val title: String,
    val summary: String,
    val detail: String,
    val channel: String = "ci",
    val pinned: Boolean = false,
    val endsAt: String? = null,
    val decision: String? = null,
    val counts: PollCounts? = null,
    val myVote: String? = null,
)

internal fun FeaturePoll.afterVote(like: Boolean, latest: PollCounts?): FeaturePoll {
    val choice = if (like) "like" else "dislike"
    val previous = counts ?: PollCounts(0, 0)
    val estimate = if (myVote == choice) previous else PollCounts(
        (previous.likes + if (like) 1 else if (myVote == "like") -1 else 0).coerceAtLeast(0),
        (previous.dislikes + if (!like) 1 else if (myVote == "dislike") -1 else 0).coerceAtLeast(0),
    )
    return copy(myVote = choice, counts = latest ?: estimate)
}

internal enum class PollFailure(val message: String, val terminal: Boolean = false) {
    Closed("该投票已结束或不可用", true),
    Login("登录已失效，请重新登录", true),
    Limited("操作频繁，请稍后再试"),
    Retry("提交失败，请检查网络后重试"),
}

internal fun pollFailure(error: Exception): PollFailure {
    val api = error as? ApiException
    return when {
        api?.status in listOf(404, 409) || api?.kind == ErrorKind.NotFound -> PollFailure.Closed
        api?.status == 401 || api?.kind == ErrorKind.Unauthorized -> PollFailure.Login
        api?.status == 429 || api?.kind == ErrorKind.RateLimited -> PollFailure.Limited
        else -> PollFailure.Retry
    }
}

object FeaturePollApi {
    private const val PATH = "x/polls"

    suspend fun list(api: ApiClient, session: RequestSession, version: String): List<FeaturePoll> {
        if (session.token.isNullOrBlank()) return emptyList()
        return parseList(api.request(
            "GET", PATH,
            query = mapOf("channel" to "ci", "appVersion" to version, "unvotedOnly" to "0"),
            authenticated = true, expectedSession = session, projectOnly = true, callTimeoutMillis = 8000,
        ))
    }

    internal fun parseList(response: JsonElement): List<FeaturePoll> {
        val root = response as? JsonObject ?: throw ApiException(ErrorKind.Parse)
        if (root["authenticated"] != JsonPrimitive(true)) return emptyList()
        val items = root["items"] as? JsonArray ?: throw ApiException(ErrorKind.Parse)
        return items.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            if (item["acceptingVotes"] != JsonPrimitive(true))
                return@mapNotNull null
            if ("status" in item && item.text("status") != "active") return@mapNotNull null
            if ("channel" in item && item.text("channel") !in setOf("ci", "all")) return@mapNotNull null
            val id = (item["id"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
            val title = item.text("title")
            if (id <= 0 || title.isBlank()) return@mapNotNull null
            val vote = when (val raw = item["myVote"]) {
                JsonNull -> null
                is JsonObject -> raw.text("vote")
                is JsonPrimitive -> raw.content
                else -> return@mapNotNull null
            }
            if (vote != null && vote != "like" && vote != "dislike") return@mapNotNull null
            FeaturePoll(
                id, title, item.text("summary"), item.text("detail"),
                channel = item.text("channel").ifEmpty { "ci" },
                pinned = item["pinned"] == JsonPrimitive(true),
                endsAt = item.text("endsAt").ifBlank { null },
                decision = item.text("decision").ifBlank { null },
                counts = parseCounts(item["counts"]),
                myVote = vote,
            )
        }
    }

    private fun parseCounts(value: JsonElement?): PollCounts? {
        val counts = value as? JsonObject ?: return null
        fun count(key: String) = (counts[key] as? JsonPrimitive)?.intOrNull?.takeIf { it >= 0 }
        return PollCounts(
            count("like") ?: count("likes") ?: return null,
            count("dislike") ?: count("dislikes") ?: return null,
        )
    }

    private fun JsonObject.text(key: String) =
        (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()

    suspend fun vote(api: ApiClient, session: RequestSession, version: String, id: Long, like: Boolean): PollCounts? {
        require(id > 0)
        if (session.token.isNullOrBlank()) throw ApiException(ErrorKind.Unauthorized)
        val response = api.request(
            "PUT", "$PATH/$id/vote",
            body = buildJsonObject {
                put("vote", if (like) "like" else "dislike")
                put("appVersion", version)
                put("channel", "ci")
            },
            authenticated = true, expectedSession = session, projectOnly = true, callTimeoutMillis = 8000,
        )
        if (response !is JsonObject || response["ok"] != JsonPrimitive(true))
            throw ApiException(ErrorKind.Server)
        return parseCounts(response["counts"]) ?: parseCounts((response["poll"] as? JsonObject)?.get("counts"))
    }
}
