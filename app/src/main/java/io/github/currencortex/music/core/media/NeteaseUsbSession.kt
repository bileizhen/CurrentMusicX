package io.github.currencortex.music.core.media

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToLong

/** Format limits are tied to the inspected 9.6.15 arm64 ABI, not DAC hardware limits. */
internal data class NeteaseUsbPcm(
    val rate: Int,
    val channels: Int,
    val encoding: Int,
    val sourceBits: Int = defaultSourceBits(encoding),
) {
    val frameBytes get() = channels * pcmSampleBytes(encoding)
    val validBits get() = sourceBits
    val bufferDurationMs get() = if (rate >= 176400) 250 else 100

    fun validate() {
        check(rate in 8000..384000 && channels in 1..2) {
            "[USB_PCM] 当前 USB 独占驱动适配支持 8–384 kHz 单声道或立体声"
        }
        check(encoding == 2 || encoding == 21 || encoding == 22 || encoding == 4) {
            "[USB_PCM] 不支持的 PCM 编码格式：$encoding"
        }
        check(sourceBits == 16 || sourceBits == 24 || sourceBits == 32) {
            "[USB_PCM] 无效的源采样位深：$sourceBits"
        }
    }

    companion object {
        fun defaultSourceBits(encoding: Int): Int = when (encoding) {
            2 -> 16
            21 -> 24
            22 -> 32
            4 -> 24
            else -> 0
        }
    }
}

internal data class NeteaseUsbWireFormat(
    val rate: Int,
    val channels: Int,
    val subslotBytes: Int,
    val validBits: Int,
    val hardwareVolume: Boolean,
    val candidateIndex: Int,
) {
    val encoding: Int get() = when (subslotBytes) { 2 -> 2; 3 -> 21; else -> 22 }
    val frameBytes: Int get() = channels * subslotBytes
}

internal data class NeteaseUsbOpenResult(val handle: Long, val wire: NeteaseUsbWireFormat)

internal interface NeteaseUsbDriver {
    fun open(fd: Int, pcm: NeteaseUsbPcm, initialVolume: Float, disableFadeIn: Boolean): NeteaseUsbOpenResult
    fun setVolume(handle: Long, volume: Float): Boolean
    fun write(handle: Long, buffer: ByteBuffer): Int
    fun play(handle: Long, playing: Boolean)
    fun position(handle: Long): Long
    fun verify(handle: Long)
    fun close(handle: Long)
}

internal fun pcmSampleBytes(encoding: Int): Int = when (encoding) {
    2 -> 2
    21 -> 3
    22, 4 -> 4
    else -> error("Unsupported PCM encoding: $encoding")
}

/**
 * Losslessly packs/converts signed LE PCM (16, 24-packed, 32-int, or float32) into the target
 * integer/float PCM container inside [output], never mutating [input]'s contents or position.
 * Returns the number of source bytes consumed from [input] (starting at [input.position()]).
 */
internal fun packPcmSamples(
    input: ByteBuffer,
    inputEncoding: Int,
    channels: Int,
    output: ByteBuffer,
    outputEncoding: Int,
    gain: Double = 1.0,
): Int {
    val inSampleBytes = pcmSampleBytes(inputEncoding)
    val outSampleBytes = pcmSampleBytes(outputEncoding)
    val inFrameBytes = channels * inSampleBytes
    val outFrameBytes = channels * outSampleBytes
    val frames = minOf(input.remaining() / inFrameBytes, output.remaining() / outFrameBytes)
    if (frames <= 0) return 0
    val samples = frames * channels
    val start = input.position()
    val applyGain = gain < 1.0

    for (i in 0 until samples) {
        val offset = start + i * inSampleBytes
        val sample32 = readSampleAsInt32(input, offset, inputEncoding)
        val scaled32 = if (!applyGain) sample32 else {
            (sample32.toDouble() * gain).roundToLong().coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
        }
        writeSampleFromInt32(output, outputEncoding, scaled32)
    }
    return frames * inFrameBytes
}

private fun readSampleAsInt32(buffer: ByteBuffer, offset: Int, encoding: Int): Int = when (encoding) {
    2 -> {
        val lo = buffer.get(offset).toInt() and 255
        val hi = buffer.get(offset + 1).toInt()
        ((hi shl 8) or lo) shl 16
    }
    21 -> {
        val b0 = buffer.get(offset).toInt() and 255
        val b1 = buffer.get(offset + 1).toInt() and 255
        val b2 = buffer.get(offset + 2).toInt()
        ((b2 shl 24) or (b1 shl 16) or (b0 shl 8))
    }
    22 -> {
        val b0 = buffer.get(offset).toInt() and 255
        val b1 = buffer.get(offset + 1).toInt() and 255
        val b2 = buffer.get(offset + 2).toInt() and 255
        val b3 = buffer.get(offset + 3).toInt()
        (b3 shl 24) or (b2 shl 16) or (b1 shl 8) or b0
    }
    4 -> {
        val bits = (buffer.get(offset).toInt() and 255) or
            ((buffer.get(offset + 1).toInt() and 255) shl 8) or
            ((buffer.get(offset + 2).toInt() and 255) shl 16) or
            ((buffer.get(offset + 3).toInt() and 255) shl 24)
        val value = Float.fromBits(bits)
        val clamped = if (value.isFinite()) value.toDouble().coerceIn(-1.0, 1.0) else 0.0
        (clamped * 2147483648.0).roundToLong().coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
    }
    else -> error("Unsupported input PCM encoding: $encoding")
}

