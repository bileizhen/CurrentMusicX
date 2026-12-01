package io.github.currencortex.music.core.media

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Online multi-band onset, tempo (BPM), and beat-phase tracker running on 10 ms PCM windows.
 * Uses preallocated ring buffers and keeps no audio samples.
 */
internal class MusicBeatAnalyzer {
    data class Output(
        val bass: Float = 0f,
        val full: Float = 0f,
        val subTransient: Float = 0f,
        val highTransient: Float = 0f,
        val beatPulse: Float = 0f,
        val halfPulse: Float = 0f,
        val bpm: Float? = null,
        val bpmConfidence: Float = 0f,
    )

    private val onsetRing = FloatArray(RING_SIZE)
    private val bassRing = FloatArray(RING_SIZE)
    private val workOnset = FloatArray(ANALYSIS_WINDOW)
    private val rawCorr = FloatArray(MAX_LAG * 2 + 2)
    private val phaseScores = FloatArray(MAX_LAG + 1)

    private var ringCursor = 0
    private var historyCount = 0
    private var framesSinceUpdate = 0
    private var elapsed = 0.0
    private var silentFrames = 0

    private var slowFullRms = 0.08f
    private var prevSub = 0f
    private var prevSub2 = 0f
    private var prevPunch = 0f
    private var prevPunch2 = 0f
    private var prevHigh = 0f
    private var prevHigh2 = 0f

    private var avgBassOnset = 0f
    private var avgHighOnset = 0f
    private var lastKickAt = -10.0
    private var lastSnareAt = -10.0
    private var lastBeatEmittedAt = -10.0

    private var lockedBpm: Float? = null
    private var candidateHold = 0
    private var pendingBpm = 0f
    private var bpmConfidence = 0f
    private var phase = 0f

    fun reset() {
        onsetRing.fill(0f)
        bassRing.fill(0f)
        ringCursor = 0
        historyCount = 0
        framesSinceUpdate = 0
        elapsed = 0.0
        silentFrames = 0
        slowFullRms = 0.08f
        prevSub = 0f; prevSub2 = 0f
        prevPunch = 0f; prevPunch2 = 0f
        prevHigh = 0f; prevHigh2 = 0f
        avgBassOnset = 0f; avgHighOnset = 0f
        lastKickAt = -10.0; lastSnareAt = -10.0; lastBeatEmittedAt = -10.0
        lockedBpm = null
        candidateHold = 0
        pendingBpm = 0f
        bpmConfidence = 0f
        phase = 0f
    }

