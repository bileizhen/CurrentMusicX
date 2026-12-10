package io.github.currencortex.music.data.qishui

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import okhttp3.HttpUrl.Companion.toHttpUrl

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
}
