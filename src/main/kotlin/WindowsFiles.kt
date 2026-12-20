import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import java.awt.EventQueue
import java.awt.KeyboardFocusManager
import java.awt.Toolkit
import java.awt.Window
import java.io.File
import java.util.concurrent.FutureTask
import kotlin.concurrent.thread

internal enum class FileChoice(val title:String,val label:String,val extensions:Collection<String>,val mode:Int=0,val suggestion:String=""){
 MUSIC("导入音乐或 ZIP","音乐和压缩包",formats,1),
 DOWNLOAD("选择歌曲下载目录","文件夹",emptyList(),2),
 FOLDER("选择音乐文件夹","文件夹",emptyList(),2),
 LYRICS("选择同步歌词","歌词文件",lyricTypes),
 COVER("选择动态封面","视频文件",listOf("mp4","mov","m4v")),
 PHOTO("选择图片","图片文件",listOf("jpg","jpeg","png")),
 FONT("导入字体","字体文件",listOf("ttf","otf")),
 POSTER("保存海报","PNG 图片",listOf("png"),3,"歌词海报.png"),
 REPORT("导出诊断摘要","文本文档",listOf("txt"),3,"CurrentMusic-diagnostics.txt")
}

internal interface ExplorerDialogs:com.sun.jna.Library{
 fun choose_paths(owner:Pointer?,mode:Int,title:WString,label:WString,filter:WString,
                  suggested:WString,extension:WString,result:Pointer,capacity:Int):Int
}
private val dialogs by lazy { Native.load(File(home,"CurrentDialogs.dll").absolutePath,ExplorerDialogs::class.java) }
private var modal=false

private fun showPicker(kind:FileChoice,owner:Pointer?):List<File>{
 val capacity=1024*1024
 return Memory(capacity*2L).use{buf->
  val status=dialogs.choose_paths(owner,kind.mode,WString(kind.title),WString(kind.label),
   WString(kind.extensions.joinToString(";"){"*.$it"}),WString(kind.suggestion),
   WString(kind.extensions.firstOrNull().orEmpty()),buf,capacity)
  if(status==1)return@use emptyList()
  check(status==0)
  buildList{
   var offset=0L
   while(offset<buf.size()){
    val name=buf.getWideString(offset)
    if(name.isEmpty())break
    add(File(name))
    offset+=2L*(name.length+1)
   }
  }
 }
}

// Run COM on its own STA and keep AWT dispatching paint and playback events.
internal fun Library.pick(kind:FileChoice,window:Window?=KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow):List<File>{
 if(modal)return emptyList()
 modal=true
 return try{
  val owner=window?.takeIf{it.isDisplayable}?.let{Native.getWindowPointer(it)}
  val loop=Toolkit.getDefaultToolkit().systemEventQueue.createSecondaryLoop()
  val task=FutureTask{showPicker(kind,owner)}
  thread(isDaemon=true,name="CurrentMusic Windows picker"){
   try{task.run()}finally{EventQueue.invokeLater{loop.exit()}}
  }
  if(EventQueue.isDispatchThread())loop.enter()
  task.get()
 }catch(_:Exception){
  info("无法打开系统文件窗口，请检查应用是否完整解压")
  emptyList()
 }finally{modal=false}
}
