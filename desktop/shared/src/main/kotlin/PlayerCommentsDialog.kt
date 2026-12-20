import io.github.currencortex.music.ui.component.nativeui.pointerGlow
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.theme.LocalContentColor
import io.github.suqi8.coui.kmp.theme.COUITheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.drop

import androidx.compose.foundation.text.input.TextFieldState
import kotlinx.coroutines.*
data class PlayerComments(val songId: Long? = null, val total: Long? = null, val hot: List<NeteaseComment> = emptyList(),
    val latest: List<NeteaseComment> = emptyList(), val more: Boolean = false, val nextOffset: Int = 0,
    val loading: Boolean = false, val error: String? = null, val enhanced: Boolean? = null,
    val sort: CommentSort = CommentSort.RECOMMENDED, val nextPage: Int = 1, val cursor: String? = null,
    val previewNotice: String? = null, val meUid: Long = 0, val replies: Map<String, CommentReplies> = emptyMap(),
    val busy: Set<String> = emptySet(), val actionError: String? = null, val retryMore: Boolean = false)
data class CommentReplies(val comments: List<NeteaseComment> = emptyList(), val total: Long = 0,
    val cursor: String? = null, val more: Boolean = false, val loading: Boolean = false, val error: String? = null,
    val nextPage: Int = 1)
