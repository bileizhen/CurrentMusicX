import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import io.github.currencortex.music.ui.theme.face
import kotlinx.coroutines.delay

private const val lockLabel="锁定歌词并穿透鼠标"
@OptIn(ExperimentalComposeUiApi::class)
@Composable fun ApplicationScope.FloatingLyrics(s:Library){
 fun hide(){s.opt.flags["桌面悬浮歌词"]=false;s.store()}
 val locked=s.opt.on(lockLabel)
 val size=(s.opt.scores["悬浮字号"]?:26f).coerceIn(16f,42f)
 val state=rememberWindowState(position=WindowPosition(Alignment.BottomCenter),width=760.dp,height=204.dp)
 Window(::hide,title="流声 · 桌面歌词",state=state,transparent=true,undecorated=true,
  resizable=false,focusable=false,alwaysOnTop=true){
  LaunchedEffect(window,locked){
   while(!window.isShowing)delay(25)
   setOverlayInput(window,locked)
  }
  var hover by remember(locked){mutableStateOf(false)}
  val family=s.opt.songFont.takeUnless{it=="跟随软件字体"}?:s.opt.appFont
  val font=remember(family){face(family)}
  val line by remember(s.lyrics,s.key){derivedStateOf{
   val at=(s.pos*1000).toLong()+s.lyricOffset
   s.lyrics.lastOrNull{it.startTimeMs<=at}
  }}
  val words=line?.words.orEmpty()
  val end by remember(line){derivedStateOf{
   val at=(s.pos*1000).toLong()+s.lyricOffset
   words.lastOrNull{it.startTimeMs<=at}?.endOffset?:0
  }}
  val text=line?.text?:s.current?.song?.name.orEmpty()
  val shadow=Shadow(Color.Black.copy(.95f),Offset(0f,2f),6f)
  val style=TextStyle(fontFamily=font,fontWeight=FontWeight(s.opt.weightValue("歌词字重")),
   fontSize=size.sp,textAlign=TextAlign.Center,color=Color.White,shadow=shadow)
  Box(Modifier.fillMaxSize().onPointerEvent(PointerEventType.Enter){hover=true}
   .onPointerEvent(PointerEventType.Exit){hover=false},contentAlignment=Alignment.Center){
   WindowDraggableArea(Modifier.fillMaxSize()){
    Column(Modifier.fillMaxSize().padding(horizontal=22.dp,vertical=12.dp),
     horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
     Text(buildAnnotatedString{
      append(text)
      if(end>0&&s.opt.on("逐字动画"))addStyle(SpanStyle(color=Color(0xff83deff)),0,end.coerceAtMost(text.length))
     },style=style,maxLines=2,overflow=TextOverflow.Ellipsis)
     val translation=line?.translation.orEmpty()
     if(translation.isNotBlank()&&s.opt.on("翻译"))Text(translation,style=style.copy(fontSize=(size*.66f).sp),
      maxLines=1,overflow=TextOverflow.Ellipsis)
    }
   }
   if(hover&&!locked)Row(Modifier.align(Alignment.TopEnd).clip(CircleShape).background(Color.Black.copy(.65f))){
    Text("锁定",Modifier.clickable{s.opt.flags[lockLabel]=true;s.store();s.info("在桌面悬浮歌词设置中解锁")}.padding(9.dp),color=Color.White)
    Text("关闭",Modifier.clickable{hide()}.padding(9.dp),color=Color.White)
   }
  }
 }
}
