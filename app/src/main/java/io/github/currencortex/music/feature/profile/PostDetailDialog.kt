package io.github.currencortex.music.feature.profile

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.data.profile.POST_COMMENT_LIMIT
import io.github.currencortex.music.data.profile.CommentBlockedUser
import kotlinx.coroutines.launch
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.data.profile.PostComment
import io.github.currencortex.music.data.profile.PostReplyTarget
import io.github.currencortex.music.data.profile.postCharacterCount
import io.github.currencortex.music.feature.update.MarkdownText
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.currencortex.music.ui.util.collectAsPageState
import io.github.currencortex.music.ui.util.viewModelFactory
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.effect.LocalPanelMaterialBlur
import io.github.suqi8.coui.kmp.effect.LocalPopupMaterialBlur
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable
internal fun PostDetailDialog(vm: PostsViewModel, state: PostsState, navigate: (String) -> Unit, signedIn: Boolean) {
    val density = LocalDensity.current
    val close = { if (!state.busy) vm.detail(null) }
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
        dismissOnBackPress = !state.busy, dismissOnClickOutside = false)) {
        CompositionLocalProvider(
            LocalGlassBackdrop provides null,
            LocalPanelMaterialBlur provides null,
            LocalPopupMaterialBlur provides null,
            LocalMusicBottomInset provides 0.dp,
            LocalDensity provides density,
        ) {
            // The platform Dialog window is above the root Scaffold. Give this window its own
            // popup host and keep the detail's overlays inside it; otherwise the comment menu
            // renders behind the window and its taps never reach the menu.
            Scaffold(modifier = Modifier.fillMaxSize(), containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0, 0, 0, 0)) {
                PostDetailPage(vm, state, { route -> vm.detail(null); navigate(route) }, signedIn, close,
                    overlaysInRoot = false)
            }
        }
    }
}

internal class LinkedPostViewModels : ViewModel() {
    private class Entry(val requestId: String?, val store: ViewModelStore, val viewModel: PostsViewModel)
    private val entries = mutableStateMapOf<String, Entry>()

    operator fun get(route: String): PostsViewModel? = entries[route]?.viewModel

    fun open(container: AppContainer, route: String, postId: Long, requestId: String? = null) {
        val current = entries[route]
        if (current != null && (requestId == null || current.requestId == requestId || current.viewModel.state.value.busy)) return
        val store = ViewModelStore()
        val provider = ViewModelProvider.create(store, viewModelFactory { PostsViewModel(container, linkedPostId = postId) })
        val viewModel = provider[PostsViewModel::class]
        entries[route] = Entry(requestId, store, viewModel)
        current?.store?.clear()
    }

    fun retain(routes: Set<String>) {
        entries.keys.filterNot(routes::contains).forEach { entries.remove(it)?.store?.clear() }
    }

    override fun onCleared() = retain(emptySet())
}

@Composable
internal fun LinkedPostScreen(vm: PostsViewModel, navigate: (String) -> Unit, onBack: () -> Unit, onDeleted: () -> Unit) {
    val state by vm.state.collectAsPageState()
    val account by vm.container.accountRepository.state.collectAsStateWithLifecycle()
    val active = LocalMusicPageActive.current
    LaunchedEffect(active, state.linkedPostDeleted) {
        if (active && state.linkedPostDeleted) onDeleted()
    }
    val close = { if (!state.busy) onBack() }
    PostDetailPage(vm, state, navigate, account.account != null, close)
}

private val replyTargetSaver = listSaver<PostReplyTarget?, Any>(
    save = { if (it == null) emptyList() else listOf(it.id, it.userId, it.nickname) },
    restore = { if (it.isEmpty()) null else PostReplyTarget(it[0] as Long, it[1] as Long, it[2] as String) },
)

