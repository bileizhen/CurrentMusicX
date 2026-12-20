import io.github.currencortex.music.ui.component.nativeui.pointerGlow
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.foundation.lazy.grid.*
import io.github.suqi8.coui.kmp.preference.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import io.github.currencortex.music.data.profile.*
import io.github.currencortex.music.feature.profile.*
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.*
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image as SkImage

internal object ProfileArt {
 private val client=io.github.currencortex.music.core.network.ApiClient.defaultHttpClient()
 private val cache=object:LinkedHashMap<String,ByteArray>(32,.75f,true){}
 private var weight=0
 fun clear()=synchronized(cache){cache.clear();weight=0}
 fun bytes()=synchronized(cache){weight.toLong()}
 suspend fun load(src:String):ByteArray=withContext(Dispatchers.IO){
  val url=src.toHttpUrlOrNull()?:error("url")
  require(url.isHttps&&url.port==443&&url.username.isEmpty()&&url.password.isEmpty()&&(
   url.host in setOf("music.20110208.xyz","cm.bileizhen.top","currentmusic.geekertao.com","music.ctcehs.com")||
   url.host.endsWith(".music.126.net")||url.host.endsWith(".qlogo.cn")||url.host=="q1.qlogo.cn"||url.host=="thirdqq.qlogo.cn"))
  synchronized(cache){cache[src]}?.let{return@withContext it}
  val bytes=client.newCall(okhttp3.Request.Builder().url(url).build()).execute().use{
   require(it.isSuccessful)
   it.body!!.byteStream().readNBytes(10485761).also{b->require(b.size in 1..10485760)}
  }
  synchronized(cache){
   weight+=bytes.size-(cache.put(src,bytes)?.size?:0)
   while(weight>24*1024*1024||cache.size>150)weight-=cache.remove(cache.keys.first())!!.size
  }
  bytes
 }
}
@Composable internal fun CommunityArt(src:String?,label:String,modifier:Modifier,scale:ContentScale=ContentScale.Crop){
 if(src.isNullOrBlank())return
 val pic by produceState<ImageBitmap?>(null,src){
  value=null
  try{
   val bytes=ProfileArt.load(src)
   withContext(Dispatchers.Default){
    Data.makeFromBytes(bytes).use{data->Codec.makeFromData(data).use{codec->
     require(codec.width.toLong()*codec.height in 1..20000000)
     if(codec.frameCount<=1||codec.width.toLong()*codec.height>1500000){
      value=SkImage.makeFromEncoded(bytes).use{it.toComposeImageBitmap()}
     }else{
      var index=0
      while(isActive){
       Bitmap().use{bm->
        check(bm.allocPixels(codec.imageInfo))
        codec.readPixels(bm,index)
        value=SkImage.makeFromBitmap(bm).use{it.toComposeImageBitmap()}
       }
       delay(codec.getFrameInfo(index).duration.toLong().coerceIn(40,10000))
       index=(index+1)%codec.frameCount
      }
     }
    }}
   }
  }catch(e:CancellationException){throw e}catch(_:Exception){}
 }
 pic?.let{Image(it,label,modifier,contentScale=scale)}
}
@Composable fun DecoratedAvatar(avatarUrl: String?, decorationUrl: String?, modifier: Modifier = Modifier,
    scale: Double = 1.0, size: Dp = 64.dp, onImageError: (Throwable) -> Unit = {},
    reserveOverlay: Boolean = true) {
    val bounded = scale.takeIf { it.isFinite() }?.coerceIn(1.0, 2.5)?.toFloat() ?: 1f
    val overlaySize = size * bounded
    // Row layouts need a constant footprint; the ring then overflows unclipped via requiredSize.
    Box(modifier.size(if (reserveOverlay && decorationUrl != null) overlaySize else size), contentAlignment = Alignment.Center) {
        // Accounts without an avatar get a person glyph on a tinted disc, never a bare music note.
        Box(Modifier.size(size).clip(CircleShape).background(COUITheme.colorScheme.secondary), contentAlignment = Alignment.Center) {
            io.github.suqi8.coui.kmp.basic.Icon(COUIIcons.Contacts,null,Modifier.fillMaxSize(.6f),tint=COUITheme.colorScheme.labelSecondaryVariant)
            CommunityArt(avatarUrl,"用户头像",Modifier.fillMaxSize())
        }
        CommunityArt(decorationUrl,"头像挂件",Modifier.requiredSize(overlaySize),ContentScale.Fit)
    }
}
@Composable fun UserAvatar(user:ProfileUser,container:Community,size:Dp=42.dp,decoration:String=user.decoration,reserveOverlay:Boolean=false){
 val server=container.accounts.server
 val repository=container.profiles
 val scales by repository.scales.collectAsState()
 val versions by repository.avatarVersions.collectAsState()
 val avatarUrl=repository.avatarUrl(server,user.avatar,versions)?.replaceFirst("http://","https://")
 val decorationUrl=repository.decorationUrl(server,decoration)
 DecoratedAvatar(avatarUrl,decorationUrl,size=size,scale=scales[decoration]?:1.0,reserveOverlay=reserveOverlay)
}
@Composable fun CommunityAuthor(d:TabletModel,u:ProfileUser,sub:String,m:Modifier=Modifier){
 Row(m.clip(RoundedCornerShape(12.dp)).pointerGlow(u.id>0).clickable(enabled=u.id>0){d.route(Page(u.nickname.ifBlank{"用户主页"},"用户主页",u.id))}.padding(8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(13.dp)){
  UserAvatar(u,d.community)
  Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
   Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
    Label(u.nickname.ifBlank{u.username.ifBlank{"#"+u.id}},15,white,bold,Modifier.widthIn(max=180.dp))
    UserRoleBadge(u.role);UserLevelBadge(u.level);UserTitleBadge(u.title)
   }
   Label(sub,12,secondary)
  }
 }
}
@Composable
internal fun DefaultProfileBannerBackdrop(modifier: Modifier = Modifier) {
    val colors = COUITheme.colorScheme
    val dark = colors.isDark
    val base = if (dark) colors.surface else colors.cardBackground
    val start = lerp(base, colors.primary, if (dark) 0.42f else 0.24f)
    val mid = lerp(base, colors.assist, if (dark) 0.28f else 0.17f)
    val end = lerp(base, colors.blue, if (dark) 0.18f else 0.10f)
    val primaryGlow = colors.primary.copy(alpha = if (dark) 0.30f else 0.22f)
    val secondaryGlow = colors.assist.copy(alpha = if (dark) 0.22f else 0.16f)
    val ringTint = if (dark) Color.White else colors.primary

    Box(modifier.background(Brush.linearGradient(listOf(start, mid, end)))) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(primaryGlow, Color.Transparent),
                    center = Offset(w * 0.84f, h * 0.22f),
                    radius = w * 0.48f,
                ),
                radius = w * 0.48f,
                center = Offset(w * 0.84f, h * 0.22f),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(secondaryGlow, Color.Transparent),
                    center = Offset(w * 0.16f, h * 0.86f),
                    radius = w * 0.42f,
                ),
                radius = w * 0.42f,
                center = Offset(w * 0.16f, h * 0.86f),
            )
            // Subtle concentric acoustic rings on the trailing side give the default header depth without clutter.
            val ringCenter = Offset(w * 0.88f, h * 0.56f)
            val stroke = 1.dp.toPx()
            listOf(0.22f to 0.09f, 0.36f to 0.065f, 0.50f to 0.04f).forEach { (radiusFactor, alpha) ->
                drawCircle(
                    color = ringTint.copy(alpha = if (dark) alpha * 1.15f else alpha),
                    radius = w * radiusFactor,
                    center = ringCenter,
                    style = Stroke(width = stroke),
                )
            }
        }
    }
}
@Composable internal fun ProfileStatsBlock(stats: ProfileStats, likesLabel: String = "点赞",
    likesValue: String = "${stats.likes}", onLikes: (() -> Unit)? = null, onListening: (() -> Unit)? = null) {
    val colors = COUITheme.colorScheme
    val muted = colors.labelSecondaryVariant
    Column(Modifier.fillMaxWidth().padding(start = 18.dp, top = 14.dp, end = 18.dp, bottom = 18.dp).testTag("profile_stats"),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val entries = listOf(Triple(likesLabel, likesValue, onLikes), Triple("收藏", "${stats.favs}", null),
            Triple("歌单", "${stats.playlists}", null))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            entries.forEachIndexed { index, (label, value, action) ->
                if (index > 0) Box(
                    Modifier.width(0.5.dp).height(26.dp).background(colors.divider.copy(alpha = 0.55f)),
                )
                Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).semantics(mergeDescendants = true) {}
                    .then(if (action != null) Modifier.pointerGlow().clickable(role = Role.Button, onClick = action)
                        .testTag("profile_platform_likes") else Modifier)
                    .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(value, fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, color = colors.labelPrimary)
                    Text(label, fontSize = 12.sp, lineHeight = 16.sp, color = muted)
                }
            }
        }
        val tileShape = RoundedCornerShape(14.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ProfileStatTile(
                label = "听歌天数",
                value = "${stats.playDays} 天",
                shape = tileShape,
            )
            ProfileStatTile(
                label = "听歌时长",
                value = listeningDuration(stats.listenMs),
                shape = tileShape,
                onClick = onListening,
                tag = "profile_listening_duration",
            )
        }
    }
}

