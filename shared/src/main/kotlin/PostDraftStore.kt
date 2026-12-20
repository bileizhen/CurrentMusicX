package io.github.currencortex.music.data.profile

import io.github.currencortex.music.core.network.ApiJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.io.IOException
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

@Serializable
internal data class PostDraft(
    val title: String = "",
    val content: String = "",
    val attachments: List<PostAttachment> = emptyList(),
) {
    val isEmpty: Boolean get() = title.isEmpty() && content.isEmpty() && attachments.isEmpty()
    val canPublish: Boolean get() = title.validPostTitle() && content.postCharacterCount() in 1..POST_CONTENT_LIMIT
}

internal class PostDraftStore(private val scope: CoroutineScope, private val directory: Path) {
    private val pending = mutableMapOf<String, PendingDraft>()
    private class PendingDraft(val draft: PostDraft, val job: Job)

    // The owner key includes the server URL. Never interpret it as a path.
    private fun file(key: String): Path {
        val hash = MessageDigest.getInstance("SHA-256").digest(key.encodeToByteArray())
        return directory.resolve(java.util.HexFormat.of().formatHex(hash) + ".json")
    }

    suspend fun load(key: String): PostDraft = withContext(Dispatchers.IO) {
        synchronized(this@PostDraftStore) { pending[key]?.draft ?: read(key) }
    }

    private fun read(key: String): PostDraft {
        val path = file(key)
        if (Files.notExists(path)) return PostDraft()
        return try {
            ApiJson.decodeFromString<PostDraft>(Files.readString(path))
        } catch (e: SerializationException) {
            throw IOException("草稿格式错误", e)
        }
    }

    private fun persist(key: String, draft: PostDraft) {
        val path = file(key)
        if (draft.isEmpty) {
            Files.deleteIfExists(path)
            return
        }
        Files.createDirectories(directory)
        val temp = Files.createTempFile(directory, "draft-", ".tmp")
        try {
            Files.writeString(temp, ApiJson.encodeToString(PostDraft.serializer(), draft))
            Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    // Explicit save must finish before the editor closes, even if the app exits next.
    @Synchronized fun flush(key: String): Boolean {
        val current = pending[key] ?: return true
        return try {
            persist(key, current.draft)
            pending.remove(key)
            true
        } catch (_: IOException) {
            false // Keep the pending draft for a retry.
        }
    }

    @Synchronized fun save(key: String, draft: PostDraft) {
        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            if (!draft.isEmpty) delay(300)
            synchronized(this@PostDraftStore) {
                if (pending[key]?.job === coroutineContext[Job]) flush(key)
            }
        }
        pending.put(key, PendingDraft(draft, job))?.job?.cancel()
        job.start()
    }

    suspend fun clearPublished(key: String, draft: PostDraft) = withContext(Dispatchers.IO) {
        synchronized(this@PostDraftStore) {
            val current = pending[key]
            if (current != null && current.draft != draft) return@synchronized true
            current?.job?.cancel()
            pending.remove(key)
            try {
                if (current != null || read(key) == draft) Files.deleteIfExists(file(key))
                true
            } catch (_: IOException) {
                // A local cleanup failure must not turn a successful post into a retry.
                false
            }
        }
    }
}
