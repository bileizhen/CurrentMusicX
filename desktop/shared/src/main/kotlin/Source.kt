import kotlinx.serialization.json.*
import java.net.URLEncoder
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import io.github.currencortex.music.feature.lyrics.parser.LyricsParser
object Ncm:LyricLookup{
 private val public=NetEase()
 override fun search(q:String)=public.read("search","keywords" to q,"limit" to "25")["songs"]!!.jsonArray.mapNotNull{
  val o=it.jsonObject
  Hit(o.v("ncm_id").toLongOrNull()?:return@mapNotNull null,o.v("name"),o.v("artists"),o.v("album"),o.v("duration").toDoubleOrNull()?:0.0)
 }
 override fun lyrics(id:Long):File{
  val obj=public.read("lyric/new","id" to "$id")
  require(LyricsParser.parse(obj).lines.isNotEmpty())
  val dir=File(support,"Lyrics").apply{mkdirs()}
  val file=File(dir,"$id.json")
  val temp=File.createTempFile("match",".tmp",dir)
  try{
   temp.writeText(obj.toString())
   require(temp.length()<=2097152)
   Files.move(temp.toPath(),file.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE)
  }finally{temp.delete()}
  return file
 }
 fun comments(id:Long,hot:Boolean)=public.read("comments/page","id" to "$id","sort" to if(hot)"hot" else "latest").rows("comments")
 fun link(id:Long)="https://music.163.com/song?id=$id"
}
fun JsonObject.v(k:String)=get(k)?.jsonPrimitive?.contentOrNull.orEmpty()
data class Hit(val id:Long,val title:String,val artist:String,val album:String,val ms:Double)
fun copyText(text:String)=java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text),null)
