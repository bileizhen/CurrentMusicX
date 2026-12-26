// Bottom dialog layout adapted from 123PanX / XBlocker / COUI, GPL-3.0-only.
package io.github.currencortex.music.feature.update

import io.github.currencortex.music.ui.component.MusicDialogButton
import io.github.currencortex.music.ui.util.showMusicMessage
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.core.update.*
import io.github.currencortex.music.BuildConfig
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.currencortex.music.ui.util.openExternalLink
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.suqi8.coui.kmp.basic.*
import io.github.currencortex.music.ui.component.MusicOverlayDialog as OverlayDialog
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable
fun UpdatePage(service: UpdateService, transfer: UpdateTransfer, cover: String = "",
    origin: UpdatePageOrigin? = null, onPresentedChanged: (Boolean) -> Unit = {},
    versionPreview: String = BuildConfig.UPDATE_ANIMATION_PREVIEW_VERSION,
    sourceCheck: UpdateSourceCheck = remember { UpdateSourceProbe() }) {
    val visible by service.dialogVisible.collectAsStateWithLifecycle()
    val prompt by service.prompt.collectAsStateWithLifecycle()
    val state by service.state.collectAsStateWithLifecycle()
    val download by transfer.state.collectAsStateWithLifecycle()
    val selectedRelease by transfer.selectedRelease.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, transfer) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) transfer.onResume() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val release = (state as? UpdateState.Available)?.release
    LaunchedEffect(release) {
        if (release != null && (download.download is UpdateDownloadState.Idle || selectedRelease?.sameAsset(release) == true)) transfer.selectRelease(release)
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Restored background work intentionally stores compact metadata, without release notes.
    LaunchedEffect(visible, selectedRelease?.version) {
        if (visible && selectedRelease?.notes?.isBlank() == true && state == UpdateState.Idle)
            service.check()
    }
    val shownState = if (selectedRelease != null && download.download !is UpdateDownloadState.Idle)
        UpdateState.Available(selectedRelease!!) else state
    val installedNotes by service.installedNotes.collectAsStateWithLifecycle()
    LaunchedEffect(visible, shownState is UpdateState.Available) {
        if (visible && shownState !is UpdateState.Available) service.loadInstalledNotes()
    }
    val settings by service.settings.state.collectAsStateWithLifecycle()
    UpdatePageHost(visible, shownState, onDismiss = service::dismissDialog,
        onRetry = { scope.launch { service.present(transfer) } },
        onIgnore = { scope.launch { service.ignoreCurrentRelease() } },
        onOpenRelease = { openExternalLink(context, it) }, transferState = download,
        onDownload = { source ->
            if (BuildConfig.UPDATE_DOWNLOAD_EXPERIENCE) {
                if (transfer.state.value.download is UpdateDownloadState.Ready) transfer.cancel()
                transfer.download(source)
            } else scope.launch { service.downloadLatest(transfer, source) }
        }, onInstall = transfer::install, onCancel = transfer::cancel,
        onChangeSource = transfer::changeSource, downloadExperience = BuildConfig.UPDATE_DOWNLOAD_EXPERIENCE,
        settings = settings, onAutoCheck = { scope.launch { service.settings.setAutoCheck(it) } },
        onChannel = { scope.launch { service.settings.setChannel(it); service.present(transfer) } }, cover = cover,
        origin = origin, onPresentedChanged = onPresentedChanged, versionPreview = versionPreview, sourceCheck = sourceCheck,
        onSourceSelected = { source -> scope.launch {
            try { service.settings.setDownloadSource(source) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { context.showMusicMessage("无法保存下载源，请重试") }
        } },
        installedNotesState = installedNotes, onRetryInstalledNotes = { scope.launch { service.loadInstalledNotes() } })
    if (!visible) prompt?.let { available ->
        UpdateAvailablePrompt(available, onIgnore = { scope.launch { service.ignoreCurrentRelease() } },
            onView = service::viewPrompt, onDismiss = service::dismissPrompt)
    }
}

@Composable
fun UpdateDialogContent(state: UpdateState, onDismiss: () -> Unit, onRetry: () -> Unit,
                        onIgnore: () -> Unit, onOpenRelease: (String) -> Unit, preview: Boolean = false,
                        transferState: UpdateTransferState = UpdateTransferState(),
                        onDownload: ((UpdateSource) -> Unit)? = null, onInstall: () -> Unit = {},
                        onCancel: () -> Unit = {}, onChangeSource: ((UpdateSource) -> Unit)? = null,
                        downloadExperience: Boolean = false) {
    val release = (state as? UpdateState.Available)?.release
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var source by remember(release?.version) { mutableStateOf(if (release?.isCi == true) UpdateSource.GITHUB else UpdateSource.default) }
    var showSources by remember { mutableStateOf(false) }
    var previewProgress by remember { mutableFloatStateOf(-1f) }
    val previewDownloading = previewProgress in 0f..<1f
    val downloading = transferState.download is UpdateDownloadState.Downloading || previewDownloading
    val ready = transferState.download is UpdateDownloadState.Ready || previewProgress >= 1f
    LaunchedEffect(transferState.activeSource) { transferState.activeSource?.let { source = it } }
    val animatedProgress by animateFloatAsState(targetValue = when (val value = transferState.download) {
        is UpdateDownloadState.Downloading -> (value.received.toDouble() / value.total.coerceAtLeast(1)).toFloat().coerceIn(0f, 1f)
        is UpdateDownloadState.Ready -> 1f
        else -> previewProgress.coerceIn(0f, 1f)
    }, animationSpec = tween(180), label = "update_progress")
    OverlayDialog(show = true, insideMargin = DpSize(20.dp, 18.dp),
        onDismissRequest = if (transferState.installing) null else onDismiss) {
        Column(Modifier.fillMaxWidth().heightIn(max =
            (LocalConfiguration.current.screenHeightDp * .82f).dp.coerceAtMost(680.dp))) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (release != null && downloadExperience) "下载体验" else if (release != null) "发现新版本" else "检查更新",
                style = MusicTheme.typography.dialogTitle, modifier = Modifier.weight(1f))
            if (release != null) Text("v${release.version}", style = MusicTheme.typography.codeInline,
                color = COUITheme.colorScheme.primary,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (release != null) Text(MusicTextFormat.joinMetadata(if (release.isCi) "CI 版" else "正式版", "安装包 ${formatSize(release.size)}"),
            style = MusicTheme.typography.numericCounter, color = COUITheme.colorScheme.labelSecondaryVariant,
            modifier = Modifier.padding(top = MusicTypographySpacing.InnerGapDefault))
        Spacer(Modifier.height(14.dp))
        if (downloadExperience) Text("下载进度优先显示在灵动岛；完成后可点击查看更新详情。", style = MusicTheme.typography.bodyCompact,
            color = COUITheme.colorScheme.primary, modifier = Modifier.padding(bottom = 10.dp))
        val message = when (state) {
            UpdateState.Idle, UpdateState.Checking -> "正在检查更新…"
            UpdateState.UpToDate -> "当前已是最新版本"
            is UpdateState.Failed -> state.reason
            is UpdateState.Available -> state.release.notes.ifBlank { "新版本已发布。" }
        }
        val notesHeight = (LocalConfiguration.current.screenHeightDp - 240).coerceIn(88, 440).dp
        val notesModifier = Modifier.fillMaxWidth().heightIn(max = notesHeight)
            .weight(1f, fill = false).verticalScroll(rememberScrollState()).testTag("update_message")
        if (release != null) MarkdownText(stripVersionHeadings(release.version, message), modifier = notesModifier, compact = true)
        else Text(message, style = MusicTheme.typography.bodyPrimary, modifier = notesModifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth))
        if (release != null) {
            if (preview) Text("测试预览", style = MusicTheme.typography.chipLabel, color = COUITheme.colorScheme.labelSecondaryVariant,
                modifier = Modifier.padding(top = 8.dp))
            Spacer(Modifier.height(12.dp))
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().clickable(
                enabled = (!downloading || onChangeSource != null) && !ready && !transferState.installing,
                role = Role.Button, onClick = { showSources = true })
                .padding(vertical = 14.dp).testTag("update_source"), verticalAlignment = Alignment.CenterVertically) {
                Text(MusicTextFormat.joinMetadata("下载源", source.compactLabel()), modifier = Modifier.weight(1f), style = MusicTheme.typography.preferenceTitle)
                Text("选择 ›", color = COUITheme.colorScheme.labelSecondaryVariant, style = MusicTheme.typography.actionLink)
            }
            when {
                previewDownloading -> {
                    Text("${formatReceived((release.size * previewProgress).toLong())} / ${formatSize(release.size)}", style = MusicTheme.typography.numericCounter)
                    LinearProgressIndicator(progress = animatedProgress, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                }
                previewProgress >= 1f -> Text("测试下载完成，未下载真实安装包", style = MusicTheme.typography.bodyCompact)
                else -> when (val download = transferState.download) {
                    is UpdateDownloadState.Downloading -> {
                        transferState.activeSource?.let { active ->
                            Text(if (transferState.attempt > 1) "已切换至 ${active.label}（${transferState.attempt}/${transferState.totalSources}）"
                                else "正在使用 ${active.label}", style = MusicTheme.typography.numericCounter, modifier = Modifier.testTag("update_active_source"))
                        }
                        Text(MusicTextFormat.joinMetadata("${formatReceived(download.received)} / ${formatSize(download.total)}", "${(animatedProgress * 100).toInt()}%"),
                            style = MusicTheme.typography.numericCounter)
                        LinearProgressIndicator(progress = animatedProgress,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                        Text("关闭弹窗后继续下载，可从设置或通知查看进度", style = COUITheme.textStyles.description,
                            color = COUITheme.colorScheme.labelSecondaryVariant, modifier = Modifier.padding(top = 6.dp))
                    }
                    is UpdateDownloadState.Ready -> Text("下载完成，已校验安装包", style = MusicTheme.typography.bodyCompact,
                        color = COUITheme.colorScheme.primary)
                    is UpdateDownloadState.Failed -> Text(download.message, style = MusicTheme.typography.bodyCompact, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    UpdateDownloadState.Idle -> Text("下载失败时自动尝试其他来源", style = COUITheme.textStyles.description,
                        color = COUITheme.colorScheme.labelSecondaryVariant)
                }
            }
            transferState.message?.let { Text(it, style = MusicTheme.typography.bodyCompact, maxLines = 3, overflow = TextOverflow.Ellipsis) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MusicDialogButton(if (downloading) "后台下载" else "关闭", onClick = onDismiss,
                enabled = !transferState.installing, minHeight = 48.dp,
                insideMargin = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                textStyle = MusicTheme.typography.buttonPrimary,
                modifier = Modifier.weight(1f).testTag("update_close"))
            if (release != null) {
                val verifiedAsset = release.apkUrl != null && release.size in 1..UpdateDownloader.MAX_APK_BYTES &&
                    Regex("[a-f0-9]{64}").matches(release.sha256)
                val label = when {
                    transferState.installing -> "请求安装…"
                    ready -> "请求安装"
                    !verifiedAsset && !preview -> "查看发布"
                    transferState.download is UpdateDownloadState.Failed -> "重试下载"
                    downloading -> "取消下载"
                    else -> "下载更新"
                }
                Button(onClick = {
                    if (preview) {
                        if (ready) context.showMusicMessage("测试预览不会安装应用")
                        else scope.launch {
                            previewProgress = 0f
                            repeat(10) { delay(120); previewProgress = (it + 1) / 10f }
                        }
                    } else if (downloading) onCancel()
                    else if (ready) onInstall()
                    else if (verifiedAsset && onDownload != null) onDownload(source)
                    else onOpenRelease(release.pageUrl)
                }, enabled = !previewDownloading && !transferState.installing,
                    minHeight = 48.dp, insideMargin = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    colors = ButtonDefaults.buttonColorsPrimary(), material = ButtonMaterial.None,
                    modifier = Modifier.weight(1f).testTag("update_download")) {
                    Text(label, style = MusicTheme.typography.buttonPrimary)
                }
            } else if (state is UpdateState.Failed) Button(onClick = onRetry,
                colors = ButtonDefaults.buttonColorsPrimary(), material = ButtonMaterial.None,
                modifier = Modifier.weight(1f)) { Text("重试", style = MusicTheme.typography.buttonPrimary) }
        }
        if (release != null && !downloading && !ready && !transferState.installing) Box(
            Modifier.fillMaxWidth().heightIn(min = 40.dp).clickable(role = Role.Button, onClick = onIgnore)
                .testTag("update_ignore"), contentAlignment = Alignment.Center) {
            Text("忽略此版本", style = MusicTheme.typography.actionLink, color = COUITheme.colorScheme.labelSecondaryVariant)
        }
        }
    }
    if (showSources && release != null) UpdateSourceDialog(release, source,
        channel = if (release.isCi) UpdateChannel.CI else UpdateChannel.STABLE,
        downloading = downloading, onDismiss = { showSources = false }, onSelect = { next ->
            if (next != source) { source = next; if (downloading) onChangeSource?.invoke(next) }
            showSources = false
        })
}

private fun UpdateSource.compactLabel() = when (this) {
    UpdateSource.CURRENTMUSIC -> "专用镜像"
    UpdateSource.GITHUB -> "GitHub 原站"
    UpdateSource.TBAP -> "TBAP 镜像"
    UpdateSource.GH_PROXY -> "GH-Proxy 镜像"
    UpdateSource.GEEKERTAO -> "Geekertao 镜像"
    UpdateSource.DPIK -> "DPIK 镜像"
}

private fun formatReceived(value: Long) = if (value <= 0) MusicTextFormat.valueWithUnit(0, "MB") else formatSize(value)

private fun formatSize(value: Long): String = if (value <= 0) "大小未提供" else when {
    value >= 1024 * 1024 -> MusicTextFormat.valueWithUnit(String.format(java.util.Locale.ROOT, "%.1f", value / (1024.0 * 1024)), "MB")
    value >= 1024 -> MusicTextFormat.valueWithUnit(String.format(java.util.Locale.ROOT, "%.1f", value / 1024.0), "KB")
    else -> MusicTextFormat.valueWithUnit(value, "B")
}
