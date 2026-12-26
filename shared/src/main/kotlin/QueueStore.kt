import io.github.currencortex.music.data.song.MusicSource
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val queueJson=Json{ignoreUnknownKeys=true}

/** Keeps the whole playing list across restarts. It has its own file because the library file is rewritten every 15 seconds. */
internal class QueueStore(private val file:File){
 private var saved:List<CloudSong>?=null
 fun save(songs:List<CloudSong>){
  if(songs==saved)return
  val kept=songs.filterNot{it.privateLibrary}.map{song->
   // A local song is found again by its path in cover, so only online covers may lose their query.
   song.copy(localUri="",cover=if(song.musicSource==MusicSource.LOCAL)song.cover else song.cover.substringBefore('?'))
  }
  if(kept.isEmpty())Files.deleteIfExists(file.toPath()) else{
   file.parentFile.mkdirs()
   val tmp=File.createTempFile("queue",".tmp",file.parentFile)
   try{
    tmp.writeText(queueJson.encodeToString(kept))
    Files.move(tmp.toPath(),file.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE)
   }finally{tmp.delete()}
  }
  saved=songs.toList()
 }
 fun load():List<CloudSong> =runCatching{
  if(file.isFile)queueJson.decodeFromString<List<CloudSong>>(file.readText()) else emptyList()
 }.getOrDefault(emptyList()).also{saved=it}
}

/** Where [song] is in a restored list, or -1. Local song IDs are handed out again on every start, so those match by path. */
internal fun List<CloudSong>.positionOf(song:CloudSong)=indexOfFirst{it.musicSource==song.musicSource&&
 if(song.musicSource==MusicSource.LOCAL)it.cover==song.cover else it.id==song.id}
