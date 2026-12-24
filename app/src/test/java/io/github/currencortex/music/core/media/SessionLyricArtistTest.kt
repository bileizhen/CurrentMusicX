package io.github.currencortex.music.core.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionLyricArtistTest {
    @Test fun carriesSongNameAndArtist() {
        assertEquals("晴天 - 周杰伦", sessionLyricArtist("晴天", "周杰伦"))
        assertEquals("晴天 - 周杰伦", sessionLyricArtist(" 晴天 ", "周杰伦 "))
    }

    @Test fun missingPartLeavesNoSeparator() {
        assertEquals("晴天", sessionLyricArtist("晴天", null))
        assertEquals("周杰伦", sessionLyricArtist(" ", "周杰伦"))
        assertEquals("Queen", sessionLyricArtist("Queen", "Queen"))
        assertNull(sessionLyricArtist(null, " "))
    }

    @Test fun staysWithinTheAvrcpLimitOnACharacterBoundary() {
        val line = sessionLyricArtist("歌".repeat(100), "手")!!
        assertEquals("歌".repeat(80), line)
        assertTrue(line.toByteArray(Charsets.UTF_8).size <= 240)
    }
}
