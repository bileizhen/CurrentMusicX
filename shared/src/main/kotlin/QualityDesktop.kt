import io.github.currencortex.music.ui.component.nativeui.pointerGlow
import androidx.compose.runtime.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import io.github.currencortex.music.feature.player.*
import io.github.currencortex.music.core.media.AudioQuality
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

fun Track.audioLabel():String{
 val format=file.extension.uppercase()
 if(!online)return "本地 · $format"
 val level=onlineLevels.find{it.value==streamLevel}?.label?:format
 return (if(preview)"试听 · " else "")+level
}
@Composable fun QualityBadge(s:Library,m:Modifier){
 val t=s.current?:return
 val displayedQuality=if(t.online&&s.desk.loading== -t.song.id)"加载中…" else t.audioLabel()
 Text(displayedQuality,
   m.clip(CircleShape).testTag("open_quality_sheet")
     .pointerGlow().clickable(role=Role.Button,onClick={s.panel="音质"})
     .padding(horizontal=8.dp,vertical=3.dp),
   color=Color.White.copy(alpha=.65f),fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
}
@Composable fun ColumnScope.QualityPage(s:Library){
 val t=s.current
 val summary=t?.let{
  val rate=Audio.cmd(9)
  listOf(if(it.online)MusicPlatform.from(it.song.musicSource.name).label else "本地文件",it.audioLabel(),it.file.extension.uppercase(),
    if(rate>0)"${rate/1000} kHz" else "",if(it.preview)"仅试听 ${s.dur.toInt()} 秒" else "").filter(String::isNotBlank).distinct().joinToString(" · ")
 }
 if(t?.online==false)Label("本地文件按原始音质播放，下面的选项用于在线歌曲。",13,secondary)
 COUITheme(colors=desktopColors()){
  AudioQualityChoices(s.opt.quality,{q->s.desk.changeQuality(q);s.panel=""},sourceSummary=summary,modifier=Modifier.weight(1f))
 }
}
