package io.github.currencortex.music.core.netease
import java.util.UUID
import CloudAccount
import kotlinx.coroutines.*

// Mac keeps an independent in-memory session per login attempt, never an Android vault.
internal class NeteaseCredential(val cookies:Map<String,String> = emptyMap(),
 val profile:CloudAccount?=null,val deviceId:String=UUID.randomUUID().toString(),val stale:Boolean=false){val loggedIn get()=profile!=null}
internal class NeteaseSession(val credential:NeteaseCredential,val revision:Long)
class NeteaseSessionStore {
 internal fun restore(cookies:Map<String,String>,profile:CloudAccount,device:String){
  require(profile.uid>0&&!cookies["MUSIC_U"].isNullOrBlank());current=NeteaseSession(NeteaseCredential(cookies,profile,device),1)
 }
 @Volatile private var current=NeteaseSession(NeteaseCredential(),0)
 internal data class Status(val value:NeteaseCredential)
 internal val state get()=Status(current.credential)
 @Synchronized internal fun clear(){current=NeteaseSession(NeteaseCredential(),current.revision+1)}
 internal fun snapshot()=current
 internal fun check(expected:NeteaseSession){
  if(expected.revision!=current.revision)throw CancellationException("Session changed")
 }
 @Synchronized internal fun login(cookies:Map<String,String>,profile:CloudAccount,expected:NeteaseSession,beforeCommit:()->Unit={}){
  check(expected);beforeCommit()
  require(profile.uid>0&&!cookies["MUSIC_U"].isNullOrBlank())
  current=NeteaseSession(NeteaseCredential(cookies,profile,current.credential.deviceId),current.revision+1)
 }
 @Synchronized internal fun updateCookies(changed:Map<String,String>,expected:NeteaseSession){
  check(expected)
  if(changed.isEmpty())return
  val old=current.credential
  val merged=old.cookies+changed.filterValues{it.isNotBlank()}
  current=NeteaseSession(NeteaseCredential(merged,old.profile,old.deviceId,old.stale),
    current.revision+if(old.cookies["MUSIC_U"]==merged["MUSIC_U"])0 else 1)
 }
 @Synchronized internal fun markStale(expected:NeteaseSession){
  check(expected)
  current=NeteaseSession(NeteaseCredential(deviceId=current.credential.deviceId,stale=true),current.revision+1)
 }
}
