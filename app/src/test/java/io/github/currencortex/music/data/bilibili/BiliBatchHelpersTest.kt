// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.data.bilibili

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BiliBatchHelpersTest {
    @Test
    fun parseBiliFolderOwnedDetectsCreatedFoldersAndRejectsSeasonsAndOthers() {
        val ownedInfo = Json.parseToJsonElement("""{"id":100,"title":"Mine","upper":{"mid":424242,"name":"me"}}""").jsonObject
        val otherInfo = Json.parseToJsonElement("""{"id":101,"title":"Other","upper":{"mid":999999,"name":"other"}}""").jsonObject
        val fallbackMidInfo = Json.parseToJsonElement("""{"id":102,"title":"Fallback","mid":424242}""").jsonObject

        assertTrue(parseBiliFolderOwned("bili/folder/100", ownedInfo, 424242L))
        assertTrue(parseBiliFolderOwned("bili/folder/102", fallbackMidInfo, 424242L))
        assertFalse(parseBiliFolderOwned("bili/folder/101", otherInfo, 424242L))
        assertFalse(parseBiliFolderOwned("bili/season/100", ownedInfo, 424242L))
        assertFalse(parseBiliFolderOwned("bili/later", ownedInfo, 424242L))
        assertFalse(parseBiliFolderOwned("bili/folder/100", ownedInfo, null))
        assertFalse(parseBiliFolderOwned("bili/folder/100", ownedInfo, 0L))
        assertFalse(parseBiliFolderOwned("bili/folder/100", null, 424242L))
    }

    @Test
    fun biliBatchDelResourcesFormatsDistinctPositiveAidsWithVideoType() {
        assertEquals(
            "101:2,202:2,303:2",
            biliBatchDelResources(listOf(101L, 0L, -5L, 202L, 101L, 303L)),
        )
        assertEquals("", biliBatchDelResources(emptyList()))
        assertEquals("", biliBatchDelResources(listOf(0L, -1L)))
    }
}
