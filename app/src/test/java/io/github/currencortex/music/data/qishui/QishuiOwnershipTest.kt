package io.github.currencortex.music.data.qishui

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QishuiOwnershipTest {
    @Test
    fun `playlist owner from relation info matches the current account`() {
        val raw = Json.parseToJsonElement(
            """
                {
                  "playlist": {
                    "base_info": { "id": "99", "title": "Mine" },
                    "relation_info": { "owner": { "id": "account-user" } }
                  }
                }
            """.trimIndent(),
        ).jsonObject
        val entry = requireNotNull(QishuiParsing.collection(raw))

        assertTrue(entry.isOwnedByAccount("account-user"))
        assertFalse(entry.isOwnedByAccount("other-user"))
    }
}
