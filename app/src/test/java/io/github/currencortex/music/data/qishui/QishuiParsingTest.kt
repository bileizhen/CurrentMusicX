package io.github.currencortex.music.data.qishui

import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class QishuiParsingTest {
    @Test
    fun `search thumbnail can downsize an already resized CDN cover`() {
        val base = "https://p3-luna.douyinpic.com/img/tos-cn-i-b829550vbb/cover.png"
        val cover = "$base~tplv-b829550vbb-resize:1080:1080.webp"
        assertEquals("$base~tplv-b829550vbb-resize:160:160.webp", qishuiCoverAtSize(cover.toHttpUrl(), 160))
    }

    @Test
    fun `artwork prefers a resizable CDN candidate over a full-size URL`() {
        val base = "https://p3-luna.douyinpic.com/img/tos-cn-i-b829550vbb/cover.png"
        val artwork = Json.parseToJsonElement("""
            {"urls":["https://example.com/cover.png", "$base~tplv-b829550vbb-image.image"]}
        """.trimIndent())
        assertEquals("$base~tplv-b829550vbb-resize:720:720.webp", qishuiArtwork(artwork))
    }

    @Test
    fun `direct artwork uses the default resize without changing signed URLs`() {
        val base = "https://p6-luna.douyinpic.com/img/tos-cn-i-b829550vbb/cover.png"
        val original = "$base~tplv-b829550vbb-image.image"
        val signed = "$original?x-expires=100&x-signature=a%2Bb"

        assertEquals("$base~tplv-b829550vbb-resize:720:720.webp", qishuiArtwork(JsonPrimitive(original)))
        assertEquals(signed, qishuiArtwork(JsonPrimitive(signed)))
        assertNull(qishuiCoverAtSize(signed.toHttpUrl(), 160))
    }

    @Test
    fun `artist details retain artwork when the response omits the requested ID`() {
        val raw = Json.parseToJsonElement("""
            {
              "base_info": {"name":"Artist","intro":"Profile"},
              "url_avatar":"https://p3-luna.douyinpic.com/img/artist~tplv-b829550vbb-image.image"
            }
        """.trimIndent())
        val result = requireNotNull(QishuiParsing.collection(raw, "artist", fallbackId = "123"))

        assertEquals("123", result.id)
        assertEquals("Artist", result.name)
        assertEquals("Profile", result.subtitle)
        assertEquals("https://p3-luna.douyinpic.com/img/artist~tplv-b829550vbb-resize:720:720.webp", result.cover)
    }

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
    fun `track reads album id and title from its album link`() {
        val track = QishuiParsing.track(json("""
            {"track_entity":{
              "base_info":{"id":"7000000000000000001","name":"Track"},
              "related_info":{"album_link":{"id":7000000000000000002,"name":"Album"}}
            }}
        """))

        assertEquals("Album", track?.album)
        assertEquals("7000000000000000002", track?.qishui?.albumId)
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
    fun `first comments page with missing cursor finishes cleanly without throwing`() {
        val response = json("""
            {"data":{"comments":[{"id":"10","content":"第一页热评"}],"has_more":true,"total_count":1}}
        """)
        val page = QishuiParsing.commentsPage(response, "")

        assertEquals(listOf("10"), page.comments.map { it.id })
        assertEquals("", page.nextCursor)
        assertEquals(1L, page.total)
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
