package io.github.currencortex.music.ui.component

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import io.github.currencortex.music.CurrentMusicApplication
import io.github.currencortex.music.data.song.Song

/** Begin signed-URL resolution on pointer-down while leaving the click gesture untouched. */
@Composable
internal fun Modifier.preloadOnPress(song: Song, enabled: Boolean, reuseQueue: Boolean = false): Modifier {
    val app = LocalContext.current.applicationContext as? CurrentMusicApplication ?: return this
    if (!enabled || song.video) return this
    return pointerInput(app, song, reuseQueue) {
        awaitEachGesture {
            awaitFirstDown()
            // Ignore immediate drags. A quick tap can still overlap service startup.
            val tapped = withTimeoutOrNull(45L) { waitForUpOrCancellation() != null }
            if (tapped == false) return@awaitEachGesture
            val playable = if (reuseQueue) app.container.playbackQueue.previewPlaySong(song) else song
            val job = app.container.warmPressedSong(playable) ?: return@awaitEachGesture
            if (tapped == null && waitForUpOrCancellation() == null) job.cancel()
        }
    }
}
