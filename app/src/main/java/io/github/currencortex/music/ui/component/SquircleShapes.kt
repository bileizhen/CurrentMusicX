// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.ui.component

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.ui.component.nativeui.GlassOpticalGeometry
import io.github.currencortex.music.ui.component.nativeui.GlassOpticalShape
import io.github.suqi8.coui.kmp.squircle.SquircleDefaults
import io.github.suqi8.coui.kmp.squircle.SquircleShape
import io.github.suqi8.coui.kmp.squircle.addSquircleRect
import kotlin.math.min

/**
 * 对称圆角的 squircle 形状，与 RoundedCornerShape(r) 一一对应。
 *
 * 同时实现 [GlassOpticalShape]：返回 RoundedCornerShape 等价的真实半径，
 * 避免玻璃光学几何把超椭圆轮廓误判为胶囊（28.dp 输入框在多行展开时尤甚）；
 * [cornerRadiiPx] 供透镜几何读取四个角的真实半径，避免透镜因形状不是
 * CornerBasedShape 而整体失效（侧边导航栏、迷你播放条胶囊等）。
 */
fun squircleDp(radius: Dp): Shape = SquircleDpShape(radius)

/** [SquircleShape] 的对称半径版本，携带真实半径供玻璃光学/透镜几何读取。 */
data class SquircleDpShape(val radius: Dp) : Shape, GlassOpticalShape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        SquircleShape(radius, SquircleDefaults.Weight).createOutline(size, layoutDirection, density)

    override fun opticalGeometry(size: Size, density: Density, direction: LayoutDirection): GlassOpticalGeometry {
        val corner = cornerRadiiPx(size, density)[0]
        return GlassOpticalGeometry(Rect(0f, 0f, size.width, size.height), corner)
    }

    /** 四角真实半径（px，顺序：左上、右上、右下、左下，与透镜着色器一致）。 */
    fun cornerRadiiPx(size: Size, density: Density): FloatArray {
        val corner = minOf(with(density) { radius.toPx() }, minOf(size.width, size.height) / 2f)
        return floatArrayOf(corner, corner, corner, corner)
    }
}

/** 仅顶角圆角（底部直角）的 squircle 形状：SquircleShape 无每角构造器，用路径封装。 */
fun squircleTop(radius: Dp): Shape = SquircleCornersShape(radius, radius, 0.dp, 0.dp)

/** 仅底角圆角（顶部直角）的 squircle 形状。 */
fun squircleBottom(radius: Dp): Shape = SquircleCornersShape(0.dp, 0.dp, radius, radius)

/** 四角独立弧度的 squircle 形状（内部用 addSquircleRect 路径）。 */
fun squircleCorners(topStart: Dp, topEnd: Dp, bottomStart: Dp, bottomEnd: Dp): Shape =
    SquircleCornersShape(topStart, topEnd, bottomStart, bottomEnd)

/** 每角半径的 squircle [Shape] 实现（库的 SquircleShape 仅支持对称半径）。 */
private data class SquircleCornersShape(
    private val topStart: Dp,
    private val topEnd: Dp,
    private val bottomStart: Dp,
    private val bottomEnd: Dp,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val (ts, te, bs, be) = if (layoutDirection == LayoutDirection.Ltr) {
            Quadruple(topStart, topEnd, bottomStart, bottomEnd)
        } else {
            Quadruple(topEnd, topStart, bottomEnd, bottomStart)
        }
        val path = Path().apply {
            addSquircleRect(
                rect = androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height),
                topLeft = with(density) { ts.toPx() },
                topRight = with(density) { te.toPx() },
                bottomRight = with(density) { be.toPx() },
                bottomLeft = with(density) { bs.toPx() },
                weight = SquircleDefaults.Weight,
            )
        }
        return Outline.Generic(path)
    }
}

private data class Quadruple<out A, out B, out C, out D>(val first: A, val second: B, val third: C, val fourth: D)

/**
 * 把任意 [Shape] 的 Outline 规整为 [Outline.Rounded]：Generic 路径（SquircleShape 的超椭圆）
 * 无法给出 RoundRect 时，按路径 bounds 与期望半径合成等值 RoundRect，供读取
 * `outline.roundRect` 的玻璃描边/剪裁代码继续工作。Bounds 与半径由调用方按原形状语义传入。
 */
fun Shape.toRoundedOutline(size: Size, layoutDirection: LayoutDirection, density: Density, radiusPx: Float): Outline.Rounded {
    val outline = createOutline(size, layoutDirection, density)
    if (outline is Outline.Rounded) return outline
    val rect = when (outline) {
        is Outline.Rectangle -> outline.rect
        is Outline.Generic -> outline.path.getBounds()
        else -> androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height)
    }
    return Outline.Rounded(RoundRect(rect, CornerRadius(radiusPx, radiusPx)))
}
