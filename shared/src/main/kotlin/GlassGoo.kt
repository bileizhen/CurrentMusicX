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

@Immutable data class GlassPopupFrame(val bounds: Rect, val radius: Float, val droplet: Rect,
    val content: Float, val glyph: Float, val progress: Float,
    val blend:Float=0f, val frost:Float=2.5f)

internal fun glassSpring(time: Float, stiffness: Float, damping: Float, start: Float = 0f,
    end: Float = 1f, velocity: Float = 0f): Float {
    val omega = sqrt(stiffness); val decay = damping * omega
    val frequency = omega * sqrt((1 - damping * damping).coerceAtLeast(.000001f))
    val offset = start - end
    return end + exp(-decay * time) * (offset * cos(frequency * time) +
        (velocity + decay * offset) / frequency * sin(frequency * time))
}
internal fun glassGooShape(frame: () -> GlassPopupFrame): Shape = PopupShape(frame, Offset.Zero)

private class PopupShape(val frame: () -> GlassPopupFrame, val origin: Offset) : GlassOpticalShape {
    private val blend get()=frame().blend
    private fun distance(rect:Rect,radius:Float,point:Offset):Float {
        val r=min(radius,rect.size.minDimension/2)
        val q=Offset(abs(point.x-rect.center.x)-rect.width/2+r,abs(point.y-rect.center.y)-rect.height/2+r)
        return Offset(max(q.x,0f),max(q.y,0f)).getDistance()+min(max(q.x,q.y),0f)-r
    }
    private fun contains(a:Rect,radius:Float,b:Rect)=listOf(b.topLeft,b.topRight,b.bottomLeft,b.bottomRight)
        .all{distance(a,radius,it)<= -blend}
    override fun opticalGeometry(size:Size,density:Density,direction:LayoutDirection):GlassOpticalGeometry {
        val f=frame()
        val a=f.bounds.translate(-origin);val b=f.droplet.translate(-origin)
        if(contains(a,f.radius,b))return GlassOpticalGeometry(a,f.radius)
        if(contains(b,b.size.minDimension/2,a))return GlassOpticalGeometry(b,b.size.minDimension/2)
        return GlassOpticalGeometry(a,f.radius,b,blend)
    }
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val f=frame(); val a=f.bounds.translate(-origin); val b=f.droplet.translate(-origin)
        // Like gooPairOutline, stop tracing once one pane has absorbed the other.
        if(contains(a,f.radius,b))return Outline.Rounded(RoundRect(a,CornerRadius(f.radius)))
        if(contains(b,b.size.minDimension/2,a))return Outline.Rounded(RoundRect(b,CornerRadius(b.size.minDimension/2)))
        val p=Path().apply { addRoundRect(RoundRect(a, CornerRadius(f.radius))) }
        if(b.width>.1f && b.height>.1f) {
            val other=Path().apply { addOval(b) }
            p.op(p,other,PathOperation.Union)
            if(blend<=.001f)return Outline.Generic(p)
            // goo.dart's _bridge sphere-traces the same smooth minimum as the optical shader.
            // Casting all 128 rays avoids a separate adaptive subdivision cache in Compose.
            fun field(point:Offset):Float {
                val da=distance(a,f.radius,point);val db=distance(b,b.size.minDimension/2,point)
                val h=(.5f+.5f*(db-da)/blend).coerceIn(0f,1f)
                return glassLerp(db,da,h)-blend*h*(1-h)
            }
            val ends=Array(128){Offset.Zero}
            val flows=BooleanArray(128)
            val limit=b.size.maxDimension/2+a.size.maxDimension+blend
            for(i in ends.indices) {
                val angle=i*2*PI/128
                val direction=Offset(cos(angle).toFloat(),sin(angle).toFloat())
                var inside=0f;var ray=0f
                for(iteration in 0..511) {
                    val point=b.center+direction*ray
                    val platter=distance(a,f.radius,point)
                    if(platter< -blend){inside=ray;break}
                    val depth=field(point)
                    if(depth>=0f) {
                        var outside=ray
                        repeat(4) {val middle=(inside+outside)/2
                            if(field(b.center+direction*middle)<0f)inside=middle else outside=middle}
                        break
                    }
                    inside=ray;ray+=max(.5f,min(-depth,platter+blend))
                    if(ray>=limit)break
                }
                ends[i]=b.center+direction*inside
                flows[i]=distance(a,f.radius,ends[i])<blend
            }
            val start=flows.indexOfFirst{!it}.coerceAtLeast(0)
            val bridge=Path();var drawing=false
            for(i in 0..128) {
                val turn=(start+i)%128
                if(flows[turn]) {
                    if(!drawing){bridge.moveTo(b.center.x,b.center.y);drawing=true}
                    bridge.lineTo(ends[turn].x,ends[turn].y)
                }else if(drawing){bridge.close();drawing=false}
            }
            if(drawing)bridge.close()
            p.op(p,bridge,PathOperation.Union)
        }
        return Outline.Generic(p)
    }
}
