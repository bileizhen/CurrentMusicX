package io.github.currencortex.music.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.R
import io.github.currencortex.music.core.config.AppMetadata
import io.github.currencortex.music.data.feedback.FEEDBACK_ISSUES_URL
import io.github.currencortex.music.data.feedback.FeedbackRecord
import io.github.currencortex.music.data.feedback.FeedbackResolution
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.currencortex.music.ui.component.MusicTextAction
import io.github.currencortex.music.ui.component.nativeui.SettingsActionButton
import io.github.currencortex.music.ui.component.nativeui.SettingsGroup
import io.github.currencortex.music.ui.component.nativeui.SettingsHint
import io.github.currencortex.music.ui.component.nativeui.SettingsNativePage
import io.github.currencortex.music.ui.component.nativeui.SettingsPreference
import io.github.currencortex.music.ui.component.nativeui.SettingsSegmentedControl
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import java.text.DateFormat
import java.util.Date

internal enum class FeedbackFilter {
    ALL, OPEN, HANDLED;

    fun matches(record: FeedbackRecord) = when (this) {
        ALL -> true
        OPEN -> !record.handled
        HANDLED -> record.handled
    }
}

@Composable
internal fun FeedbackHistoryPage(
    records: List<FeedbackRecord>,
    refreshing: Set<String>,
    failures: Set<String>,
    hasDraft: Boolean,
    onBack: () -> Unit,
    onNew: () -> Unit,
    onRefresh: (FeedbackRecord) -> Unit,
    onRemove: (FeedbackRecord) -> Unit,
    onExport: (FeedbackRecord) -> Unit,
    onOpen: (String) -> Unit,
    retryHistory: (() -> Unit)? = null,
    pending: (@Composable () -> Unit)? = null,
) {
    var filter by rememberSaveable { mutableStateOf(FeedbackFilter.ALL) }
    val count = records.size + if (pending == null) 0 else 1
    val handled = records.count { it.handled }
    val shown = records.filter(filter::matches)
    val showPending = pending != null && filter != FeedbackFilter.HANDLED
    val newLabel = stringResource(if (hasDraft) R.string.feedback_resume else R.string.feedback_new)
    SettingsNativePage(
        stringResource(R.string.feedback_center), "feedback_screen", onBack,
        actions = {
            if (pending == null && count > 0) {
                MusicTextAction(newLabel, onNew, Modifier.testTag("feedback_new"))
            }
        },
    ) {
        item("filters") {
            SettingsSegmentedControl(
                listOf(stringResource(R.string.feedback_all, count),
                    stringResource(R.string.feedback_open, count - handled),
                    stringResource(R.string.feedback_handled, handled)),
                filter.ordinal, { filter = FeedbackFilter.entries[it] }, tag = "feedback_filter",
            )
        }
        if (retryHistory != null) item("history_error") {
            SettingsGroup {
                SettingsPreference(stringResource(R.string.feedback_load_history_retry),
                    stringResource(R.string.feedback_load_history_failed), onClick = retryHistory)
            }
        }
        if (showPending) item("pending") { pending() }
        if (shown.isEmpty() && !showPending) item("empty") {
            SettingsGroup {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(MusicIcons.Comment, null, Modifier.size(38.dp), tint = COUITheme.colorScheme.primary)
                    Text(stringResource(if (count == 0) R.string.feedback_empty else R.string.feedback_empty_filter),
                        style = COUITheme.textStyles.bodyL, fontWeight = FontWeight.Medium)
                    if (count == 0) {
                        Text(stringResource(R.string.feedback_empty_hint), style = COUITheme.textStyles.bodyS,
                            textAlign = TextAlign.Center, color = COUITheme.colorScheme.labelSecondaryVariant)
                        SettingsActionButton(newLabel, onNew, Modifier.testTag("feedback_new"),
                            primary = true, fillWidth = false)
                    } else MusicTextAction(stringResource(R.string.feedback_show_all), { filter = FeedbackFilter.ALL })
                }
            }
        }
        items(shown, key = { it.requestId }) { item ->
            FeedbackCard(item, item.requestId in refreshing, item.requestId in failures,
                onRefresh = { onRefresh(item) }, onRemove = { onRemove(item) },
                onExport = { onExport(item) }, onOpen = onOpen)
        }
        item("issues") {
            SettingsGroup {
                SettingsPreference(stringResource(R.string.feedback_issues), onClick = { onOpen(FEEDBACK_ISSUES_URL) })
            }
            SettingsHint(stringResource(R.string.feedback_history_note))
        }
    }
}

