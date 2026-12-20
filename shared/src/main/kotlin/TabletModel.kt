import androidx.compose.runtime.*
import io.github.currencortex.music.core.media.AudioRequest
import kotlinx.coroutines.*
import java.io.File
import java.nio.file.Files
import io.github.currencortex.music.core.media.PlaybackMode
import io.github.currencortex.music.data.song.MusicSource

data class Page(val name:String,val kind:String=name,val id:Long=0,val shelf:PlatformShelf?=null,val musician:Musician?=null)
val roots=listOf("我的","首页","发现","设置")
val Track.online get()=song.musicSource!=MusicSource.LOCAL
val CloudSong.alternate get()=musicSource!=MusicSource.NETEASE && musicSource!=MusicSource.LOCAL
class TabletModel(val s:Library){
 var requestQuit:(()->Unit)?=null
 internal val updates=DesktopUpdater(s)
 internal var lx by mutableStateOf(DesktopLx.load())
 internal fun plugin(song:CloudSong)=lx?.takeIf{provider()==io.github.currencortex.music.data.settings.AudioProvider.LX&&it.supports(song)}
 val community=Community(s.scope)
 val platforms=Platforms(community)
 var feed by mutableStateOf(PlatformFeed())
 internal val musicReady=CompletableDeferred<Unit>()
 internal val qishuiReady=CompletableDeferred<Unit>()
 internal val platformLikes=mutableStateMapOf<Pair<MusicSource,Long>,ConfirmedLike>()
 internal val likeRequests=mutableSetOf<Pair<Pair<MusicSource,Long>,Long>>()
 var visible by mutableStateOf(true)
 var playlistArt by mutableStateOf<Pair<Page,String>?>(null)
 val stack=mutableStateListOf(Page("首页"))
 val page get()=stack.last()
 var smsUntil by mutableLongStateOf(0L)
 var term by mutableStateOf("")
 var api by mutableStateOf(NetEase())
 var dismissPicker:(()->Unit)?=null
 var edit by mutableStateOf<CloudEdit?>(null)
 var profile by mutableStateOf<CloudAccount?>(null)
 var daily by mutableStateOf(emptyList<CloudSong>())
 var cards by mutableStateOf(emptyList<CloudCard>())
 var lastClient:NetEase?=null
 var loadedRefresh=-1
 var forYou by mutableStateOf(emptyList<CloudSong>())
 var refresh by mutableIntStateOf(0)
 var songs by mutableStateOf(emptyList<CloudSong>())
 var opening by mutableStateOf<CloudSong?>(null)
 private val transfers=mutableMapOf<File,Job>()
 fun transferring(file:File)=file in transfers
 fun cancelOtherTransfers(active:File){
  transfers.filterKeys{it!=active}.values.forEach{it.cancel()}
 }
 fun forget(file:File){transfers.remove(file)?.cancel()}
 var loading by mutableStateOf<Long?>(null)

