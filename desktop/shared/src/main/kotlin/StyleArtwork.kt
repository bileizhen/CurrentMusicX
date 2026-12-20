import androidx.compose.ui.graphics.toPixelMap

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

/** Artwork and ambient surface share the first song's image, including Coil's existing cache. */
@Composable internal fun rememberStyleTint(cover: String): MutableState<Color?> =
    remember(cover) { mutableStateOf(null) }

@Composable internal fun styleSurface(tint: Color?): Color {
    val surface = COUITheme.colorScheme.cardBackground
    val dark = surface.luminance() < .3f
    return animateColorAsState(lerp(surface, tint ?: surface, if (dark) .28f else .20f), tween(220), label = "style tint").value
}

@Composable internal fun StyleArtwork(cover: String, modifier: Modifier, tint: MutableState<Color?>, pixels: Int = 360,
    pending: Boolean = false, contentDescription: String = "第一首歌曲封面",
    onArtworkReady: ((Boolean) -> Unit)? = null) {
    val art by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null,cover){
        value=null
        if(cover.isNotBlank())value=runCatching{loadArtwork(cover,artSize(pixels))}.getOrNull()
        tint.value=value?.let { b->
            val pixels=b.toPixelMap()
            var red=0f;var green=0f;var blue=0f
            for(y in 0 until 12)for(x in 0 until 12){
                val pixel=pixels[(x*2+1)*b.width/24,(y*2+1)*b.height/24]
                red+=pixel.red;green+=pixel.green;blue+=pixel.blue
            }
            Color(red/144,green/144,blue/144)
        }
    }
    Box(modifier){
        art?.let{androidx.compose.foundation.Image(it,contentDescription,Modifier.matchParentSize(),contentScale=ContentScale.Crop)}?:MusicPlaceholder(Modifier.matchParentSize())
    }
}