    fun processFrame(subRms: Float, punchRms: Float, highRms: Float, fullRms: Float, dt: Float): Output {
        if (!subRms.isFinite() || !punchRms.isFinite() || !highRms.isFinite() ||
            !fullRms.isFinite() || !dt.isFinite() || dt <= 0f || dt > 0.2f
        ) {
            reset()
            return Output()
        }
        elapsed += dt
        val quiet = fullRms < SILENCE_FULL_RMS && subRms < SILENCE_SUB_RMS
        if (quiet) {
            silentFrames++
            val slowDecay = 1f - exp(-dt / 3.0f)
            slowFullRms += slowDecay * (0.05f - slowFullRms)
            if (silentFrames > SILENCE_DECAY_FRAMES) {
                bpmConfidence *= exp(-dt / 0.35f)
                if (bpmConfidence < 0.05f) {
                    bpmConfidence = 0f
                    lockedBpm = null
                    phase = 0f
                }
            }
        } else {
            silentFrames = 0
            val agcAlpha = 1f - exp(-dt / if (fullRms > slowFullRms) 0.35f else 2.0f)
            slowFullRms += agcAlpha * (fullRms - slowFullRms)
        }

        val agcGain = (0.22f / maxOf(slowFullRms, 0.03f)).coerceIn(0.6f, 4.0f)
        val eSub = if (quiet) 0f else compress(subRms, agcGain, 28f)
        val ePunch = if (quiet) 0f else compress(punchRms, agcGain, 28f)
        val eHigh = if (quiet) 0f else compress(highRms, agcGain, 20f)
        val eFull = if (quiet) 0f else compress(fullRms, agcGain, 20f)

        val fSub = 0.65f * (eSub - prevSub).coerceAtLeast(0f) +
            0.35f * (eSub - minOf(prevSub, prevSub2)).coerceAtLeast(0f)
        val fPunch = 0.65f * (ePunch - prevPunch).coerceAtLeast(0f) +
            0.35f * (ePunch - minOf(prevPunch, prevPunch2)).coerceAtLeast(0f)
        val fHigh = 0.65f * (eHigh - prevHigh).coerceAtLeast(0f) +
            0.35f * (eHigh - minOf(prevHigh, prevHigh2)).coerceAtLeast(0f)

        prevSub2 = prevSub; prevSub = eSub
        prevPunch2 = prevPunch; prevPunch = ePunch
        prevHigh2 = prevHigh; prevHigh = eHigh

        val bassOnset = 0.62f * fSub + 0.38f * fPunch
        val highOnset = 0.60f * fHigh + 0.40f * fPunch
        val totalOnset = 0.50f * fSub + 0.30f * fPunch + 0.20f * fHigh

        val avgAlpha = 1f - exp(-dt / 0.45f)
        avgBassOnset += avgAlpha * (bassOnset - avgBassOnset)
        avgHighOnset += avgAlpha * (highOnset - avgHighOnset)

        onsetRing[ringCursor] = totalOnset
        bassRing[ringCursor] = bassOnset
        ringCursor = (ringCursor + 1) % RING_SIZE
        if (historyCount < RING_SIZE) historyCount++
        framesSinceUpdate++

        val kickThreshold = maxOf(0.026f, avgBassOnset * 1.75f)
        val isKickAttack = !quiet && bassOnset > kickThreshold &&
            (eSub + ePunch) > 0.10f && (elapsed - lastKickAt) >= 0.11
        val subTransient = if (isKickAttack) {
            lastKickAt = elapsed
            val excess = (bassOnset - maxOf(0.018f, avgBassOnset * 1.35f)).coerceAtLeast(0f)
            (excess * 4.5f + eSub * 0.35f).coerceIn(0.18f, 1f)
        } else 0f

        val snareThreshold = maxOf(0.030f, avgHighOnset * 1.95f)
        val isSnareAttack = !quiet && !isKickAttack && highOnset > snareThreshold &&
            (eHigh + ePunch) > 0.12f && (elapsed - lastSnareAt) >= 0.10
        val highTransient = if (isSnareAttack) {
            lastSnareAt = elapsed
            val excess = (highOnset - maxOf(0.020f, avgHighOnset * 1.40f)).coerceAtLeast(0f)
            (excess * 4.2f + eHigh * 0.30f).coerceIn(0.15f, 1f)
        } else 0f

        val phaseBefore = phase
        val currentBpm = lockedBpm
        val periodSec = if (currentBpm != null && currentBpm > 0f) 60f / currentBpm else 0f
        var gridWrapped = false
        var halfGridCrossed = false
        if (periodSec > 0f) {
            phase += dt / periodSec
            if (phase >= 1f) {
                phase -= 1f
                if (phase >= 1f) phase %= 1f
                gridWrapped = true
            }
            if (phaseBefore < 0.5f && phase >= 0.5f) {
                halfGridCrossed = true
            }
        }

        val activeBpm = lockedBpm
        val activePeriodSec = if (activeBpm != null && activeBpm > 0f) 60f / activeBpm else 0.5f
        val hasBeatLock = activeBpm != null && bpmConfidence >= LOCK_CONFIDENCE && !quiet

        var beatPulse = 0f
        if (subTransient > 0f) {
            if (hasBeatLock) {
                val nearBeat = phase >= 0.82f || phase <= 0.18f
                if (nearBeat) {
                    // Align phase to the real acoustic kick and prevent an immediate duplicate grid hit.
                    phase = 0f
                    lastBeatEmittedAt = elapsed
                    beatPulse = (maxOf(0.55f, subTransient) * (0.75f + 0.25f * bpmConfidence)).coerceIn(0f, 1f)
                } else {
                    // Preserve genuine syncopated kicks / fills without breaking the beat grid.
                    beatPulse = (subTransient * 0.85f).coerceIn(0f, 1f)
                }
            } else {
                beatPulse = subTransient
            }
        } else if (gridWrapped && hasBeatLock && (elapsed - lastBeatEmittedAt) >= 0.55 * activePeriodSec) {
            if (eSub + eFull > 0.12f) {
                beatPulse = ((0.35f + 0.45f * eSub + 0.20f * eFull) * bpmConfidence).coerceIn(0f, 0.90f)
                lastBeatEmittedAt = elapsed
            }
        }

        var halfPulse = 0f
        if (highTransient > 0f) {
            halfPulse = highTransient
        } else if (halfGridCrossed && hasBeatLock && eFull > 0.18f && (ePunch + eHigh) > 0.15f) {
            halfPulse = (0.28f * bpmConfidence * (ePunch + eHigh)).coerceIn(0f, 0.45f)
        }

        if (framesSinceUpdate >= UPDATE_INTERVAL_FRAMES) {
            framesSinceUpdate = 0
            if (historyCount >= MIN_HISTORY_FRAMES && silentFrames < 40) {
                updateTempoAndPhase()
            }
        }

        val bassOut = (0.68f * eSub + 0.32f * ePunch).coerceIn(0f, 1f)
        return Output(
            bass = bassOut,
            full = eFull,
            subTransient = subTransient,
            highTransient = highTransient,
            beatPulse = beatPulse,
            halfPulse = halfPulse,
            bpm = lockedBpm?.takeIf { bpmConfidence >= DISPLAY_CONFIDENCE },
            bpmConfidence = bpmConfidence,
        )
    }

