import kotlinx.coroutines.*
import kotlinx.serialization.json.*
internal fun JsonObject.loginProfile():CloudAccount?{
 for(p in listOf(obj("profile"),obj("data").obj("profile"))){
  val id=p.v("userId").toLongOrNull()?.takeIf{it>0}?:continue
  return CloudAccount(id,p.v("nickname").ifBlank{"网易云用户"},p.v("avatarUrl"))
 }
 return null
}
internal class MusicFailure(val status:String):Exception()
internal suspend fun readApprovedAccount(read:suspend ()->CloudAccount,waitMs:Long=800):CloudAccount{
 repeat(3){attempt->
  try{return withContext(Dispatchers.IO){read()}}
  catch(e:CancellationException){throw e}
  catch(e:Exception){
   if(attempt==2)throw e
   delay(waitMs*(attempt+1))
  }
 }
 error("unreachable")
}

internal fun validMobile(phone:String,country:String)=phone.matches(Regex("[0-9]{5,15}"))&&country.matches(Regex("[0-9]{1,4}"))
internal fun JsonObject.acceptSms(){
 val status=v("code")
 if(status!="200"||listOf("data","ok").any{(get(it) as? JsonPrimitive)?.booleanOrNull==false})
  throw MusicFailure(status.takeIf{it!="200"&&it.matches(Regex("[0-9]{1,8}"))}?:"响应异常")
}
internal fun loginMessage(status:String)=when(status){
 "8821"->"网易云未通过本次登录请求（8821），请尝试其他登录方式"
 "406","429","HTTP 429"->"操作过于频繁，请稍后再试"
 "503"->"验证码无效或已过期（503）"
 else->"网易云未完成验证（"+status.ifBlank{"响应异常"}+"）"
}
