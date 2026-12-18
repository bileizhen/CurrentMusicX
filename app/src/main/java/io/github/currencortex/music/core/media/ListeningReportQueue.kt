package io.github.currencortex.music.core.media

import io.github.currencortex.music.core.network.*
import io.github.currencortex.music.data.profile.ListeningStatusPayload
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.io.IOException
import java.net.SocketTimeoutException

/** Application-owned workers drain final service reports and isolate each platform's failures. */
class ListeningReportQueue(
    private val scope: CoroutineScope,
    private val currentSession: (Song) -> RequestSession,
    private val projectSession: () -> RequestSession = { RequestSession("", null) },
    currentMusic: suspend (Song, Long?, RequestSession) -> Unit,
    listeningUpdate: (suspend (ListeningStatusPayload, RequestSession) -> Int)? = null,
    listeningClear: (suspend (RequestSession) -> Unit)? = null,
    netease: (suspend (Song, Long?, RequestSession) -> Unit)? = null,
    navidrome: suspend (Song, Long?, RequestSession) -> Unit,
    private val onFailure: (String, ErrorKind) -> Unit = { _, _ -> },
    private val heartbeatIntervalMs: Long = DEFAULT_HEARTBEAT_INTERVAL_MS,
    private val retryIntervalMs: Long = DEFAULT_RETRY_INTERVAL_MS,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private data class Report(val song: Song, val ms: Long?, val owner: RequestSession)

    private sealed interface CurrentMusicEvent {
        data class Play(val song: Song, val ms: Long?, val owner: RequestSession) : CurrentMusicEvent
        data class UpdateListening(
            val generation: Long,
            val payload: ListeningStatusPayload,
            val owner: RequestSession,
            val scheduledAtMs: Long,
        ) : CurrentMusicEvent
        data class ClearListening(
            val generation: Long,
            val owner: RequestSession,
            val scheduledAtMs: Long,
            val completion: CompletableDeferred<Unit>? = null,
        ) : CurrentMusicEvent
    }

    private val listeningLock = Any()
    private var listeningGeneration = 0L
    private var desiredListeningSession: RequestSession? = null
    private var desiredListeningPayload: ListeningStatusPayload? = null
    private var nextDueAtMs = 0L
    private var nextClearDueAtMs = 0L
    private var currentHeartbeatMs = heartbeatIntervalMs
    private val unsupportedServers = mutableSetOf<String>()

    /**
     * Departing session suppressed from publishing new listening state while logout / account
     * switch / server reset is in flight. Cleared once credentials change or leave is aborted.
     */
    private var suppressedSession: RequestSession? = null

    /**
     * Project session that currently has, or may ambiguously have, active listening state on the
     * server. Protected by [listeningLock].
     */
    private var serverActiveSession: RequestSession? = null
    private var pendingPlayCount = 0

    private fun worker(
        name: String,
        accepts: (Report) -> Boolean,
        send: suspend (Song, Long?, RequestSession) -> Unit,
    ): Channel<Report> {
        val channel = Channel<Report>(Channel.UNLIMITED)
        scope.launch {
            for (report in channel) {
                if (!accepts(report)) continue
                val result = appResult { send(report.song, report.ms, report.owner) }
                if (result is AppResult.Failure) onFailure(name, result.kind)
            }
        }
        return channel
    }

    /**
     * Single serialized CurrentMusic worker for both play history (/plays/{ncmId}) and live
     * listening status (/plays/listening). Strict FIFO ordering guarantees a delayed NetEase
     * duration flush can never arrive after a pause DELETE or overwrite a switch to another platform.
     */
    private val current: Channel<CurrentMusicEvent> = Channel<CurrentMusicEvent>(Channel.UNLIMITED).also { channel ->
        scope.launch {
            for (event in channel) {
                when (event) {
                    is CurrentMusicEvent.Play -> {
                        try {
                            val owner = currentSession(event.song)
                            val eventProject = projectOnly(event.owner)
                            val suppressed = synchronized(listeningLock) {
                                clearSuppressionIfSessionChangedLocked(projectOnly(projectSession()))
                                suppressedSession == eventProject
                            }
                            if (!suppressed && event.owner.token != null &&
                                event.owner.server == owner.server && event.owner.token == owner.token) {
                                val hadActiveBefore = synchronized(listeningLock) {
                                    (serverActiveSession == eventProject).also {
                                        serverActiveSession = eventProject
                                        nextClearDueAtMs = 0L
                                    }
                                }
                                when (val result = appResult { currentMusic(event.song, event.ms, event.owner) }) {
                                    is AppResult.Success -> Unit
                                    is AppResult.Failure -> {
                                        if (!hadActiveBefore && !mayHaveAppliedOnServer(result.kind, result.status)) {
                                            synchronized(listeningLock) {
                                                if (serverActiveSession == eventProject) serverActiveSession = null
                                            }
                                        }
                                        onFailure("CurrentMusic", result.kind)
                                    }
                                }
                            }
                        } finally {
                            synchronized(listeningLock) { pendingPlayCount = (pendingPlayCount - 1).coerceAtLeast(0) }
                        }
                    }
                    is CurrentMusicEvent.UpdateListening -> {
                        val update = listeningUpdate ?: continue
                        val active = projectOnly(projectSession())
                        val allowed = synchronized(listeningLock) {
                            clearSuppressionIfSessionChangedLocked(active)
                            listeningGeneration == event.generation &&
                                suppressedSession != event.owner &&
                                event.owner.token != null &&
                                event.owner == active &&
                                event.owner.server !in unsupportedServers
                        }
                        if (!allowed) continue
                        val hadActiveBefore = synchronized(listeningLock) {
                            (serverActiveSession == event.owner).also {
                                serverActiveSession = event.owner
                                nextClearDueAtMs = 0L
                            }
                        }
                        try {
                            val expiresInSec = update(event.payload, event.owner)
                            val effectiveHeartbeat = if (expiresInSec > 0) {
                                (expiresInSec * 1000L / 2L).coerceIn(MIN_HEARTBEAT_INTERVAL_MS, MAX_HEARTBEAT_INTERVAL_MS)
                            } else {
                                heartbeatIntervalMs
                            }
                            synchronized(listeningLock) {
                                serverActiveSession = event.owner
                                if (listeningGeneration == event.generation &&
                                    desiredListeningSession == event.owner &&
                                    desiredListeningPayload == event.payload) {
                                    currentHeartbeatMs = effectiveHeartbeat
                                    nextDueAtMs = event.scheduledAtMs + effectiveHeartbeat
                                }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: ApiException) {
                            if (isUnsupportedListeningRoute(error)) {
                                synchronized(listeningLock) {
                                    unsupportedServers += event.owner.server
                                    if (!hadActiveBefore && serverActiveSession == event.owner) {
                                        serverActiveSession = null
                                    }
                                }
                            } else {
                                if (!hadActiveBefore && !mayHaveAppliedOnServer(error.kind, error.status)) {
                                    synchronized(listeningLock) {
                                        if (serverActiveSession == event.owner) serverActiveSession = null
                                    }
                                }
                                onFailure("ListeningStatus", error.kind)
                                if (error.kind in RETRYABLE_LISTENING_ERRORS) {
                                    scheduleListeningRetry(event.generation, event.owner, event.payload, event.scheduledAtMs)
                                }
                            }
                        } catch (error: Exception) {
                            // An I/O or response-read error may occur after the server already applied PUT,
                            // so keep serverActiveSession marked for cleanup on pause/stop.
                            onFailure("ListeningStatus", exceptionErrorKind(error))
                            scheduleListeningRetry(event.generation, event.owner, event.payload, event.scheduledAtMs)
                        }
                    }
                    is CurrentMusicEvent.ClearListening -> {
                        try {
                            val clear = listeningClear
                            if (clear != null) {
                                val active = projectOnly(projectSession())
                                val shouldRun = synchronized(listeningLock) {
                                    clearSuppressionIfSessionChangedLocked(active)
                                    val genValid = event.completion != null || event.generation == listeningGeneration
                                    val sessionMatches = event.owner.token != null && event.owner == active
                                    val unsupported = event.owner.server in unsupportedServers
                                    val activeOnServer = serverActiveSession == event.owner
                                    if (!sessionMatches && activeOnServer) {
                                        serverActiveSession = null
                                        nextClearDueAtMs = 0L
                                    }
                                    genValid && sessionMatches && !unsupported && activeOnServer
                                }
                                if (shouldRun) {
                                    try {
                                        clear(event.owner)
                                        synchronized(listeningLock) {
                                            if (serverActiveSession == event.owner) serverActiveSession = null
                                            nextClearDueAtMs = 0L
                                        }
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (error: ApiException) {
                                        if (isUnsupportedListeningRoute(error)) {
                                            synchronized(listeningLock) {
                                                unsupportedServers += event.owner.server
                                                if (serverActiveSession == event.owner) serverActiveSession = null
                                                nextClearDueAtMs = 0L
                                            }
                                        } else {
                                            synchronized(listeningLock) {
                                                if (error.kind == ErrorKind.Unauthorized) {
                                                    if (serverActiveSession == event.owner) serverActiveSession = null
                                                    nextClearDueAtMs = 0L
                                                } else if (desiredListeningPayload == null) {
                                                    nextClearDueAtMs = maxOf(nextClearDueAtMs, event.scheduledAtMs + retryIntervalMs)
                                                }
                                            }
                                            onFailure("ListeningStatus", error.kind)
                                        }
                                    } catch (error: Exception) {
                                        synchronized(listeningLock) {
                                            if (desiredListeningPayload == null) {
                                                nextClearDueAtMs = maxOf(nextClearDueAtMs, event.scheduledAtMs + retryIntervalMs)
                                            }
                                        }
                                        onFailure("ListeningStatus", exceptionErrorKind(error))
                                    }
                                }
                            }
                        } finally {
                            event.completion?.complete(Unit)
                        }
                    }
                }
            }
        }
    }

    private val native = netease?.let { send ->
        worker("Netease", { report ->
            report.owner.neteaseRevision != null && report.owner.neteaseRevision == currentSession(report.song).neteaseRevision
        }, send)
    }

    private val privateLibrary = worker("Navidrome", { it.owner == currentSession(it.song) }, navidrome)

    fun report(song: Song, owner: RequestSession, milliseconds: Long? = null) {
        if (song.video || milliseconds != null && milliseconds <= 0) return
        val report = Report(song, milliseconds, owner)
        when (song.musicSource) {
            MusicSource.NAVIDROME -> privateLibrary.trySend(report)
            MusicSource.NETEASE -> {
                synchronized(listeningLock) {
                    if (current.trySend(CurrentMusicEvent.Play(song, milliseconds, owner)).isSuccess) {
                        pendingPlayCount += 1
                    }
                }
                native?.trySend(report)
            }
            else -> Unit
        }
    }

    /**
     * Reports or renews real-time listening status via PUT /cm/plays/listening.
     * Immediately fires on track/session/resume change and renews every ~150s while playing.
     */
    fun syncListening(payload: ListeningStatusPayload, owner: RequestSession, nowMs: Long = clock()) {
        val projectOwner = projectOnly(owner)
        if (projectOwner.token.isNullOrBlank()) return
        val event = synchronized(listeningLock) {
            clearSuppressionIfSessionChangedLocked(projectOwner)
            if (suppressedSession == projectOwner || projectOwner.server in unsupportedServers) return
            val sameState = desiredListeningSession == projectOwner && desiredListeningPayload == payload
            if (sameState && nowMs < nextDueAtMs) return
            val generation = ++listeningGeneration
            desiredListeningSession = projectOwner
            desiredListeningPayload = payload
            nextDueAtMs = nowMs + currentHeartbeatMs
            nextClearDueAtMs = 0L
            CurrentMusicEvent.UpdateListening(generation, payload, projectOwner, nowMs)
        }
        current.trySend(event)
    }

    /**
     * Clears listening status via DELETE /cm/plays/listening if state was active or ambiguously
     * attempted. Honors [retryIntervalMs] backoff after transient DELETE failures so periodic
     * paused ticks do not spam requests.
     */
    fun clearListening(owner: RequestSession, nowMs: Long = clock()) {
        val projectOwner = projectOnly(owner)
        val event = synchronized(listeningLock) {
            clearSuppressionIfSessionChangedLocked(projectOwner)
            val previousDesired = desiredListeningSession
            val hadDesired = desiredListeningPayload != null
            val activeOnServer = serverActiveSession
            val hasPendingPlay = pendingPlayCount > 0
            if (!hadDesired && activeOnServer == null && !hasPendingPlay) return
            if (!hadDesired && !hasPendingPlay && nowMs < nextClearDueAtMs) return
            val targetOwner = projectOwner.takeIf { !it.token.isNullOrBlank() }
                ?: previousDesired
                ?: activeOnServer
            desiredListeningSession = null
            desiredListeningPayload = null
            nextDueAtMs = 0L
            val generation = ++listeningGeneration
            if (targetOwner == null || targetOwner.token.isNullOrBlank() || targetOwner.server in unsupportedServers) {
                nextClearDueAtMs = 0L
                return
            }
            nextClearDueAtMs = nowMs + retryIntervalMs
            CurrentMusicEvent.ClearListening(generation, targetOwner, nowMs)
        }
        current.trySend(event)
    }

    /**
     * Suppresses further listening updates for the departing session and synchronously flushes
     * a best-effort DELETE /cm/plays/listening before logout, account switch, or server reset
     * revokes the leaving Bearer token.
     */
    suspend fun clearListeningBeforeLogout(owner: RequestSession, nowMs: Long = clock()) {
        val projectOwner = projectOnly(owner)
        if (projectOwner.token.isNullOrBlank()) return
        val done = CompletableDeferred<Unit>()
        val event = synchronized(listeningLock) {
            suppressedSession = projectOwner
            val hasWork = desiredListeningSession == projectOwner ||
                serverActiveSession == projectOwner || pendingPlayCount > 0
            if (desiredListeningSession == projectOwner) {
                desiredListeningSession = null
                desiredListeningPayload = null
                nextDueAtMs = 0L
            }
            if (!hasWork || projectOwner.server in unsupportedServers) return
            nextClearDueAtMs = nowMs + retryIntervalMs
            val generation = ++listeningGeneration
            CurrentMusicEvent.ClearListening(generation, projectOwner, nowMs, completion = done)
        }
        if (current.trySend(event).isSuccess) {
            withTimeoutOrNull(LOGOUT_CLEAR_TIMEOUT_MS) { done.await() }
        }
    }

    /** Releases suppression once the active CurrentMusic session has actually changed or cleared. */
    fun onProjectSessionChanged(active: RequestSession) {
        val normalized = projectOnly(active)
        synchronized(listeningLock) {
            clearSuppressionIfSessionChangedLocked(normalized)
        }
    }

    /** Releases suppression if an attempted session switch aborted before leaving [owner]. */
    fun resumeListeningSession(owner: RequestSession) {
        val normalized = projectOnly(owner)
        synchronized(listeningLock) {
            if (suppressedSession == normalized) suppressedSession = null
        }
    }

    private fun clearSuppressionIfSessionChangedLocked(currentProject: RequestSession) {
        if (suppressedSession != null && suppressedSession != currentProject) {
            suppressedSession = null
        }
    }

    private fun projectOnly(session: RequestSession): RequestSession =
        RequestSession(session.server, session.token)

    private fun scheduleListeningRetry(
        generation: Long,
        owner: RequestSession,
        payload: ListeningStatusPayload,
        scheduledAtMs: Long,
    ) {
        synchronized(listeningLock) {
            if (listeningGeneration == generation &&
                desiredListeningSession == owner &&
                desiredListeningPayload == payload) {
                nextDueAtMs = scheduledAtMs + retryIntervalMs
            }
        }
    }

    private fun isUnsupportedListeningRoute(error: ApiException): Boolean =
        error.status == 404 || error.status == 405 || error.status == 501 || error.kind == ErrorKind.NotFound

    private fun mayHaveAppliedOnServer(kind: ErrorKind, status: Int): Boolean {
        if (status in 400..499 || status == 501) return false
        return kind !in DEFINITE_NON_APPLIED_ERRORS
    }

    private fun exceptionErrorKind(error: Exception): ErrorKind = when (error) {
        is SocketTimeoutException -> ErrorKind.Timeout
        is IOException -> ErrorKind.Network
        else -> ErrorKind.Unknown
    }

    companion object {
        const val DEFAULT_HEARTBEAT_INTERVAL_MS = 150_000L
        const val MIN_HEARTBEAT_INTERVAL_MS = 30_000L
        const val MAX_HEARTBEAT_INTERVAL_MS = 180_000L
        const val DEFAULT_RETRY_INTERVAL_MS = 30_000L
        private const val LOGOUT_CLEAR_TIMEOUT_MS = 3_000L
        private val RETRYABLE_LISTENING_ERRORS = setOf(
            ErrorKind.Network,
            ErrorKind.Timeout,
            ErrorKind.Server,
            ErrorKind.RateLimited,
        )
        private val DEFINITE_NON_APPLIED_ERRORS = setOf(
            ErrorKind.Unauthorized,
            ErrorKind.Forbidden,
            ErrorKind.NotFound,
            ErrorKind.RateLimited,
        )
    }
}
