package io.github.currencortex.music.core.media

import io.github.currencortex.music.data.settings.AdaptiveAudioSettings
import kotlin.math.*

/** Virtual bass, windowed spectral analysis, smoothed EQ, then shared peak protection. */
internal class AdaptiveAudioDsp(private val sampleRate: Int, private val channels: Int) {
    private val virtualBass = AdaptiveVirtualBass(sampleRate, channels)
    private val dynamicEq = AdaptiveDynamicEq(sampleRate, channels)
    private val filters = Array(10) { band ->
        EqBand(AdaptiveAudioSettings.FREQUENCIES[band].toDouble(), sampleRate, channels)
    }
    private val currentGains = DoubleArray(10)
    private val dry = DoubleArray(channels)
    private val sub1 = DoubleArray(channels)
    private val sub2 = DoubleArray(channels)
    private val mid1 = DoubleArray(channels)
    private val mid2 = DoubleArray(channels)
    private val highLow = DoubleArray(channels)
    private val subAlpha = 1 - exp(-2 * PI * min(110.0, sampleRate * .42) / sampleRate)
    private val punchAlpha = 1 - exp(-2 * PI * min(320.0, sampleRate * .42) / sampleRate)
    private val highAlpha = 1 - exp(-2 * PI * min(2000.0, sampleRate * .42) / sampleRate)
    private val switchSmoothing = 1 - exp(-1.0 / (.008 * sampleRate))
    private val gainSmoothing = 1 - exp(-COEFFICIENT_FRAMES.toDouble() / (.024 * sampleRate))
    private val limiterRelease = 1 - exp(-1.0 / (.100 * sampleRate))
    // One detector per input channel: a loud channel must not mask attacks on another, and
    // opposite-phase channels must never be mixed before the spectral analysis.
    private val onsetDetectors = Array(channels) {
        SpectralFluxOnsetDetector().also { it.ensureSampleRate(sampleRate) }
    }
    private var coefficientFrames = 0
    private var mix = 0.0
    private var limiterGain = 1.0
    private var hapticsActive = false
    var subPower = 0.0; private set
    var punchPower = 0.0; private set
    var highPower = 0.0; private set
    var fullPower = 0.0; private set
    val gains: List<Float> get() = currentGains.map { it.toFloat() }

    /** Audio thread: drain once per haptic analysis window, after processing its last PCM frame. */
    fun consumeOnset(): SpectralFluxOnsetDetector.Detection {
        var fluxBeat = false
        var bassFluxBeat = false
        var firedSpl = SpectralFluxOnsetDetector.SILENCE_FLOOR_DB
        var latestSpl = SpectralFluxOnsetDetector.SILENCE_FLOOR_DB
        var fluxStrength = 0f
        var bassFluxStrength = 0f
        var fired = false
        for (detector in onsetDetectors) {
            val detection = detector.consumeDetection()
            fluxBeat = fluxBeat || detection.fluxBeat
            bassFluxBeat = bassFluxBeat || detection.bassFluxBeat
            if (detection.fluxBeat || detection.bassFluxBeat) {
                fired = true
                firedSpl = maxOf(firedSpl, detection.splDb)
            }
            latestSpl = maxOf(latestSpl, detection.splDb)
            fluxStrength = maxOf(fluxStrength, detection.fluxStrength)
            bassFluxStrength = maxOf(bassFluxStrength, detection.bassFluxStrength)
        }
        return SpectralFluxOnsetDetector.Detection(
            fluxBeat, bassFluxBeat, if (fired) firedSpl else latestSpl, fluxStrength, bassFluxStrength,
        )
    }

