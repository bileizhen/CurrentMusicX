import androidx.compose.runtime.*
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.*
import io.github.currencortex.music.ui.component.nativeui.*

val LocalRailInset=staticCompositionLocalOf{0.dp}

@OptIn(ExperimentalComposeUiApi::class)
@Composable fun Modifier.dockGlass(backdrop:Backdrop?,shape:Shape,modal:Boolean=false):Modifier{
 return clip(shape).glassSurface(backdrop,shape,dock=true,menu=modal).then(if(LocalDesktopLight.current)Modifier.background(Color.White.copy(.30f)) else Modifier).pointerGlow(dock=true)
}
