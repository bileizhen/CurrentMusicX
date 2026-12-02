package io.github.currencortex.music.core.media

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Clean-room streaming spectral-flux onset detector tailored for percussive and melodic
 * music haptics. Combines Hann-windowed STFT, per-bin adaptive peak whitening, logarithmic
 * magnitude compression, half-wave L1 spectral flux, zero-phase peak picking, and a RMS
 * silence gate matching standard onset-detection mathematics.
 */
internal class SpectralFluxOnsetDetector {

    data class Detection(
        val fluxBeat: Boolean,
        val bassFluxBeat: Boolean,
        val splDb: Float,
        val fluxStrength: Float,
        val bassFluxStrength: Float,
    )

    private var sampleRate: Int = 0
    private var decimation: Int = 1
    private var effectiveRate: Int = 0
    private var fftSize: Int = 2048
    private var hopSize: Int = 1024
    private var minInterOnsetHops: Int = 2
    private var bassMaxBin: Int = 10

    private var fft: Radix2Fft = Radix2Fft(2048)
    private var hannWindow: FloatArray = buildHannWindow(2048)
    private var ringSamples: FloatArray = FloatArray(2048)
    private var ringWritePos: Int = 0
    private var hopCounter: Int = 0
    private var hopEnergySum: Double = 0.0
    private var decimAccum: Double = 0.0
    private var decimCount: Int = 0

    private var realBuf: FloatArray = FloatArray(2048)
    private var imagBuf: FloatArray = FloatArray(2048)
    private var peakEnvelope: FloatArray = FloatArray(1025) { WHITEN_FLOOR }
    private var prevCompressed: FloatArray = FloatArray(1025)

    private val fullPicker = SlidingPeakPicker(THRESHOLD_FULL)
    private val bassPicker = SlidingPeakPicker(THRESHOLD_BASS)
    private val splHistory = FloatArray(3) { SILENCE_FLOOR_DB }

    private var totalHops: Long = 0L
    private var lastFullBeatHop: Long = -1000L
    private var lastBassBeatHop: Long = -1000L

    private var pendingFluxBeat: Boolean = false
    private var pendingBassFluxBeat: Boolean = false
    private var pendingMaxSplDb: Float = SILENCE_FLOOR_DB
    private var pendingFluxStrength: Float = 0f
    private var pendingBassFluxStrength: Float = 0f
    private var hasPendingHop: Boolean = false
    private var latestSplDb: Float = SILENCE_FLOOR_DB

    /** Resets all streaming analysis buffers, adaptive whitening envelopes, and onset timers. */
    fun reset() {
        ringSamples.fill(0f)
        ringWritePos = 0
        hopCounter = 0
        hopEnergySum = 0.0
        decimAccum = 0.0
        decimCount = 0
        peakEnvelope.fill(WHITEN_FLOOR)
        prevCompressed.fill(0f)
        fullPicker.reset()
        bassPicker.reset()
        splHistory.fill(SILENCE_FLOOR_DB)
        totalHops = 0L
        lastFullBeatHop = -1000L
        lastBassBeatHop = -1000L
        pendingFluxBeat = false
        pendingBassFluxBeat = false
        pendingMaxSplDb = SILENCE_FLOOR_DB
        pendingFluxStrength = 0f
        pendingBassFluxStrength = 0f
        hasPendingHop = false
        latestSplDb = SILENCE_FLOOR_DB
    }

    /** Configures FFT resolution and integer decimation when input [rate] changes. */
    fun ensureSampleRate(rate: Int) {
        if (rate <= 0 || rate == sampleRate) return
        sampleRate = rate
        // Keep analysis bandwidth <= 48 kHz (decimate 88.2/96/192 kHz Hi-Res streams cleanly).
        decimation = ((rate + 47_999) / 48_000).coerceAtLeast(1)
        effectiveRate = (rate / decimation).coerceAtLeast(8_000)

        val targetHop = if (effectiveRate <= 26_000) 512 else 1024
        val targetFft = targetHop * 2
        if (targetFft != fftSize) {
            fftSize = targetFft
            hopSize = targetHop
            fft = Radix2Fft(fftSize)
            hannWindow = buildHannWindow(fftSize)
            ringSamples = FloatArray(fftSize)
            realBuf = FloatArray(fftSize)
            imagBuf = FloatArray(fftSize)
            val bins = fftSize / 2 + 1
            peakEnvelope = FloatArray(bins) { WHITEN_FLOOR }
            prevCompressed = FloatArray(bins)
        } else {
            hopSize = targetHop
        }

        val hopSeconds = hopSize.toDouble() / effectiveRate
        minInterOnsetHops = max(1, ceil(MIN_INTER_ONSET_SEC / hopSeconds).toInt())
        val binHz = effectiveRate.toFloat() / fftSize
        bassMaxBin = (250f / binHz).toInt().coerceIn(2, fftSize / 2)
        reset()
    }

