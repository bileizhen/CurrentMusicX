package io.github.currencortex.music.core.netease

import io.github.currencortex.music.core.network.*
import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.data.binding.BoundProfile
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import java.util.UUID

data class NeteaseAccountState(val profile: BoundProfile? = null, val loggedIn: Boolean = false,
    val stale: Boolean = false, val revision: Long = 0)

@Serializable internal class NeteaseCredential(val cookies: Map<String, String> = emptyMap(),
    val profile: BoundProfile? = null, val deviceId: String = UUID.randomUUID().toString(), val stale: Boolean = false) {
    override fun toString() = "NeteaseCredential([redacted])"
}
internal class NeteaseSession(val credential: NeteaseCredential, val revision: Long) {
    override fun toString() = "NeteaseSession(revision=$revision, credentials=[redacted])"
}

/** Independent, device-local NetEase login. The vault is Android Keystore-backed in production. */
class NeteaseSessionStore(
    private val vault: TokenStore,
    scope: CoroutineScope,
    private val onVaultReadFailure: (String) -> Unit = {},
) {
    private val mutex = Mutex()
    @Volatile private var current = NeteaseCredential()
    @Volatile private var vaultLoaded = false
    val state = MutableStateFlow(NeteaseAccountState())
    val ready = CompletableDeferred<Unit>()
    init { scope.launch(Dispatchers.IO) {
        mutex.withLock {
            if (tryRestoreFromVaultLocked()) {
                // Keep the device identity across launches when storage is available.
                // Login and subsequent credential mutations still require a durable write.
                try { vault.write(ApiJson.encodeToString(NeteaseCredential.serializer(), current)) }
                catch (error: CancellationException) { throw error }
                catch (_: Exception) { /* Keep the restored session usable in memory. */ }
            }
            publish(0)
            ready.complete(Unit)
        }
    }.invokeOnCompletion { error -> if (error != null) ready.completeExceptionally(error) } }
    private fun tryRestoreFromVaultLocked(): Boolean {
        val loaded = try {
            vault.read()?.let { ApiJson.decodeFromString(NeteaseCredential.serializer(), it) }
                ?: NeteaseCredential()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // A temporarily unavailable Keystore must not block app startup or
            // allow anonymous cookies to overwrite an existing encrypted session.
            onVaultReadFailure(error.javaClass.simpleName)
            return false
        }
        current = loaded
        vaultLoaded = true
        return true
    }
    private fun publish(revision: Long) {
        state.value = NeteaseAccountState(current.profile, !current.cookies["MUSIC_U"].isNullOrBlank(), current.stale, revision)
    }
    suspend fun ensureLoaded() {
        ready.await()
        if (!vaultLoaded) snapshot()
    }
    internal suspend fun snapshot(): NeteaseSession {
        ready.await()
        if (!vaultLoaded) {
            withContext(Dispatchers.IO) {
                mutex.withLock {
                    if (!vaultLoaded && tryRestoreFromVaultLocked()) {
                        val recoveredAuth = !current.cookies["MUSIC_U"].isNullOrBlank()
                        publish(state.value.revision + if (recoveredAuth) 1 else 0)
                    }
                }
            }
        }
        return mutex.withLock { NeteaseSession(current, state.value.revision) }
    }
    internal fun check(expected: NeteaseSession) {
        if (state.value.revision != expected.revision) throw ApiException(ErrorKind.NeteaseSessionChanged)
    }
    internal suspend fun login(cookies: Map<String, String>, profile: BoundProfile, expected: NeteaseSession,
        beforeCommit: () -> Unit = {}) {
        require(!cookies["MUSIC_U"].isNullOrBlank() && profile.uid > 0)
        ready.await()
        withContext(Dispatchers.IO) { mutex.withLock {
            check(expected)
            currentCoroutineContext().ensureActive()
            beforeCommit()
            val record = NeteaseCredential(cookies, profile, current.deviceId)
            vault.write(ApiJson.encodeToString(NeteaseCredential.serializer(), record))
            vaultLoaded = true
            current = record; publish(state.value.revision + 1)
        } }
    }
    internal suspend fun updateCookies(cookies: Map<String, String>, expected: NeteaseSession) {
        if (cookies.isEmpty()) return
        withContext(Dispatchers.IO) { mutex.withLock {
            check(expected)
            if (!vaultLoaded) {
                if (tryRestoreFromVaultLocked()) {
                    if (!current.cookies["MUSIC_U"].isNullOrBlank()) {
                        publish(state.value.revision + 1)
                        return@withLock
                    }
                } else {
                    // Keep anonymous cookies in memory only until the vault is readable again.
                    val merged = current.cookies + cookies.filterValues { it.isNotBlank() }
                    if (merged == current.cookies) return@withLock
                    val authChanged = current.cookies["MUSIC_U"] != merged["MUSIC_U"]
                    current = NeteaseCredential(merged, current.profile, current.deviceId, current.stale)
                    if (authChanged) publish(state.value.revision + 1)
                    return@withLock
                }
            }
            val merged = current.cookies + cookies.filterValues { it.isNotBlank() }
            if (merged == current.cookies) return@withLock
            val record = NeteaseCredential(merged, current.profile, current.deviceId, current.stale)
            vault.write(ApiJson.encodeToString(NeteaseCredential.serializer(), record))
            val authChanged = current.cookies["MUSIC_U"] != merged["MUSIC_U"]
            current = record; publish(state.value.revision + if (authChanged) 1 else 0)
        } }
    }
    internal suspend fun markStale(expected: NeteaseSession) = withContext(Dispatchers.IO) { mutex.withLock {
        check(expected)
        if (current.stale || !state.value.loggedIn) return@withLock
        val record = NeteaseCredential(current.cookies, current.profile, current.deviceId, stale = true)
        if (vaultLoaded) vault.write(ApiJson.encodeToString(NeteaseCredential.serializer(), record))
        current = record; publish(state.value.revision + 1)
    } }
    suspend fun clear() { ready.await(); withContext(Dispatchers.IO) { mutex.withLock {
        val record = NeteaseCredential(deviceId = current.deviceId)
        vault.write(ApiJson.encodeToString(NeteaseCredential.serializer(), record))
        vaultLoaded = true
        current = record; publish(state.value.revision + 1)
    } } }
}
