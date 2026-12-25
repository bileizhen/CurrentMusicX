package io.github.currencortex.music.feature.settings

import android.content.ContentResolver
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.key
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.BuildConfig
import io.github.currencortex.music.R
import io.github.currencortex.music.data.feedback.FeedbackRecord
import io.github.currencortex.music.core.logging.AppLogger
import io.github.currencortex.music.data.feedback.FEEDBACK_CONTENT_LENGTH
import io.github.currencortex.music.data.feedback.FEEDBACK_ISSUES_URL
import io.github.currencortex.music.data.feedback.FeedbackOwner
import io.github.currencortex.music.data.feedback.FeedbackStatus
import io.github.currencortex.music.data.feedback.MediaSlot
import io.github.currencortex.music.data.feedback.feedbackContentLength
import io.github.currencortex.music.feature.logs.LogExportDialog
import io.github.currencortex.music.ui.component.nativeui.SettingsActionButton
import io.github.currencortex.music.ui.component.nativeui.SettingsDialog
import io.github.currencortex.music.ui.component.nativeui.SettingsDivider
import io.github.currencortex.music.ui.component.nativeui.SettingsGroup
import io.github.currencortex.music.ui.component.nativeui.SettingsHint
import io.github.currencortex.music.ui.component.nativeui.SettingsListSection
import io.github.currencortex.music.ui.component.nativeui.SettingsOption
import io.github.currencortex.music.ui.component.nativeui.SettingsOptionsRow
import io.github.currencortex.music.ui.component.nativeui.SettingsNativePage
import io.github.currencortex.music.ui.component.nativeui.SettingsPreference
import io.github.currencortex.music.ui.component.nativeui.SettingsSegmentedControl
import io.github.currencortex.music.ui.component.nativeui.SettingsToggle
import io.github.currencortex.music.ui.util.openExternalLink
import io.github.suqi8.coui.kmp.basic.CircularProgressIndicator
import io.github.suqi8.coui.kmp.basic.TextField
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val FEEDBACK_ROUTE = "app-feedback"

private data class FeedbackConfirmation(
    val content: String,
    val attachLogs: Boolean,
    val attachAudioDiagnostics: Boolean,
    val requestId: String,
    val anonymous: Boolean,
)

@Composable
internal fun FeedbackScreen(vm: FeedbackViewModel, owner: FeedbackOwner?, logger: AppLogger, onBack: () -> Unit, onLogin: () -> Unit,
    backOverride: MutableState<(() -> Unit)?>? = null,
) {
    key(owner) {
        FeedbackContent(vm, owner, logger, onBack, onLogin, backOverride)
    }
}