    /** Pushes one pre-EQ mono PCM sample (range roughly [-1, 1]) into the detector. */
    fun pushSample(sample: Float, rate: Int) {
        if (rate != sampleRate) ensureSampleRate(rate)
        if (decimation > 1) {
            decimAccum += sample
            decimCount++
            if (decimCount < decimation) return
            val downsampled = (decimAccum / decimCount).toFloat()
            decimAccum = 0.0
            decimCount = 0
            pushEffectiveSample(downsampled)
        } else {
            pushEffectiveSample(sample)
        }
    }

    /**
     * Drains accumulated onset detections since the previous poll (aligned to ~10 ms frames).
     * Keeps the strongest beat / SPL observed if an FFT hop completed inside this interval.
     */
    fun consumeDetection(): Detection {
        val result = if (hasPendingHop) {
            Detection(
                fluxBeat = pendingFluxBeat,
                bassFluxBeat = pendingBassFluxBeat,
                splDb = pendingMaxSplDb,
                fluxStrength = pendingFluxStrength,
                bassFluxStrength = pendingBassFluxStrength,
            )
        } else {
            Detection(
                fluxBeat = false,
                bassFluxBeat = false,
                splDb = latestSplDb,
                fluxStrength = 0f,
                bassFluxStrength = 0f,
            )
        }
        pendingFluxBeat = false
        pendingBassFluxBeat = false
        pendingMaxSplDb = SILENCE_FLOOR_DB
        pendingFluxStrength = 0f
        pendingBassFluxStrength = 0f
        hasPendingHop = false
        return result
    }

    private fun pushEffectiveSample(sample: Float) {
        ringSamples[ringWritePos] = sample
        ringWritePos = (ringWritePos + 1) and (fftSize - 1)
        hopEnergySum += sample.toDouble() * sample.toDouble()
        hopCounter++
        if (hopCounter >= hopSize) {
            analyzeHop()
            hopCounter = 0
            hopEnergySum = 0.0
        }
    }

    private fun analyzeHop() {
        val meanSquare = hopEnergySum / hopSize
        val splDb = if (meanSquare > 1e-12) {
            (10.0 * log10(meanSquare)).toFloat().coerceIn(SILENCE_FLOOR_DB, 0f)
        } else {
            SILENCE_FLOOR_DB
        }
        latestSplDb = splDb
        splHistory[0] = splHistory[1]
        splHistory[1] = splHistory[2]
        splHistory[2] = splDb
        // Peak-picking confirms an onset ~2 hops after its attack; use peak SPL across the onset window.
        val onsetSplDb = maxOf(splHistory[0], splHistory[1], splHistory[2])

        // Load latest fftSize samples starting from oldest sample at ringWritePos.
        val mask = fftSize - 1
        var srcIdx = ringWritePos
        for (i in 0 until fftSize) {
            realBuf[i] = ringSamples[srcIdx] * hannWindow[i]
            imagBuf[i] = 0f
            srcIdx = (srcIdx + 1) and mask
        }

        fft.forward(realBuf, imagBuf)

        val hopSec = hopSize.toFloat() / effectiveRate
        val whitenDecay = 0.001f.pow(hopSec / WHITEN_RELAX_SEC)
        val numBins = fftSize / 2 + 1

        var fullFlux = 0f
        var bassFlux = 0f
        for (k in 0 until numBins) {
            val re = realBuf[k]
            val im = imagBuf[k]
            val mag = sqrt(re * re + im * im)

            val decayed = max(WHITEN_FLOOR, whitenDecay * peakEnvelope[k])
            val env = max(mag, decayed)
            peakEnvelope[k] = env

            val whitened = mag / env
            val compressed = ln(1f + LOG_COMPRESSION_LAMBDA * whitened)
            val diff = compressed - prevCompressed[k]
            prevCompressed[k] = compressed

            if (diff > 0f) {
                fullFlux += diff
                if (k <= bassMaxBin) {
                    bassFlux += diff
                }
            }
        }

        val fullPick = fullPicker.pushAndDetect(fullFlux)
        val bassPick = bassPicker.pushAndDetect(bassFlux)

        val loudEnough = onsetSplDb >= SILENCE_THRESHOLD_DB
        val isFullBeat = loudEnough &&
            fullPick.isBeat &&
            (totalHops - lastFullBeatHop) >= minInterOnsetHops
        val isBassBeat = loudEnough &&
            bassPick.isBeat &&
            (totalHops - lastBassBeatHop) >= minBassInterOnsetHops()

        if (isFullBeat) lastFullBeatHop = totalHops
        if (isBassBeat) lastBassBeatHop = totalHops

        hasPendingHop = true
        pendingFluxBeat = pendingFluxBeat || isFullBeat
        pendingBassFluxBeat = pendingBassFluxBeat || isBassBeat
        pendingMaxSplDb = max(pendingMaxSplDb, if (isFullBeat || isBassBeat) onsetSplDb else splDb)
        pendingFluxStrength = max(pendingFluxStrength, fullPick.normalizedStrength)
        pendingBassFluxStrength = max(pendingBassFluxStrength, bassPick.normalizedStrength)

        totalHops++
    }

