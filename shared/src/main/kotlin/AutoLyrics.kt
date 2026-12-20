import androidx.compose.runtime.*
import kotlinx.coroutines.*
import java.io.File
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.feature.lyrics.parser.LrcParser
import kotlin.math.abs

val CloudSong?.isBiliVideo get()=this?.musicSource==MusicSource.BILIBILI
val Library.biliVideo get()=(desk.opening?:current?.song).isBiliVideo
const val autoLabel="自动匹配歌词"
interface LyricLookup {
 fun search(q:String):List<Hit>
 fun lyrics(id:Long):File
}
private fun words(t:Track)=cleanTitle(t.song.name).replace(Regex("""^\d{1,3}[.、_-]\s+"""),"").trim()
fun queryFor(t:Track):String{
 val artist=t.song.artists.takeUnless{it=="未知艺人"||it in t.song.name}.orEmpty()
 return (words(t).replace(" - "," ")+" "+artist).trim().take(140)
}
fun bestHit(t:Track,hits:List<Hit>):Hit?{
 val title=normalizedName(words(t))
 val artist=normalizedName(t.song.artists.takeUnless{it=="未知艺人"}.orEmpty())
 val ms=t.song.durationMs.toDouble()
 val intended=Regex("""\[(\d{5,})\]\s*$""").find(t.file.nameWithoutExtension)?.groupValues?.get(1)?.toLongOrNull()
 val candidates=hits.distinctBy{it.id}.mapNotNull{h->
  val name=normalizedName(h.title)
  val band=normalizedName(h.artist)
  if(name.isBlank()||h.id<=0)return@mapNotNull null
  val both=band.isNotEmpty()&&(title==name+band||title==band+name)
  if(!both&&title!=name)return@mapNotNull null
  val known=artist.isNotEmpty()
  if(known&&!(artist==band||h.artist.split("/",",","&","、").any{normalizedName(it)==artist}))return@mapNotNull null
  val delta=abs(ms-h.ms)
  val timed=ms>0&&h.ms>0
  if(timed&&delta>if(known||both||h.id==intended)4500 else 1800)return@mapNotNull null
  if(!known&&!both&&h.id!=intended&&!timed)return@mapNotNull null
  h to (if(timed)delta else 5000.0)
 }.sortedBy{it.second}
 candidates.firstOrNull{it.first.id==intended}?.let{return it.first}
 val best=candidates.firstOrNull()?:return null
 if(candidates.drop(1).any{it.second-best.second<1200&&normalizedName(it.first.artist)!=normalizedName(best.first.artist)})return null
 return best.first
}

