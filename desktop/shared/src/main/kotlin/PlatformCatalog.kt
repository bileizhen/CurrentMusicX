import io.github.currencortex.music.data.bilibili.biliCreatorRoute
import io.github.currencortex.music.data.song.MusicSource

data class Musician(val platform:MusicPlatform,val id:String,val name:String,val picture:String="")
internal data class CatalogResult(val id:String,val name:String,val picture:String="",val detail:String="",val owner:String="")
internal data class ResultBatch(
 val songs:List<CloudSong> = emptyList(),val cards:List<CatalogResult> = emptyList(),
 val next:Int?=null,val token:String?=null,val total:Int=0
)
internal data class MusicianProfile(val name:String,val picture:String,val intro:String,val fans:Long=0,val works:Int=0)

internal fun CloudSong.musicians():List<Musician>{
 val ids=when(musicSource){
  MusicSource.NETEASE,MusicSource.KUGOU->artistIds.map{it.toString()}
  MusicSource.QQ_MUSIC->qqMusic?.singerMids.orEmpty()
  MusicSource.QISHUI->qishui?.artistIds.orEmpty()
  MusicSource.BILIBILI->listOf(biliCreatorRoute().substringAfterLast('/'))
  else->return emptyList()
 }
 val names=when(musicSource){
  MusicSource.BILIBILI->listOf(artists)
  MusicSource.QISHUI->artists.split(",","、"," / ")
  MusicSource.KUGOU->artists.split("、"," / ")
  else->artists.split(" / ")
 }
 return ids.mapIndexedNotNull{i,id->
  if(id.isBlank()||id=="0"||id.startsWith("-"))return@mapIndexedNotNull null
  val label=names.getOrNull(i)?.trim()?.takeIf{it.isNotBlank()&&names.size==ids.size}
  Musician(platform(),id,label?:if(musicSource==MusicSource.BILIBILI)"UP 主" else "音乐人 ${i+1}")
 }.distinctBy{it.id}
}

internal fun TabletModel.openMusician(person:Musician){
 if(person.platform==MusicPlatform.NETEASE){
  person.id.toLongOrNull()?.let{route(Page(person.name,"歌手",it))}
 }else route(Page(person.name,"平台音乐人",musician=person))
}

internal fun TabletModel.openCatalog(p:MusicPlatform,type:String,card:CatalogResult){
 if(type=="artist"){openMusician(Musician(p,card.id,card.name,card.picture));return}
 val id=card.id
 val album=type=="album"
 val shelf=PlatformShelf(card.name,card.picture,card.detail){
  when(p){
   MusicPlatform.QQ_MUSIC->if(album)platforms.qq.album(id).songs else platforms.qq.playlist(id).songs
   MusicPlatform.KUGOU->if(album)platforms.kg.album(id).songs else platforms.kg.playlist(id).songs
   MusicPlatform.QISHUI->platforms.qs.playlist(id,card.owner).songs
   else->error("该平台不支持此类型")
  }
 }
 route(Page(card.name,"平台详情",shelf=shelf))
}

internal suspend fun Platforms.searchBatch(p:MusicPlatform,term:String,type:String,offset:Int,token:String?):ResultBatch{
 fun next(more:Boolean,size:Int=30)=if(more)offset+size else null
 return when(p){
  MusicPlatform.QQ_MUSIC->qq.search(term,offset,type).let{r->
   ResultBatch(r.songs,r.entries.map{CatalogResult(it.id,it.name,it.cover,it.subtitle)},next(r.hasMore),total=r.total)
  }
  MusicPlatform.KUGOU->kg.search(term,offset,type).let{r->
   ResultBatch(r.songs,r.entries.map{CatalogResult(it.id,it.name,it.cover,it.subtitle)},next(r.hasMore),total=r.total)
  }
  MusicPlatform.QISHUI->qs.search(term,offset,if(type=="artist")"song" else type,token).let{r->
   val cards=if(type=="artist")r.songs.flatMap{it.musicians()}.distinctBy{it.id}
    .sortedByDescending{it.name.contains(term,true)}.map{CatalogResult(it.id,it.name,detail="来自匹配歌曲")}
    else r.entries.map{CatalogResult(it.id,it.name,it.cover,it.subtitle,it.ownerId)}
   ResultBatch(if(type=="song")r.songs else emptyList(),cards,r.nextOffset,r.searchId)
  }
  MusicPlatform.BILIBILI->if(type=="artist")bili.searchCreators(term,offset).let{r->
   ResultBatch(cards=r.entries.map{CatalogResult(it.id.toString(),it.name,it.cover,it.subtitle)},next=next(r.more,20),total=r.total)
  }else bili.search(term,offset).let{ResultBatch(it.songs,next=next(it.hasMore),total=it.total)}
  else->error("网易云使用原生目录")
 }
}

internal suspend fun Platforms.musicianBatch(person:Musician,offset:Int,albums:Boolean,
 profile:suspend (MusicianProfile)->Unit):ResultBatch{
 val id=person.id
 fun next(more:Boolean)=if(more)offset+30 else null
 return when(person.platform){
  MusicPlatform.QQ_MUSIC->when{
   albums->qq.artistAlbums(id,offset).let{r->ResultBatch(cards=r.entries.map{CatalogResult(it.id,it.name,it.cover,it.subtitle)},next=next(r.hasMore))}
   offset>0->qq.artistSongs(id,offset).let{ResultBatch(it.songs,next=next(it.hasMore))}
   else->qq.artistDetail(id).let{
    profile(MusicianProfile(it.name,it.cover,it.brief.ifBlank{it.alias},it.fans,it.totalSong))
    ResultBatch(it.songs,next=next(it.hasMoreSongs))
   }
  }
  MusicPlatform.KUGOU->if(albums)kg.artistAlbums(id,offset).let{rows->
   ResultBatch(cards=rows.map{CatalogResult(it.id,it.name,it.cover,it.subtitle)},next=next(rows.size==30))
  }else kg.artist(id,offset).let{
   if(offset==0)profile(MusicianProfile(it.name,it.cover,it.intro.ifBlank{it.briefDesc},it.fansCount,it.songCount))
   ResultBatch(it.songs,next=next(it.hasMoreSongs))
  }
  MusicPlatform.QISHUI->{
   if(offset==0)try{
    qs.artistProfile(id).let{profile(MusicianProfile(it.name,it.cover,it.intro,works=it.songCount))}
   }catch(_:java.io.IOException){ /* Song list is independently available. */ }
   qs.artistSongs(id,offset,30).let{ResultBatch(it.songs,next=next(it.hasMore),total=it.total)}
  }
  MusicPlatform.BILIBILI->bili.creatorPage(id,offset/30+1,session.revision.value,null){c->
   profile(MusicianProfile(c.name,c.avatar,c.sign,c.fans,c.videos))
  }.let{r->
   val c=r.creator
   profile(MusicianProfile(c.name,c.avatar,c.sign,c.fans,c.videos))
   ResultBatch(r.songs,next=next(r.more))
  }
  else->error("网易云使用原生艺人页")
 }
}
