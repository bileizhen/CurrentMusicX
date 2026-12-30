package io.github.currencortex.music.core.polls

import io.github.currencortex.music.core.network.ApiClient
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.network.RequestSession
import kotlinx.serialization.json.*

data class FeaturePoll(val id: Long, val title: String, val summary: String, val detail: String)

object FeaturePollApi {
    private const val PATH = "x/polls"

    suspend fun list(api: ApiClient, session: RequestSession, version: String): List<FeaturePoll> {
        if (session.token.isNullOrBlank()) return emptyList()
        return parseList(api.request(
            "GET", PATH,
            query = mapOf("channel" to "ci", "appVersion" to version, "unvotedOnly" to "1"),
            authenticated = true, expectedSession = session, projectOnly = true, callTimeoutMillis = 8000,
        ))
    }

    internal fun parseList(response: JsonElement): List<FeaturePoll> {
        val root = response as? JsonObject ?: throw ApiException(ErrorKind.Parse)
        if (root["authenticated"] != JsonPrimitive(true)) return emptyList()
        val items = root["items"] as? JsonArray ?: throw ApiException(ErrorKind.Parse)
        return items.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            if (item["acceptingVotes"] != JsonPrimitive(true) || item["myVote"] != JsonNull)
                return@mapNotNull null
            if ("status" in item && item.text("status") != "active") return@mapNotNull null
            if ("channel" in item && item.text("channel") !in setOf("ci", "all")) return@mapNotNull null
            val id = (item["id"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
            val title = item.text("title")
            if (id <= 0 || title.isBlank()) return@mapNotNull null
            FeaturePoll(id, title, item.text("summary"), item.text("detail"))
        }
    }

    private fun JsonObject.text(key: String) =
        (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()

    suspend fun vote(api: ApiClient, session: RequestSession, version: String, id: Long, like: Boolean) {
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
        if ((response as? JsonObject)?.get("ok") != JsonPrimitive(true))
            throw ApiException(ErrorKind.Server)
    }
}
