package io.github.currencortex.music.core.media

import io.github.currencortex.music.data.effects.KugouEffectChoice
import io.github.currencortex.music.data.effects.KugouEffectEntitlement
import io.github.currencortex.music.data.effects.KugouOnlineSoundEffect
import io.github.currencortex.music.data.effects.KugouSoundEffect
import io.github.currencortex.music.data.effects.KugouSoundEffectsRepository
import io.github.currencortex.music.data.kugou.KugouMusicRepository
import io.github.currencortex.music.data.settings.KugouSoundEffectsSettingsRepository
import io.github.currencortex.music.data.settings.SavedKugouSoundEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class KugouSoundEffectsState(
    val available: Boolean = false,
    val selectedId: String? = null,
    val selectedName: String? = null,
    val selectedPrivilege: Int = 0,
    val requestedId: String? = null,
    val requestedName: String? = null,
    val loading: Boolean = false,
    val permissionPending: Boolean = false,
    val restoring: Boolean = false,
    val processing: Boolean = false,
    val speakerOutput: Boolean = false,
    val loggedIn: Boolean = false,
    val error: String? = null,
    val unavailableReason: String? = null,
)

/** Account identity used to scope saved paid Kugou effects. */
data class KugouEffectsAccount(val ownerKey: String = ANONYMOUS, val loggedIn: Boolean = false) {
    companion object {
        const val ANONYMOUS = "anonymous"
        fun of(loggedIn: Boolean, userId: Long) =
            if (loggedIn && userId > 0) KugouEffectsAccount("kugou:$userId", true) else KugouEffectsAccount()
    }
}

private const val ENGINE_MISSING = "尚未下载兼容的酷狗原版音效引擎"
private const val RESTORE_INCOMPLETE = "上次的酷狗音效未能恢复，请检查网络；下次启动会再次尝试"

/**
 * Manages official Kugou sound effects (free, VIP, SVIP, DTS and cloud presets).
 * Paid effects are only enabled after a live server-side entitlement check against the user's own
 * Kugou account; saved choices are scoped to that account and cleared on logout, switch or expiry.
 * A restore that could not finish (offline, server error) keeps the saved choice for the next launch.
 */
