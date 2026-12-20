import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.runtime.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.text.input.*
import io.github.currencortex.music.data.profile.*
import io.github.currencortex.music.data.auth.RegistrationInput
import io.github.currencortex.music.ui.component.nativeui.SettingsSegmentedControl
import java.text.SimpleDateFormat
import java.util.*
import kotlinx.coroutines.*
private val markdownLinks = Regex("""!?\[([^\]\n]*)\]\([^\n)]*\)""")
private val markdownPrefix = Regex("""(?m)^[ \t]*(?:#{1,6}|>|[-+*]|\d+\.)[ \t]+""")
private val markdownCode = Regex("""(?m)^[ \t]*\x60{3}[^ \n]*[ \t]*$""")
private val markdownInline = Regex(
    """(?<!\\)(?:\x60([^\x60\n]+)\x60|(?<![\p{L}\p{N}_*])(\*{1,3}|_{1,3})(?![\s*_])(.+?)(?<![\s\\])\2(?![\p{L}\p{N}_*]))""",
)
private val postWhitespace = Regex("""\s+""")

internal fun postExcerpt(content: String): String {
    val text = content.replace(markdownLinks, "$1").replace(markdownPrefix, "")
        .replace(markdownCode, "")
        .replace(markdownInline) { it.groups[1]?.value ?: it.groupValues[3] }
        .replace(postWhitespace, " ").trim()
    val length = text.codePointCount(0, text.length)
    return if (length > 180) text.substring(0, text.offsetByCodePoints(0, 180)) + "…" else text
}

internal fun postTime(seconds: Long, now: Long = System.currentTimeMillis() / 1000): String {
    if (seconds <= 0) return ""
    val age = (now - seconds).coerceAtLeast(0)
    return when {
        age < 60 -> "刚刚"
        age < 3600 -> "${age / 60} 分钟前"
        age < 86400 -> "${age / 3600} 小时前"
        age < 86400 * 30 -> "${age / 86400} 天前"
        else -> SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(seconds * 1000))
    }
}

