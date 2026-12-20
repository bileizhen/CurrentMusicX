import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.SongDto
import io.github.currencortex.music.core.network.ApiJson
import io.github.currencortex.music.core.netease.*
import kotlinx.coroutines.*
import io.github.currencortex.music.core.media.AudioQuality
import kotlinx.serialization.json.*
import java.net.*
import java.io.*
import javax.net.ssl.HttpsURLConnection
fun JsonObject.obj(k:String)=get(k) as? JsonObject?:JsonObject(emptyMap())
fun JsonObject.rows(k:String)=(get(k) as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
fun encode(v:String)=URLEncoder.encode(v,"UTF-8")
class NetEase internal constructor(private val transport:NeteaseTransport=NeteaseTransport(NeteaseSessionStore())){
 internal val gateway=NeteaseGateway(transport)
 internal val library=NeteaseLibraryRepository(this)
 suspend fun call(path:String,vararg args:Pair<String,String>,body:JsonObject?=null):JsonObject{
  val ctx=currentCoroutineContext()
  return gateway.request(if(body==null)"GET" else "POST",if(path.startsWith("ncmbind"))path else "ncm/$path",args.toMap(),body){ctx.ensureActive()}.jsonObject
 }
 fun read(path:String,vararg args:Pair<String,String>)=runBlocking{call(path,*args)}
 private suspend fun binding(path:String,body:JsonObject?=null,query:Map<String,String> = emptyMap())=try{
  call(path,*query.toList().toTypedArray(),body=body)
 }catch(e:io.github.currencortex.music.core.network.ApiException){throw MusicFailure(e.providerCode?:e.status.takeIf{it>0}?.toString()?:e.message?:"响应异常")}
 private fun api(route:String,vararg fields:Pair<String,String>):JsonObject=runBlocking{
  transport.request("/api/$route",buildJsonObject{for((name,value) in fields)put(name,value)},NeteaseEncoding.WEB).body
 }
 fun daily(signed:Boolean)=runBlocking{gateway.daily()}.rows("daily").mapNotNull{it.song()}
 fun radio()=runBlocking{gateway.daily()}.rows("forYou").mapNotNull{it.song()}
 fun lists()=api("personalized/playlist","limit" to "18").rows("result").mapNotNull{it.albumCard()}
 fun playlist(id:Long)=playlistTracks(read("playlist/detail","id" to "$id").obj("playlist"))
 fun playlistTracks(p:JsonObject):List<CloudSong>{
  val tracks=p.rows("tracks").mapNotNull{it.song()}
  val ids=p.rows("trackIds").mapNotNull{it.v("id").toLongOrNull()}
  if(ids.size<=tracks.size)return tracks
  val known=tracks.associateBy{it.id}.toMutableMap()
  details(ids.filterNot{it in known}).associateByTo(known){it.id}
  return ids.mapNotNull{known[it]}
 }
 fun details(ids:List<Long>)=ids.chunked(500).flatMap{batch->
  val byId=read("song/detail","ids" to batch.joinToString(",")).tracks().associateBy{it.id}
  batch.mapNotNull{byId[it]}
 }
 fun search(term:String)=read("search","keywords" to term).tracks()
 fun artist(id:Long)=read("artist","id" to "$id").tracks()
 fun album(id:Long)=read("album","id" to "$id").tracks()
 suspend fun sendSms(phone:String,country:String){
  require(validMobile(phone,country))
  binding("ncmbind/phone/code",buildJsonObject{put("phone",phone);put("ctcode",country)}).acceptSms()
 }
 suspend fun loginSms(phone:String,country:String,code:String){
  require(validMobile(phone,country)&&code.matches(Regex("[0-9]{4,8}")))
  binding("ncmbind/phone/login",buildJsonObject{put("phone",phone);put("ctcode",country);put("captcha",code)})
 }
 suspend fun qr()=binding("ncmbind/qr/key").v("key")
 suspend fun poll(key:String)=binding("ncmbind/qr/check",query=mapOf("key" to key)).v("code")
 fun hasLogin()=transport.sessions.snapshot().credential.profile!=null
 fun account()=transport.sessions.snapshot().credential.profile?:throw MusicFailure("未登录")
 suspend fun audio(song:CloudSong,folder:File,quality:AudioQuality=AudioQuality.AUTO,early:((CloudAudio,Long)->Unit)?=null,downloadProgress:((Int,Long)->Unit)?=null):CloudAudio{
  var failure:Exception?=null
  val attempts=listOf(quality,AudioQuality.EXHIGH,AudioQuality.STANDARD).distinct()
  for((index,level) in attempts.withIndex()){
   currentCoroutineContext().ensureActive()
   try{return loadAudio(song,folder,level,if(index==0)early else null,downloadProgress)}
   catch(e:CancellationException){throw e}
   catch(e:io.github.currencortex.music.core.network.ApiException){throw e}
   catch(e:Unavailable){throw e}
   catch(e:IOException){failure=e;if(index==0)delay(180)}
  }
  throw failure?:Unavailable()
 }
 private suspend fun loadAudio(song:CloudSong,folder:File,quality:AudioQuality,early:((CloudAudio,Long)->Unit)?,downloadProgress:((Int,Long)->Unit)?):CloudAudio{
  val track=try{call("song/url","id" to song.id.toString(),"level" to quality.value)}catch(e:io.github.currencortex.music.core.network.ApiException){
   if(e.kind==io.github.currencortex.music.core.network.ErrorKind.NeteaseAudioUnavailable)throw Unavailable()
   throw e
  }
  val (preview,clipStartMs)=parseNeteaseFreeTrial(track["freeTrialInfo"])
  if(downloadProgress!=null&&preview)throw PreviewOnly()
  val ext=track.v("type").ifBlank{track.v("encodeType")}.lowercase()
    .takeIf{it in setOf("mp3","flac","m4a","aac","mp4","wav","alac")}?:throw BadAudio()
  val file=File.createTempFile("song-","."+ext,folder).apply{deleteOnExit()}
  try{
   val context=currentCoroutineContext()
   var offered=false
   file.outputStream().buffered().use{out->
    fetchMedia(track.v("url"),out,(if(downloadProgress==null)192 else 512)*1024*1024,checkActive={context.ensureActive()},progress={n,total->
     downloadProgress?.invoke(n,total)
     if(!offered&&early!=null&&!preview&&ext in setOf("mp3","flac")&&total>1048576&&n>=196608&&n<total){
      offered=true;out.flush();early(CloudAudio(file,false,clipStartMs,track.v("level")),total)
     }
    })
   }
   currentCoroutineContext().ensureActive()
   if(file.length()<=1024||!Audio.decodable(file.absolutePath))throw BadAudio()
   return CloudAudio(file,preview,clipStartMs,track.v("level"))
  }catch(e:Exception){file.delete();throw e}
 }
}
data class CloudAudio(val file:File,val preview:Boolean,val clipStartMs:Long,val level:String)
class Unavailable:Exception()
class BadAudio:IOException()
class MediaLimit:IOException()
class MediaHttp(val status:Int):IOException()
fun playbackMessage(e:Exception)=when(e){
 is Unavailable->"网易云未提供播放地址，请检查登录状态或歌曲权限"
 is BadAudio->"Windows 无法解码网易云提供的音频"
 is MediaLimit->"可用音源超过本机缓存上限"
 is MediaHttp->"网易云音频服务器返回 ${e.status}，请稍后重试"
 is java.net.SocketTimeoutException->"音频加载超时，请稍后重试"
 is io.github.currencortex.music.core.network.ApiException->"网易云请求未完成"+((e.providerCode?:e.status.takeIf{it>0})?.let{"（$it）"}?:"")
 else->"歌曲加载失败，请检查网络后重试"
}
fun JsonObject.checked()=apply{require(v("code")=="200")}
typealias CloudAccount=io.github.currencortex.music.data.binding.BoundProfile
val CloudAccount.name get()=nickname
val CloudAccount.pic get()=avatar
data class CloudCard(val id:Long,val name:String,val pic:String,val count:String,val owner:Long=0)
typealias CloudSong=io.github.currencortex.music.data.song.Song
val CloudSong.pic get()=cover
val CloudSong.artistId get()=artistIds.firstOrNull()?:0L
fun JsonObject.albumCard():CloudCard?{
 val id=v("id").toLongOrNull()?:return null
 return CloudCard(id,v("name"),v("pic").ifBlank{v("picUrl")}.ifBlank{v("coverImgUrl")},v("trackCount"),v("userId").toLongOrNull()?:0)
}
fun JsonObject.tracks()=rows("songs").mapNotNull{it.song()}
fun JsonObject.song()=nativeSong(this)
        internal fun nativeSong(info: JsonObject): Song? {
            // /ncm/song/detail normalizes metadata; other NCM endpoints return raw songs.
            if (info["ncm_id"] != null) return ApiJson.decodeFromJsonElement<SongDto>(info).toDomain()
                .takeIf { it.id > 0 && it.name.isNotBlank() }
            fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
            val id = info["id"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0 } ?: return null
            val name = info.string("name").takeIf { it.isNotBlank() } ?: return null
            val artists = ((info["ar"] ?: info["artists"]) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            val album = (info["al"] ?: info["album"]) as? JsonObject
            return Song(id, name, artists.joinToString(" / ") { it.string("name") }, album?.string("name").orEmpty(),
                album?.string("picUrl").orEmpty().replace("http:", "https:"),
                (info["dt"] ?: info["duration"])?.jsonPrimitive?.longOrNull ?: 0,
                (info["mv"] ?: info["mvid"])?.jsonPrimitive?.longOrNull ?: 0,
                artists.mapNotNull { it["id"]?.jsonPrimitive?.longOrNull },
                albumId = album?.get("id")?.jsonPrimitive?.longOrNull ?: 0,
                translatedName = names(info, "tns", "transNames").firstOrNull().orEmpty(),
                aliases = names(info, "alia", "alias").filterNot { it.equals(name, ignoreCase = true) })
        }
        private fun names(info: JsonObject, vararg keys: String) = keys.flatMap { key ->
            when (val value = info[key]) {
                is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                is JsonPrimitive -> listOfNotNull(value.contentOrNull)
                else -> emptyList()
            }
        }.map(String::trim).filter(String::isNotBlank).distinct()
private val artworkDomains=listOf(".y.qq.com",".tencentmusic.com",".kgimg.com",".gtimg.cn",".gtimg.com",".kugou.com",".hdslb.com",".douyinpic.com",".byteimg.com",".douyincdn.com")
fun fetchMedia(raw:String,out:OutputStream,limit:Int,hops:Int=0,checkActive:()->Unit={},progress:((Int,Long)->Unit)?=null,artworkOnly:Boolean=false){
 val uri=URI(raw.replaceFirst(Regex("^http://"),"https://"))
 require(uri.scheme=="https"&&uri.userInfo==null&&uri.port in setOf(-1,443)&&uri.host?.let{it.endsWith(".music.126.net")||it.endsWith(".music.163.com") || (artworkOnly && artworkDomains.any { domain -> it.endsWith(domain) })}==true)
 val c=uri.toURL().openConnection() as HttpsURLConnection
 try{
  c.instanceFollowRedirects=false;c.connectTimeout=5000;c.readTimeout=11000
  when {
   uri.host.endsWith(".hdslb.com") -> c.setRequestProperty("Referer","https://www.bilibili.com/")
   uri.host.endsWith(".gtimg.cn") -> c.setRequestProperty("Referer","https://y.qq.com/")
   uri.host.endsWith(".music.126.net") || uri.host.endsWith(".music.163.com") -> c.setRequestProperty("Referer","https://music.163.com/")
  }
  if(c.responseCode in setOf(301,302,303,307,308)&&hops<3){
   val redirect=c.getHeaderField("Location")?:throw MediaHttp(c.responseCode)
   return fetchMedia(uri.resolve(redirect).toString(),out,limit,hops+1,checkActive,progress,artworkOnly)
  }
  if(c.responseCode!=200)throw MediaHttp(c.responseCode)
  if(c.contentLengthLong>limit)throw MediaLimit()
  c.inputStream.use{input->
   val total=c.contentLengthLong;val buf=ByteArray(65536);var n=0
   while(true){checkActive();val read=input.read(buf);if(read<0)break;n+=read;if(n>limit)throw MediaLimit();out.write(buf,0,read);progress?.invoke(n,total)}
   if(c.contentLengthLong>=0&&n.toLong()!=c.contentLengthLong)throw EOFException()
  }
 }finally{c.disconnect()}
}
internal fun parseNeteaseFreeTrial(freeTrialInfo: JsonElement?): Pair<Boolean, Long> {
    if (freeTrialInfo == null || freeTrialInfo == JsonNull) return false to 0L
    val startSec = (freeTrialInfo as? JsonObject)?.get("start")?.jsonPrimitive?.longOrNull ?: 0L
    return true to (startSec.coerceAtLeast(0L) * 1000L)
}
