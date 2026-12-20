package io.github.currencortex.music.feature.about
import CommunityArt
import ProfileArt
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.*
@Composable internal fun QqAvatar(qq:String,size:Dp=44.dp,spec:Int=100,modifier:Modifier=Modifier){
    val endpoints = listOf(
        "https://q1.qlogo.cn/g?b=qq&nk=%s&s=%d",
        "https://thirdqq.qlogo.cn/g?b=qq&nk=%s&s=%d",
        "https://q1.qlogo.cn/headimg_dl?dstuin=%s&spec=%d",
    )
 val src by produceState<String?>(null,qq,spec){
  for(pattern in endpoints){
   val address=pattern.format(qq,spec)
   if(runCatching{ProfileArt.load(address)}.isSuccess){value=address;break}
  }
 }
 Box(modifier.size(size).clip(CircleShape)){CommunityArt(src,"贡献者头像",Modifier.fillMaxSize())}
}
