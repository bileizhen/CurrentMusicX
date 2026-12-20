package io.github.currencortex.music

import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import io.github.currencortex.music.ui.CurrentMusicApp
import io.github.currencortex.music.core.update.UpdateInstallAction
import io.github.currencortex.music.core.links.CopiedSongLinkReader
import io.github.currencortex.music.core.links.WebLinkRequest
import io.github.currencortex.music.feature.lyrics.desktop.DesktopWindowStatus
import io.github.currencortex.music.feature.share.SongShareContent
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID

class MainActivity : ComponentActivity() {
    private var launchAutoplayJob: Job? = null
    private val clipboard by lazy { getSystemService(ClipboardManager::class.java) }
    private val clipboardPreferences by lazy { getSharedPreferences("song_clipboard", MODE_PRIVATE) }
    private var clipboardListening = false
    private val copiedSongLinkReader = CopiedSongLinkReader()
    private val clipboardListener = ClipboardManager.OnPrimaryClipChangedListener { openCopiedSong() }
    private val desktopLyricsOverlayPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            val app = application as CurrentMusicApplication
            if (Settings.canDrawOverlays(this)) {
                lifecycleScope.launch {
                    app.container.desktopLyrics.ready.await()
                    app.container.desktopLyrics.edit { it.copy(enabled = true) }
                    app.container.desktopLyricsStatus.value = DesktopWindowStatus()
                }
            } else {
                app.container.desktopLyricsStatus.value =
                    DesktopWindowStatus(error = "悬浮窗权限未开启，请先授权悬浮窗权限")
                app.container.errorNotices.show("尚未授予悬浮窗权限，请在系统设置中允许悬浮窗权限")
            }
        }

    override fun onResume() {
        super.onResume()
        clipboard?.addPrimaryClipChangedListener(clipboardListener)
        clipboardListening = true
        openCopiedSong()
    }

    override fun onPause() {
        clipboardListening = false
        clipboard?.removePrimaryClipChangedListener(clipboardListener)
        launchAutoplayJob?.cancel()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.decorView.post { openCopiedSong() }
    }

    private fun openCopiedSong() {
        if (!clipboardListening || !hasWindowFocus() || webLinkRequest.value != null) return
        if (!(application as CurrentMusicApplication).container.musicSettings.state.value.openCopiedSongLinks) return
        val manager = clipboard ?: return
        val description = manager.primaryClipDescription ?: return
        val timestamp = description.timestamp
        val url = copiedSongLinkReader.read(
            timestamp,
            clipboardPreferences.getLong("last_opened_clip", -1L),
            inspectable = description.label?.toString() != SongShareContent.CLIPBOARD_LABEL &&
                description.hasMimeType("text/*"),
        ) {
            manager.primaryClip?.takeIf { it.description.timestamp == timestamp && it.itemCount > 0 }
                ?.getItemAt(0)?.text
        } ?: return
        launchAutoplayJob?.cancel()
        webLinkRequest.value = WebLinkRequest(
            UUID.randomUUID().toString(), url, songsOnly = true, clipboardTimestamp = timestamp,
        )
    }

    private fun Intent.isLauncherIntent() = action == Intent.ACTION_MAIN && hasCategory(Intent.CATEGORY_LAUNCHER)

    override fun onStart() {
        super.onStart()
        (application as CurrentMusicApplication).container.appForeground.value = true
    }
    override fun onStop() {
        if (!isChangingConfigurations) (application as CurrentMusicApplication).container.appForeground.value = false
        super.onStop()
    }
    private val desktopRequest = androidx.compose.runtime.mutableIntStateOf(0)
    private val recognitionRequest = androidx.compose.runtime.mutableIntStateOf(0)
    private val queueRequest = androidx.compose.runtime.mutableIntStateOf(0)
    private fun handleQueueRequest(request: Intent) {
        if (!request.getBooleanExtra(ACTION_OPEN_QUEUE, false)) return
        request.removeExtra(ACTION_OPEN_QUEUE)
        queueRequest.intValue++
    }
    private val webLinkRequest = androidx.compose.runtime.mutableStateOf<WebLinkRequest?>(null)
    private fun handleWebLink(request: android.content.Intent) {
        if (request.action != android.content.Intent.ACTION_VIEW) return
        if ((request.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return
        request.dataString?.let { webLinkRequest.value = WebLinkRequest(UUID.randomUUID().toString(), it) }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        webLinkRequest.value?.let {
            outState.putString("webLinkId", it.id)
            outState.putString("webLinkUrl", it.url)
            outState.putBoolean("webLinkSongsOnly", it.songsOnly)
            it.clipboardTimestamp?.let { timestamp -> outState.putLong("webLinkClipboardTimestamp", timestamp) }
        }
        super.onSaveInstanceState(outState)
    }
    private fun handleRecognition(request: android.content.Intent) {
        if (request.getBooleanExtra(io.github.currencortex.music.feature.recognition.RecognitionDesktopService.OPEN, false)) {
            request.removeExtra(io.github.currencortex.music.feature.recognition.RecognitionDesktopService.OPEN)
            recognitionRequest.intValue++
        }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!intent.isLauncherIntent()) launchAutoplayJob?.cancel()
        setIntent(intent)
        handleWebLink(intent)
        handleRecognition(intent)
        handleQueueRequest(intent)
        handleUpdateView(intent)
        if (intent.getBooleanExtra(io.github.currencortex.music.core.update.WorkManagerUpdateBackground.OPEN, false)) {
            (application as CurrentMusicApplication).container.updates.reopenDownload()
            intent.removeExtra(io.github.currencortex.music.core.update.WorkManagerUpdateBackground.OPEN)
        }
        if (intent.getBooleanExtra(io.github.currencortex.music.feature.lyrics.desktop.DesktopLyricsHost.OPEN, false)) desktopRequest.intValue++
        handleDesktopLyricsOverlayRequest(intent)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleWebLink(intent)
        else savedInstanceState.getString("webLinkUrl")?.let {
            webLinkRequest.value = WebLinkRequest(
                savedInstanceState.getString("webLinkId") ?: UUID.randomUUID().toString(), it,
                songsOnly = savedInstanceState.getBoolean("webLinkSongsOnly"),
                clipboardTimestamp = savedInstanceState.getLong("webLinkClipboardTimestamp", -1L).takeIf { it >= 0 },
            )
        }
        volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        handleRecognition(intent)
        handleQueueRequest(intent)
        if (intent.getBooleanExtra(io.github.currencortex.music.feature.lyrics.desktop.DesktopLyricsHost.OPEN, false)) desktopRequest.intValue++
        val app = application as CurrentMusicApplication
        lifecycleScope.launch {
            app.container.musicSettings.state.map { it.openCopiedSongLinks }.distinctUntilChanged()
                .collect { if (it) openCopiedSong() }
        }
        val launchWindowReady = androidx.compose.runtime.mutableStateOf(android.os.Build.VERSION.SDK_INT < 31)
        if (android.os.Build.VERSION.SDK_INT >= 31) splashScreen.setOnExitAnimationListener {
            it.remove()
            launchWindowReady.value = true
        }
        enableEdgeToEdge(
            navigationBarStyle = androidx.activity.SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
        )
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        if (intent.getBooleanExtra(io.github.currencortex.music.core.update.WorkManagerUpdateBackground.OPEN, false)) {
            app.container.updates.reopenDownload()
            intent.removeExtra(io.github.currencortex.music.core.update.WorkManagerUpdateBackground.OPEN)
        }
        val animateLaunch = app.consumeLaunchAnimation() && savedInstanceState == null
        setContent { CurrentMusicApp(app.container, animateLaunch = animateLaunch, launchWindowReady = launchWindowReady.value,
            openDesktopRequest = desktopRequest.intValue, openRecognitionRequest = recognitionRequest.intValue,
            openQueueRequest = queueRequest.intValue,
            webLinkRequest = webLinkRequest.value,
            onWebLinkConsumed = { id ->
                webLinkRequest.value?.takeIf { it.id == id }?.let { request ->
                    request.clipboardTimestamp?.let { timestamp ->
                        clipboardPreferences.edit().putLong("last_opened_clip", timestamp).apply()
                    }
                    webLinkRequest.value = null
                }
            },
            onWebLinkRetry = { id ->
                webLinkRequest.value?.takeIf { it.id == id }?.let {
                    webLinkRequest.value = it.copy(id = UUID.randomUUID().toString())
                }
            }) }
        handleUpdateView(intent)
        if (savedInstanceState == null) handleDesktopLyricsOverlayRequest(intent)
        if (savedInstanceState == null && isTaskRoot && intent.isLauncherIntent() &&
            (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) {
            launchAutoplayJob = lifecycleScope.launch {
                lifecycle.withResumed { }
                if (webLinkRequest.value == null) app.container.autoplayRestoredQueueOnLaunch()
            }
        }
    }
    private fun handleDesktopLyricsOverlayRequest(request: Intent) {
        if (request.action != ACTION_REQUEST_DESKTOP_LYRICS_OVERLAY &&
            !request.getBooleanExtra(ACTION_REQUEST_DESKTOP_LYRICS_OVERLAY, false)
        ) return
        request.removeExtra(ACTION_REQUEST_DESKTOP_LYRICS_OVERLAY)
        if (request.action == ACTION_REQUEST_DESKTOP_LYRICS_OVERLAY) {
            request.action = null
        }
        val app = application as CurrentMusicApplication
        if (Settings.canDrawOverlays(this)) {
            lifecycleScope.launch {
                app.container.desktopLyrics.ready.await()
                app.container.desktopLyrics.edit { it.copy(enabled = true) }
                app.container.desktopLyricsStatus.value = DesktopWindowStatus()
            }
            return
        }
        app.container.desktopLyricsStatus.value =
            DesktopWindowStatus(error = "悬浮窗权限未开启，请先授权悬浮窗权限")
        app.container.errorNotices.show("请先开启悬浮窗权限以显示桌面歌词")
        runCatching {
            desktopLyricsOverlayPermissionLauncher.launch(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    "package:$packageName".toUri(),
                )
            )
        }.onFailure {
            app.container.errorNotices.show("无法打开授权页，请在系统设置中允许悬浮窗权限")
        }
    }
    private fun handleUpdateView(request: android.content.Intent) {
        if (!request.getBooleanExtra(UpdateInstallAction.EXTRA, false)) return
        request.removeExtra(UpdateInstallAction.EXTRA)
        (application as CurrentMusicApplication).container.updates.reopenDownload()
    }
    companion object {
        internal const val ACTION_REQUEST_DESKTOP_LYRICS_OVERLAY =
            "currentmusic.desktopLyrics.requestOverlayPermission"
        internal const val ACTION_OPEN_QUEUE = "currentmusic.openQueue"
    }
}
