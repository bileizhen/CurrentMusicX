package io.github.currencortex.music.core.media

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import com.kugou.common.player.kugouplayer.KGDTSLibIntf
import com.kugou.common.player.kugouplayer.ViPERCreativeCore
import com.kugou.common.player.kugouplayer.effect.EffectInstanceCreator
import io.github.currencortex.music.core.update.UpdateSource
import io.github.currencortex.music.data.effects.KugouCreativeCoreMaterial
import io.github.currencortex.music.data.effects.KugouSoundEffect
import okhttp3.OkHttpClient
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class KugouOriginalPreset(
    val id: String,
    val displayName: String,
    val privilege: Int = 0,
    val effect: KugouSoundEffect? = null,
    val speaker: Boolean = false,
    val vpfCommands: IntArray = intArrayOf(),
    val v4aIrsPath: String? = null,
    val creativeCore: KugouCreativeCoreMaterial? = null,
    val dtsMode: Int? = null,
    val dtsLicense: ByteArray? = null,
    val liyinPlusModelPath: String? = null,
    val liyinPlusMnnPath: String? = null,
    val liyinPlusSAudioPath: String? = null,
) {
    constructor(
        effect: KugouSoundEffect,
        speaker: Boolean,
        vpfCommands: IntArray = intArrayOf(),
    ) : this(
        id = effect.id,
        displayName = effect.displayName,
        privilege = effect.privilege,
        effect = effect,
        speaker = speaker,
        vpfCommands = vpfCommands,
    )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is KugouOriginalPreset) return false
        return id == other.id &&
            displayName == other.displayName &&
            privilege == other.privilege &&
            effect == other.effect &&
            speaker == other.speaker &&
            vpfCommands.contentEquals(other.vpfCommands) &&
            v4aIrsPath == other.v4aIrsPath &&
            creativeCore == other.creativeCore &&
            dtsMode == other.dtsMode &&
            dtsLicense.contentEqualsNullable(other.dtsLicense) &&
            liyinPlusModelPath == other.liyinPlusModelPath &&
            liyinPlusMnnPath == other.liyinPlusMnnPath &&
            liyinPlusSAudioPath == other.liyinPlusSAudioPath
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + displayName.hashCode()
        result = 31 * result + privilege
        result = 31 * result + (effect?.hashCode() ?: 0)
        result = 31 * result + speaker.hashCode()
        result = 31 * result + vpfCommands.contentHashCode()
        result = 31 * result + (v4aIrsPath?.hashCode() ?: 0)
        result = 31 * result + (creativeCore?.hashCode() ?: 0)
        result = 31 * result + (dtsMode ?: 0)
        result = 31 * result + (dtsLicense?.contentHashCode() ?: 0)
        result = 31 * result + (liyinPlusModelPath?.hashCode() ?: 0)
        result = 31 * result + (liyinPlusMnnPath?.hashCode() ?: 0)
        result = 31 * result + (liyinPlusSAudioPath?.hashCode() ?: 0)
        return result
    }
}

