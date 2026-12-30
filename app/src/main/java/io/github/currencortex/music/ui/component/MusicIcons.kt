// SPDX-License-Identifier: GPL-3.0-only
// Unified on COUI 17 (ColorOS 17) official icons from coui-icons with 1.4dp rounded companions
// for music-specific glyphs not shipped in COUIIcons.
package io.github.currencortex.music.ui.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.Add as CouiAdd
import io.github.suqi8.coui.kmp.icon.extended.Back as CouiBack
import io.github.suqi8.coui.kmp.icon.extended.ChevronForward as CouiChevronForward
import io.github.suqi8.coui.kmp.icon.extended.Close as CouiClose
import io.github.suqi8.coui.kmp.icon.extended.Contacts as CouiContacts
import io.github.suqi8.coui.kmp.icon.extended.Copy as CouiCopy
import io.github.suqi8.coui.kmp.icon.extended.Delete as CouiDelete
import io.github.suqi8.coui.kmp.icon.extended.Download as CouiDownload
import io.github.suqi8.coui.kmp.icon.extended.Favorites as CouiFavorites
import io.github.suqi8.coui.kmp.icon.extended.FavoritesFill as CouiFavoritesFill
import io.github.suqi8.coui.kmp.icon.extended.File as CouiFile
import io.github.suqi8.coui.kmp.icon.extended.Folder as CouiFolder
import io.github.suqi8.coui.kmp.icon.extended.GridView as CouiGridView
import io.github.suqi8.coui.kmp.icon.extended.GridViewFill as CouiGridViewFill
import io.github.suqi8.coui.kmp.icon.extended.Home as CouiHome
import io.github.suqi8.coui.kmp.icon.extended.Image as CouiImage
import io.github.suqi8.coui.kmp.icon.extended.Info as CouiInfo
import io.github.suqi8.coui.kmp.icon.extended.Location as CouiLocation
import io.github.suqi8.coui.kmp.icon.extended.Messages as CouiMessages
import io.github.suqi8.coui.kmp.icon.extended.Mic as CouiMic
import io.github.suqi8.coui.kmp.icon.extended.More as CouiMore
import io.github.suqi8.coui.kmp.icon.extended.Music as CouiMusic
import io.github.suqi8.coui.kmp.icon.extended.Ok as CouiOk
import io.github.suqi8.coui.kmp.icon.extended.Pause as CouiPause
import io.github.suqi8.coui.kmp.icon.extended.Play as CouiPlay
import io.github.suqi8.coui.kmp.icon.extended.Playlist as CouiPlaylist
import io.github.suqi8.coui.kmp.icon.extended.Recent as CouiRecent
import io.github.suqi8.coui.kmp.icon.extended.Refresh as CouiRefresh
import io.github.suqi8.coui.kmp.icon.extended.Rename as CouiRename
import io.github.suqi8.coui.kmp.icon.extended.Reset as CouiReset
import io.github.suqi8.coui.kmp.icon.extended.Search as CouiSearch
import io.github.suqi8.coui.kmp.icon.extended.Settings as CouiSettings
import io.github.suqi8.coui.kmp.icon.extended.SettingsFill as CouiSettingsFill
import io.github.suqi8.coui.kmp.icon.extended.Share as CouiShare
import io.github.suqi8.coui.kmp.icon.extended.Sort as CouiSort
import io.github.suqi8.coui.kmp.icon.extended.Update as CouiUpdate
import io.github.suqi8.coui.kmp.icon.extended.UploadCloud as CouiUploadCloud
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

