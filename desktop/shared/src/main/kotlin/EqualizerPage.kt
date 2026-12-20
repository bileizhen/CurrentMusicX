import androidx.compose.ui.platform.testTag
import io.github.currencortex.music.ui.theme.*
import io.github.currencortex.music.feature.player.*
import io.github.currencortex.music.feature.lyrics.ui.AppleMusicLyrics
import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import io.github.currencortex.music.data.settings.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.runtime.*
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import io.github.currencortex.music.ui.component.nativeui.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import androidx.compose.ui.awt.ComposeWindow
import io.github.currencortex.music.core.media.PlaybackMode
import java.awt.Frame
import java.awt.Dimension
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.*
import java.io.File
import kotlinx.coroutines.*
import kotlin.math.*

import androidx.compose.ui.graphics.drawscope.Stroke
import java.util.Locale

fun Library.changeEQ(settings:EqualizerSettings,save:Boolean=true){
 val next=settings.normalized()
 if(next!=opt.eq){
  if(next.enabled&&Audio.cmd(12)!=0.0){
   if(current?.let{desk.transferring(it.file)}==true){info("音频缓冲完成后可开启均衡器");return}
   useCompleteFile()
  }
  eqAvailable=Audio.eq(next.enabled,next.gains.toIntArray())
  if(!eqAvailable){info("本曲不支持均衡器，已保留原声");return}
  opt.eq=next
 }
 if(save)store()
}
fun Library.preset(p:EqualizerPreset)=changeEQ(opt.eq.copy(preset=p,gains=p.gains))

// EqualizerScreen frequency controls and response preview from CurrentMusicX.
@Composable fun EqualizerPage(s:Library){
 val eq=s.opt.eq
 val preview=eq.gains
 val curve=preview.map{animateFloatAsState(it.toFloat(),tween(200,easing=LinearOutSlowInEasing))}
 val hint=secondary;val curveColor=accent
 Row(Modifier.fillMaxWidth().padding(horizontal=10.dp),verticalAlignment=Alignment.CenterVertically){
  Column(Modifier.weight(1f)){
   Label("开启均衡器",16,white,bold)
   Label(when{!s.eqAvailable->"本曲不支持，当前播放原声";!eq.enabled->"原声播放";s.current==null->"选曲后生效";else->"已启用 · "+eq.preset.label},12,secondary)
  }
  GlassSwitch(eq.enabled,{s.changeEQ(eq.copy(enabled=it))})
 }

 var menu by remember{mutableStateOf(false)}
 Entry("预设",eq.preset.label+"  ﹀"){menu=!menu}
 AnimatedVisibility(menu){
  Column{
   EqualizerPreset.entries.filter{it!=EqualizerPreset.CUSTOM}.chunked(3).forEach{row->
    Row(Modifier.padding(vertical=4.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
     row.forEach{p->Pill(p.label,p==eq.preset){s.preset(p);menu=false}}
    }
   }
  }
 }
 Entry("恢复平直","将各频段恢复为 0 dB"){s.preset(EqualizerPreset.FLAT)}
                Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Canvas(Modifier.fillMaxWidth().height(96.dp).testTag("equalizer_curve")) {
                    val inset = 10.dp.toPx()
                    val width = size.width - inset * 2
                    val height = size.height - inset * 2
                    listOf(0f, .5f, 1f).forEach { fraction ->
                        val y = inset + height * fraction
                        drawLine(hint.copy(alpha = .18f), Offset(inset, y), Offset(size.width - inset, y), 1.dp.toPx())
                    }
                    val path = Path()
                    curve.forEachIndexed { index, state ->
                        val gain=state.value
                        val point = Offset(inset + width * index / 4f, inset + height * (1200 - gain) / 2400f)
                        if (index == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
                        drawCircle(curveColor, 3.dp.toPx(), point)
                    }
                    drawPath(path, curveColor, style = Stroke(2.dp.toPx()))
                }
 }

 EqualizerSettings.FREQUENCIES.forEachIndexed{i,hz->
  Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
    Label(if(hz>=1000)String.format(Locale.ROOT,"%.1f kHz",hz/1000f) else "$hz Hz",m=Modifier.width(74.dp))
   GlassSlider(preview[i]/100f,{v->s.changeEQ(s.opt.eq.withBand(i,v.roundToInt()*100),false)},
    Modifier.weight(1f),enabled=true,valueRange=-12f..12f,steps=23,
    onValueChangeFinished={s.store()},onValueChangeCancelled={s.store()})
   Label(String.format(Locale.ROOT,"%+.1f dB",preview[i]/100f),12,secondary,m=Modifier.padding(start=12.dp).width(62.dp))
  }
 }
 Group("自定义预设")
 for(slot in 1..3){
  val name="预设 $slot"
  val saved=EqualizerSettings.FREQUENCIES.indices.mapNotNull{s.opt.scores["eq.$slot.$it"]?.toInt()}
  Row(Modifier.fillMaxWidth().padding(8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
   Label(name,14,white,m=Modifier.weight(1f))
   if(saved.size==eq.gains.size){
    Pill("应用",saved==eq.gains){s.changeEQ(eq.copy(enabled=true,preset=EqualizerPreset.CUSTOM,gains=saved))}
    Pill("清除"){saved.indices.forEach{s.opt.scores.remove("eq.$slot.$it")};s.store()}
   }
   Pill(if(saved.isEmpty())"保存当前曲线" else "覆盖"){eq.gains.forEachIndexed{i,g->s.opt.scores["eq.$slot.$i"]=g.toFloat()};s.store()}
  }
 }
}
