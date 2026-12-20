import androidx.compose.runtime.*
import io.github.currencortex.music.core.security.TokenStore
import io.github.currencortex.music.core.netease.*
import kotlinx.serialization.*
import kotlinx.serialization.json.Json
import java.nio.file.*
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Local-only storage. The user account's filesystem permissions protect the key. */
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
 private val keyFile=root.resolve("local.key")
 private val random=SecureRandom()
 var error by mutableStateOf(false)
  private set
 private fun access(mode:String)=PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString(mode))
 private fun protect(){
  Files.createDirectories(root,access("rwx------"))
  require(Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS))
  Files.setPosixFilePermissions(root,access("rwx------").value())
 }
 private fun writeFile(path:Path,bytes:ByteArray){
  val temp=Files.createTempFile(root,"save-",".tmp",access("rw-------"))
  try{
   Files.write(temp,bytes)
   Files.move(temp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
  }finally{Files.deleteIfExists(temp)}
 }
 private fun cipher(name:String,mode:Int,iv:ByteArray):Cipher{
  if(mode==Cipher.ENCRYPT_MODE&&Files.notExists(keyFile,LinkOption.NOFOLLOW_LINKS)){
   val key=ByteArray(32).also(random::nextBytes)
   try{
    Files.createFile(keyFile,access("rw-------"))
    Files.write(keyFile,key)
   }finally{key.fill(0)}
  }
  require(Files.isRegularFile(keyFile,LinkOption.NOFOLLOW_LINKS)&&Files.size(keyFile)==32L)
  val key=Files.readAllBytes(keyFile)
  return try{
   Cipher.getInstance("AES/GCM/NoPadding").apply{
    init(mode,SecretKeySpec(key,"AES"),GCMParameterSpec(128,iv))
    updateAAD(name.encodeToByteArray())
   }
  }finally{key.fill(0)}
 }
 @Synchronized private fun load(name:String):String?{
  val path=root.resolve(name)
  return try{
   if(Files.notExists(path,LinkOption.NOFOLLOW_LINKS))return null
   protect()
   require(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)&&Files.size(path) in 29L..1048576L)
   val bytes=Files.readAllBytes(path)
   val plain=cipher(name,Cipher.DECRYPT_MODE,bytes.copyOf(12)).doFinal(bytes,12,bytes.size-12)
   try{plain.decodeToString()}finally{plain.fill(0)}
  }catch(_:Exception){error=true;null}
 }
 @Synchronized private fun save(name:String,value:String?){
  try{
   protect()
   if(value==null){Files.deleteIfExists(root.resolve(name));return}
   val iv=ByteArray(12).also(random::nextBytes)
   val plain=value.encodeToByteArray()
   try{writeFile(root.resolve(name),iv+cipher(name,Cipher.ENCRYPT_MODE,iv).doFinal(plain))}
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
