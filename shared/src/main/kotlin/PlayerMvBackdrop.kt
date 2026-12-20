import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import io.github.currencortex.music.feature.mv.*
import kotlinx.coroutines.*
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import java.nio.*

internal suspend fun NetEase.backdrop(id:Long,tier:Int):String{
 val url=call("mv/url","id" to "$id","r" to "$tier").obj("data").v("url").replaceFirst("http://","https://")
 val uri=java.net.URI(url)
 require(uri.scheme=="https"&&uri.userInfo==null&&uri.port in listOf(-1,443)&&uri.host?.let{it.endsWith(".vod.126.net")||it.endsWith(".music.126.net")}==true)
 return url
}
internal fun Library.hasVideo()=current?.song?.hasMv==true||movie()!=null
@Composable fun PlayerMvBackdrop(s:Library){
 val t=s.current?:return
 val local=remember(t.file,s.opt.movies[s.key],s.opt.on("停用动态封面")){s.movie()}
 val id=t.song.mv
 var frame by remember(id,t.file,local){mutableStateOf<ImageBitmap?>(null)}
 var bars by remember(id,t.file,local){mutableStateOf(MvBlackBars())}
 LaunchedEffect(id,t.file,local,s.desk.api){
  val client=s.desk.api
  val tried=mutableSetOf<String>()
  for(tier in if(local!=null)listOf(0) else if(id>0)listOf(t.song.videoQuality,1080,720,480,240).distinct() else emptyList()){
   try{
    val src=local?.absolutePath?:withTimeoutOrNull(8000){client.backdrop(id,tier)}?:continue
    if(!tried.add(src))continue
    withContext(Dispatchers.Default){
     val handle=Audio.mvOpen(src)
     if(handle==0L)return@withContext
     try{
      var last=-10.0
      var seen=System.nanoTime()
      var count=0
      val crop=MvBlackBarConsensus()
      while(isActive){
       val pos=s.pos+t.clipStartMs/1000.0
       val speed=if(s.playing)s.opt.num("倍速") else 0f
       val jump=kotlin.math.abs(pos-last)>.6
       val raw=Audio.mvFrame(handle,pos,speed,jump)
       last=pos
       if(raw!=null){
        if(raw.size<8)break
        seen=System.nanoTime()
        val buf=ByteBuffer.wrap(raw).order(ByteOrder.nativeOrder())
        val w=buf.int;val h=buf.int
        if(count++%12==0&&count<150){
         val pixels=IntArray(w*h);buf.asIntBuffer().get(pixels)
         crop.add(detectMvBlackBars(pixels,w,h))?.let{bars=it}
        }
        frame=org.jetbrains.skia.Image.makeRaster(ImageInfo(w,h,ColorType.BGRA_8888,ColorAlphaType.PREMUL),raw.copyOfRange(8,raw.size),w*4).use{it.toComposeImageBitmap()}
       }else if(speed==0f&&frame!=null)seen=System.nanoTime()
       else if(System.nanoTime()-seen>10_000_000_000L)break
       delay(if(speed==0f&&frame!=null)120L else 40L)
      }
     }finally{Audio.mvClose(handle)}
    }
   }catch(e:CancellationException){throw e}catch(_:Exception){}
   frame=null
  }
  ensureActive();s.mv=false;s.info("当前歌曲暂无可用 MV，已恢复原背景")
 }
 frame?.let{img->
  Image(img,null,Modifier.fillMaxSize().graphicsLayer{scaleX=1/bars.width;scaleY=1/bars.height},contentScale=ContentScale.Crop)
  Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(.28f,.14f,.62f,.82f).map{Color.Black.copy(alpha=it)})))
 }
}
