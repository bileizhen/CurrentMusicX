import androidx.compose.runtime.*
import io.github.currencortex.music.ui.component.nativeui.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.geometry.Offset
val white:Color @Composable get()=if(LocalDesktopLight.current)Color(0xff191c22) else Color.White
val secondary:Color @Composable get()=white.copy(.63f)
val subtle:Color @Composable get()=white.copy(.44f)
val accent:Color @Composable get()=if(LocalDesktopLight.current)Color(0xff075ec7) else Color(0xffa6cdff)
val paths=mapOf(
"首页" to "M3 10L12 3L21 10V20H15V14H9V20H3Z",
"发现" to "M22 12A10 10 0 1 1 2 12A10 10 0 1 1 22 12 M17 7L14 14L7 17L10 10Z",
"我的" to "M16 7A4 4 0 1 0 8 7A4 4 0 1 0 16 7 M4 21Q4 14 12 14Q20 14 20 21Z",
"设置" to "M3 7H8M14 7H21 M3 17H11M17 17H21 M14 7A3 3 0 1 0 8 7A3 3 0 1 0 14 7 M17 17A3 3 0 1 0 11 17A3 3 0 1 0 17 17",
"back" to "M15 5L8 12L15 19","forward" to "M9 5L16 12L9 19",
"add" to "M5 12H19 M12 5V19",
"heart" to "M12 21C9 18 2 14 2 8C2 2 9 1 12 6C15 1 22 2 22 8C22 14 15 18 12 21Z",
"next" to "M4 5 Q4 3 6 4L17 11Q18 12 17 13L6 20Q4 21 4 19Z M18 4H21V20H18Z",
"prev" to "M20 5Q20 3 18 4L7 11Q6 12 7 13L18 20Q20 21 20 19Z M3 4H6V20H3Z",
"play" to "M5 4 Q5 2 7 3 L21 11Q22 12 21 13L7 21Q5 22 5 20Z",
"pause" to "M5 4H10V20H5Z M14 4H19V20H14Z",
"list" to "M4 7H20 M4 12H20 M4 17H16",
"more" to "M4 12h.1 M12 12h.1 M20 12h.1",
"folder" to "M2 6Q2 4 4 4H9L12 7H20Q22 7 22 9V18Q22 20 20 20H4Q2 20 2 18Z M3 10H21",
"search" to "M17 10A7 7 0 1 0 3 10A7 7 0 1 0 17 10 M15 15L21 21",
"close" to "M6 6L18 18 M6 18L18 6",
"volume" to "M3 9H7L12 5V19L7 15H3Z M16 9Q19 12 16 15 M19 5Q25 12 19 19",
"mute" to "M3 9H7L12 5V19L7 15H3Z M16 10L21 15M21 10L16 15",
"repeat" to "M17 3L20 6L17 9 M20 6H7Q3 6 3 10V12 M7 21L4 18L7 15 M4 18H17Q21 18 21 14V12",
"one" to "M17 3L20 6L17 9 M20 6H7Q3 6 3 10V12 M7 21L4 18L7 15 M4 18H17Q21 18 21 14V12 M10 11L12 9V15",
"shuffle" to "M3 6H6Q9 6 11 10L14 15Q16 18 18 18H21M18 15L21 18L18 21M3 18H6Q8 18 10 15 M14 9Q16 6 18 6H21M18 3L21 6L18 9",
"music" to "M9 18V6L20 3V15 M9 10L20 7 M9 18A3 2.5 0 1 0 3 18A3 2.5 0 1 0 9 18 M20 15A3 2.5 0 1 0 14 15A3 2.5 0 1 0 20 15"
)
@Composable fun IconShape(key:String,size:Int=20,color:Color=white,filled:Boolean=false){
 val p=remember(key){PathParser().parsePathString(paths.getValue(key)).toPath()}
 Canvas(Modifier.size(size.dp)){
  scale(this.size.width/24f,pivot=Offset.Zero){
   drawPath(p,color,style=if(filled||key in listOf("play","pause","next","prev"))Fill else Stroke(if(key=="more")3.7f else 1.85f,cap=StrokeCap.Round,join=StrokeJoin.Round))
  }
 }
}
fun Modifier.tap(label:String,fn:()->Unit)=pointerHoverIcon(PointerIcon.Hand).semantics{contentDescription=label}.pointerGlow().clickable(onClick=fn)
@Composable fun Btn(key:String,label:String,size:Int=20,color:Color=white,fill:Boolean=false,w:Int=36,onClick:()->Unit){
 ElasticPress{Box(Modifier.size(w.dp).clip(CircleShape).tap(label,onClick),contentAlignment=Alignment.Center){IconShape(key,size,color,fill)}}
}
