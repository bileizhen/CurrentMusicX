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
            val completion: CompletableDeferred<Unit>? = null,
        ) : CurrentMusicEvent
    }

    private val listeningLock = Any()
    private var listeningGeneration = 0L
    private var desiredListeningSession: RequestSession? = null
    private var desiredListeningPayload: ListeningStatusPayload? = null
    private var nextDueAtMs = 0L
    private var currentHeartbeatMs = heartbeatIntervalMs
    private val unsupportedServers = mutableSetOf<String>()

    /** Written only on the single CurrentMusic worker coroutine; read under lock/volatile for logout check. */
    @Volatile
    private var serverActiveSession: RequestSession? = null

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
                        val owner = currentSession(event.song)
                        if (event.owner.token != null && event.owner.server == owner.server && event.owner.token == owner.token) {
                            when (val result = appResult { currentMusic(event.song, event.ms, event.owner) }) {
                                is AppResult.Success -> {
                                    // Server auto-bridges POST /cm/plays/{ncmId} into user_listening.
                                    serverActiveSession = RequestSession(event.owner.server, event.owner.token)
                                }
                                is AppResult.Failure -> onFailure("CurrentMusic", result.kind)
                            }
                        }
                    }
                    is CurrentMusicEvent.UpdateListening -> {
                        val update = listeningUpdate ?: continue
                        if (synchronized(listeningLock) { listeningGeneration != event.generation }) continue
                        val active = projectSession()
                        if (event.owner.token == null || event.owner.server != active.server || event.owner.token != active.token) continue
                        if (synchronized(listeningLock) { event.owner.server in unsupportedServers }) continue
                        try {
                            val expiresInSec = update(event.payload, event.owner)
                            serverActiveSession = event.owner
                            val effectiveHeartbeat = if (expiresInSec > 0) {
                                (expiresInSec * 1000L / 2L).coerceIn(MIN_HEARTBEAT_INTERVAL_MS, MAX_HEARTBEAT_INTERVAL_MS)
                            } else {
                                heartbeatIntervalMs
                            }
                            synchronized(listeningLock) {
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
                                synchronized(listeningLock) { unsupportedServers += event.owner.server }
                            } else {
                                onFailure("ListeningStatus", error.kind)
                                if (error.kind == ErrorKind.Timeout) serverActiveSession = event.owner
                                if (error.kind in RETRYABLE_LISTENING_ERRORS) {
                                    scheduleListeningRetry(event.generation, event.owner, event.payload, event.scheduledAtMs)
                                }
                            }
                        } catch (error: Exception) {
                            val kind = exceptionErrorKind(error)
                            onFailure("ListeningStatus", kind)
                            if (kind == ErrorKind.Timeout) serverActiveSession = event.owner
                            scheduleListeningRetry(event.generation, event.owner, event.payload, event.scheduledAtMs)
                        }
                    }
                    is CurrentMusicEvent.ClearListening -> {
                        try {
                            val clear = listeningClear
                            if (clear != null) {
                                val latestGen = synchronized(listeningLock) { listeningGeneration }
                                val shouldRun = event.completion != null || event.generation == latestGen
                                val active = projectSession()
                                val sessionMatches = event.owner.token != null &&
                                    event.owner.server == active.server && event.owner.token == active.token
                                val unsupported = synchronized(listeningLock) { event.owner.server in unsupportedServers }
                                if (shouldRun && sessionMatches && !unsupported && serverActiveSession == event.owner) {
                                    try {
                                        clear(event.owner)
                                        serverActiveSession = null
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (error: ApiException) {
                                        if (isUnsupportedListeningRoute(error)) {
                                            synchronized(listeningLock) { unsupportedServers += event.owner.server }
                                            serverActiveSession = null
                                        } else {
                                            if (error.kind == ErrorKind.Unauthorized) serverActiveSession = null
                                            onFailure("ListeningStatus", error.kind)
                                        }
                                    } catch (error: Exception) {
                                        onFailure("ListeningStatus", exceptionErrorKind(error))
                                    }
                                } else if (!sessionMatches && serverActiveSession == event.owner) {
                                    serverActiveSession = null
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
                current.trySend(CurrentMusicEvent.Play(song, milliseconds, owner))
                native?.trySend(report)
            }
            else -> Unit
        }
    }

    /**
     * Reports or renews real-time listening status via PUT /cm/plays/listening.
     * Immediately fires on track/session/resume change and renews every ~150s while playing.
     */
    fun syncListening(payload: ListeningStatusPayload, owner: RequestSession, nowMs: Long) {
        val projectOwner = RequestSession(owner.server, owner.token)
        if (projectOwner.token.isNullOrBlank()) return
        val event = synchronized(listeningLock) {
            if (projectOwner.server in unsupportedServers) return
            val sameState = desiredListeningSession == projectOwner && desiredListeningPayload == payload
            if (sameState && nowMs < nextDueAtMs) return
            val generation = ++listeningGeneration
            desiredListeningSession = projectOwner
            desiredListeningPayload = payload
            nextDueAtMs = nowMs + currentHeartbeatMs
            CurrentMusicEvent.UpdateListening(generation, payload, projectOwner, nowMs)
        }
        current.trySend(event)
    }

    /** Immediately clears listening status via DELETE /cm/plays/listening if state was active. */
    fun clearListening(owner: RequestSession) {
        val projectOwner = RequestSession(owner.server, owner.token)
        val event = synchronized(listeningLock) {
            val previousDesired = desiredListeningSession
            val hadDesired = desiredListeningPayload != null
            val activeOnServer = serverActiveSession
            if (!hadDesired && activeOnServer == null) return
            val targetOwner = projectOwner.takeIf { !it.token.isNullOrBlank() }
                ?: previousDesired
                ?: activeOnServer
            desiredListeningSession = null
            desiredListeningPayload = null
            nextDueAtMs = 0L
            val generation = ++listeningGeneration
            if (targetOwner == null || targetOwner.token.isNullOrBlank() || targetOwner.server in unsupportedServers) {
                return
            }
            CurrentMusicEvent.ClearListening(generation, targetOwner)
        }
        current.trySend(event)
    }

    /**
     * Synchronously flushes a best-effort DELETE /cm/plays/listening before logout or account switch
     * revokes the leaving Bearer token. Returns immediately with zero I/O if no state is active.
     */
    suspend fun clearListeningBeforeLogout(owner: RequestSession) {
        val projectOwner = RequestSession(owner.server, owner.token)
        if (projectOwner.token.isNullOrBlank()) return
        val done = CompletableDeferred<Unit>()
        val event = synchronized(listeningLock) {
            if (projectOwner.server in unsupportedServers) return
            val hasWork = desiredListeningSession == projectOwner || serverActiveSession == projectOwner
            if (!hasWork) return
            if (desiredListeningSession == projectOwner) {
                desiredListeningSession = null
                desiredListeningPayload = null
                nextDueAtMs = 0L
            }
            val generation = ++listeningGeneration
            CurrentMusicEvent.ClearListening(generation, projectOwner, completion = done)
        }
        if (current.trySend(event).isSuccess) {
            withTimeoutOrNull(LOGOUT_CLEAR_TIMEOUT_MS) { done.await() }
        }
    }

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
    }
}
