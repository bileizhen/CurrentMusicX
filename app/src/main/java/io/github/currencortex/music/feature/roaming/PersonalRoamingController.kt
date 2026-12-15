package io.github.currencortex.music.feature.roaming

import io.github.currencortex.music.core.media.*
import io.github.currencortex.music.core.netease.NeteaseSessionStore
import io.github.currencortex.music.core.network.*
import io.github.currencortex.music.data.roaming.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

data class RoamingSessionState(val loggedIn: Boolean = false, val stale: Boolean = false,
    val revision: Long = 0, val ownerId: Long = 0)

interface RoamingSessionStore {
    val ready: CompletableDeferred<Unit>
    val state: Flow<RoamingSessionState>
    val snapshot: RoamingSessionState
}

class NeteaseRoamingSessionStore(private val store: NeteaseSessionStore) : RoamingSessionStore {
    override val ready = store.ready
    override val state = store.state.map { RoamingSessionState(it.loggedIn, it.stale, it.revision, it.profile?.uid ?: 0) }
    override val snapshot get() = store.state.value.let { RoamingSessionState(it.loggedIn, it.stale, it.revision, it.profile?.uid ?: 0) }
}

class QqMusicRoamingSessionStore(private val store: StateFlow<io.github.currencortex.music.data.qqmusic.QqAccountState>) : RoamingSessionStore {
    override val ready = CompletableDeferred<Unit>().apply { complete(Unit) }
    override val state = store.map { RoamingSessionState(it.loggedIn, false, it.revision, it.uin.toLongOrNull() ?: 0) }
    override val snapshot get() = store.value.let { RoamingSessionState(it.loggedIn, false, it.revision, it.uin.toLongOrNull() ?: 0) }
}

class KugouRoamingSessionStore(private val store: StateFlow<io.github.currencortex.music.data.kugou.KugouAccountState>) : RoamingSessionStore {
    override val ready = CompletableDeferred<Unit>().apply { complete(Unit) }
    override val state = store.map { RoamingSessionState(loggedIn = true, stale = false, revision = it.revision, ownerId = it.userId) }
    override val snapshot get() = store.value.let { RoamingSessionState(loggedIn = true, stale = false, revision = it.revision, ownerId = it.userId) }
}

class QishuiRoamingSessionStore(private val store: StateFlow<io.github.currencortex.music.data.qishui.QishuiAccountState>) : RoamingSessionStore {
    override val ready = CompletableDeferred<Unit>().apply { complete(Unit) }
    override val state = store.map {
        RoamingSessionState(it.hasAccountSession, false, it.revision,
            io.github.currencortex.music.data.qishui.QishuiParsing.localId(it.effectiveUserId.takeIf(String::isNotBlank) ?: "guest"))
    }
    override val snapshot get() = store.value.let {
        RoamingSessionState(it.hasAccountSession, false, it.revision,
            io.github.currencortex.music.data.qishui.QishuiParsing.localId(it.effectiveUserId.takeIf(String::isNotBlank) ?: "guest"))
    }
}

class BiliRoamingSessionStore(private val store: io.github.currencortex.music.core.alt.BiliSessionStore) : RoamingSessionStore {
    override val ready = CompletableDeferred(Unit)
    override val state = store.revision.map { snapshot }
    override val snapshot get() = RoamingSessionState(store.loggedIn, false, store.revision.value, store.profile?.mid ?: 0L)
}

class RoamingShortcut(val key: String)

data class RoamingState(val catalog: RoamingCatalog = RoamingCatalog.fallback, val catalogLoading: Boolean = false,
    val catalogError: String? = null, val choice: RoamingChoice = RoamingCatalog.fallback.modes.first(),
    val settings: RoamingSettings = RoamingSettings(), val active: Boolean = false,
    val loading: Boolean = false, val error: String? = null, val waiting: Boolean = false, val ready: Boolean = false,
    val shortcut: RoamingShortcut? = null) {
    val pendingChoice: RoamingChoice? get() = shortcut?.let { target -> catalog.choices.find { it.key == target.key } }
}

