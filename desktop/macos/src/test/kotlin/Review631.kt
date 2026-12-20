@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.data.song.*
import io.github.currencortex.music.data.library.Playlist
import io.github.currencortex.music.data.kugou.KugouUserPlaylistPage
import io.github.currencortex.music.data.settings.AudioProvider
import kotlinx.coroutines.*
import java.awt.Frame
import java.io.File

// Run with an isolated user.home. No live account or playback requests required.
fun main(args:Array<String>):Unit=runBlocking(Dispatchers.Main){
 check(!stateFile.exists())
 val kg=Song(37,"同 ID 队列测试","酷狗音乐",musicSource=MusicSource.KUGOU)
 val all=(1L..601L).map{kg.copy(id=it)}
 val list=Playlist(9,"分页","","","kugou",1,601,emptyList())
 val calls=mutableListOf<Int>()
 val tracks=collectKugouTracks{page->
  calls+=page
  KugouUserPlaylistPage(list.copy(songs=all.drop((page-1)*300).take(300)),page<3)
 }
 check(calls==listOf(1,2,3)&&tracks==all)
 check(collectKugouTracks{KugouUserPlaylistPage(list)}.isEmpty())
 check(runCatching{collectKugouTracks{KugouUserPlaylistPage(list.copy(songs=all.take(300)),true)}}.exceptionOrNull() is IllegalStateException)
 println("PASS KuGou 300+300+1 in order, empty and repeated pages")
 val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main)
 val s=Library(scope)
 val d=s.desk
 val window=Frame()
 try{
  s.start()
  s.opt.provider=AudioProvider.NETEASE
  val qs=kg.copy(musicSource=MusicSource.QISHUI)
  d.play(listOf(qs),0,restore=12.0)
  delay(120)
  check(!d.qishuiReady.isCompleted&&d.opening==qs)
  d.cancel()
  scope.launch{d.observeAccounts()}
  withTimeout(5000){d.qishuiReady.await()}
  check(d.opening==null&&d.loading==null)
  println("PASS Qishui restore waits, cancellation survives grant completion")
  val songs=listOf(kg.copy(musicSource=MusicSource.NETEASE,artists="网易云音乐"),kg)
  songs.forEach{song->
   s.items.add(Track(File(song.musicSource.name+".mp3"),song.copy(id= -37L),null,Color.DarkGray,Nearby(emptyList(),emptyList()),emptyList(),null))
  }
  val scene=ImageComposeScene(720,200,coroutineContext=Dispatchers.Main){
   Box(Modifier.fillMaxSize().background(Color(0xff17191e)).padding(16.dp)){MusicList(s,window)}
  }
  try{
   repeat(8){delay(40);scene.render(System.nanoTime()).close()}
   if(args.isNotEmpty())scene.render(System.nanoTime()).use{image->
    image.encodeToData()!!.use{File(args[0]).writeBytes(it.bytes)}
   }
   println("PASS MusicList renders two sources with ID -37")
  }finally{scene.close()}
 }finally{scope.cancel();window.dispose()}
}
