package io.github.currencortex.music.feature.settings

import android.os.SystemClock
import android.util.Base64
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.logging.DiagnosticExporter
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.data.feedback.FEEDBACK_CONTENT_LENGTH
import io.github.currencortex.music.data.feedback.FeedbackOwner
import io.github.currencortex.music.data.feedback.FeedbackMedia
import io.github.currencortex.music.data.feedback.MediaSlot
import io.github.currencortex.music.data.feedback.FeedbackProgress
import io.github.currencortex.music.data.feedback.FeedbackProgressClient
import io.github.currencortex.music.data.feedback.FeedbackRecord
import io.github.currencortex.music.data.feedback.FeedbackMediaStore
import io.github.currencortex.music.data.feedback.FeedbackReceipt
import io.github.currencortex.music.data.feedback.FeedbackRepository
import io.github.currencortex.music.data.feedback.FeedbackStatus
import io.github.currencortex.music.data.feedback.FeedbackSubmission
import io.github.currencortex.music.data.feedback.feedbackContentLength
import io.github.currencortex.music.data.feedback.trimFeedbackContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class FeedbackAttempt(
    val requestId: String,
    val content: String,
    val startedAt: Long = System.currentTimeMillis(),
    val receipt: FeedbackReceipt? = null,
    val busy: Boolean = true,
    val error: String? = null,
    val exportLogs: Boolean = false,
    val attachLogs: Boolean = false,
    val attachAudioDiagnostics: Boolean = false,
    val accepted: Boolean = false,
    val anonymous: Boolean = true,
    val autoTitle: Boolean = false,
    val approvedMedia: Map<Int, String> = emptyMap(),
    val attribution: String? = null,
) {
    val template get() = if (content.startsWith("[Feature] ")) FeedbackTemplate.FEATURE else FeedbackTemplate.BUG
    fun draftForEdit(): FeedbackDraft {
        val draft = FeedbackDraft.fromContent(content)
        return if (autoTitle) draft.copy(values = draft.values - "title") else draft
    }

    val hasAttachments get() = attachLogs || attachAudioDiagnostics
    val canEdit get() = !busy && receipt?.status in setOf(FeedbackStatus.FAILED, FeedbackStatus.REJECTED)
    val canRetry get() = !busy && error != null && (receipt == null || receipt.status.pending)
    val queryOnly get() = accepted || receipt != null
}

private fun String.summary(limit: Int) =
    if (length <= limit) this else take(limit).dropLastWhile { it.isHighSurrogate() } + "…"

internal fun FeedbackAttempt.feedbackTitle() = content.trimFeedbackContent()
    .removePrefix("[Bug] ").removePrefix("[Feature] ").lineSequence().first().trim().summary(120)

internal fun FeedbackAttempt.record(published: FeedbackReceipt): FeedbackRecord {
    require(published.status == FeedbackStatus.PUBLISHED)
    val title = feedbackTitle()
    val draft = FeedbackDraft.fromContent(content)
    val description = draft.values[draft.descriptionId]?.trim()
        ?.takeIf { it.isNotEmpty() && it != title && it != content }?.summary(320)
    val export = exportLogs && !published.hasDiagnostics
    return FeedbackRecord(
        requestId = requestId, issueNumber = requireNotNull(published.issueNumber), startedAt = startedAt,
        title = title, suggestion = template == FeedbackTemplate.FEATURE, hasDiagnostics = published.hasDiagnostics,
        mediaCount = published.mediaCount, exportAppLogs = export && attachLogs,
        exportAudio = export && attachAudioDiagnostics, description = description,
    )
}

internal data class FeedbackUsername(val username: String, val attribution: String)

private val FeedbackStatus.pending get() = this == FeedbackStatus.PROCESSING || this == FeedbackStatus.PUBLISHING

