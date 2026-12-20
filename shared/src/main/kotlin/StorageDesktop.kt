import androidx.compose.runtime.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.*
import io.github.suqi8.coui.kmp.theme.COUITheme
import java.io.File
import java.nio.file.Files
import java.util.Locale
import kotlinx.coroutines.*
data class StorageUsage(
    val audio: Long = 0L,
    val audioTracks: Int = 0,
    val images: Long = 0L,
    val lyrics: Long = 0L,
    val shares: Long = 0L,
    val other: Long = 0L,
    val downloads: Long = 0L,
    val downloadCount: Int = 0,
    val essential: Long = 0L,
) {
    val data: Long get() = images + lyrics + shares + other
    val total: Long get() = audio + data + downloads + essential
}
internal fun formatStorageSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format(Locale.ROOT, "%.2f GB", bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> String.format(Locale.ROOT, "%.1f MB", bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 -> String.format(Locale.ROOT, "%.0f KB", bytes / (1L shl 10).toDouble())
    else -> "$bytes B"
}
internal fun storageBarSegments(usage: StorageUsage): List<Long> = listOf(
    usage.audio, usage.images, usage.lyrics, usage.shares, usage.other, usage.downloads, usage.essential,
)

/**
 * Fixed categorical hues in the same order as the rows, following the system storage page rather
 * than a single tint, so every segment can be matched to one line of 存储明细.
 */
internal val storageBarColors = listOf(
    Color(0xFF3B6EF6), // 音乐缓存
    Color(0xFF12A5C6), // 封面缓存
    Color(0xFF8B5CF6), // 歌词缓存
    Color(0xFFEC5FA8), // 分享图片
    Color(0xFF7C8AA5), // 其他缓存
    Color(0xFF22A06B), // 下载的资源
    Color(0xFF44506B), // 必要文件
)

/** A single track that splits proportionally; zero-sized parts simply do not occupy a segment. */
@Composable internal fun StorageBar(segments: List<Long>, colors: List<Color>, height: Dp = 10.dp) {
    Box(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(height / 2))
        .background(COUITheme.colorScheme.labelPrimary.copy(alpha = .08f))) {
        Row(Modifier.fillMaxSize()) {
            segments.forEachIndexed { index, value ->
                if (value > 0L) Box(Modifier.weight(value.toFloat()).fillMaxHeight().background(colors[index]))
            }
        }
    }
}private fun File.regular()=Files.isRegularFile(toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS)
internal fun File.freeLyrics(protected:Set<String>):List<File>{
 val folder=resolve("Lyrics")
 if(Files.isSymbolicLink(toPath())||Files.isSymbolicLink(folder.toPath()))return emptyList()
 return folder.listFiles().orEmpty().filter{it.regular()&&it.name.matches(Regex("[0-9]+[.]json"))&&it.absolutePath !in protected}
}
private fun File.diskBytes():Long{
 if(!exists()||Files.isSymbolicLink(toPath()))return 0
 return Files.walk(toPath()).use{paths->paths.mapToLong{val file=it.toFile();if(file.regular())file.length() else 0L}.sum()}
}
private fun TabletModel.protectedPaths()=(s.autoFiles.values+s.overrides.values+s.opt.movies.values+s.items.map{it.file.path}).map{File(it).absolutePath}.toSet()
internal fun TabletModel.idleAudio()=s.items.filter{t->
 t.online && t.file!=s.current?.file && !transferring(t.file) &&
 t.file.parentFile?.name?.startsWith("CurrentMusic-")==true && listOf("song-","stream-","lx-").any(t.file.name::startsWith) &&
 !Files.isSymbolicLink(t.file.parentFile.toPath()) && t.file.regular() &&
 s.items.none{!it.online && it.file.absoluteFile==t.file.absoluteFile}
}
internal fun TabletModel.clearSongs():Long{
 check(!s.busy)
 var bytes=preloadFile()?.length()?:0L
 clearPreload()
 var failed=false
 for(t in idleAudio()){
  val size=t.file.length()
  if(!t.file.delete()){failed=true;continue}
  bytes+=size
  s.remove(t)
  t.file.parentFile.delete()
 }
 check(!failed)
 return bytes
}
@Composable internal fun StorageScreen(d:TabletModel){
 var usage by remember{mutableStateOf(StorageUsage())}
 var memory by remember{mutableLongStateOf(0)}
 var revision by remember{mutableIntStateOf(0)}
 var target by remember{mutableStateOf("")}
 var note by remember{mutableStateOf("")}
 var busy by remember{mutableStateOf(false)}
 val labels=listOf("歌曲缓存","封面与社区图片","未使用的歌词缓存","全部可清理缓存")
 LaunchedEffect(revision){
  val protected=d.protectedPaths()
  val idle=d.idleAudio().map{it.file}
  val audio=d.s.items.filter{it.online&&it.file !in idle}.map{it.file}
  val preload=d.preloadFile()
  memory=artMemory()+ProfileArt.bytes()
  usage=withContext(Dispatchers.IO){
   val downloads=File(support,"Imports").diskBytes()+File(support,"Fonts").diskBytes()
   val lyrics=support.freeLyrics(protected).sumOf{it.length()}
   val active=audio.sumOf{it.length()}
   StorageUsage(audio=(preload?.length()?:0L)+idle.sumOf{it.length()},audioTracks=idle.size+(if(preload==null)0 else 1),lyrics=lyrics,other=active,downloads=downloads,
    essential=(support.diskBytes()-downloads-lyrics).coerceAtLeast(0))
  }
 }
 Label("应用数据与临时音频   "+formatStorageSize(usage.total),16)
 StorageBar(storageBarSegments(usage),storageBarColors,14.dp)
 SettingsGroup{
  listOf(0 to "歌曲缓存",2 to "未使用的歌词缓存",4 to "当前播放与传输中",5 to "导入资源与字体",6 to "资料库、设置和已关联歌词").forEach{(i,title)->
   val bytes=storageBarSegments(usage)[i]
   Row(Modifier.fillMaxWidth().padding(14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
    Box(Modifier.size(10.dp).background(storageBarColors[i],CircleShape))
    Label(title,15,m=Modifier.weight(1f));Label(formatStorageSize(bytes),14,secondary)
    if(i==0)TabletButton("清空歌曲缓存"){if(!busy)target=title}
    if(i==2&&bytes>0)TabletButton("清理"){if(!busy)target=title}
   }
  }
 }
 Label("内存缓存（估算）",16)
 Entry(labels[1],formatStorageSize(memory)+"   清理"){target=labels[1]}
 Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
  TabletButton("刷新"){revision++}
  TabletButton("清理缓存"){target=labels.last()}
 }
 Label(note,13,secondary)
 if(target.isNotBlank())SettingsGroup{
  Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
   Label(if(target==labels[0])"清空歌曲缓存？" else "清理"+target+"？",17,white,bold)
   androidx.compose.material.Text(if(target==labels[0]||target==labels.last())"清除已播放的临时音频与下一首预载。保留当前曲目、传输中的音频、播放列表和本地下载。再次播放需要联网。" else "保留已关联歌词、导入文件、字体和账号。",color=secondary)
   Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
    TabletButton("取消"){if(!busy)target=""}
    TabletButton(if(busy)"清理中…" else "确认清理",true){
     if(!busy){
      busy=true
      val type=labels.indexOf(target)
      d.s.scope.launch{
       try{
        val freed=if(type==3||type==0)d.clearSongs() else 0L
        if(type==3||type==1){ProfileArt.clear();artMemory(true)}
        if(type==3||type==2){
         val protected=d.protectedPaths()
         val files=withContext(Dispatchers.IO){support.freeLyrics(protected)}
         val now=d.protectedPaths()
         files.filterNot{it.absolutePath in now}.forEach{Files.deleteIfExists(it.toPath())}
        }
        note=if(type==0)"已释放 "+formatStorageSize(freed)+"，保留正在使用的歌曲" else "缓存已清理"
       }catch(_:Exception){note=if(d.s.busy)"正在更新资料库，请稍后再试" else "部分缓存未能清理"}finally{busy=false;target="";revision++}
      }
     }
    }
   }
  }
 }
}
