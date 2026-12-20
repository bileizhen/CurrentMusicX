import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*
import androidx.compose.animation.core.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import io.github.suqi8.coui.kmp.effect.*
import io.github.currencortex.music.ui.component.nativeui.elasticRubberBand
import kotlinx.coroutines.*
import kotlin.math.abs


// Desktop wheel and trackpad streams include momentum ticks but no reliable finger-up.
// One finite impulse budget per gesture prevents a long inertial tail holding the edge open.
private class WheelSpring(val scope:CoroutineScope) {
 var offset by mutableFloatStateOf(0f)
 private var animation:Job?=null
 private var last=0L
 private var spent=0f
 var side=0
  private set
 var limit=0f
 fun push(delta:Float){
  if(limit<=0f || !delta.isFinite() || delta==0f)return
  val now=System.nanoTime()
  val dir=if(delta>0)1 else -1
  if(now-last>130_000_000L || side!=dir){spent=0f;side=dir}
  last=now
  val next=(spent+abs(delta)).coerceAtMost(limit*8f)
  val extra=elasticRubberBand(next,limit)-elasticRubberBand(spent,limit)
  spent=next
  if(extra<.005f)return
  animation?.cancel()
  offset=dir*((offset*dir).coerceAtLeast(0f)+extra).coerceAtMost(limit)
  animation=scope.launch{
   animate(offset,0f,animationSpec=spring(dampingRatio=.65f,stiffness=480f,visibilityThreshold=.1f)){
    value,_->offset=value.coerceIn(-limit,limit)
   }
   offset=0f
  }
 }
 fun stop(){animation?.cancel();offset=0f;spent=0f;side=0}
}
@Composable private fun wheelFor(state:ScrollableState):WheelSpring{
 val scope=rememberCoroutineScope()
 val wheel=remember(state){WheelSpring(scope)}
 DisposableEffect(wheel){onDispose{wheel.stop()}}
 return wheel
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable private fun Modifier.bounded(state:ScrollableState,wheel:WheelSpring,horizontal:Boolean,reverse:Boolean=false,rows:Boolean=false):Modifier{
 val density=LocalDensity.current.density
 val boundary=remember(wheel,horizontal,density){
  object:NestedScrollConnection{
   override fun onPostScroll(consumed:Offset,available:Offset,source:NestedScrollSource):Offset{
    val used=if(horizontal)consumed.x else consumed.y
    val left=if(horizontal)available.x else available.y
    if(used!=0f && abs(left)>.5f && source==NestedScrollSource.UserInput)
     wheel.push(kotlin.math.sign(left)*abs(left).coerceIn(16f*density,32f*density))
    return Offset.Zero
   }
  }
 }
 return clipToBounds().onSizeChanged{
  wheel.limit=minOf((if(horizontal)it.width else it.height)*.08f,32f*density)
 }.nestedScroll(boundary).onPointerEvent(PointerEventType.Scroll,PointerEventPass.Final){
  val change=it.changes.firstOrNull()?:return@onPointerEvent
  val delta=change.scrollDelta
  val shift=it.keyboardModifiers.isShiftPressed && delta.x==0f
  val dx=if(shift)delta.y else delta.x
  val dy=if(shift)0f else delta.y
  val step=if(horizontal)dx else dy
  if(step==0f || !step.isFinite() || abs(step)<abs(if(horizontal)dy else dx))return@onPointerEvent
  if(!state.canScrollForward && !state.canScrollBackward)return@onPointerEvent
  val forward=(step>0f) xor reverse
  if(if(forward)state.canScrollForward else state.canScrollBackward){
   if(wheel.offset!=0f)wheel.stop()
   return@onPointerEvent
  }
  if(change.isConsumed)return@onPointerEvent
  wheel.push(-step.coerceIn(-2f,2f)*24f*density)
  change.consume()
 }.then(if(rows)Modifier else Modifier.graphicsLayer{
  if(horizontal)translationX=wheel.offset else translationY=wheel.offset
 })
}

// Match the mobile SpringChainSettings item wrapper. Native touch keeps COUI's chain;
// wheel movement attenuates across visible rows without changing measured positions.
private fun Modifier.edgeItem(wheel:WheelSpring,list:LazyListState,index:Int,horizontal:Boolean,reverse:Boolean)=graphicsLayer{
 val amount=wheel.offset
 val shift=if(amount==0f)0f else{
  val visible=list.layoutInfo.visibleItemsInfo
  val start=(wheel.side>0) xor reverse
  val distance=if(start)index-(visible.firstOrNull()?.index?:index) else (visible.lastOrNull()?.index?:index)-index
  amount/(1f+.34f*distance.coerceAtLeast(0))
 }
 if(horizontal)translationX=shift else translationY=shift
}
private fun LazyListScope.springChainSettingsItems(
    state: SpringChainState, wheel: WheelSpring, list: LazyListState, horizontal: Boolean, reverse: Boolean,
    content: LazyListScope.() -> Unit,
) {
    val target = this
    var row = 0
    val scope = object : LazyListScope by target {
        override fun item(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) {
            val currentRow = row++
            target.item(key, contentType) {
                val itemScope = this
                Column(Modifier.springChainItem(state, currentRow).edgeItem(wheel,list,currentRow,horizontal,reverse)) { content(itemScope) }
            }
        }

        override fun items(
            count: Int,
            key: ((Int) -> Any)?,
            contentType: (Int) -> Any?,
            itemContent: @Composable LazyItemScope.(Int) -> Unit,
        ) {
            val start = row
            row += count
            target.items(count, key, contentType) { index ->
                val itemScope = this
                Column(Modifier.springChainItem(state, start + index).edgeItem(wheel,list,start + index,horizontal,reverse)) { itemContent(itemScope, index) }
            }
        }
    }
    content(scope)
}

@Composable internal fun EdgeColumn(modifier:Modifier=Modifier,state:LazyListState=rememberLazyListState(),
 contentPadding:PaddingValues=PaddingValues(0.dp),reverseLayout:Boolean=false,
 verticalArrangement:Arrangement.Vertical=if(reverseLayout)Arrangement.Bottom else Arrangement.Top,
 content:LazyListScope.()->Unit){
 val wheel=wheelFor(state)
 val chain=rememberSpringChainState(state)
 LazyColumn(modifier.bounded(state,wheel,false,reverseLayout,true).springChain(chain),state,contentPadding,reverseLayout,
  verticalArrangement=verticalArrangement,overscrollEffect=null){springChainSettingsItems(chain,wheel,state,false,reverseLayout,content)}
}
@Composable internal fun EdgeRow(modifier:Modifier=Modifier,state:LazyListState=rememberLazyListState(),
 contentPadding:PaddingValues=PaddingValues(0.dp),horizontalArrangement:Arrangement.Horizontal=Arrangement.Start,
 content:LazyListScope.()->Unit){
 val wheel=wheelFor(state)
 val chain=rememberSpringChainState(state)
 LazyRow(modifier.bounded(state,wheel,true,rows=true).springChain(chain),state,contentPadding,
  horizontalArrangement=horizontalArrangement,overscrollEffect=null){springChainSettingsItems(chain,wheel,state,true,false,content)}
}
@Composable internal fun EdgeGrid(columns:GridCells,modifier:Modifier=Modifier,state:LazyGridState=rememberLazyGridState(),
 contentPadding:PaddingValues=PaddingValues(0.dp),horizontalArrangement:Arrangement.Horizontal=Arrangement.Start,
 verticalArrangement:Arrangement.Vertical=Arrangement.Top,content:LazyGridScope.()->Unit){
 val wheel=wheelFor(state)
 LazyVerticalGrid(columns,modifier.bounded(state,wheel,false),state,contentPadding,
  horizontalArrangement=horizontalArrangement,verticalArrangement=verticalArrangement,overscrollEffect=null,content=content)
}
@Composable internal fun Modifier.edgeScroll(state:ScrollState,horizontal:Boolean=false):Modifier {
 val wheel=wheelFor(state)
 val bounded=bounded(state,wheel,horizontal)
 return if(horizontal)bounded.horizontalScroll(state,overscrollEffect=null) else bounded.verticalScroll(state,overscrollEffect=null)
}
