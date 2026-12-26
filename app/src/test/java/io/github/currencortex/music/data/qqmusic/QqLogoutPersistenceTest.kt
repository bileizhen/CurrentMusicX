package io.github.currencortex.music.data.qqmusic

import io.github.currencortex.music.core.network.ApiClient
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.core.security.TokenStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class QqLogoutPersistenceTest {
    private val store = object : TokenStore {
        @Volatile var value: String? =
            """{"saved":{"session":"{\"musicid\":1234,\"musickey\":\"test\"}","nickname":"QQ","uin":"1234"}}"""
        override fun read() = value
        override fun write(token: String) { value = token }
        override fun clear() { value = null }
    }
    private val requested = CompletableDeferred<Unit>()
    private val answer = CountDownLatch(1)

    private fun openApp() = QqMusicRepository(
        api = ApiClient({ "https://unused.invalid" }, { null }, {}),
        owner = { RequestSession("https://unused.invalid", null) },
        tokenStore = store,
        direct = QqDirectMusicClient(OkHttpClient.Builder().addInterceptor {
            requested.complete(Unit)
            answer.await(10, TimeUnit.SECONDS)
            throw IOException("offline")
        }.build()),
    )

    @Test fun leavingTheScreenDuringLogoutDoesNotSignInAgainOnTheNextLaunch() = runBlocking {
        val repository = openApp()
        assertTrue(repository.state.value.loggedIn)
        val screen = launch(Dispatchers.Default) { repository.logout() }
        requested.await()
        screen.cancel()
        answer.countDown()
        screen.join()

        assertFalse(repository.state.value.loggedIn)
        assertFalse(store.value.orEmpty().contains("musickey"))
        assertFalse(openApp().state.value.loggedIn)
    }

    @Test fun offlineLogoutStillForgetsTheSession() = runBlocking {
        answer.countDown()
        openApp().logout()
        assertFalse(openApp().state.value.loggedIn)
    }
}
