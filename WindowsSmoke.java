import java.io.*;
import java.util.*;
import java.nio.file.*;
import java.util.zip.*;
import java.lang.reflect.*;
public class WindowsSmoke {
 public static void main(String[] args)throws Exception{
  if(!System.getProperty("os.name").startsWith("Windows"))throw new Exception("Windows required");
  String value=UUID.randomUUID().toString();
  byte[] protectedBytes=com.sun.jna.platform.win32.Crypt32Util.cryptProtectData(value.getBytes(),1);
  if(!value.equals(new String(com.sun.jna.platform.win32.Crypt32Util.cryptUnprotectData(protectedBytes,1))))throw new Exception("DPAPI");
  System.out.println("Windows DPAPI OK");
  org.bytedeco.javacv.FFmpegFrameGrabber.tryLoad();
  org.bytedeco.javacv.FFmpegFrameFilter.tryLoad();
  System.out.println("FFmpeg decoder and filters OK");
  try(var image=org.jetbrains.skia.Image.Companion.makeFromEncoded(Files.readAllBytes(Path.of("app","icon.png")))){
   System.out.println("Skia OK "+image.getWidth());
  }
  try(var lib=com.sun.jna.NativeLibrary.getInstance(Path.of("app","CurrentDialogs.dll").toAbsolutePath().toString())){
   var output=lib.getFunction("output_open").invokePointer(new Object[]{});
   if(output!=null){
    try{
     if(lib.getFunction("output_capacity").invokeInt(new Object[]{output})<=0)throw new Exception("WASAPI buffer");
     if(lib.getFunction("output_write").invokeInt(new Object[]{output,new byte[4],1})<0)throw new Exception("WASAPI PCM");
     System.out.println("WASAPI shared buffer OK");
    }finally{lib.getFunction("output_close").invokeVoid(new Object[]{output});}
   }else System.out.println("WASAPI unavailable, using fallback");
   if(lib.getFunction("choose_paths").invokeInt(new Object[]{null,-1,null,null,null,null,null,null,0})!=0x80070057)
    throw new Exception("Unexpected file picker ABI");
  }
  System.out.println("Windows shell dialog bridge OK");
  Class.forName("MainKt");
  var startupJob=kotlinx.coroutines.JobKt.Job(null);
  try{
   var library=new Library(kotlinx.coroutines.CoroutineScopeKt.CoroutineScope(startupJob),Ncm.INSTANCE);
   if(library.getOpt()==null||library.getDesk()==null)throw new Exception("Desktop state init failed");
  }finally{startupJob.cancel(null);}
  System.out.println("Desktop classes OK");
 }
}
