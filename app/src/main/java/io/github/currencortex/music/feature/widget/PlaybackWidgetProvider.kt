package io.github.currencortex.music.feature.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import io.github.currencortex.music.CurrentMusicApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Explicit immutable click intents work even when the launcher has to start our process. */
class PlaybackWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        (context.applicationContext as CurrentMusicApplication).playbackWidget.refresh()
    }

    override fun onDisabled(context: Context) {
        (context.applicationContext as CurrentMusicApplication).playbackWidget.refresh()
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != TOGGLE && action != NEXT && action != PREVIOUS && action != FAVORITE) {
            super.onReceive(context, intent)
            return
        }
        val app = context.applicationContext as CurrentMusicApplication
        val result = goAsync()
        CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                withTimeoutOrNull(8_000L) {
                    val container = app.awaitContainer()
                    container.ready.await()
                    val controller = container.playerController
                    // A stale launcher view must not control a room the user can no longer control.
                    if (!controller.state.value.canControlPlayback || container.playbackQueue.state.value.current == null)
                        return@withTimeoutOrNull
                    when (action) {
                        TOGGLE -> controller.toggle().join()
                        PREVIOUS -> controller.previous()
                        NEXT -> controller.next()
                        FAVORITE -> container.notificationFavorite.toggleCurrent()
                        else -> Unit
                    }
                }
            } finally {
                result.finish()
            }
        }
    }

    internal companion object {
        const val PREVIOUS = "io.github.currencortex.music.widget.PREVIOUS"
        const val TOGGLE = "io.github.currencortex.music.widget.TOGGLE"
        const val NEXT = "io.github.currencortex.music.widget.NEXT"
        const val FAVORITE = "io.github.currencortex.music.widget.FAVORITE"
    }
}
