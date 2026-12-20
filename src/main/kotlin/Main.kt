import androidx.compose.foundation.window.WindowDraggableArea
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

@Composable fun Label(s:String,n:Int=14,col:Color=white,weight:FontWeight=FontWeight.Normal,m:Modifier=Modifier){
 Text(s,m,color=col,fontSize=n.sp,fontWeight=FontWeight((weight.weight+LocalLabelWeight.current-400).coerceIn(100,900)),maxLines=1,overflow=TextOverflow.Ellipsis)
}
val bold=FontWeight.SemiBold
@Composable fun Cover(t:Track?,m:Modifier,r:Int){
 Box(m.clip(RoundedCornerShape(r.dp)).background(Color(0xff25406a)),contentAlignment=Alignment.Center){
  val art by produceState(t?.pic,t,r){
   value=t?.pic
   if(r>10&&t?.pic!=null)value=withContext(Dispatchers.IO){large(t)}?:t.pic
  }
  val visible=if(r>10)videoArt(t)?:art else art
  if(visible!=null)Image(visible,null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop,filterQuality=FilterQuality.High)
  else IconShape("music",30,Color.White.copy(.72f))
 }
}
@Composable fun Seek(x:Float,done:()->Unit={},set:(Float)->Unit){
 GlassSlider(x.coerceIn(0f,1f),set,Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand),onValueChangeFinished=done)
}
// PlayerIconButton: 48 dp hit area with independent selection and press animation.
@Composable fun Tool(icon:String,label:String,selected:Boolean=false,click:()->Unit){
 val source=remember{androidx.compose.foundation.interaction.MutableInteractionSource()}
 val pressed by source.collectIsPressedAsState()
 val scale by animateFloatAsState(if(pressed).88f else 1f,tween(if(pressed)90 else 140,easing=CubicBezierEasing(.2f,0f,0f,1f)))
 val opacity by animateFloatAsState(if(selected)1f else .65f,tween(160))
 Box(Modifier.size(48.dp).clip(CircleShape).pointerHoverIcon(PointerIcon.Hand).semantics{contentDescription=label}.pointerGlow().clickable(interactionSource=source,indication=LocalIndication.current,onClick=click),contentAlignment=Alignment.Center){
  Box(Modifier.size(24.dp).graphicsLayer{scaleX=scale;scaleY=scale}){
   Symbol(icon,(if(icon=="favorite_fill1")Color(0xffff647c) else white).copy(opacity))
  }
 }
}
@Composable fun Player(s:Library,frame:Frame){
 val t=s.current
 val opening=s.desk.opening
 // Keep the same animation key while the network track becomes a local playback file.
 val incoming=remember(opening){opening?.copy(id= -opening.id)}
 val display=incoming?:if(t!=null&&t.online&&t.pic==null){
  val remote=s.desk.songs.firstOrNull{it.musicSource==t.song.musicSource&&it.id== -t.song.id}
  if(remote!=null)t.song.copy(cover=remote.cover) else t.song
 }else t?.song
 val compactMode=rememberPlayerCoverMotion(display,true)
 BoxWithConstraints(Modifier.fillMaxSize()){
  val compact=maxHeight<580.dp
  val controlsReserve=if(compact)290.dp else 328.dp
  val coverSize=minOf(maxWidth*.82f,(maxHeight-controlsReserve).coerceAtLeast(132.dp),312.dp)
  Column(Modifier.fillMaxSize().padding(top=if(compact)8.dp else 14.dp,bottom=4.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(if(compact)10.dp else 14.dp,Alignment.CenterVertically)){
   val flight=LocalFlight.current
   CompositionLocalProvider(movieLibrary provides s,LocalTracks provides s.items){
    PlayerSongCover(display?.cover.orEmpty(),Modifier.size(coverSize).onGloballyPositioned{if(flight.progress>=.999f||flight.big.isEmpty)flight.big=it.boundsInRoot()}.graphicsLayer{alpha=if(flight.moving)0f else 1f},Modifier.playerCoverShadow(true).clip(RoundedCornerShape(5)),compactMode,cornerRadius=15.dp)
   }
   Column(Modifier.widthIn(max=420.dp).fillMaxWidth().padding(horizontal=8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
    Label(opening?.name?:t?.song?.name?:"还没有选择歌曲",if(compact)20 else 23,white,FontWeight.Bold)
    var menu by remember(t){mutableStateOf(false)}
    val ids=(opening?:t?.song)?.takeUnless{it.alternate}?.artistIds.orEmpty()
    Box{
     Label(opening?.artists?:t?.song?.artists?:"导入音乐，开始播放",if(compact)13 else 15,white.copy(.58f),m=if(ids.isEmpty())Modifier else Modifier.clip(RoundedCornerShape(6.dp)).tap("查看音乐人"){menu=true})
     DropdownMenu(menu,{menu=false}){
      ids.forEachIndexed{i,id->
       val artist=(opening?:t?.song)?.artists?.split(" / ")?.getOrNull(i)?:"音乐人"
       RoundedMenuItem({menu=false;s.desk.route(Page(artist,"歌手",id))}){Label(artist)}
      }
     }
    }
   }
   if(opening!=null){
    Column(Modifier.widthIn(max=420.dp).fillMaxWidth().height(162.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
     CircularProgressIndicator(Modifier.size(25.dp),color=white,strokeWidth=2.dp)
     Spacer(Modifier.height(10.dp));Label("正在缓冲音频…",14,secondary)
     TextButton({s.desk.cancel()}){Label("取消",14)}
    }
    return@Column
   }
   Column(Modifier.widthIn(max=420.dp).fillMaxWidth().padding(horizontal=8.dp)){
    PlayerProgress(s,t)
    PlayerVolume(s,Modifier.fillMaxWidth().height(32.dp))
    Row(Modifier.fillMaxWidth().padding(top=if(compact)6.dp else 12.dp),verticalAlignment=Alignment.CenterVertically){
     Tool(when(s.mode){PlaybackMode.ONE->"repeat_one";PlaybackMode.SHUFFLE->"shuffle";else->"repeat"},s.mode.label){s.cycle()}
     PlayerTransportButton("上一首",{s.step(false)},Modifier.weight(1f),t!=null,direction=-1,compact=compact)
     PlayerTransportButton(if(s.playing)"暂停" else "播放",{if(t!=null)s.toggle() else s.choose(frame)},Modifier.weight(1f),playing=s.playing,compact=compact)
     PlayerTransportButton("下一首",{s.step(true)},Modifier.weight(1f),t!=null,direction=1,compact=compact)
     Tool("queue_music","播放队列"){s.tab=0;s.search=""}
    }
   }
   PlayerFunctionBar(Modifier.widthIn(max=420.dp),actionCount=5,transportAligned=true){
    val liked=t?.let{s.isLiked(it)}==true
    Tool(if(liked)"favorite_fill1" else "favorite",if(liked)"取消喜欢" else "喜欢",liked){t?.let{s.heart(it)}}
    Box(Modifier.weight(1f),contentAlignment=Alignment.Center){Tool("chat_bubble","评论区"){s.panel="歌曲评论"}}
    Box(Modifier.weight(1f),contentAlignment=Alignment.Center){Tool("alarm","定时关闭",s.deadline>0||s.finish){s.panel="定时关闭"}}
    Box(Modifier.weight(1f),contentAlignment=Alignment.Center){Tool("graphic_eq","音效",s.opt.eq.enabled&&s.eqAvailable){s.panel="音效"}}
    Tool("more_horiz","播放与歌词设置"){s.panel="播放与歌词"}
   }
  }
 }
}
@Composable fun Details(s:Library,frame:Frame){
 val t=s.current?:return
 Column(Modifier.fillMaxSize().edgeScroll(rememberScrollState()).padding(26.dp),verticalArrangement=Arrangement.spacedBy(18.dp)){
  Label(t.song.name,28,white,bold)
  for((k,v) in listOf("艺人" to t.song.artists,"专辑" to t.song.album.ifBlank{"未知专辑"},"时长" to time(s.dur),"格式" to t.file.extension.uppercase(),"采样率" to "${Audio.cmd(9)/1000} kHz","声道" to Audio.cmd(10).toInt().toString(),"平均码率" to (if(s.dur>0)"≈ ${(t.file.length()*.008/s.dur).roundToInt()} kbps" else "未知"),"封面" to (t.external?.name?:if(t.pic!=null)"音频内嵌" else "未找到"),
   "歌词" to (s.auto.state[s.key]?:s.lyricSource),"文件" to t.file.name)){
   Row{Label(k,14,secondary,m=Modifier.width(74.dp));Label(v,15)}
  }
  TextButton({s.choose(frame,true)}){Label("选择同步歌词",15)}
  TextButton({s.add(listOf(t.file))}){Label("重新扫描封面和歌词",15)}
  TextButton({revealFile(t.file)}){Label("在资源管理器中显示",15)}
 }
}
@Composable fun Lyrics(s:Library,frame:Frame){
 val state=s.auto.state[s.key]
 val opening=s.desk.opening!=null
 val matching=when{
  opening->if(s.biliVideo)"正在加载 AI 字幕…" else if(s.opt.on(autoLabel))"正在匹配歌词…" else "正在缓冲音频…"
  state=="正在加载歌词…"||state=="正在加载 AI 字幕…"->state
  state=="正在匹配歌词…"||state=="等待匹配歌词"->"正在匹配歌词…"
  else->null
 }
 if(matching!=null&&(opening||s.lyrics.isEmpty())){
  Column(Modifier.fillMaxSize(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
   Text(matching,fontFamily=LocalAppFont.current,fontSize=18.sp,color=secondary)
  }
 }else if(s.lyrics.isEmpty()){
  Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally){
   IconShape("music",46,secondary);Spacer(Modifier.height(22.dp));Text(state?:if(s.biliVideo)"暂无字幕" else "暂无同步歌词",fontFamily=LocalAppFont.current,fontSize=18.sp,color=white,fontWeight=bold)
   if(s.biliVideo){
    Spacer(Modifier.height(12.dp))
    Pill("重新加载 AI 字幕"){s.current?.let{s.auto.request(it,true)}}
    return@Column
   }
   Spacer(Modifier.height(9.dp));Label("支持同名 LRC、YRC、TTML 和 JSON",14,secondary)
   Spacer(Modifier.height(22.dp))
   Pill("在线匹配"){s.desk.visible=false;s.immersion=false;s.panel="在线匹配"}
   if(s.current!=null)TextButton({s.choose(frame,true)}){Label("选择歌词文件",15,accent)}
  }
 }else{
  SyncedLyrics(s)
 }
}
@Composable fun MusicList(s:Library,frame:Frame){
 val rows=s.items.filter{(s.tab!=1||s.isLiked(it))&&listOf(it.song.name,it.song.artists,it.song.album).any{v->v.contains(s.search.trim(),true)}}
 val ls=rememberLazyListState()
 LaunchedEffect(s.search,s.tab){ls.scrollToItem(0)}
 LaunchedEffect(s.index){if(s.search.isEmpty()&&s.tab==0&&s.index>=0)ls.animateScrollToItem((s.index-2).coerceAtLeast(0))}
 if(rows.isEmpty())Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){
  Label(when{ s.busy->"正在读取音乐…";s.search.isNotBlank()->"没有匹配的歌曲";s.tab==1->"点按歌曲旁的爱心，收藏到这里";else->"拖入歌曲、文件夹或 ZIP 音乐包"},16,secondary)
 }else Box(Modifier.fillMaxSize()){
  EdgeColumn(Modifier.fillMaxSize().padding(end=10.dp),state=ls,verticalArrangement=Arrangement.spacedBy(4.dp)){
   items(rows,key={it.song.id}){t->
    val active=t==s.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if(active)white.copy(.14f) else Color.Transparent).tap("播放 "+t.song.name){if(active)s.toggle() else s.select(s.items.indexOf(t))}.padding(horizontal=10.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
     Box(contentAlignment=Alignment.Center){
      Cover(t,Modifier.size(40.dp),8)
      if(active&&s.playing)Canvas(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(.42f))){
       repeat(4){i->val h=size.height*(.08f+.09f*(1f+sin(i*1.6f+s.phase*4f))+.04f*s.energy)
        val x=size.width*(.35f+.1f*i);drawLine(Color.White,Offset(x,center.y-h),Offset(x,center.y+h),2.4.dp.toPx(),StrokeCap.Round)}
      }
     }
     Spacer(Modifier.width(10.dp))
     Column(Modifier.weight(1f)){
      Label(t.song.name,14,white.copy(if(active)1f else .88f),if(active)bold else FontWeight.Normal)
      Spacer(Modifier.height(2.dp))
      Label(listOf(t.song.artists,t.song.album).filter{it.isNotBlank()}.joinToString(" · "),12,white.copy(.48f))
     }
     val on=s.isLiked(t)
     Btn("heart","喜欢 "+t.song.name,17,if(on)Color(0xffff879a) else subtle,on){s.heart(t)}
     Label(time(t.song.durationMs/1000.0),13,secondary,m=Modifier.padding(horizontal=10.dp))
     var menu by remember{mutableStateOf(false)}
     Box{
      Btn("more","歌曲操作",19,secondary){menu=true}
      DropdownMenu(menu,{menu=false}){
       RoundedMenuItem({menu=false;s.select(s.items.indexOf(t));s.tab=2}){Label("播放并查看歌词")}
       RoundedMenuItem({menu=false;revealFile(t.file)}){Label("在资源管理器中显示")}
       val at=s.items.indexOf(t)
       if(at!=s.index&&s.mode==PlaybackMode.LIST)RoundedMenuItem({menu=false;s.move(t,if(at<s.index)s.index else s.index+1)}){Label("下一首播放")}
       if(at>0)RoundedMenuItem({menu=false;s.move(t,at-1)}){Label("上移")}
       if(at<s.items.lastIndex)RoundedMenuItem({menu=false;s.move(t,at+1)}){Label("下移")}
       RoundedMenuItem({menu=false;s.remove(t)}){Label("从资料库移除",14,Color(0xffff9297))}
      }
     }
    }
   }
  }
  VerticalScrollbar(rememberScrollbarAdapter(ls),Modifier.align(Alignment.CenterEnd).fillMaxHeight())
 }
}
@Composable fun MainView(s:Library,frame:ComposeWindow,focus:FocusRequester,caption:(@Composable ()->Unit)?=null){
 val manager=LocalFocusManager.current
 val ui=remember(s.opt.appFont){face(s.opt.appFont)}
 val lyric=if(s.opt.songFont=="跟随软件字体")ui else remember(s.opt.songFont){face(s.opt.songFont)}
 val backdrop=rememberGlassBackdrop()
 val flight=remember{CoverBounds()}
 LaunchedEffect(s.panel,s.immersion,s.tab){if(s.panel.isNotEmpty()||s.immersion||s.tab>=2)s.mini=false}
 val amount by animateFloatAsState(if(s.mini)0f else 1f,if(s.mini)tween(360,easing=CubicBezierEasing(.3f,0f,.2f,1f)) else tween(420,easing=CubicBezierEasing(.2f,0f,0f,1f)))
 SideEffect{flight.progress=amount}
 val light=s.desk.visible&&s.opt.on("浅色模式")
 CompositionLocalProvider(LocalDesktopLight provides light,LocalLabelWeight provides s.opt.num("界面字重").toInt(),LocalFlight provides flight,LocalGlassBackdrop provides backdrop,LocalLiquidGlassEnabled provides !s.opt.on("关闭液态玻璃"),LocalAppFont provides ui,LocalSongFont provides lyric){
 MaterialTheme(typography=Typography(defaultFontFamily=ui),colors=if(light)lightColors(primary=accent) else darkColors(surface=Color(0xff242833),primary=accent)){
  Box(Modifier.fillMaxSize().background(Color(0xff242438))){
   val modalSource=rememberGlassBackdrop()
   val adding=s.desk.visibleEdit?.action=="加入歌单"
   Box(Modifier.fillMaxSize().then(if(adding)Modifier.layerBackdrop(modalSource)else Modifier)){
   Box(Modifier.fillMaxSize().layerBackdrop(backdrop)){
   if(s.desk.visible)DeskBackground(s) else PlayerBackground(s)
   if(!s.desk.visible&&s.mv)PlayerMvBackdrop(s)
   }
   Crossfade(s.desk.visible,Modifier.fillMaxSize().padding(top=if(caption==null)0.dp else 36.dp),tween(300)){show->
   if(show)Tablet(s,frame) else Box(Modifier.fillMaxSize()){
   Crossfade(s.immersion,Modifier.fillMaxSize(),tween(360)){immersive->
   if(immersive){
    Column(Modifier.fillMaxSize().padding(horizontal=64.dp,vertical=24.dp)){
     Row(verticalAlignment=Alignment.CenterVertically){
      Cover(s.current,Modifier.size(46.dp),8);Spacer(Modifier.width(16.dp))
      Label(s.current?.song?.name.orEmpty(),18,white,bold,Modifier.weight(1f))
      Pill("退出沉浸"){s.immersion=false}
     }
     Box(Modifier.weight(1f).widthIn(max=820.dp).align(Alignment.CenterHorizontally)){Lyrics(s,frame)}
     Row(verticalAlignment=Alignment.CenterVertically){
      Pill(if(s.playing)"暂停" else "播放"){s.toggle()}
      Spacer(Modifier.width(20.dp))
      Box(Modifier.weight(1f)){Seek(if(s.dur>0)(s.pos/s.dur).toFloat() else 0f){s.seek(it*s.dur)}}
      Spacer(Modifier.width(20.dp));Pill("下一首"){s.step(true)}
      PlayerVolume(s,Modifier.width(195.dp))
     }
    }
   }else Column(Modifier.fillMaxSize().padding(horizontal=32.dp,vertical=14.dp)){
    Box(Modifier.fillMaxWidth().height(50.dp)){
     Row(Modifier.align(Alignment.CenterStart),verticalAlignment=Alignment.CenterVertically){
      if(caption==null&&!s.mini)Tool("keyboard_arrow_down","收起播放器"){s.collapse()}
      val available=remember(s.current,s.opt.movies[s.key],s.opt.on("停用动态封面")){s.hasVideo()}
      if(s.mv||available)Tool("mv",if(s.mv)"关闭 MV 背景" else "把 MV 当背景播放",s.mv){s.mv=!s.mv}
     }
     Box(Modifier.align(Alignment.Center)){
      WidePlayerRightTabBar(when(s.tab){2->0;3->2;else->1},s.items.size){
       s.tab=when(it){0->2;2->3;else->0};manager.clearFocus()
      }
     }
     Row(Modifier.align(Alignment.CenterEnd),verticalAlignment=Alignment.CenterVertically){
      if(s.left>0||s.finish)Pill(if(s.finish)"本曲结束" else time(s.left.toDouble())){s.panel="定时关闭"}
      Tool("share","分享歌曲"){
       s.current?.let{copyText("《"+it.song.name+"》 · "+it.song.artists+(s.opt.links[s.key]?.let{" "+Ncm.link(it)}?:""));s.info("已复制歌曲信息")}
      }
      Btn("search","搜索",19){s.tab=0;s.requestFocus++}
      Spacer(Modifier.width(12.dp))
      Row(Modifier.height(34.dp).glassSurface(backdrop,CircleShape).tap("导入音乐"){s.choose(frame)}.padding(horizontal=14.dp),verticalAlignment=Alignment.CenterVertically){
       IconShape("add",17);Spacer(Modifier.width(5.dp));Label(if(s.busy)"读取中" else "导入音乐",13)
      }
     }
    }
    Box(Modifier.fillMaxSize().padding(vertical=8.dp).padding(bottom=72.dp*(1-amount)),contentAlignment=Alignment.Center){
     Row(Modifier.widthIn(max=1380.dp).fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(36.dp*amount),verticalAlignment=Alignment.CenterVertically){
      if(amount>0f)Box(Modifier.weight(.45f*amount).fillMaxHeight().graphicsLayer{alpha=((amount-.16f)/.6f).coerceIn(0f,1f)}){androidx.compose.animation.AnimatedVisibility(s.panel.isEmpty(),enter=fadeIn(tween(320)),exit=fadeOut(tween(280))){Player(s,frame)};PlayerPanel(s,frame)}
      Box(Modifier.weight(1f-.45f*amount).fillMaxHeight().padding(vertical=20.dp)){
       Crossfade(if(s.tab==1)0 else s.tab,Modifier.fillMaxSize(),tween(260,easing=LinearOutSlowInEasing)){page->when(page){
        2->Lyrics(s,frame)
        3->Details(s,frame)
        else->Column(Modifier.fillMaxSize().clip(RoundedCornerShape(22.dp)).background(white.copy(.06f)).padding(horizontal=14.dp,vertical=12.dp)){
         Row(Modifier.fillMaxWidth().padding(bottom=8.dp),verticalAlignment=Alignment.CenterVertically){
          Label(if(s.tab==1)"队列中喜欢的歌曲 · "+s.items.count{s.isLiked(it)} else "播放队列 · ${s.index+1} / ${s.items.size}",13,white.copy(.68f),FontWeight.Medium,Modifier.weight(1f))
          Label(s.mode.label,12,white.copy(.82f),m=Modifier.clip(CircleShape).background(white.copy(.10f)).tap("切换播放模式"){s.cycle()}.padding(horizontal=10.dp,vertical=5.dp))
         }
         Row(Modifier.fillMaxWidth().padding(bottom=12.dp),verticalAlignment=Alignment.CenterVertically){
          Row(Modifier.weight(1f).height(34.dp).glassSurface(backdrop,CircleShape).padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically){
           IconShape("search",16,secondary);Spacer(Modifier.width(8.dp))
           BasicTextField(s.search,{s.search=it},Modifier.weight(1f).focusRequester(focus),singleLine=true,textStyle=TextStyle(fontFamily=LocalAppFont.current,color=white,fontSize=14.sp),cursorBrush=SolidColor(white),decorationBox={inner->Box{if(s.search.isEmpty())Label("搜索歌曲、艺人或专辑",13,secondary);inner()}})
           if(s.search.isNotEmpty())Btn("close","清空搜索",16,secondary,w=22){s.search="";manager.clearFocus()}
          }
          Spacer(Modifier.width(10.dp))
          Btn("heart","我喜欢",18,if(s.tab==1)Color(0xffff8390) else secondary,s.tab==1){s.tab=if(s.tab==1)0 else 1}
          Btn("folder","导入文件夹",18,secondary){s.choose(frame,folder=true)}
         }
         LaunchedEffect(s.requestFocus){if(s.requestFocus>0){focus.requestFocus();s.requestFocus=0}}
         MusicList(s,frame)
        }}
       }
      }
     }
    }
   }
   }
   if(amount<1f)MiniBar(s,frame,Modifier.align(Alignment.BottomCenter).padding(bottom=18.dp).widthIn(max=720.dp).fillMaxWidth().graphicsLayer{alpha=1f-amount})
   FlightLayer(s,flight)
   }}
   }
   caption?.invoke()
   val desk=s.desk
   LaunchedEffect(desk.api,desk.profile){
    if(desk.profile!=null)try{desk.api.library.likes()}catch(e:kotlinx.coroutines.CancellationException){throw e}
    catch(_:Exception){s.info("网易云红心加载失败，打开「我喜欢」可重试")}
   }
   desk.downloads.OptionsDialog()
   desk.visibleEdit?.let{edit->key(desk.api,edit){
    io.github.suqi8.coui.kmp.theme.COUITheme(colors=desktopColors()){CompositionLocalProvider(LocalGlassBackdrop provides modalSource){CloudDialog(desk,edit)}}
   }}
   if(s.notice.isNotEmpty())Label(s.notice,14,white,m=Modifier.align(Alignment.BottomCenter).padding(bottom=if(s.desk.visible)100.dp else 14.dp).background(Color(0xee252a34),CircleShape).padding(horizontal=18.dp,vertical=10.dp))
  }
 }
}
}
fun main(args:Array<String>)=application {
 val scope=rememberCoroutineScope()
 val s=remember{Library(scope)}
 var host by remember{mutableStateOf<Frame?>(null)}
 if(s.opt.on("桌面悬浮歌词"))FloatingLyrics(s)
 val focus=remember{FocusRequester()}
 val state=rememberWindowState(position=WindowPosition(Alignment.Center),width=1090.dp,height=760.dp)
 var shown by remember{mutableStateOf(true)}
 var frame by remember{mutableStateOf<java.awt.Window?>(null)}
 fun quit(){s.store();Audio.cmd(7);exitApplication()}
 val background=BackgroundWindow(s,{
  shown=true;state.isMinimized=false
  javax.swing.SwingUtilities.invokeLater{frame?.toFront();frame?.requestFocus()}
 },::quit)
 fun closePlayer(){if(background)shown=false else quit()}
 Window(visible=shown,undecorated=true,onCloseRequest={closePlayer()},state=state,title="流声音乐",onPreviewKeyEvent={e->
  if(s.desk.visibleEdit?.action=="加入歌单"){
   if(e.type==KeyEventType.KeyDown&&e.key==Key.Escape)s.desk.dismissPicker?.invoke()
   e.key==Key.Escape||e.isCtrlPressed||e.key==Key.Spacebar
  }else if(e.type==KeyEventType.KeyDown&&e.key==Key.Escape){when{ s.panel!=""->s.panel="";s.immersion->s.immersion=false;s.desk.visible->s.desk.back();else->s.collapse() };true}
  else if(e.type==KeyEventType.KeyDown&&e.isCtrlPressed)when(e.key){
   Key.O->{host?.let{s.choose(it)};true}
   Key.F->{if(!s.desk.visible){s.immersion=false;s.panel="";s.tab=0}else if(s.desk.page.kind !in listOf("首页","搜索"))s.desk.route(Page("搜索","搜索"));s.requestFocus++;true}
   Key.DirectionRight->{s.step(true);true}
   Key.DirectionLeft->{s.step(false);true}
   else->false
  }else false
 },onKeyEvent={e->if(e.type==KeyEventType.KeyDown&&e.key==Key.Spacebar&&!e.isCtrlPressed){s.toggle();true}else false}){
  val f=window
  SideEffect{frame=f}
  LaunchedEffect(Unit){
   host=f
   if(windows)launch{
    while(!f.isDisplayable)delay(20)
    applyWindowTheme(f)
   }
   f.iconImage=javax.imageio.ImageIO.read(File(home,"icon.png"))
   f.minimumSize=Dimension(880,685)
   f.background=java.awt.Color(15,16,17)
   f.dropTarget=object:DropTarget(){
    override fun drop(evt:DropTargetDropEvent){
     if(!evt.isDataFlavorSupported(DataFlavor.javaFileListFlavor)){evt.rejectDrop();return}
     evt.acceptDrop(DnDConstants.ACTION_COPY)
     val files=(evt.transferable.getTransferData(DataFlavor.javaFileListFlavor) as List<*>).filterIsInstance<File>()
     evt.dropComplete(true);s.add(files)
    }
   }
   if("--login" in args){s.desk.go("我的");s.desk.go("网易云登录")}
   launch(Dispatchers.IO){runCatching{Audio.prepare()}.onFailure{withContext(Dispatchers.Main){s.info("无法加载音频组件，请完整解压应用")}}}
   s.start()
   launch{s.desk.observeAccounts()}
   launch{runCatching{s.desk.community.profiles.loadScales()}}
   launch{s.systemControls()}
   launch{while(isActive){delay(3500);if(f.isActive)try{s.refreshCurrent()}catch(e:java.io.IOException){}}}
   while(isActive){delay(if(s.playing)25 else 90);s.tick()}
  }
  MainView(s,f,focus){
   fun maximize(){state.placement=if(state.placement==WindowPlacement.Maximized)WindowPlacement.Floating else WindowPlacement.Maximized}
   Row(Modifier.fillMaxWidth().height(36.dp).padding(horizontal=6.dp),verticalAlignment=Alignment.CenterVertically){
    if(!s.desk.visible&&!s.mini)Tool("keyboard_arrow_down","收起播放器"){s.collapse()}
    WindowDraggableArea(Modifier.weight(1f).fillMaxHeight()){
     Box(Modifier.fillMaxSize().pointerInput(Unit){
      // Observe presses without consuming the drag area's initial down.
      awaitPointerEventScope{
       var last=0L
       var origin=Offset.Zero
       while(true){
        val event=awaitPointerEvent(PointerEventPass.Initial)
        if(event.type==PointerEventType.Press&&event.buttons.isPrimaryPressed){
         val click=event.changes.first()
         if(click.uptimeMillis-last in 40..400&&(click.position-origin).getDistance()<8.dp.toPx()){
          maximize();last=0L
         }else{last=click.uptimeMillis;origin=click.position}
        }
       }
      }
     },contentAlignment=Alignment.CenterStart){
      if(s.desk.visible)Label("流声音乐",12,secondary,m=Modifier.padding(start=12.dp))
     }
    }
    @Composable fun windowButton(text:String,name:String,click:()->Unit){
     Box(Modifier.size(42.dp,30.dp).clip(CircleShape).tap(name,click),contentAlignment=Alignment.Center){Label(text,16)}
    }
    Row(Modifier.height(30.dp).glassSurface(LocalGlassBackdrop.current,CircleShape,dock=true,strength={.65f}),verticalAlignment=Alignment.CenterVertically){
    windowButton("⛶","切换全屏"){state.placement=if(state.placement==WindowPlacement.Fullscreen)WindowPlacement.Floating else WindowPlacement.Fullscreen}
    windowButton("−","最小化"){state.isMinimized=true}
    windowButton(if(state.placement==WindowPlacement.Maximized)"❐" else "□","最大化或还原"){maximize()}
    windowButton("×","关闭"){closePlayer()}
    }
   }
  }
 }
}


@Composable private fun PlayerProgress(s:Library,t:Track?){
    var drag by remember(t){mutableStateOf<Float?>(null)}
    val pos=drag?.let{it*s.dur}?:s.pos
    val ink by animateColorAsState(lerp(t?.tint?:accent,white,.25f),tween(600))
    key(t?.song?.id){
     PlayerSeekBar(drag?:if(s.dur>0)(s.pos/s.dur).toFloat() else 0f,s.dur>0,{drag=it},{s.seek(it*s.dur);drag=null},{drag=null},durationMs=(s.dur*1000).toLong(),tint=ink)
    }
    Box(Modifier.fillMaxWidth()){
     Label(time(pos),11,white.copy(.48f),m=Modifier.align(Alignment.CenterStart))
     QualityBadge(s,Modifier.align(Alignment.Center))
     Label("−"+time((s.dur-pos).coerceAtLeast(0.0)),11,white.copy(.48f),m=Modifier.align(Alignment.CenterEnd))
    }
}