@Composable fun CommunityTabs(d:TabletModel,index:Int){
 val options=listOf("音乐","用户帖子","Chat","用户广场")
 SettingsSegmentedControl(options,index,{if(it!=index){
  if(index!=0)d.back()
  if(it==0)d.go("发现") else d.go(options[it])
 }},Modifier.widthIn(max=480.dp))
}
@Composable internal fun Field(label:String,v:String,secret:Boolean=false,lines:Int=1,edit:(String)->Unit){
 OutlinedTextField(v,edit,Modifier.fillMaxWidth(),label={Text(label)},singleLine=lines==1,minLines=lines,maxLines=lines+2,
 visualTransformation=if(secret)PasswordVisualTransformation() else VisualTransformation.None,shape=RoundedCornerShape(15.dp),
 colors=TextFieldDefaults.outlinedTextFieldColors(textColor=white,unfocusedLabelColor=secondary,unfocusedBorderColor=white.copy(.25f)))
}
@Composable private fun Actions(content:@Composable RowScope.()->Unit){
 Row(Modifier.fillMaxWidth().edgeScroll(rememberScrollState(),horizontal=true),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically,content=content)
}
@Composable private fun SurfaceRow(content:@Composable ColumnScope.()->Unit){
 Column(Modifier.fillMaxWidth().background(white.copy(.065f),RoundedCornerShape(18.dp)).padding(16.dp),verticalArrangement=Arrangement.spacedBy(9.dp),content=content)
}
@Composable fun CommunityPage(d:TabletModel,kind:String){
 val c=d.community
 val state by c.accounts.state.collectAsState()
 val me=state.account
 val scope=rememberCoroutineScope()
 val isAccount=kind=="流声账号"||kind=="用户主页"
 Column(Modifier.fillMaxSize().padding(horizontal=if(isAccount)0.dp else 18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
  if(!isAccount)Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)){
   TabletButton("返回"){d.back()}
   if(kind in listOf("Chat","用户帖子","用户广场"))CommunityTabs(d,when(kind){"Chat"->2;"用户广场"->3;else->1})
   Spacer(Modifier.weight(1f))
   TabletButton(me?.nickname?:"登录流声"){d.go("流声账号")}
  }
  when(kind){
   "流声账号"->{
    val vm=remember{AuthViewModel(c,scope)}
    DisposableEffect(vm){onDispose{vm.onCleared()}}
    val st by vm.state.collectAsState()
    val proof by vm.loginChallenge.collectAsState()
    Column(Modifier.fillMaxSize().edgeScroll(rememberScrollState()).padding(bottom=20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
     val user=me?.let{c.identity()}
     AccountBanner(d,user,true)
     if(c.logins.error)Label("本机登录数据不可用，请检查文件权限")
     if(c.restoring){Label("正在恢复登录…")}else if(user!=null){
      AccountDetails(d,user){vm.logout()}
     }else Column(Modifier.align(Alignment.CenterHorizontally).widthIn(max=480.dp).fillMaxWidth().padding(top=8.dp),verticalArrangement=Arrangement.spacedBy(13.dp)){
      if(state.offline){
       Label("流声登录暂时无法验证")
       TabletButton("重试恢复登录"){vm.retry()}
      }
      var mode by remember{mutableIntStateOf(0)}
      val modes=listOf("密码登录","邮箱登录","注册","找回密码")
      if(proof==null)SettingsSegmentedControl(modes,mode,{mode=it;vm.begin()})
      key(mode,proof){
       var name by remember{mutableStateOf("")}
       var mail by remember{mutableStateOf("")}
       var nick by remember{mutableStateOf("")}
       var pwd by remember{mutableStateOf("")}
       var code by remember{mutableStateOf("")}
       if(proof!=null){
        Field(proof?.securityQuestion?:"二次验证码",code){code=it}
        Actions{TabletButton("验证",true){vm.verifyLogin(code)};TabletButton("取消"){vm.begin()}}
       }else{
        if(mode==0||mode==2)Field("用户名",name){name=it}
        if(mode==2)Field("昵称",nick){nick=it}
        if(mode!=0)Field("邮箱",mail){mail=it}
        if(mode!=1)Field(if(mode==3)"新密码" else "密码",pwd,true){pwd=it}
        if(mode!=0){
         Field("邮箱验证码",code){code=it}
         TabletButton("发送验证码"){when(mode){1->vm.loginEmailCode(mail.trim());2->vm.code(mail,false);else->vm.passwordCode(mail)}}
        }
        GlassActionButton(if(st.loading)"处理中…" else modes[mode],onClick={if(!st.loading)when(mode){
         0->vm.login(name,pwd)
         1->vm.loginWithEmail(mail.trim(),code.trim())
         2->vm.register(RegistrationInput(name.trim(),pwd,nick.trim(),mail.trim(),code.trim(),false))
         else->vm.resetPassword(mail.trim(),code.trim(),pwd)
        }},modifier=Modifier.fillMaxWidth(),primary=true,enabled=!st.loading)
       }
      }

     }
     st.message?.let{Text(it,Modifier.align(Alignment.CenterHorizontally),color=white)}
    }
   }
   "评论黑名单"->{
    val blocks=c.commentBlocks
    val owner=blocks.owner()
    val rev by blocks.revision.collectAsState()
    if(owner==null)Label("登录流声账号后可管理黑名单") else {
     LaunchedEffect(owner){runCatching{blocks.refresh(owner)}.onFailure{d.s.info("黑名单刷新失败")}}
     val users=remember(owner,rev){blocks.cached(owner)}
     if(users.isEmpty())Label("暂无屏蔽用户")
     LazyColumn{items(users){u->Entry(u.nickname,"解除屏蔽"){scope.launch{runCatching{blocks.set(owner,u,false)}.onFailure{d.s.info("解除失败")}}}}}
    }
   }
   "Chat"->ChatPage(d)
   "作者帖子"->PostsPageView(d,d.page.id)
   "用户广场","更换头像","更换横幅","头像挂件","编辑资料","用户主页"->ProfileTools(d,kind)
   else->PostsPageView(d,if(kind=="我的帖子")me?.id else null)
  }
 }
}
@Composable private fun MusicCards(d:TabletModel,cards:List<PostAttachment>){
 cards.forEach{a->PostAttachmentTile(a,onClick={
  when(a.type){
   "song"->d.s.scope.launch{try{val songs=withContext(Dispatchers.IO){d.api.details(listOf(a.id))};if(songs.isNotEmpty())d.play(songs,0) else d.s.info("未找到歌曲")}catch(_:Exception){d.s.info("歌曲加载失败")}}
   "album"->d.route(Page(a.name,"专辑",a.id))
   "artist"->d.route(Page(a.name,"歌手",a.id))
   "playlist"->d.route(Page(a.name,"歌单详情",a.id))
   else->d.route(Page(a.name,"搜索"))
  }
 })}
}
@Composable private fun PostsPageView(d:TabletModel,author:Long?){
 val scope=rememberCoroutineScope()
 val c=d.community
 val vm=remember(author){PostsViewModel(c,author,linkedPostId=d.page.id.takeIf{it>0&&author==null},viewModelScope=scope)}
 val st by vm.state.collectAsState()
 val me by c.accounts.state.collectAsState()
 LaunchedEffect(vm){vm.ensureLoaded()}
 val post=st.detail
 val blocks=c.commentBlocks
 fun signed(action:()->Unit){if(me.account==null)d.go("流声账号") else action()}
 Actions{
  when{
   st.editor->{
    TabletButton("保存草稿并返回"){vm.editor(false)}
    TabletButton("发布",true){if(st.draft.canPublish)vm.publish() else d.s.info("请填写正文，标题限 80 字，正文限 5000 字")}
   }
   st.detailId!=null->{
    TabletButton("返回列表"){vm.detail(null)}
    if(post?.canDelete==true)ConfirmRemove("删除帖子"){vm.delete(post)}
    if(post!=null)TabletButton("复制链接"){copyText(vm.postLink(post.id));d.s.info("链接已复制")}
   }
   else->{TabletButton("刷新"){vm.reload()};TabletButton("发帖",true){signed{vm.editor(true)}}}
  }
  if(st.loading||st.detailLoading||st.busy)Label("加载中…")
 }
 (st.detailError?:st.commentsError?:st.error?:st.message)?.let{Text(it,color=secondary)}
 if(st.editor){
  Column(Modifier.edgeScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
   Field("标题（可选）",st.draft.title,edit=vm::draftTitle)
   Field("分享你的想法",st.draft.content,lines=6,edit=vm::draft)
   st.draft.attachments.forEach{a->Entry(a.name,"移除"){vm.removeAttachment(a)}}
   TabletButton("添加音乐"){vm.picker(!st.picker)}
   if(st.picker){
    MusicTypes(st.attachmentType,vm::attachmentType)
    Field("搜索音乐",st.attachmentQuery,edit=vm::attachmentQuery)
    TabletButton("搜索"){vm.searchAttachments()}
    st.attachmentResults.forEach{a->PostAttachmentTile(a,onClick={vm.attach(a)})}
    if(st.attachmentMore)TabletButton("更多"){vm.searchAttachments(true)}
    st.attachmentError?.let{Label(it)}
   }
  }
 }else if(st.detailId!=null){
  if(post==null)return
  var draft by remember(post.id,st.commentOwner,st.postedCommentId){mutableStateOf("")}
  var reply by remember(post.id,st.postedCommentId){mutableStateOf<PostReplyTarget?>(null)}
  EdgeColumn(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(9.dp)){
   item{SurfaceRow{
    CommunityAuthor(d,post.author,postTime(post.createdAt))
    if(post.title.isNotBlank())Text(post.title,color=white,fontWeight=bold,fontSize=21.sp)
    androidx.compose.foundation.text.selection.SelectionContainer{io.github.currencortex.music.feature.update.MarkdownText(post.content,allowImages=false)}
    MusicCards(d,post.attachments)
    Actions{TabletButton("喜欢 "+post.likeCount,post.likedByMe){signed{vm.like(post)}};Label("评论 "+post.commentCount)}
   }}
   item{
    Field(reply?.let{"回复 "+it.nickname}?:"写评论",draft){draft=it}
    Actions{TabletButton("发表评论"){signed{if(draft.postCharacterCount() in 1..POST_COMMENT_LIMIT)vm.sendComment(post.id,draft,reply,st.commentOwner) else d.s.info("评论限 1 至 500 字")}}
     if(reply!=null)TabletButton("取消回复"){reply=null}}
   }
   items(st.comments,key={it.id}){msg->SurfaceRow{
    CommunityAuthor(d,msg.author,(msg.replyTo?.let{"回复 "+it.nickname+" · "}?:"")+postTime(msg.createdAt))
    Text(msg.content,color=white)
    Actions{
     TabletButton("回复"){signed{reply=PostReplyTarget(msg.id,msg.author.id,msg.author.nickname)}}
     if(vm.canDelete(msg))ConfirmRemove("删除评论"){vm.delete(msg)}
     val owner=blocks.owner()
     if(owner!=null&&owner.id!=msg.author.id)TabletButton("屏蔽评论"){scope.launch{
      try{blocks.set(owner,CommentBlockedUser(msg.author.id,msg.author.nickname,msg.author.avatar),true);vm.refreshCommentVisibility(post.id)}
      catch(_:Exception){d.s.info("屏蔽失败")}
     }}
    }
   }}
   st.nextAfter?.let{next->item{TabletButton("更多评论"){vm.loadComments(next)}}}
  }
 }else{
  EdgeColumn(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(10.dp)){
   items(st.posts,key={it.id}){p->Box(Modifier.clip(RoundedCornerShape(18.dp)).clickable{vm.detail(p.id)}){
    SurfaceRow{
     CommunityAuthor(d,p.author,postTime(p.createdAt))
     if(p.title.isNotBlank())Label(p.title,18,white,bold)
     if(p.content.isNotBlank())Text(postExcerpt(p.content),color=white,maxLines=3)
     MusicCards(d,p.attachments)
     Label((if(p.likedByMe)"已喜欢 " else "喜欢 ")+p.likeCount+"      评论 "+p.commentCount,13,secondary)
    }
   }}
   if(st.loaded&&st.posts.isEmpty())item{Label("暂无帖子")}
   if(!st.done&&st.loaded)item{TabletButton("加载更多"){vm.reload(true)}}
  }
 }
}
@Composable private fun ChatPage(d:TabletModel){
 val scope=rememberCoroutineScope()
 val c=d.community
 val vm=remember{ChatViewModel(c,scope)}
 val st by vm.state.collectAsState()
 val me by c.accounts.state.collectAsState()
 var pick by remember(me.account?.id){mutableStateOf(false)}
 var query by remember(me.account?.id){mutableStateOf("")}
 var type by remember{mutableStateOf("song")}
 LaunchedEffect(pick,query,type){vm.searchReferences(if(pick)query else "",type)}
 LaunchedEffect(vm){vm.observe()}
 val scroll=rememberLazyListState()
 LaunchedEffect(st.scrollRequest,st.loaded){if(st.loaded)scroll.scrollToItem(0)}
 Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(8.dp)){
  Actions{
   Label(when{st.connected->"实时在线";st.loading->"正在载入…";else->"正在连接…"},13,secondary)
   TabletButton("重新连接"){vm.retry()}
   (st.actionError?:st.error)?.let{Label(it)}
  }
  EdgeColumn(Modifier.weight(1f).fillMaxWidth(),state=scroll,reverseLayout=true,verticalArrangement=Arrangement.spacedBy(10.dp)){
   items(st.messages.asReversed(),key={it.id}){msg->
    SurfaceRow{
     Row(verticalAlignment=Alignment.CenterVertically){
      CommunityAuthor(d,msg.user?:st.members.firstOrNull{it.id==msg.userId}?:ProfileUser(id=msg.userId),postTime(msg.createdAt),Modifier.weight(1f))
      if(me.account!=null){
       msg.user?.let{u->Pill("@"){vm.mention(u)}}
       Pill("引用"){vm.quote(msg)}
       if(msg.userId==me.account?.id)ConfirmRemove("撤回"){vm.delete(msg)}
      }
     }
     msg.quote?.let{Label(it.nickname+"  "+it.excerpt,13,secondary)}
     if(msg.content.isNotBlank())androidx.compose.foundation.text.selection.SelectionContainer{Text(msg.content,color=white)}
     vm.repository.imageUrl(c.accounts.server,msg.image)?.let{src->ChatImageView(c,src)}
     MusicCards(d,msg.atts)
    }
   }
   if(st.hasOlder)item{TabletButton("更早的消息"){vm.loadOlder()}}
  }
  if(me.account!=null){
   if(pick){
    MusicTypes(type){type=it}
    Field("搜索音乐",query){query=it}
    EdgeColumn(Modifier.heightIn(max=142.dp)){
     items(st.references){a->PostAttachmentTile(a,onClick={vm.attach(a);pick=false;query=""})}
    }
   }
   vm.repository.imageUrl(c.accounts.server,st.image)?.let{CommunityArt(it,"待发送图片",Modifier.size(56.dp))}
   st.quoting?.let{q->Entry(quotePreview(q.content,q.image),"取消引用"){vm.cancelQuote()}}
   st.attachments.forEach{a->Entry(a.name,"移除"){vm.removeAttachment(a)}}
   Field("发送消息",st.draft){vm.draft(it.take(500))}
   Actions{
    TabletButton(if(st.sending)"发送中…" else "发送",true){vm.send()}
    TabletButton(if(pick)"关闭搜索" else "添加音乐"){pick=!pick}
    if(st.image.isNotEmpty())TabletButton("移除图片"){vm.removeImage()} else TabletButton(if(st.uploading)"上传中…" else "上传图片"){if(!st.uploading&&!st.sending)chooseChatImage(vm,scope,d)}
    d.s.current?.takeIf{it.online&&!it.song.alternate}?.song?.let{song->TabletButton("附加当前歌曲"){vm.attach(PostAttachment("song",kotlin.math.abs(song.id),song.name,song.artists,song.cover))}}
    st.suggestions.take(4).forEach{u->TabletButton("@"+u.nickname){vm.mention(u)}}
   }
  }
 }
}
@Composable private fun ChatImageView(c:Community,src:String){
 if(src.startsWith(c.accounts.server))CommunityArt(src,"聊天图片",Modifier.sizeIn(maxWidth=360.dp,maxHeight=240.dp),androidx.compose.ui.layout.ContentScale.Fit)
}
// Encode only the pixels explicitly selected in the Mac file picker, excluding metadata.
private fun chooseChatImage(vm:ChatViewModel,scope:CoroutineScope,d:TabletModel){
 val owner=d.community.session()
 val picker=java.awt.FileDialog(null as java.awt.Frame?,"选择要上传的图片",java.awt.FileDialog.LOAD)
 val file=try{picker.isVisible=true;picker.files.firstOrNull()}finally{picker.dispose()}?:return
 scope.launch{
  try{
   val bytes=withContext(Dispatchers.IO){
    require(file.length() in 1..10485760)
    val source=javax.imageio.ImageIO.createImageInputStream(file).use{input->
     val reader=javax.imageio.ImageIO.getImageReaders(input).next()
     try{reader.input=input;require(reader.getWidth(0).toLong()*reader.getHeight(0)<=24000000);reader.read(0)}finally{reader.dispose()}
    }
    val scale=minOf(1.0,1600.0/maxOf(source.width,source.height))
    val output=java.awt.image.BufferedImage(maxOf(1,(source.width*scale).toInt()),maxOf(1,(source.height*scale).toInt()),java.awt.image.BufferedImage.TYPE_INT_RGB)
    val g=output.createGraphics()
    try{g.drawImage(source,0,0,output.width,output.height,java.awt.Color.WHITE,null)}finally{g.dispose()}
    java.io.ByteArrayOutputStream().use{out->check(javax.imageio.ImageIO.write(output,"jpeg",out));out.toByteArray()}
   }
   if(owner==d.community.session())vm.upload(bytes)
  }catch(e:CancellationException){throw e}catch(_:Exception){d.s.info("图片读取失败，请选择 10 MB、2400 万像素以内的 JPG 或 PNG")}
 }
}
@Composable private fun MusicTypes(current:String,choose:(String)->Unit){
 val types=listOf("song","album","artist","playlist")
 SettingsSegmentedControl(types.map(::postAttachmentLabel),types.indexOf(current).coerceAtLeast(0),{choose(types[it])})
}
@Composable private fun ConfirmRemove(title:String,action:()->Unit){
 var confirm by remember{mutableStateOf(false)}
 if(!confirm)Pill(title){confirm=true} else{
  Pill("确认"+title){confirm=false;action()}
  Pill("取消"){confirm=false}
 }
}
