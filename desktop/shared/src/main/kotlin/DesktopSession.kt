import io.github.currencortex.music.feature.player.*
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.awt.Desktop
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.PopupMenu
import java.awt.MenuItem
import java.awt.desktop.AppReopenedListener
import javax.imageio.ImageIO
import javax.swing.SwingUtilities

@Composable internal fun PlayerVolume(s:Library){
 var expanded by remember{mutableStateOf(false)}
 var previous by remember{mutableFloatStateOf(.65f)}
 fun change(value:Float){s.volume=value.coerceIn(0f,1f);Audio.cmd(4,s.volume.toDouble())}
 Box{
  Tool(if(s.volume==0f)"volume_off" else "volume_up","调节音量",expanded){expanded=!expanded}
  androidx.compose.material.DropdownMenu(expanded,{expanded=false}){
   Row(Modifier.width(248.dp).padding(end=8.dp),verticalAlignment=Alignment.CenterVertically){
  Tool(if(s.volume==0f)"volume_off" else "volume_up",if(s.volume==0f)"取消静音" else "静音"){
   if(s.volume==0f)change(previous) else {previous=s.volume;change(0f)}
   s.store()
  }
  Box(Modifier.weight(1f)){
   PlayerSeekBar(s.volume,true,::change,{change(it);s.store()},{s.store()},Modifier,tint=secondary,isVolume=true)
  }
  Label("${(s.volume*100).toInt()}%",12,secondary,m=Modifier.width(44.dp).padding(start=6.dp))
   }
  }
 }
}

@Composable internal fun BackgroundWindow(s:Library,restore:()->Unit,quit:()->Unit):Boolean{
 var ready by remember{mutableStateOf(false)}
 val enabled=s.opt.on("关闭窗口时后台运行")
 DisposableEffect(enabled){
  val desktop=runCatching{Desktop.getDesktop()}.getOrNull()
  val listener=AppReopenedListener{SwingUtilities.invokeLater(restore)}
  val dock=desktop?.isSupported(Desktop.Action.APP_EVENT_REOPENED)==true
  if(dock)desktop.addAppEventListener(listener)
  val handler=desktop?.isSupported(Desktop.Action.APP_QUIT_HANDLER)==true
  if(handler)desktop.setQuitHandler{_,response->response.cancelQuit();SwingUtilities.invokeLater(quit)}
  val icon=if(enabled&&SystemTray.isSupported())runCatching{
   val menu=PopupMenu()
   menu.add(MenuItem("打开流声音乐").apply{addActionListener{restore()}})
   menu.add(MenuItem("播放 / 暂停").apply{addActionListener{s.toggle()}})
   menu.addSeparator()
   menu.add(MenuItem("退出流声音乐").apply{addActionListener{quit()}})
   TrayIcon(ImageIO.read(Library::class.java.getResource("/icon.png")),"流声音乐",menu).apply{
    isImageAutoSize=true
    addActionListener{restore()}
    SystemTray.getSystemTray().add(this)
   }
  }.getOrNull() else null
  ready=enabled&&(dock||icon!=null)
  if(enabled&&!ready)s.info("系统托盘不可用，关闭窗口将退出")
  onDispose{
   if(icon!=null)SystemTray.getSystemTray().remove(icon)
   if(dock)desktop.removeAppEventListener(listener)
   if(handler)desktop.setQuitHandler(null)
  }
 }
 return enabled&&ready
}
