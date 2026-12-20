import androidx.compose.runtime.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.*
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.ByteArrayOutputStream

// CurrentMusicX SongRow.coverRequestUrl, Retina sizes and original-resolution fallback.
fun coverRequestUrl(url: String, pixels: Int): String {
    val parsed = url.toHttpUrlOrNull() ?: return url
    if (parsed.host != "music.126.net" && !parsed.host.endsWith(".music.126.net")) return url
    val size = pixels.coerceIn(32, 3840)
    val builder=parsed.newBuilder().scheme("https").removeAllQueryParameters("param")
    if(size<900)builder.setQueryParameter("param", "${size}y$size")
    return builder.build().toString()
}
fun artwork(url:String,pixels:Int=640):ByteArray{
 val out=ByteArrayOutputStream()
 fetchMedia(coverRequestUrl(url,pixels),out,16000000,artworkOnly=true)
 return out.toByteArray()
}
internal val artIO=Dispatchers.IO.limitedParallelism(5)
private val cache=LinkedHashMap<String,ImageBitmap>(64,.75f,true)
private val sizes=intArrayOf(128,192,256,384,512,640,768,960,1280,1600,2048,2560,3200,3840)
internal fun artSize(edge:Int)=sizes.firstOrNull{it>=edge}?:sizes.last()
internal suspend fun loadArtwork(url:String,size:Int):ImageBitmap{
 val key=coverRequestUrl(url,size)
 synchronized(cache){cache[key]?.let{return it}}
 val bmp=withContext(artIO){
  val bytes=try{artwork(url,size)}catch(e:java.io.IOException){artwork(url,if(size>=900)768 else 1600)}
  org.jetbrains.skia.Image.makeFromEncoded(bytes).use{im->
   require(im.width.toLong()*im.height<=36000000L)
   if(maxOf(im.width,im.height)>4096){
    val ratio=4096f/maxOf(im.width,im.height)
    org.jetbrains.skia.Surface.makeRasterN32Premul((im.width*ratio).toInt().coerceAtLeast(1),(im.height*ratio).toInt().coerceAtLeast(1)).use{surface->
     surface.canvas.scale(ratio,ratio)
     surface.canvas.drawImage(im,0f,0f)
     surface.makeImageSnapshot().toComposeImageBitmap()
    }
   }else im.toComposeImageBitmap()
  }
 }
 synchronized(cache){
  cache[key]=bmp
  while(cache.size>1&&(cache.size>160||cache.values.sumOf{it.width.toLong()*it.height*4}>96L*1024*1024))cache.remove(cache.keys.first())
 }
 return bmp
}
@Composable internal fun DeckArtwork(url:String,m:Modifier,minPixels:Int=0)=key(url){
 var size by remember{mutableIntStateOf(0)}
 var art by remember{mutableStateOf<ImageBitmap?>(null)}
 LaunchedEffect(url,size){
  if(url.isEmpty()||size==0)return@LaunchedEffect
  if(art!=null)delay(150)
  try{art=loadArtwork(url,size)}catch(e:CancellationException){throw e}catch(_:Exception){}
 }
 Box(m.onSizeChanged{size=artSize(maxOf(it.width,it.height,minPixels))}.background(white.copy(.055f)),contentAlignment=Alignment.Center){
  art?.let{Image(it,null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop,filterQuality=FilterQuality.High)}?:IconShape("music",18,subtle)
 }
}

internal fun artMemory(clear:Boolean=false)=synchronized(cache){
 val bytes=cache.values.sumOf{it.width.toLong()*it.height*4}
 if(clear)cache.clear()
 bytes
}
