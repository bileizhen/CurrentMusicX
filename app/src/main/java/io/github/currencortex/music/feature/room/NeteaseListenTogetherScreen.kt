package io.github.currencortex.music.feature.room


import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.media.ListenTogetherPair
import io.github.currencortex.music.core.media.ListenTogetherParticipant
import io.github.currencortex.music.core.media.PlayerState
import io.github.currencortex.music.core.netease.NeteaseAccountState
import io.github.currencortex.music.core.netease.listen.ListenTogetherOperation
import io.github.currencortex.music.core.netease.listen.NeteaseListenTogetherState
import io.github.currencortex.music.data.netease.listen.ListenTogetherInvitation
import io.github.currencortex.music.feature.player.NeteaseSongsCollectionDialog
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.LocalAppearanceFontProfile
import io.github.currencortex.music.ui.theme.LocalCustomTypeface
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.currencortex.music.ui.util.showMusicError
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

private data class ListenPageSnapshot(val archive: ListenTogetherArchiveState, val fate: ListenTogetherFateState) {
    val key: String get() = when {
        fate.partnerUid != null -> "fate:${fate.partnerUid}"
        archive.page != null -> "${archive.page}:${archive.peerFilter}:${archive.reportRoomId}"
        else -> "session"
    }
    val depth: Int get() = when {
        fate.partnerUid != null -> 4
        archive.page == ListenArchivePage.REPORT -> 3
        archive.page == ListenArchivePage.RANKING || archive.peerFilter != null -> 2
        archive.page != null -> 1
        else -> 0
    }
}

/** Actions are explicit, so opening this page cannot send an invitation to another person. */
internal data class NeteaseListenTogetherActions(
    val create: () -> Unit, val join: (String) -> Unit, val resume: () -> Unit,
    val refresh: () -> Unit, val leave: () -> Unit, val dismissError: () -> Unit,
    val copyInvitation: suspend (String) -> Unit, val pasteInvitation: suspend () -> String?)

