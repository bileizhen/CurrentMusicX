import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.pointer.*
import java.awt.Frame
import java.awt.event.MouseEvent

// Use screen coordinates: local coordinates move with the window during a drag.
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable internal fun WindowCaption(frame:Frame,modifier:Modifier,floating:Boolean,
                                      maximize:()->Unit,content:@Composable ()->Unit={}){
 val toggle by rememberUpdatedState(maximize)
 Box(modifier.pointerInput(frame,floating){
  awaitPointerEventScope{
   var dx=0
   var dy=0
   var dragging=false
   while(true){
    val event=awaitPointerEvent()
    val mouse=event.nativeEvent as? MouseEvent?:continue
    when(mouse.id){
     MouseEvent.MOUSE_PRESSED->if(mouse.button==MouseEvent.BUTTON1){
      dragging=floating&&mouse.clickCount==1
      dx=mouse.xOnScreen-frame.x
      dy=mouse.yOnScreen-frame.y
      if(mouse.clickCount==2)toggle()
     }
     MouseEvent.MOUSE_DRAGGED->if(dragging&&event.buttons.isPrimaryPressed){
      frame.setLocation(mouse.xOnScreen-dx,mouse.yOnScreen-dy)
     }
     MouseEvent.MOUSE_RELEASED->dragging=false
    }
   }
  }
 },contentAlignment=Alignment.CenterStart){content()}
}
