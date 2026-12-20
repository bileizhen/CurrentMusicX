import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.*
import io.github.currencortex.music.ui.component.nativeui.LocalDesktopLight
import androidx.compose.runtime.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import io.github.currencortex.music.ui.theme.LocalSongFont

val preferencePages=setOf("歌词显示","外观","音效","音源与网络","字体设置")
val LocalLabelWeight=compositionLocalOf{400}
fun Options.weightValue(title:String)=if(title=="歌词字重"&&!on("加粗"))400 else num(title).toInt().coerceIn(100,900)

@Composable fun WeightControl(s:Library,title:String){
 val weight=s.opt.weightValue(title)
 fun apply(value:Int){
  s.opt.scores[title]=value.toFloat()
  if(title=="歌词字重")s.opt.flags["加粗"]=value!=400
 }
 Group("$title   $weight")
 Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
  listOf(400,500,600,700,800,900).forEach{v->
   Pill("$v",weight==v){apply(v);s.store()}
  }
 }
 io.github.currencortex.music.ui.component.nativeui.GlassSlider(weight.toFloat(),{apply(it.toInt().coerceIn(100,900))},
  Modifier.fillMaxWidth().padding(vertical=6.dp),valueRange=100f..900f,onValueChangeFinished={s.store()},onValueChangeCancelled={s.store()})
}
@Composable fun LyricPreview(s:Library,modifier:Modifier){
 CompositionLocalProvider(LocalDesktopLight provides false){
  Box(modifier.clip(RoundedCornerShape(24.dp)).background(Color(0xff202c45))){
   PlayerBackground(s)
   Box(Modifier.fillMaxSize().padding(horizontal=14.dp).clipToBounds()){SyncedLyrics(s)}
  }
 }
}
@Composable fun LyricControls(s:Library,preview:Boolean=true){
 val opt=s.opt
 if(preview)LyricPreview(s,Modifier.fillMaxWidth().height(210.dp))
 WeightControl(s,"歌词字重")
 Spacer(Modifier.height(12.dp))

         Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
          listOf("逐字","星尘","流烟").forEachIndexed{i,k->Pill(k,opt.display().effect==i){opt.scores["特效"]=i.toFloat();opt.flags["逐字动画"]=true;s.store()}}
         }
         val stage=opt.display().effect in 1..2
         if(stage)Group("固定居中 · 罗马音优先于翻译")
         (if(stage)listOf("翻译","罗马音","逐字动画") else listOf("翻译","罗马音","逐字动画","歌词辉光","逐字上提","居中","模糊","错落滚动")).forEach{Flag(s,it)}
         if(stage)Adjust(s,"字号",22f,40f) else{
         Adjust(s,"字号",16f,48f);Adjust(s,"行间距",.25f,1.5f);Adjust(s,"行高",1.1f,1.6f);Adjust(s,"动画速度",.5f,2f);Adjust(s,"高光强度",0f,2f);Adjust(s,"模糊强度",0f,2f)
         }

 Entry("恢复默认显示",""){
  listOf("加粗","翻译","罗马音","逐字动画","歌词辉光","逐字上提","居中","模糊","错落滚动").forEach{opt.flags.remove(it)}
  listOf("歌词字重","字号","行间距","行高","动画速度","高光强度","模糊强度","特效").forEach{opt.scores.remove(it)}
  s.store()
 }
}

@Composable fun Modifier.deskSurface(s:Library):Modifier{
 val base=desktopColors().background
 val tint=s.current?.tint?:Color(0xff648aca)
 val colors=listOf(lerp(base,tint,if(LocalDesktopLight.current).18f else .26f),base,base)
 return background(Brush.verticalGradient(colors))
}
@Composable fun DeskBackground(s:Library){
 val d=s.desk
 if(d.page.kind in widePages){
  val track=s.current
  val cover=d.playlistArt?.takeIf{it.first==d.page}?.second.orEmpty()
  androidx.compose.animation.Crossfade(track?.takeIf{it.pic!=null} to cover,
   animationSpec=androidx.compose.animation.core.tween(420),label="playlist artwork"){(active,url)->
    PlaylistArtworkBackground(url,active)
  }
 }else Box(Modifier.fillMaxSize().deskSurface(s))
}