@Composable internal fun NeteaseListenTogetherScreen(container: AppContainer, onBack: () -> Unit,
    onSearch: () -> Unit, onPlayer: () -> Unit, onBinding: (() -> Unit)? = null,
    onDialogActive: (Boolean) -> Unit = {}, initialInvitation: String? = null) {
    val controller = container.listenTogether
    val state by controller.state.collectAsStateWithLifecycle()
    val account by container.neteaseSessions.state.collectAsStateWithLifecycle()
    val playback by container.playerController.state.collectAsStateWithLifecycle()
    val cmRoom by container.roomSession.state.collectAsStateWithLifecycle()
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val customTypeface = LocalCustomTypeface.current
    val isWenkai = LocalAppearanceFontProfile.current.isWenkai
    val scope = rememberCoroutineScope()
    val archiveController = remember(container, account.revision) {
        ListenTogetherHistoryController(container.listenTogetherHistory, scope, container.musicRepository::details)
    }
    val archive by archiveController.state.collectAsStateWithLifecycle()
    val fateController = remember(container, account.revision) {
        ListenTogetherFateController(container.listenTogetherFate, scope) { container.errorNotices.show(it) }
    }
    val fate by fateController.state.collectAsStateWithLifecycle()
    var deleteFate by remember(account.revision) { mutableStateOf<io.github.currencortex.music.data.netease.listen.ListenTogetherFateReport?>(null) }
    var invitePeer by remember(account.revision) { mutableStateOf<io.github.currencortex.music.data.netease.listen.ListenTogetherParticipant?>(null) }
    var shareJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var fateShareJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var fateSharing by remember { mutableStateOf(false) }
    var reportSharing by remember { mutableStateOf(false) }
    var mainDialogActive by remember { mutableStateOf(false) }
    val page = ListenPageSnapshot(archive, fate)
    val pageActive = LocalMusicPageActive.current
    BackHandler(enabled = pageActive) {
        when {
            fate.partnerUid != null -> if (!fate.deleting) fateController.close()
            archive.page != null -> archiveController.back()
            else -> onBack()
        }
    }
    val collectionShown = !archive.collectionSongs.isNullOrEmpty()
    LaunchedEffect(page.key, mainDialogActive, deleteFate, invitePeer, collectionShown) {
        onDialogActive(deleteFate != null || invitePeer != null || collectionShown || (page.key == "session" && mainDialogActive))
    }
    DisposableEffect(Unit) { onDispose { onDialogActive(false) } }
    DisposableEffect(archiveController) { onDispose { archiveController.close(); shareJob?.cancel() } }
    DisposableEffect(fateController) { onDispose { fateController.close(); fateShareJob?.cancel() } }
    LaunchedEffect(fate.partnerUid) { if (fate.partnerUid == null) { fateShareJob?.cancel(); fateSharing = false; deleteFate = null } }
    LaunchedEffect(fate.deleted) { if (fate.deleted) { fateController.close(); archiveController.history() } }
    LaunchedEffect(archive.page, archive.reportRoomId, fate.partnerUid) { shareJob?.cancel() }
    LaunchedEffect(state.endedRoom?.roomId, state.endedOwnerUid, account.revision) {
        state.endedRoom?.takeIf { state.endedOwnerUid == account.profile?.uid }?.let { ended ->
            // Leaving another room to accept a link should keep the invitation form visible.
            if (initialInvitation == null || ListenTogetherInvitation.parse(initialInvitation)?.roomId == ended.roomId)
                archiveController.report(ended.roomId, ended)
            controller.dismissEndedRoom()
        }
    }
    LaunchedEffect(controller, account.revision) {
        if (account.loggedIn && !account.stale && (account.profile?.uid ?: 0) > 0) controller.refresh()
    }
    key(account.revision) {
        ListenTogetherPageTransition(page, { it.key }, { it.depth }, Modifier.fillMaxSize().testTag("listen_page_transition")) { snapshot ->
            val archive = snapshot.archive
            val fate = snapshot.fate
            val visible = pageActive && snapshot.key == page.key
            if (fate.partnerUid != null) {
                ListenTogetherFateContent(fate.report, fate.loading, fate.permissionRequired,
                    onBack = { if (!fate.deleting) fateController.close() }, onRetry = fateController::retry,
                    onHistory = { uid -> fateController.close(); archiveController.history(uid) },
                    onShare = { report -> if (fateShareJob?.isActive != true) {
                        fateSharing = true
                        fateShareJob = scope.launch {
                            try {
                                val expected = fateController.shareSession(report)
                                container.listenTogetherFate.checkSession(expected)
                                val file = ListenTogetherFateSharing.create(context, report, customTypeface, isWenkai)
                                try {
                                    container.listenTogetherFate.checkSession(expected)
                                    if (fateController.state.value.report === report) {
                                        context.startActivity(Intent.createChooser(ListenTogetherFateSharing.intent(context, report, file), "分享缘分报告"))
                                    } else file.delete()
                                } catch (failure: Exception) { file.delete(); throw failure }
                            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                            catch (_: Exception) { context.showMusicError("暂时无法分享缘分报告，请重试") }
                            finally { fateSharing = false }
                        }
                    } },
                    onDeleteRequest = { deleteFate = fate.report },
                    onOfficial = { report -> try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(report.officialUrl()))) }
                        catch (_: Exception) { context.showMusicError("无法打开网易云缘分报告") } },
                    onInvite = { report -> if (report.canInvite && !report.peer.masked && !state.active) {
                        fateController.close(); invitePeer = report.peer
                    } }, activeRoom = state.active,
                    busy = fate.deleting, sharing = fateSharing, error = fate.error != null)
                ListenTogetherFateDeleteDialog(deleteFate != null && visible, deleteFate?.takeIf { visible },
                    onDismiss = { deleteFate = null }, onConfirm = { records ->
                        deleteFate?.let { fateController.deleteConfirmed(it, records) }
                        deleteFate = null
                    })
            } else if (archive.page != null) {
                val collectionShown = visible && !archive.collectionSongs.isNullOrEmpty()
                val back = { archiveController.back() }
                ListenTogetherHistoryContent(archive, onBack = back, onHistory = archiveController::history,
                    onRanking = archiveController::ranking, onReport = { roomId ->
                        val knownPeer = archive.history?.records?.firstOrNull { it.roomId == roomId }?.user
                        val knownRoom = io.github.currencortex.music.data.netease.listen.ListenTogetherRoom(roomId,
                            archive.self?.userId ?: 0, listOfNotNull(archive.self, knownPeer))
                        archiveController.report(roomId, knownRoom)
                    },
                    onMore = archiveController::more, onRetry = archiveController::retry,
                    onInvite = { if (!state.active) invitePeer = it },
                    onShare = { report -> if (shareJob?.isActive != true) {
                        reportSharing = true
                        shareJob = scope.launch {
                            try {
                                val file = ListenTogetherReportSharing.create(context, report, customTypeface, isWenkai)
                                try {
                                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                    if (archiveController.state.value.report === report && fateController.state.value.partnerUid == null)
                                        context.startActivity(Intent.createChooser(ListenTogetherReportSharing.intent(context, report, file), "分享一起听报告"))
                                    else file.delete()
                                } catch (failure: Exception) { file.delete(); throw failure }
                            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                            catch (_: Exception) { context.showMusicError("暂时无法分享报告，请重试") }
                            finally { reportSharing = false }
                        }
                    } },
                    onCollect = archiveController::collectSongs,
                    onOfficial = { report -> try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(report.officialUrl()))) }
                        catch (_: Exception) { context.showMusicError("无法打开官方报告") } },
                    activeRoom = state.active, sharing = reportSharing, onFate = { peer, scene -> fateController.open(peer.userId, scene) })
                NeteaseSongsCollectionDialog(archive.collectionSongs.orEmpty(), collectionShown,
                    archiveController::dismissCollection,
                    loadPlaylists = { container.neteaseLibrary.playlists(fresh = true).filter { it.nativeOwned } },
                    collect = { id, songs -> container.neteaseLibrary.addAll(id, songs); Unit })
                val peer = invitePeer?.takeIf { visible }
                SettingsDialog(
                    show = peer != null,
                    title = "再次一起听",
                    onDismissRequest = { invitePeer = null },
                    summary = peer?.let { "创建新的双人会话后，可复制邀请链接发给${it.nickname.ifBlank { "好友" }}。" },
                    positiveText = "创建一起听",
                    onPositive = { invitePeer = null; archiveController.close(); controller.create() },
                    positiveEnabled = !state.active && !state.busy,
                    negativeText = "取消",
                    onNegative = { invitePeer = null },
                )
            } else {
                NeteaseListenTogetherContent(state, account, playback,
                    actions = NeteaseListenTogetherActions(controller::create, controller::join, controller::resume,
                        controller::refresh, controller::leave, controller::dismissError,
                        copyInvitation = { url -> clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("网易云一起听邀请", url))) },
                        pasteInvitation = { clipboard.getClipEntry()?.clipData?.let { clip ->
                            if (clip.itemCount > 0) clip.getItemAt(0).coerceToText(context)?.toString() else null
                        } }),
                    onBack = onBack, onSearch = onSearch, onPlayer = onPlayer, onBinding = onBinding,
                    currentMusicRoomActive = cmRoom.detail != null, onDialogActive = { mainDialogActive = it },
                    onHistory = { archiveController.history() }, initialInvitation = initialInvitation)
            }
        }
    }
}

