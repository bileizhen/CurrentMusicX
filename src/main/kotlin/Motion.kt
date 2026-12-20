import androidx.compose.runtime.*
import androidx.compose.ui.graphics.*
import kotlinx.coroutines.*
import kotlinx.coroutines.launch
import java.io.File
import org.jetbrains.skia.*
import org.jetbrains.skia.Image
val movieLibrary=staticCompositionLocalOf<Library?>{null}
fun Library.movie():File?{
 val file=current?.file?:return null
 if(opt.on("停用动态封面"))return null
 return opt.movies[key]?.let(::File)?:listOf("mp4","mov","m4v","MP4","MOV").map{file.resolveSibling(file.nameWithoutExtension+"."+it)}.firstOrNull{it.isFile}
}
fun movieFrame(file:File,pos:Double):ImageBitmap?{
 val bytes=Audio.frame(file.absolutePath,pos)?:return null
 return Image.makeRaster(ImageInfo(576,576,ColorType.BGRA_8888,ColorAlphaType.PREMUL),bytes,2304).use{it.toComposeImageBitmap()}
}
@Composable fun videoArt(t:Track?):ImageBitmap?{
 val s=movieLibrary.current?:return null
 if(t==null||s.current!=t||s.mv)return null
 val file=remember(t,s.opt.movies[s.key],s.opt.on("停用动态封面")){s.movie()}?:return null
 return key(file,t){
  DisposableEffect(file){onDispose{s.scope.launch(Dispatchers.IO){Audio.frame(null,0.0)}}}
  var pic by remember{mutableStateOf<ImageBitmap?>(null)}
  LaunchedEffect(file){
   var last=-1.0
   var misses=0
   while(isActive){
    val now=s.pos
    if(now!=last){
     val start=System.nanoTime()
     val next=withContext(Dispatchers.IO){movieFrame(file,now)}
     if(next!=null){pic=next;misses=0}
     else if(++misses>=3){s.info("动态封面不可用，已使用静态封面");break}
     if(next!=null)last=now
     delay((50-(System.nanoTime()-start)/1000000).coerceAtLeast(5))
    }else delay(60)
   }
  }
  pic
 }
}
fun Library.pickMovie(frame:java.awt.Frame){
 val target=key
 val dialog=java.awt.FileDialog(frame,"选择 MP4、MOV 或 M4V 动态封面")
 dialog.setFilenameFilter{_,f->f.substringAfterLast('.').lowercase() in setOf("mp4","mov","m4v")}
 dialog.isVisible=true;dialog.dispose()
 val file=dialog.files.firstOrNull()?:return
 if(target!=key||target.isEmpty())return
 scope.launch{
  val ok=withContext(Dispatchers.IO){movieFrame(file,0.0)!=null}
  if(target!=key)return@launch
  if(!ok){info("无法读取视频");return@launch}
  opt.movies[key]=file.absolutePath;opt.flags["停用动态封面"]=false;store();panel=""
 }
}
