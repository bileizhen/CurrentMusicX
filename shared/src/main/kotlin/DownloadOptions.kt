import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.AlertDialog
import androidx.compose.material.DropdownMenu
import androidx.compose.material.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.lx.*
import kotlinx.coroutines.*
import java.io.File
import java.nio.file.Files
import java.nio.file.FileAlreadyExistsException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal enum class DownloadPart(val label:String,val audio:Boolean=false){
 SONG("歌曲",true),COVER("封面"),LYRICS("歌词"),ZIP("ZIP 压缩包",true)
}

internal fun downloadName(song:CloudSong)=(song.name+" - "+song.artists).map{
 if(it<' '||it in "/\\:*?\"<>|") '_' else it
}.joinToString("").take(76).trim(' ','.','-').ifBlank{"Track"}+" ["+song.id+"]"

class PreviewOnly:Exception()
private class MissingPart(val reason:String):Exception()

internal fun publishSong(track:CloudAudio,song:CloudSong,folder:File):File{
 if(track.preview)throw PreviewOnly()
 val dest=File(folder,downloadName(song)+"."+track.file.extension)
 Files.move(track.file.toPath(),dest.toPath())
 return dest
}

internal fun exportLrc(file:File):ByteArray{
 val lines=parseLyrics(file).filter{it.text.isNotBlank()}
 if(lines.isEmpty())throw MissingPart("暂无可下载的歌词")
 return lines.joinToString("\n"){
  val ms=it.startTimeMs.coerceAtLeast(0)
  val stamp="[%02d:%02d.%03d]".format(java.util.Locale.ROOT,ms/60000,ms/1000%60,ms%1000)
  stamp+it.text.replace('\n',' ')+if(it.translation.isBlank())"" else "\n"+stamp+it.translation.replace('\n',' ')
 }.toByteArray()
}

internal suspend fun packSong(target:File,parts:List<File>){
 ZipOutputStream(target.outputStream().buffered()).use{zip->
  val buffer=ByteArray(65536)
  for(file in parts){
   zip.putNextEntry(ZipEntry(file.name))
   file.inputStream().use{stream->
    while(true){
     currentCoroutineContext().ensureActive()
     val n=stream.read(buffer)
     if(n<0)break
     zip.write(buffer,0,n)
    }
   }
   zip.closeEntry()
  }
 }
}

