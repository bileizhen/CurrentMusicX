import kotlinx.coroutines.flow.first
import androidx.compose.runtime.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.currencortex.music.data.library.Playlist as RemotePlaylist
import kotlinx.coroutines.*

data class PlatformShelf(val name:String,val cover:String,val subtitle:String,val load:suspend ()->List<CloudSong>)
class PlatformFeed {
    var daily by mutableStateOf(emptyList<CloudSong>())
    var picks by mutableStateOf(emptyList<CloudSong>())
    var latest by mutableStateOf(emptyList<CloudSong>())
    var charts by mutableStateOf(emptyList<PlatformShelf>())
    var recommended by mutableStateOf(emptyList<PlatformShelf>())
    var personal by mutableStateOf(emptyList<RemotePlaylist>())
    var loading by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
    var connected by mutableStateOf(false)
    var chartError by mutableStateOf(false)
    var listError by mutableStateOf(false)
}

private fun Platforms.shelf(p:MusicPlatform,list:RemotePlaylist,public:Boolean=false)=
    PlatformShelf(list.name,list.cover,if(list.count>0)"${list.count} 首" else list.description) {
        if(public && p==MusicPlatform.KUGOU) kg.playlist(list.remoteId.ifBlank{list.id.toString()}).songs
        else tracks(p,list)
    }

private suspend fun <T> fetch(failed:()->Unit,load:suspend ()->T):T? = try {
    withContext(Dispatchers.IO){load()}
} catch(e:CancellationException){throw e}
catch(e:Exception){failed();null}

suspend fun Platforms.loadFeed(p:MusicPlatform,feed:PlatformFeed)=coroutineScope {
    feed.connected=withContext(Dispatchers.IO){accountName(p)!=null}
    launch {
        val result=fetch({feed.error="推荐加载失败，请重试"}){
            when(p){
                MusicPlatform.QQ_MUSIC -> qq.daily().let { Triple(it.songs,it.forYou,emptyList<CloudSong>()) }
                MusicPlatform.KUGOU -> kg.daily().let { Triple(it.songs,it.forYou,emptyList()) }
                MusicPlatform.QISHUI -> qs.personalFm(first=true).let { Triple(it.take(6),it.drop(6),emptyList()) }
                MusicPlatform.BILIBILI -> bili.home(session.revision.value,1).let { Triple(it.picks,it.chart,it.latest) }
                else -> error("平台已切换")
            }
        }
        if(result!=null){
            feed.daily=result.first.ifEmpty{result.second.ifEmpty{result.third}}
            feed.picks=result.second.ifEmpty{feed.daily}
            feed.latest=result.third
        }
        if(feed.daily.isEmpty() && feed.error==null)feed.error="暂无推荐内容"
        feed.loading=false
        if(p==MusicPlatform.QQ_MUSIC && feed.connected)
            fetch({}){qq.guessYouLike()}?.takeIf{it.isNotEmpty()}?.let{feed.picks=it}
    }
    if(feed.connected) launch {
        feed.personal=fetch({feed.listError=true}){lists(p)}.orEmpty()
    }
    if(p==MusicPlatform.KUGOU || p==MusicPlatform.QQ_MUSIC) launch {
        feed.recommended=fetch({feed.listError=true}){
            val lists=if(p==MusicPlatform.KUGOU) kg.recommendedPlaylists() else qq.recommendedPlaylists()
            lists.map{shelf(p,it,true)}
        }.orEmpty()
    }
    launch {
        feed.charts=fetch({feed.chartError=true}){
            when(p){
                MusicPlatform.QQ_MUSIC -> qq.chartGroups().flatMap{it.charts}.distinctBy{it.id}.map{chart->
                    PlatformShelf(chart.name,chart.cover.ifBlank{chart.logo},chart.updateTips){
                        qq.chartDetail(chart.id).entries.map{it.song}
                    }
                }
                MusicPlatform.KUGOU -> kg.ranks().map{rank->
                    PlatformShelf(rank.name,rank.cover,rank.updateText){kg.rankSongs(rank.id).songs}
                }
                MusicPlatform.QISHUI -> qs.feedModes().map{scene->
                    PlatformShelf(scene.name,scene.cover,scene.group){qs.personalFm(scene=scene.id,first=true)}
                }
                else -> emptyList()
            }
        }.orEmpty()
    }
    if(p==MusicPlatform.KUGOU) launch { feed.latest=fetch({}){
        kg.newSongs().ifEmpty{
            kg.ranks().firstOrNull{it.name.contains("新歌")}?.let{kg.rankSongs(it.id).songs}.orEmpty()
        }
    }.orEmpty() }
}

private fun TabletModel.openShelf(shelf:PlatformShelf){
    route(Page(shelf.name,"平台详情",shelf=shelf))
}