class KugouSoundEffectsController internal constructor(
    accounts: Flow<KugouEffectsAccount>,
    private val readSaved: suspend () -> SavedKugouSoundEffect?,
    private val writeSaved: suspend (SavedKugouSoundEffect?) -> Unit,
    speakerRoute: Flow<Boolean>,
    private val engineAvailable: StateFlow<Boolean>,
    private val verifyEntitlement: suspend (Int) -> KugouEffectEntitlement,
    private val prepare: suspend (KugouEffectChoice, Boolean) -> KugouOriginalPreset,
    private val resolveSaved: suspend (SavedKugouSoundEffect) -> KugouEffectChoice? = { saved ->
        KugouSoundEffect.byId(saved.effectId)?.let(KugouEffectChoice::BuiltIn)
    },
    private val now: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope,
    private val beforeSelection: suspend () -> Unit,
) : java.io.Closeable {
    internal constructor(
        kugou: KugouMusicRepository,
        settings: KugouSoundEffectsSettingsRepository,
        repository: KugouSoundEffectsRepository,
        speakerRoute: Flow<Boolean>,
        engineAvailable: StateFlow<Boolean>,
        scope: CoroutineScope,
        beforeSelection: suspend () -> Unit,
    ) : this(
        accounts = kugou.state.map { KugouEffectsAccount.of(it.loggedIn, it.userId) },
        readSaved = settings::snapshot,
        writeSaved = settings::set,
        speakerRoute = speakerRoute,
        engineAvailable = engineAvailable,
        verifyEntitlement = repository::verifyEntitlement,
        prepare = repository::prepareChoice,
        resolveSaved = repository::resolveSaved,
        scope = scope,
        beforeSelection = beforeSelection,
    )

    private val mutableSelection = MutableStateFlow<KugouOriginalPreset?>(null)
    val selection: StateFlow<KugouOriginalPreset?> = mutableSelection.asStateFlow()

    private val mutableState = MutableStateFlow(
        KugouSoundEffectsState(
            available = engineAvailable.value,
            unavailableReason = if (engineAvailable.value) null else ENGINE_MISSING,
        )
    )
    val state: StateFlow<KugouSoundEffectsState> = mutableState.asStateFlow()

    private val persistence = Mutex()
    private var generation = 0L
    private var activeToken = 0L
    private var routeGeneration = 0L
    private var lastSavedGeneration = -1L
    private var activeChoice: KugouEffectChoice? = null
    private var currentSpeaker = false
    private var account: KugouEffectsAccount? = null
    private var pending: Job? = null
    private var routeJob: Job? = null
    private var restoreJob: Job? = null
    private var expiry: Job? = null
    private var closed = false
    private var restoredOnce = false

    private val observer = scope.launch {
        combine(
            engineAvailable,
            speakerRoute.distinctUntilChanged(),
            accounts.distinctUntilChanged(),
        ) { ready, speaker, owner -> Triple(ready, speaker, owner) }
            .distinctUntilChanged()
            .collect { (ready, speaker, owner) -> onEnvironment(ready, speaker, owner) }
    }

    private suspend fun onEnvironment(ready: Boolean, speaker: Boolean, owner: KugouEffectsAccount) {
        if (closed) return
        val previousOwner = account
        val speakerChanged = speaker != currentSpeaker
        account = owner
        currentSpeaker = speaker
        if (!ready) {
            if (restoreJob?.isActive == true) {
                restoreJob?.cancel()
                restoreJob = null
                restoredOnce = false
            }
            if (activeChoice != null || pending?.isActive == true || routeJob?.isActive == true) {
                ++generation
                ++routeGeneration
                pending?.cancel(); pending = null
                routeJob?.cancel(); routeJob = null
                expiry?.cancel(); expiry = null
                activeChoice = null
                activeToken = 0L
                requestedPrivilege = 0
                mutableSelection.value = null
            }
            mutableState.value = KugouSoundEffectsState(
                available = false,
                speakerOutput = speaker,
                loggedIn = owner.loggedIn,
                unavailableReason = ENGINE_MISSING,
            )
            if (previousOwner != null && previousOwner.ownerKey != owner.ownerKey) {
                clearForeignSaved(owner.ownerKey, generation)
            }
            return
        }
        mutableState.value = mutableState.value.copy(
            available = true,
            speakerOutput = speaker,
            loggedIn = owner.loggedIn,
            unavailableReason = null,
        )

        if (previousOwner != null && previousOwner.ownerKey != owner.ownerKey) {
            val activePaid = (activeChoice?.privilege ?: 0) > 0
            val requestedPaid = pending?.isActive == true && (requestedPrivilege > 0)
            val message = if (owner.loggedIn) "酷狗账号已切换，会员音效已关闭" else "已退出酷狗账号，会员音效已关闭"
            if (requestedPaid || (activePaid && pending?.isActive != true)) {
                val token = clearMemory()
                mutableState.value = mutableState.value.copy(error = message)
                persist(null, token)
                return
            } else if (activePaid) {
                val clearedActiveToken = activeToken
                clearActiveOnly(message)
                persist(null, clearedActiveToken)
            } else {
                val preToken = generation
                val cleared = clearForeignSaved(owner.ownerKey, preToken)
                if (cleared && preToken == generation && activeChoice == null && pending?.isActive != true) {
                    clearMemory()
                }
            }
        }

        if (!restoredOnce) {
            restoredOnce = true
            val token = generation
            restoreJob?.cancel()
            restoreJob = scope.launch {
                val saved = readSaved() ?: return@launch
                if (token != generation || closed || activeChoice != null || !engineAvailable.value) return@launch
                val choice = try {
                    resolveSaved(saved)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (token == generation && !closed && activeChoice == null && engineAvailable.value) {
                        val currentOwner = account ?: owner
                        if (isForeignAccountScoped(saved, currentOwner.ownerKey)) {
                            persist(null, token)
                        } else {
                            mutableState.value = mutableState.value.copy(error = RESTORE_INCOMPLETE)
                        }
                    }
                    return@launch
                }
                if (token != generation || closed || activeChoice != null || !engineAvailable.value) return@launch
                val currentOwner = account ?: owner
                if (choice == null || (choice.privilege > 0 && saved.ownerKey != currentOwner.ownerKey)) {
                    persist(null, token)
                    return@launch
                }
                apply(choice, restoring = true)
            }
            return
        }

        if (speakerChanged) {
            val active = activeChoice
            if (active != null && active.dependsOnRoute()) rebuildForRoute(active, speaker)
        }
    }

    private var requestedPrivilege = 0

    private suspend fun persist(saved: SavedKugouSoundEffect?, token: Long) = persistence.withLock {
        if (!closed && (token == generation || saved == null && token >= lastSavedGeneration)) {
            writeSaved(saved)
            lastSavedGeneration = token
        }
    }

    private suspend fun markRestoredGeneration(token: Long) = persistence.withLock {
        if (!closed && token > lastSavedGeneration) {
            lastSavedGeneration = token
        }
    }

    private fun isForeignAccountScoped(saved: SavedKugouSoundEffect, ownerKey: String): Boolean {
        val builtin = KugouSoundEffect.byId(saved.effectId)
        return (builtin == null || builtin.privilege > 0) && saved.ownerKey != ownerKey
    }

    private suspend fun clearForeignSaved(ownerKey: String, token: Long): Boolean = persistence.withLock {
        if (closed || token < lastSavedGeneration) return@withLock false
        val saved = readSaved() ?: return@withLock false
        if (!isForeignAccountScoped(saved, ownerKey)) return@withLock false
        if (activeChoice?.id == saved.effectId && (activeChoice?.privilege ?: 0) == 0) return@withLock false
        if (pending?.isActive == true && requestedPrivilege == 0 && mutableState.value.requestedId == saved.effectId) {
            return@withLock false
        }
        writeSaved(null)
        if (token > lastSavedGeneration) lastSavedGeneration = token
        true
    }

    fun select(effect: KugouSoundEffect) = select(KugouEffectChoice.BuiltIn(effect))

    fun selectOnline(effect: KugouOnlineSoundEffect) = select(KugouEffectChoice.Online(effect))

    internal fun select(choice: KugouEffectChoice) {
        if (closed) return
        apply(choice, restoring = false)
    }

    private fun apply(choice: KugouEffectChoice, restoring: Boolean) {
        val token = ++generation
        restoreJob?.cancel()
        restoreJob = null
        pending?.cancel()
        requestedPrivilege = choice.privilege
        mutableState.value = mutableState.value.copy(
            requestedId = choice.id,
            requestedName = choice.displayName,
            loading = true,
            permissionPending = choice.privilege > 0,
            restoring = restoring,
            error = null,
        )
        pending = scope.launch {
            try {
                if (!engineAvailable.value) {
                    fail(token, "请先下载或导入酷狗原版音效引擎", restoring)
                    return@launch
                }
                val owner = account ?: KugouEffectsAccount()
                var expiresAt: Long? = null
                if (choice.privilege > 0) {
                    val entitlement = verifyEntitlement(choice.privilege)
                    if (token != generation || closed) return@launch
                    if (!entitlement.allowed) {
                        fail(token, entitlement.message ?: "当前酷狗账号没有该音效的使用权益",
                            forgetSaved = restoring && !entitlement.unverified)
                        return@launch
                    }
                    if (account?.ownerKey != owner.ownerKey) {
                        fail(token, "酷狗账号已变化，请重新选择音效", restoring)
                        return@launch
                    }
                    expiresAt = entitlement.expiresAtMs
                    mutableState.value = mutableState.value.copy(permissionPending = false)
                }
                var preparedSpeaker = currentSpeaker
                var preset = prepare(choice, preparedSpeaker)
                if (token != generation || closed) return@launch
                while (choice.dependsOnRoute() && preparedSpeaker != currentSpeaker) {
                    preparedSpeaker = currentSpeaker
                    preset = prepare(choice, preparedSpeaker)
                    if (token != generation || closed) return@launch
                }
                beforeSelection()
                if (token != generation || closed) return@launch
                if (!restoring) {
                    persist(SavedKugouSoundEffect(choice.id, choice.displayName, owner.ownerKey), token)
                } else {
                    markRestoredGeneration(token)
                }
                if (token != generation || closed) return@launch
                ++routeGeneration
                routeJob?.cancel()
                routeJob = null
                activeChoice = choice
                activeToken = token
                requestedPrivilege = 0
                mutableSelection.value = preset
                mutableState.value = mutableState.value.copy(
                    available = true,
                    selectedId = choice.id,
                    selectedName = choice.displayName,
                    selectedPrivilege = choice.privilege,
                    requestedId = null,
                    requestedName = null,
                    loading = false,
                    permissionPending = false,
                    restoring = false,
                    processing = false,
                    speakerOutput = currentSpeaker,
                    error = null,
                    unavailableReason = null,
                )
                watchExpiry(token, expiresAt)
                if (choice.dependsOnRoute() && preparedSpeaker != currentSpeaker) {
                    rebuildForRoute(choice, currentSpeaker)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                fail(token, failure.message?.take(160) ?: "酷狗音效加载失败，请重试", forgetSaved = false)
            }
        }
    }

    private suspend fun fail(token: Long, message: String, forgetSaved: Boolean) {
        if (token != generation || closed) return
        requestedPrivilege = 0
        mutableState.value = mutableState.value.copy(
            requestedId = null,
            requestedName = null,
            loading = false,
            permissionPending = false,
            restoring = false,
            error = message,
        )
        if (forgetSaved) persist(null, token)
    }

    private fun watchExpiry(expectedActiveToken: Long, expiresAt: Long?) {
        expiry?.cancel()
        expiry = null
        if (expiresAt == null) return
        expiry = scope.launch {
            val wait = expiresAt - now()
            if (wait > 0) delay(wait)
            if (expectedActiveToken != activeToken || activeChoice == null || closed) return@launch
            val message = "酷狗会员已到期，会员音效已关闭"
            if (pending?.isActive == true) {
                clearActiveOnly(message)
                persist(null, expectedActiveToken)
            } else {
                val clearedToken = clearMemory()
                mutableState.value = mutableState.value.copy(error = message)
                persist(null, clearedToken)
            }
        }
    }

    private fun KugouEffectChoice.dependsOnRoute(): Boolean = when (this) {
        is KugouEffectChoice.BuiltIn -> effect.useSpeakerVpf || effect.atomsSurround || effect.blackDiamond ||
            effect.creativeCoreFallbackVpf != null
        is KugouEffectChoice.Online -> effect.vpfUrl != null || effect.vpfFallbackUrl != null
    }

    private fun rebuildForRoute(choice: KugouEffectChoice, speaker: Boolean) {
        val expectedActiveToken = activeToken
        val routeToken = ++routeGeneration
        routeJob?.cancel()
        routeJob = scope.launch {
            try {
                val next = prepare(choice, speaker)
                if (closed || routeToken != routeGeneration || activeToken != expectedActiveToken ||
                    activeChoice != choice || currentSpeaker != speaker
                ) {
                    return@launch
                }
                if (next != mutableSelection.value) {
                    mutableSelection.value = next
                    mutableState.value = mutableState.value.copy(processing = false, speakerOutput = speaker)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (!closed && routeToken == routeGeneration && activeToken == expectedActiveToken && activeChoice == choice) {
                    val message = failure.message?.take(160) ?: "酷狗音效切换输出设备失败，已恢复本机音效"
                    if (pending?.isActive == true) {
                        clearActiveOnly(message)
                        persist(null, expectedActiveToken)
                    } else {
                        reportFailure(message)
                    }
                }
            }
        }
    }

    private fun clearActiveOnly(errorMessage: String) {
        ++routeGeneration
        routeJob?.cancel()
        routeJob = null
        expiry?.cancel()
        expiry = null
        activeChoice = null
        activeToken = 0L
        mutableSelection.value = null
        mutableState.value = mutableState.value.copy(
            selectedId = null,
            selectedName = null,
            selectedPrivilege = 0,
            processing = false,
            error = errorMessage,
        )
    }

    fun clear() {
        if (closed) return
        val token = clearMemory()
        scope.launch { persist(null, token) }
    }

    private fun clearMemory(): Long {
        val token = ++generation
        ++routeGeneration
        restoreJob?.cancel()
        restoreJob = null
        pending?.cancel()
        pending = null
        routeJob?.cancel()
        routeJob = null
        expiry?.cancel()
        expiry = null
        activeChoice = null
        activeToken = 0L
        requestedPrivilege = 0
        mutableSelection.value = null
        mutableState.value = KugouSoundEffectsState(
            available = engineAvailable.value,
            speakerOutput = currentSpeaker,
            loggedIn = account?.loggedIn == true,
            unavailableReason = if (engineAvailable.value) null else ENGINE_MISSING,
        )
        return token
    }

    fun reportProcessing(presetId: String) {
        if (closed || selection.value?.id != presetId) return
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
            unavailableReason = if (available) null else ENGINE_MISSING,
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
