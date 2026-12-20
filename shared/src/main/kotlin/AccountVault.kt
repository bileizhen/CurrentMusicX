package io.github.currencortex.music.data.auth

import io.github.currencortex.music.core.network.ApiJson
import io.github.currencortex.music.core.security.TokenStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import java.security.MessageDigest

/** Public metadata only. Credentials reside in separate Keystore-encrypted files. */
@Serializable data class SavedAccount(val key: String, val id: Long, val server: String,
    val username: String = "", val nickname: String = "", val avatar: String = "",
    val isAdmin: Boolean = false, val isSuper: Boolean = false, val title: String = "",
    val level: Int? = null, val points: Long? = null, val isOwner: Boolean = false) {
    fun account() = Account(id, nickname.ifBlank { username }, username, avatar, isAdmin, isSuper, title, level, points, isOwner)
}
interface AccountVault {
    val accounts: StateFlow<List<SavedAccount>>
    suspend fun current(): SavedAccount?
    suspend fun remember(server: String, user: UserDto, token: String)
    suspend fun credential(key: String): Pair<SavedAccount, String>?
    suspend fun select(key: String)
    suspend fun detach(forget: Boolean)
    suspend fun remove(key: String)
}
