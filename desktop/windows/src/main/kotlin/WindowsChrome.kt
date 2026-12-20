import java.awt.Window
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary

internal interface DesktopWindowManager: StdCallLibrary {
 fun DwmSetWindowAttribute(hwnd:Pointer,attribute:Int,value:IntByReference,size:Int):Int
}

internal fun applyWindowTheme(window:Window){
 if(!windows||!window.isDisplayable)return
 runCatching{
  val api=Native.load("dwmapi",DesktopWindowManager::class.java)
  val handle=Native.getWindowPointer(window)
  fun set(attribute:Int,value:Int)=api.DwmSetWindowAttribute(handle,attribute,IntByReference(value),4)
  // Windows 10 before 20H1 uses attribute 19. Caption colors require Windows 11.
  if(set(20,1)!=0)set(19,1)
  set(35,0x11100f)
  set(36,0xf7f7f7)
 }
}
