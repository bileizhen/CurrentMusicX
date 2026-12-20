import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin

private val easeOut=CubicBezierEasing(.2f,.75f,.22f,1f)
private val dockOrigin=TransformOrigin(.5f,1f)

@Composable internal fun PlayerTransition(browser:Boolean,modifier:Modifier,content:@Composable (Boolean)->Unit){
 AnimatedContent(browser,modifier,transitionSpec={
  if(!targetState){
   (slideInVertically(tween(350,easing=easeOut)){it/5}+
    scaleIn(tween(350,easing=easeOut),.93f,dockOrigin)+fadeIn(tween(190))) togetherWith
    (scaleOut(tween(230,easing=easeOut),.975f)+fadeOut(tween(175)))
  }else{
   (scaleIn(tween(295,easing=easeOut),.975f)+fadeIn(tween(215))) togetherWith
    (slideOutVertically(tween(270,easing=FastOutSlowInEasing)){it/5}+
     scaleOut(tween(270),.93f,dockOrigin)+fadeOut(tween(190,45)))
  }.apply{targetContentZIndex=if(targetState)0f else 1f}
 },label="播放器展开与收起"){content(it)}
}

@Composable internal fun PageTransition(d:TabletModel,modifier:Modifier,content:@Composable (Page)->Unit){
 val route=d.page to d.stack.size
 AnimatedContent(route,modifier,contentKey={it.first},transitionSpec={
  val a=roots.indexOf(initialState.first.kind)
  val b=roots.indexOf(targetState.first.kind)
  val direction=if(targetState.second<initialState.second||a>=0&&b>=0&&b<a)-1 else 1
  (slideInHorizontally(tween(255,easing=easeOut)){direction*it/24}+fadeIn(tween(180,30))) togetherWith
   (slideOutHorizontally(tween(190,easing=easeOut)){-direction*it/40}+fadeOut(tween(130)))
 },label="页面切换"){content(it.first)}
}
