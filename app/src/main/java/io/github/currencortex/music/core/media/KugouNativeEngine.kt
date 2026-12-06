package io.github.currencortex.music.core.media

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import com.kugou.common.player.kugouplayer.effect.EffectInstanceCreator
import io.github.currencortex.music.core.update.UpdateSource
import io.github.currencortex.music.data.effects.KugouSoundEffect
import okhttp3.OkHttpClient
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class KugouOriginalPreset(
    val effect: KugouSoundEffect,
    val speaker: Boolean,
    val vpfCommands: IntArray = intArrayOf(),
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is KugouOriginalPreset) return false
        return effect == other.effect && speaker == other.speaker && vpfCommands.contentEquals(other.vpfCommands)
    }

    override fun hashCode(): Int {
        var result = effect.hashCode()
        result = 31 * result + speaker.hashCode()
        result = 31 * result + vpfCommands.contentHashCode()
        return result
    }
}

/** One Kugou DSP session per playback sink, confined to its audio thread. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class KugouNativeEngine(sampleRate: Int, channels: Int, preset: KugouOriginalPreset) : AutoCloseable {
    private var session: Long = 0L
    private val inputResampler: SonicAudioProcessor?
    private val outputResampler: SonicAudioProcessor?
    private var scratch = ByteBuffer.allocateDirect(0)
    private var inputEnded = false
    private var nativeEnded = false
    val outputHeadroom: Int

    init {
        check(available()) { "酷狗音效引擎未加载" }
        require(sampleRate in 8_000..192_000 && channels in 1..2)
        val effect = preset.effect
        val v4aActive = effect.useSpeakerVpf && preset.speaker && preset.vpfCommands.isNotEmpty()
        val processingRate = when {
            effect.viper3d -> 44100
            v4aActive -> when {
                sampleRate % 11025 == 0 -> 44100
                sampleRate % 8000 == 0 -> 48000
                else -> 44100
            }
            effect.vinylLp -> maxOf(sampleRate, 44100)
            else -> sampleRate
        }
        val procChannels = if (v4aActive || effect.viper3d || effect.atomsSurround || effect.isolateAncientry) 2 else channels
        val maxBlockFrames = when {
            v4aActive -> 4096
            effect.atomsSurround || effect.isolateAncientry -> 2048
            effect.arRoomSize > 0 -> 1024
            else -> 512
        }
        outputHeadroom = (((maxBlockFrames * channels * 2) + 8192).toLong() * sampleRate / processingRate).toInt()

        fun resampler(from: Int, to: Int) = SonicAudioProcessor().apply {
            setOutputSampleRateHz(to)
            configure(AudioProcessor.AudioFormat(from, channels, C.ENCODING_PCM_16BIT))
            flush(AudioProcessor.StreamMetadata(C.TIME_UNSET))
        }
        inputResampler = if (processingRate != sampleRate) resampler(sampleRate, processingRate) else null
        outputResampler = if (processingRate != sampleRate) resampler(processingRate, sampleRate) else null

        var eq10Handle = 0L
        var surroundPreHandle = 0L
        var bassHandle = 0L
        var v4aHandle = 0L
        var viper3dHandle = 0L
        var surroundPost3dHandle = 0L
        var atomsHandle = 0L
        var vinylHandle = 0L
        var isolateHandle = 0L
        var arFactoryHandle = 0L

        fun releaseUnowned() {
            KugouPcmBridge.releaseRawHandle(eq10Handle, false)
            KugouPcmBridge.releaseRawHandle(surroundPreHandle, false)
            KugouPcmBridge.releaseRawHandle(bassHandle, false)
            KugouPcmBridge.releaseRawHandle(v4aHandle, false)
            KugouPcmBridge.releaseRawHandle(viper3dHandle, false)
            KugouPcmBridge.releaseRawHandle(surroundPost3dHandle, false)
            KugouPcmBridge.releaseRawHandle(atomsHandle, false)
            KugouPcmBridge.releaseRawHandle(vinylHandle, false)
            KugouPcmBridge.releaseRawHandle(isolateHandle, false)
            KugouPcmBridge.releaseRawHandle(arFactoryHandle, true)
        }

        try {
            if (effect.eqGains != null) {
                eq10Handle = create0Required(31, intLeBytes(processingRate))
            }
            if (effect.surroundVal > 0f || effect.surroundVolRatio > 1f) {
                surroundPreHandle = create0Required(2, null)
            }
            if (effect.dynamicBass || effect.clearVoice) {
                bassHandle = create0Required(1, null)
            }
            if (v4aActive) {
                v4aHandle = createV4aRequired()
            }
            if (effect.viper3d) {
                viper3dHandle = create0Required(15, null)
                surroundPost3dHandle = create0Required(2, null)
            }
            if (effect.atomsSurround) {
                atomsHandle = create0Required(18, intPairLeBytes(processingRate, 2048))
            }
            if (effect.vinylLp) {
                vinylHandle = create0Required(21, null)
            }
            if (effect.isolateAncientry) {
                isolateHandle = create0Required(24, intLeBytes(1))
            }
            if (effect.arRoomSize > 0 && effect.arSpeakers.isNotEmpty()) {
                arFactoryHandle = create0Required(25, null)
            }
        } catch (t: Throwable) {
            releaseUnowned()
            throw t
        }

        val arSpeakerFloats = FloatArray(effect.arSpeakers.size * 6).also { arr ->
            effect.arSpeakers.forEachIndexed { idx, sp ->
                val base = idx * 6
                arr[base] = sp.x
                arr[base + 1] = sp.y
                arr[base + 2] = sp.z
                arr[base + 3] = sp.type.toFloat()
                arr[base + 4] = sp.freq.toFloat()
                arr[base + 5] = sp.volume
            }
        }

        session = KugouPcmBridge.createSession(
            sampleRate = processingRate,
            inputChannels = channels,
            procChannels = procChannels,
            eq10Handle = eq10Handle,
            eqGains = effect.eqGains ?: IntArray(0),
            surroundPreHandle = surroundPreHandle,
            surroundEnable = if (effect.surroundVal > 0f) 1 else 0,
            surroundVal = effect.surroundVal,
            volEnable = if (effect.surroundVolRatio > 1f) 1 else 0,
            volRatio = effect.surroundVolRatio,
            volMaxGain = effect.surroundVolMaxGain,
            bassHandle = bassHandle,
            dynamicBassEnable = if (effect.dynamicBass) 1 else 0,
            clearVoiceEnable = if (effect.clearVoice) 1 else 0,
            v4aHandle = v4aHandle,
            vpfCommands = preset.vpfCommands,
            viper3dHandle = viper3dHandle,
            surroundPost3dHandle = surroundPost3dHandle,
            atomsHandle = atomsHandle,
            atomsSpeakerMode = if (preset.speaker) 1 else 0,
            vinylHandle = vinylHandle,
            vinylStyle = -0.5f,
            vinylYear = 2010f,
            vinylDiscYear = 2010f,
            vinylRpm = 78f,
            isolateHandle = isolateHandle,
            arFactoryHandle = arFactoryHandle,
            arRoomSize = effect.arRoomSize,
            arSpeakers = arSpeakerFloats,
        )
        check(session != 0L) { "酷狗原版音效初始化失败" }
    }

    private fun create0Required(type: Int, data: ByteArray?): Long {
        val h = EffectInstanceCreator.createEffectInstance0(type, data)
        check(h != 0L) { "酷狗原版音效实例创建失败 ($type)" }
        return h
    }

    private fun createV4aRequired(): Long {
        val h = EffectInstanceCreator.createEffectInstance_viper4android(17, null)
        check(h != 0L) { "酷狗 ViPER 实例创建失败" }
        return h
    }

    private fun intLeBytes(value: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()

    private fun intPairLeBytes(first: Int, second: Int): ByteArray =
        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(first).putInt(second).array()

    private fun nativeBuffer(size: Int): ByteBuffer {
        if (scratch.capacity() < size) scratch = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder())
        scratch.clear()
        return scratch
    }

    private fun queueNative(input: ByteBuffer) {
        if (!input.hasRemaining()) return
        val buffer = nativeBuffer(input.remaining() + outputHeadroom)
        val count = KugouPcmBridge.process(session, input, input.position(), input.remaining(), buffer, buffer.capacity())
        check(count >= 0)
        input.position(input.limit())
        buffer.limit(count)
        outputResampler!!.queueInput(buffer)
    }

    private fun convertedOutput(output: ByteBuffer): Int {
        val ready = outputResampler!!.output
        check(ready.remaining() <= output.capacity()) { "Resampled Kugou output exceeds buffer" }
        val count = ready.remaining()
        output.put(ready)
        output.flip()
        return count
    }

    fun process(input: ByteBuffer, output: ByteBuffer): Int {
        val converter = inputResampler ?: return KugouPcmBridge.process(
            session, input, input.position(), input.remaining(), output, output.capacity()
        )
        converter.queueInput(input.duplicate().order(input.order()))
        queueNative(converter.output)
        return convertedOutput(output)
    }

    fun drain(output: ByteBuffer): Int {
        val converter = inputResampler ?: return KugouPcmBridge.drain(session, output, output.capacity())
        if (!inputEnded) {
            converter.queueEndOfStream()
            inputEnded = true
            queueNative(converter.output)
        }
        var count = convertedOutput(output)
        if (count > 0 || nativeEnded) return count
        do {
            val buffer = nativeBuffer(16384)
            count = KugouPcmBridge.drain(session, buffer, 16384)
            check(count >= 0)
            buffer.limit(count)
            if (count > 0) outputResampler!!.queueInput(buffer)
            else {
                nativeEnded = true
                outputResampler!!.queueEndOfStream()
            }
            output.clear()
            count = convertedOutput(output)
        } while (count == 0 && !nativeEnded)
        return count
    }

    override fun close() {
        inputResampler?.reset()
        outputResampler?.reset()
        if (session != 0L) {
            KugouPcmBridge.destroySession(session)
            session = 0L
        }
    }

    companion object {
        fun configure(context: Context) = KugouEngineLibraries.configure(context)
        fun available(): Boolean = KugouEngineLibraries.available()
        fun speakerVpfBytes(): ByteArray? = KugouEngineLibraries.speakerVpfBytes()
        suspend fun installFromApk(context: Context, uri: Uri) = KugouEngineLibraries.installFromApk(context, uri)
        suspend fun installFromInstalled(context: Context) = KugouEngineLibraries.installFromInstalled(context)
        suspend fun installFromRepository(
            context: Context,
            client: OkHttpClient,
            source: UpdateSource,
            onProgress: (received: Long, total: Long) -> Unit,
        ) = KugouEngineLibraries.installFromRepository(context, client, source, onProgress)
    }
}

@androidx.annotation.Keep
internal object KugouPcmBridge {
    external fun releaseRawHandle(handle: Long, isArFactory: Boolean)
    external fun createSession(
        sampleRate: Int,
        inputChannels: Int,
        procChannels: Int,
        eq10Handle: Long,
        eqGains: IntArray,
        surroundPreHandle: Long,
        surroundEnable: Int,
        surroundVal: Float,
        volEnable: Int,
        volRatio: Float,
        volMaxGain: Float,
        bassHandle: Long,
        dynamicBassEnable: Int,
        clearVoiceEnable: Int,
        v4aHandle: Long,
        vpfCommands: IntArray,
        viper3dHandle: Long,
        surroundPost3dHandle: Long,
        atomsHandle: Long,
        atomsSpeakerMode: Int,
        vinylHandle: Long,
        vinylStyle: Float,
        vinylYear: Float,
        vinylDiscYear: Float,
        vinylRpm: Float,
        isolateHandle: Long,
        arFactoryHandle: Long,
        arRoomSize: Int,
        arSpeakers: FloatArray,
    ): Long

    external fun destroySession(session: Long)
    external fun process(session: Long, input: ByteBuffer, offset: Int, length: Int, output: ByteBuffer, capacity: Int): Int
    external fun drain(session: Long, output: ByteBuffer, capacity: Int): Int
}
