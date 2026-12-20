import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import io.github.currencortex.music.feature.lyrics.parser.LrcParser
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

fun CloudSong.platform()=MusicPlatform.from(musicSource.name)

suspend fun Platforms.findSongs(platform:MusicPlatform,term:String):List<CloudSong> = when(platform){
 MusicPlatform.QQ_MUSIC -> qq.search(term).songs
 MusicPlatform.KUGOU -> kg.search(term).songs
 MusicPlatform.QISHUI -> qs.search(term).songs
 MusicPlatform.BILIBILI -> bili.search(term,0).songs
 else -> emptyList()
}

suspend fun Platforms.lyricFile(song:CloudSong,refresh:Boolean=false):File {
 val dir=File(support,"Lyrics").apply{mkdirs()}
 val file=File(dir,song.platform().label+"-"+song.id+".lyrics")
 if(!refresh&&parseLyrics(file).isNotEmpty())return file
 val doc=when(song.musicSource){
  MusicSource.QQ_MUSIC -> qq.lyrics(song)
  MusicSource.KUGOU -> kg.lyrics(song)
  MusicSource.QISHUI -> qs.lyrics(song)
  MusicSource.BILIBILI -> LrcParser.parse(requireNotNull(bili.lyrics(song,true)))
  else -> error("暂不支持")
 }
 require(doc.lines.isNotEmpty())
 val temp=File.createTempFile("match",".lyrics",dir)
 try {
  temp.writeText(Json.encodeToString(LyricsDocument.serializer(),doc))
  require(parseLyrics(temp).isNotEmpty())
  Files.move(temp.toPath(),file.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE)
 }finally{temp.delete()}
 return file
}

suspend fun Platforms.commentPage(song:CloudSong,sort:CommentSort,page:Int,cursor:String?,parent:String?=null):SongCommentsPage {
 val seq=cursor.orEmpty()
 fun row(id:String,name:String,text:String,avatar:String,likes:Long,time:Long,count:Int)=
  NeteaseComment(id.toLongOrNull()?:0,text,if(time in 1L..9999999999L)time*1000 else time,
   likes,NeteaseCommentUser(name,avatar),id=id,replyCount=count)
 return when(song.musicSource){
  MusicSource.QQ_MUSIC -> (if(parent==null)qq.comments(song,sort.value,page,seq) else qq.commentReplies(song,parent,page,seq)).let{r->
   SongCommentsPage(r.comments.map{row(it.id,it.nickname,it.text,it.avatar,it.likes,it.time,it.replyCount)},r.total.toLong(),r.hasMore,r.nextSeq,0)
  }
  MusicSource.KUGOU -> (if(parent==null)kg.comments(song,sort.value,page) else kg.commentReplies(song,parent,page)).let{r->
   SongCommentsPage(r.comments.map{row(it.id,it.nickname,it.text,it.avatar,it.likes,it.time,it.replyCount)},r.total,r.hasMore,null,0)
  }
  MusicSource.QISHUI -> (if(parent==null)qs.comments(song,sort.value,seq) else qs.commentReplies(song,parent,seq)).let{r->
   SongCommentsPage(r.comments.map{row(it.id,it.nickname,it.content,it.avatar,it.likedCount,it.createdAt,it.replyCount)},r.total?:r.comments.size.toLong(),r.hasMore,r.nextCursor,0)
  }
  MusicSource.BILIBILI -> if(parent==null)bili.comments(song,sort,page,cursor) else bili.replies(song,parent,page)
  else -> error("暂不支持")
 }
}
