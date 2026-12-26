package io.github.currencortex.music.feature.settings

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.core.media.NeteaseUsbDevices
import io.github.currencortex.music.core.media.builtInDacKey
import io.github.currencortex.music.core.media.inspectBuiltInDac
import io.github.currencortex.music.core.media.isUsbAudioOutput
import io.github.currencortex.music.core.media.isWiredBuiltInDac
import io.github.currencortex.music.core.media.outputLabel
import io.github.currencortex.music.data.settings.AudioOutputSettings
import io.github.currencortex.music.ui.component.nativeui.SettingsGroup as Card
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.preference.ArrowPreference
import io.github.suqi8.coui.kmp.preference.RadioButtonPreference
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun NeteaseUsbOutputSettings(
    settings: AudioOutputSettings,
    audioDevices: List<AudioDeviceInfo>,
    select: (String) -> Unit,
    onRetry: () -> Unit = {},
) {
    val context = LocalContext.current
    val revision by NeteaseUsbDevices.revision.collectAsStateWithLifecycle()
    val usbDevices = remember(revision) { NeteaseUsbDevices.devices(context) }
    val builtInDacs = remember(audioDevices, usbDevices) {
        audioDevices.filter { it.isWiredBuiltInDac() || (usbDevices.isEmpty() && it.isUsbAudioOutput()) }
    }
    val audioManager = remember(context) { context.getSystemService(AudioManager::class.java) }
    var builtInSummaries by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(audioManager, builtInDacs) {
        builtInSummaries = withContext(Dispatchers.IO) {
            if (audioManager == null) emptyMap()
            else builtInDacs.associate { it.builtInDacKey() to inspectBuiltInDac(audioManager, it).summary }
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(context, lifecycle) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { NeteaseUsbDevices.refresh() }
        }
        val filter = IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED).apply { addAction(UsbManager.ACTION_USB_DEVICE_DETACHED) }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) NeteaseUsbDevices.refresh() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); context.unregisterReceiver(receiver) }
    }

    val manager = remember(context) { context.getSystemService(UsbManager::class.java) }
    var message by remember { mutableStateOf<String?>(null) }
    val hint = COUITheme.colorScheme.labelSecondaryVariant
    Card {
        Column(Modifier.padding(vertical = 8.dp).testTag("netease_usb_settings")) {
            Text(
                "USB / 内置 DAC 独占输出",
                Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                style = COUITheme.textStyles.headlineXS,
            )
            Text(
                "USB Host 直接接管已授权的 USB DAC（支持 8–384\u00A0kHz、16/24/32-bit，优先使用 DAC 硬件音量并禁用淡入）；" +
                    "连接 3.5\u00A0mm / 4.4\u00A0mm 有线耳机时可识别并直连手机内置 DAC，不回退系统混音。",
                Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth).padding(horizontal = 20.dp, vertical = 8.dp),
                style = COUITheme.textStyles.bodyS,
                color = hint,
            )

            RadioButtonPreference(
                title = "自动选择（USB 优先，其次内置 DAC）",
                selected = settings.usbDeviceKey.isEmpty(),
                onClick = {
                    select("")
                    onRetry()
                },
                summary = "优先使用已连接的 USB DAC，未接 USB 时自动使用手机内置 DAC",
            )

            if (usbDevices.isEmpty() && builtInDacs.isEmpty()) {
                Text(
                    "未连接 USB Audio 或 3.5\u00A0mm / 4.4\u00A0mm 有线 DAC 设备；连接后在此选择或授权。",
                    Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth).padding(20.dp),
                    style = COUITheme.textStyles.bodyM,
                )
            } else {
                usbDevices.forEach { device ->
                    val selected = NeteaseUsbDevices.matches(device, settings.usbDeviceKey, usbDevices)
                    val stableKey = NeteaseUsbDevices.key(device)
                    RadioButtonPreference(
                        title = NeteaseUsbDevices.label(device),
                        selected = selected,
                        onClick = {
                            select(stableKey)
                            if (!manager.hasPermission(device)) {
                                try { NeteaseUsbDevices.requestPermission(context, device) }
                                catch (_: Exception) { message = "USB 授权请求失败，请重新连接设备" }
                            } else {
                                onRetry()
                            }
                        },
                        summary = if (manager.hasPermission(device)) "USB Host · 已获得访问授权" else "USB Host · 点按选择并授权访问",
                    )
                    if (selected && !manager.hasPermission(device)) {
                        ArrowPreference(
                            title = "授权访问 USB DAC",
                            modifier = Modifier.testTag("request_usb_audio_permission"),
                            summary = "授权成功后自动重试独占输出",
                            onClick = {
                                try { NeteaseUsbDevices.requestPermission(context, device) }
                                catch (_: Exception) { message = "USB 授权请求失败，请重新连接设备" }
                            },
                        )
                    }
                }

                builtInDacs.forEach { device ->
                    val dacKey = device.builtInDacKey()
                    val selected = settings.usbDeviceKey == dacKey
                    RadioButtonPreference(
                        title = device.outputLabel(),
                        selected = selected,
                        onClick = {
                            select(dacKey)
                            onRetry()
                        },
                        summary = builtInSummaries[dacKey] ?: "正在检测内置 DAC 能力…",
                    )
                }
            }
            message?.let { Text(it, Modifier.padding(20.dp), style = COUITheme.textStyles.bodyS, color = hint) }
        }
    }
}
