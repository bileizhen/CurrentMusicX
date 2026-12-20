import io.github.currencortex.music.data.song.ServerAudioSource
import kotlinx.coroutines.isActive
import androidx.compose.runtime.*
import io.github.currencortex.music.feature.lyrics.parser.*
import io.github.currencortex.music.feature.lyrics.ttml.TtmlParser
import io.github.currencortex.music.data.settings.*
import kotlinx.serialization.json.*
import java.io.File
import java.util.Properties
val lyricTypes=listOf("ttml","yrc","lrc","json")
fun File.sidecar()=lyricTypes.flatMap{listOf(it,it.uppercase())}.map{resolveSibling("$nameWithoutExtension.$it")}.firstOrNull{it.isFile}?:resolveSibling("$nameWithoutExtension.lrc")
fun parseLyrics(f:File)=runCatching{
 require(f.isFile&&f.length() in 1..2097152)
 val text=f.readText().removePrefix("\uFEFF")
 when(f.extension.lowercase()){
  "lyrics"->Json.decodeFromString(io.github.currencortex.music.feature.lyrics.model.LyricsDocument.serializer(),text)
  "json"->LyricsParser.parse(Json.parseToJsonElement(text))
  "yrc"->LyricsParser.parse(buildJsonObject{put("yrc",text)})
  "ttml"->TtmlParser.parse(text)
  else->LrcParser.parse(text)
 }.lines
}.getOrDefault(emptyList())

