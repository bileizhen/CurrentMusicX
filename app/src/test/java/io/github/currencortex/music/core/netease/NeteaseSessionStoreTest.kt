package io.github.currencortex.music.core.netease

import io.github.currencortex.music.core.network.ApiJson
import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.data.binding.BoundProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NeteaseSessionStoreTest {
    private class FlakyTokenStore(initial: String? = null) : TokenStore {
        @Volatile var stored: String? = initial
        @Volatile var failRead: Boolean = false
        @Volatile var writeCount: Int = 0
        @Volatile var clearCount: Int = 0

        override fun read(): String? {
            if (failRead) throw IllegalStateException("Keystore temporarily unavailable")
            return stored
        }

        override fun write(token: String) {
            writeCount++
            stored = token
        }

        override fun clear() {
            clearCount++
            stored = null
        }
    }

    private fun encodedCredential(musicU: String, uid: Long = 12345L, nickname: String = "Tester"): String =
        ApiJson.encodeToString(
            NeteaseCredential.serializer(),
            NeteaseCredential(
                cookies = mapOf("MUSIC_U" to musicU, "__csrf" to "csrf-1"),
                profile = BoundProfile(uid = uid, nickname = nickname),
                deviceId = "device-fixed-1",
            ),
        )

    @Test
    fun transientVaultReadFailureDoesNotLetAnonymousCookiesOverwriteSavedSession() = runBlocking {
        val initialJson = encodedCredential("vip-secret-cookie")
        val vault = FlakyTokenStore(initial = initialJson).apply { failRead = true }
        val failures = mutableListOf<String>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val store = NeteaseSessionStore(vault, scope, onVaultReadFailure = { failures += it })
            store.ready.await()

            assertFalse(store.state.value.loggedIn)
            assertEquals(listOf("IllegalStateException"), failures)
            assertEquals(0, vault.writeCount)

            val anonSession = store.snapshot()
            assertTrue(anonSession.credential.cookies["MUSIC_U"].isNullOrBlank())
            assertEquals(0, vault.writeCount)

            // Anonymous Set-Cookie (e.g. NMTID) must remain in memory only while the vault is unread.
            store.updateCookies(mapOf("NMTID" to "anon-nmtid-1"), anonSession)
            assertEquals(0, vault.writeCount)
            assertEquals(initialJson, vault.stored)
            assertFalse(store.state.value.loggedIn)

            // Once Keystore recovers, the next snapshot restores the saved MUSIC_U session intact.
            vault.failRead = false
            val recovered = store.snapshot()
            assertEquals("vip-secret-cookie", recovered.credential.cookies["MUSIC_U"])
            assertEquals(12345L, recovered.credential.profile?.uid)
            assertEquals("device-fixed-1", recovered.credential.deviceId)
            assertTrue(store.state.value.loggedIn)
            assertEquals(12345L, store.state.value.profile?.uid)
            assertTrue(store.state.value.revision > 0L)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun updateCookiesRecoversSavedSessionWhenVaultBecomesReadable() = runBlocking {
        val initialJson = encodedCredential("vip-secret-cookie-2", uid = 67890L)
        val vault = FlakyTokenStore(initial = initialJson).apply { failRead = true }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val store = NeteaseSessionStore(vault, scope)
            store.ready.await()
            val anonSession = store.snapshot()
            assertFalse(store.state.value.loggedIn)

            // Vault becomes readable before an anonymous request tries to save NMTID.
            vault.failRead = false
            store.updateCookies(mapOf("NMTID" to "anon-nmtid-2"), anonSession)

            assertEquals(0, vault.writeCount)
            assertEquals(initialJson, vault.stored)
            assertTrue(store.state.value.loggedIn)
            assertEquals(67890L, store.state.value.profile?.uid)
            assertEquals("vip-secret-cookie-2", store.snapshot().credential.cookies["MUSIC_U"])
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun explicitLoginAndClearPersistEvenAfterPriorVaultReadFailure() = runBlocking {
        val vault = FlakyTokenStore(initial = encodedCredential("old-cookie")).apply { failRead = true }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val store = NeteaseSessionStore(vault, scope)
            store.ready.await()
            val expected = store.snapshot()

            store.login(
                cookies = mapOf("MUSIC_U" to "fresh-login-cookie"),
                profile = BoundProfile(uid = 99L, nickname = "NewUser"),
                expected = expected,
            )
            assertEquals(1, vault.writeCount)
            assertTrue(store.state.value.loggedIn)
            assertEquals(99L, store.state.value.profile?.uid)
            assertTrue(vault.stored.orEmpty().contains("fresh-login-cookie"))

            store.clear()
            assertEquals(2, vault.writeCount)
            assertFalse(store.state.value.loggedIn)
            assertFalse(vault.stored.orEmpty().contains("fresh-login-cookie"))
        } finally {
            scope.cancel()
        }
    }
}
