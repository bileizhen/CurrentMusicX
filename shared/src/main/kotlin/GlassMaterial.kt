// SPDX-License-Identifier: GPL-3.0-only
// LiquidGlassStyle / liquid_glass.frag adapted from chen08209's upstream project
// @ 7fd417fb9a9a277c6a9339a8ac87f907df7c25f7. See THIRD_PARTY_NOTICES.md.
package io.github.currencortex.music.ui.component.nativeui

import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.layer.*
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.foundation.background
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.*

/** The existing appearance switch controls the full optical material; there is no quality tier UI. */
val LocalDesktopLight=staticCompositionLocalOf{false}
val LocalLiquidGlassEnabled = staticCompositionLocalOf { true }
val LocalGlassBlurEnabled = staticCompositionLocalOf { true }
val LocalGlassBackdrop = staticCompositionLocalOf<Backdrop?> { null }
val LiquidGlassOpticsKey = androidx.compose.ui.semantics.SemanticsPropertyKey<Boolean>("LiquidGlassOptics")

internal interface GlassOpticalShape : Shape {
    fun opticalGeometry(size: Size, density: Density, direction: LayoutDirection): GlassOpticalGeometry
}
internal data class GlassOpticalGeometry(val pane: Rect, val radius: Float,
    val droplet: Rect = Rect.Zero, val blend: Float = 0f,
    val extra: Rect = Rect.Zero, val extraBlend: Float = 0f)