@Composable
private fun FeedbackContent(vm: FeedbackViewModel, owner: FeedbackOwner?, logger: AppLogger, onBack: () -> Unit, onLogin: () -> Unit,
    backOverride: MutableState<(() -> Unit)?>? = null,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val failures by vm.refreshFailures.collectAsStateWithLifecycle()
    val forms by vm.formState.collectAsStateWithLifecycle()
    val account by vm.username.collectAsStateWithLifecycle()
    val attempt = state[owner]
    val emptyForm = remember { FeedbackFormState() }
    val form = forms[owner] ?: emptyForm
    val draft = form.drafts[form.template] ?: initialFeedbackDraft(form.template)
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val resolver = context.contentResolver
    var editing by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var showLogs by remember { mutableStateOf(false) }
    // Keep export options while the system document picker is open, even after the dialog closes.
    var exportAppLogs by rememberSaveable { mutableStateOf(true) }
    var exportAudio by rememberSaveable { mutableStateOf(false) }
    fun export(logs: Boolean, audio: Boolean) {
        exportAppLogs = logs
        exportAudio = audio
        showLogs = true
    }
    var removing by remember { mutableStateOf<FeedbackRecord?>(null) }
    var removeFailed by remember { mutableStateOf(false) }
    val open: (String) -> Unit = { openExternalLink(context, it) }
    val closeForm = {
        focusManager.clearFocus()
        keyboard?.hide()
        editing = false
    }
    var confirmation by remember { mutableStateOf<FeedbackConfirmation?>(null) }
    var confirmNew by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf(owner != null) }
    var historyFailed by remember { mutableStateOf(false) }
    var restoreFailed by remember { mutableStateOf(false) }
    var restoreRetry by remember { mutableIntStateOf(0) }
    val intercept = editing && attempt == null && confirmation == null && owner != null &&
        io.github.currencortex.music.ui.component.LocalMusicPageActive.current
    val leave by rememberUpdatedState(closeForm)
    DisposableEffect(intercept, backOverride) {
        val handler = { leave() }
        if (intercept) backOverride?.value = handler
        onDispose { if (backOverride?.value === handler) backOverride.value = null }
    }
    BackHandler(intercept) { leave() }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (owner != null) {
            val available = (0..2).filter { slot -> form.media.none { it.slot == slot } }
            available.zip(uris).forEach { (slot, uri) ->
                vm.changeMedia(owner, form.requestId, slot) {
                    requireNotNull(readFeedbackMedia(resolver, uri, "screenshot-${slot + 1}", "image/jpeg"))
                }
            }
        }
    }
    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (owner != null && uri != null) {
            vm.changeMedia(owner, form.requestId, 3) {
                requireNotNull(readFeedbackMedia(resolver, uri, "video-1", "video/mp4"))
            }
        }
    }
    LaunchedEffect(owner, restoreRetry) {
        if (owner != null) {
            restoring = true
            restoreFailed = false
            try {
                historyFailed = !vm.restore(owner)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                restoreFailed = true
            } finally {
                restoring = false
            }
        }
    }

    if (owner == null || restoring || restoreFailed) {
        SettingsNativePage(stringResource(R.string.feedback_center), "feedback_screen", onBack) {
            item("feedback") {
                SettingsGroup {
                    when {
                        owner == null -> FeedbackLink(stringResource(R.string.feedback_login), onLogin,
                            stringResource(R.string.feedback_login_hint))
                        restoring -> SettingsPreference(stringResource(R.string.feedback_load), trailing = { FeedbackProgress() })
                        else -> FeedbackLink(stringResource(R.string.feedback_reload), { restoreRetry++ },
                            stringResource(R.string.feedback_failed))
                    }
                }
            }
            if (owner == null) item("issues") {
                SettingsGroup { FeedbackLink(stringResource(R.string.feedback_issues), { open(FEEDBACK_ISSUES_URL) }) }
            }
        }
        return
    }
    if (editing && attempt == null) {
        SettingsNativePage(stringResource(R.string.feedback_new), "feedback_form", closeForm, showBackInSplit = true) {
            feedbackForm(
                draft, form, account, expanded, { expanded = !expanded }, { template ->
                    focusManager.clearFocus()
                    keyboard?.hide()
                    vm.editForm(owner) { it.copy(template = template) }
                }, { fieldId, value ->
                    vm.editForm(owner) { latest ->
                        val current = latest.drafts[draft.template] ?: initialFeedbackDraft(draft.template)
                        val edited = current.copy(values = current.values + (fieldId to value))
                        latest.copy(
                            drafts = latest.drafts + (edited.template to edited),
                            attachAudioDiagnostics = latest.attachAudioDiagnostics &&
                                (edited.template != FeedbackTemplate.BUG || edited.values["module"] == FEEDBACK_AUDIO_OUTPUT_MODULE),
                        )
                    }
                },
                { consent -> vm.editForm(owner) { it.copy(mediaConsent = consent) } },
                { attachLogs -> vm.editForm(owner) { it.copy(attachLogs = attachLogs, anonymous = it.anonymous || attachLogs) } },
                { attachAudio -> vm.editForm(owner) { it.copy(attachAudioDiagnostics = attachAudio, anonymous = it.anonymous || attachAudio) } },
                { anonymous -> vm.editForm(owner) { it.copy(anonymous = anonymous) } },
                { imagePicker.launch(arrayOf("image/jpeg", "image/png")) },
                { videoPicker.launch(arrayOf("video/mp4")) },
                { slot -> vm.changeMedia(owner, form.requestId, slot) },
                { openExternalLink(context, FEEDBACK_ISSUES_URL) },
            ) {
                focusManager.clearFocus()
                keyboard?.hide()
                val bug = draft.template == FeedbackTemplate.BUG
                confirmation = FeedbackConfirmation(
                    draft.submissionContent(), bug && form.attachLogs,
                    bug && draft.values["module"] == FEEDBACK_AUDIO_OUTPUT_MODULE && form.attachAudioDiagnostics,
                    form.requestId, form.submitsAnonymously,
                )
            }
        }
    } else {
        FeedbackHistoryPage(
            history[owner].orEmpty(), refreshing[owner].orEmpty(), failures[owner].orEmpty(),
            hasDraft = form.drafts.isNotEmpty() || form.media.isNotEmpty(),
            retryHistory = if (historyFailed) ({ restoreRetry++ }) else null,
            onBack = onBack,
            onNew = {
                vm.editForm(owner) { it }
                editing = true
            },
            onRefresh = { vm.refresh(owner, it) },
            onRemove = {
                removing = it
                removeFailed = false
            },
            onExport = { export(it.exportAppLogs, it.exportAudio) },
            onOpen = open,
            pending = if (attempt == null) null else ({
                FeedbackReceiptSection(attempt, { vm.retry(owner) },
                    { export(attempt.attachLogs, attempt.attachAudioDiagnostics) }, open) {
                    when (attempt.receipt?.status) {
                        FeedbackStatus.UNCONFIRMED -> confirmNew = true
                        FeedbackStatus.PUBLISHED -> vm.savePublished(owner)
                        else -> vm.continueEditing(owner) {
                            editing = true
                            expanded = true
                        }
                    }
                }
            }),
        )
    }

    SettingsDialog(
        show = removing != null, title = stringResource(R.string.feedback_remove_title),
        onDismissRequest = { removing = null },
        summary = if (removeFailed) stringResource(R.string.feedback_remove_failure)
            else removing?.let { stringResource(R.string.feedback_remove_hint, it.issueNumber) },
        positiveText = stringResource(R.string.feedback_remove), destructive = true,
        onPositive = {
            removing?.let { entry ->
                scope.launch {
                    try {
                        vm.forget(owner, entry)
                        removing = null
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) { removeFailed = true }
                }
            }
        },
        negativeText = stringResource(R.string.feedback_cancel),
    )
    LogExportDialog(
        showLogs, logger, includeAppLogs = exportAppLogs,
        audioDiagnostics = if (exportAudio) vm::audioDiagnosticReport else null,
    ) { showLogs = false }
    val pending = confirmation
    // Keep the dialog composed and let `show` drive its exit, so dismissing it animates out.
    val showConfirmation = pending != null && attempt == null && editing
    SettingsDialog(
        show = showConfirmation,
        title = "公开发布反馈？",
        onDismissRequest = { confirmation = null },
        summary = pending?.let { current ->
            val attachments = when {
                current.attachLogs && current.attachAudioDiagnostics -> "应用日志和音频诊断"
                current.attachAudioDiagnostics -> "音频诊断"
                else -> "应用日志"
            }
            buildString {
                append("服务端会脱敏并使用 AI 整理反馈，再发布到公开的 CurrentMusicX Issues。AI 暂不可用时，服务端可能直接发布脱敏后的原文。")
                if (!current.anonymous) {
                    append("\n\n本次提交将附带当前用户名（${account?.username ?: "未知"}）公开发布到 GitHub。")
                }
                if (form.template == FeedbackTemplate.BUG && form.media.isNotEmpty()) {
                    append("\n\n所选截图或录屏仅供项目管理员查看，服务端保留七天。")
                }
                if (current.attachLogs || current.attachAudioDiagnostics) {
                    append("\n\n脱敏后的${attachments}和设备信息仅供项目管理员查看，服务端保留七天。线路不支持上传时，可在反馈详情中导出。")
                }
            }
        },
        positiveText = "确认提交",
        onPositive = {
            pending?.let {
                vm.submit(owner, it.content, it.attachLogs, it.attachAudioDiagnostics, it.requestId, it.anonymous)
                editing = false
                expanded = false
            }
            confirmation = null
        },
        negativeText = "取消",
        onNegative = { confirmation = null },
    )
    SettingsDialog(
        show = confirmNew,
        title = "填写新反馈？",
        onDismissRequest = { confirmNew = false },
        summary = "上一条反馈可能已发布。请先在 GitHub Issues 核对，避免重复提交。",
        positiveText = "填写新反馈",
        onPositive = {
            confirmNew = false
            vm.continueEditing(owner) { editing = true }
        },
        negativeText = "取消",
        onNegative = { confirmNew = false },
    )
}

