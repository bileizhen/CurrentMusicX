/*
 * Copyright 2026 Duck Apps Contributor
 * If you have any questions, suggestions, or other inquiries, please email Eltavine <me@eltavine.com>.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// Adapted from SukiSU-Nova's ContributorNameWordmark, which in turn adapts
// eltavine/Duck-Detector-Refactoring (ContributorNameWordmark).
package io.github.currencortex.music.feature.about

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
// macOS bridge for Android glyph outlines and clipping.
import androidx.compose.ui.graphics.nativeCanvas
import org.jetbrains.skia.Path
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect as RectF
import java.awt.Font
import java.awt.font.FontRenderContext
import java.awt.geom.AffineTransform
import java.awt.geom.PathIterator
import java.awt.geom.Path2D
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlin.math.min

private const val WordmarkWidth = 1000f
private const val WordmarkHeight = 360f
private const val MaxWordmarkZoom = 8f
private const val CharacterColumnWidth = 8f
private const val CharacterRowHeight = 10f
private const val CharacterTextSize = 11f

private val WordmarkOffsetSaver = listSaver<Offset, Float>(
    save = { listOf(it.x, it.y) },
    restore = { Offset(it[0], it[1]) },
)

@Composable
internal fun ContributorNameWordmark(names: List<String>, modifier: Modifier = Modifier) {
    if (names.isEmpty()) return

    // Building thousands of glyph paths is CPU-heavy; prepare it off the main thread.
    val layout by produceState<Path?>(initialValue = null, names) {
        value = withContext(Dispatchers.Default) { buildWordmarkPath(names) }
    }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var zoom by rememberSaveable { mutableFloatStateOf(1f) }
    var offset by rememberSaveable(stateSaver = WordmarkOffsetSaver) { mutableStateOf(Offset.Zero) }
    val characterColor = COUITheme.colorScheme.labelPrimary.toArgb()
    val characterPaint = remember(characterColor) {
        Paint().apply { isAntiAlias=true; color = characterColor }
    }

    LaunchedEffect(viewport) {
        offset = constrainWallOffset(offset, wordmarkPanLimit(viewport, zoom))
    }

    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        val centroid = Offset.Unspecified
        if (viewport.width > 0 && viewport.height > 0) {
            val nextZoom = (zoom * zoomChange).coerceIn(1f, MaxWordmarkZoom)
            val center = Offset(viewport.width / 2f, viewport.height / 2f)
            val anchor = if (centroid == Offset.Unspecified) Offset.Zero else centroid - center
            offset = constrainWallOffset(
                zoomAround(offset, anchor, panChange, nextZoom / zoom),
                wordmarkPanLimit(viewport, nextZoom),
            )
            zoom = nextZoom
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2.6f)
                .clip(RoundedCornerShape(16.dp))
                .onSizeChanged { viewport = it }
                .pointerInput(viewport) { detectTapGestures(onDoubleTap = { point ->
                    val nextZoom = if(zoom > 1f) 1f else 3f
                    val anchor = point - Offset(viewport.width/2f,viewport.height/2f)
                    offset = constrainWallOffset(zoomAround(offset,anchor,Offset.Zero,nextZoom/zoom),wordmarkPanLimit(viewport,nextZoom))
                    zoom = nextZoom
                }) }
                .transformable(state = transformState, canPan = { zoom > 1f })
                .semantics { contentDescription = "CurrentMusic" },
        ) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            val path = layout ?: return@Canvas
            val scale = wordmarkFitScale(Size(size.width, size.height)) * zoom
            val canvas = drawContext.canvas.nativeCanvas
            val checkpoint = canvas.save()
            canvas.clipRect(RectF.makeWH(size.width,size.height))
            canvas.translate(size.width / 2f + offset.x, size.height / 2f + offset.y)
            canvas.scale(scale, scale)
            canvas.translate(-WordmarkWidth / 2f, -WordmarkHeight / 2f)
            canvas.drawPath(path, characterPaint)
            canvas.restoreToCount(checkpoint)
        }
        Text(
            text = "双击放大或还原 · 拖动查看贡献者姓名中的字符",
            modifier = Modifier.fillMaxWidth(),
            fontSize = 12.sp,
            color = COUITheme.colorScheme.labelSecondaryVariant,
            textAlign = TextAlign.Center,
        )
    }
}

private fun buildWordmarkPath(names: List<String>): Path {
    val letters = Path2D.Float().apply {
        addWord("CURRENT", RectF(60f, 20f, 940f, 180f))
        // "MUSIC" is shorter than "CURRENT"; stretch its mask so both rows read as one block.
        addWord("MUSIC", RectF(40f, 200f, 960f, 345f), fillWidth = true)
    }
    val region = letters
    val characters = names.flatMap { name ->
        buildList {
            var index = 0
            while (index < name.length) {
                val codePoint = name.codePointAt(index)
                if (Character.isLetterOrDigit(codePoint)) {
                    add(String(Character.toChars(codePoint)))
                }
                index += Character.charCount(codePoint)
            }
        }
    }
    if (characters.isEmpty()) return Path()

    val paint = Font("Dialog",Font.BOLD,CharacterTextSize.toInt())
    val metrics = paint.getLineMetrics("Music",frc)
    val outlines=characters.distinct().associateWith{paint.createGlyphVector(frc,it)}
    val characterPath=Path()
    var characterIndex = 0
    var centerY = CharacterRowHeight / 2f
    while (centerY < WordmarkHeight) {
        var centerX = CharacterColumnWidth / 2f
        while (centerX < WordmarkWidth) {
            if (region.contains(centerX.toDouble(), centerY.toDouble())) {
                val character = characters[characterIndex % characters.size]
                val baseline=centerY+(metrics.ascent-metrics.descent)/2f
                val glyph=outlines.getValue(character)
                val left=centerX-glyph.logicalBounds.width.toFloat()/2f
                val iterator=glyph.getOutline(left,baseline).getPathIterator(null)
                val p=FloatArray(6)
                while(!iterator.isDone){
                 when(iterator.currentSegment(p)){
                  PathIterator.SEG_MOVETO->characterPath.moveTo(p[0],p[1])
                  PathIterator.SEG_LINETO->characterPath.lineTo(p[0],p[1])
                  PathIterator.SEG_QUADTO->characterPath.quadTo(p[0],p[1],p[2],p[3])
                  PathIterator.SEG_CUBICTO->characterPath.cubicTo(p[0],p[1],p[2],p[3],p[4],p[5])
                  PathIterator.SEG_CLOSE->characterPath.closePath()
                 }
                 iterator.next()
                }
                characterIndex++
            }
            centerX += CharacterColumnWidth
        }
        centerY += CharacterRowHeight
    }
    return characterPath
}

private fun wordmarkFitScale(viewport: Size): Float =
    min(viewport.width / WordmarkWidth, viewport.height / WordmarkHeight)

private fun wordmarkPanLimit(viewport: IntSize, zoom: Float): Offset {
    val scale = wordmarkFitScale(Size(viewport.width.toFloat(), viewport.height.toFloat())) * zoom
    return Offset(
        ((WordmarkWidth * scale - viewport.width) / 2f).coerceAtLeast(0f),
        ((WordmarkHeight * scale - viewport.height) / 2f).coerceAtLeast(0f),
    )
}

private val frc=FontRenderContext(null,true,true)
private fun Path2D.Float.addWord(word:String,target:RectF,fillWidth:Boolean=false){
 val mask=Font("Helvetica Neue",Font.BOLD,100).createGlyphVector(frc,word).outline
 val b=mask.bounds2D
 val sx=target.width/b.width;val sy=target.height/b.height
 val t=AffineTransform()
 t.translate((target.left+target.width/2).toDouble(),(target.top+target.height/2).toDouble())
 t.scale(if(fillWidth)sx else min(sx,sy),if(fillWidth)sy else min(sx,sy))
 t.translate(-b.centerX,-b.centerY)
 append(t.createTransformedShape(mask),false)
}
