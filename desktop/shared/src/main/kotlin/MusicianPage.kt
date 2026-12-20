import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.Text
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import io.github.currencortex.music.ui.component.MusicCategoryTabs
import kotlinx.coroutines.*

private val MusicPlatform.creatorLabel get()=if(this==MusicPlatform.BILIBILI)"UP 主" else "音乐人"
private val MusicPlatform.worksLabel get()=if(this==MusicPlatform.BILIBILI)"视频" else "歌曲"

@Composable private fun Portrait(url:String,name:String,size:Dp){
 val circle=Modifier.size(size).clip(CircleShape)
 if(url.isNotBlank())DeckArtwork(url,circle)
 else Box(circle.background(accent.copy(.18f)),contentAlignment=Alignment.Center){Label(name.take(1),22,white,bold)}
}

@Composable private fun MusicianBanner(d:TabletModel,person:Musician,profile:MusicianProfile,songs:List<CloudSong>){
 val p=person.platform
 val title=profile.name.ifBlank{person.name}
 val cover=profile.picture.ifBlank{person.picture}
 var expanded by remember(person){mutableStateOf(false)}
 val stats=listOfNotNull(p.label,p.creatorLabel,profile.fans.takeIf{it>0}?.let{"%,d 粉丝".format(it)},
  profile.works.takeIf{it>0}?.let{"$it "+p.worksLabel}).joinToString("  ·  ")
 Box(Modifier.fillMaxWidth().heightIn(min=230.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xff162339))){
  Box(Modifier.matchParentSize()){
   if(cover.isNotBlank())DeckArtwork(cover,Modifier.align(Alignment.CenterEnd).fillMaxWidth(.58f).fillMaxHeight(),960)
   Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color(0xff17253b),.42f to Color(0xff213250),.82f to Color(0x55203350),1f to Color(0x33203350))))
  }
  Column(Modifier.fillMaxWidth(.66f).padding(horizontal=26.dp,vertical=18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
   Row(verticalAlignment=Alignment.CenterVertically){
    RoundIconButton({d.back()}){IconShape("back",20,Color.White)}
    Label(stats,13,Color.White.copy(.8f),m=Modifier.padding(start=10.dp))
   }
   Label(title,34,Color.White,bold)
   if(profile.intro.isNotBlank())Text(profile.intro.trim(),Modifier.tap("展开或收起简介"){expanded=!expanded},
    color=Color.White.copy(.82f),fontSize=14.sp,lineHeight=21.sp,maxLines=if(expanded)24 else 2,overflow=TextOverflow.Ellipsis)
   if(songs.isNotEmpty())Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
    Pill("播放全部",true){d.play(songs,0)}
    Pill("随机播放"){d.play(songs.shuffled(),0)}
   }
  }
 }
}

