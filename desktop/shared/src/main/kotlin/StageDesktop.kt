package io.github.currencortex.music.feature.lyrics.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import io.github.currencortex.music.data.settings.*
import io.github.currencortex.music.feature.lyrics.model.*
import io.github.currencortex.music.feature.lyrics.domain.LyricsSynchronizer

internal val LyricsPerspectiveAngle=SemanticsPropertyKey<Float>("LyricsPerspectiveAngle")
internal fun lyricsFontWeight(mode:LyricsWeight,current:Boolean,strength:Int)=
 if(mode==LyricsWeight.ALL||mode==LyricsWeight.CURRENT&&current)FontWeight(strength.coerceIn(400,900)) else FontWeight.Normal
internal fun Modifier.lyricLineActions(canSeek:Boolean,seek:()->Unit,openActions:()->Unit)=
 combinedClickable(role=Role.Button,onLongClick=openActions,onClick=if(canSeek)seek else openActions)

@Composable internal fun StagePlayer(doc:LyricsDocument,position:State<Long>,offset:Long,duration:Long,options:LyricsDisplayOptions,
 size:Float,weight:LyricsWeight,translation:Boolean,romanization:Boolean,colors:LyricsSmokeColors,playing:Boolean,seek:(Long)->Unit,action:(Int)->Unit){
 val timeline=remember(doc){LyricsSynchronizer(doc)}
 val clock=remember(position,offset){derivedStateOf{LyricsSynchronizer.lyricPosition(position.value,offset)}}
 val target by remember(timeline,clock){derivedStateOf{timeline.scrollTarget(clock.value)}}
 val initial by remember(position){derivedStateOf{position.value==0L}}
 val motion=(rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor?:1f)>0f
 SmokeLyricsStage(doc,target,clock,{LyricsSynchronizer.seekPositionOrNull(it,offset,duration)?.let(seek)},
  Modifier.fillMaxSize(),true,translation,romanization,size.coerceIn(22f,40f),weight,options,
  colors.takeIf{motion&&options.wordAnimation&&(playing||!initial)},options.effect==1,action)
}

// Desktop counterpart of the stage-only path through KaraokeText.
@Composable internal fun KaraokeText(line:LyricLine,position:State<Long>,animateWords:Boolean,modifier:Modifier,
 fontSize:Float,fontWeight:FontWeight,reservedFontWeight:FontWeight,textAlign:TextAlign,
 color:Color=Color.White,lineHeightRatio:Float=1.2f,exposeText:Boolean=true,
 smokeColors:LyricsSmokeColors?=null,smokeFlight:(()->LyricsSmokeFlight?)?=null,
 particleColors:LyricsSmokeColors?=null,particleExitAt:Long?=null){
 val measure=rememberTextMeasurer()
 val family=io.github.currencortex.music.ui.theme.LocalSongFont.current
 val density=LocalDensity.current
 BoxWithConstraints(modifier){
  val w=constraints.maxWidth.coerceAtLeast(1)
  val layouts=remember(line.text,w,density,fontSize,reservedFontWeight,textAlign,lineHeightRatio,measure,family){
   listOf(FontWeight.Normal,reservedFontWeight).map{weight->
    measure.measure(AnnotatedString(line.text),TextStyle(fontFamily=family,fontSize=fontSize.sp,lineHeight=(fontSize*lineHeightRatio).sp,
     textAlign=textAlign,fontWeight=weight,fontSynthesis=if(weight.weight>500)FontSynthesis.Weight else FontSynthesis.None),
     constraints=Constraints(minWidth=w,maxWidth=w))
   }
  }
  val layout=layouts[if(fontWeight==FontWeight.Normal)0 else 1]
  val active by remember(line,position,particleExitAt){derivedStateOf{
   particleExitAt!=null||position.value in line.startTimeMs until line.endTimeMs
  }}
  val particle=particleColors!=null
  val enabled=active&&(particle||smokeColors!=null)
  val fx=remember(line,layout,enabled,particle){
   if(!enabled||w.toLong()*layout.size.height !in 1L..1000000L)null else{
    val glyphs=smokeGlyphs(line,layout)
    if(glyphs.isEmpty())null else{
     val ink=ImageBitmap(w,layout.size.height)
     CanvasDrawScope().draw(density,LayoutDirection.Ltr,Canvas(ink),Size(w.toFloat(),ink.height.toFloat())){drawText(layout,color=Color.White)}
     if(particle)LyricsParticleInk(glyphs,ink) else LyricsSmokeInk(glyphs,ink)
    }
   }
  }
  Canvas(Modifier.fillMaxWidth().height(with(density){layouts.maxOf{it.size.height}.toDp()}).semantics{
   if(exposeText)text=AnnotatedString(line.text)
  }){
   when(fx){
    is LyricsParticleInk->with(fx){draw(position.value,particleColors!!,color,particleExitAt)}
    is LyricsSmokeInk->with(fx){draw(position.value,smokeColors!!,color,smokeFlight?.invoke())}
    else->if(particleExitAt==null)drawText(layout,color=color)
   }
  }
 }
}
fun lyricsFontSynthesis(weight: FontWeight) = if (weight.weight > 500)
    androidx.compose.ui.text.font.FontSynthesis.Weight else androidx.compose.ui.text.font.FontSynthesis.None

@Composable internal fun currentLyricsFontFamily()=io.github.currencortex.music.ui.theme.LocalSongFont.current
