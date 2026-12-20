import java.io.*
import java.nio.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import org.bytedeco.javacv.FFmpegFrameGrabber
import org.bytedeco.ffmpeg.global.avutil.AV_PIX_FMT_BGRA
import javax.imageio.ImageIO

object WindowsVideo {
 private class Decoder(val source:String,val square:Boolean):AutoCloseable{
  val g=FFmpegFrameGrabber(source)
  var last=-1.0
  val width:Int
  val height:Int
  init{
   try{
    val local=File(source).isAbsolute
    require(local||source.startsWith("https://"))
    g.setOption("protocol_whitelist",if(local)"file" else "https,tls,tcp,crypto")
    g.setOption("rw_timeout","6000000")
    g.setOption("threads","2")
    g.start()
    val w=g.imageWidth;val h=g.imageHeight
    require(w in 1..8192&&h in 1..8192)
    val scale=if(square)576.0/minOf(w,h) else minOf(1.0,960.0/maxOf(w,h))
    width=(w*scale).toInt().coerceAtLeast(if(square)576 else 1)
    height=(h*scale).toInt().coerceAtLeast(if(square)576 else 1)
    require(width<=4096&&height<=4096)
    g.stop();g.imageWidth=width;g.imageHeight=height;g.pixelFormat=AV_PIX_FMT_BGRA;g.start()
   }catch(e:Throwable){g.close();throw e}
  }
  fun at(sec:Double,jump:Boolean):ByteArray?{
   val len=g.lengthInTime/1e6
   val t=if(len>0)sec%len else sec
   if(last>=0&&!jump&&t>=last&&t-last<.015)return null
   if(t<last-.1||t-last>0.65&&last>=0||last<0&&t>.3||jump&&t>.3)g.setVideoTimestamp((t*1e6).toLong())
   var f=g.grabImage()?:return null
   var n=0
   while(f.timestamp<t*1e6-40000&&n++<24)f=g.grabImage()?:return null
   last=maxOf(t,f.timestamp/1e6)
   val w=if(square)576 else width;val h=if(square)576 else height
   val buffer=(f.image[0] as ByteBuffer).duplicate()
   val offset=if(square)0 else 8
   val raw=ByteArray(w*h*4+offset)
   if(!square)ByteBuffer.wrap(raw).order(ByteOrder.nativeOrder()).putInt(w).putInt(h)
   for(y in 0 until h){
    buffer.position((y+(height-h)/2)*f.imageStride+((width-w)/2)*4)
    buffer.get(raw,offset+y*w*4,w*4)
   }
   return raw
  }
  override fun close()=g.close()
 }
 private var artwork:Decoder?=null
 private val ids=AtomicLong()
 private val sessions=ConcurrentHashMap<Long,Decoder>()
 fun open(src:String)=runCatching{val d=Decoder(src,false);ids.incrementAndGet().also{sessions[it]=d}}.getOrDefault(0L)
 fun close(id:Long){sessions.remove(id)?.close()}
 fun frame(id:Long,pos:Double,jump:Boolean)=sessions[id]?.at(pos,jump)
 @Synchronized fun art(file:String?,seconds:Double):ByteArray?=runCatching{
  if(artwork?.source!=file){artwork?.close();artwork=null;if(file!=null)artwork=Decoder(file,true)}
  artwork?.at(seconds,false)
 }.getOrNull()
 fun cover(file:String,edge:Int):ByteArray?=runCatching{
  val f=File(file)
  require(f.length() in 1..20000000)
  val bytes=f.readBytes()
  val image=org.jetbrains.skia.Image.makeFromEncoded(bytes)
  image.use{
   require(it.width in 1..16000&&it.height in 1..16000)
   val scale=minOf(1.0,edge.toDouble()/maxOf(it.width,it.height))
   org.jetbrains.skia.Surface.makeRasterN32Premul(maxOf(1,(it.width*scale).toInt()),maxOf(1,(it.height*scale).toInt())).use{s->
    s.canvas.drawImageRect(it,org.jetbrains.skia.Rect.makeWH(s.width.toFloat(),s.height.toFloat()))
    s.makeImageSnapshot().use{snap->snap.encodeToData()?.use{d->d.bytes}}
   }
  }
 }.getOrElse{File(file).readBytes()}
}
