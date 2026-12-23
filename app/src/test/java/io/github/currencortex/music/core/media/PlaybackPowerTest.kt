package io.github.currencortex.music.core.media

import org.junit.Assert.*
import org.junit.Test

class PlaybackPowerTest {
    @Test fun meteringSleepsOnlyAfterTheLastConsumerLeaves() {
        val meter = DockAudioLevel()
        assertFalse(meter.requested.value)
        val dock = meter.acquire()
        val player = meter.acquire()
        meter.publish(.8f, .4f, 12L)
        dock.close()
        dock.close()
        assertTrue(meter.requested.value)
        assertEquals(12L, meter.sample.timestampNanos)
        player.close()
        assertFalse(meter.requested.value)
        assertEquals(0L, meter.sample.timestampNanos)
    }

    @Test fun directSubscriptionSurvivesPreviewAndCanRestart() {
        val meter = DockAudioLevel()
        meter.enabled = true
        meter.acquire().close()
        assertTrue(meter.requested.value)
        meter.enabled = false
        assertFalse(meter.requested.value)
        meter.acquire().use { assertTrue(meter.requested.value) }
        assertFalse(meter.requested.value)
    }
}