private fun ByteArray?.contentEqualsNullable(other: ByteArray?): Boolean = when {
    this == null && other == null -> true
    this != null && other != null -> this.contentEquals(other)
    else -> false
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
        val cc = preset.creativeCore
        val isDts = preset.dtsMode != null && preset.dtsLicense != null
        val isLiyinPlus = effect?.liyinPlus == true &&
            !preset.liyinPlusModelPath.isNullOrBlank() &&
            !preset.liyinPlusMnnPath.isNullOrBlank() &&
            !preset.liyinPlusSAudioPath.isNullOrBlank()
        val isBlackDiamond = effect?.blackDiamond == true
        val isVirtualizer = effect?.virtualizer == true
        val v4aActive = !isDts && !isLiyinPlus && cc == null &&
            (preset.vpfCommands.isNotEmpty() || !preset.v4aIrsPath.isNullOrBlank())

        fun snapAudioRate(rate: Int): Int = when {
            rate % 11025 == 0 -> 44100
            rate % 8000 == 0 -> 48000
            else -> 44100
        }

        val processingRate = when {
            effect?.viper3d == true -> 44100
            cc != null || isDts || isLiyinPlus || isBlackDiamond || isVirtualizer || v4aActive -> snapAudioRate(sampleRate)
            effect?.vinylLp == true -> maxOf(sampleRate, 44100)
            else -> sampleRate
        }
        val procChannels = if (
            v4aActive || isBlackDiamond || isVirtualizer || cc != null || isDts || isLiyinPlus ||
            effect?.viper3d == true || effect?.atomsSurround == true || effect?.isolateAncientry == true
        ) 2 else channels
        val maxBlockFrames = when {
            isLiyinPlus -> 16384
            v4aActive || isBlackDiamond || cc != null || isDts -> 4096
            effect?.atomsSurround == true || effect?.isolateAncientry == true || isVirtualizer -> 2048
            (effect?.arRoomSize ?: 0) > 0 -> 1024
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
        var virtualizerHandle = 0L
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
            KugouPcmBridge.releaseRawHandle(virtualizerHandle, false)
            KugouPcmBridge.releaseRawHandle(v4aHandle, false)
            KugouPcmBridge.releaseRawHandle(viper3dHandle, false)
            KugouPcmBridge.releaseRawHandle(surroundPost3dHandle, false)
            KugouPcmBridge.releaseRawHandle(atomsHandle, false)
            KugouPcmBridge.releaseRawHandle(vinylHandle, false)
            KugouPcmBridge.releaseRawHandle(isolateHandle, false)
            KugouPcmBridge.releaseRawHandle(arFactoryHandle, true)
        }

        val ccInterfacePtr = if (cc != null) {
            ViPERCreativeCore.nativeGetInterface().also { ptr ->
                check(ptr != 0L) { "ViPERCreativeCore 原生接口未就绪" }
            }
        } else 0L

        val dtsInterfacePtr = if (isDts) {
            check(KugouEngineLibraries.dtsAvailable()) { "DTS 原生引擎尚未下载" }
            KGDTSLibIntf.nativeGetInterface().also { ptr ->
                check(ptr != 0L) { "DTS 原生接口未就绪" }
            }
        } else 0L

        val liyinPlusInterfacePtr = if (isLiyinPlus) {
            EffectInstanceCreator.createEffectInstance0(LIYIN_PLUS_TYPE, null).also { ptr ->
                check(ptr != 0L) { "3D 丽音 Plus 原生接口未就绪" }
            }
        } else 0L

        try {
            if (!isDts && !isLiyinPlus && cc == null) {
                if (effect?.eqGains != null) {
                    eq10Handle = create0Required(31, intLeBytes(processingRate))
                }
                if ((effect?.surroundVal ?: 0f) > 0f || (effect?.surroundVolRatio ?: 1f) > 1f || isVirtualizer) {
                    surroundPreHandle = create0Required(2, null)
                }
                if (effect?.dynamicBass == true || effect?.clearVoice == true) {
                    bassHandle = create0Required(1, null)
                }
                if (isVirtualizer) {
                    virtualizerHandle = create0Required(16, null)
                }
                if (v4aActive) {
                    v4aHandle = createV4aRequired()
                }
                if (effect?.viper3d == true) {
                    viper3dHandle = create0Required(15, null)
                    surroundPost3dHandle = create0Required(2, null)
                }
                if (effect?.atomsSurround == true) {
                    atomsHandle = create0Required(18, intPairLeBytes(processingRate, 2048))
                }
                if (effect?.vinylLp == true || isBlackDiamond) {
                    vinylHandle = create0Required(21, null)
                }
                if (effect?.isolateAncientry == true) {
                    isolateHandle = create0Required(24, intLeBytes(1))
                }
                if ((effect?.arRoomSize ?: 0) > 0 && effect?.arSpeakers?.isNotEmpty() == true) {
                    arFactoryHandle = create0Required(25, null)
                }
            }
        } catch (t: Throwable) {
            releaseUnowned()
            throw t
        }

        val speakersList = effect?.arSpeakers.orEmpty()
        val arSpeakerFloats = FloatArray(speakersList.size * 6).also { arr ->
            speakersList.forEachIndexed { idx, sp ->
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
            eqGains = effect?.eqGains ?: IntArray(0),
            surroundPreHandle = surroundPreHandle,
            surroundEnable = if ((effect?.surroundVal ?: 0f) > 0f) 1 else 0,
            surroundVal = effect?.surroundVal ?: 0f,
            volEnable = if ((effect?.surroundVolRatio ?: 1f) > 1f || isVirtualizer) 1 else 0,
            volRatio = if (isVirtualizer) 2.0f else (effect?.surroundVolRatio ?: 1f),
            volMaxGain = if (isVirtualizer) 8.0f else (effect?.surroundVolMaxGain ?: 8f),
            bassHandle = bassHandle,
            dynamicBassEnable = if (effect?.dynamicBass == true) 1 else 0,
            clearVoiceEnable = if (effect?.clearVoice == true) 1 else 0,
            virtualizerHandle = virtualizerHandle,
            v4aHandle = v4aHandle,
            vpfCommands = preset.vpfCommands,
            v4aIrsPath = preset.v4aIrsPath,
            viper3dHandle = viper3dHandle,
            surroundPost3dHandle = surroundPost3dHandle,
            atomsHandle = atomsHandle,
            atomsSpeakerMode = if (preset.speaker) 1 else 0,
            vinylHandle = vinylHandle,
            vinylStyle = if (isBlackDiamond) { if (preset.speaker) -0.3f else 0f } else -0.5f,
            vinylYear = if (isBlackDiamond) { if (preset.speaker) 2010f else 2000f } else 2010f,
            vinylDiscYear = 2010f,
            vinylRpm = 78f,
            isolateHandle = isolateHandle,
            arFactoryHandle = arFactoryHandle,
            arRoomSize = effect?.arRoomSize ?: 0,
            arSpeakers = arSpeakerFloats,
            ccInterfacePtr = ccInterfacePtr,
            ccCoreVersionPacked = cc?.coreVersionPacked ?: 0,
            ccCode = cc?.code,
            ccPipeMain = cc?.pipeMain,
            dtsInterfacePtr = dtsInterfacePtr,
            dtsMode = preset.dtsMode ?: -1,
            dtsLicense = preset.dtsLicense,
            liyinPlusInterfacePtr = liyinPlusInterfacePtr,
            liyinPlusModelPath = preset.liyinPlusModelPath,
            liyinPlusMnnPath = preset.liyinPlusMnnPath,
            liyinPlusSAudioPath = preset.liyinPlusSAudioPath,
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
        private const val LIYIN_PLUS_TYPE = 0x336c7970
        const val UI_SVIP_BADGE = KugouEngineLibraries.UI_SVIP_BADGE_NAME
        const val UI_VIP_BADGE = KugouEngineLibraries.UI_VIP_BADGE_NAME
        const val UI_DTS_BADGE = KugouEngineLibraries.UI_DTS_BADGE_NAME
        const val UI_CARD_DOTS_BG = KugouEngineLibraries.UI_CARD_DOTS_BG_NAME
        const val UI_PANEL_BG = KugouEngineLibraries.UI_PANEL_BG_NAME
        const val UI_DEFAULT_ICON = KugouEngineLibraries.UI_DEFAULT_ICON_NAME

        fun configure(context: Context) = KugouEngineLibraries.configure(context)
        fun available(): Boolean = KugouEngineLibraries.available()
        fun speakerVpfBytes(): ByteArray? = KugouEngineLibraries.speakerVpfBytes()
        fun spatial3dLowerVpfBytes(): ByteArray? = KugouEngineLibraries.spatial3dLowerVpfBytes()
        fun blackDiamondIrsFile(speaker: Boolean): File? = KugouEngineLibraries.blackDiamondIrsFile(speaker)
        fun uiAssetFile(name: String): File? = KugouEngineLibraries.uiAssetFile(name)
        fun dtsAvailable(): Boolean = KugouEngineLibraries.dtsAvailable()
        fun dtsLicenseBytes(): ByteArray? = KugouEngineLibraries.dtsLicenseBytes()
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
        virtualizerHandle: Long,
        v4aHandle: Long,
        vpfCommands: IntArray,
        v4aIrsPath: String?,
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
        ccInterfacePtr: Long,
        ccCoreVersionPacked: Int,
        ccCode: ByteArray?,
        ccPipeMain: ByteArray?,
        dtsInterfacePtr: Long,
        dtsMode: Int,
        dtsLicense: ByteArray?,
        liyinPlusInterfacePtr: Long,
        liyinPlusModelPath: String?,
        liyinPlusMnnPath: String?,
        liyinPlusSAudioPath: String?,
    ): Long

    external fun destroySession(session: Long)
    external fun process(session: Long, input: ByteBuffer, offset: Int, length: Int, output: ByteBuffer, capacity: Int): Int
    external fun drain(session: Long, output: ByteBuffer, capacity: Int): Int
}
