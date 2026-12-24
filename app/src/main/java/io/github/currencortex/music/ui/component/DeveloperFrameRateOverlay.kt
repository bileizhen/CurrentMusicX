// SPDX-License-Identifier: GPL-3.0-only
// Adapted from the COUI example app's FPSMonitor (github.com/suqi8/coui, Apache-2.0).
package io.github.currencortex.music.ui.component

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Developer frame-rate & power pill: average FPS and the 1% low over a rolling 5-second window,
 * plus live battery power draw (or charging power when plugged in), refreshed twice a second.
 * FPS colors compare against the best average seen in the last 30 seconds, so a change of display
 * rate or thermal throttling moves the reference too. Foreground stalls count as slow frames;
 * only a pause/resume gap restarts the window. Power sampling runs off the main thread while
 * resumed so Binder reads never jitter the frame-rate readout. The pill can be dragged anywhere
 * inside its bounds.
 */
@Composable
fun DeveloperFrameRateOverlay(modifier: Modifier = Modifier) {
    var stats by remember { mutableStateOf(FpsStats.Empty) }
    var referenceFps by remember { mutableIntStateOf(0) }
    var power by remember { mutableStateOf<PowerReading?>(null) }
    var parentSize by remember { mutableStateOf(IntSize.Zero) }
    var pillSize by remember { mutableStateOf(IntSize.Zero) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val avgColor by animateColorAsState(healthColor(stats.avg, referenceFps), label = "fps avg color")
    val lowColor by animateColorAsState(healthColor(stats.low, referenceFps), label = "fps low color")
    val neutralPowerColor = COUITheme.colorScheme.labelPrimary
    val powerColor by animateColorAsState(
        powerHealthColor(power, neutral = neutralPowerColor),
        label = "power color",
    )

    fun clamp(raw: Offset): Offset {
        val xRange = ((parentSize.width - pillSize.width) / 2f).coerceAtLeast(0f)
        val yMax = (parentSize.height - pillSize.height).toFloat().coerceAtLeast(0f)
        return Offset(raw.x.coerceIn(-xRange, xRange), raw.y.coerceIn(0f, yMax))
    }

    // Full-window bounds, so the pill can be dragged anywhere; the box itself draws nothing
    // outside the pill and takes no touches of its own.
    Box(modifier.fillMaxSize().statusBarsPadding().onSizeChanged { parentSize = it; offset = clamp(offset) },
        contentAlignment = Alignment.TopCenter) {
        Row(
            Modifier.offset { IntOffset(offset.x.roundToInt(), offset.y.roundToInt()) }
                .onSizeChanged { pillSize = it; offset = clamp(offset) }
                .pointerInput(Unit) {
                    detectDragGestures { change, drag -> change.consume(); offset = clamp(offset + drag) }
                }
                .background(COUITheme.colorScheme.cardPressed.copy(alpha = .5f), RoundedCornerShape(12.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val secondary = COUITheme.colorScheme.labelSecondary
            val pillTextStyle = COUITheme.textStyles.bodyM.copy(fontFeatureSettings = "tnum")
            val currentPower = power
            Text(buildAnnotatedString {
                withStyle(SpanStyle(color = secondary)) { append("AVG ") }
                withStyle(SpanStyle(color = if (stats.avg == 0) secondary else avgColor)) {
                    append(if (stats.avg == 0) "--" else stats.avg.toString())
                }
            }, style = pillTextStyle, maxLines = 1, softWrap = false)
            Text("·", style = pillTextStyle, color = secondary, maxLines = 1, softWrap = false)
            Text(buildAnnotatedString {
                withStyle(SpanStyle(color = secondary)) { append("LOW ") }
                withStyle(SpanStyle(color = if (stats.avg == 0) secondary else lowColor)) {
                    append(if (stats.avg == 0) "--" else stats.low.toString())
                }
            }, style = pillTextStyle, maxLines = 1, softWrap = false)
            Text("·", style = pillTextStyle, color = secondary, maxLines = 1, softWrap = false)
            Text(buildAnnotatedString {
                withStyle(SpanStyle(color = secondary)) {
                    append(if (currentPower?.direction == PowerDirection.CHARGING) "CHG " else "PWR ")
                }
                withStyle(SpanStyle(color = if (currentPower == null) secondary else powerColor)) {
                    append(currentPower?.let { formatPowerWatts(it.watts) } ?: "--")
                }
            }, style = pillTextStyle, maxLines = 1, softWrap = false)
        }
    }

    // A pause or resume splits the stream: the gap it leaves is not a rendered frame and must
    // not enter the statistics, while a foreground stall of the same length must.
    val pauseTicks = remember { AtomicInteger(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_RESUME) pauseTicks.incrementAndGet()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val appContext = LocalContext.current.applicationContext
    val powerEstimator = remember { BatteryPowerEstimator() }
    LaunchedEffect(lifecycleOwner, appContext) {
        val batteryManager = appContext.getSystemService(BatteryManager::class.java) ?: return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val batterySnapshot = AtomicReference<BatteryIntentSnapshot?>(null)
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    batterySnapshot.set(intent.toBatterySnapshot())
                }
            }
            var registered = false
            val initial = runCatching {
                ContextCompat.registerReceiver(
                    appContext,
                    receiver,
                    IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                ).also { registered = true }
            }.getOrNull()
            batterySnapshot.set(initial?.toBatterySnapshot())
            try {
                while (isActive) {
                    val snapshot = batterySnapshot.get()
                    power = if (snapshot != null) {
                        withContext(Dispatchers.IO) {
                            val currentNow = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
                            val needAvg = !isSupportedCurrent(currentNow) || currentNow == 0 ||
                                (!powerEstimator.isUnitConfirmed && abs(currentNow.toLong()) < MICROAMP_THRESHOLD)
                            val currentAvg = if (needAvg) {
                                batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)
                            } else {
                                Int.MIN_VALUE
                            }
                            powerEstimator.estimate(
                                currentNow = currentNow,
                                currentAvg = currentAvg,
                                voltageRaw = snapshot.voltageRaw,
                                status = snapshot.status,
                                plugged = snapshot.plugged,
                            )
                        }
                    } else {
                        null
                    }
                    delay(POWER_REFRESH_MS)
                }
            } finally {
                if (registered) runCatching { appContext.unregisterReceiver(receiver) }
            }
        }
    }

    LaunchedEffect(Unit) {
        val samples = ArrayDeque<Long>(WINDOW_FRAME_CAP)
        val averages = ArrayDeque<AverageTick>(REFERENCE_HISTORY_CAP)
        var sumNanos = 0L
        var lastFrameNanos = 0L
        var nextRefreshNanos = 0L
        var lastPauseTicks = pauseTicks.get()
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastFrameNanos != 0L) {
                    val delta = frameNanos - lastFrameNanos
                    if (pauseTicks.get() != lastPauseTicks) {
                        // The app left and came back: start a fresh window.
                        samples.clear()
                        sumNanos = 0L
                        averages.clear()
                        referenceFps = 0
                        stats = FpsStats.Empty
                        nextRefreshNanos = 0L
                    } else if (delta > 0L) {
                        // A long paused-to-resumed gap was handled above; a delta this large here
                        // is a foreground stall, so keep it (capped at the window) to show up in LOW.
                        val sample = delta.coerceAtMost(WINDOW_NANOS)
                        samples.addLast(sample)
                        sumNanos += sample
                        while (sumNanos > WINDOW_NANOS && samples.size > MIN_SAMPLES) sumNanos -= samples.removeFirst()
                        while (samples.size > WINDOW_FRAME_CAP) sumNanos -= samples.removeFirst()
                        if (frameNanos >= nextRefreshNanos && samples.size >= MIN_SAMPLES) {
                            val updated = computeStats(samples, sumNanos)
                            stats = updated
                            averages.addLast(AverageTick(frameNanos, updated.avg))
                            while (averages.size > 1 && frameNanos - averages.first().nanos > REFERENCE_NANOS) averages.removeFirst()
                            while (averages.size > REFERENCE_HISTORY_CAP) averages.removeFirst()
                            referenceFps = averages.maxOf { it.avg }
                            nextRefreshNanos = frameNanos + REFRESH_NANOS
                        }
                    }
                }
                lastPauseTicks = pauseTicks.get()
                lastFrameNanos = frameNanos
            }
        }
    }
}

