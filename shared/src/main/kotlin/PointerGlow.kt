package io.github.currencortex.music.ui.component.nativeui

import androidx.compose.animation.core.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.dp

// Pointer coordinates are read only during drawing. Never consume click/scroll/drag events.
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.pointerGlow(enabled:Boolean=true,dock:Boolean=false):Modifier = if(!enabled)this else composed {
 if(!LocalLiquidGlassEnabled.current)return@composed Modifier
 var point by remember{mutableStateOf(Offset.Zero)}
 var over by remember{mutableStateOf(false)}
 val shine=animateFloatAsState(if(over) .105f else 0f,tween(240),label="cursor light")
 Modifier.onPointerEvent(PointerEventType.Enter){
  it.changes.firstOrNull()?.let{c->point=c.position;over=true}
 }.onPointerEvent(PointerEventType.Move){
  it.changes.firstOrNull()?.let{c->point=c.position;over=true}
 }.onPointerEvent(PointerEventType.Exit){over=false}
 .drawWithContent{
  if(!dock)drawContent()
  if(shine.value>0f && size.minDimension>0f){
   val radius=if(dock)126.dp.toPx() else (size.minDimension*1.4f).coerceIn(32.dp.toPx(),126.dp.toPx())
   val brush=Brush.radialGradient(listOf(Color.White.copy(shine.value),Color.Transparent),point,radius)
   if(dock)drawRect(brush) else drawRoundRect(brush,cornerRadius=CornerRadius(minOf(size.minDimension/2,12.dp.toPx())))
  }
  if(dock)drawContent()
 }
}