@Composable internal fun NeteaseListenTogetherContent(state: NeteaseListenTogetherState,
    account: NeteaseAccountState, playback: PlayerState, actions: NeteaseListenTogetherActions,
    onBack: () -> Unit, onSearch: () -> Unit, onPlayer: () -> Unit,
    onBinding: (() -> Unit)? = null, currentMusicRoomActive: Boolean = false,
    onDialogActive: (Boolean) -> Unit = {}, onHistory: (() -> Unit)? = null, initialInvitation: String? = null) {
    val colors = COUITheme.colorScheme
    val ready = account.loggedIn && !account.stale && (account.profile?.uid ?: 0) > 0
    val canStart = ready && !state.busy && !currentMusicRoomActive
    val showAccountCard = !ready
    val accountSummary = when { account.stale -> "本机网易云登录已过期"; ready -> "已登录 · ${account.profile?.nickname?.ifBlank { "网易云用户" }}"; else -> "尚未登录本机网易云账号" }
    var invite by rememberSaveable(account.revision, initialInvitation) { mutableStateOf(initialInvitation.orEmpty()) }
    val requestedRoomId = remember(initialInvitation) { initialInvitation?.let(ListenTogetherInvitation::parse)?.roomId }
    var inputError by remember(account.revision) { mutableStateOf<String?>(null) }
    var clipboardMessage by remember { mutableStateOf<String?>(null) }
    var leaveConfirmation by remember { mutableStateOf(false) }
    var copying by remember(state.room?.roomId) { mutableStateOf(false) }
    var pasting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    LaunchedEffect(leaveConfirmation) { onDialogActive(leaveConfirmation) }
    DisposableEffect(Unit) { onDispose { onDialogActive(false) } }
    LaunchedEffect(state.room?.roomId, account.revision) { clipboardMessage = null }
    LaunchedEffect(state.busy) { if (state.busy) focus.clearFocus() }
    LaunchedEffect(state.active, state.room?.roomId) {
        if (state.active) {
            if (requestedRoomId == null || requestedRoomId == state.room?.roomId) invite = ""
            inputError = null
        } else leaveConfirmation = false
    }
    fun phase(value: NeteaseListenTogetherState) = when {
        value.active -> "active:${value.room?.roomId}"
        ready && !currentMusicRoomActive && value.busy && value.availableRoom == null &&
            value.operation in setOf(ListenTogetherOperation.REFRESH, ListenTogetherOperation.RESTORE) -> "checking"
        else -> "idle"
    }
    MusicSubpage("双人一起听", "netease_listen_screen", onBack, backTag = "netease_listen_back",
        actions = {
            if (ready && onHistory != null) GlassIconButton(onHistory, "一起听记录", Modifier.testTag("netease_listen_history")) {
                Icon(MusicIcons.Update, null)
            }
        }) { topInset ->
        ListenTogetherPageTransition(state, ::phase, { if (it.active) 1 else 0 }, Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp)) { state ->
        if (phase(state) == "checking") {
            SpringLazyColumn(Modifier.fillMaxSize(), contentPadding = musicScrollPadding(PaddingValues(top = topInset + 8.dp, bottom = 24.dp))) {
                item { ListenTogetherSkeleton(if (state.operation == ListenTogetherOperation.RESTORE) "正在恢复一起听…" else "正在检查已有会话…",
                    "netease_listen_loading", rows = 2) }
            }
        } else SpringLazyColumn(Modifier.fillMaxSize().testTag("netease_listen_content"),
            contentPadding = musicScrollPadding(PaddingValues(top = topInset + 8.dp, bottom = 24.dp)),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!showAccountCard) item {
                SettingsGroup {
                    SettingsPreference("网易云音乐", accountSummary, Modifier.testTag("netease_listen_account"),
                        leading = { Icon(MusicIcons.Headphones, null, tint = colors.primary) })
                }
            }
            if (showAccountCard) item { SettingsGroup(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapLoose)) {
                Text("网易云账号", style = MusicTheme.typography.subsectionTitle)
                Text(accountSummary, Modifier.testTag("netease_listen_account"), style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                if (!ready) {
                    Text("登录后，与网易云音乐好友同步听同一首歌。", style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant,
                        modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth))
                    if (onBinding != null) MusicTextAction(if (account.stale) "重新登录网易云" else "登录网易云", onBinding,
                        Modifier.testTag("netease_listen_login"))
                }
            } } }
            if (currentMusicRoomActive) item { SettingsGroup(Modifier.fillMaxWidth()) { Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                Text("正在使用 CurrentMusic 房间", style = MusicTheme.typography.subsectionTitle)
                Text("请先退出当前房间，再开启网易云双人一起听。", style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant,
                    modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth))
                MusicTextAction("返回房间", onBack)
            } } }
            state.error?.let { error -> item { SettingsGroup(Modifier.fillMaxWidth().testTag("netease_listen_error")) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                    Text(error, style = MusicTheme.typography.bodySecondary, color = colors.error,
                        modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth))
                    Row { MusicTextAction("重试同步", actions.refresh, Modifier.testTag("netease_listen_retry"), enabled = ready && !state.busy)
                        MusicTextAction("知道了", actions.dismissError) }
                }
            } } }
            if (state.active) {
                if (requestedRoomId != null && requestedRoomId != state.room?.roomId && invite.isNotBlank()) item {
                    SettingsGroup(Modifier.fillMaxWidth().testTag("netease_listen_pending_invitation")) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                            Text("收到一起听邀请", style = MusicTheme.typography.subsectionTitle)
                            Text("请先退出当前会话，再确认加入邀请中的会话。邀请链接已保留。",
                                style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant,
                                modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth))
                        }
                    }
                }
                item { SettingsGroup(Modifier.fillMaxWidth().testTag("netease_listen_session")) { Column(Modifier.padding(20.dp)) {
                    val participants = state.room?.participants.orEmpty()
                    val pair = ListenTogetherPair(participants.map { ListenTogetherParticipant(it.userId, it.nickname, it.avatarUrl) })
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        ListeningPairArtwork(pair, Modifier.size(84.dp, 52.dp))
                        Column(Modifier.weight(1f).padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                            Text(if (participants.size >= 2) "正在一起听" else "等待好友加入", style = COUITheme.textStyles.headlineM)
                            Text(MusicTextFormat.joinMetadata(participants.map { it.nickname.ifBlank { "网易云用户" } }).ifBlank { account.profile?.nickname.orEmpty() },
                                style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            AnimatedContent(when {
                                state.operation == ListenTogetherOperation.LEAVE -> "正在退出一起听…"
                                state.busy -> "正在同步…"
                                state.connected -> "已连接 · 播放同步中"
                                else -> "正在恢复同步…"
                            }, transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) }, label = "listen-connection") { message ->
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (state.busy || !state.connected) ListenProgress(size = 12.dp)
                                    else Box(Modifier.size(5.dp).background(colors.primary, CircleShape))
                                    Text(message, Modifier.testTag("netease_listen_connection"), style = MusicTheme.typography.navLabel, color = colors.primary)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                    val invitation = state.invitationUrl
                    SettingsActionButton(
                        if (copying) "正在复制…" else if (clipboardMessage == "邀请链接已复制") "已复制邀请链接" else "复制邀请链接",
                        onClick = { if (invitation != null && !copying) scope.launch {
                        copying = true
                        clipboardMessage = try { actions.copyInvitation(invitation); "邀请链接已复制" }
                        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                        catch (_: Exception) { "暂时无法复制，请重试" }
                        finally { copying = false }
                    } },
                        enabled = !invitation.isNullOrBlank() && !copying && !state.busy, primary = true,
                        modifier = Modifier.fillMaxWidth().testTag("netease_listen_copy"))
                    Text(MusicTextFormat.stripTrailingTitlePeriod(clipboardMessage ?: "好友可在网易云音乐打开链接加入"),
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        style = COUITheme.textStyles.caption,
                        color = if (clipboardMessage == null) colors.labelSecondaryVariant else colors.primary,
                        textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SettingsActionButton(if (state.operation == ListenTogetherOperation.REFRESH) "正在同步…" else "刷新同步",
                            actions.refresh, Modifier.weight(1f).testTag("netease_listen_refresh"), enabled = ready && !state.busy)
                        SettingsActionButton("退出一起听", { leaveConfirmation = true }, Modifier.weight(1f).testTag("netease_listen_leave"), enabled = !state.busy, destructive = true)
                    }
                } } }
                item { SettingsGroup(Modifier.fillMaxWidth().testTag("netease_listen_now_playing")) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        AnimatedContent(playback.song, contentKey = { it?.id }, label = "listen-now-playing",
                            transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) }) { song ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        MusicCover(song?.cover.orEmpty(), Modifier.size(56.dp), cornerRadius = 12.dp)
                        Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("正在播放", Modifier.weight(1f), style = COUITheme.textStyles.caption, color = colors.labelSecondaryVariant)
                                Text(MusicTextFormat.valueWithUnit(state.queueCount, "首"), style = MusicTheme.typography.numericCounter, color = colors.labelSecondaryVariant)
                            }
                            Text(song?.name ?: "等待选择歌曲", maxLines = 2, overflow = TextOverflow.Ellipsis, style = COUITheme.textStyles.headlineXS)
                            song?.artists?.takeIf(String::isNotBlank)?.let { Text(it, style = MusicTheme.typography.trackSubtitle, color = colors.labelSecondaryVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        } }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SettingsActionButton("选择歌曲", onSearch, Modifier.weight(1f).testTag("netease_listen_search"), enabled = !state.busy)
                        SettingsActionButton("打开播放器", onPlayer, Modifier.weight(1f).testTag("netease_listen_player"), enabled = playback.song != null)
                    }
                } } }
            } else {
                if (state.availableRoom != null) item { SettingsGroup(Modifier.fillMaxWidth()) { Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapLoose)) {
                    Text("发现已有一起听会话", style = MusicTheme.typography.sectionTitle)
                    Text("恢复后在本机继续同步播放。", style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant,
                        modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth))
                    SettingsActionButton(if (state.operation == ListenTogetherOperation.RESTORE) "正在恢复…" else "恢复一起听",
                        actions.resume, Modifier.fillMaxWidth().testTag("netease_listen_resume"), enabled = canStart)
                } } }
                item { SettingsGroup(Modifier.fillMaxWidth()) { Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapLoose)) {
                    Text("和好友听同一首歌", style = COUITheme.textStyles.headlineM)
                    Text("创建双人会话，复制邀请链接，与好友同步播放、暂停和切歌。", style = MusicTheme.typography.bodySecondary, color = colors.labelSecondaryVariant,
                        modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth))
                    SettingsActionButton(if (state.operation == ListenTogetherOperation.CREATE) "正在创建…" else "创建一起听",
                        actions.create, Modifier.fillMaxWidth().testTag("netease_listen_create"), primary = true, enabled = canStart)
                } } }
                item { SettingsGroup(Modifier.fillMaxWidth()) { Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("加入好友", style = MusicTheme.typography.sectionTitle)
                    TextField(invite, { invite = it; inputError = null; clipboardMessage = null }, label = "网易云一起听邀请链接",
                        enabled = !state.busy, modifier = Modifier.fillMaxWidth().testTag("netease_listen_invite"))
                    inputError?.let { Text(it, Modifier.testTag("netease_listen_invite_error"), style = MusicTheme.typography.trackSubtitle, color = colors.error) }
                    clipboardMessage?.let { Text(it, style = MusicTheme.typography.trackSubtitle, color = colors.labelSecondaryVariant) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        MusicTextAction(if (pasting) "正在粘贴…" else "粘贴邀请", {
                            scope.launch {
                                pasting = true
                                try {
                                    val value = actions.pasteInvitation()
                                    if (value.isNullOrBlank()) clipboardMessage = "剪贴板中没有邀请链接"
                                    else { invite = value; inputError = null; clipboardMessage = null }
                                } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                                catch (_: Exception) { clipboardMessage = "暂时无法读取剪贴板，请手动粘贴" }
                                finally { pasting = false }
                            }
                        }, Modifier.testTag("netease_listen_paste"), enabled = !state.busy && !pasting)
                        MusicTextAction(if (state.operation == ListenTogetherOperation.JOIN) "正在加入…" else "加入一起听", {
                            if (!ListenTogetherInvitation.isSupported(invite)) inputError = "请粘贴有效的网易云一起听邀请链接"
                            else { focus.clearFocus(); actions.join(invite.trim()) }
                        }, Modifier.testTag("netease_listen_join"), enabled = canStart && invite.isNotBlank())
                    }
                    if (state.operation == ListenTogetherOperation.JOIN) ListenLoadingLabel("正在连接好友的会话…", Modifier.testTag("netease_listen_join_loading"))
                    Text("请使用网易云音乐的邀请链接；CurrentMusic 六位房间号请返回房间页加入。", style = COUITheme.textStyles.description,
                        color = colors.labelSecondaryVariant, modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth))
                } } }
                if (ready && onHistory != null) item {
                    SettingsGroup { MusicDestinationRow("一起听记录", onHistory, summary = "历史、排行与缘分报告") }
                }
                item { MusicTextAction(if (state.busy) "正在检查…" else "检查已有会话", actions.refresh,
                    Modifier.testTag("netease_listen_check"), enabled = ready && !state.busy) }
            }
        }
        }
    }
    SettingsDialog(
        show = leaveConfirmation && LocalMusicPageActive.current,
        title = "退出双人一起听",
        onDismissRequest = { leaveConfirmation = false },
        summary = "退出将结束当前双人会话，并恢复本机播放队列。",
        positiveText = "确认退出",
        onPositive = { leaveConfirmation = false; actions.leave() },
        positiveEnabled = !state.busy,
        negativeText = "取消",
        onNegative = { leaveConfirmation = false },
        destructive = true,
    )
}
