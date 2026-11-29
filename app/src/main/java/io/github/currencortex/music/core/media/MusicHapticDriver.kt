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

    data class Waveform(
        override val kind: HapticImpulseKind,
        override val strength: Float,
        override val busyMs: Long,
        val timings: LongArray,
        val amplitudes: IntArray,
        override val legacyCooldownMs: Long = 0L,
    ) : HapticPlan

    data class Primitive(
        override val kind: HapticImpulseKind,
        override val strength: Float,
        override val busyMs: Long,
        val primitive: HapticPrimitive,
        val scale: Float,
        override val legacyCooldownMs: Long = 100L,
    ) : HapticPlan

    data class OneShot(
        override val kind: HapticImpulseKind,
        override val strength: Float,
        override val busyMs: Long,
        val durationMs: Long,
        override val legacyCooldownMs: Long,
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

    fun plan(
        frame: MusicHapticTimeline.Frame,
        settings: AdaptiveAudioSettings,
        volume: Float,
        nowMs: Long,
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

        val (kind, rawLevel) = selectCandidate(frame, settings.hapticMode) ?: return null
        val userScale = (settings.hapticStrength / 100f) * volume.coerceIn(0f, 1f)
        val strength = (rawLevel * userScale).coerceIn(0f, 1f)
        val amp = (strength.pow(0.78f) * 255f).roundToInt().coerceIn(0, 255)
        if (amp < 10) return null

        if (!canDispatch(kind, strength, nowMs)) return null
        if (!capabilities.amplitudeControl && nowMs < nextLegacyPulseAt) return null

        val effect = buildPlan(kind, strength, amp, frame.bpm, settings.hapticMode)
        lastTriggeredAt = nowMs
        playingUntilMs = nowMs + effect.busyMs
        playingStrength = strength
        playingKind = kind
        if (!capabilities.amplitudeControl) {
            nextLegacyPulseAt = nowMs + effect.legacyCooldownMs + ((255 - amp) * 1.4f).roundToLong()
        }
        return effect
    }

    private fun selectCandidate(frame: MusicHapticTimeline.Frame, mode: MusicHapticMode): Pair<HapticImpulseKind, Float>? =
        when (mode) {
            MusicHapticMode.BEAT -> when {
                frame.beatPulse > 0.08f -> HapticImpulseKind.KICK to frame.beatPulse.coerceIn(0f, 1f)
                frame.halfPulse > 0.12f -> HapticImpulseKind.SNARE to (frame.halfPulse * 0.72f).coerceIn(0f, 1f)
                else -> null
            }
            MusicHapticMode.BASS -> {
                val impact = maxOf(frame.subTransient, frame.beatPulse * 0.92f)
                when {
                    impact > 0.10f -> HapticImpulseKind.KICK to impact.coerceIn(0f, 1f)
                    capabilities.amplitudeControl && frame.bass > 0.56f ->
                        HapticImpulseKind.TEXTURE to ((frame.bass - 0.56f) / 0.44f * 0.36f).coerceIn(0f, 0.36f)
                    else -> null
                }
            }
            MusicHapticMode.FULL -> {
                val lowImpact = maxOf(frame.subTransient, frame.beatPulse * 0.85f)
                val highImpact = maxOf(frame.highTransient, frame.halfPulse * 0.80f)
                when {
                    lowImpact >= highImpact && lowImpact > 0.12f -> HapticImpulseKind.KICK to lowImpact.coerceIn(0f, 1f)
                    highImpact > 0.14f -> HapticImpulseKind.SNARE to (highImpact * 0.85f).coerceIn(0f, 1f)
                    capabilities.amplitudeControl && frame.full > 0.20f ->
                        HapticImpulseKind.TEXTURE to (((frame.full - 0.20f) / 0.80f).coerceIn(0f, 1f).pow(1.35f) * 0.55f)
                    else -> null
                }
            }
        }

    private fun canDispatch(kind: HapticImpulseKind, strength: Float, nowMs: Long): Boolean {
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
        kind: HapticImpulseKind,
        strength: Float,
        amp: Int,
        bpm: Float?,
        mode: MusicHapticMode,
    ): HapticPlan = when (kind) {
        HapticImpulseKind.KICK -> {
            val beatMs = bpm?.takeIf { it.isFinite() && it > 0f }?.let { (60_000f / it).roundToInt() } ?: 500
            val baseMs = 42 + ((beatMs - 360).coerceIn(0, 440) * 26) / 440 +
                if (mode == MusicHapticMode.BASS) 6 else 0
            when {
                capabilities.amplitudeControl -> {
                    val attackMs = (baseMs * 0.24f).roundToLong().coerceAtLeast(10L)
                    val bodyMs = (baseMs * 0.42f).roundToLong().coerceAtLeast(16L)
                    val decayMs = (baseMs - attackMs - bodyMs).coerceAtLeast(12L)
                    val total = attackMs + bodyMs + decayMs
                    HapticPlan.Waveform(
                        kind = kind,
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
                capabilities.supportsThud -> HapticPlan.Primitive(
                    kind = kind,
                    strength = strength,
                    busyMs = 45L,
                    primitive = HapticPrimitive.THUD,
                    scale = strength.coerceIn(0.15f, 1f),
                    legacyCooldownMs = 115L,
                )
                else -> {
                    val pulseMs = (8 + 18 * amp / 255.0).roundToLong()
                    HapticPlan.OneShot(kind, strength, pulseMs, pulseMs, legacyCooldownMs = 115L)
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
                primitive != null -> HapticPlan.Primitive(
                    kind = kind,
                    strength = strength,
                    busyMs = 28L,
                    primitive = primitive,
                    scale = strength.coerceIn(0.14f, 0.90f),
                    legacyCooldownMs = 95L,
                )
                capabilities.amplitudeControl -> {
                    val peak = amp.coerceIn(12, 230)
                    HapticPlan.Waveform(
                        kind = kind,
                        strength = strength,
                        busyMs = 19L,
                        timings = longArrayOf(9L, 10L),
                        amplitudes = intArrayOf(peak, (peak * 0.24f).roundToInt().coerceAtLeast(1)),
                    )
                }
                else -> {
                    val pulseMs = (5 + 9 * amp / 255.0).roundToLong()
                    HapticPlan.OneShot(kind, strength, pulseMs, pulseMs, legacyCooldownMs = 95L)
                }
            }
        }
        HapticImpulseKind.TEXTURE -> {
            val level = amp.coerceIn(10, 165)
            HapticPlan.Waveform(
                kind = kind,
                strength = strength,
                busyMs = 32L,
                timings = longArrayOf(18L, 18L),
                amplitudes = intArrayOf(level, (level * 0.85f).roundToInt().coerceAtLeast(1)),
            )
        }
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

    fun play(frame: MusicHapticTimeline.Frame, settings: AdaptiveAudioSettings, volume: Float): Boolean {
        if (!supported || !settings.enabled || !settings.haptics || settings.hapticStrength <= 0 || volume <= 0f) {
            stop()
            return false
        }
        val plan = planner.plan(frame, settings, volume, SystemClock.elapsedRealtime()) ?: return false
        val effect = toEffect(plan) ?: return false
        return try {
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
            v.vibrate(effect, VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_MEDIA).build())
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(
                effect,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
        }
    }

    fun stop() {
        if (active) runCatching { vibrator?.cancel() }
        active = false
        planner.reset()
    }

    override fun close() = stop()
}