    private fun minBassInterOnsetHops(): Int = max(minInterOnsetHops + 1, minInterOnsetHops * 2)

    /** 7-frame zero-phase lowpass + adaptive thresholded-excess peak picker. */
    private class SlidingPeakPicker(
        private val threshold: Float,
    ) {
        data class Result(val isBeat: Boolean, val normalizedStrength: Float)

        // Oldest sample at index 0, newest at WIN_LEN - 1.
        private val history = FloatArray(WIN_LEN)
        private val forward = FloatArray(WIN_LEN)
        private val proc = FloatArray(WIN_LEN)
        private val sorted = FloatArray(WIN_LEN)
        private val onsetPeek = FloatArray(3)
        private var filledCount = 0

        fun reset() {
            history.fill(0f)
            forward.fill(0f)
            proc.fill(0f)
            sorted.fill(0f)
            onsetPeek.fill(0f)
            filledCount = 0
        }

        fun pushAndDetect(odf: Float): Result {
            for (i in 0 until WIN_LEN - 1) {
                history[i] = history[i + 1]
            }
            history[WIN_LEN - 1] = odf
            if (filledCount < WIN_LEN) filledCount++

            // Zero-phase forward/backward lowpass matching the reference onset smoother.
            biquadPass(history, forward, reverseInput = false, reverseOutput = false)
            biquadPass(forward, proc, reverseInput = true, reverseOutput = true)

            var sum = 0f
            for (i in 0 until WIN_LEN) {
                val v = proc[i]
                sorted[i] = v
                sum += v
            }
            // Insertion sort over 7 items (zero allocations).
            for (i in 1 until WIN_LEN) {
                val key = sorted[i]
                var j = i - 1
                while (j >= 0 && sorted[j] > key) {
                    sorted[j + 1] = sorted[j]
                    j--
                }
                sorted[j + 1] = key
            }

            val median = sorted[WIN_LEN / 2]
            val mean = sum / WIN_LEN
            val adaptiveGate = median + threshold * mean
            val thresholded = proc[WIN_POST] - adaptiveGate

            onsetPeek[0] = onsetPeek[1]
            onsetPeek[1] = onsetPeek[2]
            onsetPeek[2] = thresholded

            val isStrictPeak = filledCount >= 4 &&
                onsetPeek[1] > onsetPeek[0] &&
                onsetPeek[1] > onsetPeek[2] &&
                onsetPeek[1] > MIN_PEEK_EXCESS

            val norm = if (adaptiveGate > 1e-4f) {
                (onsetPeek[1] / adaptiveGate).coerceIn(0f, 1.5f)
            } else {
                0f
            }
            return Result(isBeat = isStrictPeak, normalizedStrength = norm)
        }

        private fun biquadPass(
            src: FloatArray,
            dst: FloatArray,
            reverseInput: Boolean,
            reverseOutput: Boolean,
        ) {
            var x1 = 0f
            var x2 = 0f
            var y1 = 0f
            var y2 = 0f
            for (k in 0 until WIN_LEN) {
                val inIdx = if (reverseInput) WIN_LEN - 1 - k else k
                val x0 = src[inIdx]
                val y0 = LP_B0 * x0 + LP_B1 * x1 + LP_B2 * x2 - LP_A1 * y1 - LP_A2 * y2
                x2 = x1
                x1 = x0
                y2 = y1
                y1 = y0
                val outIdx = if (reverseOutput) WIN_LEN - 1 - k else k
                dst[outIdx] = y0
            }
        }

        private companion object {
            const val WIN_POST = 5
            const val WIN_PRE = 1
            const val WIN_LEN = WIN_PRE + WIN_POST + 1 // 7
            const val MIN_PEEK_EXCESS = 0.01f

            // Lowpass coefficients matching the disassembled onset smoother.
            const val LP_B0 = 0.15998789f
            const val LP_B1 = 0.31997577f
            const val LP_B2 = 0.15998789f
            const val LP_A1 = 0.23484048f
            const val LP_A2 = 0.0f
        }
    }

