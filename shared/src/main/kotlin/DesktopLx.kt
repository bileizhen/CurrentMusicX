import androidx.compose.runtime.*
import io.github.currencortex.music.data.lx.*
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.core.download.MediaDownloadTransfer
import io.github.currencortex.music.core.media.AudioQuality
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.*
import javax.swing.JOptionPane
import javax.swing.JPasswordField

// LX quality describes the requested tier. The actual container can differ,
// especially for Qishui AAC in an ISO base media container.
internal fun lxAudioContainer(file:File):String{
 val header=file.inputStream().use{it.readNBytes(12)}
 fun tag(offset:Int,text:String)=header.size>=offset+text.length&&text.indices.all{header[offset+it].toInt()==text[it].code}
 return when{
  tag(4,"ftyp")->"m4a"
  tag(0,"fLaC")->"flac"
  tag(0,"RIFF")&&tag(8,"WAVE")->"wav"
  tag(0,"OggS")->"ogg"
  tag(0,"ID3")->"mp3"
  header.size>=2&&header[0].toInt()==-1&&(header[1].toInt() and 0xf6)==0xf0->"aac"
  header.size>=2&&header[0].toInt()==-1&&(header[1].toInt() and 0xe0)==0xe0->"mp3"
  else->file.extension
 }
}

@Serializable internal class DesktopLx(val script:String,val capabilities:List<LxCapability>){
 val info get()=lxScriptInfo(script)
 fun supports(song:CloudSong)=song.musicSource in setOf(MusicSource.NETEASE,MusicSource.QQ_MUSIC,MusicSource.KUGOU,MusicSource.QISHUI)&&
  lxPlatformCapabilities(capabilities,LxPlatform.from(song)).isNotEmpty()

 suspend fun audio(song:CloudSong,dir:File,quality:AudioQuality,http:LxHttpClient=LxHttpClient(),early:((CloudAudio,Long)->Unit)?=null):CloudAudio{

  val (request,url)=LxRuntime(http).use{runtime->
   val meta=info
   lxResolveTrack(song,quality,capabilities){runtime.resolve(meta,script,it,true)}
  }
  val target=File.createTempFile("lx-","."+lxQualityFormat(request.quality),dir).apply{deleteOnExit()}
  val media=http.client.newBuilder().followRedirects(true).followSslRedirects(false)
   .addNetworkInterceptor{chain->http.url(chain.request().url.toString());chain.proceed(chain.request())}
   .callTimeout(90,java.util.concurrent.TimeUnit.SECONDS).build()
  val level=lxQualityLevel(LxPlatform.from(song),request.quality)
  MediaDownloadTransfer(media).fetch(url,target,192L*1024*1024,emptyMap(),{size->
   if(early!=null && target.extension in setOf("mp3","flac") && lxAudioContainer(target)==target.extension)
    early(CloudAudio(target,false,0L,level),size)
  }){_,_->}
  val ext=lxAudioContainer(target)
  val audio=if(ext==target.extension)target else {
   val typed=File(dir,target.nameWithoutExtension+"."+ext)
   Files.move(target.toPath(),typed.toPath())
   typed.apply{deleteOnExit()}
  }
  if(!Audio.decodable(audio.absolutePath))throw BadAudio()
  return CloudAudio(audio,false,0L,lxQualityLevel(LxPlatform.from(song),request.quality))
 }

 companion object{
  private val file get()=File(support,"lx-source.json")
  fun load()=runCatching{require(file.length() in 1..8_000_000);Json.decodeFromString(serializer(),file.readText())}.getOrNull()
  fun remove(){Files.deleteIfExists(file.toPath())}
  suspend fun install(script:String):DesktopLx{
   val caps=LxRuntime().use{it.inspect(lxScriptInfo(script),script)}
   val source=DesktopLx(script,caps)
   support.mkdirs()
   val tmp=Files.createTempFile(support.toPath(),"lx-",".tmp")
   try{
    Files.writeString(tmp,Json.encodeToString(serializer(),source))
    currentCoroutineContext().ensureActive()
    Files.move(tmp,file.toPath(),ATOMIC_MOVE,REPLACE_EXISTING)
   }finally{Files.deleteIfExists(tmp)}
   return source
  }
 }
}

@Composable internal fun LxSettings(d:TabletModel,frame:Frame){
 val scope=rememberCoroutineScope()
 var importing by remember{mutableStateOf(false)}
 var status by remember{mutableStateOf("")}
 fun importSource(read:suspend ()->String){
  if(importing||d.loading!=null){d.s.info("请等待当前加载完成");return}
  importing=true;status="正在验证音源…"
  scope.launch{
   try{
    val source=withContext(Dispatchers.IO){DesktopLx.install(read())}
    d.lx=source;d.clearPreload()
    d.s.store()
    status="已导入，下次选曲时生效"
   }catch(e:CancellationException){throw e}
   catch(_:Exception){status="导入失败，请检查链接、脚本格式或网络"}
   finally{importing=false}
  }
 }
 Group("第三方音源 · 落雪 LX")
 d.lx?.let{source->
  Group(source.info.name.take(36)+" · "+source.capabilities.joinToString(" · "){lxPlatforms[it.platform]?:it.platform})
  Entry("移除第三方音源"){
   if(!importing&&d.loading==null)runCatching{DesktopLx.remove();d.lx=null;d.clearPreload();status=""}.onFailure{status="移除失败"}
  }
 }
 Entry("从链接导入","HTTPS"){
  val field=JPasswordField(34)
  if(JOptionPane.showConfirmDialog(frame,arrayOf("请粘贴可信的 HTTPS 脚本链接，成功后将替换并启用音源",field),"导入 LX 音源",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION){
   val link=String(field.password).trim()
   importSource{val client=LxHttpClient();require(client.url(link).isHttps);client.download(link)}
  }
 }
 Entry("从文件导入",".js"){
  val dialog=FileDialog(frame,"导入可信的 LX 脚本并替换当前音源")
  dialog.isVisible=true
  val file=dialog.files.firstOrNull();dialog.dispose()
  if(file!=null)importSource{require(file.extension.equals("js",true));file.inputStream().use{lxReadBounded(it,LX_MAX_SCRIPT_BYTES)}.decodeToString().removePrefix("\uFEFF")}
 }
 if(status.isNotEmpty())Group(status)
}
