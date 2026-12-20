import androidx.compose.runtime.*
import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.core.netease.*
import kotlinx.serialization.*
import kotlinx.serialization.json.Json
import java.nio.file.*
import com.sun.jna.platform.win32.Crypt32Util

/** Windows DPAPI, scoped to the current Windows user. */
class LocalSessions:TokenStore {
 internal fun platform(id:String):TokenStore {
  require(id in setOf("qq","kugou","bili","qishui"))
  val key="platform-$id"
  return object:TokenStore {
   override fun read()=load(key)
   override fun write(token:String)=save(key,token)
   override fun clear()=save(key,null)
  }
 }
 private val root=support.toPath().resolve("Sessions-v1")
 var error by mutableStateOf(false)
  private set
 private fun protect(){
  Files.createDirectories(root)
  require(Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS))
 }
 private fun writeFile(path:Path,bytes:ByteArray){
  val temp=Files.createTempFile(root,"save-",".tmp")
  try{
   Files.write(temp,bytes)
   Files.move(temp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
  }finally{Files.deleteIfExists(temp)}
 }
 @Synchronized private fun load(name:String):String?{
  val path=root.resolve(name)
  return try{
   if(Files.notExists(path,LinkOption.NOFOLLOW_LINKS))return null
   protect()
   require(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)&&Files.size(path) in 29L..1048576L)
   val bytes=Files.readAllBytes(path)
   val plain=Crypt32Util.cryptUnprotectData(bytes,name.encodeToByteArray(),1,null)
   try{plain.decodeToString()}finally{plain.fill(0)}
  }catch(_:Exception){error=true;null}
 }
 @Synchronized private fun save(name:String,value:String?){
  try{
   protect()
   if(value==null){Files.deleteIfExists(root.resolve(name));return}
   val plain=value.encodeToByteArray()
   try{writeFile(root.resolve(name),Crypt32Util.cryptProtectData(plain,name.encodeToByteArray(),1,"CurrentMusic",null))}
   finally{plain.fill(0)}
  }catch(_:Exception){error=true}
 }
 override fun read()=load("current")
 override fun write(token:String)=save("current",token)
 override fun clear()=save("current",null)

 @Serializable private class Saved(val profile:CloudAccount,val cookies:Map<String,String>,val device:String)
 internal fun remember(uid:Long,client:NetEase){
  require(uid>0)
  val cred=client.gateway.sessions.snapshot().credential
  if(cred.loggedIn&&!cred.stale)save("music-$uid",Json.encodeToString(Saved(cred.profile!!,cred.cookies,cred.deviceId)))
 }
 internal fun forget(uid:Long){require(uid>0);save("music-$uid",null)}
 internal fun music(uid:Long):NetEase?{
  require(uid>0)
  val raw=load("music-$uid")?:return null
  return try{
   val saved=Json.decodeFromString<Saved>(raw)
   NetEase(NeteaseTransport(NeteaseSessionStore().apply{restore(saved.cookies,saved.profile,saved.device)}))
  }catch(_:Exception){error=true;null}
 }
}
