package io.github.currencortex.music.core.media

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import io.github.currencortex.music.data.settings.AdaptiveAudioSettings
import java.nio.ByteBuffer
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class AdaptiveAudioRuntime(
    val processing: Boolean = false,
    val message: String = "播放后生效",
    val gains: List<Float> = List(10) { 0f },
    val hapticBpm: Float? = null,
    val hapticConfidence: Float = 0f,
)

/** Producer is the PCM thread; the service consumes only its audible deck's media timestamps. */
internal class MusicHapticTimeline {
    data class Frame(
        val positionUs: Long,
        val period: Any?,
        val bass: Float,
        val full: Float,
        val subTransient: Float = 0f,
        val highTransient: Float = 0f,
        val beatPulse: Float = 0f,
        val halfPulse: Float = 0f,
        val bpm: Float? = null,
        val bpmConfidence: Float = 0f,
        val fluxBeat: Boolean = false,
        val bassFluxBeat: Boolean = false,
        val splDb: Float = SpectralFluxOnsetDetector.SILENCE_FLOOR_DB,
        val fluxStrength: Float = 0f,
        val hasFluxDetector: Boolean = false,
    )
    private val windows = ArrayDeque<Frame>()
    private val onsets = ArrayDeque<Frame>()
    // Only the playback slot the service is actually polling needs a fine-grained media clock.
    @Volatile private var polling = false
    fun stopPolling() { polling = false }
    fun rendererWakeupIntervalUs(normalUs: Long): Long =
        if (polling) minOf(normalUs, POLL_INTERVAL_MS * 1000) else normalUs

    companion object {
        const val POLL_INTERVAL_MS = 10L
        private const val SPECTRAL_DELAY_US = 60_000L // STFT window and peak-picker latency
        private const val MAX_AGE_US = 120_000L
        private const val MAX_FRAMES = 512
    }

    @Synchronized fun offer(window: Frame, onset: SpectralFluxOnsetDetector.Detection? = null) {
        windows.addBounded(window)
        if (onset != null && (onset.fluxBeat || onset.bassFluxBeat)) {
            // Only the confirmed peak refers to earlier audio. The window's RMS, transients and BPM do not.
            onsets.addBounded(Frame(
                (window.positionUs - SPECTRAL_DELAY_US).coerceAtLeast(0L), window.period, bass = 0f, full = 0f,
                fluxBeat = onset.fluxBeat, bassFluxBeat = onset.bassFluxBeat, splDb = onset.splDb,
                fluxStrength = onset.fluxStrength, hasFluxDetector = true,
            ))
        }
    }

    private fun ArrayDeque<Frame>.addBounded(frame: Frame) {
        if (size >= MAX_FRAMES) removeFirst()
        addLast(frame)
    }

    @Synchronized fun clear() { windows.clear(); onsets.clear() }

    @Synchronized fun poll(positionUs: Long, period: Any?): Frame? {
        if (!polling) polling = true
        // Fold sparse peaks into the PCM windows that are actually audible, not the later windows
        // that confirmed them. With a short output buffer a late peak can still be delivered once.
        val peaks = onsets.takeDue(positionUs, period, null)
        return windows.takeDue(positionUs, period, peaks)
    }

    private fun ArrayDeque<Frame>.takeDue(positionUs: Long, period: Any?, initial: Frame?): Frame? {
        var result = initial
        while (isNotEmpty()) {
            val next = first()
            if (next.period != period || next.positionUs > positionUs) break
            removeFirst()
            if (positionUs - next.positionUs <= MAX_AGE_US) result = result?.let { next.merge(it) } ?: next
        }
        return result
    }

    private val Frame.hasOnset get() = fluxBeat || bassFluxBeat

    private fun Frame.merge(previous: Frame) = copy(
        positionUs = maxOf(positionUs, previous.positionUs),
        bass = maxOf(bass, previous.bass), full = maxOf(full, previous.full),
        subTransient = maxOf(subTransient, previous.subTransient), highTransient = maxOf(highTransient, previous.highTransient),
        beatPulse = maxOf(beatPulse, previous.beatPulse), halfPulse = maxOf(halfPulse, previous.halfPulse),
        fluxBeat = fluxBeat || previous.fluxBeat, bassFluxBeat = bassFluxBeat || previous.bassFluxBeat,
        splDb = when {
            hasOnset == previous.hasOnset -> maxOf(splDb, previous.splDb)
            hasOnset -> splDb
            else -> previous.splDb
        },
        fluxStrength = maxOf(fluxStrength, previous.fluxStrength), hasFluxDetector = hasFluxDetector || previous.hasFluxDetector,
    )
}

