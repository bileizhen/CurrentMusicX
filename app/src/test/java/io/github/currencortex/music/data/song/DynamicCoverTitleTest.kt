package io.github.currencortex.music.data.song

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicCoverTitleTest {
    private fun clean(value: String) = DynamicCoverRepository.cleanQueryTitle(value)

    @Test fun ordinaryWordsInBracketsStayInTheTitle() {
        listOf("(Keep Feeling) Fascination", "Interlude (Sleep)", "Home (Alive)", "Intro (Delivery)",
            "Theme (Expedition)", "Etude (Conversion)", "Night（Deep Blue）").forEach { assertEquals(it, clean(it)) }
    }

    @Test fun fullyBracketedTitleIsNotErased() {
        assertEquals("(Sleepless)", clean("(Sleepless)"))
    }

    @Test fun differentBracketedTitlesDoNotMatch() {
        assertFalse(DynamicCoverRepository.sameNormalized("Interlude (Sleep)", "Interlude (Deep)"))
        assertFalse(DynamicCoverRepository.titleMatches("Interlude (Sleep)", "Interlude (Deep)"))
    }

    @Test fun neteaseCandidateWithAnotherBracketedTitleIsRejected() {
        val root = buildJsonObject {
            put("songs", buildJsonArray {
                listOf(1L to "Interlude (Deep)", 2L to "Interlude (Sleep)").forEach { (id, name) ->
                    add(buildJsonObject { put("id", id); put("name", name); put("artists", "Someone") })
                }
            })
        }
        assertEquals(listOf(2L),
            DynamicCoverRepository.matchNeteaseCandidateIds(Song(9, "Interlude (Sleep)", "Someone"), root))
    }

    @Test fun releaseLabelsAreStillRemoved() {
        listOf("(Live)", "(Live at Wembley)", "[LIVE]", "（Live版）", "(现场Live)", "(EP)", "(The Singles)",
            "(Single Version)", "(Clean)", "(Explicit)", "(Deluxe Edition)", "(2011 Remastered)", "(Expanded)",
            "(Bonus Track)", "(Official Audio)", "（豪华版）", "(精选)").forEach { assertEquals(it, "Song", clean("Song $it")) }
        assertTrue(DynamicCoverRepository.titleMatches("Song (Live)", "Song"))
    }
}
