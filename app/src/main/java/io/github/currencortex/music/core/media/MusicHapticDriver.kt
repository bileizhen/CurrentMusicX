package io.github.currencortex.music.core.media

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import io.github.currencortex.music.data.settings.AdaptiveAudioSettings
import io.github.currencortex.music.data.settings.MusicHapticMode
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal fun systemMusicVibrator(context: Context): Vibrator? =
    if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    else @Suppress("DEPRECATION") (context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)

internal enum class HapticImpulseKind { KICK, SNARE, TEXTURE }

internal enum class HapticPrimitive { CLICK, TICK, LOW_TICK, THUD }

internal data class HapticCapabilities(
    val supported: Boolean,
    val amplitudeControl: Boolean,
    val supportsClick: Boolean = false,
    val supportsTick: Boolean = false,
    val supportsLowTick: Boolean = false,
    val supportsThud: Boolean = false,
)

internal sealed interface HapticPlan {
    val kind: HapticImpulseKind
    val strength: Float
    val busyMs: Long
    val legacyCooldownMs: Long
    val cancelBeforeTrigger: Boolean

    data class Waveform(
        override val kind: HapticImpulseKind,
        override val strength: Float,
        override val busyMs: Long,
        val timings: LongArray,
        val amplitudes: IntArray,
        override val legacyCooldownMs: Long = 0L,
        override val cancelBeforeTrigger: Boolean = false,
    ) : HapticPlan

    data class Primitive(
        override val kind: HapticImpulseKind,
        override val strength: Float,
        override val busyMs: Long,
        val primitive: HapticPrimitive,
        val scale: Float,
        override val legacyCooldownMs: Long = 85L,
        override val cancelBeforeTrigger: Boolean = true,
    ) : HapticPlan

    data class OneShot(
        override val kind: HapticImpulseKind,
        override val strength: Float,
        override val busyMs: Long,
        val durationMs: Long,
        override val legacyCooldownMs: Long,
        override val cancelBeforeTrigger: Boolean = true,
    ) : HapticPlan
}

