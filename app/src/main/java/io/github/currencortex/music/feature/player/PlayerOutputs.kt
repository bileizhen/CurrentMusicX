package io.github.currencortex.music.feature.player

import android.media.AudioAttributes
import android.media.AudioDeviceInfo as Device
import android.media.AudioManager
import android.os.Build
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.media.outputKey
import io.github.currencortex.music.data.settings.AudioOutputMode
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal enum class OutputKind { SPEAKER, HEADPHONES, BOX, BLUETOOTH, OTHER }

internal data class PlayerOutput(val id: Int, val key: String, val name: String, val kind: OutputKind,
    val detail: String, val external: Boolean = true)

internal data class PlayerOutputs(val devices: List<PlayerOutput>, val current: PlayerOutput,
    val preferred: String, val restriction: String?, val measured: Boolean)

internal fun bluetoothKind(name: String): OutputKind {
    val value = name.lowercase().replace('‑', '-').replace('–', '-')
    return when {
        listOf("音箱", "音响", "speaker", "soundbar", "soundlink", "megaboom", "wonderboom", "jbl flip", "jbl charge",
            "homepod", "小爱同学", "jbl go", "jbl clip", "beats pill", "echo dot", "soundstick").any { it in value } -> OutputKind.BOX
        listOf("耳机", "headset", "headphone", "airpods", "buds", "beats", "earphone", "freeclip",
            "wh-", "wf-", "earbuds", "tws", "quietcomfort", "openfit", "openrun", "earpods",
            "耳麦", "骨传导", "耳夹", "linkbuds", "earfun air", "free lace", "freelace").any { it in value } -> OutputKind.HEADPHONES
        else -> OutputKind.BLUETOOTH
    }
}

@Suppress("InlinedApi")
internal fun Device.playerOutput(): PlayerOutput? {
    val product = productName.toString().trim()
    val (kind, label) = when (type) {
        Device.TYPE_BUILTIN_SPEAKER -> OutputKind.SPEAKER to "本机扬声器"
        Device.TYPE_WIRED_HEADPHONES, Device.TYPE_WIRED_HEADSET -> OutputKind.HEADPHONES to "有线耳机"
        Device.TYPE_USB_HEADSET -> OutputKind.HEADPHONES to "USB 耳机"
        Device.TYPE_BLE_HEADSET, Device.TYPE_HEARING_AID -> OutputKind.HEADPHONES to "蓝牙耳机"
        Device.TYPE_BLE_SPEAKER -> OutputKind.BOX to "蓝牙音箱"
        Device.TYPE_BLUETOOTH_A2DP -> when (val detected = bluetoothKind(product)) {
            OutputKind.HEADPHONES -> detected to "蓝牙耳机"
            OutputKind.BOX -> detected to "蓝牙音箱"
            else -> detected to "蓝牙音频"
        }
        Device.TYPE_HDMI, Device.TYPE_HDMI_ARC, Device.TYPE_HDMI_EARC -> OutputKind.BOX to "HDMI 音频"
        Device.TYPE_USB_DEVICE, Device.TYPE_USB_ACCESSORY -> OutputKind.OTHER to "USB 音频"
        Device.TYPE_LINE_ANALOG, Device.TYPE_AUX_LINE, Device.TYPE_LINE_DIGITAL, Device.TYPE_DOCK ->
            OutputKind.BOX to "线路输出"
        else -> return null // Exclude call-only, virtual and duplicate safe-speaker ports.
    }
    val name = when (type) {
        Device.TYPE_BUILTIN_SPEAKER -> "扬声器"
        Device.TYPE_WIRED_HEADPHONES, Device.TYPE_WIRED_HEADSET -> label
        else -> product.ifBlank { label }
    }
    return PlayerOutput(id, outputKey(), name, kind, label, kind != OutputKind.SPEAKER)
}

internal fun currentOutput(devices: List<PlayerOutput>, measured: Int?, policy: Int?, preferred: String): PlayerOutput? =
    devices.find { it.id == measured }
        ?: devices.find { preferred.isNotBlank() && it.key == preferred }
        ?: devices.find { it.id == policy }
        ?: devices.singleOrNull()

internal fun outputRestriction(mode: AudioOutputMode, backend: String?, sdk: Int): String? = when {
    mode.rawPcm -> "请先在音频输出设置退出独占模式"
    mode == AudioOutputMode.OPENSL_ES -> "OpenSL ES 跟随系统输出"
    // Oboe selects OpenSL ES on API 26. An observed AudioTrack fallback can still route.
    mode == AudioOutputMode.OBOE && (backend == "OpenSL ES" || (backend == null && sdk == 26)) ->
        "OpenSL ES 跟随系统输出"
    else -> null
}

@Composable
internal fun rememberPlayerOutputs(container: AppContainer, playing: Boolean): PlayerOutputs {
    val context = LocalContext.current
    val ports by container.audioDevices.devices.collectAsStateWithLifecycle()
    val settings by container.audioOutput.state.collectAsStateWithLifecycle()
    val route = remember(container) { container.audioDiagnostics.state.map {
        Triple(it.deviceId, it.device.takeIf { _ -> it.usbCapabilities != null }, it.backend)
    }.distinctUntilChanged() }
    val measured by route.collectAsStateWithLifecycle(Triple(null, null, null))
    val devices = remember(ports) { ports.mapNotNull { it.playerOutput() }.distinctBy { it.key } }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val policy = remember(ports, playing, settings.deviceKey, lifecycle) {
        if (Build.VERSION.SDK_INT >= 33) runCatching {
            context.getSystemService(AudioManager::class.java).getAudioDevicesForAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()).singleOrNull()?.id
        }.getOrNull() else null
    }
    val restriction = outputRestriction(settings.mode, measured.third, Build.VERSION.SDK_INT)
    val key = if (restriction == null) settings.deviceKey else ""
    val activeId = measured.first.takeIf { playing }
    val usb = measured.second?.takeIf { playing && settings.mode.rawPcm }
    val output = if (usb != null) PlayerOutput(-2, "", usb, OutputKind.OTHER, "USB 独占")
        else currentOutput(devices, activeId, policy, key)
            ?: PlayerOutput(-1, "", "跟随系统", OutputKind.OTHER, "系统音频", false)
    return PlayerOutputs(devices, output, key, restriction, usb != null || output.id == activeId)
}