private data class FpsStats(val avg: Int, val low: Int) {
    companion object { val Empty = FpsStats(0, 0) }
}

private data class AverageTick(val nanos: Long, val avg: Int)

private data class BatteryIntentSnapshot(val voltageRaw: Int, val status: Int, val plugged: Int)

private fun Intent.toBatterySnapshot() = BatteryIntentSnapshot(
    voltageRaw = getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1),
    status = getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN),
    plugged = getIntExtra(BatteryManager.EXTRA_PLUGGED, 0),
)

internal enum class PowerDirection { DISCHARGING, CHARGING, UNKNOWN }

internal data class PowerReading(val watts: Double, val direction: PowerDirection)

/**
 * Estimates real-time battery power in watts from [BatteryManager] properties while absorbing
 * OEM unit (µA vs mA) and sign (AOSP vs inverted vs unsigned) differences across devices.
 *
 * Units default to the documented Android µA contract and switch to mA only after reliable
 * evidence from a physically unplugged reading. When plugged in before sign calibration,
 * [PowerDirection.CHARGING] is reported only when both OS status and AOSP positive current
 * agree; conflicting or ambiguous plugged-in samples use [PowerDirection.UNKNOWN].
 */
internal class BatteryPowerEstimator {
    private enum class CurrentUnit { UNKNOWN, MICROAMPS, MILLIAMPS }

