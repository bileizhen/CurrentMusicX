package io.github.currencortex.music.core.media

import io.github.currencortex.music.data.effects.KugouSoundEffect
import io.github.currencortex.music.data.effects.KugouVpfParser
import io.github.currencortex.music.data.settings.KugouSoundEffectsSettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class KugouSoundEffectsState(
    val available: Boolean = false,
    val selectedId: String? = null,
    val selectedName: String? = null,
    val processing: Boolean = false,
    val speakerOutput: Boolean = false,
    val error: String? = null,
    val unavailableReason: String? = null,
)

/** Manages free official Kugou sound effects, persistence restoration, and speaker route adaptation. */
class KugouSoundEffectsController internal constructor(
    private val readSaved: suspend () -> String?,
    private val writeSaved: suspend (String?) -> Unit,
    private val speakerRoute: Flow<Boolean>,
    private val engineAvailable: StateFlow<Boolean>,
    private val vpfBytes: () -> ByteArray?,
    private val scope: CoroutineScope,
    private val beforeSelection: suspend () -> Unit,
) : java.io.Closeable {
    constructor(
        settings: KugouSoundEffectsSettingsRepository,
        speakerRoute: Flow<Boolean>,
        engineAvailable: StateFlow<Boolean>,
        vpfBytes: () -> ByteArray? = KugouNativeEngine::speakerVpfBytes,
        scope: CoroutineScope,
        beforeSelection: suspend () -> Unit,
    ) : this(
        readSaved = settings::snapshot,
        writeSaved = settings::set,
        speakerRoute = speakerRoute,
        engineAvailable = engineAvailable,
        vpfBytes = vpfBytes,
        scope = scope,
        beforeSelection = beforeSelection,
    )

    private val mutableSelection = MutableStateFlow<KugouOriginalPreset?>(null)
    val selection: StateFlow<KugouOriginalPreset?> = mutableSelection.asStateFlow()

    private val mutableState = MutableStateFlow(
        KugouSoundEffectsState(
            available = engineAvailable.value,
            unavailableReason = if (engineAvailable.value) null else "尚未下载兼容的酷狗原版音效引擎",
        )
    )
    val state: StateFlow<KugouSoundEffectsState> = mutableState.asStateFlow()

    private val persistence = Mutex()
    private var generation = 0L
    private var lastSavedGeneration = -1L
    private var activeEffect: KugouSoundEffect? = null
    private var currentSpeaker = false
    private var pending: Job? = null
    private var closed = false
    private var restoredOnce = false

    private val observer = scope.launch {
        combine(engineAvailable, speakerRoute.distinctUntilChanged()) { ready, speaker ->
            ready to speaker
        }.distinctUntilChanged().collect { (ready, speaker) ->
            if (closed) return@collect
            currentSpeaker = speaker
            if (!ready) {
                if (activeEffect != null) {
                    activeEffect = null
                    mutableSelection.value = null
                }
                mutableState.value = KugouSoundEffectsState(
                    available = false,
                    speakerOutput = speaker,
                    unavailableReason = "尚未下载兼容的酷狗原版音效引擎",
                )
                return@collect
            }
            mutableState.value = mutableState.value.copy(
                available = true,
                speakerOutput = speaker,
                unavailableReason = null,
            )
            if (!restoredOnce) {
                restoredOnce = true
                val token = generation
                val savedId = readSaved()
                val effect = KugouSoundEffect.byId(savedId)
                if (token == generation && !closed && effect != null && activeEffect == null) {
                    applyEffect(effect, restoring = true)
                }
            } else {
                val active = activeEffect
                if (active != null && (active.useSpeakerVpf || active.atomsSurround)) {
                    rebuildPresetForRoute(active, speaker)
                }
            }
        }
    }

    private suspend fun persist(effectId: String?, token: Long) = persistence.withLock {
        if (!closed && (token == generation || effectId == null && token >= lastSavedGeneration)) {
            writeSaved(effectId)
            lastSavedGeneration = token
        }
    }

    fun select(effect: KugouSoundEffect) {
        if (closed) return
        applyEffect(effect, restoring = false)
    }

    private fun applyEffect(effect: KugouSoundEffect, restoring: Boolean) {
        val token = ++generation
        pending?.cancel()
        pending = scope.launch {
            try {
                if (!engineAvailable.value) {
                    mutableState.value = mutableState.value.copy(
                        available = false,
                        error = "请先下载或导入酷狗原版音效引擎",
                        unavailableReason = "尚未下载兼容的酷狗原版音效引擎",
                    )
                    return@launch
                }
                val preset = buildPreset(effect, currentSpeaker)
                beforeSelection()
                if (token != generation || closed) return@launch
                if (!restoring) persist(effect.id, token)
                if (token != generation || closed) return@launch
                activeEffect = effect
                mutableSelection.value = preset
                mutableState.value = KugouSoundEffectsState(
                    available = true,
                    selectedId = effect.id,
                    selectedName = effect.displayName,
                    processing = false,
                    speakerOutput = currentSpeaker,
                    error = null,
                    unavailableReason = null,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (token == generation && !closed) {
                    mutableState.value = mutableState.value.copy(
                        error = failure.message?.take(160) ?: "酷狗音效加载失败，请重试",
                    )
                    if (restoring) persist(null, token)
                }
            }
        }
    }

    private fun buildPreset(effect: KugouSoundEffect, speaker: Boolean): KugouOriginalPreset {
        val commands = if (effect.useSpeakerVpf && speaker) {
            val bytes = vpfBytes() ?: throw IllegalStateException("酷狗外放配置文件校验失败，请重新下载音效包")
            KugouVpfParser.parseFreestyleCommands(bytes)
        } else {
            intArrayOf()
        }
        return KugouOriginalPreset(effect = effect, speaker = speaker, vpfCommands = commands)
    }

    private fun rebuildPresetForRoute(effect: KugouSoundEffect, speaker: Boolean) {
        try {
            val next = buildPreset(effect, speaker)
            if (next != mutableSelection.value) {
                mutableSelection.value = next
                mutableState.value = mutableState.value.copy(processing = false, speakerOutput = speaker, error = null)
            }
        } catch (failure: Exception) {
            reportFailure(failure.message?.take(160) ?: "酷狗外放音效切换失败，已恢复本机音效")
        }
    }

    fun clear() {
        if (closed) return
        val token = clearMemory()
        scope.launch { persist(null, token) }
    }

    private fun clearMemory(): Long {
        val token = ++generation
        pending?.cancel()
        pending = null
        activeEffect = null
        mutableSelection.value = null
        mutableState.value = KugouSoundEffectsState(
            available = engineAvailable.value,
            speakerOutput = currentSpeaker,
            unavailableReason = if (engineAvailable.value) null else "尚未下载兼容的酷狗原版音效引擎",
        )
        return token
    }

    fun reportProcessing(effectId: String) {
        if (closed || selection.value?.effect?.id != effectId) return
        mutableState.value = mutableState.value.copy(processing = true)
    }

    fun reportFailure(message: String) {
        if (closed) return
        clear()
        mutableState.value = mutableState.value.copy(error = message)
    }

    fun refreshAvailability() {
        if (closed) return
        val available = engineAvailable.value
        mutableState.value = mutableState.value.copy(
            available = available,
            unavailableReason = if (available) null else "尚未下载兼容的酷狗原版音效引擎",
            error = if (available && !mutableState.value.available) null else mutableState.value.error,
        )
    }

    override fun close() {
        if (closed) return
        clearMemory()
        closed = true
        observer.cancel()
    }
}
