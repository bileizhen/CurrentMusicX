import io.github.currencortex.music.core.network.*
import io.github.currencortex.music.data.song.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.*
import kotlinx.serialization.json.*
import androidx.compose.runtime.*

data class Playlist(val id: Long, val name: String, val description: String, val cover: String, val source: String,
    val ownerId: Long, val count: Int, val songs: List<Song>, val nativeOwned: Boolean = false, val nativeLiked: Boolean = false, val remoteId: String = "",
    val nativeSubscribed: Boolean = false, val nativeSubscriptionKnown: Boolean = true, val playCount: Long = 0) {
    fun editable(accountId: Long) = source !in setOf("ncm", "netease") && ownerId == accountId && accountId > 0
}

internal class NeteaseLibraryRepository(private val client:NetEase){
 private val api=client.gateway
 private val writeMutex=Mutex()
 private val likesMutex=Mutex()
 private val confirmed=linkedMapOf<Long,Boolean>()
 private var confirmedSession=-1L
 private var likeOwner=-1L
 private var likedIds by mutableStateOf<Set<Long>?>(null)
 fun liked(id:Long)=likedIds?.contains(id)==true
 private suspend fun loadLikes(expected:Long,fresh:Boolean):Set<Long>{
  requestGuard(expected)
  if(!fresh&&likeOwner==expected)likedIds?.let{return it}
  val response=request("likelist",mapOf("uid" to owner().toString()),expected)
  val ids=response["ids"] as? JsonArray?:throw ApiException(ErrorKind.Parse)
  val result=ids.mapTo(linkedSetOf()){it.jsonPrimitive.longOrNull?:throw ApiException(ErrorKind.Parse)}
  if(confirmedSession!=expected)confirmed.clear()
  confirmed.entries.removeAll{(id,on)->(id in result)==on}
  confirmed.filterValues{!it}.keys.forEach{result.remove(it)}
  val synced=confirmed.filterValues{it}.keys.toList().asReversed().toCollection(linkedSetOf())+result
  likeOwner=expected;likedIds=synced
  return synced
 }
 suspend fun likes(fresh:Boolean=false):List<Long>{
  val expected=session()
  return likesMutex.withLock{loadLikes(expected,fresh).toList()}
 }
 // CurrentMusicX NeteaseLibraryRepository.likedPlaylist: hearts define
 // membership; the owned special playlist supplies stable ordering.
 suspend fun likedPlaylist():List<CloudSong> = coroutineScope{
  val expected=session()
  val detail=async{
   try{
    val info=playlists(true).firstOrNull{it.nativeLiked&&it.nativeOwned}?:return@async null
    val raw=request("playlist/detail",mapOf("id" to info.id.toString(),"s" to "0"),expected).obj("playlist")
    raw.takeIf{it.v("id").toLongOrNull()==info.id}
   }catch(e:CancellationException){throw e}catch(_:Exception){null}
  }
  val hearts=likes(true).toSet()
  val raw=detail.await()
  requestGuard(expected)
  val embedded=raw?.rows("tracks").orEmpty().mapNotNull{it.song()}.associateBy{it.id}.toMutableMap()
  val ids=recentHearts(hearts,raw?.rows("trackIds").orEmpty(),embedded.keys)
  val missing=ids.filterNot{it in embedded}
  for(batch in missing.chunked(500)){
   request("song/detail",mapOf("ids" to batch.joinToString(",")),expected).tracks().associateByTo(embedded){it.id}
  }
  requestGuard(expected)
  ids.mapNotNull{embedded[it]}
 }
 suspend fun changeLike(id:Long,desired:Boolean){
  val expected=session()
  likesMutex.withLock{
   val old=loadLikes(expected,false)
   if((id in old)==desired)return@withLock
   try{setLiked(id,desired,expected)}
   catch(e:Exception){likeOwner=-1L;throw e}
   confirmedSession=expected
   confirmed.remove(id);confirmed[id]=desired
   likedIds=if(desired)linkedSetOf(id)+old else old-id
  }
 }
 var revision by mutableLongStateOf(0L)
 private set
 private fun session()=api.sessions.snapshot().revision
 private fun invalidate(){revision++}
 private fun owner(fresh:Boolean=false)=client.account().uid
 private fun requestGuard(expected:Long){
  if(session()!=expected||!client.hasLogin())throw ApiException(ErrorKind.NeteaseSessionChanged)
 }
 private suspend fun request(path:String,query:Map<String,String>,expected:Long):JsonObject{
  requestGuard(expected)
  val data=api.request("GET","ncm/$path",query,null,expectedRevision=expected).jsonObject
  requestGuard(expected)
  return data
 }
 private fun songId(song:Song?)=song?.takeIf{!it.video&&it.musicSource==MusicSource.NETEASE}?.id?.takeIf{it>0}
 suspend fun setLiked(songId:Long,liked:Boolean,expected:Long=session(),song:Song?=null,expectedUid:Long=owner()){
  requestGuard(expected)
  require(owner()==expectedUid&&songId>0)
  request("like",mapOf("id" to "$songId","like" to "$liked"),expected)
  invalidate()
 }
    suspend fun playlists(fresh: Boolean = false): List<Playlist> = withContext(Dispatchers.Default) {
        val expectedOwner = session()
        val uid = owner(fresh)
        if (expectedOwner != session()) throw ApiException(ErrorKind.NeteaseSessionChanged)
        run { val expected=expectedOwner
            if (expected != expectedOwner) throw ApiException(ErrorKind.NeteaseSessionChanged)
            val result = mutableListOf<Playlist>()
            var offset = 0
            do {
                val response = request("user/playlist", mapOf("uid" to "$uid", "limit" to "100", "offset" to "$offset"), expected)
                val page = response["playlist"] as? JsonArray ?: throw ApiException(ErrorKind.Parse)
                result += page.mapNotNull { (it as? JsonObject)?.toPlaylist(uid) }
                offset += page.size
                val more = response["more"]?.jsonPrimitive?.booleanOrNull == true
                if (!more || page.isEmpty()) break
            } while (true)
            result.distinctBy { it.id }
        }
    }
    suspend fun add(id: Long, song: Song) = addAll(id, listOf(song))
    suspend fun addAll(id: Long, songs: List<Song>) = writeMutex.withLock {
        require(songs.isNotEmpty() && songs.size <= 1000)
        val tracks = songs.associateBy { songId(it) ?: throw ApiException(ErrorKind.NotFound) }
        val expected = session()
        val uid = owner(fresh = true)
        val target = playlists(fresh = true).firstOrNull { it.id == id && it.ownerId == uid && it.nativeOwned }
            ?: throw ApiException(ErrorKind.Forbidden)
        if (expected != session()) throw ApiException(ErrorKind.NeteaseSessionChanged)
        try {
            if (target.nativeLiked) tracks.forEach { (songId, song) ->
                setLiked(songId, true, expected, song, expectedUid = uid)
            }
            else request("playlist/tracks", mapOf("pid" to "$id", "tracks" to tracks.keys.joinToString(","), "op" to "add", "confirm" to "1"), expected)
        } finally { invalidate() }
    }
    suspend fun create(name: String) = writeMutex.withLock {
        require(name.trim().isNotBlank())
        val expected = session(); owner(fresh = true)
        request("playlist/create", mapOf("name" to name.trim()), expected)
        invalidate()
    }
    private suspend fun editable(id: Long, expected: Long) {
        val uid = owner(fresh = true)
        if (expected != session() || playlists(fresh = true).none {
            it.id == id && it.ownerId == uid && it.nativeOwned && !it.nativeLiked
        }) throw ApiException(ErrorKind.Forbidden)
    }
    suspend fun rename(id: Long, name: String) = writeMutex.withLock {
        require(name.trim().isNotBlank()); val expected = session(); editable(id, expected)
        request("playlist/name/update", mapOf("id" to "$id", "name" to name.trim()), expected); invalidate()
    }
    suspend fun delete(id: Long) = writeMutex.withLock {
        val expected = session(); editable(id, expected)
        request("playlist/delete", mapOf("id" to "$id"), expected); invalidate()
    }
    suspend fun subscribe(id: Long) = writeMutex.withLock {
        require(id > 0)
        val expected = session()
        val uid = owner(fresh = true)
        if (expected != session()) throw ApiException(ErrorKind.NeteaseSessionChanged)
        val response = request("playlist/detail", mapOf("id" to "$id", "s" to "0"), expected)
        val target = (response["playlist"] as? JsonObject)?.toPlaylist(uid)
            ?: throw ApiException(ErrorKind.Parse)
        if (target.id != id) throw ApiException(ErrorKind.Parse)
        if (target.nativeOwned || target.nativeLiked) throw ApiException(ErrorKind.Forbidden)
        if (!target.nativeSubscribed) {
            request("playlist/subscribe", mapOf("id" to "$id", "t" to "1"), expected)
        }
        invalidate()
    }
    suspend fun unsubscribe(id: Long) = writeMutex.withLock {
        val expected = session()
        owner(fresh = true)
        val target = playlists(fresh = true).firstOrNull { it.id == id }
            ?: throw ApiException(ErrorKind.Forbidden)
        if (expected != session()) throw ApiException(ErrorKind.NeteaseSessionChanged)
        if (target.nativeOwned || target.nativeLiked) throw ApiException(ErrorKind.Forbidden)
        request("playlist/subscribe", mapOf("id" to "$id", "t" to "2"), expected)
        invalidate()
    }
    suspend fun remove(id: Long, song: Song) = writeMutex.withLock {
        val songId = songId(song) ?: throw ApiException(ErrorKind.NotFound)
        val expected = session(); editable(id, expected)
        request("playlist/tracks", mapOf("pid" to "$id", "tracks" to "$songId", "op" to "del"), expected); invalidate()
    }
    private fun JsonObject.toPlaylist(uid: Long): Playlist? {
        val id = this["id"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0 } ?: return null
        val creator = this["creator"] as? JsonObject
        val owner = creator?.get("userId")?.jsonPrimitive?.longOrNull ?: this["userId"]?.jsonPrimitive?.longOrNull ?: 0
        return Playlist(id, this["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            this["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            this["coverImgUrl"]?.jsonPrimitive?.contentOrNull.orEmpty().replace("http:", "https:"),
            "netease", owner, this["trackCount"]?.jsonPrimitive?.intOrNull ?: 0, emptyList(),
            nativeOwned = owner == uid, nativeLiked = this["specialType"]?.jsonPrimitive?.intOrNull == 5,
            nativeSubscribed = this["subscribed"]?.jsonPrimitive?.booleanOrNull == true)
    }
}

internal fun recentHearts(hearts:Set<Long>,tracks:List<JsonObject>,embedded:Set<Long>):List<Long>{
 val dated=tracks.mapNotNull{row->row.v("id").toLongOrNull()?.takeIf{it in hearts}?.let{it to (row.v("at").toLongOrNull()?:0L)}}
 // Never sort on numeric song IDs. Equal or missing dates retain service order.
 val ordered=(if(dated.isNotEmpty()&&dated.all{it.second>0})dated.sortedByDescending{it.second} else dated)
    .mapTo(linkedSetOf()){it.first}
 if(ordered.isEmpty())ordered.addAll(embedded.filter{it in hearts})
 return hearts.filterNot{it in ordered}+ordered
}