@Composable private fun DiscoverEntries(d:TabletModel,p:MusicPlatform,feed:PlatformFeed){
    Column(Modifier.padding(start=LocalRailInset.current),verticalArrangement=Arrangement.spacedBy(14.dp)){
        CommunityTabs(d,0)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(14.dp)){
            if(p==MusicPlatform.BILIBILI){
                SettingsGroup(Modifier.weight(1f)){
                    ProfileDestination("搜索视频","按标题、UP 主或 BV 号查找",MusicIcons.Search,"bili_search"){
                        d.route(Page("搜索","搜索"));d.s.requestFocus++
                    }
                }
                SettingsGroup(Modifier.weight(1f)){
                    ProfileDestination(if(feed.connected)"哔哩哔哩账号" else "连接哔哩哔哩","管理登录状态",MusicIcons.Heart,"bili_account"){d.go(THIRD_PARTY)}
                }
            }else{
                SettingsGroup(Modifier.weight(1f)){
                    ProfileDestination("每日推荐","今天的专属推荐",MusicIcons.Play,"discover_daily"){d.go("每日推荐")}
                }
                SettingsGroup(Modifier.weight(1f)){
                    if(p==MusicPlatform.KUGOU) ProfileDestination("新歌速递","第一时间发现热门新歌",MusicIcons.Heart,"discover_new"){d.openShelf(PlatformShelf("新歌速递",feed.latest.firstOrNull()?.cover.orEmpty(),""){feed.latest.ifEmpty{d.platforms.kg.newSongs()}})}
                    else ProfileDestination("猜你喜欢","沿着喜欢的旋律继续探索",MusicIcons.Heart,"discover_foryou"){d.go("猜你喜欢")}
                }
                SettingsGroup(Modifier.weight(1f)){
                    if(p==MusicPlatform.QISHUI) ProfileDestination("场景电台","按心情与场景连续播放",MusicIcons.Headphones,"discover_scenes"){d.go("场景电台")}
                    else ProfileDestination("排行榜","查看热门榜单",MusicIcons.List,"discover_chart"){d.go("排行榜")}
                }
            }
        }
    }
}

