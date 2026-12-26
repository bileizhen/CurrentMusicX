package io.github.currencortex.music.data.qishui

import io.github.currencortex.music.core.network.ApiException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class QishuiPlaylistOwnerTest {
    private val own = "/me/playlist/"
    private val collected = "/me/collection/mixed/"

    private fun row(id: String, owner: String) = """{"playlist":{"base_info":{"id":"$id","owner_id":"$owner"}}}"""

    private fun find(id: String, pages: Map<Pair<String, String>, String>): Pair<String, List<Pair<String, String>>> {
        val requests = mutableListOf<Pair<String, String>>()
        val owner = runBlocking {
            findQishuiPlaylistOwner(id, 10) { path, cursor ->
                requests += path to cursor
                Json.parseToJsonElement(pages.getValue(path to cursor)).jsonObject
            }
        }
        return owner to requests
    }

    @Test fun collectedPlaylistIsFoundAfterOwnListEnds() {
        val (owner, requests) = find("20", mapOf(
            (own to "") to """{"playlists":[${row("10", "me")}],"has_more":false}""",
            (collected to "") to """{"mixed_collections":[${row("20", "other")}],"has_more":false}""",
        ))
        assertEquals("other", owner)
        assertEquals(listOf(own to "", collected to ""), requests)
    }

    @Test fun collectedPlaylistIsFoundWhenOwnListIsMissing() {
        val (owner, _) = find("20", mapOf(
            (own to "") to "{}",
            (collected to "") to """{"mixed_collections":[${row("20", "other")}],"has_more":false}""",
        ))
        assertEquals("other", owner)
    }

    @Test fun collectedPlaylistIsFoundOnLaterPage() {
        val (owner, requests) = find("21", mapOf(
            (own to "") to """{"playlists":[],"has_more":false}""",
            (collected to "") to """{"mixed_collections":[${row("20", "a")}],"has_more":true,"next_cursor":"c1"}""",
            (collected to "c1") to """{"mixed_collections":[${row("21", "b")}],"has_more":false}""",
        ))
        assertEquals("b", owner)
        assertEquals(listOf(own to "", collected to "", collected to "c1"), requests)
    }

    @Test fun ownPlaylistDoesNotRequestCollectedList() {
        val (owner, requests) = find("11", mapOf(
            (own to "") to """{"playlists":[${row("10", "me")}],"has_more":true,"next_cursor":"p1"}""",
            (own to "p1") to """{"playlist_list":[${row("11", "me")}],"has_more":false}""",
        ))
        assertEquals("me", owner)
        assertEquals(listOf(own to "", own to "p1"), requests)
    }

    @Test fun unknownPlaylistReturnsBlank() {
        val (owner, _) = find("99", mapOf(
            (own to "") to """{"playlists":[],"has_more":false}""",
            (collected to "") to """{"mixed_collections":[],"has_more":false}""",
        ))
        assertEquals("", owner)
    }

    @Test fun cursorThatDoesNotAdvanceIsRejected() {
        assertThrows(ApiException::class.java) {
            find("99", mapOf((own to "") to """{"playlists":[],"has_more":true,"next_cursor":""}"""))
        }
    }
}
