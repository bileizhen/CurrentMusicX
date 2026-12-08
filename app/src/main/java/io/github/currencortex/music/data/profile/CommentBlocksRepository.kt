package io.github.currencortex.music.data.profile

import android.content.Context
import io.github.currencortex.music.core.network.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable internal data class CommentBlockedUser(val id: Long, val nickname: String = "", val avatar: String = "")
@Serializable private data class CommentBlocksPage(val users: List<CommentBlockedUser>)
internal data class CommentBlockOwner(val server: String, val id: Long) {
    val key get() = "$server|$id"
}

/** Community comment preferences belong to the project server and account. */
internal class CommentBlocksRepository(context: Context, suffix: String, private val api: ApiClient,
    private val session: () -> RequestSession, private val accountId: () -> Long?) {
    private val preferences = context.getSharedPreferences("comment-blocks$suffix", Context.MODE_PRIVATE)
    private val writes = Mutex()
    private val changes = MutableStateFlow(0L)
    val revision = changes.asStateFlow()

    fun owner(): CommentBlockOwner? {
        val current = session()
        val id = accountId()?.takeIf { it > 0 } ?: return null
        return if (current.token.isNullOrBlank()) null else CommentBlockOwner(ServerUrl.normalize(current.server), id)
    }

    fun cached(owner: CommentBlockOwner?): List<CommentBlockedUser> {
        if (owner == null) return emptyList()
        val value = preferences.getString(owner.key, null) ?: return emptyList()
        return try { ApiJson.decodeFromString<CommentBlocksPage>(value).users }
        catch (_: kotlinx.serialization.SerializationException) { emptyList() }
    }

    private fun checkOwner(expected: RequestSession, owner: CommentBlockOwner) {
        if (session() != expected || owner() != owner) throw ApiException(ErrorKind.Unauthorized)
    }

    private fun save(owner: CommentBlockOwner, page: CommentBlocksPage) {
        if (cached(owner) == page.users) return
        preferences.edit().putString(owner.key, ApiJson.encodeToString(CommentBlocksPage.serializer(), page)).apply()
        changes.value += 1
    }

    suspend fun refresh(owner: CommentBlockOwner) = withContext(Dispatchers.IO) {
        writes.withLock {
            val expected = session()
            checkOwner(expected, owner)
            val page = api.decode<CommentBlocksPage>(api.request("GET", "profile/comment-blocks",
                authenticated = true, expectedSession = expected, projectOnly = true))
            checkOwner(expected, owner)
            save(owner, page)
        }
    }

    suspend fun set(owner: CommentBlockOwner, user: CommentBlockedUser, blocked: Boolean) = withContext(Dispatchers.IO) {
        require(user.id > 0 && user.id != owner.id)
        writes.withLock {
            val expected = session()
            checkOwner(expected, owner)
            api.request(if (blocked) "PUT" else "DELETE", "profile/comment-blocks/${user.id}",
                authenticated = true, expectedSession = expected, projectOnly = true, retryConnection = false)
            checkOwner(expected, owner)
            val users = cached(owner).filterNot { it.id == user.id }
            save(owner, CommentBlocksPage(if (blocked) listOf(user) + users else users))
        }
    }
}
