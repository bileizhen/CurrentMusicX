package io.github.currencortex.music.core.polls

import io.github.currencortex.music.core.network.ApiClient
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.testutil.LocalHttpRequest
import io.github.currencortex.music.testutil.LocalHttpResponse
import io.github.currencortex.music.testutil.LocalHttpTestServer
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class FeaturePollApiTest {
    private val version = "1.3.6-ci.325+build"
    private val poll = """{"id":4294967297,"title":"Lyrics","channel":"all","status":"active","acceptingVotes":true,"myVote":null}"""

    @Test fun filtersIneligibleAndMalformedItems() {
        val items = listOf(
            poll, poll.replace("true", "false"), poll.replace("null", """{"vote":"like"}"""),
            poll.replace("active", "closed"), poll.replace("all", "stable"),
            poll.replace("Lyrics", " "), poll.replace("4294967297", "0"),
            poll.replace(""","myVote":null""", ""), "null",
        ).joinToString()
        fun parse(auth: Boolean) = FeaturePollApi.parseList(
            Json.parseToJsonElement("""{"authenticated":$auth,"items":[$items]}""")
        )
        assertTrue(parse(false).isEmpty())
        assertEquals(listOf(FeaturePoll(4294967297L, "Lyrics", "", "")), parse(true))
    }

    @Test fun sendsAuthenticatedCiRequestsAndAcceptsUnchangedVotes() = runBlocking {
        val requests = ConcurrentLinkedQueue<LocalHttpRequest>()
        LocalHttpTestServer { request ->
            requests.add(request)
            LocalHttpResponse(body = if (request.method == "GET")
                """{"authenticated":true,"items":[$poll]}"""
            else """{"ok":true,"changed":false}""")
        }.use { server ->
            val session = RequestSession(server.url("/cm/"), "token")
            val api = ApiClient({ session.server }, { session.token }, {})
            val item = FeaturePollApi.list(api, session, version).single()
            val get = requests.remove()
            assertEquals("GET", get.method)
            assertEquals("/cm/x/polls", get.path)
            assertEquals("Bearer token", get.headers["authorization"])
            assertEquals(mapOf("channel" to listOf("ci"), "appVersion" to listOf(version),
                "unvotedOnly" to listOf("1")), get.queryParams)
            for (choice in listOf("like", "dislike")) {
                FeaturePollApi.vote(api, session, version, item.id, choice == "like")
                val put = requests.remove()
                assertEquals("PUT", put.method)
                assertEquals("/cm/x/polls/4294967297/vote", put.path)
                assertEquals("Bearer token", put.headers["authorization"])
                assertEquals(
                    Json.parseToJsonElement("""{"vote":"$choice","appVersion":"$version","channel":"ci"}"""),
                    Json.parseToJsonElement(put.body),
                )
            }
        }
    }

    @Test fun rejectsStaleSessionsAndFailedVotes() = runBlocking {
        LocalHttpTestServer { request ->
            if (request.path.endsWith("/1/vote")) LocalHttpResponse(409)
            else LocalHttpResponse(body = """{"ok":false}""")
        }.use { server ->
            val session = RequestSession(server.url(), "token")
            val api = ApiClient({ session.server }, { session.token }, {})
            suspend fun failure(owner: RequestSession, id: Long): ApiException {
                try {
                    FeaturePollApi.vote(api, owner, version, id, true)
                    error("Expected vote to fail")
                } catch (e: ApiException) {
                    return e
                }
            }
            assertTrue(FeaturePollApi.list(api, RequestSession(session.server, null), version).isEmpty())
            assertEquals(ErrorKind.Unauthorized, failure(RequestSession(session.server, "old"), 1).kind)
            assertEquals(ErrorKind.Unauthorized, failure(RequestSession(server.url("/other/"), "token"), 1).kind)
            assertEquals(409, failure(session, 1).status)
            assertEquals(ErrorKind.Server, failure(session, 2).kind)
        }
    }
}