class AutoLyrics(private val s:Library,private val lookup:LyricLookup){
 val state=mutableStateMapOf<String,String>()
 private val pending=linkedSetOf<String>()
 private var job:Job?=null
 private val tried=mutableMapOf<String,Long>()
 private val enabled get()=s.opt.on(autoLabel)
 // A known cloud ID never waits in the local import/search queue.
 private data class Match(val file:File,val lines:List<io.github.currencortex.music.feature.lyrics.model.LyricLine>)
 private var fetching:Deferred<Match?>?=null
 private var requestedId:Long?=null
 private var delivery:Job?=null
 private var deliveryKey:String?=null
 fun begin(id:Long,force:Boolean=false){
  if(!enabled||(!force&&requestedId==id&&fetching!=null))return
  fetching?.cancel();requestedId=id
  fetching=s.scope.async(Dispatchers.IO){
   try{
    val cache=File(support,"Lyrics/$id.json")
    if(!force&&lookup===Ncm&&cache.isFile){
     val lines=parseLyrics(cache)
     if(lines.isNotEmpty())return@async Match(cache,lines)
    }
    val file=lookup.lyrics(id)
    val lines=parseLyrics(file)
    if(lines.isEmpty())null else Match(file,lines)
   }catch(e:CancellationException){throw e}catch(_:Exception){null}
  }
 }
 private fun online(t:Track,key:String,force:Boolean){
  if(deliveryKey==key&&delivery?.isActive==true&&!force)return
  val id=s.opt.links[key]?:-t.song.id
  delivery?.cancel();deliveryKey?.let{state.remove(it)}
  begin(id,force||fetching?.isCancelled==true)
  val result=fetching?:return
  deliveryKey=key
  state[key]="正在匹配歌词…"
  delivery=s.scope.launch{
   val match=result.await()
   if(!enabled||s.key!=key||key in s.overrides||deliveryKey!=key||s.desk.opening!=null)return@launch
   if(match==null){
    state[key]="暂未获取歌词，可稍后重试"
    if(fetching===result)fetching=null
    return@launch
   }
   s.autoFiles[key]=match.file.absolutePath
   s.lyrics=match.lines;s.lyricSource="自动匹配 · 网易云音乐"
   state.remove(key)
   s.info("已自动匹配"+s.timingLabel())
  }
 }
 private var subtitleJob:Job?=null
 private var subtitleKey:String?=null
 private fun subtitles(t:Track,k:String,force:Boolean){
  if(s.key!=k||k in s.overrides||(!force&&(s.lyrics.isNotEmpty()||subtitleKey==k)))return
  subtitleJob?.cancel()
  subtitleKey?.let{state.remove(it)}
  subtitleKey=k
  state[k]="正在加载 AI 字幕…"
  val song=t.song.copy(id= -t.song.id)
  subtitleJob=s.scope.launch{
   val lines=try{
    withContext(Dispatchers.IO){
     s.desk.platforms.bili.lyrics(song,true)?.let{LrcParser.parse(it).lines}.orEmpty()
    }
   }catch(e:CancellationException){throw e}catch(_:Exception){emptyList()}
   if(subtitleKey!=k||k!=s.key||k in s.overrides){state.remove(k);if(subtitleKey==k)subtitleKey=null;return@launch}
   s.lyrics=lines
   s.lyricSource=if(lines.isEmpty())"暂无字幕" else "哔哩哔哩 · AI 字幕"
   if(lines.isEmpty())state[k]="暂无字幕" else state.remove(k)
  }
 }
 fun cancel(key:String){
  if(subtitleKey==key){subtitleJob?.cancel();subtitleKey=null}
  if(deliveryKey==key){delivery?.cancel();deliveryKey=null}
  pending.remove(key);state.remove(key);tried.remove(key)
 }
 fun switch(on:Boolean){
  s.opt.flags[autoLabel]=on;s.store()
  if(!on){val reading=state.filter{(k,v)->v=="正在加载歌词…"||k==subtitleKey};delivery?.cancel();fetching?.cancel();fetching=null;deliveryKey=null;job?.cancel();job=null;pending.clear();state.clear();state.putAll(reading);tried.clear()}
  else s.current?.let{request(it,true)}
 }
 fun request(t:Track,force:Boolean=false){
  val key=t.file.stable()
  if(t.song.isBiliVideo){subtitles(t,key,force);return}
  if(t.online&&!t.song.alternate){
   if(enabled&&key==s.key&&key !in s.overrides&&(force||s.lyrics.isEmpty()))online(t,key,force)
   return
  }
  if(!enabled||key in s.overrides||(!t.song.alternate&&(t.song.durationMs<=0L||queryFor(t).isBlank())))return
  if(key==s.key&&s.lyrics.isNotEmpty())return
  if(!force&&System.currentTimeMillis()-(tried[key]?:0L)<600000L)return
  tried[key]=System.currentTimeMillis()
  state[key]="等待匹配歌词";pending.add(key)
  if(job?.isActive!=true)job=s.scope.launch{
   while(isActive&&enabled&&pending.isNotEmpty()){
    val k=if(s.key in pending)s.key else pending.first()
    pending.remove(k)
    val track=s.items.find{it.file.stable()==k}?:continue
    if(k in s.overrides){state.remove(k);continue}
    val prior=s.opt.links[k]
    fun valid()=enabled&&s.items.any{it.song.id==track.song.id&&it.file==track.file}&&k !in s.overrides&&prior==s.opt.links[k]&&k in state
    try{
     val cache=s.autoFiles[k]?.let(::File)
     val local=withContext(Dispatchers.IO){(track.near.texts+listOfNotNull(cache)).any{parseLyrics(it).isNotEmpty()}}
     if(local){if(state[k]!="正在加载歌词…")state.remove(k);tried.remove(k);continue}
     if(!valid()){state.remove(k);tried.remove(k);continue}
     state[k]="正在匹配歌词…"
     val id=if(track.song.alternate) -track.song.id else prior?:withContext(Dispatchers.IO){bestHit(track,lookup.search(queryFor(track)))?.id}
     if(!valid()){state.remove(k);tried.remove(k);continue}
     if(id==null)state[k]="未找到可靠版本，可手动匹配"
     else{
      val result=withContext(Dispatchers.IO){
       val file=if(track.song.alternate)s.desk.platforms.lyricFile(track.song.copy(id=id),force) else lookup.lyrics(id)
       require(parseLyrics(file).isNotEmpty())
       file
      }
      if(!valid()){state.remove(k);tried.remove(k);continue}
      s.autoFiles[k]=result.absolutePath
      state.remove(k)
      if(s.key==k){s.loadLyrics();s.info("已自动匹配"+s.timingLabel())}
      s.store()
     }
    }catch(e:CancellationException){throw e}
    catch(e:Exception){if(valid())state[k]="暂未获取歌词，可稍后重试"}
    delay(450)
   }
  }
 }
}