data class PlayerCommentComposer(val input: TextFieldState = TextFieldState(), val replyTo: NeteaseComment? = null,
    val sending: Boolean = false, val error: String? = null, val message: String? = null) {
    val draft: String get() = input.text.toString()
}
@Composable internal fun PlayerCommentsDialog(state: PlayerComments, dismiss: () -> Unit, reload: () -> Unit, more: () -> Unit,
    composer: PlayerCommentComposer = PlayerCommentComposer(), edit: () -> Unit = {}, reply: (NeteaseComment?) -> Unit = {}, send: () -> Unit = {},
    sort: (CommentSort) -> Unit = {}, replies: (NeteaseComment, Boolean) -> Unit = { _, _ -> },
    like: (NeteaseComment) -> Unit = {}, delete: (NeteaseComment) -> Unit = {},
    title: String = "网易云评论", fallbackUser: String = "网易云用户", readOnly: Boolean = false, showRecommended: Boolean = true) {
    val colors = COUITheme.colorScheme
    val indication = LocalIndication.current
    val density = LocalDensity.current
    val maxHeight=680.dp
    var hotSelected by rememberSaveable(state.songId){mutableStateOf(true)}
    val showHot = state.enhanced == false && hotSelected && state.hot.isNotEmpty()
    var deleting by remember(state.songId) { mutableStateOf<NeteaseComment?>(null) }
    val hotScroll = rememberLazyListState()
    val latestScroll = rememberLazyListState()
    LaunchedEffect(state.songId, state.sort) { latestScroll.scrollToItem(0); hotScroll.scrollToItem(0) }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var focusReply by remember { mutableIntStateOf(0) }
    LaunchedEffect(focusReply) { if (focusReply > 0) { focus.requestFocus(); keyboard?.show() } }
    LaunchedEffect(composer.message) {
        if (composer.message != null) { focusManager.clearFocus(); keyboard?.hide(); hotSelected = false; latestScroll.scrollToItem(0) }
    }
    val onEdit by rememberUpdatedState(edit)
    LaunchedEffect(composer.input) {
        // Observe only for feedback; never round-trip IME text through the StateFlow.
        snapshotFlow { composer.input.text.toString() }.drop(1).collect { onEdit() }
    }
    val close = { focusManager.clearFocus(); keyboard?.hide(); dismiss() }
        CompositionLocalProvider(LocalContentColor provides colors.labelPrimary, LocalIndication provides indication) {
        Column(Modifier.fillMaxWidth().heightIn(max = maxHeight), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                state.total?.let { Text(" $it", Modifier.weight(1f), fontSize = 13.sp, color = colors.labelSecondaryVariant) }
                    ?: Spacer(Modifier.weight(1f))
                CommentAction(if (state.loading) "刷新中…" else "刷新", "refresh_comments", !state.loading && !composer.sending && state.busy.isEmpty(), reload)
            }
            if (state.enhanced != false) Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                CommentSort.entries.filter { (!readOnly && showRecommended) || it != CommentSort.RECOMMENDED }.forEach { choice ->
                    CommentTab(choice.label, state.sort == choice, "comments_${choice.value}") {
                        if (!composer.sending && state.busy.isEmpty()) sort(choice)
                    }
                }
            } else if (state.hot.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                CommentTab("热门", showHot, "comments_hot") { hotSelected = true }
                CommentTab("最新", !showHot, "comments_latest") { hotSelected = false }
            }
            val rows = if (showHot) state.hot else state.latest
            EdgeColumn(Modifier.fillMaxWidth().weight(1f).testTag("player_comments_list"),
                state = if (showHot) hotScroll else latestScroll, contentPadding = PaddingValues(bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)) {
                if (state.loading && rows.isEmpty()) items(3) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MusicPlaceholder(Modifier.size(36.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            MusicPlaceholder(Modifier.fillMaxWidth(.35f).height(12.dp))
                            MusicPlaceholder(Modifier.fillMaxWidth().height(40.dp))
                        }
                    }
                }
                items(rows, key = { it.id }) { comment ->
                    var expandedReplies by rememberSaveable(state.songId, state.sort, comment.id) { mutableStateOf(false) }
                    val actionsEnabled = !composer.sending && !state.loading && state.busy.isEmpty() && state.replies.values.none { it.loading }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        CommentContent(comment, enabled = !composer.sending, fallbackUser = fallbackUser,
                            enhanced = state.enhanced == true, busy = !actionsEnabled || comment.id in state.busy,
                            own = state.meUid != 0L && state.meUid == comment.userId,
                            like = { like(comment) }, delete = { deleting = comment }, showReply = !readOnly,
                            interactive = !readOnly) { reply(comment); focusReply++ }
                        if (state.enhanced == true && comment.replyCount > 0) {
                            CommentAction(if (expandedReplies) "收起回复" else "查看 ${comment.replyCount} 条回复", "replies_${comment.id}") {
                                expandedReplies = !expandedReplies
                                if (expandedReplies && state.replies[comment.id] == null) replies(comment, false)
                            }
                            if (expandedReplies) Column(Modifier.padding(start = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                val floor = state.replies[comment.id]
                                if (floor == null) CommentAction("加载回复", "load_replies_${comment.id}", !state.loading && state.busy.isEmpty()) { replies(comment, false) }
                                floor?.comments?.forEach { child -> key(child.id) {
                                    CommentContent(child, !composer.sending, enhanced = true, fallbackUser = fallbackUser,
                                        interactive = !readOnly,
                                        showReply = !readOnly,
                                        busy = !actionsEnabled || child.id in state.busy,
                                        own = state.meUid != 0L && state.meUid == child.userId,
                                        like = { like(child) }, delete = { deleting = child }) { reply(child); focusReply++ }
                                } }
                                if (floor?.loading == true) Text("正在加载回复…", fontSize = 12.sp)
                                floor?.error?.let { Text(it, fontSize = 12.sp)
                                    CommentAction("重试回复", "retry_replies_${comment.id}") { replies(comment, floor.comments.isNotEmpty()) }
                                }
                                if (floor?.more == true && !floor.loading && floor.error == null)
                                    CommentAction("更多回复", "more_replies_${comment.id}") { replies(comment, true) }
                            }
                        }
                    }
                }
                state.previewNotice?.let { notice -> item {
                    Text(notice, fontSize = 13.sp, color = colors.labelSecondaryVariant)
                } }
                if (!state.loading && state.error == null && rows.isEmpty() && state.previewNotice == null) item {
                    Column(Modifier.fillMaxWidth().padding(vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("还没有评论", fontSize = 17.sp, fontWeight = FontWeight.Medium)
                        if (!readOnly) Text("写下你的感受，成为第一位听友", fontSize = 13.sp, color = colors.labelSecondaryVariant)
                    }
                }
                state.error?.let { error -> item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(error, fontSize = 13.sp, color = colors.labelSecondaryVariant)
                        CommentAction("重试", "retry_comments", !state.loading, { if (state.retryMore) more() else reload() })
                    }
                } }
                if (!showHot && state.more && state.error == null) item {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        CommentAction(if (state.loading) "正在加载…" else "加载更多评论", "more_comments", !state.loading, more)
                    }
                }
                if (!showHot && rows.isNotEmpty() && !state.more && !state.loading && state.error == null && state.previewNotice == null) item {
                    Text("已显示全部评论", Modifier.fillMaxWidth().padding(vertical = 8.dp), fontSize = 12.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center, color = colors.labelSecondaryVariant)
                }
            }
            if (!readOnly) HorizontalDivider(color = colors.labelPrimary.copy(alpha = .08f))
            state.actionError?.let { Text(it, fontSize = 12.sp, modifier = Modifier.testTag("comment_action_error")) }
            if (!readOnly) composer.replyTo?.let { comment ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.labelPrimary.copy(alpha = .04f)).padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("回复 ${comment.user.nickname.ifBlank { fallbackUser }}", fontSize = 12.sp, color = colors.primary)
                        Text(comment.content, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.labelSecondaryVariant)
                    }
                    CommentAction("取消", "cancel_comment_reply", !composer.sending) { reply(null) }
                }
            }
            if (!readOnly) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
                TextField(state = composer.input, modifier = Modifier.fillMaxWidth().then(Modifier.weight(1f).focusRequester(focus).testTag("player_comment_draft")),
                    label = if (composer.replyTo == null) "写下你的评论" else "写下你的回复", useLabelAsPlaceholder = true,
                    insideMargin = DpSize(14.dp, 12.dp), cornerRadius = 16.dp, lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 3),
                    textStyle = COUITheme.textStyles.bodyXL.copy(fontSize = 15.sp), readOnly = composer.sending)
                GlassActionButton(if (composer.sending) "发送中…" else "发送", send, Modifier.testTag("player_comment_send"),
                    enabled = !composer.sending && !state.loading && state.busy.isEmpty() && composer.draft.isNotBlank() && composer.draft.length <= 1000, fillWidth = false)
            }
            val feedback = if (composer.draft.length > 1000) "评论最多 1000 字，请删减后发送" else composer.error ?: composer.message
            if (!readOnly && (feedback != null || composer.draft.isNotEmpty())) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Text(feedback ?: "", Modifier.weight(1f).testTag(if (composer.error != null || composer.draft.length > 1000) "player_comment_error" else "player_comment_result")
                    .semantics { liveRegion = LiveRegionMode.Polite }, fontSize = 12.sp, color = colors.labelSecondaryVariant)
                if (composer.draft.isNotEmpty()) Text("${composer.draft.length}/1000", Modifier.padding(start = 8.dp), fontSize = 11.sp,
                    color = if (composer.draft.length >= 1000) colors.primary else colors.labelSecondaryVariant)
            }
        }
        }

    deleting?.let { comment ->
        androidx.compose.material.AlertDialog(onDismissRequest={deleting=null},title={Text("确定删除这条评论？")},
            confirmButton={GlassActionButton("删除",{deleting=null;delete(comment)},fillWidth=false)},
            dismissButton={GlassActionButton("取消",{deleting=null},fillWidth=false)})
    }
}
@Composable private fun CommentTab(title: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    val colors = COUITheme.colorScheme
    Column(Modifier.clip(RoundedCornerShape(4.dp)).pointerGlow().clickable(onClick = onClick).semantics { this.selected = selected; role = Role.Tab }
        .testTag(tag).padding(horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, Modifier.padding(top = 4.dp, bottom = 10.dp), fontSize = 15.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) colors.labelPrimary else colors.labelSecondaryVariant)
        Box(Modifier.width(18.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(if (selected) colors.primary else androidx.compose.ui.graphics.Color.Transparent))
    }
}