    private var unit = CurrentUnit.UNKNOWN
    private var dischargeSign = 0
    private var signedCurrentConfirmed = false

    val isUnitConfirmed: Boolean
        get() = unit != CurrentUnit.UNKNOWN

    fun estimate(
        currentNow: Int,
        currentAvg: Int = Int.MIN_VALUE,
        voltageRaw: Int,
        status: Int,
        plugged: Int,
    ): PowerReading? {
        val voltageVolts = normalizeVoltageVolts(voltageRaw) ?: return null
        val nowSupported = isSupportedCurrent(currentNow)
        val avgSupported = isSupportedCurrent(currentAvg)
        val nowAbs = if (nowSupported) abs(currentNow.toLong()) else 0L
        val avgAbs = if (avgSupported) abs(currentAvg.toLong()) else 0L

        val physicallyUnplugged = plugged == 0
        val isDischargingStatus = physicallyUnplugged || status == BatteryManager.BATTERY_STATUS_DISCHARGING
        val rawCurrent = when {
            nowSupported && currentNow != 0 -> currentNow
            nowSupported && currentNow == 0 -> when {
                physicallyUnplugged -> currentAvg.takeIf { avgSupported && it != 0 } ?: return null
                status == BatteryManager.BATTERY_STATUS_CHARGING ->
                    currentAvg.takeIf { avgSupported && it != 0 } ?: 0
                else -> 0
            }
            avgSupported && currentAvg != 0 -> currentAvg
            avgSupported && currentAvg == 0 && !physicallyUnplugged -> 0
            else -> return null
        }

        val absRaw = abs(rawCurrent.toLong())
        if (nowAbs >= MICROAMP_THRESHOLD || avgAbs >= MICROAMP_THRESHOLD) {
            unit = CurrentUnit.MICROAMPS
        } else if (
            unit == CurrentUnit.UNKNOWN &&
            physicallyUnplugged &&
            absRaw in 1L..MAX_UNPLUGGED_MILLIAMP &&
            nowAbs <= MAX_UNPLUGGED_MILLIAMP &&
            avgAbs <= MAX_UNPLUGGED_MILLIAMP
        ) {
            unit = CurrentUnit.MILLIAMPS
        }

        if (rawCurrent < 0) signedCurrentConfirmed = true
        if (physicallyUnplugged && rawCurrent != 0) {
            dischargeSign = if (rawCurrent > 0) 1 else -1
        }

        val inMicroamps = unit != CurrentUnit.MILLIAMPS
        val amps = absRaw / if (inMicroamps) 1_000_000.0 else 1_000.0
        val watts = voltageVolts * amps
        if (!watts.isFinite() || watts < 0.0 || watts > MAX_PLAUSIBLE_WATTS) return null

        val direction = when {
            isDischargingStatus -> PowerDirection.DISCHARGING
            watts < ZERO_POWER_THRESHOLD_WATTS -> PowerDirection.DISCHARGING
            dischargeSign < 0 -> if (rawCurrent < 0) PowerDirection.DISCHARGING else PowerDirection.CHARGING
            dischargeSign > 0 -> when {
                rawCurrent < 0 -> PowerDirection.CHARGING
                signedCurrentConfirmed -> PowerDirection.DISCHARGING
                else -> PowerDirection.UNKNOWN
            }
            status == BatteryManager.BATTERY_STATUS_CHARGING && rawCurrent > 0 -> PowerDirection.CHARGING
            else -> PowerDirection.UNKNOWN
        }
        return PowerReading(watts = watts, direction = direction)
    }
}

