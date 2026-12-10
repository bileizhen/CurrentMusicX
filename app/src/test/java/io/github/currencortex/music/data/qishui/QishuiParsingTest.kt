package io.github.currencortex.music.data.qishui

import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class QishuiParsingTest {
    @Test
    fun `base info tracks are deduplicated by parsed media id`() {
        fun row(id: String): JsonObject = buildJsonObject {
            putJsonObject("track_entity") {
                putJsonObject("base_info") {
                    put("id", id)
                    put("name", "Track $id")
                }
            }
        }

        val tracks = QishuiParsing.tracks(listOf(
            row("7000000000000000001"),
            row("7000000000000000001"),
            row("7000000000000000002"),
        ))

        assertEquals(listOf("7000000000000000001", "7000000000000000002"),
            tracks.map { it.qishui?.id })
    }

    @Test
    fun `comments read next cursor and numeric pagination flag`() {
        val response = json("""
            {"data":{"comments":[{"id":"10","content":"一条热评"},{"id":"10"}],
              "cursor":"current","next_cursor":"next","has_more":1,"count":1,"total_count":42}}
        """)
        val page = QishuiParsing.commentsPage(response, "current")

        assertEquals(listOf("10"), page.comments.map { it.id })
        assertEquals("next", page.nextCursor)
        assertEquals(42L, page.total)
        assertTrue(page.hasMore)
    }

    @Test
    fun `reply wrappers and image placeholders survive parsing`() {
        val response = json("""
            {"comments":null,"reply_infos":[{"comment":{"comment_id":"11",
              "audio":null,"image_list":[{}],"reply_to":{"content":"原评论","user":{"nickname":"听友"}}}}],
              "cursor":"end","has_more":false}
        """)
        val page = QishuiParsing.commentsPage(response, "start")

        assertEquals("11", page.comments.single().id)
        assertEquals("[图片评论]", page.comments.single().content)
        assertEquals("听友", page.comments.single().replyToNickname)
        assertEquals(null, page.total)
        assertFalse(page.hasMore)
    }

    @Test
    fun `a stalled comments cursor is a retryable load failure`() {
        val response = json("""{"comments":[],"cursor":"same","has_more":true}""")
        val error = assertThrows(ApiException::class.java) { QishuiParsing.commentsPage(response, "same") }
        assertEquals(ErrorKind.Parse, error.kind)
    }

    private fun json(value: String): JsonObject = Json.parseToJsonElement(value.trimIndent()).jsonObject
}