@Composable
private fun FeedbackReceiptSection(
    attempt: FeedbackAttempt,
    onRetry: () -> Unit,
    onExport: () -> Unit,
    onOpen: (String) -> Unit,
    onContinue: () -> Unit,
) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    val receipt = attempt.receipt
    val summary = attempt.error ?: when (receipt?.status) {
        FeedbackStatus.REJECTED -> "请补充具体的问题或建议后重新提交。"
        FeedbackStatus.FAILED -> "可以编辑反馈后重新提交。"
        FeedbackStatus.UNCONFIRMED -> "请先查看 Issues 列表，核对是否已发布。"
        else -> if (receipt?.hasDiagnostics == true) "诊断附件已上传，项目管理员可在 CurrentStation 下载。" else null
    }
    SettingsListSection("反馈回执") {
        SettingsPreference(
            attempt.statusMessage(),
            summary = summary,
            trailing = if (attempt.busy) ({ FeedbackProgress() }) else null,
        )
        if (attempt.content.isNotBlank()) SettingsHint(attempt.feedbackTitle())
        receipt?.issueUrl?.let { url ->
            SettingsDivider()
            FeedbackLink("打开 GitHub Issue #${receipt.issueNumber}", { onOpen(url) },
                summary = "可登录 GitHub，在评论区添加截图。")
        }
        if (receipt?.status == FeedbackStatus.UNCONFIRMED) {
            SettingsDivider()
            FeedbackLink("查看 Issues 列表", { onOpen(FEEDBACK_ISSUES_URL) })
        }
        if (attempt.exportLogs && receipt != null && !receipt.hasDiagnostics) {
            SettingsDivider()
            FeedbackLink("导出诊断 ZIP", onExport, "检查文件后，可自行补传到公开 Issue。",
                modifier = Modifier.testTag("feedback_export_logs"))
        }
    }
    if (!attempt.busy && attempt.canRetry) {
        SettingsActionButton(if (attempt.queryOnly) "重试查询" else "重试提交", onRetry, primary = true)
    }
    if (!attempt.busy && (attempt.canEdit || receipt?.status in setOf(FeedbackStatus.PUBLISHED, FeedbackStatus.UNCONFIRMED))) {
        SettingsActionButton(when {
            attempt.canEdit -> "编辑反馈"
            receipt?.status == FeedbackStatus.PUBLISHED -> stringResource(R.string.feedback_save_retry)
            else -> "填写新反馈"
        }, onContinue, primary = attempt.canEdit)
    }
}

