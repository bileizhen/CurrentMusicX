// Desktop port of feature/share/LyricSharePoster.kt
import java.awt.*
import java.awt.image.BufferedImage
import java.awt.font.LineBreakMeasurer
import java.awt.font.TextAttribute
import java.text.AttributedString
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.asSkiaBitmap
import io.github.currencortex.music.feature.lyrics.model.MAX_SHARED_LYRIC_LINES
import javax.imageio.ImageIO
import java.io.ByteArrayInputStream
fun poster(t:Track,lines:List<String>,paper:Boolean):BufferedImage{
 require(lines.size in 1..MAX_SHARED_LYRIC_LINES)
 val ctx=java.awt.font.FontRenderContext(null,true,true)
 fun wrap(line:String,size:Int)=buildList{
  val a=AttributedString(line.take(1000).ifBlank{"♪"})
  a.addAttribute(TextAttribute.FONT,Font("Dialog",Font.BOLD,size))
  val m=LineBreakMeasurer(a.iterator,ctx)
  while(m.position<a.iterator.endIndex&&this.size<7)add(m.nextLayout(888f))
 }
 var size=62
 var rows=lines.map{wrap(it,size)}
 fun height()=rows.sumOf{it.size}*(size*1.36).toInt()+(rows.size-1)*28
 while(height()>970&&size>40){size-=2;rows=lines.map{wrap(it,size)}}
 val h=maxOf(1280,490+height())
 val img=BufferedImage(1080,h,BufferedImage.TYPE_INT_RGB)
 val g=img.createGraphics()
 g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON)
 g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC)
 val cover=t.pic?.let{org.jetbrains.skia.Image.makeFromBitmap(it.asSkiaBitmap()).encodeToData()?.bytes?.let{ImageIO.read(ByteArrayInputStream(it))}}
 if(cover!=null)g.drawImage(cover,(1080-h)/2,0,h,h,null)
 val tint=Color(t.tint.toArgb())
 g.paint=if(paper)GradientPaint(0f,0f,Color(0xfff9ee),1080f,h.toFloat(),Color(0xe8dac4)) else GradientPaint(0f,0f,Color(tint.red/2,tint.green/2,tint.blue/2,210),0f,h.toFloat(),Color(9,10,15,245))
 g.fillRect(0,0,1080,h)
 val ink=Color(if(paper)0x312820 else 0xf4f1eb)
 g.color=Color(if(paper)0x75583e else 0xdde9f1)
 var y=maxOf(160,h-220-height())*.48f
 g.font=Font("Serif",Font.BOLD,122);g.drawString("“",91f,y+60)
 y+=106
 g.color=ink
 rows.forEach{r->r.forEach{it.draw(g,96f,y+it.ascent);y+=(size*1.36).toInt()};y+=28}
 g.color=Color(ink.red,ink.green,ink.blue,77);g.fillRect(96,h-235,888,2)
 g.clip=java.awt.geom.RoundRectangle2D.Float(96f,h-187f,110f,110f,32f,32f)
 if(cover!=null)g.drawImage(cover,96,h-187,110,110,null) else g.fillRect(96,h-187,110,110)
 g.setClip(236,h-187,748,118);g.color=ink
 g.font=Font("Dialog",Font.BOLD,38);g.drawString(t.song.name,236,h-144)
 g.font=Font("Dialog",Font.PLAIN,28);g.drawString(t.song.artists,236,h-94)
 g.dispose()
 return img
}