internal class MusicHapticPlanner(
    private val capabilities: HapticCapabilities,
) {
    private var playingUntilMs = 0L
    private var lastTriggeredAt = 0L
    private var nextLegacyPulseAt = 0L
    private var playingStrength = 0f
    private var playingKind: HapticImpulseKind? = null
    private var lastMode: MusicHapticMode? = null

    fun reset() {
        playingUntilMs = 0L
        lastTriggeredAt = 0L
        nextLegacyPulseAt = 0L
        playingStrength = 0f
        playingKind = null
        lastMode = null
    }

    private data class Candidate(
        val kind: HapticImpulseKind,
        val level: Float,
        val splDb: Float,
        val isFluxOnset: Boolean = false,
        val allowCancelOverride: Boolean = false,
    )

    fun plan(
        frame: MusicHapticTimeline.Frame,
        settings: AdaptiveAudioSettings,
        volume: Float,
        nowMs: Long,
        splBoostDb: Float = 0f,
    ): HapticPlan? {
        if (!capabilities.supported || !settings.enabled || !settings.haptics ||
            settings.hapticStrength <= 0 || volume <= 0f
        ) {
            reset()
            return null
        }
        if (lastMode != settings.hapticMode) {
            playingUntilMs = 0L
            playingStrength = 0f
            playingKind = null
            lastMode = settings.hapticMode
        }

        val effectiveSplDb = if (frame.splDb > SpectralFluxOnsetDetector.SILENCE_FLOOR_DB) {
            (frame.splDb + splBoostDb).coerceAtMost(0f)
        } else {
            frame.splDb
        }
        val candidate = selectCandidate(frame, settings.hapticMode, effectiveSplDb) ?: return null
        val userScale = (settings.hapticStrength / 100f) * volume.coerceIn(0f, 1f)
        val strength = (candidate.level * userScale).coerceIn(0f, 1f)
        val amp = (strength.pow(0.78f) * 255f).roundToInt().coerceIn(0, 255)
        if (amp < 10) return null

        if (!canDispatch(candidate.kind, strength, candidate.allowCancelOverride, nowMs)) return null
        if (!capabilities.amplitudeControl && nowMs < nextLegacyPulseAt) return null

        val effect = buildPlan(candidate, frame, effectiveSplDb, settings, volume, strength, amp)
        lastTriggeredAt = nowMs
        playingUntilMs = nowMs + effect.busyMs
        playingStrength = strength
        playingKind = candidate.kind
        if (!capabilities.amplitudeControl) {
            nextLegacyPulseAt = nowMs + effect.legacyCooldownMs
        }
        return effect
    }

    private fun selectCandidate(
        frame: MusicHapticTimeline.Frame,
        mode: MusicHapticMode,
        effectiveSplDb: Float,
    ): Candidate? =
        when (mode) {
            MusicHapticMode.BEAT -> if (frame.hasFluxDetector) {
                // On live audio, trigger exclusively from spectral-flux peaks so IIR/PLL estimates
                // never double-fire on the same musical onset.
                if (frame.fluxBeat) Candidate(
                    kind = HapticImpulseKind.KICK,
                    level = splToNormalizedLevel(effectiveSplDb, maxOf(frame.fluxStrength, frame.beatPulse, 0.45f)),
                    splDb = effectiveSplDb,
                    isFluxOnset = true,
                    allowCancelOverride = !capabilities.amplitudeControl,
                ) else null
            } else {
                when {
                    !capabilities.amplitudeControl && frame.fluxBeat -> Candidate(
                        kind = HapticImpulseKind.KICK,
                        level = splToNormalizedLevel(effectiveSplDb, maxOf(frame.fluxStrength, frame.beatPulse, 0.45f)),
                        splDb = effectiveSplDb,
                        isFluxOnset = true,
                        allowCancelOverride = true,
                    )
                    frame.beatPulse > 0.08f -> Candidate(
                        kind = HapticImpulseKind.KICK,
                        level = frame.beatPulse.coerceIn(0f, 1f),
                        splDb = effectiveSplDb,
                        allowCancelOverride = !capabilities.amplitudeControl,
                    )
                    capabilities.amplitudeControl && frame.fluxBeat -> Candidate(
                        kind = HapticImpulseKind.KICK,
                        level = splToNormalizedLevel(effectiveSplDb, maxOf(frame.fluxStrength, 0.45f)),
                        splDb = effectiveSplDb,
                        isFluxOnset = true,
                    )
                    frame.halfPulse > 0.12f -> Candidate(
                        kind = HapticImpulseKind.SNARE,
                        level = (frame.halfPulse * 0.72f).coerceIn(0f, 1f),
                        splDb = effectiveSplDb,
                        allowCancelOverride = !capabilities.amplitudeControl,
                    )
                    else -> null
                }
            }
            MusicHapticMode.BASS -> {
                val impact = maxOf(frame.subTransient, frame.beatPulse * 0.92f)
                val bassTriggered = if (frame.hasFluxDetector) {
                    frame.bassFluxBeat || impact > 0.35f
                } else {
                    frame.bassFluxBeat || impact > 0.10f
                }
                when {
                    bassTriggered -> {
                        val level = if (frame.bassFluxBeat) {
                            maxOf(impact, splToNormalizedLevel(effectiveSplDb, maxOf(frame.fluxStrength, 0.55f)))
                        } else {
                            impact
                        }
                        Candidate(
                            kind = HapticImpulseKind.KICK,
                            level = level.coerceIn(0f, 1f),
                            splDb = effectiveSplDb,
                            isFluxOnset = frame.bassFluxBeat,
                        )
                    }
                    capabilities.amplitudeControl && frame.bass > 0.56f -> Candidate(
                        kind = HapticImpulseKind.TEXTURE,
                        level = ((frame.bass - 0.56f) / 0.44f * 0.36f).coerceIn(0f, 0.36f),
                        splDb = effectiveSplDb,
                    )
                    else -> null
                }
            }
            MusicHapticMode.FULL -> {
                val lowImpact = maxOf(frame.subTransient, frame.beatPulse * 0.85f)
                val highImpact = maxOf(frame.highTransient, frame.halfPulse * 0.80f)
                when {
                    frame.fluxBeat -> {
                        val isLowWeight = lowImpact >= highImpact || effectiveSplDb >= -14f
                        Candidate(
                            kind = if (isLowWeight) HapticImpulseKind.KICK else HapticImpulseKind.SNARE,
                            level = splToNormalizedLevel(effectiveSplDb, maxOf(frame.fluxStrength, lowImpact, highImpact, 0.45f)),
                            splDb = effectiveSplDb,
                            isFluxOnset = true,
                            allowCancelOverride = !capabilities.amplitudeControl,
                        )
                    }
                    !frame.hasFluxDetector && lowImpact >= highImpact && lowImpact > 0.12f -> Candidate(
                        kind = HapticImpulseKind.KICK,
                        level = lowImpact.coerceIn(0f, 1f),
                        splDb = effectiveSplDb,
                        allowCancelOverride = !capabilities.amplitudeControl,
                    )
                    !frame.hasFluxDetector && highImpact > 0.14f -> Candidate(
                        kind = HapticImpulseKind.SNARE,
                        level = (highImpact * 0.85f).coerceIn(0f, 1f),
                        splDb = effectiveSplDb,
                        allowCancelOverride = !capabilities.amplitudeControl,
                    )
                    capabilities.amplitudeControl && frame.full > 0.20f -> Candidate(
                        kind = HapticImpulseKind.TEXTURE,
                        level = (((frame.full - 0.20f) / 0.80f).coerceIn(0f, 1f).pow(1.35f) * 0.55f),
                        splDb = effectiveSplDb,
                    )
                    else -> null
                }
            }
        }

    private fun canDispatch(
        kind: HapticImpulseKind,
        strength: Float,
        allowCancelOverride: Boolean,
        nowMs: Long,
    ): Boolean {
        if (!capabilities.amplitudeControl && allowCancelOverride) return true
        if (nowMs >= playingUntilMs) return true
        return when (playingKind) {
            HapticImpulseKind.KICK ->
                kind == HapticImpulseKind.KICK && nowMs - lastTriggeredAt >= 65L && strength > playingStrength * 1.30f
            HapticImpulseKind.SNARE ->
                kind == HapticImpulseKind.KICK && nowMs - lastTriggeredAt >= 25L && strength > playingStrength * 0.85f
            HapticImpulseKind.TEXTURE ->
                kind != HapticImpulseKind.TEXTURE && strength >= 0.12f
            null -> true
        }
    }

    private fun buildPlan(
        candidate: Candidate,
        frame: MusicHapticTimeline.Frame,
        effectiveSplDb: Float,
        settings: AdaptiveAudioSettings,
        volume: Float,
        strength: Float,
        amp: Int,
    ): HapticPlan = when (candidate.kind) {
        HapticImpulseKind.KICK -> {
            val beatMs = frame.bpm?.takeIf { it.isFinite() && it > 0f }?.let { (60_000f / it).roundToInt() } ?: 500
            val baseMs = 42 + ((beatMs - 360).coerceIn(0, 440) * 26) / 440 +
                if (settings.hapticMode == MusicHapticMode.BASS) 6 else 0
            when {
                capabilities.amplitudeControl -> {
                    val envelopeMs = if (candidate.isFluxOnset && frame.beatPulse <= 0.08f) {
                        splDurationMs(effectiveSplDb, strength, settings, volume, settings.hapticMode, candidate.kind)
                            .coerceIn(24L, 68L)
                            .toInt()
                    } else {
                        baseMs
                    }
                    val attackMs = (envelopeMs * 0.24f).roundToLong().coerceAtLeast(10L)
                    val bodyMs = (envelopeMs * 0.42f).roundToLong().coerceAtLeast(14L)
                    val decayMs = (envelopeMs - attackMs - bodyMs).coerceAtLeast(10L)
                    val total = attackMs + bodyMs + decayMs
                    HapticPlan.Waveform(
                        kind = candidate.kind,
                        strength = strength,
                        busyMs = total,
                        timings = longArrayOf(attackMs, bodyMs, decayMs),
                        amplitudes = intArrayOf(
                            amp.coerceIn(12, 255),
                            (amp * 0.65f).roundToInt().coerceAtLeast(1),
                            (amp * 0.20f).roundToInt().coerceAtLeast(1),
                        ),
                    )
                }
                capabilities.supportsThud && !candidate.isFluxOnset -> HapticPlan.Primitive(
                    kind = candidate.kind,
                    strength = strength,
                    busyMs = 45L,
                    primitive = HapticPrimitive.THUD,
                    scale = strength.coerceIn(0.15f, 1f),
                    legacyCooldownMs = if (settings.hapticMode == MusicHapticMode.BASS) 85L else 55L,
                )
                else -> {
                    val pulseMs = splDurationMs(effectiveSplDb, strength, settings, volume, settings.hapticMode, candidate.kind)
                    val cooldown = if (settings.hapticMode == MusicHapticMode.BASS) 85L else 55L
                    HapticPlan.OneShot(candidate.kind, strength, pulseMs, pulseMs, legacyCooldownMs = cooldown)
                }
            }
        }
        HapticImpulseKind.SNARE -> {
            val primitive = when {
                capabilities.supportsLowTick && strength >= 0.35f -> HapticPrimitive.LOW_TICK
                capabilities.supportsClick && strength >= 0.45f -> HapticPrimitive.CLICK
                capabilities.supportsTick -> HapticPrimitive.TICK
                capabilities.supportsClick -> HapticPrimitive.CLICK
                else -> null
            }
            when {
                primitive != null && (!candidate.isFluxOnset || capabilities.amplitudeControl) -> HapticPlan.Primitive(
                    kind = candidate.kind,
                    strength = strength,
                    busyMs = 28L,
                    primitive = primitive,
                    scale = strength.coerceIn(0.14f, 0.90f),
                    legacyCooldownMs = 55L,
                )
                capabilities.amplitudeControl -> {
                    val peak = amp.coerceIn(12, 230)
                    HapticPlan.Waveform(
                        kind = candidate.kind,
                        strength = strength,
                        busyMs = 19L,
                        timings = longArrayOf(9L, 10L),
                        amplitudes = intArrayOf(peak, (peak * 0.24f).roundToInt().coerceAtLeast(1)),
                    )
                }
                else -> {
                    val pulseMs = splDurationMs(effectiveSplDb, strength, settings, volume, settings.hapticMode, candidate.kind)
                    HapticPlan.OneShot(candidate.kind, strength, pulseMs, pulseMs, legacyCooldownMs = 55L)
                }
            }
        }
        HapticImpulseKind.TEXTURE -> {
            val level = amp.coerceIn(10, 165)
            HapticPlan.Waveform(
                kind = candidate.kind,
                strength = strength,
                busyMs = 32L,
                timings = longArrayOf(18L, 18L),
                amplitudes = intArrayOf(level, (level * 0.85f).roundToInt().coerceAtLeast(1)),
            )
        }
    }

    private fun splToNormalizedLevel(splDb: Float, fallback: Float): Float =
        if (splDb >= SpectralFluxOnsetDetector.SILENCE_THRESHOLD_DB) {
            ((splDb + 40f) / 34f).coerceIn(0.25f, 1f)
        } else {
            fallback.coerceIn(0.25f, 1f)
        }

    private fun splDurationMs(
        effectiveSplDb: Float,
        strength: Float,
        settings: AdaptiveAudioSettings,
        volume: Float,
        mode: MusicHapticMode,
        kind: HapticImpulseKind,
    ): Long {
        val splBase = SpectralFluxOnsetDetector.splDbToBaseDurationMs(effectiveSplDb)
        val rawMs = if (splBase > 0.0) {
            splBase
        } else {
            when (kind) {
                HapticImpulseKind.SNARE -> 16.0 + 48.0 * strength
                else -> 28.0 + 95.0 * strength
            }
        }
        val modeBias = when {
            mode == MusicHapticMode.BASS -> 1.15
            kind == HapticImpulseKind.SNARE -> 0.55
            else -> 1.0
        }
        // Calibrate default 50% slider to exact 1.00x reference curve (~142 ms drops + 35..60 ms snaps).
        val slider = (settings.hapticStrength / 100.0).coerceIn(0.0, 1.0)
        val strengthMultiplier = if (slider <= 0.5) {
            0.28 + (slider / 0.5) * 0.72
        } else {
            1.00 + ((slider - 0.5) / 0.5) * 0.35
        }
        val netEaseGain = strengthMultiplier * volume.coerceIn(0f, 1f)
        val minMs = if (mode == MusicHapticMode.BASS) 24L else 10L
        val maxMs = if (kind == HapticImpulseKind.SNARE) 85L else 145L
        return (rawMs * modeBias * netEaseGain).roundToLong().coerceIn(minMs, maxMs)
    }
}