object MusicIcons {
    // Official COUI 17 (ColorOS 17) icons directly delegated from coui-icons.
    val Heart: ImageVector get() = COUIIcons.CouiFavorites
    val HeartFilled: ImageVector get() = COUIIcons.CouiFavoritesFill
    val List: ImageVector get() = COUIIcons.CouiPlaylist
    val Microphone: ImageVector get() = COUIIcons.CouiMic
    val Update: ImageVector get() = COUIIcons.CouiRefresh
    val Recent: ImageVector get() = COUIIcons.CouiRecent
    val AppUpdate: ImageVector get() = COUIIcons.CouiUpdate
    val Check: ImageVector get() = COUIIcons.CouiOk
    val Info: ImageVector get() = COUIIcons.CouiInfo
    val Folder: ImageVector get() = COUIIcons.CouiFolder
    val Download: ImageVector get() = COUIIcons.CouiDownload
    val Upload: ImageVector get() = COUIIcons.CouiUploadCloud
    val Share: ImageVector get() = COUIIcons.CouiShare
    val Account: ImageVector get() = COUIIcons.CouiContacts
    val Search: ImageVector get() = COUIIcons.CouiSearch
    val Grid: ImageVector get() = COUIIcons.CouiGridView
    val GridFilled: ImageVector get() = COUIIcons.CouiGridViewFill
    val Sort: ImageVector get() = COUIIcons.CouiSort
    val Add: ImageVector get() = COUIIcons.CouiAdd
    val PaletteAdd: ImageVector get() = COUIIcons.CouiAdd
    val Close: ImageVector get() = COUIIcons.CouiClose
    val More: ImageVector get() = COUIIcons.CouiMore
    val Comment: ImageVector get() = COUIIcons.CouiMessages
    val Pause: ImageVector get() = COUIIcons.CouiPause
    val Play: ImageVector get() = COUIIcons.CouiPlay
    val Trash: ImageVector get() = COUIIcons.CouiDelete
    val Image: ImageVector get() = COUIIcons.CouiImage
    val Back: ImageVector get() = COUIIcons.CouiBack
    val Forward: ImageVector get() = COUIIcons.CouiChevronForward
    val File: ImageVector get() = COUIIcons.CouiFile
    val Rename: ImageVector get() = COUIIcons.CouiRename
    val Copy: ImageVector get() = COUIIcons.CouiCopy
    val Reset: ImageVector get() = COUIIcons.CouiReset
    val Location: ImageVector get() = COUIIcons.CouiLocation
    val Settings: ImageVector get() = COUIIcons.CouiSettings
    val SettingsFilled: ImageVector get() = COUIIcons.CouiSettingsFill
    val HomeFilled: ImageVector get() = COUIIcons.CouiHome
    val Music: ImageVector get() = COUIIcons.CouiMusic

    // COUI 17 1.4dp outline / filled companions for bottom navigation and music-specific glyphs.
    val Home: ImageVector by lazy {
        icon("Home") {
            moveTo(3.4f, 10.6f)
            lineTo(10.85f, 4.35f)
            quadTo(12f, 3.4f, 13.15f, 4.35f)
            lineTo(20.6f, 10.6f)
            moveTo(5.2f, 9.4f)
            lineTo(5.2f, 18.6f)
            quadTo(5.2f, 20.4f, 7.0f, 20.4f)
            lineTo(17.0f, 20.4f)
            quadTo(18.8f, 20.4f, 18.8f, 18.6f)
            lineTo(18.8f, 9.4f)
            moveTo(9.6f, 20.4f)
            lineTo(9.6f, 15.2f)
            quadTo(9.6f, 13.8f, 11.0f, 13.8f)
            lineTo(13.0f, 13.8f)
            quadTo(14.4f, 13.8f, 14.4f, 15.2f)
            lineTo(14.4f, 20.4f)
        }
    }

