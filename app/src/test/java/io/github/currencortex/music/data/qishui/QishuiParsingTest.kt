package io.github.currencortex.music.data.qishui

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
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
}
