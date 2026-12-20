import io.github.currencortex.music.ui.theme.*
import io.github.currencortex.music.feature.player.*
import io.github.currencortex.music.feature.lyrics.ui.AppleMusicLyrics
import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import io.github.currencortex.music.data.settings.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.runtime.*
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import io.github.currencortex.music.ui.component.nativeui.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import androidx.compose.ui.awt.ComposeWindow
import io.github.currencortex.music.core.media.PlaybackMode
import java.awt.Frame
import java.awt.Dimension
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.*
import java.io.File
import kotlinx.coroutines.*
import kotlin.math.*

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
internal fun playerSheetElementArc(start: Rect, end: Rect, progress: Float, anchorTopLeft: Boolean = false): Rect {
    val p = progress.coerceIn(0f, 1f)
    val horizontal = 1 - (1 - p) * (1 - p)
    val vertical = p * p
    val startAnchor = if (anchorTopLeft) start.topLeft else start.center
    val endAnchor = if (anchorTopLeft) end.topLeft else end.center
    val position = Offset(startAnchor.x * (1 - horizontal) + endAnchor.x * horizontal,
        startAnchor.y * (1 - vertical) + endAnchor.y * vertical)
    val size = Size(start.width * (1 - vertical) + end.width * vertical,
        start.height * (1 - vertical) + end.height * vertical)
    return Rect(if (anchorTopLeft) position else position - Offset(size.width / 2, size.height / 2), size)
}
class CoverBounds{
 var small by mutableStateOf(Rect.Zero)
 var big by mutableStateOf(Rect.Zero)
 var progress by mutableFloatStateOf(1f)
 val moving get()=progress>0f&&progress<1f&&!small.isEmpty&&!big.isEmpty
}
val LocalFlight=staticCompositionLocalOf<CoverBounds>{error("Missing cover bounds")}
@Composable fun FlightLayer(s:Library,b:CoverBounds){
 if(!b.moving)return
 val rect=playerSheetElementArc(b.small,b.big,b.progress)
 val density=LocalDensity.current
 Box(Modifier.offset{IntOffset(rect.left.roundToInt(),rect.top.roundToInt())}.size(with(density){rect.width.toDp()})){
  Cover(s.current,Modifier.fillMaxSize(),10)
 }
}
@Composable fun MiniBar(s:Library,frame:Frame,mod:Modifier){
 val b=LocalFlight.current
 val t=s.current
 val threshold=with(LocalDensity.current){48.dp.toPx()}
 var drag by remember{mutableFloatStateOf(0f)}
 val shift by animateFloatAsState(drag.coerceIn(-threshold*2,threshold*2)*.15f,tween(90))
 val trackInk=white;val fillInk=accent
 fun expand(){s.mini=false;s.tab=s.resumeTab}
 Box(mod.glassSurface(LocalGlassBackdrop.current,CircleShape)){
  Canvas(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal=24.dp).height(2.5.dp)){
   val ratio=if(s.dur>0)(s.pos/s.dur).toFloat() else 0f
   drawLine(trackInk.copy(.12f),Offset(0f,center.y),Offset(size.width,center.y),size.height,StrokeCap.Round)
   if(ratio>0)drawLine(fillInk.copy(.85f),Offset(0f,center.y),Offset(size.width*ratio,center.y),size.height,StrokeCap.Round)
  }
  Row(Modifier.height(56.dp).padding(horizontal=10.dp),verticalAlignment=Alignment.CenterVertically){
   Cover(t,Modifier.size(42.dp).onGloballyPositioned{b.small=it.boundsInRoot()}.graphicsLayer{alpha=if(b.moving)0f else 1f}.clip(RoundedCornerShape(8.dp)).tap("展开播放器"){expand()},8)
   val line by remember(s.lyrics,s.key){derivedStateOf{
    val at=(s.pos*1000).toLong()+s.lyricOffset
    s.lyrics.lastOrNull{at in it.startTimeMs until it.endTimeMs}?.text
   }}
   Column(Modifier.weight(1f).fillMaxHeight().pointerInput(t){
    detectHorizontalDragGestures(onDragStart={drag=0f},onDragCancel={drag=0f},onDragEnd={
     if(abs(drag)>=threshold)s.step(drag<0);drag=0f
    }){change,dx->change.consume();drag+=dx}
   }.clip(RoundedCornerShape(8.dp)).tap("展开播放器"){expand()}.padding(horizontal=12.dp).graphicsLayer{translationX=shift},verticalArrangement=Arrangement.Center){
    Label(t?.song?.name?:"导入音乐",14,white,FontWeight.Medium)
    androidx.compose.material.Text(line?:t?.song?.artists.orEmpty(),fontSize=12.sp,color=secondary,
    fontFamily=if(line==null)LocalAppFont.current else LocalSongFont.current,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
   }
   @Composable fun control(icon:String,title:String,diameter:Int,size:Int,action:()->Unit){
    ElasticPress{Box(Modifier.size(diameter.dp).clip(CircleShape).tap(title,action),contentAlignment=Alignment.Center){
     Box(Modifier.size(size.dp)){Symbol(icon,white)}
    }}
   }
   control("skip_previous_fill1","上一首",42,20){s.step(false)}
   control(if(s.playing)"pause_fill1" else "play_arrow_fill1",if(s.playing)"暂停" else "播放",44,28){if(t!=null)s.toggle() else s.choose(frame)}
   control("skip_next_fill1","下一首",42,20){s.step(true)}
   Box(Modifier.rotate(180f)){control("keyboard_arrow_down","展开播放器",42,22){expand()}}
  }
 }
}
