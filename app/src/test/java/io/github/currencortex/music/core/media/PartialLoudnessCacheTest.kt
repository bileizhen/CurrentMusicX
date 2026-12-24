package io.github.currencortex.music.core.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.PI
import kotlin.math.sin

/** Loudness measured over a few seconds of a song must not become that song's fixed gain. */
class PartialLoudnessCacheTest {
    @get:Rule val folder = TemporaryFolder()
    private val target = -14f
    private fun settings(adaptive: Boolean) = VolumeNormalizationSettings(enabled = true, targetLufs = target, adaptive = adaptive)
    private fun startGain(spec: TrackLoudnessSpec, adaptive: Boolean) =
        LoudnessNormalizationDsp(8_000, 1).apply { onNewTrack(settings(adaptive), spec) }.currentGainDb

    @Test fun quietIntroMeasurementDoesNotBoostTheNextPlay() {
        val spec = TrackLoudnessSpec("song", cachedLufs = -30f, cachedGatedBlocks = 60)
        assertNull(spec.preferredReference(false))
        assertEquals(0.0, startGain(spec, adaptive = true), 0.0)
        assertEquals(0.0, startGain(spec, adaptive = false), 0.0)
    }

    @Test fun loudPartialMeasurementStillAttenuates() {
        val spec = TrackLoudnessSpec("song", cachedLufs = -8f, cachedGatedBlocks = 60)
        assertEquals(-6.0, startGain(spec, adaptive = true), 0.001)
        assertEquals(-6.0, startGain(spec, adaptive = false), 0.001)
    }

    @Test fun liveMeasurementReplacesAPartialOne() {
        val dsp = LoudnessNormalizationDsp(8_000, 1)
        val on = settings(adaptive = true)
        dsp.onNewTrack(on, TrackLoudnessSpec("song", cachedLufs = -8f, cachedGatedBlocks = 60))
        val frame = DoubleArray(1)
        repeat(8_000 * 20) { i ->
            frame[0] = 0.05 * sin(2 * PI * 997 * i / 8_000)
            dsp.processFrame(frame, on)
        }
        val measured = dsp.meter.integratedLufs!!
        assertTrue("measured $measured", measured < -20)
        assertEquals((target - measured).coerceAtMost(LoudnessNormalizationDsp.MAX_GAIN_DB), dsp.currentGainDb, 0.1)
    }

    @Test fun wholeSongMetadataBeatsAPartialMeasurement() {
        val metadata = TrackLoudnessMetadata(trackLufs = -9f, authoritative = false, sourceLabel = "音源")
        val reference = TrackLoudnessSpec("song", metadata, cachedLufs = -30f, cachedGatedBlocks = 60).preferredReference(false)!!
        assertEquals(-9f, reference.lufs)
        assertFalse(reference.authoritative)
    }

    @Test fun longMeasurementStaysAuthoritative() {
        val spec = TrackLoudnessSpec("song", cachedLufs = -20f, cachedGatedBlocks = TRUSTED_LOUDNESS_BLOCKS)
        assertTrue(spec.preferredReference(false)!!.authoritative)
        assertEquals(6.0, startGain(spec, adaptive = true), 0.001)
    }

    @Test fun storeKeepsReplacingWithLongerMeasurements() {
        TrackLoudnessStore(folder.newFile()).use { store ->
            store.record("song", -30f, 0.5f, 200)
            store.record("song", -20f, 0.5f, 310) // Not doubled, but now long enough to trust.
            assertEquals(-20f, store.lookup("song")!!.lufs)
            store.record("song", -12f, 0.9f, 1_300)
            assertEquals(-12f, store.lookup("song")!!.lufs)
            store.record("song", -30f, 0.5f, 60)
            assertEquals(1_300, store.lookup("song")!!.gatedBlocks)
        }
    }
}
