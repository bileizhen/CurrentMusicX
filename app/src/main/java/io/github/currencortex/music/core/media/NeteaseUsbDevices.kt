package io.github.currencortex.music.core.media

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import io.github.currencortex.music.CurrentMusicApplication
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal object NeteaseUsbDevices {
    private val changed = MutableStateFlow(0)
    val revision = changed.asStateFlow()
    fun refresh() { changed.value += 1 }

    private fun UsbInterface.isStreamingAudioOutput(): Boolean =
        interfaceClass == UsbConstants.USB_CLASS_AUDIO && interfaceSubclass == 2 &&
            (0 until endpointCount).any { endpoint ->
                getEndpoint(endpoint).let {
                    usableUsbIsoOutput(it.direction, it.type, it.maxPacketSize, it.attributes)
                }
            }

    private fun UsbDevice.hasStreamingAudioOutput(): Boolean {
        if ((0 until interfaceCount).any { getInterface(it).isStreamingAudioOutput() }) return true
        return (0 until configurationCount).any { configIndex ->
            val config = getConfiguration(configIndex)
            (0 until config.interfaceCount).any { ifaceIndex -> config.getInterface(ifaceIndex).isStreamingAudioOutput() }
        }
    }

    fun devices(context: Context) = context.getSystemService(UsbManager::class.java).deviceList.values
        .filter { it.hasStreamingAudioOutput() }
        .sortedBy { it.deviceId }

    /** Stable across USB bus/device re-enumeration on unplug/replug. */
    fun key(device: UsbDevice): String =
        "$USB_HOST_KEY_PREFIX${device.vendorId}:${device.productId}:${device.productName.orEmpty().trim()}"

    /** Legacy volatile key kept for migration matching with previously persisted preferences. */
    fun legacyKey(device: UsbDevice): String = "${device.vendorId}:${device.productId}:${device.deviceName}"

    fun vidPidPrefix(device: UsbDevice): String = "${device.vendorId}:${device.productId}:"

    fun label(device: UsbDevice): String {
        val product = device.productName?.trim().orEmpty()
        val manufacturer = device.manufacturerName?.trim().orEmpty()
        return when {
            product.isNotEmpty() && manufacturer.isNotEmpty() && !product.contains(manufacturer, ignoreCase = true) ->
                "$manufacturer $product"
            product.isNotEmpty() -> product
            else -> "USB Audio ${device.vendorId.toString(16)}:${device.productId.toString(16)}"
        }
    }

    fun matches(device: UsbDevice, selected: String, allDevices: List<UsbDevice>): Boolean {
        if (selected.isEmpty()) return allDevices.size == 1 && allDevices.first() === device
        val index = matchSelectionIndex(
            keys = allDevices.map(::key),
            legacyKeys = allDevices.map(::legacyKey),
            vidPidPrefixes = allDevices.map(::vidPidPrefix),
            selected = selected,
        )
        return index >= 0 && allDevices[index] === device
    }

    /** Reads descriptors only, without claiming an interface or requesting permission. */
    fun descriptors(context: Context, device: UsbDevice): UsbAudioDescriptorReport {
        val manager = context.getSystemService(UsbManager::class.java)
        if (!manager.hasPermission(device)) return UsbAudioDescriptorReport(emptyList(), "尚未获得 USB 描述符读取授权")
        val connection = manager.openDevice(device)
            ?: return UsbAudioDescriptorReport(emptyList(), "系统未能打开 USB 描述符连接")
        return try { UsbAudioDescriptorParser.parse(connection.rawDescriptors) }
        catch (_: Exception) { UsbAudioDescriptorReport(emptyList(), "系统未提供完整 USB Audio 描述符") }
        finally { connection.close() }
    }

    fun select(devices: List<UsbDevice>, selected: String): UsbDevice {
        if (selected.isNotEmpty()) {
            val index = matchSelectionIndex(
                keys = devices.map(::key),
                legacyKeys = devices.map(::legacyKey),
                vidPidPrefixes = devices.map(::vidPidPrefix),
                selected = selected,
            )
            if (index >= 0) return devices[index]
            error("[USB_MISSING] 所选 USB Host 设备未连接，请重新选择")
        }
        check(devices.isNotEmpty()) { "[USB_MISSING] 未连接 USB Audio 输出设备" }
        check(devices.size == 1) { "[USB_AMBIGUOUS] 已连接多个 USB 音频设备，请选择目标 DAC" }
        return devices.single()
    }

    fun requestPermission(context: Context, device: UsbDevice) {
        val intent = Intent(context, NeteaseUsbPermissionReceiver::class.java).setAction("${context.packageName}.USB_AUDIO_PERMISSION")
        val pending = PendingIntent.getBroadcast(context, device.deviceId, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or if (android.os.Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        context.getSystemService(UsbManager::class.java).requestPermission(device, pending)
    }
}

internal fun matchSelectionIndex(
    keys: List<String>,
    legacyKeys: List<String>,
    vidPidPrefixes: List<String>,
    selected: String,
): Int {
    if (selected.isEmpty()) return -1
    val exact = keys.indexOfFirst { it == selected }
    if (exact >= 0) return exact
    val legacy = legacyKeys.indexOfFirst { it == selected }
    if (legacy >= 0) return legacy
    val normalized = selected.removePrefix(USB_HOST_KEY_PREFIX)
    val parts = normalized.split(':')
    if (parts.size >= 2) {
        val prefix = "${parts[0]}:${parts[1]}:"
        val matchingIndices = vidPidPrefixes.indices.filter { vidPidPrefixes[it] == prefix }
        if (matchingIndices.size == 1) return matchingIndices.single()
    }
    return -1
}

/** Explicit, non-exported PendingIntent recipient; triggers retry if authorized. */
class NeteaseUsbPermissionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "${context.packageName}.USB_AUDIO_PERMISSION") return
        val manager = context.getSystemService(UsbManager::class.java)
        @Suppress("DEPRECATION") val device = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
        val authorized = device != null && manager.deviceList.values.any { it.deviceId == device.deviceId } && manager.hasPermission(device)
        CurrentMusicAudioDiagnostics.record("usbHost.permissionGranted=$authorized")
        NeteaseUsbDevices.refresh()
        if (authorized) {
            (context.applicationContext as? CurrentMusicApplication)?.container?.audioOutputRetry?.tryEmit(Unit)
        }
    }
}
