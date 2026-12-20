import io.github.currencortex.music.data.lx.desktopTrust
import androidx.compose.runtime.*
import io.github.currencortex.music.core.download.MediaDownloadTransfer
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import okhttp3.*

internal const val currentDesktopVersion="1.6.31"
private const val origin="bileizhen/CurrentMusicX"
private const val maxInstaller=600L*1024*1024
private val updateHttp by lazy{OkHttpClient.Builder().desktopTrust().followSslRedirects(false).cookieJar(CookieJar.NO_COOKIES).build()}
internal data class DesktopRelease(val version:String,val name:String,val url:String,val sha:String,val size:Long)
private fun versionNumber(version:String)=version.split('.').fold(0L){a,b->a*100000+b.toLong()}

internal fun desktopRelease(data:JsonArray,windows:Boolean):DesktopRelease?{
 val suffix=if(windows)"Windows-x64-Setup.exe" else "arm64.dmg"
 val filename=Regex("CurrentMusic-([0-9]{1,5}\\.[0-9]{1,5}\\.[0-9]{1,5})-"+Regex.escape(suffix))
 return data.flatMap{entry->
  val r=entry.jsonObject
  if(r.v("draft")!="false"||r.v("prerelease")!="false")return@flatMap emptyList()
  r["assets"]?.jsonArray.orEmpty().mapNotNull{item->
   val asset=item.jsonObject
   val name=asset.v("name")
   val version=filename.matchEntire(name)?.groupValues?.get(1)?:return@mapNotNull null
   val size=asset.v("size").toLongOrNull()?:return@mapNotNull null
   val url=asset.v("browser_download_url")
   val hash=asset.v("digest")
   if(size !in 1..maxInstaller||!hash.matches(Regex("sha256:[0-9a-f]{64}"))||
    !url.startsWith("https://github.com/$origin/releases/download/")||!url.endsWith("/$name"))return@mapNotNull null
   DesktopRelease(version,name,url,hash.substringAfter(':'),size)
  }
 }.maxByOrNull{versionNumber(it.version)}
}

internal fun checkDesktopRelease(windows:Boolean):DesktopRelease?{
 val request=Request.Builder().url("https://api.github.com/repos/$origin/releases?per_page=30")
  .header("Accept","application/vnd.github+json").header("User-Agent","CurrentMusic-Desktop").build()
 return updateHttp.newCall(request).execute().use{
  check(it.isSuccessful)
  desktopRelease(Json.parseToJsonElement(requireNotNull(it.body).string()).jsonArray,windows)
 }
}

internal fun DesktopRelease.verify(file:File){
 require(file.length()==size)
 val digest=MessageDigest.getInstance("SHA-256")
 file.inputStream().use{input->
  val buf=ByteArray(65536)
  while(true){
   val count=input.read(buf)
   if(count<0)break
   digest.update(buf,0,count)
  }
 }
 require(digest.digest().joinToString(""){"%02x".format(it)}==sha)
}

@Composable internal fun DesktopUpdates(d:TabletModel){
 val scope=rememberCoroutineScope()
 var job by remember{mutableStateOf<Job?>(null)}
 var status by remember{mutableStateOf("")}
 var release by remember{mutableStateOf<DesktopRelease?>(null)}
 var ready by remember{mutableStateOf<File?>(null)}
 val windows=System.getProperty("os.name").startsWith("Windows")
 fun task(action:suspend ()->Unit){
  job=scope.launch{
   try{action()}catch(e:CancellationException){status="已取消";throw e}
   catch(_:Exception){status="更新检查、下载或校验失败，请稍后重试"}
   finally{job=null}
  }
 }
 Entry(if(job!=null)"取消更新" else "检查桌面版更新",currentDesktopVersion){
  if(job!=null)job?.cancel() else task{
   status="正在检查 GitHub 正式版本…";release=null;ready=null
   val latest=withContext(Dispatchers.IO){checkDesktopRelease(windows)}
   status=when{
    latest==null->"上游暂无可验证的本系统安装包"
    versionNumber(latest.version)<=versionNumber(currentDesktopVersion)->"已是最新桌面版"
    else->{release=latest;"发现新版本 · "+latest.version}
   }
  }
 }
 if(status.isNotBlank())Group(status)
 release?.let{next->
  if(job==null){
   val file=ready
   if(file==null)Entry("下载并校验 "+next.version,"${next.size/1048576} MB"){
    task{
     status="正在下载…"
     ready=withContext(Dispatchers.IO){
      val folder=File(support,"Updates").apply{mkdirs()}
      val target=File(folder,next.name)
      val part=Files.createTempFile(folder.toPath(),"update-",".part").toFile()
      try{
       MediaDownloadTransfer(updateHttp).fetch(next.url,part,next.size){n,_->status="正在下载 · ${n*100/next.size}%"}
       next.verify(part)
       ensureActive()
       Files.move(part.toPath(),target.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING)
       target
      }finally{part.delete()}
     }
     status="SHA-256 校验通过，安装前请退出流声音乐"
    }
   }else Entry(if(windows)"打开更新安装程序" else "打开更新磁盘映像",next.version){
    task{
     withContext(Dispatchers.IO){next.verify(file)}
     d.openExternal(file.absolutePath)
    }
   }
  }
 }
}