internal fun RoamingState.withCatalog(catalog: RoamingCatalog): RoamingState {
    return copy(catalog = catalog,
        choice = if (active) catalog.choices.find { it.key == choice.key } ?: choice
            else catalog.choices.find { it.key == settings.selection } ?: catalog.modes.firstOrNull() ?: choice)
}

/** Application-scoped station: leaving its page keeps music playing, leaving the station restores the old queue. */
interface RoamingRepository {
    suspend fun catalog(): RoamingCatalog
    suspend fun songs(choice: RoamingChoice, excluded: List<Long> = emptyList()): List<io.github.currencortex.music.data.song.Song>
}

class PersonalRoamingRepositoryAdapter(private val repository: PersonalRoamingRepository) : RoamingRepository {
    override suspend fun catalog() = repository.catalog()
    override suspend fun songs(choice: RoamingChoice, excluded: List<Long>) = repository.songs(choice, excluded)
}

class PersonalRoamingController(private val repository: RoamingRepository,
    internal val sessions: RoamingSessionStore, private val player: PlayerController,
    private val preferences: RoamingPreferences, private val scope: CoroutineScope,
    private val sourceIdentity: StateFlow<String>, initialCatalog: RoamingCatalog = RoamingCatalog.fallback,
    private val followOwnerInsteadOfTicket: Boolean = false) {
    val state = MutableStateFlow(RoamingState(catalog = initialCatalog,
        choice = initialCatalog.modes.firstOrNull { it.key == "DEFAULT" } ?: initialCatalog.modes.first()))
    private var generation = 0L
    private val startTokens = RoamingStartToken()
    private var job: Job? = null
    private var pendingStart: Job? = null
    private var catalogJob: Job? = null
    private var directJob: Job? = null
    private var station: String? = null
    private var original: QueueSnapshot? = null
    private var waitingRevision: Long? = null
    private var failedChoice: RoamingChoice? = null
    private val seen = LinkedHashSet<Long>()
    init {
        scope.launch {
            sessions.ready.await()
            combine(sessions.state.map { if (followOwnerInsteadOfTicket) it.ownerId else it.revision }.distinctUntilChanged(), sourceIdentity) { revision, source -> revision to source }
                .collectLatest {
                    stop(restore = false)
                    state.update { it.copy(ready = false, shortcut = null) }
                    val uid = sessions.snapshot.ownerId
                    val saved = preferences.load(uid)
                    val choice = state.value.catalog.choices.find { it.key == saved.selection } ?: initialCatalog.modes.firstOrNull { it.key == "DEFAULT" } ?: initialCatalog.modes.first()
                    state.value = state.value.copy(settings = saved, choice = choice, error = null, ready = true)
                }
        }
        scope.launch {
            combine(player.queue.state.map { Triple(it.radioSession, it.current?.id, it.songs.size - it.index - 1) }.distinctUntilChanged(),
                player.state.map { it.mode }.distinctUntilChanged()) { queue, mode -> queue to mode }.collect { (queue, mode) ->
                val current = station ?: return@collect
                if (queue.first != current || mode != PlayerMode.LOCAL) { stop(restore = false); return@collect }
                if (queue.third <= PREFETCH_REMAINING && state.value.settings.preload &&
                    !state.value.loading && state.value.error == null) refill()
            }
        }
    }
    /** Only the controller that started the current radio queue may answer its boundary. */
    internal fun ownsRadio(session: String?): Boolean = station != null && station == session
    internal var inheritedRadioQueue: (String?) -> QueueSnapshot? = { null }
    internal fun queueBeforeRadio(session: String?): QueueSnapshot? = original.takeIf { ownsRadio(session) }
    fun loadCatalog() {
        if (catalogJob?.isActive == true) return
        catalogJob = scope.launch {
            val revision = sessions.snapshot.revision
            state.update { it.copy(catalogLoading = true, catalogError = null) }
            val result = appResult { repository.catalog() }
            if (revision != sessions.snapshot.revision) {
                state.update { it.copy(catalogLoading = false) }; return@launch
            }
            when (result) {
                is AppResult.Success -> {
                    state.update { it.withCatalog(result.value) }
                }
                is AppResult.Failure -> state.update { it.copy(catalogError = result.message) }
            }
            state.update { it.copy(catalogLoading = false) }
        }
    }
    fun requestChoice(code: String, scene: Boolean = false) {
        state.update { it.copy(shortcut = RoamingShortcut(if (scene) "scene:$code" else code)) }
        if (state.value.catalogLoading) return
        loadCatalog()
    }
    internal fun dismissShortcut(target: RoamingShortcut?) {
        if (target != null) state.update { if (it.shortcut === target) it.copy(shortcut = null) else it }
    }

    internal suspend fun awaitReady(): RoamingState {
        sessions.ready.await()
        return state.first { it.ready }
    }

    /** Invalidates a start that has not reached the player yet, e.g. when another roaming entry takes over. */
    fun cancelPendingDirect() {
        directJob?.cancel()
        directJob = null
        startTokens.invalidate()
        val pending = pendingStart
        pendingStart = null
        // The canceled start still owns `loading`. Left set, it stops the active station's queue collector
        // and boundary handler from refilling, so playback would end when the queue ran out.
        if (pending?.isActive == true || !state.value.active) releaseLoading()
    }

    /** Gives the active station its `loading` slot back and resumes a boundary that waited through a start. */
    private fun releaseLoading() {
        state.update { it.copy(loading = false) }
        if (state.value.active && state.value.waiting && ownsRadio(player.queue.state.value.radioSession)) refill()
    }

    /** Starts the remembered (or explicitly requested) choice directly without opening the picker first. */
    fun startDirect(code: String? = null, scene: Boolean = false, onError: (String?) -> Unit = {}) {
        val requestedKey = code?.let { if (scene) "scene:$it" else it }
        cancelPendingDirect()
        directJob = scope.launch {
            val readyState = awaitReady()
            if (player.state.value.mode != PlayerMode.LOCAL) {
                val message = "请先退出一起听，再开启私人漫游"
                state.update { it.copy(error = message) }
                onError(message)
                return@launch
            }
            val desiredKey = requestedKey ?: readyState.settings.selection
            var target = state.value.catalog.choices.find { it.key == desiredKey }
            if (target == null) {
                loadCatalog()
                catalogJob?.join()
                target = state.value.catalog.choices.find { it.key == desiredKey }
            }
            if (target == null && requestedKey == null && state.value.catalogError == null) {
                target = state.value.catalog.modes.firstOrNull { it.key == "DEFAULT" }
                    ?: state.value.catalog.modes.firstOrNull()
            }
            if (target == null) {
                state.update { it.copy(shortcut = RoamingShortcut(desiredKey)) }
                onError(state.value.catalogError)
                return@launch
            }
            if (state.value.active && state.value.choice.key == target.key && state.value.error == null) {
                dismissShortcut(state.value.shortcut)
                return@launch
            }
            val started = launchStart(target)
            started?.join()
            if (state.value.error != null) onError(state.value.error)
        }
    }

    private fun start() {
        val current = state.value
        val choice = if (current.shortcut == null) current.choice else current.pendingChoice ?: return
        start(choice)
    }

    fun start(choice: RoamingChoice) {
        cancelPendingDirect()
        launchStart(choice)
    }

    private fun launchStart(choice: RoamingChoice): Job? {
        if (!state.value.ready) return null
        if (player.state.value.mode != PlayerMode.LOCAL) {
            state.update { it.copy(error = "请先退出一起听，再开启私人漫游") }; return null
        }
        val token = startTokens.begin()
        val epoch = ++generation
        job?.cancel(); waitingRevision = null; failedChoice = null
        val revision = sessions.snapshot.revision
        val source = sourceIdentity.value
        val commands = player.commandRevision
        val previousQueue = player.queue.state.value
        val requestedAtStart = state.value.shortcut
        state.update { it.copy(loading = true, waiting = false, error = null) }
        val started = scope.launch {
            try {
                val songs = repository.songs(choice)
                ensureActive()
                if (!startTokens.isCurrent(token) || epoch != generation || revision != sessions.snapshot.revision || source != sourceIdentity.value ||
                    player.state.value.mode != PlayerMode.LOCAL || commands != player.commandRevision ||
                    player.queue.state.value.copy(positionMs = previousQueue.positionMs) != previousQueue) {
                    // An invalidated start already handed `loading` back, so only clear it for a genuinely failed attempt.
                    if (epoch == generation && startTokens.isCurrent(token)) releaseLoading()
                    return@launch
                }
                if (songs.isEmpty()) { failedChoice = choice; state.update { it.copy(loading = false, error = "这个模式暂时没有可播放的推荐，试试其他模式") }; return@launch }
                if (station == null) original = inheritedRadioQueue(previousQueue.radioSession) ?: previousQueue.copy(
                    positionMs = player.state.value.positionMs, radioSession = null)
                val session = UUID.randomUUID().toString()
                waitingRevision = null
                station = session; seen.clear(); seen.addAll(songs.map { it.id })
                pendingStart = null
                val updatedSettings = state.value.settings.copy(selection = choice.key, remembered = true)
                state.update { it.copy(choice = choice, active = true, loading = false, waiting = false,
                    shortcut = it.shortcut?.takeUnless { target -> target === requestedAtStart },
                    settings = updatedSettings) }
                player.queue.startRadio(songs, session)
                player.load()
                preferences.save(sessions.snapshot.ownerId, updatedSettings)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (startTokens.isCurrent(token) && epoch == generation) { failedChoice = choice; state.update { it.copy(loading = false, error = error.message ?: "获取漫游推荐失败") } }
            }
        }
        job = started
        pendingStart = started
        return started
    }
    private fun refill() {
        val session = station ?: return
        if (state.value.loading) return
        val epoch = generation
        val choice = state.value.choice
        failedChoice = null
        state.update { it.copy(loading = true, error = null) }
        job = scope.launch {
            try {
                val songs = repository.songs(choice, seen.toList())
                ensureActive()
                if (epoch != generation || station != session || player.queue.state.value.radioSession != session) return@launch
                if (!player.queue.appendRadio(songs, session)) {
                    state.update { it.copy(error = "暂时没有新的推荐，可重试或切换模式") }
                    if (waitingRevision != null) player.pause()
                } else {
                    seen.addAll(songs.map { it.id }); while (seen.size > 200) seen.remove(seen.first())
                    val resume = waitingRevision
                    // The recommendation that follows is an automatic step, and keeps counting against the skip budget.
                    if (resume != null && resume == player.commandRevision && player.queue.next())
                        player.load(direction = SKIP_FORWARD)
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (epoch == generation) {
                    state.update { it.copy(error = error.message ?: "补充推荐失败，请重试") }
                    if (waitingRevision != null) player.pause()
                }
            } finally {
                if (epoch == generation) {
                    val retryPending = waitingRevision != null && state.value.error != null
                    waitingRevision = null
                    state.update { it.copy(loading = false, waiting = retryPending) }
                }
            }
        }
    }
    fun awaitNext() {
        if (station == null) return
        waitingRevision = player.commandRevision
        state.update { it.copy(waiting = true) }
        if (!state.value.loading) refill()
    }
    fun retry() {
        failedChoice?.let { start(it); return }
        if (state.value.active) { if (state.value.waiting) awaitNext() else refill() } else start()
    }
    fun updateSettings(settings: RoamingSettings) {
        state.update { it.copy(settings = settings) }
        val uid = sessions.snapshot.ownerId
        scope.launch { preferences.save(uid, settings) }
    }
    fun stop(restore: Boolean = state.value.settings.restoreQueue) {
        ++generation; directJob?.cancel(); directJob = null; job?.cancel(); job = null; pendingStart = null
        waitingRevision = null; failedChoice = null
        val owned = station != null && player.queue.state.value.radioSession == station && player.state.value.mode == PlayerMode.LOCAL
        station = null
        state.update { it.copy(active = false, loading = false, waiting = false) }
        if (owned) {
            if (restore && original != null) {
                player.pause(); player.queue.restore(original!!)
                if (player.queue.state.value.current == null) player.clear() else player.load(false)
            } else player.queue.state.value = player.queue.state.value.copy(radioSession = null)
        }
        original = null; seen.clear()
    }

    private companion object {
        // Keep enough queued tracks that a six-item recommendation batch does not look like a fixed playlist.
        const val PREFETCH_REMAINING = 5
    }
}
