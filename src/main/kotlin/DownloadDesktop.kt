import java.io.File
import java.nio.file.Files
import java.nio.file.FileAlreadyExistsException
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.data.song.MusicSource

class PreviewOnly:Exception()
internal fun publishSong(track:CloudAudio,song:CloudSong,folder:File):File{
 if(track.preview)throw PreviewOnly()
 val name=(song.name+" - "+song.artists).map{if(it<' '||it in "/\\:*?\"<>|") '_' else it}
  .joinToString("").take(76).trim(' ','.','-').ifBlank{"Track"}+" ["+song.id+"]"
 val dest=File(folder,name+"."+track.file.extension)
 Files.move(track.file.toPath(),dest.toPath())
 return dest
}

internal class DesktopDownload(private val d:TabletModel){
 private var job:Job?=null
 private var active by mutableStateOf<Long?>(null)
 private var progress by mutableStateOf("")
 fun label(id:Long)=when(active){
  null->"下载歌曲"
  id->"取消下载 · $progress"
  else->"正在下载其他歌曲"
 }
 fun cancel(){job?.cancel()}
 fun start(song:CloudSong){
  val s=d.s
  if(active!=null){
   if(song.id==active)cancel() else s.info("请等待当前歌曲下载完成")
   return
  }
  if(!song.canDownload||song.musicSource!=MusicSource.NETEASE||song.id<=0){s.info("当前歌曲不支持下载");return}
  val client=d.api
  val profile=d.profile
  val quality=s.opt.quality
  val folder=s.downloadFolder()?:return
  if(active!=null||client!==d.api||profile!=d.profile)return
  active=song.id
  progress=quality.label
  s.info("正在下载 · "+song.name+" · "+quality.label)
  job=s.scope.launch{
   var temp:File?=null
   try{
    val track=withContext(Dispatchers.IO){
     val dir=Files.createTempDirectory(folder.toPath(),".currentmusic-").toFile()
     temp=dir
     var last=-1
     client.audio(song,dir,quality,downloadProgress={n,total->
      val part=if(total>0)(n*100L/total).toInt() else n/1048576
      if(last!=part){
       last=part
       progress=if(total>0)"$part%" else "$part MB"
      }
     })
    }
    ensureActive()
    if(client!==d.api||profile!=d.profile)throw CancellationException()
    val result=publishSong(track,song,folder)
    s.info("已下载 · "+result.name+" · "+AudioQuality.from(track.level).label)
   }catch(e:CancellationException){s.info("已取消下载")}
   catch(e:PreviewOnly){s.info("当前音源仅提供试听片段，暂不支持下载")}
   catch(e:FileAlreadyExistsException){s.info("该文件已存在，已保留原文件")}
   catch(e:java.nio.file.FileSystemException){s.info("无法保存，请检查目录权限和剩余空间")}
   catch(e:Exception){s.info(playbackMessage(e))}
   finally{
    temp?.let{dir->dir.listFiles()?.filter{it.name.startsWith("song-")}?.forEach{it.delete()};dir.delete()}
    active=null;job=null
   }
  }
 }
}

private fun Library.downloadFolder():File?{
 val dialog=java.awt.FileDialog(null as java.awt.Frame?,"选择歌曲下载目录",java.awt.FileDialog.LOAD)
 val key="apple.awt.fileDialogForDirectories"
 val old=System.getProperty(key)
 return try{
  System.setProperty(key,"true");dialog.isVisible=true
  dialog.files.firstOrNull()?.takeIf{it.isDirectory}
 }finally{
  if(old==null)System.clearProperty(key) else System.setProperty(key,old)
  dialog.dispose()
 }
}
