import androidx.compose.ui.graphics.Color
import io.github.currencortex.music.data.song.*
import io.github.currencortex.music.data.settings.AudioProvider
import java.nio.file.Files
import kotlinx.coroutines.*

// Run with an isolated user.home and the native audio bridge, never a real profile.
fun main():Unit=runBlocking(Dispatchers.Main){
 check(!stateFile.exists())
 val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main)
 val s=Library(scope)
 val d=s.desk
 val dir=Files.createTempDirectory("CurrentMusic-").toFile()
 try{
  s.start()
  s.opt.provider=AudioProvider.NETEASE
  val song=Song(37,"Resume",musicSource=MusicSource.NETEASE)
  d.play(listOf(song),0,restore=12.0)
  delay(150)
  check(!d.musicReady.isCompleted&&d.opening==song)
  d.cancel()
  val observe=scope.launch{d.observeAccounts()}
  withTimeout(5000){d.musicReady.await()}
  check(d.opening==null&&d.loading==null)
  observe.cancel()
  println("PASS resume waiting, cancellation and guest readiness")
  check(likeTarget(null,true)==null&&likeTarget(false,true)==null&&likeTarget(true,null)==null)
  check(likeTarget(false,false)==true&&likeTarget(true,true)==false)
  val kg=song.copy(musicSource=MusicSource.KUGOU)
  val qs=song.copy(musicSource=MusicSource.QISHUI)
  d.rememberLike(kg,true)
  check(d.confirmedLike(qs)==null&&d.confirmedLike(kg)==true)
  d.platformLikes[kg.musicSource to kg.id]=ConfirmedLike(-99,true)
  check(d.confirmedLike(kg)==null)
  println("PASS unknown, stale, explicit like targets and same-ID isolation")
  val tracks=listOf("stream-active","song-1","stream-2","lx-3","other").mapIndexed{i,name->
   val file=dir.resolve("$name.mp3").apply{writeBytes(byteArrayOf(1,2,3))}
   Track(file,kg.copy(id= -1L-i),null,Color.Black,Nearby(emptyList(),emptyList()),emptyList(),null)
  }
  s.items.addAll(tracks)
  s.queue.replace(tracks.map{it.song},0)
  s.index=0
  check(d.idleAudio()==tracks.subList(1,4))
  check(d.clearSongs()==9L)
  check(tracks.filter{it.file.exists()}==listOf(tracks.first(),tracks.last()))
  println("PASS cache cleanup and active/unknown file protection")
 }finally{scope.cancel();dir.deleteRecursively()}
}
