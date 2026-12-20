import io.github.currencortex.music.ui.component.nativeui.pointerGlow
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.pointer.*

// Bound desktop mouse and focus indications to the same geometry as the visible control.
@Composable fun RoundedMenuItem(onClick:()->Unit,content:@Composable RowScope.()->Unit){
 androidx.compose.material.DropdownMenuItem(onClick,Modifier.padding(horizontal=4.dp).clip(RoundedCornerShape(10.dp)).pointerGlow().pointerHoverIcon(PointerIcon.Hand),content=content)
}
@Composable fun RoundIconButton(onClick:()->Unit,modifier:Modifier=Modifier,content:@Composable ()->Unit){
 androidx.compose.material.IconButton(onClick,modifier.clip(CircleShape).pointerGlow().pointerHoverIcon(PointerIcon.Hand),content=content)
}