internal class DesktopDownload(private val d:TabletModel){
 private var job:Job?=null
 private var active by mutableStateOf<CloudSong?>(null)
 private var pending by mutableStateOf<CloudSong?>(null)
 private var progress by mutableStateOf("")
 private var preferred by mutableStateOf(AudioQuality.AUTO)
 fun label(song:CloudSong)=when{
  active==null->"下载选项"
  active?.id==song.id&&active?.musicSource==song.musicSource->"取消下载 · $progress"
  else->"正在下载其他歌曲"
 }
 fun cancel(){pending=null;job?.cancel()}
 fun start(song:CloudSong){
  if(active==null)pending=song
  else if(active?.id==song.id&&active?.musicSource==song.musicSource)cancel()
  else d.s.info("请等待当前下载完成")
 }
 @Composable fun OptionsDialog(){
  val song=pending?:return
  val plugin=d.plugin(song)
  val levels=remember(song,plugin){
   val common=listOf(AudioQuality.HIRES,AudioQuality.LOSSLESS,AudioQuality.EXHIGH,AudioQuality.STANDARD)
   val available=when{
    plugin!=null->LxPlatform.from(song).let{p->plugin.info.copy(capabilities=plugin.capabilities).qualities(p).map{AudioQuality.from(lxQualityLevel(p,it))}}
    song.musicSource==MusicSource.QQ_MUSIC->AudioQuality.entries.filter{it.qqOnly}+common
    song.musicSource==MusicSource.KUGOU->AudioQuality.entries.filter{it.kugouOnly}+common
    song.musicSource==MusicSource.QISHUI->listOf(AudioQuality.SKY)+common
    else->onlineLevels
   }
   (listOf(AudioQuality.AUTO)+available).distinct()
  }
  var part by remember(song){mutableStateOf(if(song.canDownload)DownloadPart.SONG else DownloadPart.LYRICS)}
  var level by remember(song,levels){mutableStateOf(preferred.takeIf{it in levels}?:AudioQuality.AUTO)}
  var menu by remember{mutableStateOf(false)}
  AlertDialog(onDismissRequest={pending=null},shape=RoundedCornerShape(22.dp),
   title={Label("下载选项",20)},text={
    Column(Modifier.width(390.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
     Label(song.name+" · "+song.artists,14,secondary)
     DownloadPart.entries.filter{!it.audio||song.canDownload}.forEach{option->
      Entry(option.label,if(part==option)"✓" else ""){part=option}
     }
     if(part.audio)Box{
      Entry("下载音质",level.label+"  ▾"){menu=true}
      DropdownMenu(menu,{menu=false},Modifier.heightIn(max=300.dp)){
       levels.forEach{q->RoundedMenuItem({level=q;menu=false}){Label(q.label+if(level==q)"  ✓" else "")}}
      }
     }
     Label(when(part){
      DownloadPart.ZIP->"包含歌曲、原图封面与 LRC 歌词。缺少资源时会提示。"
      DownloadPart.SONG->"下载音质独立于播放音质。指定音质不可用时停止下载。"
      DownloadPart.LYRICS->"导出带时间戳的 LRC 歌词。"
      DownloadPart.COVER->"保存歌曲封面原图。"
     },12,secondary)
    }
   },confirmButton={TextButton({
    pending=null
    if(part.audio)preferred=level
    save(song,part,level)
   }){Label("选择保存位置",14,accent)}},
   dismissButton={TextButton({pending=null}){Label("取消",14,secondary)}})
 }
 private fun save(song:CloudSong,part:DownloadPart,quality:AudioQuality){
  val s=d.s
  val client=d.api
  val profile=d.profile
  val folder=s.downloadFolder()?:return
  if(active!=null||client!==d.api||profile!=d.profile)return
  active=song
  progress=part.label
  s.info("正在下载 · "+song.name+" · "+part.label)
  job=s.scope.launch{
   var temp:File?=null
   try{
    val name=downloadName(song)
    val missing=mutableListOf<String>()
    var actual=""
    val result=withContext(Dispatchers.IO){
     val dir=Files.createTempDirectory(folder.toPath(),".currentmusic-").toFile()
     temp=dir
     val parts=mutableListOf<File>()
     if(part.audio){
      val plugin=d.plugin(song)
      val server=d.selectedSource()
      val track=when{
       plugin!=null->plugin.audio(song,dir,quality)
       song.alternate->d.platforms.audio(song,dir,quality)
       server!=null->d.serverAudio(server,song,dir,quality)
       else->client.audio(song,dir,quality,downloadProgress={n,total->
        progress=if(total>0)"${n*100L/total}%" else "${n/1048576} MB"
       })
      }
      if(track.preview)throw PreviewOnly()
      if(quality!=AudioQuality.AUTO&&track.level!=quality.value)throw MissingPart("未获得所选音质，请换一档或选择自动最高")
      actual=AudioQuality.entries.find{it.value==track.level}?.label?:track.file.extension.uppercase()
      parts+=publishSong(track,song,dir)
     }
     suspend fun asset(kind:DownloadPart,load:suspend ()->Pair<String,ByteArray>){
      if(part!=kind&&part!=DownloadPart.ZIP)return
      val data=try{load()}catch(e:CancellationException){throw e}
      catch(e:Exception){
       if(part!=DownloadPart.ZIP)throw MissingPart(kind.label+"不可用，请检查资源或网络")
       missing+=kind.label;return
      }
      parts+=File(dir,name+"."+data.first).apply{writeBytes(data.second)}
     }
     asset(DownloadPart.COVER){
      val bytes=artwork(song.pic,3840)
      val ext=org.jetbrains.skia.Image.makeFromEncoded(bytes).use{im->
       require(im.width.toLong()*im.height<=36_000_000)
       when{
        bytes[0]==0xff.toByte()&&bytes[1]==0xd8.toByte()->"jpg"
        bytes[0]==0x89.toByte()->"png"
        bytes.decodeToString(0,4)=="RIFF"->"webp"
        bytes.decodeToString(0,3)=="GIF"->"gif"
        else->throw MissingPart("未知封面格式")
       }
      }
      ext to bytes
     }
     asset(DownloadPart.LYRICS){
      "lrc" to exportLrc(if(song.alternate)d.platforms.lyricFile(song) else Ncm.lyrics(song.id))
     }
     if(part==DownloadPart.ZIP)File(dir,"$name.zip").also{packSong(it,parts)} else parts.single()
    }
    ensureActive()
    if(client!==d.api||profile!=d.profile)throw CancellationException()
    Files.move(result.toPath(),File(folder,result.name).toPath())
    s.info(listOf("已保存",part.label,actual,if(missing.isEmpty())"" else "缺少"+missing.joinToString("、")).filter{it.isNotBlank()}.joinToString(" · "))
   }catch(e:CancellationException){s.info("已取消下载")}
   catch(e:PreviewOnly){s.info("当前音源仅提供试听片段，暂不支持下载")}
   catch(e:MissingPart){s.info(e.reason)}
   catch(e:FileAlreadyExistsException){s.info("该文件已存在，已保留原文件")}
   catch(e:java.nio.file.FileSystemException){s.info("无法保存，请检查目录权限和剩余空间")}
   catch(e:Exception){s.info("下载失败，请检查音源、音质或网络")}
   finally{
    temp?.let{dir->dir.listFiles()?.forEach{it.delete()};dir.delete()}
    active=null;job=null
   }
  }
 }
}