    /** One interleaved frame, in-place. Scratch memory and channel history stay on the audio thread. */
    fun process(frame: DoubleArray, settings: AdaptiveAudioSettings) {
        mix += switchSmoothing * ((if (settings.enabled) 1.0 else 0.0) - mix)
        val measureHaptics = settings.enabled && settings.haptics
        if (!measureHaptics && hapticsActive) {
            sub1.fill(0.0); sub2.fill(0.0); mid1.fill(0.0); mid2.fill(0.0); highLow.fill(0.0)
            onsetDetectors.forEach { it.reset() }
        }
        hapticsActive = measureHaptics
        fullPower = 0.0; subPower = 0.0; punchPower = 0.0; highPower = 0.0
        for (channel in 0 until channels) {
            // NaN comparisons are cheap; Double.isFinite() lowers to repeated raw-bit
            // conversions on ART and dominates this per-sample loop at 192 kHz.
            val input = frame[channel].let { if (it == it) it.coerceIn(-1.0, 1.0) else 0.0 }
            dry[channel] = input
            frame[channel] = input
            if (measureHaptics) {
                onsetDetectors[channel].pushSample(input.toFloat(), sampleRate)
                fullPower += input * input / channels
                sub1[channel] += subAlpha * (input - sub1[channel])
                sub2[channel] += subAlpha * (sub1[channel] - sub2[channel])
                val sub = sub2[channel]
                subPower += sub * sub / channels
                mid1[channel] += punchAlpha * (input - mid1[channel])
                mid2[channel] += punchAlpha * (mid1[channel] - mid2[channel])
                val punch = mid2[channel] - sub
                punchPower += punch * punch / channels
                highLow[channel] += highAlpha * (input - highLow[channel])
                val high = input - highLow[channel]
                highPower += high * high / channels
            }
        }

        // Keep floating-point headroom through the whole chain. A software endpoint
        // needs no device-dependent system gain to undo an intermediate attenuation.
        virtualBass.process(frame, settings.enabled && settings.virtualBass, settings.bassStrength)
        dynamicEq.process(frame, settings)
        if (coefficientFrames == 0) updateGains(settings)
        coefficientFrames = (coefficientFrames + 1) % COEFFICIENT_FRAMES
        var peak = 0.0
        for (channel in 0 until channels) {
            var value = frame[channel]
            for (band in filters) value = band.process(value, channel)
            frame[channel] = value
            // Math.abs(Double) lowers to raw-bit conversions on ART. A pair of
            // comparisons keeps the shared peak detector cheap on the audio thread.
            if (value > peak) peak = value
            if (-value > peak) peak = -value
        }

        // Link gain across all channels: limiting must not move the stereo/surround image.
        // Instant peak capture prevents clipping; slower release avoids sample-by-sample pumping.
        val targetGain = if (peak > .95) .95 / peak else 1.0
        limiterGain = if (targetGain < limiterGain) targetGain
            else limiterGain + limiterRelease * (targetGain - limiterGain)
        for (channel in 0 until channels) {
            val wet = frame[channel] * limiterGain
            val mixed = dry[channel] + mix * (wet - dry[channel])
            frame[channel] = if (mixed == mixed) mixed.coerceIn(-1.0, 1.0) else 0.0
        }
    }

    private fun updateGains(settings: AdaptiveAudioSettings) {
        for (band in 0..9) {
            // Manual settings remain the baseline. Runtime correction never writes preferences.
            val correction = if (settings.dynamicEq) dynamicEq.gains[band] else 0.0
            val desired = if (AdaptiveAudioSettings.FREQUENCIES[band] < sampleRate * .45)
                (settings.gains[band] + correction).coerceIn(-9.0, 9.0) else 0.0
            currentGains[band] += gainSmoothing * (desired - currentGains[band])
            val delta = desired - currentGains[band]
            if (delta > -1e-6 && delta < 1e-6) currentGains[band] = desired
            filters[band].gain(currentGains[band])
        }
    }

    val settledBypass get() = mix < .00001

    /** Shared RBJ coefficients, independent transposed direct-form-II delay lines per channel. */
    private class EqBand(frequency: Double, rate: Int, channels: Int) {
        private val valid = frequency < rate * .45
        private val cosine = cos(2 * PI * frequency / rate)
        private val alpha = sin(2 * PI * frequency / rate) / (2 * 1.1)
        private var b0 = 1.0; private var b1 = 0.0; private var b2 = 0.0
        private var a1 = 0.0; private var a2 = 0.0
        private var lastGain = Double.NaN
        private val z1 = DoubleArray(channels)
        private val z2 = DoubleArray(channels)
        fun process(input: Double, channel: Int): Double {
            if (!valid) return input
            val output = b0 * input + z1[channel]
            val next1 = b1 * input - a1 * output + z2[channel]
            val next2 = b2 * input - a2 * output
            // Input is sanitized once per frame. Stable RBJ coefficients keep the state
            // bounded, so only NaN needs a cheap guard here instead of three isFinite()
            // calls per band, channel, and sample.
            if (output != output || next1 != next1 || next2 != next2) {
                z1[channel] = 0.0; z2[channel] = 0.0
                return 0.0
            }
            z1[channel] = if (next1 > -1e-30 && next1 < 1e-30) 0.0 else next1
            z2[channel] = if (next2 > -1e-30 && next2 < 1e-30) 0.0 else next2
            return output
        }
        fun gain(db: Double) {
            if (!valid || db == lastGain) return
            lastGain = db
            val a = 10.0.pow(db / 40)
            val denominator = 1 + alpha / a
            b0 = (1 + alpha * a) / denominator
            b1 = -2 * cosine / denominator
            b2 = (1 - alpha * a) / denominator
            a1 = b1; a2 = (1 - alpha / a) / denominator
        }
    }

    companion object { private const val COEFFICIENT_FRAMES = 32 }
}
