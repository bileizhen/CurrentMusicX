// SPDX-License-Identifier: AGPL-3.0-only
package io.github.currencortex.music.feature.lyrics.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsBrowseTimestampTest {
    @Test fun zeroAndNegativeCuesClampToStart() {
        assertEquals("00:00", lyricsBrowseTimestamp(0L))
        assertEquals("00:00", lyricsBrowseTimestamp(-1L))
        assertEquals("00:00", lyricsBrowseTimestamp(-90_000L))
    }

    @Test fun formatsMinutesAndSeconds() {
        assertEquals("00:09", lyricsBrowseTimestamp(9_000L))
        assertEquals("01:05", lyricsBrowseTimestamp(65_000L))
        assertEquals("12:34", lyricsBrowseTimestamp(754_000L))
    }

    @Test fun truncatesSubSecondRemainder() {
        assertEquals("01:05", lyricsBrowseTimestamp(65_999L))
        assertEquals("00:59", lyricsBrowseTimestamp(59_999L))
    }

    @Test fun minutesKeepGrowingPastOneHour() {
        assertEquals("61:00", lyricsBrowseTimestamp(3_660_000L))
    }
}