@Composable internal fun MusicCatalog(d:TabletModel,page:Page,p:MusicPlatform){
 val person=page.musician
 val landing=person==null&&page.id==0L
 val tabs=buildList{
  add("song" to p.worksLabel)
  if(person==null)add("artist" to p.creatorLabel)
  if(p==MusicPlatform.QQ_MUSIC||p==MusicPlatform.KUGOU)add("album" to "专辑")
  if(person==null&&p!=MusicPlatform.BILIBILI)add("playlist" to "歌单")
 }
 var category by remember(page,p){mutableStateOf("song")}
 var profile by remember(person){mutableStateOf(MusicianProfile(person?.name.orEmpty(),person?.picture.orEmpty(),""))}
 var popular by remember(page,p){mutableStateOf(emptyList<String>())}
 val scope=rememberCoroutineScope()
 val scroll=rememberLazyListState()
 val inset=LocalRailInset.current
 if(landing)LaunchedEffect(p){
  try{popular=withContext(Dispatchers.IO){when(p){
   MusicPlatform.QQ_MUSIC->d.platforms.qq.hotSearch()
   MusicPlatform.KUGOU->d.platforms.kg.hotSearch()
   else->emptyList()
  }}.distinct().take(12)}catch(e:CancellationException){throw e}catch(_:Exception){}
 }
 key(page,p,category){
  var batch by remember{mutableStateOf(ResultBatch())}
  var busy by remember{mutableStateOf(true)}
  var error by remember{mutableStateOf(false)}
  var revision by remember{mutableIntStateOf(0)}
  LaunchedEffect(revision,d.refresh){
   busy=true;error=false
   val offset=batch.next?:0
   try{
    val loaded=withContext(Dispatchers.IO){
     when{
      person!=null->d.platforms.musicianBatch(person,offset,category=="album"){info->
       withContext(Dispatchers.Main){profile=info}
      }
      landing->ResultBatch(d.platforms.songs(p,page))
      else->d.platforms.searchBatch(p,page.name,category,offset,batch.token)
     }
    }
    ensureActive()
    val songs=(batch.songs+loaded.songs).distinctBy{it.id}
    val cards=(batch.cards+loaded.cards).distinctBy{it.id}
    batch=loaded.copy(songs=songs,cards=cards,next=loaded.next?.takeIf{it>offset})
   }catch(e:CancellationException){throw e}catch(_:Exception){error=true}
   finally{busy=false}
  }
  val rows=batch.songs
  val cards=batch.cards
  Column(Modifier.fillMaxSize().padding(start=inset)){
   if(person==null)Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.fillMaxWidth().padding(vertical=8.dp)){
    RoundIconButton({d.back()}){IconShape("back",20,white)}
    Label(if(landing)"探索 · "+p.label else page.name,23,white,bold,Modifier.weight(1f).padding(start=12.dp))
    if(batch.total>0)Label("共 ${batch.total} 项",13,secondary,m=Modifier.padding(end=16.dp))
    if(rows.isNotEmpty())MusicTextAction("播放全部",{d.play(rows,0)})
   }
   @Composable fun categories(){
    MusicCategoryTabs(tabs,category,{value->
     if(category!=value){category=value;scope.launch{scroll.scrollToItem(0)}}
    },"platform_catalog")
   }
   if(person==null&&!landing)categories()
   Box(Modifier.weight(1f)){
    EdgeColumn(Modifier.fillMaxSize().padding(end=12.dp),state=scroll,contentPadding=PaddingValues(top=8.dp,bottom=112.dp)){
     if(person!=null){
      item{MusicianBanner(d,person,profile,rows)}
      item{Spacer(Modifier.height(16.dp));if(tabs.size>1)categories() else Label(if(p==MusicPlatform.BILIBILI)"全部投稿" else "热门作品",19,white,bold)}
     }
     if(landing&&popular.isNotEmpty())item{
      Label("热门搜索",18,white,bold)
      EdgeRow(contentPadding=PaddingValues(vertical=12.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
       items(popular){term->Pill(term){d.submitSearch(term)}}
      }
     }
     if(landing)item{Label("推荐"+p.worksLabel,18,white,bold,Modifier.padding(vertical=8.dp))}
     if(p==MusicPlatform.QISHUI&&category=="artist")item{Group("根据匹配歌曲整理的音乐人")}
     if(person==null&&category=="song"&&!landing&&rows.isNotEmpty()){
      val names=rows.flatMap{it.musicians()}.distinctBy{it.id}.filter{it.name.contains(page.name,true)}.take(5)
      if(names.isNotEmpty())item{
       EdgeRow(contentPadding=PaddingValues(vertical=12.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
        items(names){artist->Pill(p.creatorLabel+" · "+artist.name+"  ›"){d.openMusician(artist)}}
       }
      }
     }
     itemsIndexed(rows){index,_->CloudRow(d,rows,index)}
     items(cards.chunked(2)){pair->
      Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){
       for(c in pair)Row(Modifier.weight(1f).padding(vertical=5.dp).clip(RoundedCornerShape(16.dp))
        .background(white.copy(.055f)).tap(c.name){d.openCatalog(p,category,c)}.padding(12.dp),verticalAlignment=Alignment.CenterVertically){
        if(category=="artist")Portrait(c.picture,c.name,64.dp)
        else DeckArtwork(c.picture,Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)))
        Column(Modifier.weight(1f).padding(horizontal=12.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
         Label(c.name,16,white,bold)
         Label(c.detail.ifBlank{p.label+" · "+tabs.first{it.first==category}.second},13,secondary)
        }
        Label("›",20,secondary)
       }
       if(pair.size==1)Spacer(Modifier.weight(1f))
      }
     }
     item{when{
      busy->LoadingTextList(3)
      error->MusicTextAction("加载失败，点击重试",{revision++})
      batch.next!=null->MusicTextAction("加载更多",{revision++},Modifier.fillMaxWidth())
      rows.isEmpty()&&cards.isEmpty()->ArtistEmpty("暂无"+tabs.first{it.first==category}.second)
     }}
    }
    VerticalScrollbar(rememberScrollbarAdapter(scroll),Modifier.align(Alignment.CenterEnd).fillMaxHeight())
   }
  }
 }
}

internal fun TabletModel.submitSearch(value:String){
 val term=value.trim()
 if(term.isBlank())return
 this.term=term
 route(Page(term,"搜索",1))
}