    private fun updateTempoAndPhase() {
        val window = minOf(historyCount, ANALYSIS_WINDOW)
        var mean = 0f
        for (i in 0 until window) {
            val age = window - 1 - i
            val curr = ringAt(onsetRing, age)
            val prev = if (i > 0) ringAt(onsetRing, age + 1) else curr
            val next = if (i + 1 < window) ringAt(onsetRing, age - 1) else curr
            // Slight ±10 ms tolerance prevents integer-lag comb drop-offs on fractional BPMs (e.g. 128/160).
            val smoothed = 0.25f * prev + 0.50f * curr + 0.25f * next
            workOnset[i] = smoothed
            mean += smoothed
        }
        mean /= window
        var energySq = 0f
        for (i in 0 until window) {
            val centered = (workOnset[i] - mean * 0.45f).coerceAtLeast(0f)
            workOnset[i] = centered
            energySq += centered * centered
        }
        if (energySq < 1e-4f) {
            bpmConfidence *= 0.82f
            if (bpmConfidence < 0.05f) { bpmConfidence = 0f; lockedBpm = null }
            return
        }

        val maxCorrLag = minOf(MAX_LAG * 2, window - 24)
        for (lag in MIN_LAG..maxCorrLag) {
            var num = 0f
            var denA = 0f
            var denB = 0f
            val limit = window - lag
            for (i in 0 until limit) {
                val a = workOnset[i]
                val b = workOnset[i + lag]
                num += a * b
                denA += a * a
                denB += b * b
            }
            rawCorr[lag] = if (denA > 1e-6f && denB > 1e-6f) num / sqrt(denA * denB) else 0f
        }

        val currentLag = lockedBpm?.let { 6000f / it }
        var bestLag = MIN_LAG
        var bestScore = -1f
        var sumCorr = 0f
        var countCorr = 0
        val prevScoreArray = phaseScores // reuse temporary buffer for parabolic interpolation
        for (lag in MIN_LAG..MAX_LAG) {
            val c1 = rawCorr[lag]
            val c2 = if (lag * 2 <= maxCorrLag) rawCorr[lag * 2] else 0f
            val comb = c1 + 0.35f * c2
            val bpm = 6000f / lag
            val logRatio = ln(bpm / 118f) / 0.55f
            val prior = exp(-0.5f * logRatio * logRatio)
            var score = comb * prior
            if (currentLag != null && bpmConfidence >= LOCK_CONFIDENCE &&
                abs(lag - currentLag) <= maxOf(2f, currentLag * 0.05f)
            ) {
                score *= 1.22f
            }
            prevScoreArray[lag] = score
            sumCorr += c1
            countCorr++
            if (score > bestScore) {
                bestScore = score
                bestLag = lag
            }
        }

        val meanCorr = if (countCorr > 0) sumCorr / countCorr else 0f
        val peakCorr = rawCorr[bestLag]
        val prominence = ((peakCorr - meanCorr) / (peakCorr + 0.05f)).coerceIn(0f, 1f)
        val instantConfidence = (peakCorr * 0.55f + prominence * 0.45f).coerceIn(0f, 1f)
        bpmConfidence += 0.28f * (instantConfidence - bpmConfidence)

        var refinedLag = bestLag.toFloat()
        if (bestLag in (MIN_LAG + 1) until MAX_LAG) {
            val sPrev = prevScoreArray[bestLag - 1]
            val sCurr = prevScoreArray[bestLag]
            val sNext = prevScoreArray[bestLag + 1]
            val denom = sPrev - 2f * sCurr + sNext
            if (denom < -1e-5f) {
                refinedLag += (0.5f * (sPrev - sNext) / denom).coerceIn(-0.5f, 0.5f)
            }
        }
        val candidateBpm = (6000f / refinedLag).coerceIn(55f, 190f)

        val previousLocked = lockedBpm
        if (previousLocked == null) {
            if (bpmConfidence >= DISPLAY_CONFIDENCE) {
                lockedBpm = candidateBpm
                candidateHold = 0
            }
        } else if (abs(candidateBpm - previousLocked) <= previousLocked * 0.09f) {
            lockedBpm = previousLocked + 0.25f * (candidateBpm - previousLocked)
            candidateHold = 0
        } else {
            if (abs(candidateBpm - pendingBpm) <= pendingBpm * 0.06f) candidateHold++
            else {
                pendingBpm = candidateBpm
                candidateHold = 1
            }
            if (candidateHold >= 3) {
                lockedBpm = candidateBpm
                candidateHold = 0
            }
        }

        val periodFrames = refinedLag.toInt().coerceIn(MIN_LAG, MAX_LAG)
        val beatsAvailable = minOf(4, historyCount / periodFrames)
        if (beatsAvailable >= 2) {
            var bestPhi = 0
            var bestPhaseScore = -1f
            for (phi in 0 until periodFrames) {
                var sum = 0f
                for (m in 0 until beatsAvailable) {
                    val age = phi + m * periodFrames
                    val w = 1.0f - 0.15f * m
                    val onset = 0.65f * ringAt(bassRing, age) + 0.35f * ringAt(onsetRing, age)
                    sum += w * onset
                }
                if (sum > bestPhaseScore) {
                    bestPhaseScore = sum
                    bestPhi = phi
                }
            }
            val observedPhase = (bestPhi.toFloat() / refinedLag) % 1f
            if (previousLocked == null && lockedBpm != null) {
                phase = observedPhase
            } else {
                var err = observedPhase - phase
                if (err > 0.5f) err -= 1f
                if (err < -0.5f) err += 1f
                phase = (phase + 0.22f * err + 1f) % 1f
            }
        }
    }

    private fun ringAt(ring: FloatArray, ageFromLatest: Int): Float {
        val idx = ((ringCursor - 1 - ageFromLatest) % RING_SIZE + RING_SIZE) % RING_SIZE
        return ring[idx]
    }

    private fun compress(rms: Float, gain: Float, k: Float): Float {
        val x = (rms * gain).coerceIn(0f, 1.5f)
        return (ln(1f + k * x) / ln(1f + k)).coerceIn(0f, 1f)
    }

    companion object {
        private const val RING_SIZE = 400
        private const val ANALYSIS_WINDOW = 320
        private const val MIN_HISTORY_FRAMES = 140
        private const val UPDATE_INTERVAL_FRAMES = 10
        private const val MIN_LAG = 32   // ~187.5 BPM
        private const val MAX_LAG = 105  // ~57.1 BPM
        private const val SILENCE_FULL_RMS = 0.0018f
        private const val SILENCE_SUB_RMS = 0.0015f
        private const val SILENCE_DECAY_FRAMES = 80
        private const val DISPLAY_CONFIDENCE = 0.25f
        private const val LOCK_CONFIDENCE = 0.30f
    }
}
