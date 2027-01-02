import io.github.currencortex.music.core.network.ApiClient
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.data.qqmusic.QqDirectMusicClient
import io.github.currencortex.music.data.qqmusic.QqMusicRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Leaving the account page while QQ Music is signing out must not sign the user in again on the next launch. */
internal fun qqLogoutPersistenceCheck() {
    val store = object : TokenStore {
        @Volatile var value: String? =
            """{"saved":{"session":"{\"musicid\":1234,\"musickey\":\"test\"}","nickname":"QQ","uin":"1234"}}"""
        override fun read() = value
        override fun write(token: String) { value = token }
        override fun clear() { value = null }
    }
    val saved = store.value
    val requested = CountDownLatch(1)
    val answer = CountDownLatch(1)
    val http = OkHttpClient.Builder().addInterceptor {
        requested.countDown()
        answer.await(10, TimeUnit.SECONDS)
        throw IOException("offline")
    }.build()
    fun openApp() = QqMusicRepository(
        api = ApiClient({ "https://unused.invalid" }, { null }, {}),
        owner = { RequestSession("https://unused.invalid", null) },
        tokenStore = store,
        direct = QqDirectMusicClient(http),
    )
    try {
        runBlocking {
            val repository = openApp()
            check(repository.state.value.loggedIn)
            val page = launch(Dispatchers.Default) { repository.logout() }
            check(requested.await(5, TimeUnit.SECONDS)) { "sign-out was not sent" }
            page.cancel()
            answer.countDown()
            page.join()
            check(!repository.state.value.loggedIn)
            check("musickey" !in store.value.orEmpty()) { "the signed-out session is still saved" }
            check(!openApp().state.value.loggedIn)

            // Signing out offline without leaving the page forgets the session as before.
            store.value = saved
            openApp().logout()
            check(!openApp().state.value.loggedIn)
        }
    } finally {
        answer.countDown()
        http.dispatcher.executorService.shutdown()
    }
    println("PASS QqLogoutPersistenceCheck")
}
