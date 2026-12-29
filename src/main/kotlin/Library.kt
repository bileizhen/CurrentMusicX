import androidx.compose.runtime.*
import androidx.compose.ui.graphics.*
import io.github.currencortex.music.core.media.*
import io.github.currencortex.music.data.song.*
import io.github.currencortex.music.feature.lyrics.parser.LrcParser
import io.github.currencortex.music.feature.lyrics.model.LyricLine
import java.io.*
import java.util.*
import java.awt.FileDialog
import java.awt.Frame
import java.nio.file.*
import javax.imageio.ImageIO
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

val home=File(System.getProperty("cmx.home",".")).absoluteFile
val support=File(System.getProperty("user.home"),"Library/Application Support/CurrentMusicMac")
val stateFile=File(support,"library.properties")
object Audio{
 external fun mvOpen(src:String):Long
 external fun mvFrame(handle:Long,pos:Double,rate:Float,jump:Boolean):ByteArray?
 external fun mvClose(handle:Long)
 external fun video(url:String)
 init { System.load(File(home,"libCurrentAudio.dylib").absolutePath) }
 @Synchronized external fun frame(file:String?,seconds:Double):ByteArray?
 external fun remote():Int
 external fun lockLyrics(locked:Boolean)
 external fun now(title:String?,artist:String?,pos:Double,dur:Double,rate:Double,artwork:String?=null)
 external fun eq(enabled:Boolean,gains:IntArray):Boolean
 external fun stream(path:String,length:Long):Boolean
 external fun load(path:String):Double
 external fun decodable(path:String):Boolean
 external fun cmd(code:Int,x:Double=0.0):Double
 external fun cover(file:String,edge:Int):ByteArray?
 external fun meta(path:String):ByteArray
}
fun time(sec:Double):String {
 val seconds=sec.toInt().coerceAtLeast(0)
 return (seconds/60).toString()+":"+(seconds%60).toString().padStart(2,'0')
}
val formats=setOf("mp3","m4a","wav","flac","aac","aif","aiff","caf","alac")
fun File.stable()=absolutePath
private fun String.isLegacySample()=startsWith("demo:")
fun image(data:ByteArray)=org.jetbrains.skia.Image.makeFromEncoded(data).toComposeImageBitmap()
data class Track(val file:File,val song:Song,val pic:ImageBitmap?,val tint:Color,val near:Nearby,val stamp:List<Triple<File,Long,Long>>,val external:File?,val clipStartMs:Long=0L,val preview:Boolean=false,val streamLevel:String="",val requestedLevel:String="")
private fun externalCover(f:File,max:Int)=runCatching{
 if(f.length() !in 1..20000000)null else Audio.cover(f.absolutePath,max)?.let{ImageIO.read(ByteArrayInputStream(it))}
}.getOrNull()
private fun scaled(bytes:ByteArray,max:Int):java.awt.image.BufferedImage? {
 val stream=ImageIO.createImageInputStream(ByteArrayInputStream(bytes))?:return null
 return stream.use {
  val reader=ImageIO.getImageReaders(stream).asSequence().firstOrNull()?:return@use null
  try{
   reader.input=stream
   val w=reader.getWidth(0);val h=reader.getHeight(0)
   if(w !in 1..16000||h !in 1..16000)return@use null
   val factor=(maxOf(w,h)/max).coerceAtLeast(1)
   val param=reader.defaultReadParam
   param.setSourceSubsampling(factor,factor,0,0)
   reader.read(0,param)
  }finally{reader.dispose()}
 }
}
fun bitmap(b:java.awt.image.BufferedImage):ImageBitmap{
 val stream=ByteArrayOutputStream()
 ImageIO.write(b,"png",stream)
 return image(stream.toByteArray())
}
fun large(t:Track):ImageBitmap?=runCatching{
 t.external?.let{externalCover(it,1600)?.let{return bitmap(it)}}
 val embedded=Json.parseToJsonElement(String(Audio.meta(t.file.absolutePath))).jsonObject["art"]?.jsonPrimitive?.content.orEmpty()
 if(embedded.isEmpty())null else image(Base64.getDecoder().decode(embedded))
}.getOrNull()
fun readTrack(file:File,id:Long,folders:FolderIndex=FolderIndex()):Track{
 val m=runCatching{Json.parseToJsonElement(String(Audio.meta(file.absolutePath))).jsonObject}.getOrNull()
 fun field(k:String)=m?.get(k)?.jsonPrimitive?.content.orEmpty()
 val near=folders.find(file,field("title"))
 val chosen=near.covers.firstNotNullOfOrNull{f->externalCover(f,105)?.let{f to it}}
 var tint=Color(0xff305483)
 val cover=runCatching{
  val b=chosen?.second?:field("art").takeIf{it.isNotEmpty()}?.let{scaled(Base64.getDecoder().decode(it),105)}?:return@runCatching null
  tint=Color(io.github.currencortex.music.ui.component.ArtworkGlowPalette.fromPixels(b.getRGB(0,0,b.width,b.height,null,0,b.width)).primary)
  bitmap(b)
 }.getOrNull()
 return Track(file,Song(id,field("title").ifBlank{file.nameWithoutExtension},field("artist").ifBlank{"未知艺人"},field("albumName"),durationMs=((field("seconds").toDoubleOrNull()?:0.0)*1000).toLong(),cover=file.stable(),musicSource=MusicSource.LOCAL),cover,tint,near,near.stamp(),chosen?.first)
}
class Library(val scope:CoroutineScope,lookup:LyricLookup=Ncm){
 var mv by mutableStateOf(false)
 val opt=Options()
 val desk=TabletModel(this)
 val auto=AutoLyrics(this,lookup)
 val autoFiles=mutableMapOf<String,String>()
 var eqAvailable by mutableStateOf(true)
 val key get()=current?.file?.stable().orEmpty()
 var panel by mutableStateOf("")
 var mini by mutableStateOf(false)
 var resumeTab=2
 fun collapse(){resumeTab=tab;panel="";immersion=false;tab=0;search="";mini=false;desk.visible=true}
 var immersion by mutableStateOf(false)
 var deadline by mutableStateOf(0L)
 var left by mutableStateOf(0)
 var finish by mutableStateOf(false)
 val queue=PlaybackQueue()
 val items=mutableStateListOf<Track>()
 val meter=DockAudioLevel()
 var requestFocus by mutableStateOf(0)
 var index by mutableStateOf(-1)
 val current get()=items.getOrNull(index)
 val lyricOffset get()=(current?.clipStartMs?:0L)+(opt.offsets[key]?:0)
 var playing by mutableStateOf(false)
 var pos by mutableStateOf(0.0)
 var dur by mutableStateOf(0.0)
 var volume by mutableStateOf(.65f)
 var energy by mutableStateOf(0f)
 var phase by mutableStateOf(0f)
 var mode by mutableStateOf(PlaybackMode.LIST)
 var tab by mutableStateOf(0)
 var search by mutableStateOf("")
 var notice by mutableStateOf("")
 var busy by mutableStateOf(false)
 var liked by mutableStateOf(setOf<String>())
 var lyricSource by mutableStateOf("未匹配")
 var lyrics by mutableStateOf(listOf<LyricLine>())
 val overrides=mutableMapOf<String,String>()
 private var seq=0L
 private val motion=FluidBackgroundMotion()
 private var hide:Job?=null
 fun info(text:String){notice=text;hide?.cancel();hide=scope.launch{delay(3600);notice=""}}
 private var pendingRestore:Pair<String,Double>?=null
 private val queueStore=QueueStore(File(support,"queue.json"))
 private var checkpoint=System.nanoTime()
 fun store(){
  if(busy)return
  runCatching{
   val p=Properties()
   opt.save(p)
   val track=current
   if(track!=null){
    p["position"]=pos.toString()
    if(track.online){
     val song=desk.songs.firstOrNull{it.musicSource==track.song.musicSource&&it.id== -track.song.id}
     if(song!=null&&!song.privateLibrary)p["lastOnline"]=Json.encodeToString(song.copy(localUri="",cover=song.cover.substringBefore('?')))
    }
   }else pendingRestore?.let{p["lastOnline"]=it.first;p["position"]=it.second.toString()}
   p["platformRecent"]=Json.encodeToString(desk.platformRecent.toList())
   p["favorites"]=desk.favorites.joinToString(",")
   desk.recent.forEachIndexed{i,k->p["recent$i"]=k}
   val local=items.filterNot{it.online}
   local.forEachIndexed{i,t->val k=t.file.stable();opt.movies[k]?.let{p["movie$i"]=it};opt.offsets[k]?.let{p["offset$i"]=it.toString()};opt.links[k]?.let{p["link$i"]=it.toString()}}
   p["n"]=local.size.toString();p["current"]=current?.takeUnless{it.online}?.file?.stable()?:desk.recent.firstOrNull{!it.startsWith("ncm:")}.orEmpty();p["volume"]=volume.toString();p["mode"]=mode.name
   local.forEachIndexed{i,t->val k=t.file.stable();p["f$i"]=k;if(k in liked)p["l$i"]="1";overrides[k]?.let{p["r$i"]=it};autoFiles[k]?.let{p["a$i"]=it}}
   support.mkdirs()
   val tmp=File.createTempFile("songs",".tmp",support)
   tmp.outputStream().use{p.store(it,null)}
   Files.move(tmp.toPath(),stateFile.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE)
   // Until the last online song is back, desk.songs is still empty and must not replace the saved list.
   if(track!=null||pendingRestore==null)queueStore.save(desk.songs)
  }.onFailure{info("未能保存资料库")}
 }
 suspend fun start(){
  busy=true
  val p=Properties()
  if(stateFile.exists())runCatching{stateFile.inputStream().use{p.load(it)}}
  opt.load(p)
  desk.platformRecent.clear()
  runCatching{Json.decodeFromString<List<CloudSong>>(p.getProperty("platformRecent","[]"))}
   .onSuccess{desk.platformRecent.addAll(it.filter{song->song.alternate}.take(100))}
  desk.favorites=p.getProperty("favorites","").split(",").mapNotNull{it.toLongOrNull()}.toSet()
  desk.recent.addAll((0..99).mapNotNull{p.getProperty("recent$it")?.takeUnless{key->key.isLegacySample()}})
  Audio.cmd(8,opt.num("倍速").coerceIn(.5f,2f).toDouble())
  val files=p.getProperty("n")?.toIntOrNull()?.let{n->(0 until n).mapNotNull{i->
   val key=p.getProperty("f$i")?.takeUnless{it.isLegacySample()}?:return@mapNotNull null
   p.getProperty("movie$i")?.let{opt.movies[key]=it}
   p.getProperty("offset$i")?.toIntOrNull()?.let{opt.offsets[key]=it}
   p.getProperty("link$i")?.toLongOrNull()?.let{opt.links[key]=it}
   if(p.containsKey("l$i"))liked=liked+key
   p.getProperty("a$i")?.let{autoFiles[key]=it}
   p.getProperty("r$i")?.let{overrides[key]=it}
   File(key)
  }}.orEmpty()
  volume=(p.getProperty("volume")?.toFloatOrNull()?:.65f).coerceIn(0f,1f)
  Audio.cmd(4,volume.toDouble())
  mode=PlaybackMode.entries.find{it.name==p["mode"]}?:PlaybackMode.LIST
  queue.setMode(mode)
  val initial=files.indexOfFirst{it.stable()==p["current"]}.coerceAtLeast(0)
  withContext(Dispatchers.IO){val folders=FolderIndex();files.map{readTrack(it,seq++,folders)}}.also{items.addAll(it)}
  queue.replace(items.map{it.song},initial)
  val list=withContext(Dispatchers.IO){queueStore.load()}
  busy=false
  val at=p.getProperty("position")?.toDoubleOrNull()?.takeIf{it.isFinite()&&it>=0}?:0.0
  val saved=p.getProperty("lastOnline")
  val song=saved?.let{runCatching{Json.decodeFromString<Song>(it)}.getOrNull()}
  if(song!=null){
   pendingRestore=saved to at
   val i=list.positionOf(song)
   if(i>=0)desk.play(list,i,restore=at) else desk.play(listOf(song),0,restore=at)
  }else if(items.isNotEmpty()){
   val local=items[initial].song
   if(local.cover==p["current"]&&list.positionOf(local)>=0)desk.songs=list
   select(initial,false)
   if(key==p["current"]&&at>0&&at<dur){seek(at);store()}
  }
  if(lyrics.isNotEmpty())tab=2
 }
 fun add(files:List<File>){
  if(busy||files.isEmpty())return
  busy=true
  scope.launch{
   try{
    val existing=items.associateBy{it.file}
    val (batch,loaded)=withContext(Dispatchers.IO){
     val batch=collectAudio(files)
     val folders=FolderIndex()
     batch to batch.audio.map{file->readTrack(file,existing[file]?.song?.id?:seq++,folders)}
    }
    if(loaded.isEmpty()){info(if(batch.failed>0)"ZIP 无法导入，请检查文件格式、大小或加密状态" else if(batch.skipped>0)"未发现支持的音频，${batch.skipped} 个项目无法读取" else "未发现支持的音频");return@launch}
    val fresh=loaded.filter{it.file !in existing}
    for(t in loaded){
     val old=existing[t.file]?:continue
     val i=items.indexOf(old)
     if(i>=0)items[i]=t
    }
    items.addAll(fresh)
    if(fresh.isNotEmpty())queue.replace(items.map{it.song},if(index<0)0 else index)
    if(index<0)select(0,false) else if(current in loaded)loadLyrics()
    search="";tab=0;desk.go("本地音乐")
    val msg=if(fresh.isEmpty())"已刷新 ${loaded.size} 首歌曲" else "已添加 ${fresh.size} 首歌曲"
    info(msg+(if(batch.failed>0)"，${batch.failed} 个 ZIP 未导入" else "")+(if(batch.skipped>0)"，${batch.skipped} 个项目无法读取" else ""))
    loaded.forEach{auto.request(it)}
   }catch(e:Exception){info("导入失败，请检查文件读取权限")}finally{busy=false;store()}
  }
 }
 suspend fun refreshCurrent(){
  val t=current?:return
  if(t.online||busy)return
  val update=withContext(Dispatchers.IO){
   val folders=FolderIndex()
   val near=folders.find(t.file,t.song.name)
   if(near.stamp()==t.stamp)null else readTrack(t.file,t.song.id,folders)
  }?:return
  if(!busy&&current===t){items[index]=update;loadLyrics();if(lyrics.isEmpty())auto.request(update)}
 }
 fun timingLabel()=when{
  lyrics.isEmpty()->"暂无同步歌词"
  lyrics.none{it.words.isNotEmpty()}->"逐行歌词 · 音源未提供逐字时间"
  !opt.on("逐字动画")->"逐字歌词 · 动画已关闭"
  else->"逐字歌词"
 }
 private var localRead:Job?=null
 private fun readAfterStart(t:Track){
  val k=key
  val manual=overrides[k]?.let(::File)
  val online=autoFiles[k]?.let(::File)
  val files=(listOfNotNull(manual)+t.near.texts+listOfNotNull(online)).distinct()
  if(t.song.isBiliVideo&&manual==null){auto.request(t,true);return}
  if(files.isEmpty()){auto.request(t);return}
  auto.state[k]="正在加载歌词…"
  localRead=scope.launch{
   val match=withContext(Dispatchers.IO){
    files.firstNotNullOfOrNull{f->parseLyrics(f).takeIf{it.isNotEmpty()}?.let{f to it}}
   }
   if(key!=k||overrides[k]!=manual?.path)return@launch
   auto.state.remove(k)
   if(match==null){auto.request(t);return@launch}
   lyrics=match.second
   if(match.first==online&&manual==null)info("已自动匹配"+timingLabel())
   lyricSource=when(match.first){manual->"手动选择 · "+manual.name;online->"自动匹配 · "+t.song.platform().label;else->"本地 · "+match.first.name}
  }
 }
 fun loadLyrics(){
  val t=current?:return
  val manual=overrides[key]?.let(::File)
  val online=autoFiles[key]?.let(::File)
  val pair=(listOfNotNull(manual)+t.near.texts+listOfNotNull(online)).distinct().firstNotNullOfOrNull{f->
   parseLyrics(f).takeIf{it.isNotEmpty()}?.let{f to it}
  }
  lyrics=pair?.second.orEmpty()
  lyricSource=when(val f=pair?.first){
   null->"未匹配"
   manual->"手动选择 · "+f.name
   online->"自动匹配 · "+t.song.platform().label
   else->"本地 · "+f.name
  }
 }
 fun choose(frame:Frame,lrc:Boolean=false,folder:Boolean=false){
  if(busy||lrc&&current==null)return
  val before=current
  val dialog=FileDialog(frame,if(lrc)"选择同步歌词" else "导入音乐或 ZIP",FileDialog.LOAD)
  dialog.isMultipleMode=!lrc&&!folder
  if(!folder)dialog.setFilenameFilter{_,s->if(lrc)s.substringAfterLast('.').lowercase() in lyricTypes else s.substringAfterLast('.').lowercase() in (formats+"zip")}
  try{System.setProperty("apple.awt.fileDialogForDirectories",folder.toString());dialog.isVisible=true}
  finally{System.clearProperty("apple.awt.fileDialogForDirectories");dialog.dispose()}
  val fs=dialog.files.toList()
  if(lrc&&current!=before){info("曲目已切换，请重新选择");return}
  if(lrc)fs.firstOrNull()?.let{f->
   val parsed=parseLyrics(f)
   if(parsed.isEmpty())info("未找到可用的歌词时间轴") else{
    auto.cancel(key);overrides[key]=f.absolutePath;lyrics=parsed;lyricSource="手动选择 · "+f.name;store();info("已导入"+timingLabel())
   }
  } else add(fs)
 }
 fun select(i:Int,play:Boolean=true,manual:Boolean=true,bytes:Long=0L){
  val t=items.getOrNull(i)?:return
  if(finish){finish=false;info("切歌已取消定时关闭")}
  desk.cancel()
  localRead?.cancel()
  if(auto.state[key]=="正在加载歌词…")auto.state.remove(key)
  if(manual)queue.select(i)
  pendingRestore=null
  index=i;pos=0.0;playing=false;energy=0f
  dur=if(bytes>0&&Audio.stream(t.file.absolutePath,bytes))t.song.durationMs/1000.0 else Audio.load(t.file.absolutePath)
  eqAvailable=Audio.eq(opt.eq.enabled,opt.eq.gains.toIntArray())
  if(!eqAvailable)info("本曲不支持均衡器，使用原声播放")
  lyrics=emptyList();lyricSource="未匹配"
  if(!play&&(!t.online||key in overrides))loadLyrics()
  if(dur<=0.0)info("无法播放，请检查文件位置或音频格式")
  else if(play){
   toggle(false)
   if(playing)readAfterStart(t)
  }else if(t.online)auto.request(t)
  desk.cancelOtherTransfers(t.file)
  store()
 }
 fun useCompleteFile(){
  val t=current?:return
  val at=pos;val resume=playing
  dur=Audio.load(t.file.absolutePath)
  if(dur>0){seek(at);playing=resume&&Audio.cmd(1)==1.0}
  else{playing=false;info("无法解码音频")}
 }
 fun toggle(match:Boolean=true){
  if(current==null)return
  if(dur<=0){select(index,true);return}
  val starting=!playing
  if(playing){Audio.cmd(2);playing=false;energy=0f}
  else{if(pos>=dur-.01)seek(0.0);playing=Audio.cmd(1)==1.0;if(playing)desk.rememberPlay();if(!playing)info("无法启动音频输出") else if(opt.eq.enabled&&eqAvailable&&Audio.cmd(11)==0.0){eqAvailable=false;info("均衡器未能启动，使用原声播放")}}
  if(starting&&playing&&match)current?.let{auto.request(it)}
 }
 fun seek(x:Double){pos=x.coerceIn(0.0,dur);Audio.cmd(3,pos)}
 fun step(next:Boolean,automatic:Boolean=false){
  if(desk.step(next,automatic))return
  if(next)queue.next(automatic) else queue.previous()
  select(queue.state.value.index,true,false)
 }
 fun cycle(){
  mode=when(mode){PlaybackMode.LIST->PlaybackMode.ONE;PlaybackMode.ONE->PlaybackMode.SHUFFLE;else->PlaybackMode.LIST}
  queue.setMode(mode);info(mode.label);store()
 }
 fun isLiked(t:Track)=if(t.song.alternate)desk.confirmedLike(t.song.copy(id= -t.song.id))==true else if(t.online)desk.api.library.liked(-t.song.id) else t.file.stable() in liked
 fun heart(t:Track){
  if(t.song.alternate){desk.togglePlatform(t.song.copy(id= -t.song.id));return}
  if(t.online){desk.like(-t.song.id);return}
  val k=t.file.stable();liked=if(k in liked)liked-k else liked+k;store()
 }
 fun remove(t:Track){
  if(busy)return
  val i=items.indexOf(t);if(i<0)return
  val was=playing;val changed=queue.remove(i)
  desk.forget(t.file);auto.cancel(t.file.stable());autoFiles.remove(t.file.stable());opt.links.remove(t.file.stable());opt.movies.remove(t.file.stable());opt.offsets.remove(t.file.stable())
  items.removeAt(i);liked=liked-t.file.stable();overrides.remove(t.file.stable())
  index=queue.state.value.index
  if(index<0){Audio.cmd(7);pos=0.0;dur=0.0;playing=false;lyrics=emptyList();tab=0}
  else if(changed)select(index,was,false)
  store()
 }
 fun tick(){
  if(playing&&System.nanoTime()-checkpoint>15_000_000_000L){checkpoint=System.nanoTime();store()}
  if(deadline>0){
   left=((deadline-System.currentTimeMillis()+999)/1000).toInt().coerceAtLeast(0)
   if(left==0){
    deadline=0
    if(playing&&opt.on("播完当前歌曲"))finish=true
    else {if(playing)toggle();info("已定时暂停")}
   }
  }
  if(!playing)return
  if(Audio.cmd(12)<0&&current?.let{!desk.transferring(it.file)}==true){useCompleteFile();return}
  val x=Audio.cmd(0)
  if(x<0&&finish){finish=false;playing=false;energy=0f;seek(0.0);info("本曲结束，已暂停");return}
  if(x<0){step(true,true);return}
  pos=x
  if(dur>0&&dur-pos in 0.1..12.0)desk.primeNext()
  val old=energy
  energy=Audio.cmd(5).toFloat()
  meter.publish(energy,0f,pulse=((energy-old)*4).coerceIn(0f,1f))
  phase+=motion.update(DockAudioLevel.Sample(energy,0f),.05f)*.05f
 }
}

fun setOverlayInput(window:java.awt.Window,locked:Boolean){
 Audio.lockLyrics(locked)
}