private fun isSupportedCurrent(raw: Int): Boolean =
    raw != Int.MIN_VALUE && abs(raw.toLong()) <= MAX_PLAUSIBLE_MICROAMPS

internal fun normalizeVoltageVolts(rawVoltage: Int): Double? = when {
    rawVoltage <= 0 -> null
    rawVoltage < 100 -> rawVoltage.toDouble()
    rawVoltage >= 1_000_000 -> rawVoltage / 1_000_000.0
    else -> rawVoltage / 1_000.0
}

internal fun formatPowerWatts(watts: Double): String {
    val clamped = watts.coerceAtLeast(0.0)
    return when {
        clamped < 9.995 -> String.format(Locale.ROOT, "%.2fW", clamped)
        clamped < 99.95 -> String.format(Locale.ROOT, "%.1fW", clamped)
        else -> String.format(Locale.ROOT, "%.0fW", clamped)
    }
}

private fun computeStats(samples: ArrayDeque<Long>, sumNanos: Long): FpsStats {
    val count = samples.size
    val averageNanos = sumNanos.toDouble() / count
    val sorted = samples.toLongArray().also { it.sort() }
    val lowCount = (count / 100).coerceAtLeast(1)
    var lowSum = 0L
    for (index in count - lowCount until count) lowSum += sorted[index]
    val lowAverageNanos = lowSum.toDouble() / lowCount
    return FpsStats((SECOND_NANOS / averageNanos).toInt(), (SECOND_NANOS / lowAverageNanos).toInt())
}

/** Health colors are diagnostic, not themed: a green/yellow/red readout reads the same in any theme. */
private fun healthColor(value: Int, reference: Int): Color {
    if (reference == 0 || value == 0) return Color.Gray
    val ratio = (value.toFloat() / reference).coerceIn(0f, 1f)
    return when {
        ratio >= .75f -> lerp(HealthYellow, HealthGreen, (ratio - .75f) / .25f)
        ratio >= .5f -> lerp(HealthRed, HealthYellow, (ratio - .5f) / .25f)
        else -> HealthRed
    }
}

/** Diagnostic color for battery power: cool blue while charging, neutral when uncalibrated, green-to-red ramp while discharging. */
internal fun powerHealthColor(reading: PowerReading?, neutral: Color = Color.Gray): Color {
    if (reading == null) return Color.Gray
    return when (reading.direction) {
        PowerDirection.CHARGING -> ChargingBlue
        PowerDirection.UNKNOWN -> neutral
        PowerDirection.DISCHARGING -> {
            val watts = reading.watts.toFloat()
            when {
                watts <= POWER_GOOD_WATTS -> HealthGreen
                watts <= POWER_WARN_WATTS -> lerp(
                    HealthGreen,
                    HealthYellow,
                    (watts - POWER_GOOD_WATTS) / (POWER_WARN_WATTS - POWER_GOOD_WATTS),
                )
                watts <= POWER_HIGH_WATTS -> lerp(
                    HealthYellow,
                    HealthRed,
                    (watts - POWER_WARN_WATTS) / (POWER_HIGH_WATTS - POWER_WARN_WATTS),
                )
                else -> HealthRed
            }
        }
    }
}

internal val HealthGreen = Color(0xFF36D167)
internal val HealthYellow = Color(0xFFFFB21D)
internal val HealthRed = Color(0xFFFF5B29)
internal val ChargingBlue = Color(0xFF38A5FF)

private const val SECOND_NANOS = 1_000_000_000.0
private const val WINDOW_NANOS = 5L * 1_000_000_000L
private const val WINDOW_FRAME_CAP = 1_200
private const val MIN_SAMPLES = 30
private const val REFRESH_NANOS = 500_000_000L
private const val REFERENCE_NANOS = 30L * 1_000_000_000L
private const val REFERENCE_HISTORY_CAP = 120
private const val POWER_REFRESH_MS = 500L
private const val MICROAMP_THRESHOLD = 30_000L
private const val MAX_UNPLUGGED_MILLIAMP = 15_000L
private const val MAX_PLAUSIBLE_MICROAMPS = 100_000_000L
private const val MAX_PLAUSIBLE_WATTS = 500.0
private const val ZERO_POWER_THRESHOLD_WATTS = 0.005
private const val POWER_GOOD_WATTS = 2.0f
private const val POWER_WARN_WATTS = 4.0f
private const val POWER_HIGH_WATTS = 6.5f