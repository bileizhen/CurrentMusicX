import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.*
import io.github.currencortex.music.ui.theme.*
import io.github.currencortex.music.feature.player.ConceptBackdrop
import io.github.currencortex.music.feature.lyrics.ui.AppleMusicLyrics
import io.github.currencortex.music.feature.lyrics.model.*
import io.github.currencortex.music.data.settings.LyricsWeight

@Composable fun PlayerBackground(s:Library){
 if(s.opt.on("静态背景"))Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(lerp(Color.Black,s.current?.tint?:accent,.58f),Color(0xff151620)))))
 else ConceptBackdrop(s.current?.song?.cover.orEmpty(),s.current?.pic,s.meter,s.playing,Modifier.fillMaxSize())
}

private fun sampleLyrics()=LyricsDocument(listOf(
 "晚风穿过街角" to "The breeze turns the corner",
 "灯火慢慢亮起" to "Lights come on one by one",
 "听见每一刻的旋律" to "Hear the melody in every moment",
 "脚步也有了节奏" to "Footsteps fall into rhythm",
 "把这首歌留给夜色" to "Leave this song to the night",
 "我们再听一遍" to "Let’s listen once more"
).mapIndexed{i,(text,translation)->
 val start=i*4000L
 val words=text.mapIndexed{j,c->LyricWord(c.toString(),start+j*3600L/text.length,start+(j+1)*3600L/text.length,j,j+1)}
 LyricLine(start,start+4000L,text,words,translation)
})

@Composable fun SyncedLyrics(s:Library){
  val demo=s.lyrics.isEmpty()
  val doc=remember(s.lyrics){if(demo)sampleLyrics() else LyricsDocument(s.lyrics)}
  var sampleTime by remember{mutableLongStateOf(0L)}
  LaunchedEffect(demo){
   if(demo){
    val start=withFrameMillis{it}
    while(true)withFrameMillis{sampleTime=(it-start)%24000L}
   }
  }
  val playing=demo||s.playing
  val seek:(Long)->Unit={if(!demo)s.seek(it/1000.0)}
  val clock=remember(demo){derivedStateOf{if(demo)sampleTime else (s.pos*1000).toLong()}}
  val o=s.opt
  val opts=o.display().copy(wordAnimation=o.on("逐字动画"))
  val offset=if(demo)0L else s.lyricOffset
  val duration=if(demo)24000L else (s.dur*1000).toLong()
  val weight=if(o.on("加粗"))LyricsWeight.ALL else LyricsWeight.NORMAL
  val action:(Int)->Unit={i->copyText(doc.lines[i].text);s.info("已复制歌词")}
  val pic=s.current?.pic
  val palette=remember(pic){
   if(pic==null)io.github.currencortex.music.ui.component.ArtworkGlowPalette.Neutral else{
    val pixels=IntArray(pic.width*pic.height)
    pic.readPixels(pixels)
    io.github.currencortex.music.ui.component.ArtworkGlowPalette.fromPixels(pixels)
   }
  }
  val primary by animateColorAsState(Color(palette.primary),tween(700))
  val secondaryTint by animateColorAsState(Color(palette.secondary),tween(700))
  key(s.key,doc,opts.effect,LocalSongFont.current,LocalAppFont.current){
   if(opts.effect in 1..2)io.github.currencortex.music.feature.lyrics.ui.StagePlayer(doc,clock,offset,duration,opts,o.num("字号"),weight,
    o.on("翻译"),o.on("罗马音"),io.github.currencortex.music.feature.lyrics.ui.LyricsSmokeColors(primary,secondaryTint),playing,seek,action)
   else AppleMusicLyrics(doc,clock,seek,Modifier.fillMaxSize().clipToBounds(),true,o.on("翻译"),o.on("罗马音"),opts.wordAnimation,true,o.num("字号"),weight,offset,opts,duration,playing,action)
  }
}
