package io.github.currencortex.music.feature.share

import android.graphics.*
import android.text.StaticLayout
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import io.github.currencortex.music.ui.component.ArtworkGlowPalette
import io.github.currencortex.music.ui.theme.CanvasTextRole
import io.github.currencortex.music.ui.theme.CanvasTypography
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.applyMusicCanvasTypography

/** Fixed export coordinates keep the saved image identical to the preview at any screen/font scale. */
internal object SongSharePoster {
    const val WIDTH = 1080
    const val HEIGHT = 1440

    fun render(
        content: SongShareContent,
        cover: Bitmap?,
        style: SongShareStyle = SongShareStyle.SQUARE,
        customTypeface: Typeface? = null,
        wenkaiPunctuation: Boolean = false,
    ): Bitmap {
        val output = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val palette = posterArtworkPalette(cover)
        fun dark(color: Int, amount: Float) = Color.rgb((Color.red(color) * amount).toInt(),
            (Color.green(color) * amount).toInt(), (Color.blue(color) * amount).toInt())
        paint.shader = LinearGradient(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(),
            intArrayOf(dark(palette.primary, .22f), Color.rgb(17, 17, 23), dark(palette.secondary, .26f)),
            floatArrayOf(0f, .48f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), paint)
        fun glow(color: Int, x: Float, y: Float, radius: Float) {
            paint.shader = RadialGradient(x, y, radius, intArrayOf((color and 0xffffff) or 0x32000000,
                color and 0xffffff), null, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), paint)
        }
        glow(palette.primary, 1040f, 160f, 900f)
        glow(palette.secondary, 40f, 1400f, 950f)
        paint.shader = null
        if (style == SongShareStyle.IMMERSIVE && cover != null) {
            val scale = maxOf(WIDTH.toFloat() / cover.width, HEIGHT.toFloat() / cover.height)
            val left = (WIDTH - cover.width * scale) / 2f
            val top = (HEIGHT - cover.height * scale) / 2f
            paint.isFilterBitmap = true
            canvas.drawBitmap(cover, null, RectF(left, top, WIDTH - left, HEIGHT - top), paint)
        }
        if (style == SongShareStyle.IMMERSIVE) {
            paint.shader = LinearGradient(0f, 0f, 0f, HEIGHT.toFloat(),
                intArrayOf(0x99000000.toInt(), 0x10000000, 0x33000000, 0xdd000000.toInt(), 0xf5000000.toInt()),
                floatArrayOf(0f, .22f, .45f, .76f, 1f), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), paint)
            paint.shader = null
        }

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        fun drawRoleText(text: String, x: Float, y: Float, size: Float, color: Int, role: CanvasTextRole) {
            textPaint.applyMusicCanvasTypography(
                sizePx = size,
                color = color,
                role = role,
                baseTypeface = customTypeface,
                wenkaiPunctuation = wenkaiPunctuation,
            )
            canvas.drawText(text, x, y, textPaint)
        }

        drawRoleText("CurrentMusic", 90f, 112f, 40f, Color.WHITE, CanvasTextRole.POSTER_BRAND)
        drawRoleText("MUSIC SHARE", 90f, 154f, 22f, 0xa6ffffff.toInt(), CanvasTextRole.POSTER_OVERLINE)

        if (style == SongShareStyle.SQUARE) {
            val artwork = RectF(230f, 180f, 850f, 800f)
            canvas.save()
            canvas.clipPath(Path().apply { addRoundRect(artwork, 34f, 34f, Path.Direction.CW) })
            paint.color = Color.WHITE
            if (cover != null) {
                val side = minOf(cover.width, cover.height)
                val left = (cover.width - side) / 2; val top = (cover.height - side) / 2
                paint.isFilterBitmap = true
                canvas.drawBitmap(cover, Rect(left, top, left + side, top + side), artwork, paint)
            } else {
                paint.color = dark(palette.primary, .5f)
                canvas.drawRect(artwork, paint)
                paint.color = 0xccffffff.toInt()
                paint.textSize = 230f
                paint.typeface = Typeface.DEFAULT
                canvas.drawText("♪", 438f, 592f, paint)
            }
            canvas.restore()
        }

        val cleanTitle = MusicTextFormat.stripTrailingTitlePeriod(content.title)
        var titleSize = 54f
        while (titleSize > 40f && roleParagraph(cleanTitle, titleSize, 900, 20, Color.WHITE,
                CanvasTextRole.POSTER_TITLE, customTypeface, wenkaiPunctuation).lineCount > 3) {
            titleSize -= 2f
        }
        val title = roleParagraph(cleanTitle, titleSize, 900, 3, Color.WHITE,
            CanvasTextRole.POSTER_TITLE, customTypeface, wenkaiPunctuation)
        drawParagraph(canvas, title, 90f, 830f)
        val artistTop = 830f + title.height + 24f
        val artists = roleParagraph(content.artists, 32f, 900, if (artistTop < 990f) 2 else 1,
            0xccffffff.toInt(), CanvasTextRole.POSTER_ARTIST, customTypeface, wenkaiPunctuation)
        drawParagraph(canvas, artists, 90f, artistTop)

        paint.color = 0x33ffffff; paint.strokeWidth = 1.5f
        canvas.drawLine(90f, 1100f, 990f, 1100f, paint)

        val url = content.publicUrl
        val footerWidth = if (url == null) 900 else 590
        drawParagraph(canvas, roleParagraph(if (url == null) "由 CurrentMusicX 分享" else "在 CurrentMusic 收听",
            26f, footerWidth, 1, 0xb8ffffff.toInt(), CanvasTextRole.POSTER_BODY, customTypeface, wenkaiPunctuation),
            90f, 1150f)
        if (url != null) {
            val qr = qr(url)
            paint.color = Color.WHITE
            canvas.drawRoundRect(RectF(736f, 1136f, 984f, 1384f), 20f, 20f, paint)
            paint.isFilterBitmap = false
            canvas.drawBitmap(qr, 752f, 1152f, paint)
            qr.recycle()
            // Inline monospace scaled to 0.85x of surrounding 26px footer text (cuvii InlineCodePairingFigure).
            drawParagraph(canvas, roleParagraph(url.removePrefix("https://"),
                CanvasTypography.inlineMonoSizePx(26f), footerWidth, 2, 0xe0ffffff.toInt(),
                CanvasTextRole.POSTER_MONO, null, wenkaiPunctuation = false), 90f, 1198f)
            drawRoleText("扫码或访问链接", 90f, 1290f, 22f, 0xa6ffffff.toInt(), CanvasTextRole.POSTER_BODY)
            drawParagraph(canvas, roleParagraph("也可打开 CurrentMusicX 搜索歌名收听", 21f, footerWidth, 2,
                0x99ffffff.toInt(), CanvasTextRole.POSTER_BODY, customTypeface, wenkaiPunctuation), 90f, 1320f)
        } else {
            val joinedMeta = MusicTextFormat.joinMetadata(cleanTitle, content.artists)
            drawParagraph(canvas, roleParagraph(joinedMeta, 26f, footerWidth, 2, 0xd1ffffff.toInt(),
                CanvasTextRole.POSTER_BODY, customTypeface, wenkaiPunctuation), 90f, 1204f)
            drawRoleText("打开音乐应用，搜索歌曲名收听", 90f, 1332f, 23f, 0xa6ffffff.toInt(), CanvasTextRole.POSTER_BODY)
        }
        return output
    }

    internal fun qr(url: String): Bitmap {
        val matrix = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 216, 216,
            mapOf(EncodeHintType.MARGIN to 4, EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M))
        val pixels = IntArray(matrix.width * matrix.height) { i -> if (matrix[i % matrix.width, i / matrix.width]) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
    }

    private fun roleParagraph(
        text: String,
        size: Float,
        width: Int,
        lines: Int,
        color: Int,
        role: CanvasTextRole,
        baseTypeface: Typeface?,
        wenkaiPunctuation: Boolean,
    ): StaticLayout {
        val paint = CanvasTypography.createTextPaint(
            sizePx = size,
            color = color,
            role = role,
            baseTypeface = baseTypeface,
            wenkaiPunctuation = wenkaiPunctuation,
        )
        return CanvasTypography.buildStaticLayout(
            text = text,
            paint = paint,
            widthPx = width,
            role = role,
            maxLines = lines,
        )
    }

    private fun drawParagraph(canvas: Canvas, layout: StaticLayout, x: Float, y: Float) {
        canvas.save(); canvas.translate(x, y); layout.draw(canvas); canvas.restore()
    }
}

internal fun posterArtworkPalette(cover: Bitmap?): ArtworkGlowPalette {
    if (cover == null) return ArtworkGlowPalette.Neutral
    val sample = Bitmap.createScaledBitmap(cover, 64, 64, true)
    val pixels = IntArray(64 * 64)
    return try {
        sample.getPixels(pixels, 0, 64, 0, 0, 64, 64)
        ArtworkGlowPalette.fromPixels(pixels)
    } finally {
        if (sample !== cover) sample.recycle()
    }
}