@Composable
internal fun FeedbackProgress() {
    CircularProgressIndicator(modifier = Modifier.size(20.dp), size = 20.dp, strokeWidth = 2.dp)
}

@Composable
private fun FeedbackLink(title: String, onClick: () -> Unit, summary: String? = null, modifier: Modifier = Modifier) {
    SettingsPreference(title, summary, modifier, onClick = onClick)
}

private fun initialFeedbackDraft(template: FeedbackTemplate): FeedbackDraft {
    val defaults = if (template == FeedbackTemplate.BUG) mapOf(
        "version" to "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
        "device" to "${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE}",
    ) else emptyMap()
    return FeedbackDraft(template, defaults)
}

private fun LazyListScope.feedbackForm(
    draft: FeedbackDraft,
    form: FeedbackFormState,
    account: FeedbackUsername?,
    expanded: Boolean,
    onExpand: () -> Unit,
    onTemplate: (FeedbackTemplate) -> Unit,
    onEdit: (String, String) -> Unit,
    onMediaConsent: (Boolean) -> Unit,
    onAttachLogs: (Boolean) -> Unit,
    onAttachAudioDiagnostics: (Boolean) -> Unit,
    onAnonymous: (Boolean) -> Unit,
    onPickImages: () -> Unit,
    onPickVideo: () -> Unit,
    onRemoveMedia: (Int) -> Unit,
    onIssues: () -> Unit,
    onSubmit: () -> Unit,
) {
    val bug = draft.template == FeedbackTemplate.BUG
    val anonymous = form.submitsAnonymously
    val media = form.media
    val busy = form.mediaChanges != 0
    item("feedback_template") {
        SettingsSegmentedControl(FeedbackTemplate.entries.map { it.title }, draft.template.ordinal,
            onSelect = { onTemplate(FeedbackTemplate.entries[it]) }, tag = "feedback_template", enabled = !busy)
    }
    item("feedback_description") {
        SettingsGroup {
            TextField(
                draft.values[draft.descriptionId].orEmpty(), { onEdit(draft.descriptionId, it) },
                label = stringResource(if (bug) R.string.feedback_describe_bug else R.string.feedback_describe_feature),
                singleLine = false, minLines = 4, maxLines = 10,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
                    .testTag("feedback_${draft.descriptionId}"),
            )
            val module = draft.template.fields.first { it.id == "module" }
            FeedbackInput(module.copy(required = false), draft.values["module"].orEmpty()) { onEdit("module", it) }
        }
        SettingsHint(stringResource(if (bug) R.string.feedback_describe_hint else R.string.feedback_describe_idea))
    }
    item("feedback_extras") {
        SettingsGroup {
            FeedbackLink(stringResource(if (expanded) R.string.feedback_collapse else R.string.feedback_additional),
                onExpand, stringResource(if (bug) R.string.feedback_extra_bug else R.string.feedback_extra_idea),
                modifier = Modifier.testTag("feedback_extras"))
            if (expanded) {
                draft.template.fields.filter { it.id != draft.descriptionId && it.id != "module" }.forEach { field ->
                    SettingsDivider()
                    FeedbackInput(field.copy(required = false), draft.values[field.id].orEmpty()) { onEdit(field.id, it) }
                }
            } else if (bug) {
                SettingsHint(listOfNotNull(draft.values["version"], draft.values["device"]).joinToString(" · "))
            }
        }
    }
    item("feedback_submit") {
        // 署名前导换行是正文与署名之间的分隔符，仓库层发送时保留，必须计入（trim 会吞掉这两格）。
        val length = draft.submissionContent().feedbackContentLength() +
            if (anonymous || account == null) 0 else account.attribution.codePointCount(0, account.attribution.length)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (bug) SettingsListSection("提交选项") {
                SettingsToggle("随反馈上传诊断日志", form.attachLogs, onAttachLogs,
                    summary = "附带脱敏应用日志和设备信息。",
                    modifier = Modifier.testTag("feedback_include_logs"))
                if (draft.values["module"] == FEEDBACK_AUDIO_OUTPUT_MODULE) {
                    SettingsDivider()
                    SettingsToggle("附带音频诊断", form.attachAudioDiagnostics, onAttachAudioDiagnostics,
                        summary = "报告包含输出模式、设备能力和原生音频记录。请在复现后提交。",
                        modifier = Modifier.testTag("feedback_include_audio_diagnostics"))
                }
            }
            SettingsGroup {
                SettingsToggle("匿名提交", anonymous, onAnonymous, enabled = !form.includesDiagnostics,
                    summary = when {
                        form.includesDiagnostics -> stringResource(R.string.feedback_log_anonymous)
                        anonymous -> "反馈中不附带当前用户名。"
                        else -> "反馈将附带当前用户名（${account?.username ?: "未知"}）公开发布到 GitHub。"
                    },
                    modifier = Modifier.testTag("feedback_anonymous"))
            }
            if (bug) SettingsListSection("附件") {
                SettingsPreference("添加截图", "最多 3 张 PNG 或 JPEG，每张最多 2 MB",
                    enabled = !busy && media.count { it.slot < 3 } < 3, onClick = onPickImages)
                SettingsDivider()
                SettingsPreference("添加录屏", "1 段 MP4，最长 30 秒，最多 20 MB",
                    enabled = !busy && media.none { it.slot == 3 }, onClick = onPickVideo)
                media.forEach { item ->
                    SettingsDivider()
                    SettingsPreference("移除 ${item.displayName}", enabled = !busy, onClick = { onRemoveMedia(item.slot) })
                }
                if (busy) SettingsHint(stringResource(R.string.feedback_attachment_busy))
                if (form.mediaError) SettingsHint(stringResource(R.string.feedback_attachment_failed), error = true)
                if (media.isNotEmpty()) {
                    SettingsDivider()
                    SettingsToggle("附件授权", form.mediaConsent, onMediaConsent, enabled = !busy,
                        summary = stringResource(R.string.feedback_media_consent))
                }
            } else if (media.isNotEmpty()) SettingsHint(stringResource(R.string.feedback_draft_media))
            SettingsGroup { FeedbackLink("搜索已有 Issue", onIssues) }
            SettingsHint("${stringResource(R.string.feedback_public_hint)}\n$length / ${FEEDBACK_CONTENT_LENGTH.last}",
                error = length > FEEDBACK_CONTENT_LENGTH.last)
            SettingsActionButton(stringResource(R.string.feedback_new), onSubmit, Modifier.testTag("feedback_submit"),
                primary = true, enabled = draft.complete && length in FEEDBACK_CONTENT_LENGTH && !busy &&
                    (!bug || media.isEmpty() || form.mediaConsent) && (anonymous || account != null))
        }
    }
}