class Options{
 var provider by mutableStateOf<AudioProvider?>(null)
 val serverSources=mutableStateMapOf<String,ServerAudioSource>()
 var platform by mutableStateOf(MusicPlatform.NETEASE)
 var quality by mutableStateOf(onlineLevels.first())
 var eq by mutableStateOf(EqualizerSettings())
 var appFont by mutableStateOf("系统默认")
 var songFont by mutableStateOf("跟随软件字体")
 var updateChannel by mutableStateOf(DesktopBuildInfo.current.defaultChannel)
 var updateChannelExplicit = false
 var updateSource by mutableStateOf(DesktopUpdateSource.GITHUB)
 var autoCheckUpdates by mutableStateOf(true)
 val ignoredUpdates = mutableStateMapOf<DesktopUpdateChannel, String>()
 val flags=mutableStateMapOf<String,Boolean>()
 val scores=mutableStateMapOf<String,Float>()
 val offsets=mutableStateMapOf<String,Int>()
 val movies=mutableStateMapOf<String,String>()
 val links=mutableStateMapOf<String,Long>()
 fun on(k:String)=flags[k]?: (k=="系统媒体控制"&&System.getProperty("os.name").startsWith("Mac")||k in setOf(autoLabel,"翻译","逐字动画","歌词辉光","逐字上提","模糊","错落滚动","加粗"))
 fun num(k:String)=scores[k]?:when(k){"歌词字重"->500f;"界面字重"->400f;"字号"->30f;"行间距"->.65f;"行高"->1.2f;else->1f}
 fun display()=LyricsDisplayOptions(on("居中"),on("模糊"),on("错落滚动"),AppleMusicLyricsOptions(num("行间距"),num("行高"),num("动画速度"),num("高光强度"),num("模糊强度")).normalized(),scores["特效"]?.toInt()?:0,fontWeight=num("歌词字重").toInt(),glow=on("歌词辉光"),wordLift=on("逐字上提"))
 fun save(p:Properties){
  provider?.let{p["audioProvider"]=it.name}
  serverSources.forEach{(k,v)->p["serverSource.$k"]=Json.encodeToString(ServerAudioSource.serializer(),v)}
  p["musicPlatform"]=platform.name
  p["equalizer.enabled"]=eq.enabled.toString()
  p["equalizer.preset"]=eq.preset.name
  eq.gains.forEachIndexed{i,g->p["equalizer.$i"]=g.toString()}
  p["quality"]=quality.value
  p["appFont"]=appFont;p["songFont"]=songFont;p["explicitSongFont"]="1"
  if(updateChannelExplicit)p["update.channel"]=updateChannel.name
  p["update.source"]=updateSource.name
  p["update.autoCheck"]=autoCheckUpdates.toString()
  ignoredUpdates.forEach{(k,v)->if(v.isNotBlank())p["update.ignored.${k.name}"]=v}
  flags.forEach{(k,v)->p["flag.$k"]=v.toString()}
  scores.forEach{(k,v)->p["num.$k"]=v.toString()}
 }
 fun load(p:Properties){
  provider=AudioProvider.entries.find{it.name==p.getProperty("audioProvider")}
  platform=MusicPlatform.from(p.getProperty("musicPlatform"))
  val preset=EqualizerPreset.entries.firstOrNull{it.name==p["equalizer.preset"]}?:EqualizerPreset.FLAT
  eq=EqualizerSettings(p.getProperty("equalizer.enabled").toBoolean(),preset,
   List(5){p.getProperty("equalizer.$it")?.toIntOrNull()?:0}).normalized()
  quality=onlineLevels.find{it.value==p.getProperty("quality")}?:onlineLevels.first()
  appFont=p.getProperty("appFont","系统默认");songFont=p.getProperty("songFont","跟随软件字体")
  if(songFont=="系统默认"&&p["explicitSongFont"]==null)songFont="跟随软件字体"
  val savedChannel=DesktopUpdateChannel.entries.find{it.name==p.getProperty("update.channel")}
  if(savedChannel!=null){updateChannel=savedChannel;updateChannelExplicit=true}
  else{updateChannel=DesktopBuildInfo.current.defaultChannel;updateChannelExplicit=false}
  updateSource=DesktopUpdateSource.entries.find{it.name==p.getProperty("update.source")}?:DesktopUpdateSource.GITHUB
  autoCheckUpdates=p.getProperty("update.autoCheck")?.toBooleanStrictOrNull()?:true
  ignoredUpdates.clear()
  for(k in p.stringPropertyNames()){
   if(k.startsWith("update.ignored.")){
    val ch=DesktopUpdateChannel.entries.find{it.name==k.removePrefix("update.ignored.")}
    val v=p.getProperty(k).orEmpty()
    if(ch!=null&&v.isNotBlank())ignoredUpdates[ch]=v
   }
   if(k.startsWith("serverSource."))runCatching{Json.decodeFromString(ServerAudioSource.serializer(),p.getProperty(k))}.getOrNull()?.takeIf{it.supported()}?.let{serverSources[k.removePrefix("serverSource.")]=it}
   if(k.startsWith("flag."))flags[k.drop(5)]=p.getProperty(k).toBoolean()
   if(k.startsWith("num."))p.getProperty(k).toFloatOrNull()?.takeIf{it.isFinite()}?.let{scores[k.drop(4)]=it}
  }
 }
}
fun Library.move(t:Track,to:Int){
 if(busy)return
 val i=items.indexOf(t)
 if(queue.move(i,to,queue.state.value.songs)){
  val anchor=items[to]
  items.add(to,items.removeAt(i))
  index=queue.state.value.index
  // Move the same occurrence relative to its neighbour in the full playlist.
  // Unbuffered songs must remain in the playlist even when absent from items.
  val order=desk.songs.toMutableList()
  fun locate(track:Track)=order.indexOfFirst{song->
   if(track.online)song.musicSource==track.song.musicSource&&song.id== -track.song.id
   else desk.localFor(song)==track
  }
  val from=locate(t)
  if(locate(anchor)>=0){
   val moved=if(from>=0)order.removeAt(from) else if(t.online)t.song.copy(id= -t.song.id,cover="") else t.song
   val at=locate(anchor)
   if(at>=0){
    order.add(at+if(i<to)1 else 0,moved)
    desk.songs=order
    desk.clearPreload()
   }
  }
  store()
 }
}
fun Library.timer(minutes:Int){
 finish=false
 deadline=if(minutes==0)0 else System.currentTimeMillis()+minutes*60000L
 left=minutes*60
 info(if(minutes==0)"已取消定时关闭" else "$minutes 分钟后停止播放")
}

suspend fun Library.systemControls(){
 var last:List<Any?>?=null
 var started=false
 var previous=0.0
 var timestamp=System.nanoTime()
 while(kotlinx.coroutines.currentCoroutineContext().isActive){
  val enabled=opt.on("系统媒体控制")
  if(playing&&enabled)started=true
  if(!enabled||current==null)started=false
  if(started){
   when(val action=Audio.remote()){
    1->if(!playing)toggle()
    2->if(playing)toggle()
    3->toggle()
    4->step(true)
    5->step(false)
    in 10..Int.MAX_VALUE->seek((action-10)/1000.0)
   }
   val rate=if(playing)opt.num("倍速").toDouble() else 0.0
   val stamp=listOf(key,rate,dur,current?.external)
   val now=System.nanoTime()
   if(last!=stamp||kotlin.math.abs(pos-previous-(now-timestamp)*rate/1e9)>.3){
    last=stamp;previous=pos;timestamp=now
    Audio.now(current?.song?.name,current?.song?.artists,pos,dur,rate,current?.external?.absolutePath)
   }
  }else if(last!=null){
   Audio.now(null,null,0.0,0.0,0.0);last=null
  }
  kotlinx.coroutines.delay(if(started)75 else 350)
 }
}