@Composable
private fun RowScope.ProfileStatTile(
    label: String,
    value: String,
    shape: RoundedCornerShape,
    onClick: (() -> Unit)? = null,
    tag: String? = null,
) {
    val colors = COUITheme.colorScheme
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .clip(shape)
            .background(colors.fillThin)
            .semantics(mergeDescendants = true) {}
            .then(
                onClick?.let {
                    Modifier
                        .pointerGlow().clickable(role = Role.Button, onClick = it)
                        .then(if (tag != null) Modifier.testTag(tag) else Modifier)
                } ?: Modifier,
            )
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(label, fontSize = 12.sp, lineHeight = 16.sp, color = colors.labelSecondaryVariant)
        Text(
            value,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Medium,
            color = colors.labelPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
@Composable
private fun ProfileHeroHeader(
    overlap: Dp,
    banner: @Composable () -> Unit,
    overlay: @Composable () -> Unit,
) {
    Layout(
        content = {
            banner()
            overlay()
        },
    ) { measurables, constraints ->
        val bannerPlaceable = measurables[0].measure(constraints)
        val overlayPlaceable = measurables[1].measure(constraints.copy(minHeight = 0))
        val overlapPx = overlap.roundToPx().coerceIn(0, bannerPlaceable.height)
        val overlayY = bannerPlaceable.height - overlapPx
        val totalHeight = maxOf(bannerPlaceable.height, overlayY + overlayPlaceable.height)
        layout(constraints.maxWidth, totalHeight) {
            bannerPlaceable.placeRelative(0, 0)
            overlayPlaceable.placeRelative(0, overlayY)
        }
    }
}
internal fun postAttachmentLabel(type: String) = when (type) {
    "song" -> "单曲"; "album" -> "专辑"; "artist" -> "歌手"; "playlist" -> "歌单"; else -> "音乐内容"
}

@Composable internal fun PostAttachmentTile(card: PostAttachment, modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null, enabled: Boolean = true, trailing: @Composable RowScope.() -> Unit = {}) {
    val colors = COUITheme.colorScheme
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(colors.labelPrimary.copy(alpha = .04f))
        .then(if (onClick != null) Modifier.pointerGlow(enabled).clickable(enabled = enabled, role = Role.Button, onClick = onClick) else Modifier)
        .heightIn(min = 68.dp).padding(10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        DeckArtwork(card.pic, Modifier.size(44.dp).clip(RoundedCornerShape(9.dp)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(card.name, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOf(postAttachmentLabel(card.type), card.sub).filter(String::isNotBlank).joinToString(" · "),
                fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.labelSecondaryVariant)
        }
        trailing()
    }
}

internal fun Community.identity():ProfileUser?{
 val a=accounts.state.value.account?:return null
 return user?.takeIf{it.id==a.id}?:ProfileUser(id=a.id,nickname=a.nickname,username=a.username,avatar=a.avatar,level=a.level,title=a.title,isAdmin=a.isAdmin,isOwner=a.isOwner,isSuper=a.isSuper)
}
@Composable fun ProfileIdentity(d:TabletModel,user:ProfileUser,own:Boolean){
 val c=d.community
 val colors=COUITheme.colorScheme
 val server=c.accounts.server
 val banner=c.profiles.bannerImageUrl(server,user)
 var preview by remember(user.id){mutableStateOf(false)}
 SettingsGroup(Modifier.testTag("profile_identity").fillMaxWidth().padding(bottom=16.dp)){
  Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally){
   val avatarSize=72.dp
   val ringSize=avatarSize+7.dp
   ProfileHeroHeader(70.dp,banner={
    Box(Modifier.fillMaxWidth().aspectRatio(2.1f)){
     DefaultProfileBannerBackdrop(Modifier.fillMaxSize())
     if(!user.isVideoBanner)CommunityArt(banner,"主页横幅",Modifier.fillMaxSize())
    }
   },overlay={
    Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
     Box(Modifier.size(ringSize).background(colors.cardBackground,CircleShape).clickable{preview=true},contentAlignment=Alignment.Center){
      UserAvatar(user,c,avatarSize)
     }
    }
   })
                Column(Modifier.fillMaxWidth().padding(start = 18.dp, top = 8.dp, end = 18.dp, bottom = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(user.nickname.ifBlank { user.username }, fontSize = 22.sp, lineHeight = 28.sp,
                        fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (user.role != null || user.level != null || user.title.isNotBlank()) {
                        FlowRow(Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            UserRoleBadge(user.role)
                            UserLevelBadge(user.level)
                            UserTitleBadge(user.title)
                        }
    }
    UserIdentityDetails("",user.ipRegion,centered=true)
    Text(user.bio.ifBlank{"还没有填写简介"},fontSize=14.sp,color=colors.labelSecondaryVariant,textAlign=TextAlign.Center)
    if(own)Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
     TabletButton("编辑资料"){d.go("编辑资料")}
     TabletButton("头像挂件"){d.go("头像挂件")}
    }
   }
   ProfileStatsBlock(user.stat)
  }
 }
 if(preview)androidx.compose.ui.window.Dialog(onDismissRequest={preview=false}){
  Box(Modifier.size(320.dp).clickable{preview=false},contentAlignment=Alignment.Center){UserAvatar(user,c,156.dp)}
 }
}
@Composable fun ProfileTools(d:TabletModel,kind:String){
 val c=d.community
 val state by c.accounts.state.collectAsState()
 val me=c.identity()
 val scope=rememberCoroutineScope()
 var note by remember{mutableStateOf("")}
 var busy by remember{mutableStateOf(false)}
 fun save(block:suspend (io.github.currencortex.music.core.network.RequestSession)->ProfileUser){
  if(busy)return
  busy=true
  val owner=c.session()
  scope.launch{
   try{
    val changed=block(owner)
    if(c.session()==owner&&changed.id==me?.id){
     c.auth.updateAccount(c.profiles.account(changed),owner)
     c.user=changed
     d.back();d.s.info("资料已更新")
    }
   }catch(e:CancellationException){throw e}catch(_:Exception){note="保存失败，请检查权限和网络"}finally{busy=false}
  }
 }
 if(kind=="用户主页"){
  val id=d.page.id
  var profile by remember(id){mutableStateOf<ProfileDto?>(null)}
  LaunchedEffect(id){try{profile=c.profiles.profile(id)}catch(_:Exception){note="无法查看该用户的公开资料"}}
  val data=profile
  if(data==null)Column{
   TabletButton("返回"){d.back()}
   Label(note.ifBlank{"加载中…"})
  }else EdgeColumn(Modifier.fillMaxSize()){
   item{AccountBanner(d,data.user.copy(stat=data.stat),true,visitor=true)}
   item{Row(Modifier.fillMaxWidth().padding(12.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)){
    UserRoleBadge(data.user.role)
    UserIdentityDetails(data.user.title,data.user.ipRegion,centered=false)
   }}
   item{ProfileStatsBlock(data.stat)}
   data.playableCurrentSong?.let{song->item{Label("正在听");CloudRow(d,listOf(song),0)}}
   if(data.recent.isNotEmpty()){
    val tracks=data.recent.map{it.toDomain()}
    item{Label("最近播放")}
    items(tracks.size){CloudRow(d,tracks,it)}
   }
  }
  return
 }
 if(kind=="用户广场"){
  var query by remember{mutableStateOf("")}
  var users by remember{mutableStateOf(emptyList<SquareUser>())}
  var offset by remember{mutableIntStateOf(0)}
  var more by remember{mutableStateOf(false)}
  var listening by remember{mutableStateOf(false)}
  Field("搜索用户",query){query=it;offset=0}
  LaunchedEffect(query,offset,listening){
   if(offset==0)users=emptyList()
   more=false;note="正在加载…";delay(270)
   try{
    val page=c.profiles.square(query.trim(),"composite",offset,listening)
    users=(users+page.users).distinctBy{it.id}
    more=page.users.isNotEmpty()&&offset+page.users.size<page.total
    note="共 "+page.total+" 人"
   }catch(e:CancellationException){throw e}catch(_:Exception){note="用户广场加载失败"}
  }
  Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)){
   TabletButton("正在听歌",listening){offset=0;listening=!listening};Label(note,13,secondary)
  }
  LazyColumn{items(users,key={it.id}){u->CommunityAuthor(d,u.profileUser(),u.bio.ifBlank{"听歌 "+listeningDuration(u.listenMs)})}
   if(more)item{TabletButton("加载更多"){offset+=30}}
  }
  return
 }
 if(state.account==null||me==null){Label("请先登录流声音乐");return}
 if(note.isNotEmpty())Label(note)
 if(kind=="更换头像"||kind=="更换横幅"){
  ProfilePhotoPicker(d,kind=="更换头像",busy){bytes->save{owner->
   if(kind=="更换头像")c.profiles.avatar(bytes,owner,me.avatar) else {c.profiles.bannerUpload(bytes,owner);c.profiles.me()}
  }}
  return
 }
 if(kind=="编辑资料"){
  var name by remember(me.id){mutableStateOf(me.nickname)}
  var bio by remember(me.id){mutableStateOf(me.bio)}
  var visible by remember(me.id){mutableStateOf(me.visible)}
  Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){TabletButton("更换头像"){d.go("更换头像")};TabletButton("更换横幅"){d.go("更换横幅")}}
  Field("昵称",name){name=it}
  Field("简介",bio,lines=3){bio=it}
  TabletButton("在用户广场公开资料",visible==true){visible=visible!=true}
  TabletButton(if(busy)"保存中…" else "保存",true){save{c.profiles.update(name,bio,visible,it)}}
 }else{
  var catalog by remember{mutableStateOf<DecorationsDto?>(null)}
  var selected by remember{mutableStateOf(me.decoration)}
  LaunchedEffect(me.id){try{catalog=c.profiles.decorations();selected=catalog!!.current}catch(_:Exception){note="挂件加载失败"}}
  val page=catalog?:return
  Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(20.dp)){
   UserAvatar(me,c,72.dp,selected,true)
   if(!page.unlocked)Label("累计听歌 "+listeningDuration(page.minListenMs)+" 可解锁")
   else TabletButton(if(busy)"保存中…" else "保存挂件",true){save{c.profiles.decorate(selected,it)}}
  }
  val choices=(listOf(Decoration("","不佩戴"))+page.decorations).distinctBy{it.id}
  EdgeGrid(GridCells.Adaptive(130.dp)){items(choices.size){idx->
   val item=choices[idx]
   Column(Modifier.padding(4.dp).clip(RoundedCornerShape(14.dp)).background(white.copy(if(selected==item.id).16f else .04f)).clickable{selected=item.id}.padding(10.dp),horizontalAlignment=Alignment.CenterHorizontally){
    Box(Modifier.height(100.dp),contentAlignment=Alignment.Center){UserAvatar(me,c,52.dp,item.id)}
    Label(item.name.ifBlank{item.id}.removePrefix("key-"),12)
   }
  }}
 }
}