@androidx.annotation.OptIn(UnstableApi::class)
internal class AdaptiveAudioProcessor(
    private val settings: () -> AdaptiveAudioSettings,
    private val haptics: MusicHapticTimeline = MusicHapticTimeline(),
    private val report: (AdaptiveAudioRuntime) -> Unit = {},
) : BaseAudioProcessor() {
    private var dsp: AdaptiveAudioDsp? = null
    private val beatAnalyzer = MusicBeatAnalyzer()
    private val onsetDetector = SpectralFluxOnsetDetector()
    private var frame = DoubleArray(0)
    private var positionUs = 0L
    private var period: Any? = null
    private var frames = 0L
    private var samples = 0
    private var full = 0.0
    private var sub = 0.0
    private var punch = 0.0
    private var high = 0.0
    private var lastBpm: Float? = null
    private var lastConfidence = 0f
    private var lastReport = 0L
    private var reported = false
    private var bypassReset = false
    override fun onConfigure(inputAudioFormat: AudioFormat) = inputAudioFormat
    override fun onFlush(streamMetadata: StreamMetadata) {
        positionUs = if (streamMetadata.positionOffsetUs != C.TIME_UNSET) streamMetadata.positionOffsetUs else 0L
        period = streamMetadata.periodUid
        frames = 0; samples = 0; full = 0.0; sub = 0.0; punch = 0.0; high = 0.0
        lastBpm = null; lastConfidence = 0f
        reported = false; lastReport = 0; bypassReset = false
        beatAnalyzer.reset()
        onsetDetector.reset()
        haptics.clear()
        val format = inputAudioFormat
        val configured = format.channelCount > 0 && format.sampleRate > 0
        // The DSP keeps independent history for every input channel. Do not reject
        // surround PCM or high sample rates before the output sink can route them.
        dsp = if (configured && format.encoding in listOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT))
            AdaptiveAudioDsp(format.sampleRate, format.channelCount) else null
        if (configured && dsp != null) onsetDetector.ensureSampleRate(format.sampleRate)
        frame = DoubleArray(if (dsp != null) format.channelCount else 0)
        val message = when {
            !configured -> "等待音频格式"
            dsp == null -> "当前 PCM 编码不支持，已旁路"
            else -> "等待音频处理"
        }
        CurrentMusicAudioDiagnostics.record("adaptive.configure rate=${format.sampleRate} channels=${format.channelCount} " +
            "encoding=${format.encoding} supported=${dsp != null}")
        report(AdaptiveAudioRuntime(message = message))
    }
    override fun onReset() {
        dsp = null
        beatAnalyzer.reset()
        onsetDetector.reset()
        lastBpm = null; lastConfidence = 0f
        haptics.clear()
        report(AdaptiveAudioRuntime())
    }
    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val s = settings()
        val engine = dsp
        val bytes = inputAudioFormat.bytesPerFrame
        if (engine == null || bytes <= 0 || inputBuffer.remaining() % bytes != 0 || !s.enabled && engine.settledBypass) {
            if (engine != null && !s.enabled && engine.settledBypass && !bypassReset) {
                // No PCM reaches the DSP during exact byte bypass. Discard old filter tails
                // and analysis history once, so enabling on a later passage starts cleanly.
                dsp = AdaptiveAudioDsp(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
                samples = 0; full = 0.0; sub = 0.0; punch = 0.0; high = 0.0; bypassReset = true
                beatAnalyzer.reset(); onsetDetector.reset(); lastBpm = null; lastConfidence = 0f
            }
            if (bytes > 0) frames += inputBuffer.remaining() / bytes
            haptics.clear()
            if (reported) { reported = false; report(AdaptiveAudioRuntime()) }
            replaceOutputBuffer(inputBuffer.remaining()).put(inputBuffer).flip()
            return
        }
        bypassReset = false
        val output = replaceOutputBuffer(inputBuffer.remaining()).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val input = inputBuffer.order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val floating = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val channels = inputAudioFormat.channelCount
        val rate = inputAudioFormat.sampleRate
        val hopSamples = (rate / 100).coerceAtLeast(1)
        val hapticsEnabled = s.enabled && s.haptics
        if (!hapticsEnabled && (samples > 0 || lastBpm != null)) {
            samples = 0; full = 0.0; sub = 0.0; punch = 0.0; high = 0.0
            lastBpm = null; lastConfidence = 0f
            beatAnalyzer.reset()
            onsetDetector.reset()
            haptics.clear()
        }
        while (input.hasRemaining()) {
            for (channel in 0 until channels) frame[channel] = if (floating) input.float.toDouble() else input.short / 32768.0
            engine.process(frame, s)
            for (channel in 0 until channels) {
                val sample = frame[channel].coerceIn(-1.0, 1.0)
                if (floating) output.putFloat(sample.toFloat())
                else output.putShort((sample * 32768).roundToInt().coerceIn(-32768, 32767).toShort())
            }
            frames++
            if (hapticsEnabled) {
                samples++; full += engine.fullPower; sub += engine.subPower
                punch += engine.punchPower; high += engine.highPower
                onsetDetector.pushSample(engine.monoSample.toFloat(), rate)
                if (samples >= hopSamples) {
                    val meanSquare = full / samples
                    val beat = beatAnalyzer.processFrame(
                        sqrt(sub / samples).toFloat(),
                        sqrt(punch / samples).toFloat(),
                        sqrt(high / samples).toFloat(),
                        sqrt(meanSquare).toFloat(),
                        samples.toFloat() / rate,
                    )
                    val onset = onsetDetector.consumeDetection()
                    lastBpm = beat.bpm?.roundToInt()?.toFloat()
                    lastConfidence = (beat.bpmConfidence * 20f).roundToInt() / 20f
                    haptics.offer(MusicHapticTimeline.Frame(
                        positionUs + (frames - samples) * 1_000_000 / rate,
                        period,
                        beat.bass,
                        beat.full,
                        beat.subTransient,
                        beat.highTransient,
                        beat.beatPulse,
                        beat.halfPulse,
                        beat.bpm,
                        beat.bpmConfidence,
                        splDb = (10.0 * kotlin.math.log10(meanSquare.coerceAtLeast(1e-12))).toFloat(),
                        hasFluxDetector = true,
                    ), onset)
                    samples = 0; full = 0.0; sub = 0.0; punch = 0.0; high = 0.0
                }
            }
        }
        output.flip()
        if (!hapticsEnabled) haptics.clear()
        if (!reported || frames - lastReport >= rate / 5) {
            lastReport = frames; reported = s.enabled
            report(AdaptiveAudioRuntime(
                processing = s.enabled,
                message = if (s.enabled) "本地音频处理中" else "已关闭",
                gains = engine.gains,
                hapticBpm = if (hapticsEnabled) lastBpm else null,
                hapticConfidence = if (hapticsEnabled) lastConfidence else 0f,
            ))
        }
    }
}