internal class MusicHapticDriver(context: Context) : AutoCloseable {
    private val vibrator = systemMusicVibrator(context)
    private var active = false
    val supported = vibrator?.hasVibrator() == true
    val amplitudeControl = vibrator?.hasAmplitudeControl() == true
    private val capabilities = HapticCapabilities(
        supported = supported,
        amplitudeControl = amplitudeControl,
        supportsClick = Build.VERSION.SDK_INT >= 30 && supportsPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK),
        supportsTick = Build.VERSION.SDK_INT >= 30 && supportsPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK),
        supportsLowTick = Build.VERSION.SDK_INT >= 31 && supportsPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK),
        supportsThud = Build.VERSION.SDK_INT >= 31 && supportsPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD),
    )
    private val planner = MusicHapticPlanner(capabilities)

    private fun supportsPrimitive(primitiveId: Int): Boolean {
        val v = vibrator ?: return false
        return Build.VERSION.SDK_INT >= 30 &&
            runCatching { v.areAllPrimitivesSupported(primitiveId) }.getOrDefault(false)
    }

    fun play(
        frame: MusicHapticTimeline.Frame,
        settings: AdaptiveAudioSettings,
        volume: Float,
        splBoostDb: Float = 0f,
    ): Boolean {
        if (!supported || !settings.enabled || !settings.haptics || settings.hapticStrength <= 0 || volume <= 0f) {
            stop()
            return false
        }
        val plan = planner.plan(frame, settings, volume, SystemClock.elapsedRealtime(), splBoostDb) ?: return false
        val effect = toEffect(plan) ?: return false
        return try {
            if (active && plan.cancelBeforeTrigger) {
                runCatching { vibrator?.cancel() }
            }
            vibrate(effect)
            active = true
            true
        } catch (_: RuntimeException) {
            stop()
            false
        }
    }

    private fun toEffect(plan: HapticPlan): VibrationEffect? = when (plan) {
        is HapticPlan.Waveform -> VibrationEffect.createWaveform(plan.timings, plan.amplitudes, -1)
        is HapticPlan.OneShot -> VibrationEffect.createOneShot(plan.durationMs, VibrationEffect.DEFAULT_AMPLITUDE)
        is HapticPlan.Primitive -> if (Build.VERSION.SDK_INT >= 30) {
            val id = when (plan.primitive) {
                HapticPrimitive.CLICK -> VibrationEffect.Composition.PRIMITIVE_CLICK
                HapticPrimitive.TICK -> VibrationEffect.Composition.PRIMITIVE_TICK
                HapticPrimitive.LOW_TICK -> if (Build.VERSION.SDK_INT >= 31) VibrationEffect.Composition.PRIMITIVE_LOW_TICK else null
                HapticPrimitive.THUD -> if (Build.VERSION.SDK_INT >= 31) VibrationEffect.Composition.PRIMITIVE_THUD else null
            }
            id?.let { VibrationEffect.startComposition().addPrimitive(it, plan.scale).compose() }
        } else null
    }

    private fun vibrate(effect: VibrationEffect) {
        val v = vibrator ?: return
        if (Build.VERSION.SDK_INT >= 33) {
            // Non-amplitude OEM HALs (e.g. ColorOS) attenuate USAGE_MEDIA to medium preset while
            // USAGE_TOUCH keeps full crisp prebaked/Step strength; playback/mute is gated above.
            val usage = if (amplitudeControl) VibrationAttributes.USAGE_MEDIA else VibrationAttributes.USAGE_TOUCH
            v.vibrate(effect, VibrationAttributes.Builder().setUsage(usage).build())
        } else if (amplitudeControl) {
            @Suppress("DEPRECATION")
            v.vibrate(
                effect,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
        } else {
            v.vibrate(effect)
        }
    }

    fun stop() {
        if (active) runCatching { vibrator?.cancel() }
        active = false
        planner.reset()
    }

    override fun close() = stop()
}