@Composable
private fun FeedbackInput(field: FeedbackField, value: String, onEdit: (String) -> Unit) {
    val label = when {
        field.id == "title" -> stringResource(R.string.feedback_optional_title)
        field.id == "diagnostics" -> "诊断说明（可选）"
        field.required -> "${field.label} *"
        else -> field.label
    }
    val tag = Modifier.testTag("feedback_${field.id}")
    if (field.options.isNotEmpty()) {
        val options = if (field.required) field.options else listOf("") + field.options
        SettingsOptionsRow(label, value.ifBlank { if (field.required) "请选择" else "未选择" }, options.map { option ->
            SettingsOption(option.ifBlank { "none" }, option.ifBlank { "未选择" }, option == value, onSelect = { onEdit(option) })
        }, modifier = tag)
    } else {
        TextField(value, onEdit, label = label, singleLine = !field.multiline,
            minLines = if (field.multiline) 2 else 1, maxLines = if (field.multiline) 6 else 1,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).then(tag))
    }
}

private suspend fun readFeedbackMedia(
    resolver: ContentResolver,
    uri: Uri,
    slotName: String,
    fallbackType: String,
): MediaSlot? = withContext(Dispatchers.IO) {
    val contentType = resolver.getType(uri)?.lowercase() ?: fallbackType
    val bytes = resolver.openInputStream(uri)?.use { input ->
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            val maxBytes = if (contentType.startsWith("image/")) 2 * 1024 * 1024 else 20 * 1024 * 1024
            require(total <= maxBytes) { "反馈媒体超过大小上限" }
            output.write(buffer, 0, count)
        }
        output.toByteArray()
    } ?: return@withContext null
    if (bytes.isEmpty()) return@withContext null
    val slot = if (slotName.startsWith("video-")) 3 else slotName.substringAfterLast('-').toInt() - 1
    val name = resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    } ?: "media-$slotName"
    val sha = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it.toInt() and 255) }
    return@withContext MediaSlot(slot, contentType, io.github.currencortex.music.data.feedback.FeedbackMediaStore.encode(bytes), sha, name)
}

private fun FeedbackAttempt.statusMessage() = when (receipt?.status) {
    null -> if (busy) "正在确认反馈…" else "提交结果待确认"
    FeedbackStatus.PROCESSING -> "已接收，正在整理反馈…"
    FeedbackStatus.PUBLISHING -> "正在发布到 GitHub…"
    FeedbackStatus.PUBLISHED -> "反馈已公开发布。"
    FeedbackStatus.REJECTED -> "反馈未发布"
    FeedbackStatus.FAILED -> "发布失败"
    FeedbackStatus.UNCONFIRMED -> "发布结果待确认"
}