object GlassColors{
 val surfaceContainerHighest=Color(0xff595965)
 val primary=Color(0xff659cf8)
 val labelPrimary=Color.White
 val labelSecondary=Color(0xffd2d3d7)
 val labelOnColor=Color.White
 val cardBackground=Color(0xff242428)
 val sliderBackground=Color.White.copy(.19f)
 val disabledNeutral=Color.White.copy(.08f)
 val disabledProgress=Color.White.copy(.24f)
 val onPrimary=Color.White
 val disabledSliderThumb=Color.Gray
}
class Backdrop(val layers:List<Sampler>)
class Sampler(val layer:GraphicsLayer){var pos by mutableStateOf(Offset.Zero)}
@Composable fun rememberGlassBackdrop():Backdrop{
 val layer=rememberGraphicsLayer()
 return remember(layer){Backdrop(listOf(Sampler(layer)))}
}
@Composable fun rememberCombinedBackdrop(a:Backdrop,b:Backdrop)=remember(a,b){Backdrop(a.layers+b.layers)}
fun Modifier.layerBackdrop(b:Backdrop):Modifier{
 val capture=b.layers.single()
 return onGloballyPositioned{capture.pos=it.positionInRoot()}.drawWithContent{
  capture.layer.record {this@drawWithContent.drawContent()}
  drawLayer(capture.layer)
 }
}
internal fun glassLerp(a:Float,b:Float,t:Float)=a+(b-a)*t
private val program by lazy{
 val source=Backdrop::class.java.getResourceAsStream("/liquid_glass.agsl")!!.bufferedReader().use{it.readText()}
 org.jetbrains.skia.RuntimeEffect.makeForShader(source)
}
@Composable fun Modifier.glassSurface(backdrop:Backdrop?,shape:Shape,menu:Boolean=false,lens:Boolean=false,tint:Color?=null,glow:()->Float={0f},strength:()->Float={1f},dock:Boolean=false):Modifier{
 val dark=!LocalDesktopLight.current
 val surface=if(dark)Color(0xff252528) else Color(0xfff6f8fc)
 if(backdrop==null||!LocalLiquidGlassEnabled.current)return clip(shape).background(surface)
 var pos by remember{mutableStateOf(Offset.Zero)}
 return clip(shape).pointerGlow(!dock && !lens).onGloballyPositioned{pos=it.positionInRoot()}.drawWithCache{
  val radius=when(val outline=shape.createOutline(size,layoutDirection,this)){
   is Outline.Rounded->outline.roundRect.topLeftCornerRadius.x
   else->size.minDimension/2
  }
  val geometry=(shape as? GlassOpticalShape)?.opticalGeometry(size,this,layoutDirection)?:GlassOpticalGeometry(Rect(Offset.Zero,size),radius)
  val paint=Paint()
  val amount=strength()
  val blur=if(lens)null else org.jetbrains.skia.ImageFilter.makeBlur((if(dock&&menu)20f else if(dock)7f else if(menu)12f else 2.5f)*density,(if(dock&&menu)20f else if(dock)7f else if(menu)12f else 2.5f)*density,org.jetbrains.skia.FilterTileMode.CLAMP)
  val filter=org.jetbrains.skia.RuntimeShaderBuilder(program).use{
   it.applyLiquidGlass(geometry,tint?:surface,if(menu)1f else 0f,dark,tint!=null,glow(),lens,amount,amount,false,density,size,dock)
   org.jetbrains.skia.ImageFilter.makeRuntimeShader(it,"content",blur)
  }
  paint.asFrameworkPaint().imageFilter=filter
  onDrawWithContent{
   val canvas=drawContext.canvas
   canvas.saveLayer(Rect(Offset.Zero,size),paint)
   for(sample in backdrop.layers){
    val delta=sample.pos-pos
    translate(delta.x,delta.y){drawLayer(sample.layer)}
   }
   canvas.restore()
   drawContent()
  }
 }
}
private fun org.jetbrains.skia.RuntimeShaderBuilder.applyLiquidGlass(g:GlassOpticalGeometry,tint:Color,
    menu:Float,dark:Boolean,tinted:Boolean,glow:Float,lens:Boolean,amount:Float,material:Float,alert:Boolean,density:Float,size:Size,dock:Boolean) {
    uniform("uDock",if(dock)1f else 0f)
    val pad=0f
    val sf=1f
    val d=density
    val pane=g.pane
    val drop=g.droplet
    val extra=g.extra
    val r=g.radius.coerceIn(0f,pane.size.minDimension/2)
    val pair=if(drop.isEmpty)pane else Rect(min(pane.left,drop.left),min(pane.top,drop.top),
        max(pane.right,drop.right),max(pane.bottom,drop.bottom))
    val union=if(extra.isEmpty)pair else Rect(min(pair.left,extra.left),min(pair.top,extra.top),
        max(pair.right,extra.right),max(pair.bottom,extra.bottom))
    val saturation=if(dock)1.28f else if(lens)1f else if(tinted)1.2f else glassLerp(if(dark)2.84f else 2.08f,if(dark)1.75f else 2f,menu)
    val brightness=if(lens&&dark)1.33f else glassLerp(1f,if(dark)1.8f else 1.1f,menu)
    val opacity=if(dock).30f else if(lens)0f else if(tinted).82f else glassLerp(if(dark).62f else .54f,if(dark).63f else .55f,menu)
    val rim=if(dock).46f else if(lens){if(dark).3f else .6f}else glassLerp(if(tinted){if(dark).14f else .2f}else .28f,0f,menu)
    // LiquidGlassStyle.tinted has its own hairline gains; regular glass uses .25/.75.
    val hairline=if(alert)0f else if(lens).42f else if(dark)0f else if(tinted).34f else .25f
    val sideHairline=if(dock).12f else if(lens).42f else if(tinted){if(dark).73f else .5f}else .75f
    val halfWidth=pane.width/2/d;val halfHeight=pane.height/2/d;val round=r/d
    var lastTurn=0f
    fun turn(along:Float,down:Float):Float {
        lastTurn=max(lastTurn,atan2(halfWidth-min(along*round,halfWidth),halfHeight-min(down*round,halfHeight)))
        return lastTurn
    }
    val t1=turn(1.53f,0f);val t2=turn(1f,0f);val t3=turn(.3f,.3f)
    val t4=turn(0f,1f);val t5=turn(0f,1.5f);val t6=turn(0f,2f)
    // Shader coordinates are dp, input samples are in the padded/downsampled capture's pixels.
    run {
        uniform("uFrame",-pad/d,-pad/d,sf/d,sf/d)
        uniform("uSample",-pad/d,-pad/d,sf/d,sf/d)
        uniform("uPane",pane.center.x/d,pane.center.y/d,pane.width/2/d,pane.height/2/d)
        uniform("uDrop",drop.center.x/d,drop.center.y/d,drop.width/2/d,drop.height/2/d)
        uniform("uExtra",extra.center.x/d,extra.center.y/d,extra.width/2/d,extra.height/2/d)
        uniform("uExtraBlend",g.extraBlend/d)
        uniform("uGeometry",r/d,g.blend/d,if(drop.width>.1f)1f else 0f,sf/d)
        uniform("uHalfMinor",union.size.minDimension/2/d)
        uniform("uOptics",(if(lens)-4.3f else 60f)*amount,
            glassLerp(1f,saturation,material),glassLerp(1f,brightness,material),if(lens)5.5f else 20f)
        uniform("uTint",tint.red,tint.green,tint.blue,opacity*material)
        uniform("uLight",rim*amount,if(lens)1.1f else 1.2f,if(lens)0f else .17f,if(lens)0f else .38f)
        uniform("uEdge",hairline*amount,
            sideHairline*(if(lens)1f else 1-menu)*amount,(if(dark).22f else .16f)*menu*amount,
            (if(lens)0f else if(dark)glassLerp(-.4f,-.53f,menu)else .4f*(1-menu))*material)
        uniform("uLens",if(dock)2.2f else if(lens)6.5f*amount else 0f,if(lens)1.5f*amount else 0f,if(lens).045f*amount else 0f)
        uniform("uGlow",pane.center.x/d,pane.center.y/d,glow.coerceIn(0f,1f)*.16f*amount,pane.height/d/sqrt(2f))
        uniform("uBounds",(size.width+2*pad)/sf,(size.height+2*pad)/sf)
        uniform("uShineTurns0",0f,t1,t2,t3)
        uniform("uShineTurns1",t4,t5,t6,PI.toFloat()/2)
    }
}