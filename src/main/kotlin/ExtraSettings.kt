import io.github.currencortex.music.core.links.*
import io.github.currencortex.music.ui.theme.face
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.Text
import io.github.currencortex.music.core.network.*
import java.io.File
import kotlinx.coroutines.*

@Composable fun ApplicationScope.FloatingLyrics(s:Library){
 Window({s.opt.flags["桌面悬浮歌词"]=false;s.store()},title="桌面歌词",alwaysOnTop=true,
  state=rememberWindowState(position=WindowPosition(Alignment.BottomCenter),width=760.dp,height=148.dp)){
  val font=remember(s.opt.appFont){face(s.opt.appFont)}
  val line=s.lyrics.lastOrNull{it.startTimeMs<=s.pos*1000+s.lyricOffset}
  val size=s.opt.scores["悬浮字号"]?:26f
  Column(Modifier.fillMaxSize().background(Color(0xff191923)),verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally){
   Text(line?.text?:s.current?.song?.name.orEmpty(),fontFamily=font,fontSize=size.sp,color=white,maxLines=2)
   if(!line?.translation.isNullOrBlank()&&s.opt.on("翻译"))Text(line!!.translation,fontFamily=font,fontSize=(size*.65f).sp,color=secondary)
  }
 }
}
private const val repo="https://github.com/bileizhen/CurrentMusicX"
fun TabletModel.openExternal(target:String){
 try{ProcessBuilder("/usr/bin/open",target).start()}catch(_:Exception){s.info("打开失败")}
}
fun TabletModel.diagnostic()=listOf("CurrentMusic Mac 1.6.23","macOS "+System.getProperty("os.version"),"JVM "+System.getProperty("java.version"),
 "playing="+s.playing,"queue="+s.items.size,"lyrics="+s.lyrics.size,"mv="+s.mv,"quality="+s.opt.quality.value,"EQ="+s.opt.eq.enabled,
 "preload="+!s.opt.on("关闭下一首预载")).joinToString("\n")
