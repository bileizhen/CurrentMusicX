import kotlinx.coroutines.flow.collectLatest
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.serialization.json.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import io.github.currencortex.music.ui.component.MusicIcons
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.semantics.*
import io.github.currencortex.music.ui.theme.*
import io.github.currencortex.music.feature.player.*
import io.github.currencortex.music.feature.lyrics.ui.AppleMusicLyrics
import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import io.github.currencortex.music.data.settings.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.runtime.*
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import io.github.currencortex.music.ui.component.nativeui.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import androidx.compose.ui.awt.ComposeWindow
import io.github.currencortex.music.core.media.PlaybackMode
import java.awt.Frame
import java.awt.Dimension
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.*
import java.io.File
import kotlinx.coroutines.*
import kotlin.math.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.drawscope.Stroke
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.BarcodeFormat

@Composable private fun VinylRecord(color:Color,url:String,m:Modifier){
 Box(m.clip(CircleShape).background(Color(0xff212124)),contentAlignment=Alignment.Center){
  Canvas(Modifier.fillMaxSize()){repeat(14){drawCircle(Color.White.copy(.09f),size.width*(.22f+it*.021f),style=Stroke(1f))}}
  DeckArtwork(url,Modifier.fillMaxSize(.42f).clip(CircleShape))
 }
}
// CurrentMusicX DailyRecommendationHero, desktop artwork and icon adapters
@Composable internal fun RecommendationCoverFlow(
    songs: List<CloudSong>, selected: Int, onSelect: (Int) -> Unit, showRecord: Boolean,
    onPlay: () -> Unit, canPlay: Boolean, playLabel: String, compactCard: Boolean = false,
) {
    val select by rememberUpdatedState(onSelect)
    val scope = rememberCoroutineScope()
    var targetPosition by remember { mutableFloatStateOf(selected.toFloat()) }
    val position = remember { Animatable(selected.toFloat()) }
    var release by remember { mutableIntStateOf(0) }
    var releaseVelocity by remember { mutableStateOf<Float?>(null) }
    var dragPosition by remember { mutableFloatStateOf(selected.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    val renderedPosition = remember { derivedStateOf { if (dragging) dragPosition else position.value } }
    // Only crossing the midpoint changes composition/draw order. All per-frame movement is in graphicsLayer.
    val foreground = remember { derivedStateOf { renderedPosition.value.roundToInt() } }
    LaunchedEffect(selected, release) {
        val from = Math.floorMod(targetPosition.roundToInt(), songs.size)
        val difference = selected - from
        val delta = when {
            difference > songs.size / 2 -> difference - songs.size
            difference < -songs.size / 2 -> difference + songs.size
            else -> difference
        }
        targetPosition += delta
        if (!dragging) {
            val velocity = releaseVelocity ?: position.velocity
            releaseVelocity = null
            position.animateTo(targetPosition, spring(dampingRatio = .94f, stiffness = 135f, visibilityThreshold = .001f),
                initialVelocity = velocity)
        }
    }
    val recordReveal = animateFloatAsState(if (showRecord) 1f else 0f,
        spring(dampingRatio = .94f, stiffness = 115f, visibilityThreshold = .001f), label = "recommendation record")
    val rotation = rememberInfiniteTransition().animateFloat(0f,360f,infiniteRepeatable(tween(18000,easing=LinearEasing)))
    val density = LocalDensity.current
    val accent = COUITheme.colorScheme.primary
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("home_daily_deck")
        .semantics {
            stateDescription = "第 ${selected + 1} 首，共 ${songs.size} 首"
            customActions = listOf(
                CustomAccessibilityAction("上一首推荐") { if (songs.size > 1) { onSelect(Math.floorMod(selected - 1, songs.size)); true } else false },
                CustomAccessibilityAction("下一首推荐") { if (songs.size > 1) { onSelect((selected + 1) % songs.size); true } else false })
        }, contentAlignment = Alignment.Center) {
        val maxCover = if (compactCard) 158.dp else 184.dp
        val coverSize = (maxWidth / if (compactCard) 2.75f else 2.38f).coerceIn(124.dp, maxCover)
        val showSideArrows = (compactCard || maxWidth >= 460.dp) && songs.size > 1
        val gestureDistance = with(density) { (coverSize * .65f).toPx() }
        val stage = Modifier.fillMaxWidth().height(coverSize + if (compactCard) 28.dp else 40.dp)
            .pointerInput(songs.map { it.id }, gestureDistance) {
                var start = 0f
                var pulled = 0f
                var nearest = selected
                val velocityTracker = VelocityTracker()
                fun finish(cancelled: Boolean) {
                    val released = dragPosition
                    val velocity = if (cancelled || songs.size <= 1) 0f else -velocityTracker.calculateVelocity().x / gestureDistance
                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        position.snapTo(released)
                        targetPosition = released.roundToInt().toFloat()
                        if (!cancelled) {
                            // Preserve release speed, with at most one additional card of momentum.
                            targetPosition = (released + velocity * .12f).coerceIn(released - 1f, released + 1f).roundToInt().toFloat()
                            select(Math.floorMod(targetPosition.roundToInt(), songs.size))
                        }
                        releaseVelocity = velocity
                        dragging = false
                        release++
                    }
                }
                detectHorizontalDragGestures(
                    onDragStart = {
                        start = renderedPosition.value; pulled = 0f; dragPosition = start; dragging = true
                        nearest = start.roundToInt()
                        velocityTracker.resetTracking()
                        scope.launch(start = CoroutineStart.UNDISPATCHED) { position.stop() }
                    },
                    onDragCancel = { finish(true) }, onDragEnd = { finish(false) },
                ) { change, amount ->
                    change.consume()
                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                    pulled += amount
                    if (songs.size > 1) {
                        dragPosition = start - pulled / gestureDistance
                        val next = dragPosition.roundToInt()
                        if (next != nearest) {
                            nearest = next
                            select(Math.floorMod(next, songs.size))
                        }
                    }
                }
            }
        Box(stage, contentAlignment = Alignment.Center) {
            val visible = minOf(songs.size, 7)
            val centre = foreground.value
            for (slot in centre - (visible - 1) / 2..centre + visible / 2) key(slot) {
                val index = Math.floorMod(slot, songs.size)
                Box(Modifier.size(coverSize).zIndex(10f - abs(slot - centre)).graphicsLayer {
                    val relative = slot - renderedPosition.value
                    val depth = abs(relative)
                    val scale = exp(-depth * .20f)
                    translationX = tanh(relative * .70f) * coverSize.toPx() * .98f
                    translationY = (1f - scale) * coverSize.toPx() * .42f
                    scaleX = scale; scaleY = scale
                    rotationZ = tanh(relative * .55f) * 12f
                    alpha = (1f - (depth - 1f).coerceAtLeast(0f) * .14f).coerceIn(.35f, 1f)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }) {
                    if (index == selected) VinylRecord(accent, songs[index].pic,
                        Modifier.size(coverSize * .9f).align(Alignment.Center).graphicsLayer {
                            translationX = coverSize.toPx() * .52f * recordReveal.value
                            rotationZ = rotation.value
                        }.testTag("home_daily_record"))
                    val artwork = Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp))
                        .testTag("home_daily_cover_${songs[index].id}").semantics { contentDescription = songs[index].name }
                        .pointerGlow(index != selected || canPlay).clickable(enabled = index != selected || canPlay, role = Role.Button,
                            onClickLabel = if (index == selected) playLabel else "浏览${songs[index].name}") {
                            if (index == selected) onPlay() else onSelect(index)
                        }
                    DeckArtwork(songs[index].pic, artwork)
                }
            }
            if (showSideArrows) {
                val arrowBg = COUITheme.colorScheme.fillThin
                val arrowTint = white.copy(alpha = .72f)
                Box(Modifier.align(Alignment.CenterStart).padding(start = 10.dp).size(36.dp).zIndex(20f)
                    .clip(CircleShape).background(arrowBg)
                    .pointerGlow().clickable(role = Role.Button, onClickLabel = "上一首推荐") {
                        onSelect(Math.floorMod(selected - 1, songs.size))
                    }.semantics { contentDescription = "上一首推荐" }, contentAlignment = Alignment.Center) {
                    Icon(MusicIcons.Back,null,Modifier.size(16.dp),tint=arrowTint)
                }
                Box(Modifier.align(Alignment.CenterEnd).padding(end = 10.dp).size(36.dp).zIndex(20f)
                    .clip(CircleShape).background(arrowBg)
                    .pointerGlow().clickable(role = Role.Button, onClickLabel = "下一首推荐") {
                        onSelect((selected + 1) % songs.size)
                    }.semantics { contentDescription = "下一首推荐" }, contentAlignment = Alignment.Center) {
                    Icon(MusicIcons.Forward,null,Modifier.size(16.dp),tint=arrowTint)
                }
            }
        }
    }
}

