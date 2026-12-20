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

@Composable fun Pill(text:String,selected:Boolean=false,action:()->Unit){
 ElasticPress{Label(text,13,if(selected&&LocalDesktopLight.current)Color.White else if(selected)Color(0xff202129) else white,FontWeight.Medium,Modifier.clip(CircleShape).background(if(selected)white else white.copy(.11f)).tap(text,action).padding(horizontal=13.dp,vertical=8.dp))}
}
@Composable fun Entry(text:String,value:String="›",action:()->Unit){
 Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).tap(text,action).padding(horizontal=12.dp,vertical=13.dp),verticalAlignment=Alignment.CenterVertically){
  Label(text,15,m=Modifier.weight(1f));Label(value,14,secondary)
 }
}
@Composable fun Group(title:String){
 Label(title,12,secondary,bold,Modifier.padding(start=12.dp,top=12.dp,bottom=5.dp))
}
@Composable fun Flag(s:Library,text:String){
 val on=s.opt.on(text)
 fun toggle(){if(text==autoLabel)s.auto.switch(!on) else{s.opt.flags[text]=!on;s.store()}}
 Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).tap(text){toggle()}.padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically){
  Label(text,m=Modifier.weight(1f));GlassSwitch(on,{toggle()})
 }
}
@Composable fun Adjust(s:Library,k:String,min:Float,max:Float){
 val x=s.opt.num(k)
 Column(Modifier.fillMaxWidth().padding(12.dp)){
  Row{Label(k,m=Modifier.weight(1f));Label("%.2f".format(x),13,secondary)}
  Seek((x-min)/(max-min),{s.store()}){s.opt.scores[k]=min+it*(max-min)}
 }
}
@Composable fun ColumnScope.SourcePage(s:Library,comments:Boolean){
 if(!comments&&s.biliVideo){
  Entry("重新加载 AI 字幕"){s.current?.let{s.auto.request(it,true)}}
  return
 }
 val native=s.current?.song?.takeIf{it.alternate}?.let{it.copy(id= -it.id)}
 if(comments&&native!=null){
  key(native.musicSource,native.id,s.desk.api){DesktopComments(s,native.id,native)}
  return
 }
 var provider by remember(s.key){mutableStateOf(if(comments)MusicPlatform.NETEASE else native?.platform()?:MusicPlatform.NETEASE)}
 if(!comments){
  MusicPlatform.entries.chunked(3).forEach{group->
   Row(Modifier.padding(bottom=6.dp),horizontalArrangement=Arrangement.spacedBy(5.dp)){
    group.forEach{v->Pill(v.label,provider==v){provider=v}}
   }
  }
 }
 key(provider,s.key){
 MatchResults(s,comments,provider)
 }
}
@Composable private fun ColumnScope.MatchResults(s:Library,comments:Boolean,provider:MusicPlatform){
 var choices by remember{mutableStateOf(emptyMap<Long,CloudSong>())}
 val id=s.opt.links[s.key]
 val scope=rememberCoroutineScope()
 var q by remember{mutableStateOf("")}
 var hits by remember{mutableStateOf(emptyList<Hit>())}
 var status by remember{mutableStateOf("")}
 var busy by remember{mutableStateOf(false)}
 fun run(action:suspend ()->Unit){
  if(busy)return
  busy=true;status="正在加载…"
  scope.launch{
   try{action()}catch(e:CancellationException){throw e}catch(e:Exception){status="请求失败，请稍后重试"}finally{busy=false}
  }
 }
 if(comments&&id!=null){
  key(id,s.desk.api){DesktopComments(s,id)}
 }else{
  fun find(){
   val term=q.trim()
   if(term.isNotBlank())run{
    if(provider==MusicPlatform.NETEASE)hits=withContext(Dispatchers.IO){Ncm.search(term)}
    else{
     choices=withContext(Dispatchers.IO){s.desk.platforms.findSongs(provider,term)}.associateBy{it.id}
     hits=choices.values.map{Hit(it.id,it.name,it.artists,it.album,it.durationMs.toDouble())}
    }
    status=if(hits.isEmpty())"没有匹配结果" else ""
   }
  }
  Row(verticalAlignment=Alignment.CenterVertically){
   BasicTextField(q,{q=it.take(120)},Modifier.weight(1f).clip(CircleShape).background(white.copy(.09f)).padding(10.dp).onPreviewKeyEvent{if(it.key==Key.Enter&&it.type==KeyEventType.KeyDown){find();true}else false},singleLine=true,textStyle=TextStyle(fontFamily=LocalAppFont.current,color=white,fontSize=14.sp),cursorBrush=SolidColor(white),decorationBox={f->Box{if(q.isEmpty())Label("搜索${provider.label}歌曲、歌手",13,secondary);f()}})
   Spacer(Modifier.width(6.dp));Pill("搜索"){find()}
  }
  if(s.current!=null)Entry("填入本曲歌名","＋"){q=s.current!!.song.name}
  if(id!=null)Entry("解除在线关联","$id"){s.opt.links.remove(s.key);s.store()}
  if(status.isNotEmpty())Group(status)
  EdgeColumn(Modifier.weight(1f)){
   items(hits){h->
    Row(Modifier.padding(top=14.dp)){Label(h.title,15,white,bold,Modifier.weight(1f));Label(time(h.ms/1000),12,secondary)}
    Label(h.artist+" · "+h.album,12,secondary,m=Modifier.padding(vertical=6.dp))
    Row(Modifier.padding(bottom=12.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){
     if(s.current!=null){
      Pill("匹配歌词",provider==MusicPlatform.NETEASE&&id==h.id){
       val target=s.key
       run{
        val file=withContext(Dispatchers.IO){choices[h.id]?.let{s.desk.platforms.lyricFile(it)}?:Ncm.lyrics(h.id)}
        if(s.key==target){
         s.auto.cancel(target);s.overrides[target]=file.absolutePath;if(provider==MusicPlatform.NETEASE&&s.current?.song?.alternate!=true)s.opt.links[target]=h.id;s.opt.offsets.remove(target);s.loadLyrics();s.store();s.tab=2;s.panel="";s.info("已匹配"+s.timingLabel())
        }
       }
      }
      if(provider==MusicPlatform.NETEASE&&s.current?.song?.alternate!=true)Pill("关联评论"){s.opt.links[s.key]=h.id;s.store();s.panel="歌曲评论"}
     }
     if(provider==MusicPlatform.NETEASE)Pill("官网"){ProcessBuilder("/usr/bin/open",Ncm.link(h.id)).start()}
    }
    Divider(color=white.copy(.08f))
   }
  }
 }
}
@Composable fun ColumnScope.PosterPage(s:Library,frame:Frame){
 val t=s.current?:return
 val lines=remember(s.lyrics){s.lyrics.filter{it.text.isNotBlank()}}
 if(lines.isEmpty()){Entry("先添加歌词"){s.panel="歌词管理"};return}
 var paper by remember{mutableStateOf(false)}
 val selection=remember(lines){mutableStateListOf(lines.indexOfLast{it.startTimeMs<=s.pos*1000+s.lyricOffset}.coerceAtLeast(0))}
 val picked=selection.sorted().map{lines[it].text}
 val preview by produceState<Pair<java.awt.image.BufferedImage,ImageBitmap>?>(null,picked,paper){
  value=null
  value=withContext(Dispatchers.Default){val img=poster(t,picked,paper);img to bitmap(img)}
 }
 Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
  Pill("封面沉浸",!paper){paper=false};Pill("复古纸卡",paper){paper=true}
  Pill("保存"){
   val img=preview?.first?:return@Pill
   val dialog=java.awt.FileDialog(frame,"保存海报",java.awt.FileDialog.SAVE)
   dialog.file="歌词海报.png";dialog.isVisible=true;dialog.dispose()
   dialog.files.firstOrNull()?.let{file->
    if(!file.name.endsWith(".png",true)){s.info("请使用 .png 扩展名");return@let}
    s.scope.launch{val ok=withContext(Dispatchers.IO){runCatching{javax.imageio.ImageIO.write(img,"png",file)}.getOrDefault(false)};s.info(if(ok)"海报已保存" else "无法保存海报")}
   }
  }
 }
 Box(Modifier.fillMaxWidth().height(230.dp).padding(top=12.dp),contentAlignment=Alignment.Center){preview?.let{Image(it.second,"海报预览",Modifier.fillMaxHeight().clip(RoundedCornerShape(8.dp)))}}
 Group("选择 1 至 3 行歌词")
 EdgeColumn(Modifier.weight(1f),state=rememberLazyListState(selection.first())){
  itemsIndexed(lines){i,l->Entry(l.text,if(i in selection)"✓" else " "){if(i in selection){if(selection.size>1)selection.remove(i)}else if(selection.size<3)selection.add(i) else s.info("最多选三行")}}
 }
}
// CurrentMusic PlayerSheetTransition timings and alpha curves
@Composable fun PlayerPanel(s:Library,frame:Frame){
 val p by animateFloatAsState(if(s.panel.isEmpty())0f else 1f,if(s.panel.isEmpty())tween(360,easing=CubicBezierEasing(.3f,0f,.2f,1f)) else tween(420,easing=CubicBezierEasing(.2f,0f,0f,1f)))
 var page by remember{mutableStateOf("播放与歌词")}
 LaunchedEffect(s.panel){if(s.panel.isNotEmpty())page=s.panel}
 if(p<=0)return
 Box(Modifier.fillMaxSize().graphicsLayer{translationY=size.height*(1-p);alpha=(p/.14f).coerceIn(0f,1f)}.glassSurface(LocalGlassBackdrop.current,RoundedCornerShape(26.dp),menu=true).padding(20.dp)){
  Crossfade(page,Modifier.fillMaxSize().graphicsLayer{alpha=((p-.16f)/.6f).coerceIn(0f,1f)},tween(260,easing=LinearOutSlowInEasing)){name->
   Column(Modifier.fillMaxSize()){
    Row(Modifier.fillMaxWidth().padding(bottom=12.dp),verticalAlignment=Alignment.CenterVertically){
     if(name!="播放与歌词")Label("‹",30,white,m=Modifier.clip(CircleShape).tap("返回"){s.panel=if(name=="均衡器")"音效" else "播放与歌词"}.padding(end=16.dp))
     Label(name,22,white,bold,Modifier.weight(1f));Btn("close","关闭",17){s.panel=""}
    }
    val opt=s.opt
    val id=opt.links[s.key]
    key(s.key){
     when(name){
      "在线匹配","歌曲评论"->SourcePage(s,name=="歌曲评论")
      "音质"->QualityPage(s)
      "字体设置"->FontPanel(s,frame)
      "歌词海报"->PosterPage(s,frame)
      else->Column(Modifier.fillMaxSize().edgeScroll(rememberScrollState())){
       when(name){
        "播放与歌词"->{
         s.current?.takeIf{it.online}?.let{track->
          val original=s.desk.songs.firstOrNull{it.id== -track.song.id&&it.musicSource==track.song.musicSource}?:track.song.copy(id= -track.song.id,cover="")
          Entry(s.desk.downloads.label(original)){s.desk.downloads.start(original)}
          Entry("加入歌单",MusicPlatform.from(track.song.musicSource.name).label){s.desk.addToPlaylist(track.song.copy(id= -track.song.id,cover=""))}
         }
         Entry("播放设置","%.2f ×".format(opt.num("倍速"))){s.panel="播放设置"}
         Entry("定时关闭",if(s.finish)"本曲结束" else if(s.deadline>0)time(s.left.toDouble()) else "未开启"){s.panel="定时关闭"}
         Entry("沉浸模式"){s.panel="";s.tab=2;s.immersion=true}
         Divider(color=white.copy(.1f))
         Entry("字体设置",opt.appFont.fontTitle()){s.panel="字体设置"}
         Entry("歌词显示"){s.tab=2;s.panel="歌词显示"}
         Entry("歌词管理"){s.tab=2;s.panel="歌词管理"}
         Entry("歌词海报"){s.panel="歌词海报"}
         Divider(color=white.copy(.1f))
         if(!s.biliVideo)Entry("在线匹配","多平台"){s.panel="在线匹配"}
         Entry("音质",s.current?.audioLabel()?:"›"){s.panel="音质"}
         Entry("歌曲评论",if(id==null)"先关联歌曲" else "›"){s.panel="歌曲评论"}
         Entry("分享",if(id==null)"复制歌名与艺人" else "复制歌曲链接"){
          s.current?.let{copyText("《"+it.song.name+"》 · "+it.song.artists+(id?.let{" "+Ncm.link(it)}?:""));s.info("已复制")}
         }
         Entry("歌曲详情"){s.tab=3;s.panel=""}
        }
        "均衡器"->EqualizerPage(s)
        "音效"->{
         Entry("均衡器",when{!opt.eq.enabled->"未开启";!s.eqAvailable->"本曲不可用";else->opt.eq.preset.label}){s.panel="均衡器"}
         Group("音量   "+(s.volume*100).roundToInt()+"%")
         Row(verticalAlignment=Alignment.CenterVertically){
          Btn(if(s.volume>0)"volume" else "mute","静音"){s.volume=if(s.volume>0)0f else .65f;Audio.cmd(4,s.volume.toDouble());s.store()}
          Box(Modifier.weight(1f)){Seek(s.volume,{s.store()}){s.volume=it;Audio.cmd(4,it.toDouble())}}
         }
         Group("播放倍速")
         listOf(.5f,.75f,1f,1.25f,1.5f,1.75f,2f).forEach{v->Entry("$v ×",if(v==opt.num("倍速"))"✓" else ""){opt.scores["倍速"]=v;Audio.cmd(8,v.toDouble());s.store()}}
        }
        "播放设置"->{
         Flag(s,"系统媒体控制")
    Flag(s,"关闭窗口时后台运行")
         Entry("音效与倍速","%.2f ×".format(opt.num("倍速"))){s.panel="音效"}
         Entry("播放模式",s.mode.label){s.cycle()}
         Group("播放背景")
         Flag(s,"静态背景")
         if(s.mv||s.hasVideo())Entry("MV 背景",if(s.mv)"已开启" else "已关闭"){s.mv=!s.mv}
         Flag(s,"关闭液态玻璃")
         Flag(s,"停用动态封面")
         Entry("选择动态封面","MP4 / MOV"){s.pickMovie(frame)}
         Entry("恢复同名视频"){opt.movies.remove(s.key);s.store()}
        }
        "定时关闭"->{
         Group(if(s.finish)"等待本曲结束" else if(s.deadline>0)"剩余 "+time(s.left.toDouble()) else "选择暂停时间")
         Flag(s,"播完当前歌曲")
         listOf(5,10,15,30,45,60,90).forEach{v->Entry("$v 分钟"){s.timer(v)}}
         Entry("取消定时",""){s.timer(0)}
        }
        "歌词显示"->LyricControls(s)
        "歌词管理"->{
         val ms=opt.offsets[s.key]?:0
         Group("时间调整   %+.1f 秒".format(ms/1000.0))
         Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
          listOf("推迟" to -100,"重置" to 0,"提前" to 100).forEach{(k,v)->Pill(k){opt.offsets[s.key]=if(v==0)0 else (ms+v).coerceIn(-60000,60000);s.store()}}
         }
         if(s.biliVideo){
          Group(s.auto.state[s.key]?:s.lyricSource)
          Entry("重新加载 AI 字幕"){s.current?.let{s.auto.request(it,true)}}
         }else{
         Flag(s,autoLabel)
         Label("在线歌曲按原平台匹配，本地歌曲可手动选择平台",12,secondary)
         Group(s.auto.state[s.key]?:s.timingLabel())
         if(s.lyrics.isEmpty()&&opt.on(autoLabel))Entry("重新自动匹配"){s.current?.let{s.auto.request(it,true)}}
         Entry("导入同步歌词"){s.choose(frame,true)}
         Entry("在线匹配"){s.panel="在线匹配"}
         Entry("恢复同名文件"){s.auto.cancel(s.key);s.autoFiles.remove(s.key);s.overrides.remove(s.key);opt.offsets.remove(s.key);s.loadLyrics();s.store()}
         }
         if(s.lyrics.isNotEmpty())Entry("复制全部歌词"){copyText(s.lyrics.joinToString("\n"){it.text});s.info("已复制")}
        }
       }
      }
     }
    }
   }
  }
 }
}
@Composable fun ColumnScope.FontPanel(s:Library,frame:Frame){
 var song by remember{mutableStateOf(s.desk.visible&&s.desk.stack.dropLast(1).lastOrNull()?.kind=="歌词显示")}
 var filter by remember{mutableStateOf("")}
 var imports by remember{mutableStateOf(directory.listFiles().orEmpty().filter{it.isFile}.map{"file:"+it.name})}
 val active=if(song)s.opt.songFont else s.opt.appFont
 fun set(id:String){if(song)s.opt.songFont=id else s.opt.appFont=id;s.store()}
 Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
  Pill("软件字体",!song){song=false};Pill("歌词字体",song){song=true;s.tab=2}
  Pill("导入"){
   val picker=java.awt.FileDialog(frame,"导入 TTF 或 OTF 字体")
   picker.setFilenameFilter{_,f->f.substringAfterLast('.').lowercase() in setOf("otf","ttf")}
   picker.isVisible=true;picker.dispose()
   picker.files.firstOrNull()?.let{file->
    val target=song
    s.scope.launch{
     val id=withContext(Dispatchers.IO){runCatching{importFont(file)}.getOrNull()}
     if(id==null)s.info("无法读取字体") else{
      imports=imports+id
      if(target)s.opt.songFont=id else s.opt.appFont=id
      s.store()
     }
    }
   }
  }
 }
 val weightKey=if(song)"歌词字重" else "界面字重"
 WeightControl(s,weightKey)
 Text("流声音乐  風が吹く夜  Music",Modifier.padding(vertical=6.dp),fontWeight=FontWeight(s.opt.weightValue(weightKey)),fontFamily=if(song)LocalSongFont.current else LocalAppFont.current,fontSize=21.sp,color=white)
 val resolved=if(song)LocalSongFont.current else LocalAppFont.current
 val shown=if(active=="跟随软件字体")s.opt.appFont else active
 val missing=shown!="系统默认"&&resolved==FontFamily.Default
 Label(if(missing) active.fontTitle()+" 不可用，当前使用系统默认字体" else "当前 · "+active.fontTitle()+(if(active=="跟随软件字体")" · "+shown.fontTitle() else ""),13,secondary)
 BasicTextField(filter,{filter=it},Modifier.fillMaxWidth().padding(vertical=10.dp).clip(CircleShape).background(white.copy(.1f)).padding(10.dp),singleLine=true,textStyle=TextStyle(color=white,fontFamily=LocalAppFont.current),cursorBrush=SolidColor(white),decorationBox={inner->Box{if(filter.isEmpty())Label("搜索字体",13,secondary);inner()}})
 if(shown=="OPPO Sans")Label("此字体缺少部分日文假名，缺字由系统补齐",12,secondary)
 val rows=((if(song)listOf("跟随软件字体")else emptyList())+choices+imports+installed.map{"mac:"+it}).filter{it.fontTitle().contains(filter,true)}
 key(filter,song){EdgeColumn(Modifier.weight(1f)){
  items(rows){id->Entry(id.fontTitle(),if(id==active)"✓" else if(id.startsWith("mac:"))"Mac" else if(id.startsWith("file:"))"导入" else "内置"){set(id)}}
 }}
 Label("本软件使用 OPPO Sans 和霞鹜文楷",12,secondary)
}