fun TabletModel.exportLog(){
 val dialog=java.awt.FileDialog(null as java.awt.Frame?,"导出诊断摘要",java.awt.FileDialog.SAVE)
 try{
  dialog.file="CurrentMusic-diagnostics.txt";dialog.isVisible=true
  val name=dialog.file?:return
  File(dialog.directory,name).writeText(diagnostic());s.info("已导出诊断摘要")
 }catch(_:Exception){s.info("保存失败")}finally{dialog.dispose()}
}
@Composable fun ExtraSettings(d:TabletModel,kind:String){
 val s=d.s
 Column(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
  when(kind){
   "打开音乐链接"->LinkSettings(d)
   "桌面悬浮歌词"->{
    Flag(s,"桌面悬浮歌词")
    if("悬浮字号" !in s.opt.scores)LaunchedEffect(Unit){s.opt.scores["悬浮字号"]=26f}
    else Adjust(s,"悬浮字号",16f,42f)
    Flag(s,"翻译")
    Entry("歌词字体与软件字体"){d.player();s.panel="字体设置"}
   }
   "流声服务器"->{
    val status=remember{mutableStateMapOf<String,String>()}
    var revision by remember{mutableIntStateOf(0)}
    LaunchedEffect(revision){
     val probe=CurrentMusicServerProbe()
     CurrentMusicServer.presets.forEach{node->launch{
      status[node.name]="检测中…"
      val health=probe.check(node.url!!)
      status[node.name]=health.latencyMs?.let{"$it ms"}?:"暂不可用"
     }}
    }
    Label("匿名连通性检测 · 社区账号使用官方主站")
    CurrentMusicServer.presets.forEach{node->Label(node.label+"    "+status[node.name].orEmpty())}
    TabletButton("重新检测"){revision++}
   }
   "空间管理"->StorageScreen(d)
   "音频输出"->{
    var refresh by remember{mutableIntStateOf(0)}
    val devices by produceState("正在读取输出设备…",refresh){
     value=withContext(Dispatchers.IO){runCatching{
      val proc=ProcessBuilder("/usr/sbin/system_profiler","SPAudioDataType","-json").start()
      val json=kotlinx.serialization.json.Json.parseToJsonElement(proc.inputStream.bufferedReader().readText()) as kotlinx.serialization.json.JsonObject
      json.rows("SPAudioDataType").flatMap{it.rows("_items")}.filter{it.v("coreaudio_device_output").isNotBlank()||it.v("coreaudio_default_audio_output_device")=="spaudio_yes"}.joinToString("\n"){dev->
       (if(dev.v("coreaudio_default_audio_output_device")=="spaudio_yes")"当前 · " else "")+dev.v("_name")+"   "+dev.v("coreaudio_device_srate")+" Hz"
      }.ifEmpty{"跟随系统输出"}
     }.getOrDefault("跟随系统输出")}
    }
    Text(devices,color=white)
    TabletButton("刷新设备"){refresh++}
    Entry("更改默认输出设备"){d.openExternal("x-apple.systempreferences:com.apple.Sound-Settings.extension")}
    Entry("音频 MIDI 设置"){d.openExternal("/System/Applications/Utilities/Audio MIDI Setup.app")}
   }
   "关于"->{
    Credits(d)
    Label("CurrentMusic  ·  macOS 1.6.23",22,white,bold)
    Label("基于 CurrentMusicX 1.3.8 · d9bd105e")
    Entry("项目主页"){d.openExternal(repo)}
    Entry("查看上游发行版本"){d.openExternal(repo+"/releases")}
    Entry("开源许可"){d.openExternal(File(home,"LICENSE").absolutePath)}
    Entry("第三方声明"){d.openExternal(File(home,"THIRD_PARTY_NOTICES.md").absolutePath)}
   }
   "开发者选项"->{
    Text(d.diagnostic(),color=white)
    Entry("导出诊断摘要"){d.exportLog()}
    Entry("服务器连通性"){d.go("流声服务器")}
   }
  }
 }
}
@Composable private fun LinkSettings(d:TabletModel){
 var raw by remember{mutableStateOf("")}
 var busy by remember{mutableStateOf(false)}
 var status by remember{mutableStateOf("")}
 val scope=rememberCoroutineScope()
 Label("粘贴网易云或流声分享链接")
 Field("https://…",raw){raw=it}
 TabletButton(if(busy)"解析中…" else "打开",true){
  if(!busy)scope.launch{
   busy=true
   try{
    val input=MusicWebLink.findCopiedSong(raw)?:raw.trim()
    val parsed=MusicWebLink.parse(input)
    val link=if(parsed is MusicWebLink.ShortLink&&parsed.url.host=="163cn.tv")MusicWebLinkResolver().resolve(input) else parsed
    when(link){
     is MusicWebLink.Home->d.go("首页")
     is MusicWebLink.Post->d.route(Page("用户帖子","用户帖子",link.id))
     is MusicWebLink.Song->{
      val songs=withContext(Dispatchers.IO){d.api.details(listOf(link.id))}
      if(songs.isNotEmpty())d.play(songs,0) else status="未找到歌曲"
     }
     is MusicWebLink.Page->{
      val parts=link.route.split("/")
      val id=parts.last().toLong()
      when(parts[1]){
       "artist"->d.route(Page("歌手","歌手",id))
       "album"->d.route(Page("专辑","专辑",id))
       "ncmplaylist"->d.route(Page("歌单详情","歌单详情",id))
       "mv"->d.openVideo(id)
       else->status="暂不支持该页面"
      }
     }
     else->status="请提供网易云音乐或流声帖子链接"
    }
   }catch(e:CancellationException){throw e}catch(_:Exception){status="链接解析失败，请检查后重试"}finally{busy=false}
  }
 }
 Label(status)
}