@Suppress("DEPRECATION")
@Composable
private fun PostDetailPage(
    vm: PostsViewModel,
    state: PostsState,
    navigate: (String) -> Unit,
    signedIn: Boolean,
    onBack: () -> Unit,
    // Inside the platform Dialog window the root host is behind the window, so its overlays
    // render into the Scaffold this page is wrapped in instead.
    overlaysInRoot: Boolean = true,
) {
    val id = state.detailId ?: return
    val post = state.detail
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val colors = COUITheme.colorScheme
    val list = rememberLazyListState()
    val bottomInset = LocalMusicBottomInset.current
    val openRoute: (String) -> Unit = { route -> if (!state.busy) navigate(route) }
    val commentOwner = state.commentOwner
    val canComment = signedIn && commentOwner != null
    var deletingPost by remember(id, commentOwner) { mutableStateOf(false) }
    var deletingComment by remember(id, commentOwner) { mutableStateOf<PostComment?>(null) }
    val (input, replyState, sentState) = key(id, commentOwner) {
        val text = rememberSaveable(saver = TextFieldState.Saver) { TextFieldState() }
        val target = rememberSaveable(stateSaver = replyTargetSaver) { mutableStateOf<PostReplyTarget?>(null) }
        val handled = rememberSaveable { mutableLongStateOf(state.postedCommentId ?: 0L) }
        Triple(text, target, handled)
    }
    var replyTo by replyState
    val blocks = vm.container.commentBlocks
    val blockRevision by blocks.revision.collectAsStateWithLifecycle()
    val blockOwner = blocks.owner()
    val blocked = remember(blockRevision, blockOwner) { blocks.cached(blockOwner).map { it.id }.toSet() }
    val visibleComments = state.comments.filterNot { it.author.id in blocked }
    val scope = rememberCoroutineScope()
    var blocking by remember(id, blockOwner) { mutableStateOf<PostComment?>(null) }
    var menuComment by remember(id, blockOwner) { mutableStateOf<PostComment?>(null) }
    var blockBusy by remember(id, blockOwner) { mutableStateOf(false) }
    var blockError by remember(id, blockOwner) { mutableStateOf<String?>(null) }
    LaunchedEffect(blockOwner) {
        blockOwner?.let { owner ->
            val result = appResult { blocks.refresh(owner) }
            if (result is AppResult.Failure) blockError = result.message
        }
    }
    LaunchedEffect(vm, id, blockOwner, blocked, state.busy) { vm.refreshCommentVisibility(id) }
    LaunchedEffect(blocked) {
        if (replyTo?.userId in blocked) replyTo = null
    }

    // A send can finish between the old Activity saving the composer and the new one restoring it.
    var lastSent by sentState
    LaunchedEffect(id, commentOwner, state.postedCommentId) {
        val sent = state.postedCommentId
        if (sent != null && lastSent != sent) {
            input.clearText()
            replyTo = null
            lastSent = sent
            val index = visibleComments.indexOfFirst { it.id == sent }
            if (index >= 0) list.scrollToItem(index + 2) // Post and comments header precede the rows.
        }
    }
    LaunchedEffect(post?.id) {
        if (post != null && state.focusComments) list.scrollToItem(1)
    }

    MusicSubpage("帖子详情", "post_detail", onBack, modifier = Modifier.background(colors.background).imePadding(),
        actions = {
            if (post != null && state.detailShareable) PostAction(MusicIcons.Share, "分享帖子", {
                val share = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, vm.postLink(post.id))
                context.startActivity(Intent.createChooser(share, "分享帖子"))
            })
        }) { topInset ->
        Column(Modifier.fillMaxSize().padding(top = topInset, bottom = bottomInset)) {
            val tabularFeatures = MusicTheme.typography.numericCounter.fontFeatureSettings
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list,
                contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.detailLoading) item { LoadingPostList() }
                state.detailError?.let { error -> item {
                    SettingsHint(error, error = true)
                    MusicTextAction("重试", { vm.detail(id, state.focusComments) })
                } }
                if (post != null) {
                    item {
                        SettingsGroup {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                PostAuthor(post, vm.container, openRoute, Modifier.fillMaxWidth())
                                if (post.title.isNotBlank()) Text(post.title, style = MusicTheme.typography.pageTitle)
                                SelectionContainer {
                                    MarkdownText(post.content, Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth), allowImages = false)
                                }
                                PostMusic(post, vm.container, openRoute)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    PostLikeButton(post, state.busy) {
                                        if (signedIn) vm.like(post) else openRoute("user/login")
                                    }
                                    PostAction(MusicIcons.Copy, "复制正文", { clipboard.setText(AnnotatedString(post.content)) })
                                    if (post.canDelete) PostAction(MusicIcons.Trash, "删除帖子",
                                        { deletingPost = true }, enabled = !state.busy)
                                }
                            }
                        }
                    }
                    item {
                        Text(
                            "评论 ${post.commentCount}",
                            Modifier.padding(top = 10.dp),
                            style = MusicTheme.typography.sectionTitle.copy(fontFeatureSettings = tabularFeatures),
                        )
                    }
                    items(visibleComments, key = { it.id }) { comment ->
                        SettingsGroup {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                                Text(comment.author.nickname.ifBlank { comment.author.username },
                                    Modifier.clickable(enabled = comment.author.id > 0) { openRoute("user/profile/" + comment.author.id) },
                                    style = MusicTheme.typography.trackTitleCompact)
                                UserIdentityDetails(comment.author.title, comment.author.ipRegion)
                                comment.replyTo?.takeUnless { it.userId in blocked }?.let { target ->
                                    val name = target.nickname.ifBlank { "用户" + target.userId }
                                    Text("回复 @$name", style = MusicTheme.typography.chipLabel, color = colors.primary)
                                }
                                SelectionContainer {
                                    Text(comment.content, Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                                        style = MusicTheme.typography.bodySecondary)
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(postTime(comment.createdAt), Modifier.weight(1f),
                                        style = COUITheme.textStyles.caption.copy(fontFeatureSettings = tabularFeatures),
                                        color = colors.labelSecondaryVariant)
                                    if (canComment && comment.author.id > 0 && comment.author.id != blockOwner?.id)
                                        MusicTextAction("更多", { menuComment = comment },
                                            Modifier.testTag("post_comment_more_${comment.id}"), enabled = !blockBusy)
                                    if (canComment) MusicTextAction("回复", {
                                        val author = comment.author
                                        replyTo = PostReplyTarget(comment.id, author.id, author.nickname.ifBlank { author.username })
                                    }, enabled = !state.busy)
                                    if (vm.canDelete(comment)) MusicTextAction("删除", { deletingComment = comment },
                                        Modifier.testTag("post_comment_delete_" + comment.id),
                                        enabled = !state.busy && !state.commentsLoading)
                                }
                            }
                        }
                    }
                    if (state.commentsLoading) item { LoadingTextList(2) }
                    state.commentsError?.let { error -> item {
                        SettingsHint(error, error = true)
                        MusicTextAction("重试", { vm.loadComments(state.commentRetryAfter) }, enabled = !state.busy)
                    } }
                    if (!state.commentsLoading && state.commentsError == null && visibleComments.isEmpty()) item {
                        SettingsHint(if (state.comments.isEmpty()) "还没有评论" else "当前评论已被屏蔽")
                    }
                    state.nextAfter?.takeIf { !state.commentsLoading && state.commentsError == null }?.let { cursor ->
                        item { MusicTextAction("加载更多评论", { vm.loadComments(cursor) }, enabled = !state.busy) }
                    }
                }
            }
            if (post != null) Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                blockError?.let { SettingsHint(it, error = true) }
                state.message?.let { SettingsHint(it) }
                if (canComment) {
                    replyTo?.let { target ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("回复 @" + target.nickname.ifBlank { "用户" + target.userId }, Modifier.weight(1f),
                                style = MusicTheme.typography.actionLink, color = colors.primary)
                            MusicTextAction("取消回复", { replyTo = null }, enabled = !state.busy)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextField(state = input, modifier = Modifier.weight(1f).testTag("post_reply"),
                            label = "写评论", readOnly = state.busy)
                        GlassActionButton("发送", { vm.sendComment(id, input.text.toString(), replyTo, commentOwner) },
                            Modifier.testTag("post_reply_send"), primary = true, fillWidth = false,
                            enabled = !state.busy && !state.commentsLoading &&
                                input.text.toString().postCharacterCount() in 1..POST_COMMENT_LIMIT)
                    }
                } else MusicTextAction("登录后评论", { openRoute("user/login") })
            }
        }
    }
    menuComment?.let { comment ->
        SettingsDialog(true, "评论操作", { menuComment = null }, renderInRootScaffold = overlaysInRoot) {
            MusicTextAction("拉黑该用户", { menuComment = null; blocking = comment })
            MusicTextAction("举报该评论", {
                clipboard.setText(AnnotatedString("举报帖子评论\n帖子 ID $id\n评论 ID ${comment.id}\n用户 ID ${comment.author.id}\n内容 ${comment.content}"))
                menuComment = null
                openRoute(io.github.currencortex.music.feature.settings.FEEDBACK_ROUTE)
            })
            SettingsHint("举报时将复制评论信息，请在「问题反馈」中选择「提交反馈」，粘贴并说明原因。")
        }
    }
    blocking?.let { comment ->
        SettingsDialog(true, "拉黑 ${comment.author.nickname.ifBlank { comment.author.username }}？",
            { if (!blockBusy) blocking = null },
            renderInRootScaffold = overlaysInRoot,
            summary = "拉黑后将隐藏该用户的帖子评论和回复。黑名单会同步到当前账号，对方不会收到通知。",
            positiveText = if (blockBusy) "处理中…" else "拉黑", positiveEnabled = !blockBusy,
            negativeText = "取消", negativeEnabled = !blockBusy,
            onPositive = {
                val owner = blockOwner
                if (owner != null) {
                    blockBusy = true
                    scope.launch {
                        val result = appResult { blocks.set(owner, CommentBlockedUser(comment.author.id,
                            comment.author.nickname.ifBlank { comment.author.username }, comment.author.avatar), true) }
                        blockBusy = false
                        if (result is AppResult.Success) { blocking = null; blockError = null }
                        else if (result is AppResult.Failure) blockError = result.message
                    }
                }
            }) {
            blockError?.let { SettingsHint(it, error = true) }
        }
    }
    if (deletingPost && post != null) ConfirmPostDeletion("删除帖子？", { deletingPost = false }, "post_confirm_delete",
        renderInRootScaffold = overlaysInRoot) {
        deletingPost = false
        vm.delete(post)
    }
    deletingComment?.let { comment ->
        ConfirmPostDeletion("删除评论？", { deletingComment = null }, "post_comment_confirm_delete",
            renderInRootScaffold = overlaysInRoot) {
            deletingComment = null
            if (replyTo?.id == comment.id) replyTo = null
            vm.delete(comment)
        }
    }
}