internal class FeedbackViewModel(
    private val container: AppContainer,
    private val fetchProgress: suspend (Int) -> FeedbackProgress = FeedbackProgressClient()::fetch,
) : ViewModel() {
    private val repository = FeedbackRepository(container.apiClient)
    private val store = container.feedbackStore
    private val mediaStore = container.feedbackMediaStore
    val history = store.history.state
    private val syncing = MutableStateFlow<Map<FeedbackOwner, Set<String>>>(emptyMap())
    val refreshing = syncing.asStateFlow()
    private val failures = MutableStateFlow<Map<FeedbackOwner, Set<String>>>(emptyMap())
    val refreshFailures = failures.asStateFlow()
    private val attempts = MutableStateFlow<Map<FeedbackOwner, FeedbackAttempt>>(emptyMap())
    val state = attempts.asStateFlow()
    private val forms = MutableStateFlow<Map<FeedbackOwner, FeedbackFormState>>(emptyMap())
    val formState = forms.asStateFlow()
    val username = container.accountRepository.state
        .map { state ->
            state.account?.let { account ->
                val name = account.nickname.ifBlank { account.username }.trim()
                val handle = account.username.trim()
                FeedbackUsername(
                    username = handle.ifBlank { name },
                    attribution = buildString {
                        append("\n\n—— ")
                        if (name.isNotEmpty() && name != handle) append("【$name】")
                        if (handle.isNotEmpty()) append("@$handle")
                    },
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    suspend fun audioDiagnosticReport() = audioOutputDiagnosticReport(container)

    fun editForm(owner: FeedbackOwner, edit: (FeedbackFormState) -> FeedbackFormState) {
        forms.update { it + (owner to edit(it[owner] ?: FeedbackFormState())) }
    }

    fun owner(session: RequestSession = container.projectSession()): FeedbackOwner? =
        container.accountRepository.state.value.account
            ?.takeIf { !session.token.isNullOrBlank() }
            ?.let { FeedbackOwner(session.server, it.id) }

    fun refresh(owner: FeedbackOwner, record: FeedbackRecord) {
        val id = record.requestId
        if (owner() != owner || id in syncing.value[owner].orEmpty()) return
        syncing.update { it + (owner to (it[owner].orEmpty() + id)) }
        failures.update { it + (owner to (it[owner].orEmpty() - id)) }
        viewModelScope.launch {
            try {
                val progress = fetchProgress(record.issueNumber)
                store.history.updateProgress(owner, id, progress)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failures.update { it + (owner to (it[owner].orEmpty() + id)) }
            } finally {
                syncing.update { it + (owner to (it[owner].orEmpty() - id)) }
            }
        }
    }

    suspend fun forget(owner: FeedbackOwner, record: FeedbackRecord) {
        if (owner() == owner) store.history.remove(owner, record.requestId)
    }

    fun changeMedia(owner: FeedbackOwner, requestId: String, slot: Int, read: (suspend () -> MediaSlot)? = null) {
        val form = forms.value[owner] ?: return
        if (owner() != owner || form.requestId != requestId || attempts.value[owner] != null) return
        editForm(owner) { it.copy(mediaChanges = it.mediaChanges + 1, mediaError = false, mediaConsent = false) }
        viewModelScope.launch {
            var failed = false
            try {
                if (read == null) mediaStore.delete(owner, requestId, slot)
                else mediaStore.write(owner, requestId, read())
                val media = mediaStore.list(owner, requestId).map { it.copy(bytesBase64 = "") }
                editForm(owner) { it.copy(media = media) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                editForm(owner) { it.copy(mediaChanges = it.mediaChanges - 1, mediaError = it.mediaError || failed) }
            }
        }
    }

    suspend fun restore(owner: FeedbackOwner): Boolean {
        val records = try {
            store.history.load(owner)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        restoreSubmission(owner, records.orEmpty())
        return records != null
    }

    private suspend fun restoreSubmission(owner: FeedbackOwner, records: List<FeedbackRecord>) {
        if (owner() != owner) return
        // GitHub's public API has a shared quota. Refresh only a few stale entries on each visit.
        val now = System.currentTimeMillis()
        records.filter {
            val age = now - (it.progress?.checkedAt ?: 0L)
            val interval = when {
                it.progress?.releaseLookupFailed == true -> FeedbackProgressClient.RELEASE_RETRY_MS
                it.handled -> CLOSED_REFRESH_MS
                else -> OPEN_REFRESH_MS
            }
            age !in 0 until interval
        }.sortedBy { it.progress?.checkedAt ?: 0L }.take(3).forEach { refresh(owner, it) }
        if (attempts.value[owner] != null) return
        val saved = store.read(owner) ?: return
        // A process death after archiving but before clearing the retry payload is harmless.
        if (records.any { it.requestId == saved.requestId }) {
            store.clear(owner)
            return
        }
        val session = container.projectSession()
        if (owner(session) != owner || attempts.value[owner] != null) return
        val attempt = FeedbackAttempt(saved.requestId, saved.content, saved.startedAt, exportLogs = saved.exportLogs,
            attachLogs = saved.includeAppLogs ?: (saved.diagnosticsZip != null || saved.exportLogs),
            attachAudioDiagnostics = saved.includeAudioDiagnostics, accepted = saved.accepted,
            anonymous = saved.anonymous, autoTitle = saved.autoTitle, approvedMedia = saved.approvedMedia,
            attribution = saved.attribution)
        if (attempt.expired()) {
            if (saved.diagnosticsZip != null) store.write(owner, saved.copy(diagnosticsZip = null, accepted = true))
            setAttempt(owner, attempt.unconfirmed("回执已过期，请先检查 Issues 列表。"))
        } else {
            run(owner, session, attempt, lookupOnly = true)
        }
    }

    fun submit(owner: FeedbackOwner, content: String, attachLogs: Boolean, attachAudioDiagnostics: Boolean, requestId: String, anonymous: Boolean = true) {
        val session = container.projectSession()
        if (owner(session) != owner || attempts.value[owner] != null || content.feedbackContentLength() !in FEEDBACK_CONTENT_LENGTH)
            return
        val form = forms.value[owner] ?: return
        if (requestId != form.requestId || form.mediaChanges != 0) return
        val text = content.trimFeedbackContent()
        if (text.startsWith("[Bug] ") && form.media.isNotEmpty() && !form.mediaConsent) return
        if ((attachLogs || attachAudioDiagnostics) && !text.startsWith("[Bug] ")) return
        if (attachAudioDiagnostics && FeedbackDraft.fromContent(text).values["module"] != FEEDBACK_AUDIO_OUTPUT_MODULE) return
        // 诊断 ZIP 走 multipart 且字段白名单固定，置于正文的用户名署名只能随纯文字请求携带；带附件时直接拒绝，避免静默丢弃署名。
        // 界面已禁用该组合的提交按钮，此 guard 仅作防御兜底。
        if (!anonymous && (attachLogs || attachAudioDiagnostics)) return
        val approved = if (form.template == FeedbackTemplate.BUG && form.mediaConsent)
            form.media.associate { it.slot to it.sha256 } else emptyMap()
        val attempt = FeedbackAttempt(requestId, text, attachLogs = attachLogs, anonymous = anonymous,
            attachAudioDiagnostics = attachAudioDiagnostics, approvedMedia = approved,
            autoTitle = form.drafts[form.template]?.values?.get("title").isNullOrBlank(),
            attribution = if (anonymous) null else username.value?.attribution ?: return)
        run(owner, session, attempt)
    }

    fun retry(owner: FeedbackOwner) {
        val session = container.projectSession()
        val attempt = attempts.value[owner] ?: return
        if (owner(session) != owner || !attempt.canRetry) return
        if (attempt.expired()) {
            setAttempt(owner, attempt.copy(busy = true))
            viewModelScope.launch {
                finishLocalUpload(owner, attempt.requestId)
                setAttempt(owner, attempt.unconfirmed("回执已过期，请先检查 Issues 列表。"))
            }
            return
        }
        run(owner, session, attempt.copy(busy = true, error = null))
    }

    fun continueEditing(owner: FeedbackOwner, onReady: () -> Unit) {
        val attempt = attempts.value[owner]?.takeUnless { it.busy } ?: return
        if (owner() != owner) return
        setAttempt(owner, attempt.copy(busy = true))
        viewModelScope.launch {
            try {
                val previous = forms.value[owner] ?: FeedbackFormState()
                val next = previous.afterSubmission(attempt.template)
                val form = if (attempt.canEdit) {
                    val draft = previous.drafts[attempt.template] ?: attempt.draftForEdit()
                    val edited = next.copy(template = draft.template, drafts = next.drafts + (draft.template to draft),
                        anonymous = attempt.anonymous)
                    if (draft.template == FeedbackTemplate.FEATURE) edited else {
                        // A new request must use fresh upload slots and get consent again.
                        val media = mediaStore.list(owner, attempt.requestId)
                        for (item in media) mediaStore.write(owner, edited.requestId, item.copy(uploadedSha256 = null))
                        edited.copy(attachLogs = attempt.attachLogs, attachAudioDiagnostics = attempt.attachAudioDiagnostics,
                            media = media.map { it.copy(bytesBase64 = "", uploadedSha256 = null) })
                    }
                } else next
                store.clear(owner)
                editForm(owner) { form }
                attempts.update { it - owner }
                if (owner() == owner) onReady()
                mediaStore.delete(owner, attempt.requestId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (attempts.value[owner]?.requestId == attempt.requestId)
                    setAttempt(owner, attempt.copy(error = "无法更新本地回执，请重试。"))
            }
        }
    }

    fun savePublished(owner: FeedbackOwner) {
        val attempt = attempts.value[owner]?.takeUnless { it.busy } ?: return
        if (attempt.receipt?.status != FeedbackStatus.PUBLISHED) return
        setAttempt(owner, attempt.copy(busy = true))
        viewModelScope.launch { archive(owner, attempt, attempt.receipt) }
    }

    private suspend fun archive(owner: FeedbackOwner, attempt: FeedbackAttempt, receipt: FeedbackReceipt) {
        val record = attempt.record(receipt)
        try {
            store.history.publish(owner, record)
            store.clear(owner)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            setAttempt(owner, attempt.copy(receipt = receipt, busy = false, error = "反馈已发布，保存记录失败。请重试保存，无需再次提交。"))
            return
        }
        editForm(owner) { it.afterSubmission(attempt.template) }
        attempts.update { it - owner }
        refresh(owner, record)
        try {
            mediaStore.delete(owner, attempt.requestId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The public issue has already been recorded. Never retry submission on a cleanup error.
        }
    }

    private fun run(owner: FeedbackOwner, session: RequestSession, initial: FeedbackAttempt, lookupOnly: Boolean = false) {
        setAttempt(owner, initial)
        viewModelScope.launch {
            var attempt = initial
            var preparing = false
            try {
                val saved = store.read(owner)?.takeIf { it.requestId == attempt.requestId }
                val queryOnly = lookupOnly || attempt.queryOnly || saved?.accepted == true
                var receipt = when {
                    queryOnly -> repository.receipt(session, attempt.requestId)
                    else -> {
                        preparing = saved == null && attempt.hasAttachments
                        val limits = if (preparing) repository.capabilities(session) else null
                        val submission = saved ?: run {
                            val zip = limits?.let {
                                val audio = if (attempt.attachAudioDiagnostics) audioDiagnosticReport() else null
                                DiagnosticExporter.feedbackZip(container.logger, it.maxZipBytes, it.maxUncompressedBytes,
                                    includeAppLogs = attempt.attachLogs, audioDiagnostics = audio)
                                    ?: throw ApiException(ErrorKind.Unknown, 413)
                            }
                            FeedbackSubmission(attempt.requestId, attempt.content, attempt.startedAt,
                                exportLogs = attempt.exportLogs || (attempt.hasAttachments && limits == null),
                                diagnosticsZip = zip?.let { Base64.encodeToString(it, Base64.NO_WRAP) },
                                includeAppLogs = attempt.attachLogs,
                                includeAudioDiagnostics = attempt.attachAudioDiagnostics,
                                anonymous = attempt.anonymous,
                                // 署名快照随回执落盘：重试复用首次确认的署名，不受期间昵称变更影响，也不会超限。
                                attribution = attempt.attribution,
                                autoTitle = attempt.autoTitle,
                                approvedMedia = attempt.approvedMedia,
                            ).also { store.write(owner, it) }
                        }
                        attempt = attempt.copy(exportLogs = submission.exportLogs)
                        val zip = submission.diagnosticsZip?.let { Base64.decode(it, Base64.NO_WRAP) }
                        preparing = false
                        val media = if (submission.content.startsWith("[Bug] "))
                            mediaStore.list(owner, submission.requestId) else emptyList()
                        // Compare the exact local files to the manifest the user approved before any upload.
                        require(submission.approvedMedia == media.associate { it.slot to it.sha256 }) {
                            "附件发生变化，请重新检查后授权。"
                        }
                        val uploaded = if (media.isEmpty()) emptyList() else {
                            val limits = repository.attachmentCapabilities(session)?.media
                                ?: throw ApiException(ErrorKind.Unknown, 415)
                            media.map { item ->
                                val local = localToApiMedia(item)
                                if (item.uploadedSha256 != null) local else {
                                    val upload = repository.uploadMedia(session, submission.requestId, local.slot,
                                        item.contentType, FeedbackMediaStore.decode(item.bytesBase64), limits)
                                    mediaStore.write(owner, submission.requestId, item.copy(uploadedSha256 = upload.sha256))
                                    upload.media
                                }
                            }
                        }
                        // 非匿名署名只随纯文字请求发送：正文保存的仍是未署名原文，发送时追加回执里快照的署名。
                        val signed = submission.attribution
                        repository.submit(session, submission.requestId, submission.content, zip, limits,
                            uploaded, signed)
                    }
                }
                attempt = attempt.copy(accepted = true)
                finishLocalUpload(owner, attempt.requestId)
                val pollUntil = SystemClock.elapsedRealtime() + POLLING_WINDOW_MS
                while (true) {
                    if (receipt.status == FeedbackStatus.PUBLISHED) {
                        archive(owner, attempt, receipt)
                        return@launch
                    }
                    val pending = receipt.status.pending
                    attempt = attempt.copy(receipt = receipt, busy = pending)
                    setAttempt(owner, attempt)
                    if (!pending) break
                    if (SystemClock.elapsedRealtime() >= pollUntil) {
                        setAttempt(owner, attempt.copy(busy = false, error = "反馈仍在处理，请稍后查询。"))
                        break
                    }
                    delay(3_000)
                    if (owner() != owner) throw ApiException(ErrorKind.Unauthorized)
                    receipt = repository.receipt(session, attempt.requestId)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val status = (error as? ApiException)?.status
                val updated = when {
                    status in setOf(415, 422) && !attempt.queryOnly && !lookupOnly ->
                        attempt.copy(receipt = FeedbackReceipt(FeedbackStatus.REJECTED), busy = false,
                            error = "当前线路不支持该附件，或文件格式、尺寸、时长不符合要求。请更换或移除附件。")
                    status in setOf(400, 413) && !attempt.queryOnly && !lookupOnly ->
                        attempt.copy(receipt = FeedbackReceipt(FeedbackStatus.REJECTED), busy = false,
                            error = if (status == 413) "附件超过大小上限。可减少附件后重新提交。"
                                else "此反馈未被接受，请检查内容和诊断附件后重新提交。")
                    // 仓库层本地校验失败（正文超限等参数错误）本地拦截、无回执；置 REJECTED 使 canEdit 为真，
                    // 用户可缩短正文后重新提交——且只在尚未产生回执（非 queryOnly）时成立，不掩盖服务端已接收后的异常。
                    error is IllegalArgumentException && status == null && !attempt.queryOnly && !lookupOnly ->
                        attempt.copy(receipt = FeedbackReceipt(FeedbackStatus.REJECTED), busy = false,
                            error = error.message ?: "反馈内容不符合要求，请检查后重新提交。")
                    preparing ->
                        attempt.copy(receipt = FeedbackReceipt(FeedbackStatus.REJECTED), busy = false,
                            error = "暂时无法准备诊断附件。可重新提交，或移除附件后提交文字。")
                    status == 409 -> {
                        finishLocalUpload(owner, attempt.requestId)
                        attempt.unconfirmed("该请求与已接收的反馈冲突，请先检查 Issues 列表。")
                    }
                    status == 404 && attempt.queryOnly ->
                        attempt.unconfirmed("找不到反馈回执，请先检查 Issues 列表。")
                    status == 404 && lookupOnly ->
                        attempt.copy(busy = false, error = "上次提交结果待确认，可重试同一条反馈。")
                    else -> attempt.copy(busy = false, error = when (status) {
                        401 -> "登录已过期，请重新登录后继续。"
                        408 -> "上传超时，请重试同一条反馈。"
                        429 -> "当前账号已有反馈在处理或已达到每日上限，请稍后重试。"
                        503 -> "反馈服务暂不可用，请稍后重试。"
                        else -> if (!attempt.queryOnly) "未能确认提交结果，请重试同一条反馈。"
                            else "暂时无法查询回执，请重试查询。"
                    })
                }
                setAttempt(owner, updated)
            }
        }
    }

    private suspend fun finishLocalUpload(owner: FeedbackOwner, requestId: String) {
        try {
            val saved = store.read(owner)?.takeIf { it.requestId == requestId && !it.accepted } ?: return
            store.write(owner, saved.copy(diagnosticsZip = null, accepted = true))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { }
    }

    private fun FeedbackAttempt.unconfirmed(message: String) = copy(
        receipt = FeedbackReceipt(FeedbackStatus.UNCONFIRMED), busy = false, error = message,
    )

    private fun localToApiMedia(media: MediaSlot): FeedbackMedia = FeedbackMedia(
        slot = if (media.slot == 3) "video-1" else "screenshot-${media.slot + 1}",
        sha256 = media.uploadedSha256 ?: media.sha256,
    )

    private fun FeedbackAttempt.expired() = System.currentTimeMillis() - startedAt >= RECEIPT_RETENTION_MS

    private fun setAttempt(owner: FeedbackOwner, attempt: FeedbackAttempt) {
        attempts.update { it + (owner to attempt) }
    }

    private companion object {
        const val RECEIPT_RETENTION_MS = 7L * 24 * 60 * 60 * 1000
        const val POLLING_WINDOW_MS = 90_000L
        const val CLOSED_REFRESH_MS = 24L * 60 * 60 * 1000
        const val OPEN_REFRESH_MS = 15L * 60 * 1000
    }
}
