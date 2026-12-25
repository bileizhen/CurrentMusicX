package io.github.currencortex.music.feature.share

import android.graphics.*
import android.text.StaticLayout
import androidx.core.graphics.ColorUtils.blendARGB
import io.github.currencortex.music.feature.lyrics.model.MAX_SHARED_LYRIC_LINES
import io.github.currencortex.music.ui.component.ArtworkGlowPalette
import io.github.currencortex.music.ui.theme.CanvasTextRole
import io.github.currencortex.music.ui.theme.CanvasTypography
import io.github.currencortex.music.ui.theme.MusicTextFormat

internal enum class LyricPosterStyle(val label: String) {
    IMMERSIVE("封面沉浸"),
    PAPER("复古纸卡"),
}

/** The same bitmap is used for preview, save and image sharing. */
internal object LyricSharePoster {
    private const val WIDTH = 1080
    private const val MARGIN = 96f
    private const val GAP = 28

    fun render(
        song: SongShareContent,
        cover: Bitmap?,
        lyrics: List<String>,
        style: LyricPosterStyle,
        customTypeface: Typeface? = null,
        wenkaiPunctuation: Boolean = false,
    ): Bitmap {
        require(lyrics.size in 1..MAX_SHARED_LYRIC_LINES && lyrics.none(String::isBlank))
        val textWidth = WIDTH - MARGIN.toInt() * 2
        val paper = style == LyricPosterStyle.PAPER
        val ink = if (paper) 0xff312820.toInt() else 0xfff4f1eb.toInt()
        val lyricWeight = if (wenkaiPunctuation) 500 else 600
        val creditsTitleWeight = if (wenkaiPunctuation) 500 else 600
        var size = 62f
        var lines = lyrics.map {
            lyricParagraph(it, size, textWidth, ink, customTypeface, lyricWeight, wenkaiPunctuation)
        }
        while (size > 40f && lines.sumOf { it.height } + (lines.size - 1) * GAP > 970) {
            size -= 2f
            lines = lyrics.map {
                lyricParagraph(it, size, textWidth, ink, customTypeface, lyricWeight, wenkaiPunctuation)
            }
        }
        val lyricsHeight = lines.sumOf { it.height } + (lines.size - 1) * GAP
        val height = maxOf(1280, 490 + lyricsHeight)
        val image = Bitmap.createBitmap(WIDTH, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val colors = posterArtworkPalette(cover)
        when (style) {
            LyricPosterStyle.IMMERSIVE -> drawImmersiveBackground(canvas, paint, height, cover, colors)
            LyricPosterStyle.PAPER -> drawPaperBackground(canvas, paint, height, colors)
        }

        val accent = if (paper) 0xff75583e.toInt() else 0xffdde9f1.toInt()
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
        paint.color = if (paper) 0x5075583e else 0x4dffffff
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
            paint.color = if (paper) 0x2275583e else 0x33ffffff
            canvas.drawRoundRect(artwork, 16f, 16f, paint)
            paint.color = accent
            paint.textSize = 58f
            paint.typeface = Typeface.DEFAULT_BOLD
            canvas.drawText("♪", artwork.left + 32f, artwork.top + 75f, paint)
        }
        val creditsX = artwork.right + 30f
        val creditsWidth = (WIDTH - MARGIN - creditsX).toInt()
        val titleText = MusicTextFormat.stripTrailingTitlePeriod(song.title)
        val titleLayout = creditsParagraph(
            text = titleText,
            size = 36f,
            width = creditsWidth,
            color = ink,
            role = CanvasTextRole.POSTER_CREDITS_TITLE,
            baseTypeface = customTypeface,
            weightOverride = creditsTitleWeight,
            wenkaiPunctuation = wenkaiPunctuation,
        )
        val artistLayout = creditsParagraph(
            text = song.artists,
            size = 26f,
            width = creditsWidth,
            color = if (paper) accent else 0xd1ffffff.toInt(),
            role = CanvasTextRole.POSTER_CREDITS_SUBTITLE,
            baseTypeface = customTypeface,
            weightOverride = 400,
            wenkaiPunctuation = wenkaiPunctuation,
        )
        val creditsGap = 10f
        val creditsTop = artwork.top + ((artwork.height() - (titleLayout.height + creditsGap + artistLayout.height)) / 2f).coerceAtLeast(4f)
        drawParagraph(canvas, titleLayout, creditsX, creditsTop)
        drawParagraph(canvas, artistLayout, creditsX, creditsTop + titleLayout.height + creditsGap)
        return image
    }