@Composable private fun ProfilePhotoPicker(d:TabletModel,avatar:Boolean,busy:Boolean,submit:(ByteArray)->Unit){
 val scope=rememberCoroutineScope()
 var source by remember{mutableStateOf<java.awt.image.BufferedImage?>(null)}
 var crop by remember{mutableStateOf(BannerCrop())}
 val ratio=if(avatar)1f else 1.5f
 var loading by remember{mutableStateOf(false)}
 var notice by remember{mutableStateOf("")}
 val photo=source
 if(photo!=null){
  val bounds=crop.bounds(photo.width,photo.height,ratio)
  val preview=remember(photo){bitmap(photo)}
  Canvas(Modifier.width(if(avatar)218.dp else 330.dp).aspectRatio(ratio).clip(if(avatar)CircleShape else RoundedCornerShape(14.dp)).pointerInput(photo){
   detectDragGestures{change,amount->
    change.consume()
    crop=crop.transform(photo.width,photo.height,size.width.toFloat(),size.height.toFloat(),ratio,amount.x,amount.y,1f)
   }
  }){
   drawImage(preview,srcOffset=IntOffset(bounds.left.toInt(),bounds.top.toInt()),srcSize=IntSize(bounds.width.toInt().coerceAtLeast(1),bounds.height.toInt().coerceAtLeast(1)),dstSize=IntSize(size.width.toInt(),size.height.toInt()))
  }
  Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
   Label("拖动调整位置")
   Box(Modifier.width(180.dp)){Seek((crop.zoom-1f)/3f){crop=crop.copy(zoom=1f+it*3f).constrained(photo.width,photo.height,ratio)}}
   TabletButton(if(busy)"保存中…" else "确认上传",true){
    if(!busy){
     val w=if(avatar)512 else 1080
     val h=(w/ratio).toInt()
     val out=java.awt.image.BufferedImage(w,h,java.awt.image.BufferedImage.TYPE_INT_RGB)
     val g=out.createGraphics()
     try{
      g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC)
      g.drawImage(photo,0,0,w,h,bounds.left.toInt(),bounds.top.toInt(),(bounds.left+bounds.width).toInt(),(bounds.top+bounds.height).toInt(),null)
     }finally{g.dispose()}
     submit(java.io.ByteArrayOutputStream().use{javax.imageio.ImageIO.write(out,"jpg",it);it.toByteArray()})
    }
   }
  }
 }
 TabletButton(if(loading)"读取中…" else "选择本机图片"){
  if(!loading&&!busy){
   val dialog=java.awt.FileDialog(null as java.awt.Frame?,"选择图片",java.awt.FileDialog.LOAD)
   val file=try{dialog.isVisible=true;dialog.files.firstOrNull()}finally{dialog.dispose()}
   if(file!=null)scope.launch{
    loading=true
    try{
     source=withContext(Dispatchers.IO){
      require(file.length() in 1..33554432)
      javax.imageio.ImageIO.createImageInputStream(file).use{input->
       val reader=javax.imageio.ImageIO.getImageReaders(input).next()
       try{
        reader.input=input
        val max=maxOf(reader.getWidth(0),reader.getHeight(0))
        require(max in 1..32000)
        val step=(max/1500).coerceAtLeast(1)
        reader.read(0,reader.defaultReadParam.apply{setSourceSubsampling(step,step,0,0)})
       }finally{reader.dispose()}
      }
     }
     crop=BannerCrop();notice=""
    }catch(_:Exception){notice="请选择 32 MB 以内的 JPG 或 PNG 图片"}finally{loading=false}
   }
  }
 }
 if(notice.isNotEmpty())Label(notice)
}
