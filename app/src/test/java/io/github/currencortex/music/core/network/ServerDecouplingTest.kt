package io.github.currencortex.music.core.network

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import io.github.currencortex.music.core.netease.NeteaseEndpoints
import io.github.currencortex.music.core.netease.NeteaseGateway
import io.github.currencortex.music.core.netease.NeteaseSessionStore
import io.github.currencortex.music.core.netease.NeteaseTransport
import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.data.binding.BindingRepository
import io.github.currencortex.music.data.binding.ProjectBindingSyncState
import io.github.currencortex.music.data.library.LibraryRepository
import io.github.currencortex.music.data.library.NeteaseLibraryRepository
import io.github.currencortex.music.data.library.PrimaryMusicLibrary
import io.github.currencortex.music.data.settings.MusicSettingsRepository
import io.github.currencortex.music.data.song.MusicRepository
import io.github.currencortex.music.data.song.NeteaseSongActionsRepository
import io.github.currencortex.music.data.song.SearchBackend
import io.github.currencortex.music.data.song.SongCommentsRepository
import io.github.currencortex.music.data.song.CommentSort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.Proxy
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class ServerDecouplingTest {
    private class MemoryTokenStore : TokenStore {
        @Volatile private var value: String? = null
        override fun read(): String? = value
        override fun write(token: String) { value = token }
        override fun clear() { value = null }
    }

    private class MemoryPreferencesDataStore : DataStore<Preferences> {
        private val mutex = Mutex()
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            mutex.withLock { transform(state.value).also { state.value = it } }
    }

    private fun localHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .writeTimeout(3, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    private fun neteaseGateway(neteaseServer: MockWebServer, scope: CoroutineScope): NeteaseGateway {
        val base = neteaseServer.url("/").toString()
        val sessions = NeteaseSessionStore(MemoryTokenStore(), scope)
        val transport = NeteaseTransport(
            sessions = sessions,
            endpoints = NeteaseEndpoints(web = base, desktop = base, clientLog = base),
            client = localHttpClient(),
        )
        return NeteaseGateway(transport)
    }

    @Test fun neteaseQrAndSmsLoginWorkWithoutCurrentMusicAccountOrReachableServer() = runBlocking {
        val projectServer = MockWebServer()
        val neteaseServer = MockWebServer()
        projectServer.start()
        neteaseServer.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            projectServer.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(503)
            }
            neteaseServer.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/eapi/login/qrcode/unikey" -> MockResponse().setBody("""{"code":200,"unikey":"qr-key-123"}""")
                    "/eapi/login/qrcode/client/login" -> MockResponse()
                        .addHeader("Set-Cookie", "MUSIC_U=qr-music-u; Path=/; Max-Age=86400")
                        .setBody("""{"code":803,"profile":{"userId":1001,"nickname":"DirectQR","avatarUrl":"https://img.example/qr.jpg","backgroundUrl":"https://img.example/bg.jpg"}}""")
                    "/weapi/sms/captcha/sent" -> MockResponse().setBody("""{"code":200,"data":true}""")
                    "/eapi/middle/captcha/sent/v1" -> MockResponse().setBody("""{"code":200,"data":true}""")
                    "/weapi/w/login/cellphone" -> MockResponse()
                        .addHeader("Set-Cookie", "MUSIC_U=sms-music-u; Path=/; Max-Age=86400")
                        .setBody("""{"code":200,"profile":{"userId":1002,"nickname":"DirectSMS","avatarUrl":"https://img.example/sms.jpg","backgroundUrl":"https://img.example/bg2.jpg"}}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val serverUrl = projectServer.url("/").toString()
            val gateway = neteaseGateway(neteaseServer, scope)
            gateway.sessions.ready.await()
            val api = ApiClient(
                server = { serverUrl },
                token = { null },
                onUnauthorized = {},
                client = localHttpClient(),
                netease = gateway,
                nativeMedia = { false },
                currentMusicAccountReady = { false },
            )
            val session = { RequestSession(serverUrl, null, gateway.sessions.state.value.revision) }
            val binding = BindingRepository(api, session, syncScope = scope) {}

            val initial = binding.status()
            assertFalse(initial.bound)

            val loginSession = RequestSession(serverUrl, null)
            val key = binding.qrKey(loginSession)
            assertEquals("qr-key-123", key)
            val qrStatus = binding.qrStatus(key, loginSession)
            assertEquals(803, qrStatus.code)
            assertTrue(gateway.sessions.state.value.loggedIn)
            assertEquals(1001L, gateway.sessions.state.value.profile?.uid)
            assertEquals(ProjectBindingSyncState(), binding.projectBindingSync.value)

            binding.sendCode("13800138000", "86", alternate = false, expected = loginSession)
            binding.sendCode("13800138000", "86", alternate = true, expected = loginSession)
            binding.bindPhone("13800138000", "1234", "86", expected = loginSession)
            assertEquals(1002L, gateway.sessions.state.value.profile?.uid)
            assertEquals(ProjectBindingSyncState(), binding.projectBindingSync.value)

            binding.unbind(loginSession)
            assertFalse(gateway.sessions.state.value.loggedIn)
            assertEquals(0, projectServer.requestCount)
        } finally {
            scope.cancel()
            projectServer.shutdown()
            neteaseServer.shutdown()
        }
    }

    @Test fun projectOnlyRoutesStillRequireCurrentMusicAccount() = runBlocking {
        val projectServer = MockWebServer()
        val neteaseServer = MockWebServer()
        projectServer.start()
        neteaseServer.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val serverUrl = projectServer.url("/").toString()
            val gateway = neteaseGateway(neteaseServer, scope)
            gateway.sessions.ready.await()
            val nativeApi = ApiClient(
                server = { serverUrl },
                token = { null },
                onUnauthorized = {},
                client = localHttpClient(),
                netease = gateway,
                currentMusicAccountReady = { false },
            )
            try {
                nativeApi.request("POST", "ncmbind/import", body = buildJsonObject {
                    put("cookie", "MUSIC_U=abc"); put("expectedNcmUid", 1001L)
                }, authenticated = true, projectOnly = true)
                fail("Expected ncmbind/import to require CurrentMusic account")
            } catch (error: ApiException) {
                assertEquals(ErrorKind.CurrentMusicAccountRequired, error.kind)
            }
            try {
                nativeApi.request("GET", "audio-sources", authenticated = true)
                fail("Expected audio-sources to require CurrentMusic login")
            } catch (error: ApiException) {
                assertEquals(ErrorKind.Unauthorized, error.kind)
            }

            val proxyOnlyApi = ApiClient(
                server = { serverUrl },
                token = { null },
                onUnauthorized = {},
                client = localHttpClient(),
                netease = null,
                currentMusicAccountReady = { false },
            )
            try {
                proxyOnlyApi.request("POST", "ncmbind/qr/key", authenticated = true)
                fail("Expected non-native QR login to still require CurrentMusic account")
            } catch (error: ApiException) {
                assertEquals(ErrorKind.CurrentMusicAccountRequired, error.kind)
            }
            assertEquals(0, projectServer.requestCount)
        } finally {
            scope.cancel()
            projectServer.shutdown()
            neteaseServer.shutdown()
        }
    }

    @Test fun bindingStatusFallsBackLocallyAndLoginDoesNotBlockWhenProjectServerIsDown() = runBlocking {
        val projectServer = MockWebServer()
        val neteaseServer = MockWebServer()
        projectServer.start()
        neteaseServer.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            projectServer.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(503)
            }
            neteaseServer.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/eapi/login/qrcode/unikey" -> MockResponse().setBody("""{"code":200,"unikey":"qr-offline-1"}""")
                    "/eapi/login/qrcode/client/login" -> MockResponse()
                        .addHeader("Set-Cookie", "MUSIC_U=offline-u; Path=/; Max-Age=86400")
                        .setBody("""{"code":803,"profile":{"userId":2001,"nickname":"OfflineOk","avatarUrl":"https://img.example/u.jpg","backgroundUrl":"https://img.example/b.jpg"}}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val serverUrl = projectServer.url("/").toString()
            val gateway = neteaseGateway(neteaseServer, scope)
            gateway.sessions.ready.await()
            val api = ApiClient(
                server = { serverUrl },
                token = { "cm-token" },
                onUnauthorized = {},
                client = localHttpClient(),
                netease = gateway,
                nativeMedia = { false },
                currentMusicAccountReady = { false },
            )
            val session = { RequestSession(serverUrl, "cm-token", gateway.sessions.state.value.revision) }
            val binding = BindingRepository(api, session, syncScope = scope) {}

            // Cached CurrentMusic token + dead server must still allow checking status and signing into NetEase locally.
            val before = binding.status()
            assertFalse(before.bound)
            assertNull(binding.state.value)

            val loginSession = RequestSession(serverUrl, "cm-token")
            val key = binding.qrKey(loginSession)
            assertEquals("qr-offline-1", key)
            val status = binding.qrStatus(key, loginSession)
            assertEquals(803, status.code)
            assertTrue(gateway.sessions.state.value.loggedIn)
            assertEquals(2001L, gateway.sessions.state.value.profile?.uid)
        } finally {
            scope.cancel()
            projectServer.shutdown()
            neteaseServer.shutdown()
        }
    }

    @Test fun cloudBindingOutageFallbackIsTransientAndRecoversOnRefreshAndExpiry() = runBlocking {
        val projectServer = MockWebServer()
        val neteaseServer = MockWebServer()
        projectServer.start()
        neteaseServer.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            var serverHealthy = false
            projectServer.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when {
                    !serverHealthy -> MockResponse().setResponseCode(503)
                    request.path == "/ncmbind" -> MockResponse().setBody(
                        """{"bound":true,"stale":false,"profile":{"uid":8888,"nickname":"CloudUser","avatar":""}}"""
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val serverUrl = projectServer.url("/").toString()
            val gateway = neteaseGateway(neteaseServer, scope)
            gateway.sessions.ready.await()
            val api = ApiClient(
                server = { serverUrl },
                token = { "cm-token" },
                onUnauthorized = {},
                client = localHttpClient(),
                netease = gateway,
                nativeMedia = { false },
            )
            val session = { RequestSession(serverUrl, "cm-token", gateway.sessions.state.value.revision) }
            val fakeClock = AtomicLong(1_000_000_000L)
            val binding = BindingRepository(api, session, syncScope = scope, clock = fakeClock::get) {}
            val library = LibraryRepository(api, { 10L }, session)
            val actions = NeteaseSongActionsRepository(api, session = session)
            val neteaseLibrary = NeteaseLibraryRepository(api, binding, actions, session)
            val settings = MusicSettingsRepository(MemoryPreferencesDataStore(), scope)
            val primary = PrimaryMusicLibrary(library, neteaseLibrary, binding, settings, scope)

            // Outage returns transient unbound state without poisoning authoritative state.
            assertFalse(primary.resolveNetease())
            assertNull(binding.state.value)
            assertEquals(1, projectServer.requestCount)

            // Burst calls within the cooldown window do not repeatedly hammer a down server.
            fakeClock.addAndGet(TimeUnit.SECONDS.toNanos(5))
            assertFalse(primary.resolveLikeNetease())
            assertEquals(1, projectServer.requestCount)

            // Explicit refresh clears the outage fallback and recovers as soon as the server returns.
            serverHealthy = true
            binding.clearOutageFallback()
            assertTrue(primary.resolveNetease())
            assertTrue(primary.resolveLikeNetease())
            assertEquals(8888L, binding.state.value?.profile?.uid)
            assertEquals(2, projectServer.requestCount)

            // Separate session verifies automatic recovery once the 30s outage cooldown expires.
            serverHealthy = false
            binding.clearSession()
            assertFalse(binding.cachedStatus().bound)
            assertNull(binding.state.value)
            assertEquals(3, projectServer.requestCount)

            serverHealthy = true
            fakeClock.addAndGet(TimeUnit.SECONDS.toNanos(31))
            val recovered = binding.cachedStatus()
            assertTrue(recovered.bound)
            assertEquals(8888L, recovered.profile?.uid)
            assertEquals(8888L, binding.state.value?.profile?.uid)
            assertEquals(4, projectServer.requestCount)
        } finally {
            scope.cancel()
            projectServer.shutdown()
            neteaseServer.shutdown()
        }
    }

    @Test fun searchFallsBackToNativeOnAnyProjectFailureAndRespectsCooldown() = runBlocking {
        val projectServer = MockWebServer()
        val neteaseServer = MockWebServer()
        projectServer.start()
        neteaseServer.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            var projectHealthy = false
            projectServer.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    if (!projectHealthy) MockResponse().setResponseCode(403).setBody("<html>blocked</html>")
                    else MockResponse().setBody(
                        """{"code":200,"songs":[{"ncm_id":77,"name":"ProjectSong","artists":"ArtistP","album":"AlbumP","pic":"","duration":200000,"mv":0}],"totals":{"song":1},"hasMore":{"song":false}}"""
                    )
            }
            neteaseServer.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/eapi/cloudsearch/pc" -> MockResponse().setBody(
                        """{"code":200,"result":{"songs":[{"id":88,"name":"NativeSong","ar":[{"id":1,"name":"ArtistN"}],"al":{"id":2,"name":"AlbumN","picUrl":"https://img.example/n.jpg"},"dt":180000,"mv":0}],"songCount":1}}"""
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val serverUrl = projectServer.url("/").toString()
            val gateway = neteaseGateway(neteaseServer, scope)
            gateway.sessions.ready.await()
            val api = ApiClient(
                server = { serverUrl },
                token = { null },
                onUnauthorized = {},
                client = localHttpClient(),
                netease = gateway,
            )
            val fakeClock = AtomicLong(1_000_000_000L)
            val music = MusicRepository(api, clock = fakeClock::get)

            val first = music.search("hello") as AppResult.Success
            assertEquals(SearchBackend.NATIVE, first.value.backend)
            assertEquals(88L, first.value.songs.single().id)
            assertEquals(1, projectServer.requestCount)

            // Within the 3-minute cooldown, subsequent searches bypass the failing server entirely.
            fakeClock.addAndGet(TimeUnit.SECONDS.toNanos(30))
            val second = music.search("world") as AppResult.Success
            assertEquals(SearchBackend.NATIVE, second.value.backend)
            assertEquals(1, projectServer.requestCount)

            // Once the cooldown expires and the server recovers, project search resumes.
            projectHealthy = true
            fakeClock.addAndGet(TimeUnit.MINUTES.toNanos(4))
            val third = music.search("recovered") as AppResult.Success
            assertEquals(SearchBackend.PROJECT, third.value.backend)
            assertEquals(77L, third.value.songs.single().id)
            assertEquals(2, projectServer.requestCount)
        } finally {
            scope.cancel()
            projectServer.shutdown()
            neteaseServer.shutdown()
        }
    }

    @Test fun commentsWorkAnonymouslyAndFallBackWhenProjectServerIsDown() = runBlocking {
        val projectServer = MockWebServer()
        val neteaseServer = MockWebServer()
        projectServer.start()
        neteaseServer.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            projectServer.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(503)
            }
            neteaseServer.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/eapi/v2/resource/comments" -> MockResponse().setBody(
                        """{"code":200,"data":{"comments":[{"commentId":"555","content":"Direct comment","time":1700000000000,"likedCount":12,"user":{"userId":9,"nickname":"Alice","avatarUrl":""}}],"totalCount":1,"hasMore":false}}"""
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val serverUrl = projectServer.url("/").toString()
            val gateway = neteaseGateway(neteaseServer, scope)
            gateway.sessions.ready.await()
            var currentToken: String? = null
            val api = ApiClient(
                server = { serverUrl },
                token = { currentToken },
                onUnauthorized = {},
                client = localHttpClient(),
                netease = gateway,
                nativeMedia = { false },
            )
            val comments = SongCommentsRepository(api) { RequestSession(serverUrl, currentToken, gateway.sessions.state.value.revision) }

            // Anonymous read goes straight to NetEase with zero project server traffic.
            val anonymousPage = comments.comments(12345L, CommentSort.RECOMMENDED)
            assertEquals("Direct comment", anonymousPage.comments.single().content)
            assertEquals(0, projectServer.requestCount)

            // Anonymous write asks for NetEase login, never CurrentMusic login.
            try {
                comments.send(12345L, "hello")
                fail("Expected anonymous comment send to require NetEase login")
            } catch (error: ApiException) {
                assertEquals(ErrorKind.NeteaseBindingRequired, error.kind)
            }
            assertEquals(0, projectServer.requestCount)

            // Cached CurrentMusic token + dead server falls back cleanly to NetEase for GET.
            currentToken = "cm-token"
            val fallbackPage = comments.comments(12345L, CommentSort.HOT)
            assertEquals("Direct comment", fallbackPage.comments.single().content)
            assertEquals(1, projectServer.requestCount)
        } finally {
            scope.cancel()
            projectServer.shutdown()
            neteaseServer.shutdown()
        }
    }

    @Test fun mvSourceDailyRecentPublicActionsAndPrimaryLibraryWorkWithoutProjectServer() = runBlocking {
        val projectServer = MockWebServer()
        val neteaseServer = MockWebServer()
        projectServer.start()
        neteaseServer.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            projectServer.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(503)
            }
            neteaseServer.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/weapi/song/enhance/play/mv/url" -> MockResponse().setBody(
                        """{"code":200,"data":{"id":99,"url":"https://video.example/mv-1080.mp4"}}"""
                    )
                    "/weapi/personalized/newsong" -> MockResponse().setBody(
                        """{"code":200,"result":[{"song":{"id":301,"name":"DailySong","artists":[{"id":1,"name":"Singer"}],"album":{"id":2,"name":"Alb","picUrl":"https://img.example/d.jpg"},"duration":210000,"mvid":0}}]}"""
                    )
                    "/eapi/song/red/count" -> MockResponse().setBody("""{"code":200,"data":{"count":42000}}""")
                    "/eapi/login/qrcode/client/login" -> MockResponse()
                        .addHeader("Set-Cookie", "MUSIC_U=lib-u; Path=/; Max-Age=86400")
                        .setBody("""{"code":803,"profile":{"userId":3001,"nickname":"LibUser","avatarUrl":"","backgroundUrl":""}}""")
                    "/weapi/user/playlist" -> MockResponse().setBody(
                        """{"code":200,"more":false,"playlist":[{"id":5001,"name":"My NetEase List","description":"","coverImgUrl":"https://img.example/pl.jpg","creator":{"userId":3001},"trackCount":10,"specialType":0,"subscribed":false}]}"""
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val serverUrl = projectServer.url("/").toString()
            val gateway = neteaseGateway(neteaseServer, scope)
            gateway.sessions.ready.await()
            assertTrue(gateway.handles("ncm/mv/url", nativeMedia = false))

            var currentToken: String? = null
            var currentAccountId = 0L
            val api = ApiClient(
                server = { serverUrl },
                token = { currentToken },
                onUnauthorized = {},
                client = localHttpClient(),
                netease = gateway,
                nativeMedia = { false },
            )
            val session = { RequestSession(serverUrl, currentToken, gateway.sessions.state.value.revision) }
            val library = LibraryRepository(api, { currentAccountId }, session)
            val actions = NeteaseSongActionsRepository(api, session = session)
            val binding = BindingRepository(api, session, syncScope = scope) {}
            val neteaseLibrary = NeteaseLibraryRepository(api, binding, actions, session)

            // MV URL works natively without CurrentMusic account and even when nativeMedia=false (e.g. LX source).
            assertEquals("https://video.example/mv-1080.mp4", library.mvSource(99L, 1080))
            assertEquals(0, projectServer.requestCount)

            // Cached CurrentMusic token + dead server: daily, recent, and public likeCount still succeed via NetEase.
            currentToken = "cm-token"
            currentAccountId = 10L
            val daily = library.daily(fresh = true)
            assertEquals(301L, daily.songs.single().id)
            assertEquals(emptyList<Long>(), library.recent(fresh = true).map { it.id })
            assertEquals(42000L, actions.likeCount(301L, fresh = true))

            // Without a CurrentMusic account, PrimaryMusicLibrary always uses local NetEase playlists even if neteaseMainLibrary=false.
            currentToken = null
            currentAccountId = 0L
            val settings = MusicSettingsRepository(MemoryPreferencesDataStore(), scope)
            settings.setNeteaseMainLibrary(false)
            val primary = PrimaryMusicLibrary(library, neteaseLibrary, binding, settings, scope)

            val loginSession = RequestSession(serverUrl, null)
            binding.qrStatus("key", loginSession)
            assertTrue(primary.resolveNetease())
            val playlists = primary.playlists(fresh = true)
            assertEquals(listOf(5001L), playlists.map { it.id })
            assertNull(binding.projectBindingSync.value.error)
        } finally {
            scope.cancel()
            projectServer.shutdown()
            neteaseServer.shutdown()
        }
    }
}