    private fun drawImmersiveBackground(canvas: Canvas, paint: Paint, height: Int, cover: Bitmap?,
        colors: ArtworkGlowPalette) {
        val bottom = height.toFloat()
        val charcoal = 0xff111820.toInt()
        val base = blendARGB(charcoal, colors.primary, .40f)
        canvas.drawColor(base)
        if (cover != null) {
            val scale = maxOf(WIDTH.toFloat() / cover.width, bottom / cover.height)
            val x = (WIDTH - cover.width * scale) / 2f
            val y = (bottom - cover.height * scale) * .35f
            paint.color = Color.WHITE
            canvas.drawBitmap(cover, null, RectF(x, y, x + cover.width * scale, y + cover.height * scale), paint)
        } else {
            paint.shader = RadialGradient(280f, 180f, 920f, colors.secondary, base, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, WIDTH.toFloat(), bottom, paint)
        }
        val shade = blendARGB(charcoal, colors.secondary, .12f) and 0xffffff
        paint.shader = LinearGradient(0f, 0f, 0f, bottom,
            intArrayOf(shade or 0x30000000, shade or 0xc5000000.toInt(), shade or 0xf8000000.toInt()),
            floatArrayOf(0f, .35f, .90f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, WIDTH.toFloat(), bottom, paint)
        paint.shader = null
    }

    private fun drawPaperBackground(canvas: Canvas, paint: Paint, height: Int, colors: ArtworkGlowPalette) {
        val parchment = 0xfff6e9d2.toInt()
        val tint = blendARGB(parchment, colors.secondary, .15f)
        paint.color = Color.WHITE
        paint.shader = LinearGradient(0f, 0f, WIDTH.toFloat(), height.toFloat(),
            0xfffff6e7.toInt(), tint, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, WIDTH.toFloat(), height.toFloat(), paint)
        paint.shader = null

        paint.color = 0x2675583e
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f
        canvas.drawRect(40f, 40f, WIDTH - 40f, height - 40f, paint)
        for (radius in 112..364 step 24) {
            canvas.drawCircle(WIDTH - 44f, 46f, radius.toFloat(), paint)
        }
        paint.style = Paint.Style.FILL
    }

    private fun lyricParagraph(
        text: String,
        size: Float,
        width: Int,
        color: Int,
        baseTypeface: Typeface?,
        weight: Int,
        wenkaiPunctuation: Boolean,
    ): StaticLayout {
        val paint = CanvasTypography.createTextPaint(
            sizePx = size,
            color = color,
            role = CanvasTextRole.POSTER_LYRIC,
            baseTypeface = baseTypeface,
            weightOverride = weight,
            wenkaiPunctuation = wenkaiPunctuation,
        )
        return CanvasTypography.buildStaticLayout(
            text = text,
            paint = paint,
            widthPx = width,
            role = CanvasTextRole.POSTER_LYRIC,
            maxLines = 7,
        )
    }

    private fun creditsParagraph(
        text: String,
        size: Float,
        width: Int,
        color: Int,
        role: CanvasTextRole,
        baseTypeface: Typeface?,
        weightOverride: Int,
        wenkaiPunctuation: Boolean,
    ): StaticLayout {
        val paint = CanvasTypography.createTextPaint(
            sizePx = size,
            color = color,
            role = role,
            baseTypeface = baseTypeface,
            weightOverride = weightOverride,
            wenkaiPunctuation = wenkaiPunctuation,
        )
        return CanvasTypography.buildStaticLayout(
            text = text,
            paint = paint,
            widthPx = width,
            role = role,
            maxLines = 1,
        )
    }

    private fun drawParagraph(canvas: Canvas, layout: StaticLayout, x: Float, y: Float) {
        canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restore()
    }
}