    val AccountFilled: ImageVector by lazy {
        ImageVector.Builder("AccountFilled", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
                solidCircle(12f, 7f, 4.0f)
                moveTo(2.95f, 19.75f)
                lineTo(3.92f, 16.82f)
                curveTo(4.52f, 15.02f, 6.42f, 13.75f, 8.6f, 13.75f)
                lineTo(15.4f, 13.75f)
                curveTo(17.58f, 13.75f, 19.48f, 15.02f, 20.08f, 16.82f)
                lineTo(21.05f, 19.75f)
                curveTo(21.22f, 20.26f, 20.84f, 20.8f, 20.3f, 20.8f)
                lineTo(3.7f, 20.8f)
                curveTo(3.16f, 20.8f, 2.78f, 20.26f, 2.95f, 19.75f)
                close()
            }
        }.build()
    }

    val Star: ImageVector by lazy {
        icon("Star") { roundedStar(cx = 12f, cy = 12.2f, outerRadius = 9.0f, innerRadius = 4.65f) }
    }

    val StarFilled: ImageVector by lazy {
        ImageVector.Builder("StarFilled", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Black)) {
                roundedStar(cx = 12f, cy = 12.2f, outerRadius = 9.35f, innerRadius = 4.85f)
            }
        }.build()
    }

    val OutputSpeaker by lazy {
        glyphIcon("OutputSpeaker", {
            moveTo(15.7f, 8.7f)
            curveTo(17.45f, 10.55f, 17.45f, 13.45f, 15.7f, 15.3f)
            moveTo(18.55f, 5.9f)
            curveTo(21.85f, 9.3f, 21.85f, 14.7f, 18.55f, 18.1f)
        }, {
            moveTo(2.25f, 10.2f)
            curveTo(2.25f, 8.95f, 2.98f, 8.25f, 4.2f, 8.25f)
            lineTo(6.3f, 8.25f)
            curveTo(6.88f, 8.25f, 7.18f, 8.08f, 7.65f, 7.68f)
            lineTo(11.08f, 4.78f)
            curveTo(12.08f, 3.94f, 13.1f, 4.32f, 13.1f, 5.65f)
            lineTo(13.1f, 18.35f)
            curveTo(13.1f, 19.68f, 12.08f, 20.06f, 11.08f, 19.22f)
            lineTo(7.65f, 16.32f)
            curveTo(7.18f, 15.92f, 6.88f, 15.75f, 6.3f, 15.75f)
            lineTo(4.2f, 15.75f)
            curveTo(2.98f, 15.75f, 2.25f, 15.05f, 2.25f, 13.8f)
            close()
        })
    }

    val OutputBuds by lazy {
        glyphIcon("OutputBuds", {
            for (side in listOf(-1f, 1f)) {
                fun x(offset: Float) = 12f + side * offset
                moveTo(x(6.5f), 11f)
                curveTo(x(4f), 11f, x(1.8f), 9.9f, x(1.8f), 7.5f)
                curveTo(x(1.8f), 4.8f, x(3.8f), 3.6f, x(6.4f), 3.6f)
                curveTo(x(9.3f), 3.6f, x(10f), 5.9f, x(9.9f), 8.2f)
                lineTo(x(9.4f), 18.8f)
                curveTo(x(9.3f), 21f, x(6.5f), 21f, x(6.5f), 18.8f)
                close()
            }
        }, { solidCircle(6.8f, 7.3f, 1.1f); solidCircle(17.2f, 7.3f, 1.1f) })
    }

    val OutputBox by lazy {
        glyphIcon("OutputBox", {
            roundedRect(5f, 2.5f, 19f, 21.5f, 4f)
            solidCircle(12f, 14.1f, 4.05f)
        }, { solidCircle(12f, 6.5f, 1.25f); solidCircle(12f, 14.1f, 1.4f) })
    }

    val OutputBluetooth by lazy {
        icon("OutputBluetooth") {
            moveTo(6f, 6f); lineTo(17f, 17f); lineTo(11f, 22f)
            lineTo(11f, 2f); lineTo(17f, 7f); lineTo(6f, 18f)
        }
    }

    val Headphones: ImageVector by lazy {
        icon("Headphones") {
            moveTo(4.2f, 13.6f)
            lineTo(4.2f, 12.0f)
            arcTo(7.8f, 7.8f, 0f, false, true, 19.8f, 12.0f)
            lineTo(19.8f, 13.6f)
            roundedRect(3.4f, 12.6f, 7.4f, 19.8f, 1.9f)
            roundedRect(16.6f, 12.6f, 20.6f, 19.8f, 1.9f)
        }
    }

    val Ranking: ImageVector by lazy {
        icon("Ranking") {
            roundedRect(3.6f, 11.4f, 7.4f, 20.0f, 1.35f)
            roundedRect(10.1f, 4.4f, 13.9f, 20.0f, 1.35f)
            roundedRect(16.6f, 8.4f, 20.4f, 20.0f, 1.35f)
        }
    }

    val Room: ImageVector get() = Home

    val Device: ImageVector by lazy {
        icon("Device") {
            roundedRect(6.0f, 2.6f, 18.0f, 21.4f, 2.6f)
            moveTo(10.2f, 5.4f); lineTo(13.8f, 5.4f)
            moveTo(10.0f, 18.6f); lineTo(14.0f, 18.6f)
        }
    }

    val Sun: ImageVector by lazy {
        icon("Sun") {
            moveTo(16.2f, 12f); arcTo(4.2f, 4.2f, 0f, true, true, 7.8f, 12f)
            arcTo(4.2f, 4.2f, 0f, true, true, 16.2f, 12f); close()
            moveTo(12f, 2.4f); lineTo(12f, 4.4f); moveTo(12f, 19.6f); lineTo(12f, 21.6f)
            moveTo(2.4f, 12f); lineTo(4.4f, 12f); moveTo(19.6f, 12f); lineTo(21.6f, 12f)
            moveTo(5.2f, 5.2f); lineTo(6.6f, 6.6f); moveTo(17.4f, 17.4f); lineTo(18.8f, 18.8f)
            moveTo(5.2f, 18.8f); lineTo(6.6f, 17.4f); moveTo(17.4f, 6.6f); lineTo(18.8f, 5.2f)
        }
    }

    val Moon: ImageVector by lazy {
        icon("Moon") {
            moveTo(20.1f, 14.8f); curveTo(10.6f, 18.6f, 5.6f, 9.2f, 10.2f, 3.4f)
            curveTo(0.2f, 5.6f, 2.8f, 22.0f, 13.0f, 20.8f); curveTo(16.8f, 20.4f, 19.0f, 17.8f, 20.1f, 14.8f); close()
        }
    }

    val Palette: ImageVector by lazy {
        glyphIcon("Palette", outline = {
            moveTo(20.59f, 13.9f); arcTo(8.8f, 8.8f, 0f, true, false, 13.9f, 20.59f)
            arcTo(1.2f, 1.2f, 0f, false, false, 14.83f, 19.28f)
            arcTo(4f, 4f, 0f, false, true, 19.28f, 14.83f)
            arcTo(1.2f, 1.2f, 0f, false, false, 20.59f, 13.9f); close()
        }, solid = {
            solidCircle(7.54f, 13.89f, 1.25f); solidCircle(7.96f, 9.32f, 1.25f)
            solidCircle(12f, 7.15f, 1.25f); solidCircle(16.04f, 9.32f, 1.25f)
        })
    }

    val PureBlack: ImageVector by lazy {
        glyphIcon("PureBlack", outline = {
            roundedRect(3.0f, 3.6f, 21.0f, 16.4f, 2.6f)
            moveTo(12f, 16.4f); lineTo(12f, 20.2f); moveTo(8.2f, 20.2f); lineTo(15.8f, 20.2f)
        }, solid = {
            roundedRect(5.6f, 6.2f, 18.4f, 13.8f, 1.5f)
        })
    }

    val Eyedropper: ImageVector by lazy {
        icon("Eyedropper") {
            moveTo(4.79f, 19.21f); lineTo(8.46f, 18.08f); lineTo(14.4f, 12.14f)
            lineTo(16.24f, 13.98f); lineTo(18.79f, 11.43f); lineTo(17.73f, 10.37f)
            lineTo(21.2f, 6.9f); lineTo(17.1f, 2.8f); lineTo(13.63f, 6.27f)
            lineTo(12.57f, 5.21f); lineTo(10.02f, 7.76f); lineTo(11.86f, 9.6f); lineTo(5.92f, 15.54f); close()
        }
    }

    val Font: ImageVector by lazy {
        icon("Font") {
            moveTo(5.2f, 19.6f); lineTo(11.75f, 4.95f)
            curveTo(11.9167f, 4.5833f, 12.0833f, 4.5833f, 12.25f, 4.95f); lineTo(18.8f, 19.6f)
            moveTo(7.7f, 14f); lineTo(16.3f, 14f)
        }
    }

    val TextSize: ImageVector by lazy {
        icon("TextSize") {
            moveTo(3.2f, 4.4f); lineTo(14f, 4.4f); moveTo(8.6f, 4.4f); lineTo(8.6f, 19.6f)
            moveTo(14.8f, 10.8f); lineTo(21f, 10.8f); moveTo(17.9f, 10.8f); lineTo(17.9f, 19.6f)
        }
    }

    val Stop: ImageVector by lazy {
        icon("Stop") { roundedRect(5.6f, 5.6f, 18.4f, 18.4f, 2.6f) }
    }

    val Rocket: ImageVector by lazy {
        icon("Rocket") {
            moveTo(8f, 16f); curveTo(7f, 10f, 12f, 3.2f, 20.8f, 3.2f)
            curveTo(20.8f, 12f, 14f, 17f, 8f, 16f); close()
            moveTo(7f, 10f); lineTo(3.4f, 12f); lineTo(7f, 14f)
            moveTo(14f, 17f); lineTo(12f, 20.6f); lineTo(10f, 17f)
            moveTo(7f, 18f); lineTo(3.4f, 20.6f)
            moveTo(15.8f, 8.2f); lineTo(15.9f, 8.3f)
        }
    }

    val Blur: ImageVector by lazy {
        icon("Blur") {
            repeat(4) { x -> repeat(4) { y -> moveTo(4.5f + x * 5f, 4.5f + y * 5f); lineTo(4.65f + x * 5f, 4.5f + y * 5f) } }
        }
    }

    val BottomBar: ImageVector by lazy {
        icon("BottomBar") {
            roundedRect(3.2f, 4.0f, 20.8f, 20.0f, 3.2f)
            moveTo(3.4f, 14.2f); lineTo(20.6f, 14.2f)
            moveTo(7.5f, 17.1f); lineTo(16.5f, 17.1f)
        }
    }

    val Drop: ImageVector by lazy {
        icon("Drop") {
            moveTo(12f, 3.2f); curveTo(10f, 7.2f, 5.2f, 11.2f, 5.2f, 15.0f)
            curveTo(5.2f, 22.8f, 18.8f, 22.8f, 18.8f, 15.0f); curveTo(18.8f, 11.2f, 14f, 7.2f, 12f, 3.2f); close()
        }
    }

    val Scale: ImageVector by lazy {
        icon("Scale") {
            moveTo(3.4f, 8.2f); lineTo(3.4f, 5.2f); quadTo(3.4f, 3.4f, 5.2f, 3.4f); lineTo(8.2f, 3.4f)
            moveTo(15.8f, 3.4f); lineTo(18.8f, 3.4f); quadTo(20.6f, 3.4f, 20.6f, 5.2f); lineTo(20.6f, 8.2f)
            moveTo(3.4f, 15.8f); lineTo(3.4f, 18.8f); quadTo(3.4f, 20.6f, 5.2f, 20.6f); lineTo(8.2f, 20.6f)
            moveTo(15.8f, 20.6f); lineTo(18.8f, 20.6f); quadTo(20.6f, 20.6f, 20.6f, 18.8f); lineTo(20.6f, 15.8f)
        }
    }

    val Storage: ImageVector by lazy {
        icon("Storage") {
            roundedRect(3.6f, 4.0f, 20.4f, 10.4f, 2.2f)
            roundedRect(3.6f, 13.6f, 20.4f, 20.0f, 2.2f)
            moveTo(7.2f, 7.2f); lineTo(7.35f, 7.2f); moveTo(7.2f, 16.8f); lineTo(7.35f, 16.8f)
        }
    }

    val Transfer: ImageVector by lazy {
        icon("Transfer") {
            moveTo(8f, 3.6f); lineTo(8f, 19.8f); moveTo(3.8f, 15.6f); lineTo(8f, 19.8f); lineTo(12.2f, 15.6f)
            moveTo(16f, 20.4f); lineTo(16f, 4.2f); moveTo(11.8f, 8.4f); lineTo(16f, 4.2f); lineTo(20.2f, 8.4f)
        }
    }

    val ArrowUp: ImageVector by lazy {
        icon("ArrowUp") {
            moveTo(12f, 19.8f); lineTo(12f, 4.4f)
            moveTo(5.6f, 10.8f); lineTo(12f, 4.4f); lineTo(18.4f, 10.8f)
        }
    }

    val Shuffle: ImageVector by lazy {
        icon("Shuffle") {
            moveTo(3.2f, 6.4f); lineTo(6.4f, 6.4f); lineTo(16.8f, 17.6f); lineTo(20.6f, 17.6f)
            moveTo(17.2f, 14.2f); lineTo(20.6f, 17.6f); lineTo(17.2f, 21.0f)
            moveTo(3.2f, 17.6f); lineTo(6.4f, 17.6f); lineTo(16.8f, 6.4f); lineTo(20.6f, 6.4f)
            moveTo(17.2f, 3.0f); lineTo(20.6f, 6.4f); lineTo(17.2f, 9.8f)
        }
    }

    val PreviousTrack: ImageVector by lazy {
        icon("PreviousTrack") {
            moveTo(5.4f, 5.4f); lineTo(5.4f, 18.6f)
            moveTo(18.6f, 6.2f); lineTo(9.4f, 11.4f); quadTo(8.4f, 12f, 9.4f, 12.6f)
            lineTo(18.6f, 17.8f); quadTo(19.4f, 18.2f, 19.4f, 17.2f); lineTo(19.4f, 6.8f)
            quadTo(19.4f, 5.8f, 18.6f, 6.2f); close()
        }
    }

    val NextTrack: ImageVector by lazy {
        icon("NextTrack") {
            moveTo(18.6f, 5.4f); lineTo(18.6f, 18.6f)
            moveTo(5.4f, 6.2f); lineTo(14.6f, 11.4f); quadTo(15.6f, 12f, 14.6f, 12.6f)
            lineTo(5.4f, 17.8f); quadTo(4.6f, 18.2f, 4.6f, 17.2f); lineTo(4.6f, 6.8f)
            quadTo(4.6f, 5.8f, 5.4f, 6.2f); close()
        }
    }

    private fun icon(name: String, autoMirror: Boolean = false, draw: PathBuilder.() -> Unit) = ImageVector.Builder(
        name, 24.dp, 24.dp, 24f, 24f, autoMirror = autoMirror,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.4f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = draw,
        )
    }.build()

    private fun glyphIcon(name: String, outline: PathBuilder.() -> Unit, solid: PathBuilder.() -> Unit) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.4f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = outline,
            )
            path(fill = SolidColor(Color.Black), pathBuilder = solid)
        }.build()

    private fun PathBuilder.solidCircle(x: Float, y: Float, radius: Float) {
        moveTo(x + radius, y)
        arcTo(radius, radius, 0f, false, true, x - radius, y)
        arcTo(radius, radius, 0f, false, true, x + radius, y)
        close()
    }

    private fun PathBuilder.roundedRect(left: Float, top: Float, right: Float, bottom: Float, radius: Float) {
        val r = radius.coerceAtMost(minOf((right - left) / 2f, (bottom - top) / 2f))
        moveTo(left + r, top)
        lineTo(right - r, top)
        quadTo(right, top, right, top + r)
        lineTo(right, bottom - r)
        quadTo(right, bottom, right - r, bottom)
        lineTo(left + r, bottom)
        quadTo(left, bottom, left, bottom - r)
        lineTo(left, top + r)
        quadTo(left, top, left + r, top)
        close()
    }

    private fun PathBuilder.roundedStar(cx: Float, cy: Float, outerRadius: Float, innerRadius: Float, cornerFraction: Float = 0.28f) {
        val count = 10
        val xs = FloatArray(count)
        val ys = FloatArray(count)
        for (i in 0 until count) {
            val angle = (-90.0 + i * 36.0) * PI / 180.0
            val r = if (i % 2 == 0) outerRadius else innerRadius
            xs[i] = cx + (r * cos(angle)).toFloat()
            ys[i] = cy + (r * sin(angle)).toFloat()
        }
        for (i in 0 until count) {
            val prev = (i + count - 1) % count
            val next = (i + 1) % count
            val inX = xs[i] + (xs[prev] - xs[i]) * cornerFraction
            val inY = ys[i] + (ys[prev] - ys[i]) * cornerFraction
            val outX = xs[i] + (xs[next] - xs[i]) * cornerFraction
            val outY = ys[i] + (ys[next] - ys[i]) * cornerFraction
            if (i == 0) moveTo(inX, inY) else lineTo(inX, inY)
            quadTo(xs[i], ys[i], outX, outY)
        }
        close()
    }
}