@Composable private fun PlatformShelves(d:TabletModel,page:Page,p:MusicPlatform,feed:PlatformFeed){
    val home=page.kind=="首页"
    val chartTitle=if(p==MusicPlatform.QISHUI)"场景电台" else "排行榜"
    val scroll=rememberLazyListState()
    val recent=d.platformRecent.filter{it.musicSource.name==p.name}
    val inset=LocalRailInset.current
    val clients=d.platforms
    fun LazyListScope.shelf(title:String,cards:List<PlatformShelf>,route:String=title){
        if(cards.isEmpty())return
        item { Strip(title){d.go(route)} }
        item {
            EdgeRow(contentPadding=PaddingValues(start=inset),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                items(cards.take(16)){card->CardItem(card.name,card.cover,card.subtitle){d.openShelf(card)}}
            }
        }
    }
    fun LazyListScope.songs(title:String,rows:List<CloudSong>){
        if(rows.isEmpty())return
        item{Strip(title){d.openShelf(PlatformShelf(title,rows.first().cover,""){rows})}}
        item{
            EdgeRow(contentPadding=PaddingValues(start=inset),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                itemsIndexed(rows.take(16)){i,song->CardItem(song.name,song.cover,song.artists){d.play(rows,i)}}
            }
        }
    }
    Box(Modifier.fillMaxSize()){
        EdgeColumn(Modifier.fillMaxSize().padding(end=10.dp),state=scroll,verticalArrangement=Arrangement.spacedBy(14.dp),contentPadding=PaddingValues(bottom=114.dp)){
            if(home){
                item{Box(Modifier.padding(start=inset)){PlatformHero(d,feed)}}
                item{
                    val shortcuts=if(p==MusicPlatform.BILIBILI) listOf(
                        HomeShortcutItem("收藏夹","B 站收藏夹",MusicIcons.Heart,"bili_favorites"){d.go("歌单")},
                        HomeShortcutItem("歌单","收藏的合集",MusicIcons.List,"bili_lists"){d.go("收藏的合集")},
                        HomeShortcutItem("稍后再看","待听视频",MusicIcons.Headphones,"bili_later"){
                            d.openShelf(PlatformShelf("稍后再看","",""){clients.bili.library("bili/later",1,clients.session.revision.value).songs})
                        },
                        HomeShortcutItem("最近播放","播放记录",MusicIcons.Reset,"bili_recent"){d.go("最近播放")}
                    ) else defaultHomeShortcuts(d::go,false,"我喜欢","歌单",chartTitle,if(p==MusicPlatform.QISHUI)"按心情收听" else "热门榜单",MusicIcons.List,fourthRoute=chartTitle)
                        .map { if(it.title=="听歌识曲")HomeShortcutItem("最近播放","播放记录",MusicIcons.Reset,"recent"){d.go("最近播放")} else it }
                    Row(Modifier.padding(start=inset).height(88.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                        shortcuts.forEach{HomeShortcutBentoTile(it,Modifier.weight(1f).fillMaxHeight())}
                    }
                }
            } else item{DiscoverEntries(d,p,feed)}
            if(p==MusicPlatform.BILIBILI){
                songs("音乐热榜",feed.picks)
                songs("音乐区上新",feed.latest)
            } else {
                shelf("推荐歌单",feed.recommended)
                shelf(chartTitle,feed.charts)
                if(!home)songs("猜你喜欢",feed.picks)
                if(p==MusicPlatform.KUGOU)songs("新歌速递",feed.latest)
            }
            if(home){
                shelf("我的${p.label}歌单",feed.personal.map{clients.shelf(p,it)},"歌单")
                songs("最近播放",recent)
            }
            if(feed.chartError||feed.listError||(!home&&feed.error!=null))item{
                MusicTextAction("部分内容加载失败，点击重试",{d.refresh++},Modifier.padding(start=inset))
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(scroll),Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

@Composable fun PlatformPage(d:TabletModel,page:Page,frame:java.awt.Frame){
    val p=d.s.opt.platform
    val clients=d.platforms
    val feed=d.feed
    if(page.kind=="首页"||page.kind=="发现"){PlatformShelves(d,page,p,feed);return}
    if(page.kind in setOf("推荐歌单","排行榜","场景电台")){
        val cards=if(page.kind=="推荐歌单")feed.recommended else feed.charts
        Column{
            MusicTextAction("返回",d::back)
            EdgeColumn(contentPadding=PaddingValues(bottom=110.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
                items(cards.chunked(5)){chunk->
                    Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
                        chunk.forEach{item->CardItem(item.name,item.cover,item.subtitle){d.openShelf(item)}}
                    }
                }
                if(cards.isEmpty())item{MusicTextAction("重新加载",{d.refresh++})}
            }
        }
        return
    }
    var songs by remember(page,p){mutableStateOf(emptyList<CloudSong>())}
    var lists by remember(page,p){mutableStateOf(emptyList<RemotePlaylist>())}
    var loading by remember(page,p){mutableStateOf(true)}
    var error by remember(page,p){mutableStateOf(false)}
    var retry by remember{mutableIntStateOf(0)}
    val recent=if(page.kind=="最近播放") d.platformRecent.filter{it.musicSource.name==p.name} else emptyList()
    LaunchedEffect(page,p,retry,d.refresh,recent,feed){
        loading=true
        error=false
        try{
            when(page.kind){
                "私人漫游" -> songs=withContext(Dispatchers.IO){
                    val batch=fetch({}){
                        when(p){
                            MusicPlatform.KUGOU -> clients.kg.radio()
                            MusicPlatform.QQ_MUSIC -> clients.qq.radio()
                            MusicPlatform.QISHUI -> clients.qs.personalFm(first=true)
                            MusicPlatform.BILIBILI -> clients.bili.home(clients.session.revision.value,retry+1).picks
                            else -> emptyList()
                        }
                    }
                    batch.orEmpty().ifEmpty{feed.picks.shuffled()}
                }
                "歌单" -> lists=withContext(Dispatchers.IO){clients.lists(p)}
                "收藏的合集" -> lists=withContext(Dispatchers.IO){clients.bili.playlists(1,clients.session.revision.value,false).rows.map{it.playlist(false)}}
                "最近播放" -> songs=recent
                "平台详情" -> songs=withContext(Dispatchers.IO){checkNotNull(page.shelf).load()}
                "每日推荐","猜你喜欢" -> {
                    snapshotFlow{feed.loading}.first{!it}
                    songs=if(page.kind=="每日推荐")feed.daily else feed.picks
                    error=feed.error!=null
                }
                else -> songs=withContext(Dispatchers.IO){clients.songs(p,page)}
            }
            if(page.kind=="我喜欢")songs.forEach{d.platformLikes[it.musicSource to it.id]=true}
        }catch(e:CancellationException){throw e}
        catch(e:Exception){error=true}
        finally{loading=false}
    }
    if(page.kind=="歌单"||page.kind=="收藏的合集"){
        val converted=lists.map{Playlist(it.id,it.name,it.description,it.cover,it.source,it.ownerId,it.count,it.songs,it.nativeOwned,it.nativeLiked,it.remoteId,it.nativeSubscribed)}
        PlaylistIndexBody(d,converted,loading,error,retry={retry++},onRemote={list->
            if(list.nativeLiked)d.go("我喜欢") else d.openShelf(clients.shelf(p,lists[converted.indexOf(list)]))
        })
        return
    }
    if(page.kind=="搜索"){
        EdgeColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=110.dp)){
            item{Label(if(page.id==0L)"热门推荐" else "搜索 · "+page.name,22,white,bold,m=Modifier.padding(vertical=14.dp))}
            if(loading)item{LoadingTextList(3)}
            if(error)item{MusicTextAction("加载失败，点击重试",{retry++})}
            if(!loading&&!error&&songs.isEmpty())item{ArtistEmpty("暂无搜索结果")}
            val rows=songs
            itemsIndexed(rows){index,_->CloudRow(d,rows,index)}
        }
        return
    }
    PlaylistDetailBody(d,page,WideState(page.name,songs,loading),page.shelf?.cover.orEmpty(),p.label,page.shelf?.subtitle.orEmpty(),emptyList(),error,
        {if(page.kind in setOf("每日推荐","猜你喜欢"))d.refresh++ else retry++},frame)
}
