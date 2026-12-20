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

fun setOverlayInput(window:Window,locked:Boolean){
 if(!windows)return
 val api=com.sun.jna.platform.win32.User32.INSTANCE
 val handle=com.sun.jna.platform.win32.WinDef.HWND(Native.getWindowPointer(window))
 val style=api.GetWindowLong(handle,-20)
 val tools=(style or 0x80 or 0x08000000) and 0x40000.inv()
 api.SetWindowLong(handle,-20,if(locked)tools or 0x80000 or 0x20 else tools and 0x20.inv())
}
