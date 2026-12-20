import io.github.currencortex.music.core.network.*
import kotlinx.coroutines.*
import java.net.*
import java.io.IOException
import javax.net.ssl.SSLException

internal fun homeMessage(e:Exception)=when(e){
 is UnknownHostException->"网易云域名解析失败"
 is SSLException->"网易云安全连接失败，请检查系统时间和网络"
 is SocketTimeoutException->"连接网易云超时"
 is ConnectException->"无法连接网易云，请检查网络或代理"
 is ApiException->when(e.kind){
  ErrorKind.NeteaseBindingRequired,ErrorKind.Unauthorized->"网易云登录已过期，请重新登录"
  ErrorKind.RateLimited->"网易云请求频繁，请稍后重试"
  else->"网易云 · "+e.kind.message
 }
 is IOException->"网易云连接中断"
 else->"网易云推荐暂时不可用"
}
// Only retry transient failures of the two read-only home requests.
internal suspend fun <T> homeRequest(fetch:suspend ()->T):T{
 try{return fetch()}
 catch(e:CancellationException){throw e}
 catch(e:Exception){
  val transient=when(e){
   is SSLException->false
   is ApiException->e.status !in 400..499&&e.kind in listOf(ErrorKind.Network,ErrorKind.Timeout,ErrorKind.Server)
   else->e is IOException
  }
  if(!transient)throw e
  delay(650)
  return fetch()
 }
}
