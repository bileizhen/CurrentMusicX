import io.github.currencortex.music.data.settings.EqualizerSettings
import kotlinx.serialization.json.*
import org.bytedeco.javacv.*
import org.bytedeco.ffmpeg.global.avutil.*
import java.io.*
import java.nio.*
import java.util.Base64
import javax.sound.sampled.*
import kotlin.concurrent.thread
import kotlin.math.*

/** One decoder per playback generation. Only its worker touches FFmpeg and Java Sound. */
object Audio {
 @Volatile var deviceName="WASAPI · 优先使用共享模式"
  private set
 private const val RATE=48000
 private val output=AudioFormat(RATE.toFloat(),16,2,true,false)
 @Volatile private var current:Playback?=null
 @Volatile private var gain=.65
 @Volatile private var speed=1.0
 @Volatile private var bands=emptyList<Int>()
 @Volatile private var failure:String?=null
 fun error():String?=failure.also{failure=null}
 private class Playback(val file:String,val total:Long,val start:Double,val tempo:Double,val gains:List<Int>){
  @Volatile var active=false
  @Volatile var ended=false
  @Volatile var retry=false
  @Volatile var position=start
  @Volatile var rms=0.0
  @Volatile var hz=0
  @Volatile var channels=0
  var worker:Thread?=null
  fun play(){
   active=true
   if(worker?.isAlive!=true)worker=thread(isDaemon=true,name="CurrentMusic playback"){
    try{decode()}catch(e:Exception){
     if(java.lang.Boolean.getBoolean("cmx.timing"))println("playback error ${e.javaClass.simpleName}")
     if(current===this){
      if(total>0)retry=true else {
       failure=if(e is LineUnavailableException||e is IllegalArgumentException)"无法打开音频输出设备" else "音频解码失败，请检查文件"
       active=false
      }
     }
    }
   }
  }
  private fun decode(){
   val begin=System.nanoTime()
   fun log(step:String){if(java.lang.Boolean.getBoolean("cmx.timing"))println("$step ${(System.nanoTime()-begin)/1000000}ms ${File(file).length()}/$total")}
   log("decoder")
   reader(file).use{g->
    if(total>0){g.setOption("probesize","128000");g.setOption("analyzeduration","120000")}
    g.sampleFormat=AV_SAMPLE_FMT_S16
    g.sampleRate=RATE
    g.audioChannels=2
    g.start()
    log("started")
    val stream=g.formatContext.streams(g.audioStream).codecpar()
    hz=stream.sample_rate();channels=stream.ch_layout().nb_channels()
    if(start>0)g.setAudioTimestamp((start*1e6).toLong())
    if(current!==this)return
    val effects=mutableListOf<String>()
    gains.forEachIndexed{i,v->if(v!=0)effects+="equalizer=f=${EqualizerSettings.FREQUENCIES[i]}:width_type=q:width=1:g=${v/100.0}"}
    if(tempo!=1.0)effects+="atempo=$tempo"
    if(effects.isNotEmpty())effects+="aformat=sample_fmts=s16:channel_layouts=stereo"
    (if(effects.isEmpty())null else FFmpegFrameFilter(effects.joinToString(","),2)).use{filter->
     if(filter!=null){filter.sampleFormat=AV_SAMPLE_FMT_S16;filter.sampleRate=RATE;filter.start()}
     val line=OutputDevice(output)
     try{
      if(current===this)deviceName=line.name
      log("device")
      var bytes=ByteArray(32768)
      fun ready():Boolean{
       while(current===this&&!active){if(line.isRunning)line.stop();Thread.sleep(10)}
       if(current!==this)return false
       if(!line.isRunning)line.start()
       return true
      }
      while(ready()){
       val input=g.grabSamples()
       filter?.push(input)
       while(ready()){
        val frame=(if(filter==null)input else filter.pullSamples())?:break
        val pcm=frame.samples[0] as ShortBuffer
        val count=pcm.remaining()
        if(count==0)break
        if(count*2>bytes.size)bytes=ByteArray(count*2)
        val scale=gain
        var energy=0.0
        for(i in 0 until count){
         val n=pcm.get().toInt()
         energy+=n.toDouble()*n
         val v=(n*scale).roundToInt().coerceIn(-32768,32767)
         bytes[i*2]=v.toByte();bytes[i*2+1]=(v shr 8).toByte()
        }
        rms=sqrt(energy/count)/32768.0
        var off=0
        while(off<count*2&&ready()){
         val size=min(line.available(),count*2-off) and -4
         if(size>0)off+=line.write(bytes,off,size) else Thread.sleep(4)
         position=start+line.longFramePosition*tempo/RATE
        }
        if(filter==null)break
       }
       if(input==null){
        val deadline=System.nanoTime()+500000000L
        while(ready()&&line.available()<line.bufferSize&&System.nanoTime()<deadline){position=start+line.longFramePosition*tempo/RATE;Thread.sleep(6)}
        if(current===this){
         if(total>0&&File(file).length()<total)retry=true else ended=true
        }
        break
       }
      }
     }finally{line.close()}
    }
   }
  }
 }
 private fun reader(path:String)=FFmpegFrameGrabber(File(path)).apply{
  setOption("protocol_whitelist","file")
  setOption("format_whitelist","aac,aiff,ape,asf,caf,flac,mov,mp3,ogg,wav,wv,matroska,webm,avi,flv,image2,jpeg_pipe,png_pipe,webp_pipe")
 }
 fun prepare(){FFmpegFrameGrabber.tryLoad();FFmpegFrameFilter.tryLoad();org.bytedeco.ffmpeg.global.avutil.av_log_set_level(AV_LOG_ERROR)}
 fun decodable(path:String)=runCatching{reader(path).use{it.start();it.hasAudio()&&it.grabSamples()!=null}}.getOrDefault(false)
 fun meta(path:String):ByteArray{
  val data=reader(path).use{g->
   g.start()
   buildJsonObject{
    fun field(key:String)=g.metadata.entries.firstOrNull{it.key.equals(key,true)}?.value.orEmpty()
    put("title",field("title"));put("artist",field("artist"));put("albumName",field("album"))
    put("seconds",g.lengthInTime/1e6)
    for(i in 0 until g.formatContext.nb_streams()){
     val pkt=g.formatContext.streams(i).attached_pic()
     if(pkt.size() in 1..20000000){
      val bytes=ByteArray(pkt.size());pkt.data().get(bytes)
      put("art",Base64.getEncoder().encodeToString(bytes));break
     }
    }
   }
  }
  return data.toString().encodeToByteArray()
 }
 fun cover(file:String,edge:Int)=WindowsVideo.cover(file,edge)
 @Synchronized fun load(path:String):Double{
  current=null;failure=null
  return runCatching{reader(path).use{g->
   g.start();require(g.hasAudio())
   current=Playback(path,0,0.0,speed,bands).also{it.hz=g.sampleRate;it.channels=g.audioChannels}
   g.lengthInTime/1e6
  }}.getOrDefault(0.0)
 }
 @Synchronized fun stream(path:String,length:Long):Boolean{
  failure=null;current=Playback(path,length,0.0,speed,bands)
  return true
 }
 private fun restart(at:Double){
  val p=current?:return
  val next=Playback(p.file,p.total,at,speed,bands)
  next.hz=p.hz;next.channels=p.channels;current=next
  if(p.active&&!p.ended)next.play()
 }
 @Synchronized fun eq(enabled:Boolean,gains:IntArray):Boolean{
  val next=if(enabled)gains.take(5) else emptyList()
  if(next!=bands){bands=next;current?.let{restart(it.position)}}
  return true
 }
 @Synchronized fun cmd(code:Int,x:Double=0.0):Double{
  val p=current
  when(code){
   0->return if(p?.ended==true)-1.0 else p?.position?:0.0
   1->{if(p==null)return 0.0;if(p.ended||failure!=null||p.worker?.isAlive==false){failure=null;restart(0.0)};current?.play();return 1.0}
   2->p?.active=false
   3->restart(x.coerceAtLeast(0.0))
   4->gain=x.coerceIn(0.0,1.0)
   5->return if(p?.active==true)p.rms else 0.0
   6->return if(p?.active==true&&!p.ended)1.0 else 0.0
   7->{current=null;failure=null}
   8->{val rate=x.coerceIn(.5,2.0);if(rate!=speed){speed=rate;p?.let{restart(it.position)}}}
   9->return p?.hz?.toDouble()?:0.0
   10->return p?.channels?.toDouble()?:0.0
   11->return if(bands.isNotEmpty())1.0 else 0.0
   12->return when{p==null||p.total==0L->0.0;p.retry->-1.0;File(p.file).length()>=p.total->0.0;else->1.0}
  }
  return x
 }
 fun frame(file:String?,seconds:Double)=WindowsVideo.art(file,seconds)
 fun mvOpen(src:String)=WindowsVideo.open(src)
 fun mvClose(id:Long)=WindowsVideo.close(id)
 fun mvFrame(id:Long,pos:Double,rate:Float,jump:Boolean)=WindowsVideo.frame(id,pos,jump)
 fun video(url:String)=java.awt.Desktop.getDesktop().browse(java.net.URI(url))
 fun remote()=WindowsMedia.events.poll()?:0
 fun now(title:String?,artist:String?,pos:Double,dur:Double,rate:Double,artwork:String?=null)=WindowsMedia.title(title,artist)
}
