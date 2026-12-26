package io.github.currencortex.music.data.feedback

import io.github.currencortex.music.core.network.ApiJson
import io.github.currencortex.music.core.security.TokenStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** Only keep a summary once published. Attachments and the retry payload stay out of history. */
@Serializable
internal data class FeedbackRecord(
    val requestId: String,
    val issueNumber: Int,
    val startedAt: Long,
    val title: String,
    val suggestion: Boolean,
    val hasDiagnostics: Boolean,
    val mediaCount: Int,
    val exportAppLogs: Boolean = false,
    val exportAudio: Boolean = false,
    val progress: FeedbackProgress? = null,
    val description: String? = null,
    val lastRefreshFailureAt: Long = 0L,
) {
    val handled get() = progress?.status == FeedbackResolution.COMPLETED || progress?.status == FeedbackResolution.CLOSED
    val issueUrl get() = "$FEEDBACK_ISSUES_URL/$issueNumber"
}

private const val CLOSED_REFRESH_MS = 24L * 60 * 60 * 1000
private const val OPEN_REFRESH_MS = 15L * 60 * 1000
private const val FAILED_RETRY_MS = 5L * 60 * 1000

/** Keep the last successful check visible, but give other reports a turn after a failure. */
internal fun feedbackRefreshBatch(
    records: List<FeedbackRecord>,
    refreshing: Set<String>,
    now: Long = System.currentTimeMillis(),
): List<FeedbackRecord> = records.filter { record ->
    val checked = record.progress?.checkedAt
    val interval = when {
        record.progress?.releaseLookupFailed == true -> FeedbackProgressClient.RELEASE_RETRY_MS
        record.handled -> CLOSED_REFRESH_MS
        else -> OPEN_REFRESH_MS
    }
    record.requestId !in refreshing &&
        (checked == null || now - checked !in 0 until interval) &&
        (record.lastRefreshFailureAt == 0L || now - record.lastRefreshFailureAt !in 0 until FAILED_RETRY_MS)
}.sortedBy { record ->
    // Ignore timestamps in the future after a wall-clock correction.
    maxOf(record.progress?.checkedAt?.takeIf { it <= now } ?: 0L,
        record.lastRefreshFailureAt.takeIf { it <= now } ?: 0L)
}.take(3)

/** Serialize read/modify/write so a late network reply cannot overwrite a newer submission. */
internal class FeedbackHistory(private val storage: (FeedbackOwner) -> TokenStore) {
    private val lock = Mutex()
    private val records = MutableStateFlow<Map<FeedbackOwner, List<FeedbackRecord>>>(emptyMap())
    val state = records.asStateFlow()

    suspend fun load(owner: FeedbackOwner) = change(owner) { it }

    suspend fun publish(owner: FeedbackOwner, record: FeedbackRecord) = change(owner) { entries ->
        if (entries.any { it.requestId == record.requestId }) entries
        else (listOf(record) + entries).take(100)
    }

    suspend fun updateProgress(owner: FeedbackOwner, requestId: String, progress: FeedbackProgress) =
        change(owner) { entries ->
            entries.map { record ->
                if (record.requestId != requestId) return@map record
                val previous = record.progress
                // Only the release index failed. Keep the link for this PR, never for a replacement PR.
                val updated = if (progress.releaseLookupFailed && previous?.pullRequest == progress.pullRequest) {
                    progress.copy(releaseTag = previous?.releaseTag)
                } else progress
                record.copy(progress = updated, lastRefreshFailureAt = 0L)
            }
        }

    suspend fun recordRefreshFailure(owner: FeedbackOwner, requestId: String, now: Long = System.currentTimeMillis()) =
        change(owner) { entries ->
            entries.map { if (it.requestId == requestId) it.copy(lastRefreshFailureAt = now) else it }
        }

    suspend fun remove(owner: FeedbackOwner, requestId: String) = change(owner) { entries ->
        entries.filterNot { it.requestId == requestId }
    }

    private suspend fun change(
        owner: FeedbackOwner,
        edit: (List<FeedbackRecord>) -> List<FeedbackRecord>,
    ): List<FeedbackRecord> = withContext(Dispatchers.IO) {
        lock.withLock {
            val saved = records.value[owner] ?: storage(owner).read()?.let {
                ApiJson.decodeFromString<List<FeedbackRecord>>(it)
            }.orEmpty()
            val next = edit(saved)
            if (next != saved) storage(owner).write(ApiJson.encodeToString(next))
            records.update { it + (owner to next) }
            next
        }
    }
}
