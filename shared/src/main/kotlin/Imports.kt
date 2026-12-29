import java.io.File
import java.io.IOException
import java.nio.file.*
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.text.Normalizer
import java.util.zip.*
import java.nio.charset.Charset

private val pictures=setOf("png","jpg","jpeg","bmp","gif","webp","heic","heif")
private val allowed=formats+pictures+lyricTypes+setOf("mov","m4v","mp4")
private val packages get()=File(support,"Imports")
private val helpers=setOf("lyrics","lyric","lrc","歌词","covers","cover","artwork","images","封面","图片")
private val commonNames=listOf("cover","folder","front","封面","专辑封面","album","artwork","albumart","专辑")
fun normalizedName(value:String)=Normalizer.normalize(value,Normalizer.Form.NFKC).lowercase().filter{it.isLetterOrDigit()}
fun cleanTitle(value:String)=value.replace(Regex("""\s*\[\d{5,}\]\s*$"""),"").trim()
private fun base(file:File)=normalizedName(cleanTitle(file.nameWithoutExtension))
private fun File.validFile()=isFile&&!name.startsWith(".")&&!Files.isSymbolicLink(toPath())
data class Nearby(val covers:List<File>,val texts:List<File>){
 fun stamp()=(covers+texts).map{Triple(it,it.length(),it.lastModified())}
}
class FolderIndex{
 private val archives=mutableMapOf<File,List<File>>()
 private val cache=mutableMapOf<File,List<File>>()
 private fun entries(dir:File):List<File> = cache.getOrPut(dir){
  dir.listFiles().orEmpty().filter{!it.name.startsWith(".")&&!Files.isSymbolicLink(it.toPath())}.sortedBy{it.name.lowercase()}
 }
 fun find(file:File,title:String=""):Nearby{
  val dir=file.absoluteFile.parentFile
  val direct=entries(dir)
  val archive=file.absolutePath.startsWith(packages.absolutePath+File.separator)
  val root=if(archive)File(packages,file.relativeTo(packages).path.substringBefore(File.separator)) else dir
  val contents=if(!archive)emptyList() else archives.getOrPut(root){
   Files.walk(root.toPath(),12).use{paths->paths.map{it.toFile()}.filter{it.validFile()}.toList()}
  }
  val only=archive&&contents.count{it.extension.lowercase() in formats}==1
  val pool=buildList{
   addAll(direct)
   if(root!=dir)addAll(entries(root))
   if(!archive&&dir.name.lowercase() in setOf("音乐","music","tracks","songs","audio")){
    val parent=dir.parentFile
    if(parent!=null){
     addAll(entries(parent).filter{base(it) in commonNames})
     entries(parent).filter{it.isDirectory&&it.name.lowercase() in helpers}.forEach{addAll(entries(it))}
    }
   }
   if(archive)addAll(contents.filter{only||it.parentFile.name.lowercase() in helpers||base(it)==base(file)})
   for(parent in listOf(dir,root).distinct())for(child in entries(parent)){
    if(child.isDirectory&&child.name.lowercase() in helpers)addAll(entries(child))
   }
  }.distinct().filter{it.validFile()}
  val audio=direct.filter{it.extension.lowercase() in formats}
  val single=audio.size==1&&file.name==audio.first().name
  val stem=base(file)
  val song=normalizedName(title)
  val parts=cleanTitle(file.nameWithoutExtension).split(" - ").map(::normalizedName)
  fun rank(f:File):Int{
   val k=base(f)
   return when{
    k.isEmpty()->99
    k==stem->0
    k==song->1
    k in parts&&audio.count{a->k in cleanTitle(a.nameWithoutExtension).split(" - ").map(::normalizedName)}==1->2
    k==stem+"cover"||k==stem+"封面"||k==stem+"歌词"->3
    else->99
   }
  }
  val pics=pool.filter{it.extension.lowercase() in pictures&&it.length() in 1..20000000}
  val texts=pool.filter{it.extension.lowercase() in lyricTypes&&it.length() in 1..2097152}
  val keys=audio.map(::base).toSet()
  val common=pics.filter{base(it) in commonNames&&base(it) !in keys}.sortedBy{commonNames.indexOf(base(it))}
  val loose=pics.filter{only||it.parentFile==dir}
  val local=texts.filter{(only||it.parentFile==dir)&&it.extension.lowercase()!="json"}
  return Nearby((pics.filter{rank(it)<99}.sortedBy(::rank)+common+
    listOfNotNull(loose.singleOrNull()?.takeIf{single})).distinct(),
    (texts.filter{rank(it)<99}.sortedWith(compareBy({rank(it)},{lyricTypes.indexOf(it.extension.lowercase())}))+
    listOfNotNull(local.singleOrNull()?.takeIf{single&&archive})).distinct())
 }
}
private fun unzip(zip:File):File{
 require(zip.length() in 1..2147483648L)
 val hash=MessageDigest.getInstance("SHA-256")
 val buf=ByteArray(65536)
 zip.inputStream().use{stream->while(true){val n=stream.read(buf);if(n<0)break;hash.update(buf,0,n)}}
 val dir=packages.apply{mkdirs()}
 val dest=File(dir,hash.digest().joinToString(""){"%02x".format(it)})
 if(dest.isDirectory)return dest
 val tmp=Files.createTempDirectory(dir.toPath(),".pending-")
 try{
  val reader=try{ZipFile(zip)}catch(e:ZipException){ZipFile(zip,Charset.forName("GB18030"))}
  reader.use{z->
   require(z.size() in 1..4096)
   var total=0L
   var songs=0
   for(entry in z.entries().asSequence()){
    if(entry.isDirectory)continue
    val name=entry.name.replace('\\','/')
    val parts=name.split('/')
    require(parts.size<=12&&parts.none{it.isEmpty()||it==".."||it=="."||':' in it})
    if(parts.any{it.startsWith(".")||it=="__MACOSX"})continue
    val ext=name.substringAfterLast('.',"").lowercase()
    if(ext !in allowed)continue
    val limit=when(ext){in pictures->20000000L;in lyricTypes->2097152L;else->536870912L}
    require(entry.size in 0..limit&&total+entry.size<=2147483648L)
    val target=tmp.resolve(name).normalize()
    require(target.startsWith(tmp))
    Files.createDirectories(target.parent)
    val crc=CRC32()
    var size=0L
    Files.newOutputStream(target,StandardOpenOption.CREATE_NEW).use{out->
     z.getInputStream(entry).use{input->
      while(true){
       val n=input.read(buf);if(n<0)break
       size+=n;total+=n
       require(size<=limit&&total<=2147483648L)
       crc.update(buf,0,n);out.write(buf,0,n)
      }
     }
    }
    require(size==entry.size&&crc.value==entry.crc)
    if(ext in formats&&size>0)songs++
   }
   require(songs>0)
  }
  Files.move(tmp,dest.toPath(),StandardCopyOption.ATOMIC_MOVE)
  return dest
 }finally{tmp.toFile().deleteRecursively()}
}
data class Batch(val audio:List<File>,val failed:Int,val skipped:Int=0)
// Files.walk aborts at the first folder it may not open, such as "System Volume Information"
// on a dropped Windows drive. Only the dropped entry itself is worth failing the import for.
internal fun filesUnder(root:Path,keep:(File)->Boolean,unreadable:()->Unit):List<File>{
 val found=mutableListOf<File>()
 Files.walkFileTree(root,emptySet(),12,object:SimpleFileVisitor<Path>(){
  override fun visitFile(file:Path,attrs:BasicFileAttributes):FileVisitResult{
   val entry=file.toFile()
   if(keep(entry))found+=entry
   return FileVisitResult.CONTINUE
  }
  override fun visitFileFailed(file:Path,exc:IOException)=skip(file,exc)
  override fun postVisitDirectory(dir:Path,exc:IOException?)=if(exc==null)FileVisitResult.CONTINUE else skip(dir,exc)
  private fun skip(path:Path,exc:IOException):FileVisitResult{
   if(path==root)throw exc
   unreadable()
   return FileVisitResult.CONTINUE
  }
 })
 return found
}
fun collectAudio(files:List<File>):Batch{
 val tracks=linkedSetOf<File>()
 var failed=0
 var skipped=0
 for(input in files){
  val root=if(input.isFile&&input.extension.equals("zip",true)){
   try{unzip(input)}catch(e:Exception){failed++;continue}
  }else input
  filesUnder(root.toPath(),{it.extension.lowercase() in formats&&it.validFile()}){skipped++}.sorted()
   .forEach{tracks.add(it.absoluteFile.normalize())}
 }
 return Batch(tracks.toList(),failed,skipped)
}
