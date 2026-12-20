import io.github.currencortex.music.ui.component.MusicCategoryTabs
import androidx.compose.runtime.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.*
import androidx.compose.runtime.saveable.rememberSaveable
import io.github.currencortex.music.feature.search.*
import io.github.currencortex.music.core.media.AudioQuality
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

val onlineLevels=AudioQuality.entries.filter{!it.qqOnly&&!it.kugouOnly&&it !in listOf(AudioQuality.VIVID,AudioQuality.DOLBY)}
@Composable fun QualitySetting(s:Library){
 SettingsPreference("在线播放音质",s.opt.quality.label,onClick={s.desk.player();s.panel="音质"})
}
@Composable fun CatalogDesktop(d:TabletModel,p:Page){
 val client=d.api
 var category by rememberSaveable(p){mutableStateOf("song")}
 val cloud=p.kind=="音乐云盘"
 val landing=!cloud&&p.id==0L&&p.name=="搜索"
 val scope=rememberCoroutineScope()
 var charts by remember{mutableStateOf(SearchChartsState())}
 var chart by remember{mutableStateOf("")}
 var words by remember{mutableStateOf(emptyList<HotSearchWord>())}
 var query by remember{mutableIntStateOf(0)}
 var songs by remember{mutableStateOf(emptyList<CloudSong>())}
 var lyrics by remember{mutableStateOf(emptyMap<Long,String>())}
 var cards by remember{mutableStateOf(emptyList<CloudCard>())}
 var busy by remember{mutableStateOf(true)}
 var error by remember{mutableStateOf(false)}
 var more by remember{mutableStateOf(false)}
 var offset by remember{mutableIntStateOf(0)}
 val scroll=rememberLazyListState()
 LaunchedEffect(client,category,query,chart){
  busy=true;error=false
  try{
   if(landing){
    if(charts.charts.isEmpty())charts=parseSearchCharts(client.call("search/chart/list"))
    val key=chart.ifBlank{charts.charts.first().id}
    words=charts.pages[key]?.words?:parseSearchChartWords(client.call("search/chart/detail","id" to key))
    return@LaunchedEffect
   }
   val data=if(cloud)client.call("user/cloud","offset" to "$offset")
    else client.call("search","keywords" to p.name,"type" to category,"offset" to "$offset","limit" to "30")
   val k=if(category=="lyric")"song" else category
   val rows=data.rows(if(cloud)"data" else k+"s")
   if(category=="lyric")lyrics=lyrics+rows.associate{it.v("ncm_id").toLong() to it.v("lyric")}
   if(k=="song")songs=(songs+rows.mapNotNull{it.song()}).distinctBy{it.id}
   else cards=(cards+rows.mapNotNull{r->r.albumCard()?.copy(count=when(k){
    "artist"->r.v("alias");"album"->r.v("artist");else->r.v("creator")+" · "+r.v("trackCount")+" 首"
   })}).distinctBy{it.id}
   val next=if(cloud)data.v("nextOffset").toInt() else offset+rows.size
   more=next>offset&&(if(cloud)data.v("hasMore") else data.obj("hasMore").v(k))=="true"
   offset=next
  }catch(e:CancellationException){throw e}catch(_:Exception){error=true}finally{if(isActive)busy=false}
 }
 Column(Modifier.fillMaxSize()){
  Row(verticalAlignment=Alignment.CenterVertically){
   RoundIconButton({d.back()}){IconShape("back",20,white)}
   Label(if(landing)"热搜榜" else p.name,22,white,bold,Modifier.weight(1f))
   if(songs.isNotEmpty())MusicTextAction("播放全部",{d.play(songs,0)})
  }
  if(!cloud&&!landing)MusicCategoryTabs(SearchCategory.entries.map{it.route to it.label},category,{k->
   if(category!=k){category=k;offset=0;more=false;songs=emptyList();cards=emptyList();scope.launch{scroll.scrollToItem(0)}}
  },"search_category")
  if(landing)EdgeRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){
   items(charts.charts){c->Pill(c.name,chart.ifBlank{charts.charts.first().id}==c.id){chart=c.id;words=emptyList();scope.launch{scroll.scrollToItem(0)}}}
  }
  Box(Modifier.weight(1f)){
   EdgeColumn(Modifier.fillMaxSize().padding(end=12.dp),state=scroll,contentPadding=PaddingValues(bottom=104.dp)){
    itemsIndexed(words){i,w->SettingsPreference("${i+1}   "+w.displayText,w.description.takeIf{it.isNotBlank()},onClick={d.term=w.text;d.route(Page(w.text,"搜索",1))})}
    itemsIndexed(songs){i,t->CloudRow(d,songs,i);if(category=="lyric"&&lyrics[t.id].orEmpty().isNotBlank())Label(lyrics[t.id].orEmpty().take(100),13,secondary,m=Modifier.padding(start=66.dp,bottom=10.dp))}
    items(cards){c->
     val kind=when(category){"album"->"专辑";"artist"->"歌手";else->"歌单详情"}
     SettingsPreference(c.name,c.count.takeIf{it.isNotBlank()},onClick={d.route(Page(c.name,kind,c.id))},
       leading={DeckArtwork(c.pic,Modifier.size(60.dp).clip(RoundedCornerShape(if(kind=="歌手")30.dp else 10.dp)))})
    }
    item{when{
     busy->CircularProgressIndicator(Modifier.padding(16.dp).size(20.dp))
     error->MusicTextAction("加载失败，点击重试",{query++})
     more->MusicTextAction("加载更多",{query++},Modifier.fillMaxWidth())
     songs.isEmpty()&&cards.isEmpty()&&words.isEmpty()->ArtistEmpty(if(cloud)"云盘暂无歌曲" else "暂无结果")
    }}
   }
   VerticalScrollbar(rememberScrollbarAdapter(scroll),Modifier.align(Alignment.CenterEnd).fillMaxHeight())
  }
 }
}