private fun writeSampleFromInt32(output: ByteBuffer, encoding: Int, sample32: Int) {
    when (encoding) {
        2 -> {
            val s16 = sample32 shr 16
            output.put((s16 and 255).toByte())
            output.put(((s16 shr 8) and 255).toByte())
        }
        21 -> {
            val s24 = sample32 shr 8
            output.put((s24 and 255).toByte())
            output.put(((s24 shr 8) and 255).toByte())
            output.put(((s24 shr 16) and 255).toByte())
        }
        22 -> {
            output.put((sample32 and 255).toByte())
            output.put(((sample32 shr 8) and 255).toByte())
            output.put(((sample32 shr 16) and 255).toByte())
            output.put(((sample32 shr 24) and 255).toByte())
        }
        4 -> {
            val f = (sample32.toDouble() / 2147483648.0).toFloat()
            val bits = f.toRawBits()
            output.put((bits and 255).toByte())
            output.put(((bits shr 8) and 255).toByte())
            output.put(((bits shr 16) and 255).toByte())
            output.put(((bits shr 24) and 255).toByte())
        }
        else -> error("Unsupported output PCM encoding: $encoding")
    }
}

/** Injectable lifecycle; only an authorized connection's FD may enter the native engine. */
internal class NeteaseUsbSession private constructor(
    private val driver: NeteaseUsbDriver,
    private val connection: AutoCloseable,
    private val connected: () -> Boolean,
    private val handle: Long,
    val pcm: NeteaseUsbPcm,
    val wire: NeteaseUsbWireFormat,
) : AutoCloseable {
    private var closed = false
    @Volatile var hardwareVolumeActive: Boolean = wire.hardwareVolume
        private set
    @Volatile var hardwareVolumeFallback: Boolean = false
        private set
    private val scratch by lazy { ByteBuffer.allocateDirect(8192).order(ByteOrder.LITTLE_ENDIAN) }

    @Synchronized fun verify() {
        check(!closed) { "[USB_CLOSED] USB 输出已释放" }
        try {
            check(connected()) { "[USB_DISCONNECTED] USB DAC 已断开或授权已撤销" }
            driver.verify(handle)
        } catch (e: Throwable) {
            runCatching { close() }.exceptionOrNull()?.let(e::addSuppressed)
            throw e
        }
    }

    @Synchronized fun setHardwareVolume(volume: Float): Boolean = guarded {
        if (!hardwareVolumeActive) return@guarded false
        val ok = driver.setVolume(handle, usbVolumeGain(volume))
        if (!ok) {
            hardwareVolumeActive = false
            hardwareVolumeFallback = true
        }
        ok
    }

    @Synchronized fun write(buffer: ByteBuffer, softwareGain: Float = 1f): Int = guarded {
        check(buffer.isDirect && buffer.remaining() % pcm.frameBytes == 0) { "[USB_BUFFER] PCM 缓冲区未按帧对齐" }
        val before = buffer.position()
        val gain = usbVolumeGain(softwareGain).toDouble()
        val wireBuffer = if (pcm.encoding == wire.encoding && gain == 1.0) {
            buffer
        } else {
            scratch.apply {
                clear()
                packPcmSamples(buffer, pcm.encoding, pcm.channels, this, wire.encoding, gain)
                flip()
            }
        }
        val wirePosition = wireBuffer.position()
        val bytes = driver.write(handle, wireBuffer)
        check(
            bytes in 0..wireBuffer.remaining() &&
                bytes % wire.frameBytes == 0 &&
                wireBuffer.position() == wirePosition &&
                buffer.position() == before,
        ) {
            "[USB_WRITE] 驱动返回无效的已接收字节数"
        }
        val consumed = bytes / wire.frameBytes * pcm.frameBytes
        buffer.position(before + consumed)
        consumed
    }

    @Synchronized fun play(playing: Boolean) = guarded { driver.play(handle, playing) }
    @Synchronized fun position() = guarded { driver.position(handle).coerceAtLeast(0) }

    private inline fun <T> guarded(action: () -> T): T {
        verify()
        try { return action() } catch (e: Throwable) {
            runCatching { close() }.exceptionOrNull()?.let(e::addSuppressed)
            throw e
        }
    }

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        try { driver.close(handle) } finally { connection.close() }
    }

    companion object {
        fun open(
            pcm: NeteaseUsbPcm,
            permitted: Boolean,
            fd: Int,
            connection: AutoCloseable,
            connected: () -> Boolean,
            driver: NeteaseUsbDriver,
            initialVolume: Float = 1f,
            disableFadeIn: Boolean = true,
        ): NeteaseUsbSession {
            var handle = 0L
            try {
                pcm.validate()
                check(permitted) { "[USB_PERMISSION] 尚未获得所选 USB DAC 的访问授权" }
                check(connected()) { "[USB_DISCONNECTED] 所选 USB DAC 已断开" }
                check(fd >= 0) { "[USB_OPEN] 无法打开 USB 设备" }
                val opened = driver.open(fd, pcm, usbVolumeGain(initialVolume), disableFadeIn)
                handle = opened.handle
                check(handle != 0L) { "[USB_OPEN] 原生 USB 输出初始化失败" }
                return NeteaseUsbSession(driver, connection, connected, handle, pcm, opened.wire)
            } catch (e: Throwable) {
                runCatching { if (handle != 0L) driver.close(handle) }.exceptionOrNull()?.let(e::addSuppressed)
                runCatching { connection.close() }.exceptionOrNull()?.let(e::addSuppressed)
                throw e
            }
        }
    }
}