 val platformRecent=mutableStateListOf<CloudSong>()
 val recent=mutableStateListOf<String>()
 var favorites by mutableStateOf(setOf<Long>())
 private var pending:Job?=null
 fun route(p:Page){
  if(p.name in roots&&p.kind==p.name)stack.clear()
  if(stack.lastOrNull()!=p)stack.add(p)
  visible=true;s.panel="";s.immersion=false
 }
 fun go(name:String){
  if(name=="我喜欢"&&s.opt.platform!=MusicPlatform.NETEASE){route(Page(name));return}
  if(name=="网易云登录"&&community.accounts.state.value.account==null){route(Page("流声账号"));return}
  if(name=="我喜欢"||name=="网易云喜欢"){
   if(profile==null)loginForLibrary() else route(Page("我喜欢","网易云喜欢"))
  }else route(Page(name))
 }
 fun loginForLibrary(){
  go("网易云登录")
 }
 private val writing=mutableStateMapOf<Long,NetEase>()
 fun like(id:Long){
  if(profile==null){loginForLibrary();return}
  val client=api
  if(id<=0||writing[id]===client)return
  val desired=!client.library.liked(id)
  writing[id]=client
  s.scope.launch{
   try{
    client.library.changeLike(id,desired)
    if(api===client)s.info(if(desired)"已加入网易云「我喜欢」" else "已从网易云「我喜欢」移除")
   }catch(e:CancellationException){throw e}
   catch(_:Exception){if(api===client)s.info("网易云未确认操作，请刷新「我喜欢」后重试")}
   finally{if(writing[id]===client)writing.remove(id)}
  }
 }
 fun addToPlaylist(song:CloudSong){
  if(song.alternate){
   s.panel=""
   edit=CloudEdit("加入歌单",page,song)
   return
  }
  if(profile==null){loginForLibrary();return}
  if(song.musicSource!=MusicSource.NETEASE||song.id<=0)return
  s.panel=""
  edit=CloudEdit("加入歌单",page,song)
 }
 var bioBack:Pair<Page,()->Unit>?=null
 fun back(){bioBack?.takeIf{it.first==page}?.let{it.second();return};if(stack.size>1)stack.removeAt(stack.lastIndex) else go("首页")}
 fun player(tab:Int=2){visible=false;s.tab=tab;s.mini=false;s.panel=""}
 fun rememberPlay(){
  val t=s.current?:return
  if(t.song.alternate){
   val played=songs.firstOrNull{it.musicSource==t.song.musicSource && it.id== -t.song.id}?:return
   platformRecent.removeAll{it.musicSource==played.musicSource && it.id==played.id}
   platformRecent.add(0,played)
   if(platformRecent.size>100)platformRecent.removeLast()
   return
  }
  val k=if(t.online)"ncm:"+(-t.song.id) else s.key
  recent.remove(k);recent.add(0,k);if(recent.size>100)recent.removeLast()
 }
 internal val downloads=DesktopDownload(this)
 fun reset(){
  downloads.cancel()
  cancel();edit=null;profile=null;lastClient=null;api=NetEase();songs=emptyList();forYou=emptyList();daily=emptyList();cards=emptyList()
  s.items.filter{it.online}.forEach{t->if(s.current==t&&s.playing)s.toggle();s.remove(t);clean(t)}
  go("我的")
 }
 private fun clean(t:Track){t.file.delete();t.external?.delete();t.file.parentFile.delete()}
 // Only keep one next track, and only near the end of sequential playback.
 private var warmJob:Job?=null
 private var warm:Track?=null
 private var warmRequest:AudioRequest?=null
 private fun sameOwner(request:AudioRequest?):Boolean {
  if(request==null)return true
  val active=platforms.audioRequest(requireNotNull(request.song),request.quality)
  return active.session==request.session&&active.accountId==request.accountId&&active.providerIdentity==request.providerIdentity
 }
 internal fun preloadFile()=warm?.file
 internal fun clearPreload(){attempted=null;warmJob?.cancel();warmJob=null;warm?.let(::clean);warm=null;warmRequest=null}
 private var attempted:File?=null
 fun cancel(){
  pending?.cancel();pending=null;loading=null;opening=null
  warmJob?.cancel();warmJob=null;warm?.let(::clean);warm=null;warmRequest=null;attempted=null
 }
 fun primeNext(){
  val t=s.current?:return
  if(plugin(t.song)!=null)return
  if((!t.song.alternate&&selectedSource()!=null)||!t.online||!s.playing||loading!=null||attempted==t.file||s.mode!=PlaybackMode.LIST||songs.size<2||s.finish||s.opt.on("关闭下一首预载"))return
  attempted=t.file
  val index=songs.indexOfFirst{it.musicSource==t.song.musicSource&&it.id== -t.song.id}
  if(index<0)return
  val next=songs[(index+1)%songs.size]
  val client=api
  val quality=s.opt.quality
  if(next.musicSource!=t.song.musicSource||s.items.any{it.song.musicSource==next.musicSource&&!it.preview&&it.song.id== -next.id&&it.requestedLevel==quality.value})return
  warmJob=s.scope.launch{
   var dir:File?=null
   try{
    val owner=if(next.alternate)platforms.audioRequest(next,quality) else null
    val track=withContext(Dispatchers.IO){download(client,next,quality){dir=it}}
    if(!track.preview&&s.current?.file==t.file&&client===api&&quality==s.opt.quality&&isActive&&sameOwner(owner)){warmRequest=owner;warm=track;dir=null}
   }catch(e:CancellationException){throw e}catch(_:Exception){/* normal playback retries on demand */}
   finally{dir?.deleteRecursively()}
  }
 }
 private suspend fun download(client:NetEase,song:CloudSong,quality:io.github.currencortex.music.core.media.AudioQuality,early:((CloudAudio,Long)->Unit)?=null,own:(File)->Unit):Track{
  val dir=Files.createTempDirectory("CurrentMusic-").toFile().apply{deleteOnExit()};own(dir)
  val plugin=plugin(song)
  val source=if(song.musicSource==MusicSource.NETEASE)selectedSource() else null
  val (file,trial,startMs,actual)=if(plugin!=null)plugin.audio(song,dir,quality,early=early) else if(source!=null)serverAudio(source,song,dir,quality) else if(song.alternate)platforms.audio(song,dir,quality,early) else client.audio(song,dir,quality,early)
  currentCoroutineContext().ensureActive()
  val duration=if(song.durationMs>0)song.durationMs else readTrack(file,-song.id).song.durationMs
  return Track(file,song.copy(id= -song.id,cover=file.stable(),durationMs=duration),null,
   androidx.compose.ui.graphics.Color(0xff305483),Nearby(emptyList(),emptyList()),emptyList(),null,
   startMs,trial,actual,quality.value+if(plugin!=null)"|lx|"+plugin.info.id else if(source==null)"" else "|"+community.sourceKey()+"|"+source.id)
 }
 private val fetchingArt=mutableSetOf<File>()
 private fun attachArt(t:Track,song:CloudSong){
  if(t.pic!=null||song.pic.isBlank()||!fetchingArt.add(t.file))return
  s.scope.launch{
   val cover=File(t.file.parentFile,"cover.jpg").apply{deleteOnExit()}
   try{
    val art=withContext(Dispatchers.IO){
     val bytes=artwork(song.pic,1280)
     ensureActive()
     if(!t.file.isFile)return@withContext null
     cover.writeBytes(bytes)
     readTrack(t.file,t.song.id)
    }?:return@launch
    val index=s.items.indexOfFirst{it.file==t.file}
    if(index>=0&&art.pic!=null)s.items[index]=t.copy(pic=art.pic,tint=art.tint,external=cover,near=art.near,stamp=art.stamp)
    else if(index<0){cover.delete();t.file.parentFile.delete()}
   }catch(e:CancellationException){throw e}catch(_:Exception){cover.delete()}finally{fetchingArt.remove(t.file)}
  }
 }
 fun localFor(song:CloudSong):Track?=if(song.musicSource==MusicSource.LOCAL)s.items.firstOrNull{!it.online&&it.song.cover==song.cover} else null
 fun step(next:Boolean,automatic:Boolean):Boolean{
  // A natural end must not cancel a user-selected track that is still buffering.
  if(automatic&&loading!=null){s.playing=false;s.energy=0f;return true}
  val active=s.current?:return false
  if(songs.any{it.musicSource==MusicSource.LOCAL}){
   val files=s.items.filterNot{it.online}.mapTo(hashSetOf()){it.song.cover}
   songs=songs.filter{it.musicSource!=MusicSource.LOCAL||it.cover in files}
  }
  if(songs.isEmpty())return false
  val i=songs.indexOfFirst{if(loading!=null)it.id==loading&&it.musicSource==opening?.musicSource else if(active.online)it.musicSource==active.song.musicSource&&it.id== -active.song.id else localFor(it)==active}
  if(i<0)return false
  val j=when{
   automatic&&s.mode==PlaybackMode.ONE->i
   s.mode==PlaybackMode.SHUFFLE&&songs.size>1->(i+(1 until songs.size).random())%songs.size
   else->Math.floorMod(i+if(next)1 else -1,songs.size)
  }
  if(automatic)s.playing=false
  play(songs,j)
  return true
 }
 fun changeQuality(quality:io.github.currencortex.music.core.media.AudioQuality){
  s.opt.quality=quality;s.store()
  val t=s.current?.takeIf{it.online}?:return
  val id= -t.song.id
  val i=songs.indexOfFirst{it.id==id&&it.musicSource==t.song.musicSource}
  if(i>=0)play(songs,i,t) else play(listOf(t.song.copy(id=id,cover="")),0,t)
 }
 fun play(list:List<CloudSong>,i:Int,replacing:Track?=null,restore:Double?=null){
  val song=list.getOrNull(i)?:return
  if(s.busy){s.info("正在读取本地曲库，请稍后再试");return}
  if(plugin(song)==null&&replacing==null&&selectedSource()==null&&song.musicSource==MusicSource.NETEASE&&s.current?.song?.musicSource==song.musicSource&&s.current?.song?.id== -song.id&&s.current?.requestedLevel==s.opt.quality.value&&Audio.cmd(12)>0){
   cancel();songs=list;s.seek(0.0);if(!s.playing)s.toggle();return
  }
  val ready=warm?.takeIf{plugin(song)==null}?.takeIf{(song.alternate||selectedSource()==null)&&sameOwner(warmRequest)}?.takeIf{it.song.id== -song.id&&song.musicSource==it.song.musicSource&&it.requestedLevel==s.opt.quality.value&&it.file.isFile}
  if(ready!=null)warm=null
  cancel()
  if(song.musicSource==MusicSource.LOCAL){
   val local=localFor(song)
   if(local==null){s.info("本地文件已移除");return}
   songs=list;s.select(s.items.indexOf(local));return
  }
  val quality=s.opt.quality
  fun start(track:Track,bytes:Long=0L){
   val oldKey=replacing?.file?.stable()
   val resume=s.playing
   val timeline=s.pos+(replacing?.clipStartMs?:0)/1000.0
   if(replacing!=null&&track.preview&&!replacing.preview){
    clean(track);s.info("该音质只提供试听，已保留原曲播放");return
   }
   songs=list
   if(track !in s.items){
    s.items.add(track);s.queue.replace(s.items.map{it.song},s.index.coerceAtLeast(0))
    if(!song.alternate)s.opt.links[track.file.stable()]=song.id

   }
   if(oldKey!=null){
    val newKey=track.file.stable()
    s.overrides[oldKey]?.let{s.overrides[newKey]=it}
    s.opt.offsets[oldKey]?.let{s.opt.offsets[newKey]=it}
    s.autoFiles[oldKey]?.let{s.autoFiles[newKey]=it}
    s.opt.movies[oldKey]?.let{s.opt.movies[newKey]=it}
   }
   val timer=s.finish
   s.select(s.items.indexOf(track),play=replacing==null&&restore==null,bytes=bytes)
   if(restore!=null&&restore>0&&restore<s.dur){s.seek(restore);s.store()}
   if(replacing!=null){
    s.finish=timer
    val seek=timeline-track.clipStartMs/1000.0
    if(seek>=0&&seek<s.dur)s.seek(seek)
    if(resume&&s.dur>0){s.toggle();s.auto.request(track)}
   }
   s.items.filter{it!==track&&it.song.musicSource==track.song.musicSource&&it.song.id==track.song.id}.forEach{old->s.remove(old);clean(old)}
   attachArt(track,song)
   if(track.preview&&song.musicSource==MusicSource.QISHUI&&!platforms.qs.state.value.loggedIn)
    s.info("汽水仅返回试听，请在第三方账号登录中用抖音补充授权后重试")
   else if(track.preview)s.info("当前平台仅提供 ${s.dur.toInt()} 秒试听，完整版取决于账号和版权权限")
   else if(quality.value!="auto"&&quality.value!=track.streamLevel)s.info("实际返回音质 · "+track.audioLabel())
   while(s.items.count{it.online}>8){
    val old=s.items.first{it.online&&it!=s.current};s.remove(old);clean(old)
   }
  }
  if(ready!=null){start(ready);return}
  if(song.musicSource!=MusicSource.QISHUI&&plugin(song)==null&&replacing==null&&(song.alternate||selectedSource()==null))s.items.find{it.requestedLevel==quality.value&&it.file.isFile&&!transferring(it.file)&&it.song.musicSource==song.musicSource&&!it.preview&&it.song.id== -song.id}?.let{start(it);return}
  loading=song.id
  if(replacing==null){
   opening=song
   if(!song.alternate)s.auto.begin(song.id)
   if(s.playing)s.toggle()
   s.notice=""
  }
  pending=s.scope.launch{
   val owner=coroutineContext.job
   var started:Track?=null
   val early:((CloudAudio,Long)->Unit)?=if(restore!=null||replacing!=null||s.opt.eq.enabled||song.durationMs<=0)null else {data,size->
    s.scope.launch{
     if(pending===owner&&owner.isActive&&!s.busy&&!s.opt.eq.enabled&&data.file.isFile&&data.file.length()<size){
      val part=Track(data.file,song.copy(id= -song.id,cover=data.file.stable()),null,
        androidx.compose.ui.graphics.Color(0xff305483),Nearby(emptyList(),emptyList()),emptyList(),null,
        data.clipStartMs,false,data.level,quality.value+(plugin(song)?.let{"|lx|"+it.info.id}?:""))
      started=part;transfers[data.file]=owner
      pending=null;loading=null;opening=null
      start(part,size)
     }
    }
   }
   var temp:File?=null
   try{
    // Keep the wait inside pending so another selection cancels a delayed resume.
    if(restore!=null&&plugin(song)==null){
     when(song.musicSource){
      MusicSource.QISHUI -> qishuiReady.await()
      MusicSource.NETEASE -> if(selectedSource()==null)musicReady.await()
      else -> Unit
     }
    }
    val client=api
    val track=withContext(Dispatchers.IO){
     val fetched=download(client,song,quality,early){temp=it}
     if(replacing?.external?.isFile==true)runCatching{
      val external=replacing.external.copyTo(File(fetched.file.parentFile,"cover.jpg").apply{deleteOnExit()})
      fetched.copy(pic=replacing.pic,tint=replacing.tint,external=external)
     }.getOrDefault(fetched) else fetched
    }
    val part=started
    if(part!=null){
     transfers.remove(part.file)
     if(track.file==part.file){
      temp=null
      if(s.current?.file==part.file&&Audio.cmd(12)<0)s.useCompleteFile()
      return@launch
     }
     // A retry returned another file. Never replace a later selection.
     if(s.current?.file!=part.file||loading!=null)return@launch
    }
    if(s.busy){s.info("正在导入，请稍后重试");return@launch}
    if(replacing!=null&&s.current?.file!=replacing.file)return@launch
    temp=null;pending=null;loading=null;start(track)

   }catch(e:CancellationException){throw e}
   catch(e:Exception){if(isActive)s.info(if(plugin(song)!=null)"第三方音源播放失败，请检查音源或切换音质" else if(song.alternate) (e as? io.github.currencortex.music.core.network.ApiException)?.userMessage
     ?: "当前平台未能播放此歌曲，请检查网络、登录状态或音质" else playbackMessage(e))}
   finally{
    started?.let{part->
     transfers.remove(part.file)
     if(temp!=null){
      if(s.current?.file==part.file){Audio.cmd(7);s.playing=false;s.dur=0.0}
      s.items.find{it.file==part.file}?.let{s.remove(it)}
     }
    }
    temp?.deleteRecursively()
    if(pending===owner){pending=null;loading=null;opening=null}
   }
  }
 }
}