@Composable private fun CommentAction(title: String, tag: String, enabled: Boolean = true, onClick: () -> Unit) {
    Text(title, Modifier.clip(RoundedCornerShape(10.dp)).pointerGlow(enabled).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .testTag(tag).padding(horizontal = 10.dp, vertical = 12.dp), fontSize = 13.sp,
        color = COUITheme.colorScheme.primary.copy(alpha = if (enabled) 1f else .45f))
}

@Composable private fun CommentContent(comment: NeteaseComment, enabled: Boolean, enhanced: Boolean = false,
    interactive: Boolean = true,
    busy: Boolean = false, own: Boolean = false, fallbackUser: String = "网易云用户",
    like: () -> Unit = {}, delete: () -> Unit = {}, showReply: Boolean = true, reply: () -> Unit) {
    val colors = COUITheme.colorScheme
    var expanded by rememberSaveable(comment.id) { mutableStateOf(false) }
    var overflow by remember(comment.content) { mutableStateOf(false) }
    val time = remember(comment.time) {
        if (comment.time > 0) SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(comment.time)) else ""
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        DeckArtwork(comment.user.avatarUrl,Modifier.size(34.dp).clip(RoundedCornerShape(17.dp)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(comment.user.nickname.ifBlank { fallbackUser }, Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    color = colors.labelSecondaryVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (enhanced && interactive) CommentAction("${if (comment.likedByMe) "已赞" else "赞"} ${comment.likedCount}",
                    "like_comment_${comment.id}", !busy, like)
                else if (comment.likedCount > 0) Text("${comment.likedCount} 赞", Modifier.padding(start = 8.dp), fontSize = 11.sp, color = colors.labelSecondaryVariant)
            }
            SelectionContainer {
                Text(comment.content, fontSize = 15.sp, lineHeight = 23.sp, maxLines = if (expanded) Int.MAX_VALUE else 6,
                    overflow = TextOverflow.Ellipsis, onTextLayout = { if (!expanded) overflow = it.hasVisualOverflow })
            }
            if (overflow || expanded) CommentAction(if (expanded) "收起" else "展开全文", "expand_comment_${comment.id}") { expanded = !expanded }
            comment.beReplied.firstOrNull()?.let { quote ->
                Text("${quote.user?.nickname?.ifBlank { fallbackUser } ?: fallbackUser}：${quote.content ?: "原评论已删除"}",
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(colors.labelPrimary.copy(alpha = .04f)).padding(10.dp),
                    fontSize = 12.sp, lineHeight = 18.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, color = colors.labelSecondaryVariant)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(time, Modifier.weight(1f), fontSize = 11.sp, color = colors.labelSecondaryVariant)
                if (enhanced && own && interactive) CommentAction("删除", "delete_comment_${comment.id}", !busy, delete)
                if (showReply) CommentAction("回复", "reply_comment_${comment.id}", enabled, reply)
            }
        }
    }
}

