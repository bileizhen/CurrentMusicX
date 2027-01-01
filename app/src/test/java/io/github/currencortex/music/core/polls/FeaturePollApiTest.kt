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
            poll, poll.replace("true", "false"), poll.replace("null", """{"vote":"unknown"}"""),
            poll.replace("active", "closed"), poll.replace("all", "stable"),
            poll.replace("Lyrics", " "), poll.replace("4294967297", "0"),
            poll.replace(""","myVote":null""", ""), "null",
        ).joinToString()
        fun parse(auth: Boolean) = FeaturePollApi.parseList(
            Json.parseToJsonElement("""{"authenticated":$auth,"items":[$items]}""")
        )
        assertTrue(parse(false).isEmpty())
        assertEquals(listOf(FeaturePoll(4294967297L, "Lyrics", "", "", channel = "all")), parse(true))
    }

    @Test fun preservesVoteAndMetadataWithoutInventingMissingCounts() {
        val item = poll.dropLast(1).replace("null", """{"vote":"like"}""") +
            ""","pinned":true,"endsAt":"2027-01-02T00:00:00Z","decision":"pending","counts":{"like":7,"dislike":3}}"""
        fun parse(raw: String) = FeaturePollApi.parseList(
            Json.parseToJsonElement("""{"authenticated":true,"items":[$raw]}""")
        ).single()
        val result = parse(item)
        assertEquals("like", result.myVote)
        assertTrue(result.pinned)
        assertEquals("2027-01-02T00:00:00Z", result.endsAt)
        assertEquals("pending", result.decision)
        assertEquals(PollCounts(7, 3), result.counts)
        assertEquals(10L, result.counts!!.total)
        assertNull(parse(item.replace(":7", ":-1")).counts)
    }

    @Test fun sendsAuthenticatedCiRequestsAndAcceptsUnchangedVotes() = runBlocking {
        val requests = ConcurrentLinkedQueue<LocalHttpRequest>()
        LocalHttpTestServer { request ->
            requests.add(request)
            LocalHttpResponse(body = if (request.method == "GET")
                """{"authenticated":true,"items":[$poll,${poll.replace("null", "\"like\"")}]}"""
            else """{"ok":true,"changed":false}""")
        }.use { server ->
            val session = RequestSession(server.url("/cm/"), "token")
            val api = ApiClient({ session.server }, { session.token }, {})
            val items = FeaturePollApi.list(api, session, version)
            assertEquals("like", items.last().myVote)
            val item = items.first()
            val get = requests.remove()
            assertEquals("GET", get.method)
            assertEquals("/cm/x/polls", get.path)
            assertEquals("Bearer token", get.headers["authorization"])
            assertEquals(mapOf("channel" to listOf("ci"), "appVersion" to listOf(version),
                "unvotedOnly" to listOf("0")), get.queryParams)
            for (choice in listOf("like", "dislike")) {
                assertNull(FeaturePollApi.vote(api, session, version, item.id, choice == "like"))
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
    @Test fun readsBothVoteCountFormats() = runBlocking {
        LocalHttpTestServer { request ->
            val counts = """{"like":8,"dislike":3}"""
            LocalHttpResponse(body = if (request.path.endsWith("/1/vote"))
                """{"ok":true,"counts":$counts}"""
            else """{"ok":true,"poll":{"counts":$counts}}""")
        }.use { server ->
            val session = RequestSession(server.url(), "token")
            val api = ApiClient({ session.server }, { session.token }, {})
            for (id in 1L..2L) {
                assertEquals(PollCounts(8, 3), FeaturePollApi.vote(api, session, version, id, true))
            }
        }
    }

    @Test fun resultsUseSnapshotOrEstimateOneVote() {
        val item = FeaturePoll(1, "Title", "", "", counts = PollCounts(3, 2))
        val voted = item.afterVote(true, null)
        assertEquals(PollCounts(4, 2), voted.counts)
        assertEquals(voted, voted.afterVote(true, null))
        assertEquals(PollCounts(3, 3), voted.afterVote(false, null).counts)
        assertEquals(PollCounts(7, 8), item.afterVote(true, PollCounts(7, 8)).counts)
    }

    @Test fun distinguishesTerminalAndRetryableErrors() {
        fun mapped(status: Int) = pollFailure(ApiException(ErrorKind.Server, status))
        assertEquals(PollFailure.Login, mapped(401))
        assertEquals(PollFailure.Closed, mapped(404))
        assertEquals(PollFailure.Closed, mapped(409))
        assertEquals(PollFailure.Limited, mapped(429))
        assertEquals(PollFailure.Retry, pollFailure(java.io.IOException()))
    }

    @Test fun formatsMarkdownAndKeepsLineBreaks() {
        val text = io.github.currencortex.music.feature.polls.pollMarkdown("**说明**\r\n- `IPA`\n- **支持**")
        assertEquals("说明\n•  IPA\n•  支持", text.text)
        assertEquals(3, text.spanStyles.size)
        assertEquals(androidx.compose.ui.text.font.FontWeight.Bold, text.spanStyles.first().item.fontWeight)
        assertEquals(androidx.compose.ui.text.font.FontFamily.Monospace, text.spanStyles[1].item.fontFamily)
    }
}
