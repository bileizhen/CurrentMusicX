import com.sun.jna.Library as NativeLibrary
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.io.File
import javax.sound.sampled.*

private interface Wasapi:NativeLibrary {
 fun output_open():Pointer?
 fun output_capacity(handle:Pointer):Int
 fun output_padding(handle:Pointer):Int
 fun output_running(handle:Pointer,run:Int):Int
 fun output_write(handle:Pointer,pcm:ByteArray,frames:Int):Int
 fun output_close(handle:Pointer)
}

private val bridge by lazy {Native.load(File(home,"CurrentDialogs.dll").absolutePath,Wasapi::class.java)}
internal class OutputDevice(format:AudioFormat){
 private val handle=try{bridge.output_open()}catch(_:LinkageError){null}
 private val fallback=if(handle==null)AudioSystem.getSourceDataLine(format).apply{open(format,19200)} else null
 val name=if(handle!=null)"WASAPI · 共享模式" else "Java Sound · 兼容模式"
 val bufferSize=if(handle!=null)bridge.output_capacity(handle)*4 else fallback!!.bufferSize
 private var submitted=0L
 var isRunning=false
  private set
 private fun checked(result:Int):Int{
  if(result<0)throw LineUnavailableException("WASAPI device unavailable")
  return result
 }
 private fun padding()=checked(bridge.output_padding(handle!!))
 val longFramePosition:Long get()=fallback?.longFramePosition?: (submitted-padding()).coerceAtLeast(0)
 fun available()=fallback?.available()?:bufferSize-padding()*4
 fun start(){
  if(handle!=null)checked(bridge.output_running(handle,1)) else fallback!!.start()
  isRunning=true
 }
 fun stop(){
  if(handle!=null)checked(bridge.output_running(handle,0)) else fallback!!.stop()
  isRunning=false
 }
 fun write(data:ByteArray,offset:Int,size:Int):Int{
  if(handle==null)return fallback!!.write(data,offset,size)
  require(offset>=0&&size>0&&size%4==0&&offset<=data.size-size)
  val pcm=if(offset==0)data else data.copyOfRange(offset,offset+size)
  checked(bridge.output_write(handle,pcm,size/4))
  submitted+=size/4
  return size
 }
 fun close(){
  if(handle!=null)bridge.output_close(handle) else fallback!!.close()
 }
}