private val tileWidth=staticCompositionLocalOf{158.dp}
@Composable fun TabletButton(label:String,primary:Boolean=false,click:()->Unit)=GlassActionButton(label,click,primary=primary,fillWidth=false,minHeight=36.dp)
@Composable internal fun Strip(title:String,click:()->Unit){
 Row(Modifier.fillMaxWidth().padding(start=LocalRailInset.current).padding(horizontal=6.dp),verticalAlignment=Alignment.CenterVertically){
  Label(title,18,white,bold,Modifier.weight(1f))
  MusicTextAction("更多",click)
 }
}
@Composable private fun Rail(d:TabletModel,compact:Boolean,railWidth:Dp){
 val ink=COUITheme.colorScheme.labelPrimary
 val current=d.page.kind
 val backdrop=LocalGlassBackdrop.current
 if(compact){
  val labels=listOf("首页","发现","我喜欢","歌单","最近播放","本地音乐","我的","设置")
  val active=when(current){"网易云喜欢"->"我喜欢";"歌单详情"->"歌单";else->current}
  val selected=labels.indexOf(active).takeIf{it>=0}?:labels.indexOf(d.stack.firstOrNull()?.name).coerceAtLeast(0)
  CompositionLocalProvider(LocalMusicSideWaterDrop provides if(backdrop!=null&&LocalLiquidGlassEnabled.current){m,motion,mirror->HighApiSideWaterDrop(backdrop,m,motion,true,mirror)}else null){
   FloatingSideBar(selected,labels,listOf(Icons.Default.Home,MusicIcons.Star,MusicIcons.Heart,MusicIcons.List,MusicIcons.Reset,MusicIcons.Folder,Icons.Default.Person,Icons.Default.Settings),{d.go(labels[it])},Modifier.padding(start=10.dp,top=12.dp,bottom=10.dp),showLabels=true,pinFooter=true)
  }
  return
 }
 Column(Modifier.fillMaxHeight().width(railWidth).padding(start=12.dp,top=12.dp,bottom=10.dp).dockGlass(backdrop,RoundedCornerShape(26.dp)).padding(horizontal=9.dp,vertical=10.dp)){
  @Composable fun destination(title:String,icon:androidx.compose.ui.graphics.vector.ImageVector){
   val active=current==title||(title=="我喜欢"&&current=="网易云喜欢")||(title=="歌单"&&current=="歌单详情")
   val color by animateColorAsState(if(active)ink else ink.copy(.72f),tween(170))
   Row(Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(11.dp)).background(if(active)ink.copy(.1f)else Color.Transparent).tap(title){d.go(title)}.padding(horizontal=12.dp),
    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
    Icon(icon,title,Modifier.size(19.dp),tint=if(active)COUITheme.colorScheme.primary else color)
    Label(title,14,color,if(active)bold else FontWeight.Normal)
   }
  }
  Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(3.dp)){
   destination("首页",Icons.Default.Home)
   destination("发现",MusicIcons.Star)
   Spacer(Modifier.height(12.dp))
   Label("我的音乐",12,ink.copy(.46f),m=Modifier.padding(start=12.dp,bottom=6.dp))
   destination("我喜欢",MusicIcons.Heart)
   destination("歌单",MusicIcons.List)
   destination("最近播放",MusicIcons.Reset)
   destination("本地音乐",MusicIcons.Folder)
  }
  destination("我的",Icons.Default.Person)
  destination("设置",Icons.Default.Settings)
 }
}
@Composable private fun DesktopTransport(s:Library,frame:Frame,railWidth:Dp){
 val d=s.desk
 val t=s.current
 val opening=d.opening
 BoxWithConstraints(Modifier.fillMaxWidth().padding(start=railWidth+20.dp,end=20.dp,top=4.dp,bottom=10.dp).height(80.dp).dockGlass(LocalGlassBackdrop.current,CircleShape)){
  val wide=maxWidth>=850.dp
  val centerWidth=(maxWidth*.38f).coerceAtMost(496.dp)
  Row(Modifier.fillMaxSize().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically){
   Row(Modifier.weight(1f),verticalAlignment=Alignment.CenterVertically){
    Row(Modifier.weight(1f).clip(CircleShape).tap("展开播放器"){d.player()}.padding(4.dp),verticalAlignment=Alignment.CenterVertically){
     if(opening!=null)DeckArtwork(opening.pic,Modifier.size(50.dp).clip(CircleShape))else Cover(t,Modifier.size(50.dp).clip(CircleShape),25)
     Column(Modifier.padding(start=12.dp)){
      Label(opening?.name?:t?.song?.name?:"选择歌曲",15,white,bold)
      Label(opening?.artists?:t?.song?.artists.orEmpty(),12,secondary)
     }
    }
    val on=if(opening!=null)d.api.library.liked(opening.id)else t?.let{s.isLiked(it)}==true
    Tool(if(on)"favorite_fill1" else "favorite",if(on)"取消喜欢" else "喜欢",on){if(opening!=null)d.like(opening.id)else if(t!=null)s.heart(t)}
   }
   Column(Modifier.width(centerWidth),horizontalAlignment=Alignment.CenterHorizontally){
    Row(verticalAlignment=Alignment.CenterVertically){
     Tool(when(s.mode){PlaybackMode.ONE->"repeat_one";PlaybackMode.SHUFFLE->"shuffle";else->"repeat"},s.mode.label){s.cycle()}
     PlayerTransportButton("上一首",{s.step(false)},Modifier,t!=null,direction=-1,compact=true)
     if(d.loading!=null)Box(Modifier.size(48.dp).clip(CircleShape).tap("取消加载"){d.cancel()},contentAlignment=Alignment.Center){CircularProgressIndicator(Modifier.size(22.dp),strokeWidth=2.dp)}
     else PlayerTransportButton(if(s.playing)"暂停" else "播放",{if(t!=null)s.toggle()else s.choose(frame)},Modifier,playing=s.playing,compact=true)
     PlayerTransportButton("下一首",{s.step(true)},Modifier,t!=null,direction=1,compact=true)
     Tool("queue_music","播放队列"){if(t?.online==true)d.go("播放队列") else d.player(0)}
    }
    TransportProgress(s,t,opening)
   }
   Row(Modifier.weight(1f),horizontalArrangement=Arrangement.End,verticalAlignment=Alignment.CenterVertically){
    if(opening!=null)Label("正在缓冲…",12,secondary)else if(t?.online==true)RoundIconButton({d.addToPlaylist(t.song.copy(id= -t.song.id,cover=""))}){Icon(Icons.Default.Add,"加入歌单",Modifier.size(21.dp),tint=secondary)}
    if(wide&&t!=null&&opening==null)Box(Modifier.widthIn(max=80.dp).clip(RoundedCornerShape(8.dp)).tap("音质"){d.player();s.panel="音质"}.padding(6.dp)){Label(t.audioLabel(),12,secondary)}
    Icon(MusicIcons.Headphones,"音量",Modifier.size(16.dp),tint=secondary)
    Box(Modifier.width(if(wide)88.dp else 62.dp).padding(horizontal=6.dp)){
     PlayerSeekBar(s.volume,true,{s.volume=it;Audio.cmd(4,it.toDouble())},{s.volume=it;Audio.cmd(4,it.toDouble());s.store()},{s.store()},Modifier,tint=secondary,isVolume=true)
    }
    Box(Modifier.rotate(180f)){Tool("keyboard_arrow_down","展开播放器"){d.player()}}
   }
  }
 }
}
@Composable fun Tablet(s:Library,frame:Frame){
    // CurrentMusicX Theme.kt, bind COUI's typography as well as the Material layer.
    val font = LocalAppFont.current
    val baseStyles = COUITheme.textStyles
    val fontStyles = remember(baseStyles, font) {
        baseStyles.copy(
            displayL = baseStyles.displayL.copy(fontFamily = font), display = baseStyles.display.copy(fontFamily = font),
            displayM = baseStyles.displayM.copy(fontFamily = font), displayS = baseStyles.displayS.copy(fontFamily = font),
            displayXS = baseStyles.displayXS.copy(fontFamily = font), headlineL = baseStyles.headlineL.copy(fontFamily = font),
            headlineM = baseStyles.headlineM.copy(fontFamily = font), headlineS = baseStyles.headlineS.copy(fontFamily = font),
            headlineXS = baseStyles.headlineXS.copy(fontFamily = font), bodyXL = baseStyles.bodyXL.copy(fontFamily = font),
            bodyL = baseStyles.bodyL.copy(fontFamily = font), bodyM = baseStyles.bodyM.copy(fontFamily = font),
            bodyS = baseStyles.bodyS.copy(fontFamily = font), bodyXS = baseStyles.bodyXS.copy(fontFamily = font),
            buttonL = baseStyles.buttonL.copy(fontFamily = font), buttonM = baseStyles.buttonM.copy(fontFamily = font),
            buttonS = baseStyles.buttonS.copy(fontFamily = font), description = baseStyles.description.copy(fontFamily = font),
            caption = baseStyles.caption.copy(fontFamily = font), tag = baseStyles.tag.copy(fontFamily = font))
    }
    COUITheme(colors=desktopColors(), textStyles=fontStyles){
        CompositionLocalProvider(io.github.suqi8.coui.kmp.theme.LocalContentColor provides COUITheme.colorScheme.labelPrimary){
         TabletBody(s,frame)
        }
    }
}
@Composable private fun TabletBody(s:Library,frame:Frame){
 val d=s.desk
 val focus=remember{FocusRequester()}
 val manager=LocalFocusManager.current
 val client=d.api

 var songsError by remember(client){mutableStateOf<String?>(null)}
 var cardsError by remember(client){mutableStateOf<String?>(null)}
 LaunchedEffect(client,d.refresh,s.opt.platform){
  if(s.opt.platform!=MusicPlatform.NETEASE){
   val next=PlatformFeed()
   d.feed=next
   d.platforms.loadFeed(s.opt.platform,next)
   return@LaunchedEffect
  }
  if(d.lastClient===client&&d.loadedRefresh==d.refresh&&d.daily.isNotEmpty()&&d.cards.isNotEmpty())return@LaunchedEffect
  if(d.lastClient!==client){d.cards=emptyList();d.daily=emptyList();d.forYou=emptyList()}
  d.lastClient=client;d.loadedRefresh=d.refresh
  songsError=null;cardsError=null
  launch{
   try{
    val home=homeRequest{client.gateway.daily()}
    val daily=home.rows("daily").mapNotNull{it.song()}
    if(daily.isEmpty())songsError="网易云暂未返回推荐歌曲"
    else{d.daily=daily;d.forYou=home.rows("forYou").mapNotNull{it.song()}}
   }catch(e:CancellationException){throw e}catch(e:Exception){songsError=homeMessage(e)}
  }
  launch{
   try{
    val cards=homeRequest{withContext(Dispatchers.IO){client.lists()}}
    if(cards.isEmpty())cardsError="网易云暂未返回推荐歌单" else d.cards=cards
   }catch(e:CancellationException){throw e}catch(e:Exception){cardsError=homeMessage(e)}
  }
 }
 fun search(){if(d.term.isNotBlank()){manager.clearFocus();d.submitSearch(d.term)}}
 BoxWithConstraints(Modifier.fillMaxSize()){
 val compactNav=maxWidth<1020.dp
 val optical=rememberGlassBackdrop()
 val enabled=LocalLiquidGlassEnabled.current
 val inset=if(compactNav)70.dp else 166.dp
 val available=maxWidth-inset-50.dp
 val count=(available.value/166).toInt().coerceIn(4,9)
 CompositionLocalProvider(tileWidth provides (available-12.dp*(count-1))/count,
 LocalWideHeaderLyrics provides {WideHeaderLyrics(s){d.player()}}){
 // Record the page first. Both floating controls read this same layer, never each other.
 Column(Modifier.fillMaxSize().then(if(enabled)Modifier.layerBackdrop(optical) else Modifier).then(if(d.page.kind in widePages)Modifier else Modifier.deskSurface(s))){
  Box(Modifier.fillMaxWidth().padding(start=inset)){
   if(d.page.kind=="首页"||d.page.kind=="搜索")HomeRootTopBar("home_root_toolbar",true,searchBar={
    Row(verticalAlignment=Alignment.CenterVertically){
    PlatformSwitcher(d)
    GlassDockedSearch(d.term,{d.term=it},Modifier.weight(1f).onPreviewKeyEvent{if(it.key==Key.Enter&&it.type==KeyEventType.KeyDown){search();true}else false},
     placeholder="搜索歌曲、歌手",focusRequester=focus,onSubmit={search()},onCancel={if(d.page.kind=="搜索")d.back()})
    }
    LaunchedEffect(s.requestFocus){if(s.requestFocus>0){focus.requestFocus();s.requestFocus=0}}
   }){} else if(d.page.kind !in setOf("流声账号","我的","用户主页")&&d.page.kind!="歌手"&&d.page.kind !in widePages&&d.page.kind!="歌单")SettingsRootTopBar(d.page.name,titleContent=if(d.page.kind in preferencePages)({
    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
     RoundIconButton({d.back()}){Icon(MusicIcons.Back,"返回",Modifier.size(20.dp),tint=white)}
     Label(d.page.name,24,white,bold)
    }
   }) else null,actions={RoundIconButton({d.route(Page("搜索","搜索"));s.requestFocus++}){Icon(MusicIcons.Search,"搜索",Modifier.size(22.dp),tint=COUITheme.colorScheme.labelPrimary)}})
  }
   Spacer(Modifier.height(8.dp))
   val state=androidx.compose.runtime.saveable.rememberSaveableStateHolder()
   PageTransition(d,Modifier.fillMaxSize()){p->
    val full=p.kind in listOf("首页","发现")||p.kind in widePages
    val scroll=full||p.kind in listOf("歌单","搜索","音乐云盘","歌手","曲风")
    CompositionLocalProvider(LocalRailInset provides if(full)inset+20.dp else 0.dp){
     Box(Modifier.fillMaxSize().padding(start=if(full)0.dp else inset+20.dp,end=20.dp,bottom=if(scroll)0.dp else 94.dp)){
      state.SaveableStateProvider(p.toString()){Browse(d,p,frame,songsError,cardsError)}
     }
    }
   }
 }
 val parentBackdrop=LocalGlassBackdrop.current
 val glass=if(d.page.kind in widePages&&parentBackdrop!=null)rememberCombinedBackdrop(parentBackdrop,optical) else optical
 CompositionLocalProvider(LocalGlassBackdrop provides glass){
  Rail(d,compactNav,inset)
  Box(Modifier.align(Alignment.BottomCenter)){DesktopTransport(s,frame,inset)}
 }
 }
 }
}
@Composable private fun Hero(d:TabletModel,songsError:String?){
 SharedHero(d,d.daily,d.forYou,false,false,songsError)
}
@Composable internal fun PlatformHero(d:TabletModel,feed:PlatformFeed){
 SharedHero(d,feed.daily,feed.picks,true,feed.connected,feed.error)
}
@Composable private fun SharedHero(d:TabletModel,songs:List<CloudSong>,forYou:List<CloudSong>,other:Boolean,connected:Boolean,songsError:String?){
 HomeWideHeroBento(hero={
  DailyRecommendationHero(songs,songs.isEmpty()&&songsError==null,if(songs.isEmpty())songsError else null,if(other)!connected else d.profile==null,d.s,
   {i->if(d.s.current?.song?.musicSource==songs[i].musicSource&&d.s.current?.song?.id== -songs[i].id)d.s.toggle() else d.play(songs,i)},
   {d.go("每日推荐")},{d.refresh++},{d.go(if(other)THIRD_PARTY else "网易云登录")},
   dateLabel=java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("MM 月 dd 日")),compactCard=true,discoveryProvider=if(other)d.s.opt.platform.label else if(d.community.accounts.state.collectAsState().value.account==null)"流声音乐" else "网易云")
 },roaming={HomePersonalRoamingEntry({d.go(if(other||d.profile!=null)"私人漫游" else "网易云登录")})},
 recommendations={
  val picks=remember(forYou,songs){
   val original=forYou.ifEmpty{songs}
   val visibleIds=songs.take(5).map{it.id}
   original.filterNot{it.id in visibleIds}+original.filter{it.id in visibleIds}
  }
  CompositionLocalProvider(LocalRailInset provides 0.dp){Strip("猜你喜欢"){d.go("猜你喜欢")}}
  if(picks.isEmpty())Label(songsError?:"正在获取推荐…",13,secondary)
  BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()){
   val rows=(maxHeight.value/68f).toInt().coerceIn(1,5)
   val rowHeight=maxHeight/rows
   val state=rememberLazyListState()
   LaunchedEffect(state,picks,rowHeight){
    snapshotFlow{Triple(state.isScrollInProgress,state.firstVisibleItemIndex,state.firstVisibleItemScrollOffset)}.collectLatest{(moving,index,offset)->
     if(!moving&&offset>0){
      delay(170)
      val size=state.layoutInfo.visibleItemsInfo.firstOrNull()?.size?:return@collectLatest
      state.scrollToItem((index+if(offset*2>=size)1 else 0).coerceAtMost((picks.size-rows).coerceAtLeast(0)))
     }
    }
   }
   EdgeColumn(Modifier.fillMaxSize().padding(end=8.dp),state=state){
    itemsIndexed(picks){i,_ ->Box(Modifier.fillMaxWidth().height(rowHeight),contentAlignment=Alignment.CenterStart){CloudRow(d,picks,i)}}
   }
   VerticalScrollbar(rememberScrollbarAdapter(state),Modifier.align(Alignment.CenterEnd).fillMaxHeight())
  }
 })
}
@Composable internal fun CardItem(name:String,pic:String,subtitle:String="",action:()->Unit){
 MusicArtworkCard(pic,name,subtitle,action,Modifier.width(tileWidth.current))
}
@Composable private fun Cards(d:TabletModel,cards:List<CloudCard>){
 EdgeRow(contentPadding=PaddingValues(start=LocalRailInset.current),horizontalArrangement=Arrangement.spacedBy(12.dp)){items(cards){c->CardItem(c.name,c.pic,c.count+" 首"){d.route(Page(c.name,"歌单详情",c.id))}}}
}
@Composable internal fun CloudRow(d:TabletModel,list:List<CloudSong>,i:Int,editable:Boolean=false){
 val song=list[i]
 SongRow(song.name,song.artists,d.loading==song.id&&d.opening?.musicSource==song.musicSource,{d.play(list,i)},{DeckArtwork(song.pic,Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)))}){close->
  CloudActions(d,song,editable,close)
 }
}
@Composable fun CloudActions(d:TabletModel,song:CloudSong,editable:Boolean,close:()->Unit){
  if(song.alternate){
   song.musicians().forEach{artist->
    RoundedMenuItem({close();d.openMusician(artist)}){Label((if(artist.platform==MusicPlatform.BILIBILI)"查看 UP 主" else "查看音乐人")+" · "+artist.name)}
   }
   RoundedMenuItem({close();d.downloads.start(song)}){Label(d.downloads.label(song))}
   RoundedMenuItem({close();d.togglePlatform(song)}){Label(if(d.platformLikes[song.musicSource to song.id]==true)"取消喜欢" else "喜欢")}
   RoundedMenuItem({close();d.addToPlaylist(song)}){Label("加入歌单")}
   return
  }
  val liked=d.api.library.liked(song.id)
  RoundedMenuItem({close();d.like(song.id)}){Label(if(liked)"取消网易云喜欢" else "喜欢到网易云")}
  RoundedMenuItem({close();d.addToPlaylist(song)}){Label("加入歌单")}
  RoundedMenuItem({close();d.downloads.start(song)}){Label(d.downloads.label(song))}
  if(d.page.kind=="本机收藏"&&song.id in d.favorites)RoundedMenuItem({
   close();d.favorites=d.favorites-song.id;d.s.store()
  }){Label("移出本机收藏")}
  if(editable&&d.profile!=null)RoundedMenuItem({close();d.edit=CloudEdit("移出歌单",d.page,song)}){Label("移出歌单")}
  song.artistIds.forEachIndexed{idx,id->
   val artist=song.artists.split(" / ").getOrNull(idx)?:"音乐人"
   if(id>0)RoundedMenuItem({close();d.route(Page(artist,"歌手",id))}){Label("查看歌手 · "+artist)}
  }
  if(song.hasRemoteMv)RoundedMenuItem({close();d.openVideo(song)}){Label("播放 MV")}
  if(song.albumId>0)RoundedMenuItem({close();d.route(Page(song.album,"专辑",song.albumId))}){Label("查看专辑")}
  RoundedMenuItem({close();copyText(Ncm.link(song.id));d.s.info("已复制歌曲链接")}){Label("复制歌曲链接")}
}
@Composable private fun Login(d:TabletModel){
 var sms by remember{mutableStateOf(false)}
 if(sms)SmsPage(d){sms=false} else ScanPage(d){sms=true}
}
@Composable private fun ScanPage(d:TabletModel,useSms:()->Unit){
 var retry by remember{mutableIntStateOf(0)}
 var resume by remember{mutableIntStateOf(0)}
 var qr by remember{mutableStateOf<ImageBitmap?>(null)}
 var msg by remember{mutableStateOf("")}
 var retryProfile by remember{mutableStateOf(false)}
 val projectOwner=remember{d.community.session()}
 val client=remember(retry){NetEase()}
 LaunchedEffect(client,resume){
  qr=null;retryProfile=false
  var phase="获取二维码"
  try{
   if(!client.hasLogin()){
    msg="正在获取二维码"
    val key=withContext(Dispatchers.IO){client.qr()}
    val code=QRCodeWriter().encode("https://music.163.com/login?codekey="+encode(key),BarcodeFormat.QR_CODE,440,440)
    val b=java.awt.image.BufferedImage(440,440,1)
    for(y in 0..439)for(x in 0..439)b.setRGB(x,y,if(code[x,y])0 else 0xffffff)
    qr=bitmap(b);msg="用网易云音乐 App 扫码";phase="查询扫码状态"
    var failures=0
    val deadline=System.nanoTime()+150_000_000_000L
    while(true){
     delay(1800)
     if(System.nanoTime()>deadline){qr=null;msg="二维码已过期";return@LaunchedEffect}
     val status=try{withContext(Dispatchers.IO){client.poll(key)}}
     catch(e:java.io.IOException){
      if(client.hasLogin())break
      if(++failures>=3)throw e
      msg="网络中断，正在重新查询扫码状态";continue
     }
     failures=0
     when(status){
      "801"->msg="用网易云音乐 App 扫码"
      "802"->msg="请在手机上确认登录"
      "8821"->{qr=null;msg=loginMessage(status);return@LaunchedEffect}
      "803"->break
      "800"->{qr=null;msg="二维码已过期";return@LaunchedEffect}
      else->throw MusicFailure(status.filter{it.isDigit()}.take(8))
     }
    }
   }
   qr=null;phase="读取账号资料";msg="手机已确认，正在读取账号资料"
   val user=readApprovedAccount(client::account)
   ensureActive()
   if(d.page.kind !in setOf("网易云登录",THIRD_PARTY))return@LaunchedEffect
   d.acceptMusic(user,client,projectOwner)
  }catch(e:CancellationException){throw e}
  catch(e:Exception){
   qr=null
   retryProfile=client.hasLogin()
   val why=when(e){
    is MusicFailure->if(e.status=="8821")loginMessage(e.status) else e.status.ifBlank{"响应异常"}
    is java.io.IOException->"网络连接异常"
    else->"返回数据不完整"
   }
   msg=phase+"失败 · "+why
  }
 }
 Column(Modifier.fillMaxWidth().padding(top=40.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(16.dp)){
  qr?.let{Image(it,null,Modifier.size(220.dp).clip(RoundedCornerShape(12.dp)))}
  Label(msg,18,white,bold);Label("请使用网易云音乐 App 扫码",13,secondary)
  if(retryProfile)TabletButton("重新读取账号",true){resume++}
  Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
   TabletButton("刷新二维码"){retry++}
   TabletButton("短信登录",true,useSms)
  }
 }
}
internal val widePages=setOf("平台音乐人","平台详情","我喜欢","网易云喜欢","本机收藏","本地音乐","最近播放","云端最近播放","歌单详情","专辑","私人漫游","猜你喜欢","每日推荐","播放队列")
@Composable private fun Browse(d:TabletModel,p:Page,frame:Frame,songsError:String?,cardsError:String?){
 p.musician?.let{MusicCatalog(d,p,it.platform);return}
 if(p.kind=="平台详情"&&p.shelf!=null){PlatformPage(d,p,frame);return}
 val s=d.s
 val api=d.api
 val account=d.profile
 var retry by remember{mutableIntStateOf(0)}
 var songs by remember{mutableStateOf(emptyList<CloudSong>())}
 var playlists by remember{mutableStateOf(emptyList<Playlist>())}
 var meta by remember{mutableStateOf(JsonObject(emptyMap()))}
 var loading by remember{mutableStateOf(true)}
 var error by remember{mutableStateOf(false)}
 val favorites=d.favorites
 if(d.s.opt.platform!=MusicPlatform.NETEASE && p.kind in setOf("首页","搜索","发现","我喜欢","歌单","最近播放","每日推荐","猜你喜欢","平台详情","私人漫游","场景电台","排行榜","收藏的合集","推荐歌单")){
  key(d.s.opt.platform){PlatformPage(d,p,frame)}
  return
 }
 if(p.kind=="歌词显示"){
  Row(Modifier.fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(16.dp)){
   Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(12.dp)){
    LyricPreview(s,Modifier.fillMaxWidth().weight(1f))
    Entry("歌词字体",s.opt.songFont.fontTitle()){d.go("字体设置")}
    if(s.biliVideo)Entry("哔哩哔哩 AI 字幕","重新加载"){s.current?.let{s.auto.request(it,true)}} else Flag(s,autoLabel)
    if(s.current!=null&&!s.biliVideo)Entry("导入同步歌词"){s.choose(frame,true)}
   }
   EdgeColumn(Modifier.weight(1.08f).fillMaxHeight()){
    item{SettingsGroup{Column(Modifier.padding(16.dp)){LyricControls(s,false)}}}
   }
  }
  return
 }
 if(p.kind==THIRD_PARTY){
  if(d.page==p)ThirdPartyAccounts(d){Login(d)}
  return
 }
 if(p.kind=="网易云登录"){
  if(d.community.accounts.state.collectAsState().value.account==null){LaunchedEffect(Unit){d.go("流声账号")};return}
  if(d.page==p)Box(Modifier.fillMaxSize()){
   RoundIconButton({d.back()}){Icon(MusicIcons.Back,"返回",Modifier.size(20.dp),tint=white)}
   Login(d)
  }
  return
 }
 if(p.kind=="搜索"||p.kind=="音乐云盘"){CatalogDesktop(d,p);return}
 if(p.kind=="曲风"){MusicStyleScreen(d,p.id);return}
 if(p.kind=="歌手"){ArtistScreen(d,p);return}
 if(p.kind in listOf("用户广场","用户主页","更换头像","更换横幅","编辑资料","头像挂件","作者帖子","流声账号","用户帖子","Chat","我的帖子","评论黑名单")){if(d.page==p)CommunityPage(d,p.kind);return}
 if(p.kind=="我的"){NativeMeScreen(d);return}
 val history=d.recent.toList()
 LaunchedEffect(api,retry,api.library.revision,if(p.kind=="本机收藏")favorites else null,if(p.kind=="最近播放")history else null){
  loading=true;error=false
  try{
   if(p.kind in listOf("歌单","歌单详情")&&account!=null){
    try{playlists=api.library.playlists(true)}catch(e:CancellationException){throw e}catch(_:Exception){error=true}
   }

   if(p.kind=="歌单详情")meta=api.call("playlist/detail","id" to p.id.toString()).obj("playlist")
   if(p.kind=="专辑")meta=api.call("album","id" to p.id.toString())
   val data=meta
   songs=withContext(Dispatchers.IO){when(p.kind){
    "云端最近播放"->api.gateway.recent(100).tracks()
    "歌单详情"->api.playlistTracks(data)
    "网易云喜欢"->api.library.likedPlaylist()
    "专辑"->data.tracks()
    "私人漫游"->api.radio()

    "本机收藏"->api.details(favorites.toList().reversed())
    "最近播放","首页"->api.details(history.mapNotNull{it.removePrefix("ncm:").toLongOrNull()}.take(if(p.kind=="首页")10 else 100))
    else->emptyList()
   }}
  }catch(e:Exception){if(isActive)error=true}finally{if(isActive)loading=false}
 }
 val rows=when(p.kind){"每日推荐"->d.daily;"猜你喜欢"->d.forYou.ifEmpty{d.daily};"播放队列"->d.songs;else->songs}
 val tracks=s.items.filter{!it.online&&when(p.kind){"本机收藏"->it.file.stable() in s.liked;"最近播放"->it.file.stable() in history;else->true}}
 if(p.kind=="歌单"){PlaylistIndexBody(d,playlists,loading,error){retry++};return}
 if(p.kind in widePages){
  val all=remember(rows,tracks,history,p){when(p.kind){
   "最近播放"->history.mapNotNull{k->rows.find{"ncm:"+it.id==k}?:tracks.find{it.file.stable()==k}?.song}
   "本机收藏","本地音乐"->rows+tracks.map{it.song}
   else->rows
  }}
  val name=if(p.kind=="网易云喜欢")"我喜欢的音乐" else meta.v("name").ifBlank{p.name}
  val origin=meta.obj("creator").v("nickname").ifBlank{meta.v("artist")}.ifBlank{if(p.kind in listOf("本地音乐","本机收藏"))"这台电脑" else "网易云音乐"}
  val cover=meta.v("coverImgUrl").ifBlank{meta.v("pic")}
  PlaylistDetailBody(d,p,WideState(name,all,loading),cover,origin,meta.v("description"),playlists,error,{retry++},frame)
  return
 }
 val scroll=rememberLazyListState()
 Box(Modifier.fillMaxSize()){
 EdgeColumn(Modifier.fillMaxSize().padding(end=10.dp),state=scroll,verticalArrangement=Arrangement.spacedBy(if(p.kind=="首页")14.dp else 0.dp),contentPadding=PaddingValues(bottom=if(p.kind in listOf("首页","发现"))114.dp else 36.dp)){
  if(p.kind !in preferencePages&&p.kind!="首页"&&p.kind!="设置"&&p.kind!="发现")item{
   Row(Modifier.fillMaxWidth().padding(vertical=14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
    if(d.stack.size>1)RoundIconButton({d.back()}){Icon(MusicIcons.Back,"返回",Modifier.size(20.dp),tint=white)}
    Label(when(p.kind){"搜索"->"搜索 · "+p.name;"本机收藏"->"我喜欢 · 本机";else->""},27,white,bold,Modifier.weight(1f))
    if(p.kind=="本地音乐"){TabletButton("导入文件夹"){s.choose(frame,folder=true)};TabletButton("导入歌曲或 ZIP",true){s.choose(frame)}}
    if(account!=null&&p.kind=="歌单")TabletButton("创建歌单"){d.edit=CloudEdit("创建歌单",p)}
    if(account!=null&&p.kind=="歌单详情"&&!error&&!loading)PlaylistOptions(d,p,playlists)
    if(p.kind=="私人漫游")TabletButton("换一批"){retry++}
    if(p.kind=="本机收藏"&&account!=null)TabletButton("网易云喜欢"){d.go("网易云喜欢")}
    if(rows.isNotEmpty()&&p.kind!="最近播放"){Label("${rows.size} 首",13,secondary);TabletButton("播放全部",true){d.play(rows,0)}}
   }
  }
  when(p.kind){
   "首页","发现"->{
    if(p.kind=="首页")item{Box(Modifier.padding(start=LocalRailInset.current)){Hero(d,songsError)}}
    else {item{Box(Modifier.padding(start=LocalRailInset.current)){DiscoverMusicPage(d)}};item{Box(Modifier.padding(start=LocalRailInset.current)){StyleCatalog(d)}}}
    if(p.kind=="发现"&&d.daily.isNotEmpty())item{
     Strip("猜你喜欢"){d.go("猜你喜欢")}
    }
    if(p.kind=="发现"&&d.daily.isNotEmpty())item{
     val daily=d.forYou.ifEmpty{d.daily}
     EdgeRow(contentPadding=PaddingValues(start=LocalRailInset.current),horizontalArrangement=Arrangement.spacedBy(12.dp)){itemsIndexed(daily.take(16)){i,t->CardItem(t.name,t.pic,t.artists){d.play(daily,i)}}}
    }
    item{
     Strip("每日推荐歌单"){d.go("歌单")}
    }
    item{
     Cards(d,d.cards)
     if(cardsError!=null||songsError!=null)Column(Modifier.padding(start=LocalRailInset.current),verticalArrangement=Arrangement.spacedBy(8.dp)){
      cardsError?.let{Label(it,13,secondary)}
      GlassActionButton("重新加载推荐",{d.refresh++},fillWidth=false)
     }
    }
    if(history.isNotEmpty())item{
     Strip("最近播放"){d.go("最近播放")}
     EdgeRow(contentPadding=PaddingValues(start=LocalRailInset.current),horizontalArrangement=Arrangement.spacedBy(12.dp)){
      items(history.take(10)){k->
       val local=tracks.find{it.file.stable()==k}
       if(local!=null)Column(Modifier.width(tileWidth.current).clip(RoundedCornerShape(14.dp)).tap(local.song.name){s.select(s.items.indexOf(local))}){
        Cover(local,Modifier.size(tileWidth.current),14);Label(local.song.name,13,m=Modifier.padding(top=7.dp))
       }else songs.find{"ncm:"+it.id==k}?.let{song->CardItem(song.name,song.pic){d.play(songs,songs.indexOf(song))}}
      }
     }
    }
   }
   "听歌识曲","一起听"->item{SettingsGroup{SettingsPreference(p.name,if(p.kind=="一起听")"需要流声账号，Windows 版暂未接入" else "Windows 版暂未接入音频指纹识别")}}

   "设置"->item{SettingsScreen(d)}
   "空间管理","打开音乐链接","桌面悬浮歌词","流声服务器","音频输出","关于","开发者选项"->item{ExtraSettings(d,p.kind)}

   "音效"->item{SettingsGroup{Column(Modifier.padding(20.dp)){EqualizerPage(s)}}}
   "字体设置"->item{SettingsGroup{Column(Modifier.height(440.dp).padding(16.dp)){FontPanel(s,frame)}}}
   "外观"->item{SettingsGroup{
    Flag(s,"浅色模式")
    Column(Modifier.padding(16.dp)){WeightControl(s,"界面字重");WeightControl(s,"歌词字重")}
    SettingsPreference("歌词显示","预览字号、行距与逐字动画",onClick={d.go("歌词显示")})
    SettingsPreference("字体设置",onClick={d.go("字体设置")})
    listOf("静态背景","关闭液态玻璃","停用动态封面").forEach{Flag(s,it)}
   }}
   "音源与网络"->item{SettingsGroup{
    PlatformSettings(d)
    DesktopSources(d,frame)
    QualitySetting(s)
    Flag(s,"关闭下一首预载")
    Flag(s,autoLabel)
   }}
  }
  if(loading)item{CircularProgressIndicator(Modifier.padding(14.dp).size(22.dp),strokeWidth=2.dp)}
  if(error)item{TabletButton("加载失败，点击重试"){retry++}}
 }
 VerticalScrollbar(rememberScrollbarAdapter(scroll),Modifier.align(Alignment.CenterEnd).fillMaxHeight())
 }
}
@Composable private fun LocalRow(s:Library,t:Track){
 SongRow(t.song.name,t.song.artists,false,{s.select(s.items.indexOf(t))},{Cover(t,Modifier.size(52.dp),8)}){close->
  RoundedMenuItem({close();s.heart(t)}){Label(if(t.file.stable() in s.liked)"取消本机收藏" else "收藏到本机")}
 }
}


@Composable private fun TransportProgress(s:Library,t:Track?,opening:CloudSong?){
    if(opening!=null)Box(Modifier.height(24.dp),contentAlignment=Alignment.Center){LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp),color=secondary)}else Row(Modifier.height(24.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
     var drag by remember(t){mutableStateOf<Float?>(null)}
     Label(time(drag?.let{it*s.dur}?:s.pos),11,secondary)
     Box(Modifier.weight(1f)){
      PlayerSeekBar(drag?:if(s.dur>0)(s.pos/s.dur).toFloat()else 0f,s.dur>0,{drag=it},{s.seek(it*s.dur);drag=null},{drag=null},durationMs=(s.dur*1000).toLong(),tint=white)
     }
     Label(time(s.dur),11,secondary)
    }
}