@Composable fun DesktopComments(s:Library,id:Long,song:CloudSong?=null){
 val api=s.desk.api
 val repo=remember(api){SongCommentsRepository(api)}
 val scope=rememberCoroutineScope()
 var state by remember{mutableStateOf(PlayerComments(songId=id,enhanced=true,sort=CommentSort.HOT))}
 var composer by remember{mutableStateOf(PlayerCommentComposer())}
 var generation by remember{mutableIntStateOf(0)}
 fun load(more:Boolean=false,sort:CommentSort=state.sort){
  val epoch=++generation
  val old=if(more)state else PlayerComments(songId=id,sort=sort,enhanced=true)
  state=old.copy(loading=true,error=null)
  scope.launch{
   try{
    val result=if(song!=null)s.desk.platforms.commentPage(song,sort,old.nextPage,old.cursor) else repo.comments(id,sort,old.nextPage,old.cursor)
    if(epoch!=generation)return@launch
    val rows=(old.latest+result.comments).distinctBy{it.id}
    state=old.copy(latest=rows,total=result.total,more=result.more&&rows.size>old.latest.size,meUid=result.meUid,
      loading=false,nextPage=old.nextPage+1,cursor=result.nextCursor,error=null)
   }catch(e:CancellationException){throw e}catch(e:Exception){if(epoch==generation)state=old.copy(loading=false,error=(e as? io.github.currencortex.music.core.network.ApiException)?.userMessage?:"评论加载失败",retryMore=more)}
  }
 }
 fun replies(c:NeteaseComment,more:Boolean){
  val epoch=generation
  val old=if(more)state.replies[c.id]?:CommentReplies() else CommentReplies()
  fun update(v:CommentReplies){if(epoch==generation)state=state.copy(replies=state.replies+(c.id to v))}
  update(old.copy(loading=true,error=null))
  scope.launch{
   try{
    val r=if(song!=null)s.desk.platforms.commentPage(song,state.sort,old.nextPage,old.cursor,c.id) else repo.replies(id,c.id,old.cursor)
    val rows=(old.comments+r.comments).distinctBy{it.id}
    update(CommentReplies(rows,r.total,r.nextCursor,r.more&&rows.size>old.comments.size,nextPage=old.nextPage+1))
   }catch(e:CancellationException){throw e}catch(_:Exception){update(old.copy(error="回复加载失败"))}
  }
 }
 fun act(c:NeteaseComment,delete:Boolean){
  if(state.busy.isNotEmpty()||!api.hasLogin())return
  if(delete&&(state.meUid<=0||c.userId!=state.meUid))return
  state=state.copy(busy=setOf(c.id),actionError=null)
  scope.launch{
   try{
    if(delete)repo.delete(id,c.id) else repo.like(id,c.id,!c.likedByMe)
    load()
   }catch(e:CancellationException){throw e}catch(_:Exception){state=state.copy(busy=emptySet(),actionError="操作未确认，请刷新后查看")}
  }
 }
 fun send(){
  if(composer.sending||!api.hasLogin()||composer.draft.isBlank())return
  composer=composer.copy(sending=true,error=null)
  scope.launch{
   try{
    repo.send(id,composer.draft,composer.replyTo?.id)
    composer=PlayerCommentComposer(message="已发送")
    load(sort=CommentSort.LATEST)
   }catch(e:CancellationException){throw e}catch(_:Exception){composer=composer.copy(sending=false,error="未确认发送结果，请刷新后查看")}
  }
 }
 LaunchedEffect(id){load()}
 COUITheme(colors=desktopColors()){
  PlayerCommentsDialog(state,{s.panel=""},{load()},{load(true)},composer,
   {composer=composer.copy(message=null,error=null)},{composer=composer.copy(replyTo=it)},::send,
   {load(sort=it)},::replies,{act(it,false)},{act(it,true)},title=(song?.platform()?.label?:"网易云")+"评论",fallbackUser="听友",readOnly=song!=null||s.desk.profile==null)
 }
}
