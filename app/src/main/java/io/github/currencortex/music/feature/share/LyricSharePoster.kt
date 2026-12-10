package io.github.currencortex.music.feature.share

import android.graphics.*
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import io.github.currencortex.music.feature.lyrics.model.MAX_SHARED_LYRIC_LINES

/** The same bitmap is used for preview, save and image sharing. */
internal object LyricSharePoster {
    private const val WIDTH = 1080
    private const val MARGIN = 96f
    private const val GAP = 28

    fun render(song: SongShareContent, cover: Bitmap?, lyrics: List<String>): Bitmap {
        require(lyrics.size in 1..MAX_SHARED_LYRIC_LINES && lyrics.none(String::isBlank))
        val textWidth = WIDTH - MARGIN.toInt() * 2
        var size = 62f
        var lines = lyrics.map { paragraph(it, size, textWidth, 7, 0xfff4f1eb.toInt(), bold = true) }
        while (size > 40f && lines.sumOf { it.height } + (lines.size - 1) * GAP > 970) {
            size -= 2f
            lines = lyrics.map { paragraph(it, size, textWidth, 7, 0xfff4f1eb.toInt(), bold = true) }
        }
        val lyricsHeight = lines.sumOf { it.height } + (lines.size - 1) * GAP
        val height = maxOf(1280, 490 + lyricsHeight)
        val image = Bitmap.createBitmap(WIDTH, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val colors = posterArtworkPalette(cover)
        paint.shader = LinearGradient(0f, 0f, WIDTH.toFloat(), height.toFloat(),
            intArrayOf(tint(colors.primary, .42f), tint(colors.secondary, .22f), 0xff141719.toInt()),
            floatArrayOf(0f, .6f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, WIDTH.toFloat(), height.toFloat(), paint)
        paint.shader = null

        val accent = 0xffdde9f1.toInt()
        val quoteTop = (height - 220f - lyricsHeight).coerceAtLeast(160f) * .48f
        paint.color = accent
        paint.textSize = 122f
        paint.typeface = Typeface.create("serif", Typeface.BOLD)
        canvas.drawText("“", MARGIN - 5f, quoteTop + 60f, paint)
        var top = quoteTop + 106f
        for (line in lines) {
            drawParagraph(canvas, line, MARGIN, top)
            top += line.height + GAP
        }

        val dividerY = height - 235f
        paint.color = 0x4dffffff
        paint.strokeWidth = 2f
        canvas.drawLine(MARGIN, dividerY, WIDTH - MARGIN, dividerY, paint)
        val artwork = RectF(MARGIN, height - 187f, MARGIN + 110f, height - 77f)
        if (cover != null) {
            val side = minOf(cover.width, cover.height)
            val left = (cover.width - side) / 2
            val topCrop = (cover.height - side) / 2
            canvas.save()
            canvas.clipPath(Path().apply { addRoundRect(artwork, 16f, 16f, Path.Direction.CW) })
            paint.color = Color.WHITE
            canvas.drawBitmap(cover, Rect(left, topCrop, left + side, topCrop + side), artwork, paint)
            canvas.restore()
        } else {
            paint.color = 0x33ffffff
            canvas.drawRoundRect(artwork, 16f, 16f, paint)
            paint.color = accent
            paint.textSize = 58f
            paint.typeface = Typeface.DEFAULT_BOLD
            canvas.drawText("♪", artwork.left + 32f, artwork.top + 75f, paint)
        }
        val creditsX = artwork.right + 30f
        val creditsWidth = (WIDTH - MARGIN - creditsX).toInt()
        drawParagraph(canvas, paragraph(song.title, 38f, creditsWidth, 1, Color.WHITE, bold = true),
            creditsX, artwork.top + 6f)
        drawParagraph(canvas, paragraph(song.artists, 28f, creditsWidth, 1, 0xccffffff.toInt()),
            creditsX, artwork.top + 66f)
        return image
    }

    private fun tint(color: Int, amount: Float) = Color.rgb(
        (Color.red(color) * amount + 13).toInt(),
        (Color.green(color) * amount + 16).toInt(),
        (Color.blue(color) * amount + 21).toInt(),
    )

    private fun paragraph(text: String, size: Float, width: Int, maxLines: Int, color: Int, bold: Boolean = false): StaticLayout {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setIncludePad(false).setLineSpacing(10f, 1f).setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END).build()
    }

    private fun drawParagraph(canvas: Canvas, layout: StaticLayout, x: Float, y: Float) {
        canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restore()
    }
}
