import androidx.compose.runtime.*
import io.github.currencortex.music.data.settings.AudioProvider
import io.github.currencortex.music.ui.component.nativeui.SettingsSegmentedControl
import io.github.currencortex.music.data.song.*
import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.download.MediaDownloadTransfer
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json

internal fun Community.sourceKey()=accounts.state.value.account?.let{accounts.server+"|"+it.id}

internal fun TabletModel.provider()=s.opt.provider ?: when{
 lx!=null&&!s.opt.on("停用落雪音源")->AudioProvider.LX
 community.sourceKey()?.let{s.opt.serverSources[it]}!=null->AudioProvider.SERVER
 else->AudioProvider.NETEASE
}

internal fun TabletModel.chooseProvider(value:AudioProvider){
 s.opt.provider=value
 clearPreload()
 s.store()
}

internal fun TabletModel.selectedSource():ServerAudioSource? {
 if(provider()!=AudioProvider.SERVER)return null
 val key=community.sourceKey()?:return null
 return s.opt.serverSources[key]
}

@Composable fun DesktopSources(d:TabletModel,frame:Frame){
 val modes=listOf(AudioProvider.NETEASE,AudioProvider.SERVER,AudioProvider.LX)
 val mode=d.provider()
 Group("播放音源 · 下次选曲或下载时生效")
 SettingsSegmentedControl(listOf("平台直连","流声引擎","第三方导入"),modes.indexOf(mode),{
  d.chooseProvider(modes[it])
 },tag="audio_provider",enabled=d.loading==null)
 when(mode){
  AudioProvider.NETEASE->{
   Group("使用各音乐平台的登录状态和播放权限")
   Entry("第三方账号登录"){d.go(THIRD_PARTY)}
   return
  }
  AudioProvider.LX->{
   Group("未导入或脚本未支持的平台使用直连")
   LxSettings(d,frame)
   return
  }
  AudioProvider.SERVER->Group("仅支持网易云曲库，其他平台或未配置引擎时使用直连")
 }
 val c=d.community
 val account=c.accounts.state.collectAsState().value.account
 val owner=c.sourceKey()
 val session=c.session()
 val active=d.selectedSource()
 Group("流声音源 · 网易云曲库")
 if(account==null||owner==null){
  Entry("登录流声账号后获取服务器音源"){d.go("流声账号")}
  return
 }
 key(owner){
  var choices by remember{mutableStateOf(emptyList<ServerAudioSource>())}
  var status by remember{mutableStateOf("")}
  var reload by remember{mutableIntStateOf(0)}
  fun choose(source:ServerAudioSource){
   if(d.loading!=null){status="请等待当前歌曲加载完成";return}
   if(owner!=c.sourceKey()||session!=c.session())return
   d.s.opt.serverSources[owner]=source
   d.clearPreload()
   d.s.store()
   status="下次选曲时生效"
  }
  LaunchedEffect(reload,session){
   status="正在获取流声音源…"
   try{
    choices=ServerAudioSources(c.api).catalog(session)
    status=if(choices.isEmpty())"当前服务器没有可用音源" else ""
   }catch(e:CancellationException){throw e}
   catch(_:Exception){status="无法获取音源，请检查登录和服务器"}
  }
  choices.forEach{source->Entry(source.name,if(active?.id==source.id)"✓" else ""){choose(source)}}
  if(active!=null&&choices.none{it.id==active.id})Group("已选 · "+active.name)
  Entry("导入服务器音源","JSON"){
   val dialog=FileDialog(frame,"导入流声音源 JSON")
   dialog.isVisible=true
   val file=dialog.files.firstOrNull()
   dialog.dispose()
   if(file!=null){
    val source=runCatching{
     require(file.length() in 1..65536)
     val imported=Json.decodeFromString(ServerAudioSource.serializer(),file.readText())
     choices.first{it.id==imported.id&&imported.supported()}
    }.getOrNull()
    if(source!=null)choose(source) else status="请导入当前服务器目录中有效的音源 JSON"
   }
  }
  if(active!=null)Entry("导出当前音源","JSON"){
   val dialog=FileDialog(frame,"导出流声音源",FileDialog.SAVE)
   dialog.file=active.id+".json"
   dialog.isVisible=true
   val file=dialog.files.firstOrNull()
   dialog.dispose()
   if(file!=null)status=runCatching{file.writeText(Json.encodeToString(ServerAudioSource.serializer(),active));"已导出"}.getOrDefault("导出失败")
  }
  Entry("刷新音源列表"){reload++}
  if(status.isNotEmpty())Group(status)
 }
}

internal suspend fun TabletModel.serverAudio(source:ServerAudioSource,song:CloudSong,dir:File,quality:AudioQuality):CloudAudio{
 val session=community.session()
 val data=ServerAudioSources(community.api).resolve(source,song.id,quality,session,false,false)
 val url=requireNotNull(data.url)
 require(url.startsWith("https://"))
 val ext=data.type.ifBlank{data.encodeType}.lowercase().takeIf{it in setOf("flac","mp3","m4a","ogg","wav","aac","mp4")}?:throw BadAudio()
 val file=File.createTempFile("stream-","."+ext,dir).apply{deleteOnExit()}
 val (trial,start)=parseNeteaseFreeTrial(data.freeTrialInfo)
 try{
  MediaDownloadTransfer().fetch(url,file,192L*1024*1024){_,_->}
  check(session==community.session()&&source==selectedSource())
  if(!Audio.decodable(file.absolutePath))throw BadAudio()
  return CloudAudio(file,trial,start,data.level)
 }catch(e:Exception){file.delete();throw e}
}