@Composable
private fun FeedbackCard(
    record: FeedbackRecord,
    refreshing: Boolean,
    failed: Boolean,
    onRefresh: () -> Unit,
    onRemove: () -> Unit,
    onExport: () -> Unit,
    onOpen: (String) -> Unit,
) {
    var expanded by rememberSaveable(record.requestId) { mutableStateOf(false) }
    val colors = COUITheme.colorScheme
    val styles = COUITheme.textStyles
    val progress = record.progress
    val tint = when (progress?.status) {
        FeedbackResolution.COMPLETED -> colors.green
        FeedbackResolution.CLOSED -> colors.labelSecondaryVariant
        FeedbackResolution.BLOCKED, FeedbackResolution.NEEDS_INFO -> colors.orange
        else -> colors.primary
    }
    SettingsGroup(Modifier.testTag("feedback_issue_${record.issueNumber}")) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(progress?.status.label()),
                        Modifier.background(tint.copy(alpha = .12f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        style = styles.bodyXS, fontWeight = FontWeight.Medium, color = tint)
                    Text(stringResource(if (record.suggestion) R.string.feedback_feature else R.string.feedback_report),
                        style = styles.bodyXS, color = colors.labelSecondary)
                    if (record.hasDiagnostics) Text(stringResource(R.string.feedback_logs),
                        style = styles.bodyXS, color = colors.labelSecondary)
                    if (record.mediaCount > 0) Text(stringResource(R.string.feedback_files, record.mediaCount),
                        style = styles.bodyXS, color = colors.labelSecondary)
                }
                Text(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(record.startedAt)),
                    style = styles.bodyXS, color = colors.labelSecondary)
            }
            Text(record.title, style = styles.bodyL, fontWeight = FontWeight.Medium,
                maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
            if (expanded) record.description?.let {
                Text(it, style = styles.bodyS, color = colors.labelSecondary)
            }
            if (progress != null && (progress.reply != null || progress.pullRequest != null || progress.version != null)) {
                Column(Modifier.fillMaxWidth().background(colors.container8, RoundedCornerShape(14.dp)).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (progress.pullRequest != null || progress.version != null) FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                        itemVerticalAlignment = Alignment.CenterVertically) {
                        progress.pullRequest?.let { number ->
                            MusicTextAction("PR #$number", { onOpen("${AppMetadata.RELEASES_PROJECT_URL}/pull/$number") })
                        }
                        progress.releaseTag?.let { tag ->
                            val label = if ('-' in tag) R.string.feedback_preview_build else R.string.feedback_released
                            MusicTextAction(stringResource(label, tag),
                                { onOpen("${AppMetadata.RELEASES_URL}/tag/$tag") })
                        }
                        progress.version?.takeUnless { it.removePrefix("v") == progress.releaseTag?.removePrefix("v") }?.let {
                            Text(stringResource(R.string.feedback_target, it), style = styles.bodyS, color = colors.primary)
                        }
                    }
                    progress.reply?.let {
                        Text(stringResource(R.string.feedback_reply), style = styles.bodyXS, color = colors.labelSecondary)
                        Text(it, style = styles.bodyS, maxLines = if (expanded) Int.MAX_VALUE else 4,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (failed) Text(stringResource(R.string.feedback_sync_failed), style = styles.bodyS, color = colors.error)
            else if (progress?.releaseLookupFailed == true) {
                Text(stringResource(R.string.feedback_release_sync_failed), style = styles.bodyS, color = colors.labelSecondary)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                MusicTextAction("Issue #${record.issueNumber}", { onOpen(record.issueUrl) })
                if (refreshing) FeedbackProgress()
                MusicTextAction(stringResource(if (expanded) R.string.feedback_collapse else R.string.feedback_details),
                    { expanded = !expanded }, Modifier.testTag("feedback_details_${record.issueNumber}"))
            }
            if (expanded) {
                progress?.let {
                    Text(stringResource(R.string.feedback_updated, DateFormat.getDateTimeInstance(
                        DateFormat.SHORT, DateFormat.SHORT).format(Date(it.checkedAt))),
                        style = styles.bodyXS, color = colors.labelSecondary)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MusicTextAction(stringResource(R.string.feedback_refresh), onRefresh, enabled = !refreshing)
                    if (record.exportAppLogs || record.exportAudio)
                        MusicTextAction(stringResource(R.string.feedback_export), onExport)
                    MusicTextAction(stringResource(R.string.feedback_remove), onRemove, destructive = true)
                }
            }
        }
    }
}

private fun FeedbackResolution?.label() = when (this) {
    null -> R.string.feedback_published
    FeedbackResolution.OPEN -> R.string.feedback_submitted
    FeedbackResolution.INVESTIGATING -> R.string.feedback_investigating
    FeedbackResolution.IN_PROGRESS -> R.string.feedback_active
    FeedbackResolution.BLOCKED -> R.string.feedback_blocked
    FeedbackResolution.NEEDS_INFO -> R.string.feedback_info
    FeedbackResolution.VERIFYING -> R.string.feedback_verifying
    FeedbackResolution.COMPLETED -> R.string.feedback_completed
    FeedbackResolution.CLOSED -> R.string.feedback_closed
}