    /** Allocation-free iterative radix-2 Cooley-Tukey FFT with precomputed twiddle tables. */
    private class Radix2Fft(private val n: Int) {
        private val bitRev = IntArray(n)
        private val cosTable = FloatArray(n / 2)
        private val sinTable = FloatArray(n / 2)

        init {
            val bits = Integer.numberOfTrailingZeros(n)
            for (i in 0 until n) {
                bitRev[i] = Integer.reverse(i) ushr (32 - bits)
            }
            for (i in 0 until n / 2) {
                val angle = -2.0 * PI * i / n
                cosTable[i] = cos(angle).toFloat()
                sinTable[i] = sin(angle).toFloat()
            }
        }

        fun forward(real: FloatArray, imag: FloatArray) {
            for (i in 0 until n) {
                val j = bitRev[i]
                if (i < j) {
                    val tr = real[i]; real[i] = real[j]; real[j] = tr
                    val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
                }
            }
            var halfSize = 1
            while (halfSize < n) {
                val step = halfSize * 2
                val tableStep = n / step
                var groupStart = 0
                while (groupStart < n) {
                    var twiddleIdx = 0
                    for (k in 0 until halfSize) {
                        val even = groupStart + k
                        val odd = even + halfSize
                        val wr = cosTable[twiddleIdx]
                        val wi = sinTable[twiddleIdx]
                        val tr = wr * real[odd] - wi * imag[odd]
                        val ti = wr * imag[odd] + wi * real[odd]
                        real[odd] = real[even] - tr
                        imag[odd] = imag[even] - ti
                        real[even] = real[even] + tr
                        imag[even] = imag[even] + ti
                        twiddleIdx += tableStep
                    }
                    groupStart += step
                }
                halfSize = step
            }
        }
    }

    companion object {
        const val SILENCE_THRESHOLD_DB = -40.0f
        const val SILENCE_FLOOR_DB = -120.0f
        private const val WHITEN_RELAX_SEC = 100.0f
        private const val WHITEN_FLOOR = 1.0f
        private const val LOG_COMPRESSION_LAMBDA = 10.0f
        private const val THRESHOLD_FULL = 0.18f
        private const val THRESHOLD_BASS = 0.24f
        private const val MIN_INTER_ONSET_SEC = 0.050

        /**
         * NetEase-style logarithmic SPL-to-duration law:
         * maps [-40 .. 0] dBFS into punchy [0 .. 142.8] ms pulse durations.
         */
        fun splDbToBaseDurationMs(splDb: Float): Double {
            if (splDb < SILENCE_THRESHOLD_DB) return 0.0
            val clampedDb = min(splDb + 6.0f, 0.0f).toDouble()
            val amplitude = 10.0.pow(clampedDb / 20.0)
            return (amplitude / 0.07) * 10.0
        }

        private fun buildHannWindow(size: Int): FloatArray = FloatArray(size) { n ->
            (0.5 * (1.0 - cos(2.0 * PI * n / size))).toFloat()
        }
    }
}
