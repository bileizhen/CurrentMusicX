import kotlinx.coroutines.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.*
import androidx.compose.ui.platform.testTag
import io.github.suqi8.coui.kmp.theme.*
fun musicScrollPadding(p:PaddingValues)=p
@Composable fun MusicCover(url:String,modifier:Modifier,pixels:Int,cornerRadius:Dp,contentDescription:String=""){
 DeckArtwork(url,modifier.clip(RoundedCornerShape(cornerRadius)),pixels)
}
@Composable fun MusicPlaceholder(m:Modifier,shape:Shape=RoundedCornerShape(12.dp)){Box(m.background(COUITheme.colorScheme.cardBackground,shape))}
@Composable fun LoadingTextList(count:Int){Column{repeat(count){MusicPlaceholder(Modifier.fillMaxWidth(.75f).padding(vertical=6.dp).height(16.dp))}}}
@Composable fun LoadingSongList(count:Int)=LoadingTextList(count)
@Composable fun MusicSubpage(title:String,tag:String,onBack:()->Unit,backTag:String,content:@Composable (Dp)->Unit){
 CompositionLocalProvider(io.github.suqi8.coui.kmp.theme.LocalContentColor provides COUITheme.colorScheme.labelPrimary){
 Column(Modifier.fillMaxSize().testTag(tag)){
  Row(verticalAlignment=Alignment.CenterVertically){
   RoundIconButton(onBack,Modifier.testTag(backTag)){IconShape("back",20,white)}
   Label(title,20,white,bold)
  }
  Box(Modifier.weight(1f)){content(0.dp)}
 }}
}
fun TabletModel.openVideo(id:Long){
 val client=api;val startPage=page
 s.scope.launch{
  try{
   val url=client.call("mv/url","id" to "$id").obj("data").v("url").replaceFirst("http://","https://")
   val uri=java.net.URI(url)
   require(uri.scheme=="https"&&uri.userInfo==null&&uri.host?.let{it.endsWith(".vod.126.net")||it.endsWith(".music.126.net")}==true)
   if(api!==client||page!=startPage)return@launch
   if(s.playing)s.toggle()
   Audio.video(url)
  }catch(e:CancellationException){throw e}catch(_:Exception){s.info("网易云暂未提供可播放的 MV")}
 }
}
