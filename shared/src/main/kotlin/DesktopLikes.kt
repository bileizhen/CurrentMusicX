import androidx.compose.runtime.*
import io.github.currencortex.music.data.song.MusicSource
import kotlinx.coroutines.*

internal data class ConfirmedLike(val revision:Long,val liked:Boolean)

internal fun Platforms.likeRevision(source:MusicSource):Long = when(source){
 MusicSource.QQ_MUSIC -> qq.state.value.revision
 MusicSource.KUGOU -> kg.state.value.revision
 MusicSource.QISHUI -> qs.state.value.revision
 MusicSource.BILIBILI -> session.revision.value
 else -> -1L
}

internal fun TabletModel.confirmedLike(song:CloudSong):Boolean? =
 platformLikes[song.musicSource to song.id]?.takeIf{it.revision==platforms.likeRevision(song.musicSource)}?.liked

internal fun TabletModel.rememberLike(song:CloudSong,liked:Boolean){
 platformLikes[song.musicSource to song.id]=ConfirmedLike(platforms.likeRevision(song.musicSource),liked)
}

@Composable internal fun TabletModel.observeLike(song:CloudSong):Boolean?{
 val revision=when(song.musicSource){
  MusicSource.QQ_MUSIC -> platforms.qq.state.collectAsState().value.revision
  MusicSource.KUGOU -> platforms.kg.state.collectAsState().value.revision
  MusicSource.QISHUI -> platforms.qs.state.collectAsState().value.revision
  MusicSource.BILIBILI -> platforms.session.revision.collectAsState().value
  else -> return null
 }
 LaunchedEffect(song.musicSource,song.id,revision){
  if(confirmedLike(song)==null)requestLike(song,null,false)
 }
 return confirmedLike(song)
}

// A click on an unknown or stale state must never invert a remote favorite.
internal fun likeTarget(shown:Boolean?,confirmed:Boolean?)=shown?.takeIf{it==confirmed}?.not()

internal fun TabletModel.togglePlatform(song:CloudSong,shown:Boolean?=confirmedLike(song)){
 requestLike(song,likeTarget(shown,confirmedLike(song)),true)
}

private fun TabletModel.requestLike(song:CloudSong,desired:Boolean?,manual:Boolean){
 val source=song.musicSource
 if(MusicPlatform.from(source.name)==MusicPlatform.NETEASE||platforms.accountName(MusicPlatform.valueOf(source.name))==null){
  if(manual)s.info("请先登录对应平台账号")
  return
 }
 val key=source to song.id
 val owner=platforms.likeRevision(source)
 if(!likeRequests.add(key to owner))return
 s.scope.launch{
  try{
   val liked=withContext(Dispatchers.IO){
    check(platforms.likeRevision(source)==owner)
    if(desired==null)platforms.refreshLike(song) else platforms.setLike(song,desired)
   }
   if(platforms.likeRevision(source)!=owner)return@launch
   rememberLike(song,liked)
   if(desired!=null){
    s.info(if(liked)"已喜欢" else "已取消喜欢")
    if(page.kind=="我喜欢")refresh++
   }
  }catch(e:CancellationException){throw e}
  catch(e:Exception){
   if(platforms.likeRevision(source)==owner){
    platformLikes.remove(key)
    if(manual)s.info("无法确认喜欢状态，请检查平台登录后重试")
   }
  }finally{likeRequests.remove(key to owner)}
 }
}

internal fun likeLabel(liked:Boolean?)=when(liked){
 null -> "查询喜欢状态"
 true -> "取消喜欢"
 false -> "喜欢"
}

@Composable internal fun HeartControl(s:Library,t:Track?,opening:CloudSong?=null){
 val d=s.desk
 val song=opening?:t?.song?.takeIf{it.alternate}?.let{it.copy(id= -it.id)}
 val liked=when{
  song==null -> t?.let{s.isLiked(it)}==true
  song.alternate -> d.observeLike(song)
  else -> d.api.library.liked(song.id)
 }
 val icon=when(liked){null->"more_horiz";true->"favorite_fill1";false->"favorite"}
 Tool(icon,likeLabel(liked),liked==true){
  when{
   song==null -> t?.let{s.heart(it)}
   song.alternate -> d.togglePlatform(song,liked)
   else -> d.like(song.id)
  }
 }
}
