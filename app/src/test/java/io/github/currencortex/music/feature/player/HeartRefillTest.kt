package io.github.currencortex.music.feature.player

import io.github.currencortex.music.core.media.PlaybackMode
import io.github.currencortex.music.core.media.PlaybackQueue
import io.github.currencortex.music.core.media.PlayerMode
import io.github.currencortex.music.core.network.ApiClient
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.data.binding.BindingRepository
import io.github.currencortex.music.data.binding.BindingState
import io.github.currencortex.music.data.binding.BoundProfile
import io.github.currencortex.music.data.song.NeteaseHeartList
import io.github.currencortex.music.data.song.NeteaseSongActionsRepository
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.testutil.LocalHttpResponse
import io.github.currencortex.music.testutil.LocalHttpTestServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.Proxy
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class HeartRefillTest {
    private fun song(id: Long) = Song(id = id, name = "Song-$id", artists = "Artist")

    private fun localHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .writeTimeout(3, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    private fun cloudBindingFixture(
        server: LocalHttpTestServer,
        token: String = "project-token",
    ): Triple<RequestSession, BindingRepository, () -> HeartAccountIdentity> {
        val baseUrl = server.url("/")
        val session = RequestSession(baseUrl, token, neteaseRevision = 0L)
        val api = ApiClient(
            server = { baseUrl },
            token = { token },
            onUnauthorized = {},
            client = localHttpClient(),
            netease = null,
            nativeMedia = { false },
            currentMusicAccountReady = { true },
        )
        val binding = BindingRepository(api, { session }) {}
        val identity = {
            HeartAccountIdentity(
                session = session,
                localNeteaseLoggedIn = false,
                localNeteaseStale = false,
                cloudBinding = binding.state.value?.let {
                    HeartCloudBinding(it.profile?.uid, it.bound, it.stale)
                },
                bindingRevision = binding.sessionRevision.value,
            )
        }
        return Triple(session, binding, identity)
    }

    private fun cloudAccountFlow(
        binding: BindingRepository,
        identity: () -> HeartAccountIdentity,
    ): Flow<HeartAccountIdentity> = combine(
        binding.state.map { state ->
            state?.let { HeartCloudBinding(it.profile?.uid, it.bound, it.stale) }
        }.distinctUntilChanged(),
        binding.sessionRevision,
    ) { _, _ -> identity() }.distinctUntilChanged()

    private suspend fun awaitCondition(timeoutMs: Long = 3_000, predicate: () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!predicate()) delay(10)
        }
    }

    @Test
    fun likingDuringInFlightHeartRefillStillAppendsRecommendations() = runBlocking {
        LocalHttpTestServer { req ->
            when {
                req.method == "GET" && req.path == "/ncmbind" -> LocalHttpResponse(
                    body = """{"bound":true,"stale":false,"profile":{"uid":1001,"nickname":"UserA"}}""",
                )
                else -> LocalHttpResponse(code = 404)
            }
        }.use { server ->
            val (_, binding, identity) = cloudBindingFixture(server)
            binding.status()

            val queue = PlaybackQueue()
            queue.replace(listOf(song(1), song(2)), 0)
            queue.startHeart(listOf(song(2)), playlistId = 555L, positionMs = 0L)

            val playerMode = MutableStateFlow(PlayerMode.LOCAL)
            val requestStarted = CompletableDeferred<Unit>()
            val releaseResponse = CompletableDeferred<Unit>()
            val errors = mutableListOf<String>()
            val likeRevision = MutableStateFlow(0L)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                scope.launchHeartRefillObserver(
                    queue = queue.state,
                    playerModeFlow = playerMode,
                    currentPlayerMode = { playerMode.value },
                    accountIdentityFlow = cloudAccountFlow(binding, identity),
                    currentAccountIdentity = identity,
                    mutex = Mutex(),
                    onLoadingChange = {},
                    fetchHeartList = { _, playlistId ->
                        requestStarted.complete(Unit)
                        releaseResponse.await()
                        NeteaseHeartList(playlistId, listOf(song(3), song(4)), uid = 1001L)
                    },
                    appendHeart = { songs, playlistId -> queue.appendHeart(songs, playlistId) },
                    onError = { errors += it },
                )

                requestStarted.await()
                // Simulate liking the current song refreshing NetEase actions without changing binding/session.
                likeRevision.value = 1L
                releaseResponse.complete(Unit)

                awaitCondition { queue.state.value.songs.map(Song::id) == listOf(1L, 2L, 3L, 4L) }
                assertTrue(errors.isEmpty())
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun cloudUnbindDuringInFlightHeartRefillCancelsDropsResultsAndDoesNotRetry() = runBlocking {
        LocalHttpTestServer { req ->
            when {
                req.method == "GET" && req.path == "/ncmbind" -> LocalHttpResponse(
                    body = """{"bound":true,"stale":false,"profile":{"uid":1001,"nickname":"UserA"}}""",
                )
                req.method == "DELETE" && req.path == "/ncmbind" -> LocalHttpResponse(body = """{"ok":true}""")
                else -> LocalHttpResponse(code = 404)
            }
        }.use { server ->
            val (session, binding, identity) = cloudBindingFixture(server)
            binding.status()

            val queue = PlaybackQueue()
            queue.replace(listOf(song(1), song(2)), 0)
            queue.startHeart(listOf(song(2)), playlistId = 555L, positionMs = 0L)

            val playerMode = MutableStateFlow(PlayerMode.LOCAL)
            val requestStarted = CompletableDeferred<Unit>()
            val requestCancelled = CompletableDeferred<Unit>()
            val neverReturns = CompletableDeferred<Unit>()
            val fetchCalls = AtomicInteger(0)
            val errors = mutableListOf<String>()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                scope.launchHeartRefillObserver(
                    queue = queue.state,
                    playerModeFlow = playerMode,
                    currentPlayerMode = { playerMode.value },
                    accountIdentityFlow = cloudAccountFlow(binding, identity),
                    currentAccountIdentity = identity,
                    mutex = Mutex(),
                    onLoadingChange = {},
                    fetchHeartList = { _, playlistId ->
                        fetchCalls.incrementAndGet()
                        requestStarted.complete(Unit)
                        try {
                            neverReturns.await()
                        } catch (e: CancellationException) {
                            requestCancelled.complete(Unit)
                            throw e
                        }
                        NeteaseHeartList(playlistId, listOf(song(3), song(4)), uid = 1001L)
                    },
                    appendHeart = { songs, playlistId -> queue.appendHeart(songs, playlistId) },
                    onError = { errors += it },
                )

                requestStarted.await()
                binding.unbind(session)

                withTimeout(3_000) { requestCancelled.await() }
                delay(100)
                assertEquals(listOf(1L, 2L), queue.state.value.songs.map(Song::id))
                assertEquals(1, fetchCalls.get())
                assertTrue(errors.isEmpty())
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun cloudUnbindAfterNonCancellableFetchAndSameUidRebindStillRejectsOldRecommendations() = runBlocking {
        var bound = true
        LocalHttpTestServer { req ->
            when {
                req.method == "GET" && req.path == "/ncmbind" -> LocalHttpResponse(
                    body = if (bound) """{"bound":true,"stale":false,"profile":{"uid":1001,"nickname":"UserA"}}"""
                    else """{"bound":false,"stale":false}""",
                )
                req.method == "DELETE" && req.path == "/ncmbind" -> {
                    bound = false
                    LocalHttpResponse(body = """{"ok":true}""")
                }
                else -> LocalHttpResponse(code = 404)
            }
        }.use { server ->
            val (session, binding, identity) = cloudBindingFixture(server)
            binding.status()

            val queue = PlaybackQueue()
            queue.replace(listOf(song(1), song(2)), 0)
            queue.startHeart(listOf(song(2)), playlistId = 555L, positionMs = 0L)

            val playerMode = MutableStateFlow(PlayerMode.LOCAL)
            val requestStarted = CompletableDeferred<Unit>()
            val releaseResponse = CompletableDeferred<Unit>()
            val fetchCompleted = CompletableDeferred<Unit>()
            val errors = mutableListOf<String>()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                // Keep accountIdentityFlow constant to exercise the synchronous post-request validity check
                // even when coroutine cancellation has not preempted a finishing request.
                val staticAccountFlow = MutableStateFlow(identity())
                scope.launchHeartRefillObserver(
                    queue = queue.state,
                    playerModeFlow = playerMode,
                    currentPlayerMode = { playerMode.value },
                    accountIdentityFlow = staticAccountFlow,
                    currentAccountIdentity = identity,
                    mutex = Mutex(),
                    onLoadingChange = {},
                    fetchHeartList = { _, playlistId ->
                        requestStarted.complete(Unit)
                        withContext(NonCancellable) {
                            releaseResponse.await()
                            NeteaseHeartList(playlistId, listOf(song(3), song(4)), uid = 1001L).also {
                                fetchCompleted.complete(Unit)
                            }
                        }
                    },
                    appendHeart = { songs, playlistId -> queue.appendHeart(songs, playlistId) },
                    onError = { errors += it },
                )

                requestStarted.await()
                binding.unbind(session)
                // Rebind to the same uid before the in-flight response returns: bindingRevision still catches it.
                bound = true
                binding.status()
                releaseResponse.complete(Unit)
                fetchCompleted.await()
                delay(100)

                assertEquals(listOf(1L, 2L), queue.state.value.songs.map(Song::id))
                assertTrue(errors.isEmpty())
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun cloudUnbindFromColdNullBindingStateRejectsInFlightRecommendations() = runBlocking {
        LocalHttpTestServer { req ->
            when {
                req.method == "DELETE" && req.path == "/ncmbind" -> LocalHttpResponse(body = """{"ok":true}""")
                else -> LocalHttpResponse(code = 404)
            }
        }.use { server ->
            val (session, binding, identity) = cloudBindingFixture(server)
            // Cold state: binding.state.value is null before any status() call.
            assertEquals(null, binding.state.value)

            val queue = PlaybackQueue()
            queue.replace(listOf(song(1), song(2)), 0)
            queue.startHeart(listOf(song(2)), playlistId = 555L, positionMs = 0L)

            val playerMode = MutableStateFlow(PlayerMode.LOCAL)
            val requestStarted = CompletableDeferred<Unit>()
            val requestCancelled = CompletableDeferred<Unit>()
            val neverReturns = CompletableDeferred<Unit>()
            val fetchCalls = AtomicInteger(0)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                scope.launchHeartRefillObserver(
                    queue = queue.state,
                    playerModeFlow = playerMode,
                    currentPlayerMode = { playerMode.value },
                    accountIdentityFlow = cloudAccountFlow(binding, identity),
                    currentAccountIdentity = identity,
                    mutex = Mutex(),
                    onLoadingChange = {},
                    fetchHeartList = { _, playlistId ->
                        fetchCalls.incrementAndGet()
                        requestStarted.complete(Unit)
                        try {
                            neverReturns.await()
                        } catch (e: CancellationException) {
                            requestCancelled.complete(Unit)
                            throw e
                        }
                        NeteaseHeartList(playlistId, listOf(song(3)), uid = 1001L)
                    },
                    appendHeart = { songs, playlistId -> queue.appendHeart(songs, playlistId) },
                    onError = {},
                )

                requestStarted.await()
                binding.unbind(session)

                withTimeout(3_000) { requestCancelled.await() }
                delay(100)
                assertEquals(listOf(1L, 2L), queue.state.value.songs.map(Song::id))
                assertEquals(1, fetchCalls.get())
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun harmlessCloudBindingMetadataRefreshDoesNotCancelInFlightHeartRefill() = runBlocking {
        var syncCount = 10
        LocalHttpTestServer { req ->
            when {
                req.method == "GET" && req.path == "/ncmbind" -> LocalHttpResponse(
                    body = """{"bound":true,"stale":false,"lastSyncCount":$syncCount,"profile":{"uid":1001,"nickname":"User-$syncCount"}}""",
                )
                else -> LocalHttpResponse(code = 404)
            }
        }.use { server ->
            val (_, binding, identity) = cloudBindingFixture(server)
            binding.status()

            val queue = PlaybackQueue()
            queue.replace(listOf(song(1), song(2)), 0)
            queue.startHeart(listOf(song(2)), playlistId = 555L, positionMs = 0L)

            val playerMode = MutableStateFlow(PlayerMode.LOCAL)
            val requestStarted = CompletableDeferred<Unit>()
            val releaseResponse = CompletableDeferred<Unit>()
            val fetchCalls = AtomicInteger(0)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                scope.launchHeartRefillObserver(
                    queue = queue.state,
                    playerModeFlow = playerMode,
                    currentPlayerMode = { playerMode.value },
                    accountIdentityFlow = cloudAccountFlow(binding, identity),
                    currentAccountIdentity = identity,
                    mutex = Mutex(),
                    onLoadingChange = {},
                    fetchHeartList = { _, playlistId ->
                        fetchCalls.incrementAndGet()
                        requestStarted.complete(Unit)
                        releaseResponse.await()
                        NeteaseHeartList(playlistId, listOf(song(3), song(4)), uid = 1001L)
                    },
                    appendHeart = { songs, playlistId -> queue.appendHeart(songs, playlistId) },
                    onError = {},
                )

                requestStarted.await()
                syncCount = 42
                binding.status()
                releaseResponse.complete(Unit)

                awaitCondition { queue.state.value.songs.map(Song::id) == listOf(1L, 2L, 3L, 4L) }
                assertEquals(1, fetchCalls.get())
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun heartAccountIdentityHandlesCloudHydrationUnbindStaleUidSwitchAndLocalNetease() {
        val baseSession = RequestSession("https://music.example/", "token-1", neteaseRevision = 0L)
        val cloudBound = HeartAccountIdentity(
            session = baseSession,
            localNeteaseLoggedIn = false,
            localNeteaseStale = false,
            cloudBinding = HeartCloudBinding(uid = 1001L, bound = true, stale = false),
            bindingRevision = 0L,
        )
        val cloudUnbound = cloudBound.copy(
            cloudBinding = HeartCloudBinding(uid = null, bound = false, stale = false),
            bindingRevision = 1L,
        )
        val cloudStale = cloudBound.copy(
            cloudBinding = HeartCloudBinding(uid = 1001L, bound = true, stale = true),
        )
        val cloudOtherUid = cloudBound.copy(
            cloudBinding = HeartCloudBinding(uid = 2002L, bound = true, stale = false),
        )
        val cloudColdNull = cloudBound.copy(cloudBinding = null)

        assertTrue(cloudBound.canAutoRefill())
        assertTrue(cloudColdNull.canAutoRefill())
        assertFalse(cloudUnbound.canAutoRefill())
        assertFalse(cloudStale.canAutoRefill())
        assertFalse(cloudColdNull.copy(session = RequestSession(baseSession.server, null, baseSession.neteaseRevision)).canAutoRefill())

        // Same binding accepts.
        assertTrue(cloudBound.acceptsResult(cloudBound, resolvedUid = 1001L))
        // Unbind, stale, uid change, or cleared session rejects.
        assertFalse(cloudBound.acceptsResult(cloudUnbound, resolvedUid = 1001L))
        assertFalse(cloudBound.acceptsResult(cloudStale, resolvedUid = 1001L))
        assertFalse(cloudBound.acceptsResult(cloudOtherUid, resolvedUid = 1001L))
        assertFalse(cloudBound.acceptsResult(cloudBound.copy(bindingRevision = 1L), resolvedUid = 1001L))
        // Cold null hydrating to the same usable uid accepts, while hydrating to unbound/stale/other uid rejects.
        assertTrue(cloudColdNull.acceptsResult(cloudBound, resolvedUid = 1001L))
        assertFalse(cloudColdNull.acceptsResult(cloudOtherUid, resolvedUid = 1001L))
        assertFalse(cloudColdNull.acceptsResult(cloudStale, resolvedUid = 1001L))
        assertFalse(cloudColdNull.acceptsResult(cloudUnbound, resolvedUid = 1001L))
        // A failure still reaches the user when the first status load finds no usable binding, but not after
        // an unbind, an account switch, or a binding that changed from a known one.
        val cloudFirstLoadUnbound = cloudUnbound.copy(bindingRevision = 0L)
        assertFalse(cloudColdNull.acceptsResult(cloudFirstLoadUnbound))
        assertTrue(cloudColdNull.acceptsFailure(cloudFirstLoadUnbound))
        assertTrue(cloudColdNull.acceptsFailure(cloudStale))
        assertTrue(cloudFirstLoadUnbound.acceptsFailure(cloudFirstLoadUnbound))
        assertFalse(cloudColdNull.acceptsFailure(cloudUnbound))
        assertFalse(cloudColdNull.acceptsFailure(
            cloudFirstLoadUnbound.copy(session = RequestSession(baseSession.server, "token-2", baseSession.neteaseRevision)),
        ))
        assertFalse(cloudBound.acceptsFailure(cloudFirstLoadUnbound))
        assertFalse(cloudBound.acceptsFailure(cloudOtherUid))
        // Local NetEase login tracks neteaseRevision and ignores cloud binding fields.
        val localActive = HeartAccountIdentity(
            session = RequestSession(baseSession.server, baseSession.token, 3L),
            localNeteaseLoggedIn = true,
            localNeteaseStale = false,
            cloudBinding = null,
            bindingRevision = 0L,
        )
        val localLoggedOut = localActive.copy(
            session = RequestSession(baseSession.server, baseSession.token, 4L),
            localNeteaseLoggedIn = false,
        )
        assertTrue(localActive.canAutoRefill())
        assertTrue(localActive.acceptsResult(localActive, resolvedUid = 1001L))
        assertFalse(localActive.acceptsResult(localLoggedOut, resolvedUid = 1001L))
        val localStale = localActive.copy(localNeteaseStale = true)
        assertFalse(localStale.canAutoRefill())
        // A login that was already expired keeps its own failure message; one that expires midway is dropped.
        assertTrue(localStale.acceptsResult(localStale))
        assertFalse(localActive.acceptsResult(localStale))
        assertTrue(localStale.acceptsFailure(localStale))
        assertFalse(localActive.acceptsFailure(localStale))
        assertFalse(localActive.acceptsFailure(localLoggedOut))
        assertFalse(cloudColdNull.acceptsFailure(localActive))
    }

    @Test
    fun unbindInvalidatesConcurrentStatusRead() = runBlocking {
        val statusArrived = CompletableDeferred<Unit>()
        val releaseStatus = CompletableDeferred<Unit>()
        LocalHttpTestServer { req ->
            when {
                req.method == "GET" && req.path == "/ncmbind" -> {
                    statusArrived.complete(Unit)
                    runBlocking { releaseStatus.await() }
                    LocalHttpResponse(
                        body = """{"bound":true,"stale":false,"profile":{"uid":1001,"nickname":"StaleRead"}}""",
                    )
                }
                req.method == "DELETE" && req.path == "/ncmbind" -> LocalHttpResponse(body = """{"ok":true}""")
                else -> LocalHttpResponse(code = 404)
            }
        }.use { statusServer ->
            LocalHttpTestServer { req ->
                when {
                    req.method == "DELETE" && req.path == "/ncmbind" -> LocalHttpResponse(body = """{"ok":true}""")
                    else -> LocalHttpResponse(code = 404)
                }
            }.use { deleteServer ->
                // Use two servers only because LocalHttpTestServer accepts one request at a time;
                // switch routing via routeServer so GET and DELETE can overlap concurrently.
                val logicalServer = "https://music.example/"
                val session = RequestSession(logicalServer, "project-token", neteaseRevision = 0L)
                val useDeleteServer = MutableStateFlow(false)
                val api = ApiClient(
                    server = { logicalServer },
                    token = { "project-token" },
                    onUnauthorized = {},
                    client = localHttpClient(),
                    netease = null,
                    nativeMedia = { false },
                    currentMusicAccountReady = { true },
                    routeServer = { if (useDeleteServer.value) deleteServer.url("/") else statusServer.url("/") },
                )
                val binding = BindingRepository(api, { session }) {}
                binding.state.value = BindingState(bound = true, profile = BoundProfile(uid = 1001L))
                val initialRevision = binding.sessionRevision.value

                val statusFailure = CompletableDeferred<Throwable?>()
                val job = launch(Dispatchers.IO) {
                    val thrown = try {
                        binding.status()
                        null
                    } catch (e: Throwable) {
                        e
                    }
                    statusFailure.complete(thrown)
                }

                withTimeout(5_000) { statusArrived.await() }
                useDeleteServer.value = true
                binding.unbind(session)
                assertFalse(binding.state.value!!.bound)
                assertTrue(binding.sessionRevision.value > initialRevision)

                releaseStatus.complete(Unit)
                val thrown = withTimeout(5_000) { statusFailure.await() }
                job.join()
                if (thrown !is ApiException || thrown.kind != ErrorKind.Unauthorized) {
                    fail("Expected stale status() read to fail with Unauthorized after unbind(), got: $thrown")
                }
                assertFalse(binding.state.value!!.bound)
            }
        }
    }

    @Test
    fun neteaseHeartListReturnsBoundUidForValidation() = runBlocking {
        LocalHttpTestServer { req ->
            when {
                req.method == "GET" && req.path == "/ncmbind" -> LocalHttpResponse(
                    body = """{"bound":true,"stale":false,"profile":{"uid":778899,"nickname":"CloudUser"}}""",
                )
                req.method == "GET" && req.path == "/ncm/user/playlist" -> LocalHttpResponse(
                    body = """{"code":200,"playlist":[{"id":9001,"specialType":5,"creator":{"userId":778899}}]}""",
                )
                req.method == "GET" && req.path == "/ncm/playmode/intelligence/list" -> LocalHttpResponse(
                    body = """{"code":200,"data":[{"songInfo":{"id":202,"name":"RecSong","ar":[{"id":1,"name":"Artist"}],"al":{"id":2,"name":"Album","picUrl":"https://img.example/1.jpg"},"dt":180000}}]}""",
                )
                else -> LocalHttpResponse(code = 404)
            }
        }.use { server ->
            val baseUrl = server.url("/")
            val session = RequestSession(baseUrl, "project-token", neteaseRevision = 0L)
            val api = ApiClient(
                server = { baseUrl },
                token = { "project-token" },
                onUnauthorized = {},
                client = localHttpClient(),
                netease = null,
                nativeMedia = { false },
                currentMusicAccountReady = { true },
            )
            val actions = NeteaseSongActionsRepository(api) { session }
            val result = actions.heartList(seedId = 101L, playlistId = 9001L)
            assertEquals(9001L, result.playlistId)
            assertEquals(778899L, result.uid)
            assertEquals(listOf(202L), result.songs.map(Song::id))
        }
    }
}
