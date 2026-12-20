package io.github.currencortex.music.ui.theme
import androidx.compose.runtime.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.platform.Typeface
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import java.io.File
import support
val LocalSongFont=staticCompositionLocalOf<FontFamily>{FontFamily.Default}
val LocalAppFont=staticCompositionLocalOf<FontFamily>{FontFamily.Default}
val directory get()=File(support,"Fonts")
val choices=listOf("系统默认","OPPO Sans","霞鹜文楷")
val installed by lazy {
 val fm=FontMgr.default
 (0 until fm.familiesCount).map{fm.getFamilyName(it)}.filterNot{it.startsWith(".")}.distinct().sorted()
}
fun String.fontTitle()=substringAfter("mac:").substringAfter("file:").substringAfter("__").substringBeforeLast(".ttf").substringBeforeLast(".otf")
fun face(id:String):FontFamily=runCatching{
 when(id){
  "系统默认"->{
   val family=listOf("Microsoft YaHei UI","Microsoft YaHei","微软雅黑").firstOrNull{it in installed}
   val font=family?.let{FontMgr.default.matchFamilyStyle(it,FontStyle.NORMAL)}
   if(font!=null)FontFamily(Typeface(font)) else FontFamily(Font("fonts/oppo_sans_regular.ttf"))
  }
  "OPPO Sans"->FontFamily(Font("fonts/oppo_sans_regular.ttf"))
  "霞鹜文楷"->FontFamily(Font("fonts/lxgw_wenkai_regular.ttf"),Font("fonts/lxgw_wenkai_medium.ttf",FontWeight.Medium))
  else->when{
   id.startsWith("mac:")&&id.drop(4) in installed->FontFamily(Typeface(requireNotNull(FontMgr.default.matchFamilyStyle(id.drop(4),FontStyle.NORMAL))))
   id.startsWith("file:")&&File(id.drop(5)).name==id.drop(5)->{
    val f=File(directory,id.drop(5));require(f.isFile)
    FontFamily(Font(f))
   }
   else->FontFamily.Default
  }
 }
}.getOrDefault(FontFamily.Default)
fun importFont(f:File):String{
 require(f.extension.lowercase() in listOf("ttf","otf")&&f.length() in 1..100000000)
 val family=requireNotNull(FontMgr.default.makeFromFile(f.absolutePath)).use{it.familyName}
 directory.mkdirs()
 val out=File(directory,java.util.UUID.randomUUID().toString()+"__"+family.replace(Regex("[^\\p{L}\\p{N} -]"),"_").take(50)+"."+f.extension.lowercase())
 f.copyTo(out)
 return "file:"+out.name
}
