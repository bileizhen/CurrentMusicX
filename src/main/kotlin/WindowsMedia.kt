import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.awt.EventQueue
import java.awt.Frame
import kotlin.concurrent.thread
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinUser

fun revealFile(file:File){
 if(windows)ProcessBuilder("explorer.exe","/select,",file.absolutePath).start()
 else java.awt.Desktop.getDesktop().open(file.parentFile)
}
object WindowsMedia{
 val events=ConcurrentLinkedQueue<Int>()
 @Volatile private var enabled=false
 @Volatile private var listening=false
 @Synchronized fun title(name:String?,artist:String?){
  enabled=name!=null
  if(windows&&enabled&&!listening){
   listening=true
   thread(isDaemon=true,name="Media keys"){
    try{
     val user=User32.INSTANCE
     val msg=WinUser.MSG()
     val keys=mapOf(3 to 0xB3,4 to 0xB0,5 to 0xB1,2 to 0xB2)
     val registered=keys.filter{(id,vk)->user.RegisterHotKey(null,id,0x4000,vk)}
     try{
      while(enabled){
       while(user.PeekMessage(msg,null,0x312,0x312,1))events.offer(msg.wParam.toInt())
       Thread.sleep(40)
      }
     }finally{registered.keys.forEach{user.UnregisterHotKey(null,it)}}
    }finally{listening=false}
   }
  }
  EventQueue.invokeLater{
   Frame.getFrames().firstOrNull{it.isShowing&&it.title.startsWith("流声音乐")}?.title=
    if(name==null)"流声音乐" else "流声音乐  ·  $name  —  ${artist.orEmpty()}"
  }
 }
}
