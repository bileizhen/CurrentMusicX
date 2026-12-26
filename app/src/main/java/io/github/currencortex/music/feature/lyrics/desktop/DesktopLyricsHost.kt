package io.github.currencortex.music.feature.lyrics.desktop

import io.github.currencortex.music.core.logging.DiagnosticEvents

import android.app.*
import android.content.*
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.*
import android.provider.Settings
import android.view.*
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.app.NotificationCompat
import androidx.lifecycle.*
import androidx.savedstate.*
import io.github.currencortex.music.MainActivity
import io.github.currencortex.music.R
import io.github.currencortex.music.core.media.MusicService
import io.github.currencortex.music.core.media.PlayerState
import io.github.currencortex.music.core.media.isUpdateInstallNotice
import io.github.currencortex.music.core.media.isActionableIslandNotice
import io.github.currencortex.music.feature.lyrics.data.PlaybackLyricsState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import io.github.currencortex.music.data.settings.AppearanceSettings
import io.github.currencortex.music.ui.component.musicRefreshRate
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import io.github.currencortex.music.ui.component.applyWindowRefreshRate
import io.github.currencortex.music.feature.recognition.RecognitionDesktopSession
import io.github.currencortex.music.feature.recognition.RecognitionDesktopService

/** One visual window, with a transparent pill-sized input window while the island is idle. */
class DesktopLyricsHost(private val context: Context, private val lyrics: StateFlow<PlaybackLyricsState>,
    private val playback: StateFlow<PlayerState>, private val preferences: DesktopLyricsPreferences,
    private val status: MutableStateFlow<DesktopWindowStatus>,
    private val settingsVisible: StateFlow<Boolean> = MutableStateFlow(false),
    private val changeSong: (Int) -> Unit = {}, private val togglePlayback: () -> Unit = {},
    private val appearance: StateFlow<AppearanceSettings> = MutableStateFlow(AppearanceSettings()),
    private val appForeground: StateFlow<Boolean> = MutableStateFlow(false),
    private val effectNotices: StateFlow<io.github.currencortex.music.core.media.SoundEffectNotice?> = MutableStateFlow(null),
    private val installUpdate: () -> Unit = {},
    private val pageHidden: StateFlow<Boolean> = MutableStateFlow(false),
    private val musicSettings: StateFlow<io.github.currencortex.music.data.settings.MusicSettings> = MutableStateFlow(io.github.currencortex.music.data.settings.MusicSettings()),
    private val audioLevel: io.github.currencortex.music.core.media.DockAudioLevel? = null) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val visual = if (Build.VERSION.SDK_INT >= 30) context.createDisplayContext(context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY))
        .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null) else context
    private val window = visual.getSystemService(WindowManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val appOps = context.getSystemService(AppOpsManager::class.java)
    private val displays = context.getSystemService(DisplayManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var view: android.widget.FrameLayout? = null
    private var composition: ComposeView? = null
    private var islandTouchView: View? = null
    private var islandTouchParams: WindowManager.LayoutParams? = null
    private var islandTouching = false
    private var islandSize = androidx.compose.ui.unit.IntSize.Zero
    private var islandTop: Int? = null
    private var coverBounds = androidx.compose.ui.geometry.Rect.Zero
    private var systemVisible = true
    private var requestedVisible: Boolean? = null
    private var owner: WindowOwner? = null
    private var params: WindowManager.LayoutParams? = null
    private var closed = false
    private val recognizing get() = RecognitionDesktopSession.attached.value
    private val islandMaximumWidth = androidx.compose.runtime.mutableFloatStateOf(640f)
    private val islandTapRequest = androidx.compose.runtime.mutableIntStateOf(0)
    private val islandCollapsed = MutableStateFlow(false)
    private var collapseTransitioning = false
    private var effectTransitioning = effectNotices.value != null
    private var current = DesktopLyricsSettings()
    private var refreshRate = appearance.value.refreshRate
    private var noticePosted = false
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                CLOSE -> scope.launch { preferences.edit { it.copy(enabled = false) } }
                else -> visibility()
            }
        }
    }
    private val permission = AppOpsManager.OnOpChangedListener { _, pkg -> if (pkg == context.packageName) handler.post { reconcile() } }
    private val display = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = Unit
        override fun onDisplayRemoved(id: Int) { updateWindow() }
        override fun onDisplayChanged(id: Int) { updateWindow() }
    }
    init {
        androidx.core.content.ContextCompat.registerReceiver(context, screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT); addAction(CLOSE)
        }, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        appOps.startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, context.packageName, permission)
        displays.registerDisplayListener(display, handler)
        scope.launch { preferences.ready.await(); combine(preferences.state, settingsVisible) { settings, _ -> settings }
            .collect { current = it; reconcile() } }
        scope.launch { appearance.map { it.refreshRate }.distinctUntilChanged().collect { refreshRate = it; updateWindow() } }
        scope.launch { combine(appForeground, pageHidden) { foreground, hidden -> foreground to hidden }
            .distinctUntilChanged().collect { visibility() } }
        scope.launch { RecognitionDesktopSession.attached.collect { reconcile() } }
        scope.launch { RecognitionDesktopSession.state.collect { if (recognizing) updateIslandTouchWindow() } }
        scope.launch { effectNotices.collectLatest { notice ->
            // A notice may become install-ready without changing its presence. Recheck first,
            // before the input-window delay, so every temporary phase can appear on any page.
            visibility()
            val showing = notice != null && !notice.isActionableIslandNotice()
            effectTransitioning = true
            removeIslandTouchWindow()
            // No input-window resize transactions while the visual capsule morphs.
            if (!showing) { delay(450); effectTransitioning = false; updateIslandTouchWindow() }
        } }
    }
    private fun reconcile() {
        if (closed) return
        if (!current.enabled && !recognizing) { remove(); return }
        if (!Settings.canDrawOverlays(context)) {
            remove(); status.value = DesktopWindowStatus(error = "悬浮窗权限已关闭，请在应用内主动开启")
            scope.launch { preferences.edit { it.copy(enabled = false) } }; return
        }
        if (view == null) add()
        updateWindow(); visibility()
        if (recognizing) notifications.cancel(NOTICE) else notification()
    }
    private fun area(): DesktopSafeArea {
        val margin = (8 * context.resources.displayMetrics.density).toInt()
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = window.maximumWindowMetrics
            val b = metrics.bounds
            val i = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            return DesktopSafeArea(b.left + i.left + margin, b.top + i.top + margin, b.right - i.right - margin, b.bottom - i.bottom - margin)
        }
        val metrics = android.util.DisplayMetrics()
        @Suppress("DEPRECATION") window.defaultDisplay.getRealMetrics(metrics)
        // Older APIs have no WindowMetrics; reserve conservative bars without hidden APIs.
        val bar = (32 * metrics.density).toInt()
        return DesktopSafeArea(margin, bar, metrics.widthPixels - margin, metrics.heightPixels - bar)
    }
    // Island placement uses physical display coordinates, independent of text direction.
    @android.annotation.SuppressLint("RtlHardcoded")
    private fun add() {
        val life = WindowOwner()
        val compose = ComposeView(visual).apply {
            setViewTreeLifecycleOwner(life); setViewTreeSavedStateRegistryOwner(life)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                val config by appearance.collectAsState()
                val appearanceFont = io.github.currencortex.music.ui.theme.rememberAppearanceFont(config.customFont)
                val typography = io.github.currencortex.music.ui.theme.rememberCurrentMusicTypography(
                    fontFamily = appearanceFont.fontFamily,
                    profile = appearanceFont.profile,
                    isDark = true,
                )
                val lyricSettings by musicSettings.collectAsState()
                val lyricFont = io.github.currencortex.music.feature.lyrics.ui.rememberLyricsFont(lyricSettings)
                androidx.compose.runtime.CompositionLocalProvider(
                    io.github.currencortex.music.ui.theme.LocalCustomFont provides appearanceFont.fontFamily,
                    io.github.currencortex.music.ui.theme.LocalCustomTypeface provides appearanceFont.typeface,
                    io.github.currencortex.music.ui.theme.LocalAppearanceFontProfile provides appearanceFont.profile,
                    io.github.currencortex.music.ui.theme.LocalMusicTypography provides typography,
                    io.github.currencortex.music.feature.lyrics.ui.LocalLyricsFont provides lyricFont,
                ) {
                Box(Modifier.musicRefreshRate(config.refreshRate), propagateMinConstraints = false) {
                val inApp by appForeground.collectAsState()
                val collapsed by islandCollapsed.collectAsState()
                DesktopLyricsSurface(lyrics, playback, preferences.state, audioLevel = audioLevel, effectNotices = effectNotices, installUpdate = installUpdate, noticeOnly = inApp,
                maxIslandWidth = { islandMaximumWidth.floatValue },
                islandTapRequest = islandTapRequest.intValue,
                collapsed = collapsed,
                onCollapseTransition = { animating ->
                    collapseTransitioning = animating
                    if (!animating) updateIslandTouchWindow()
                },
                changeSong = changeSong,
                togglePlayback = togglePlayback,
                onCoverBounds = { coverBounds = it },
                onIslandTop = { top -> if (islandTop != top) { islandTop = top; updateIslandTouchWindow() } },
                onIslandModeChanged = { fps -> status.value = status.value.copy(islandFps = fps) }, defaultFpsMode = inApp,
                onIslandSize = { size ->
                    // Only the transparent input target follows the pill; the visual surface stays fixed.
                    islandSize = size
                    if (view != null) {
                        status.value = status.value.copy(contentWidth = size.width, contentHeight = size.height)
                        updateIslandTouchWindow()
                    }
                }) } } }
        }
        val root = object : android.widget.FrameLayout(visual) {
            override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
                super.onLayout(changed, left, top, right, bottom)
                // Near the screen bottom, move content inside the fixed buffer rather
                // than asking WindowManager to move/resize that buffer every frame.
                val target = placement(area(), width, compose.height).y
                val offset = (target - (params?.y ?: target)).coerceIn(0, (height - compose.height).coerceAtLeast(0))
                compose.offsetTopAndBottom(offset - compose.top)
                updateIslandTouchWindow()
            }
            override fun onWindowVisibilityChanged(visibility: Int) {
                super.onWindowVisibilityChanged(visibility)
                val screenHidden = screenHidden()
                handler.post { if (!closed && view === this) {
                    if (visibility == View.VISIBLE) systemVisible = true
                    else if (!screenHidden) systemVisible = false
                    visibility()
                } }
            }
        }.apply {
            setViewTreeLifecycleOwner(life); setViewTreeSavedStateRegistryOwner(life)
            addView(compose, android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.MATCH_PARENT, android.widget.FrameLayout.LayoutParams.WRAP_CONTENT))
        }
        val p = WindowManager.LayoutParams(1, islandSurfaceHeight(safeHeight = area().height),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags(), PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.LEFT; title = "CurrentMusic 桌面歌词"; softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            // DEFAULT cutout mode shoves overlay frames below the bar/cutout, defeating the full-screen island span.
            if (Build.VERSION.SDK_INT >= 30) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        val safe = area()
        val width = minOf((640 * context.resources.displayMetrics.density).toInt(), safe.width)
        val initial = placement(safe, width, p.height)
        p.width = initial.width; p.x = initial.x; p.y = initial.y
        val maximum = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch else .8f
        p.alpha = desktopWindowAlpha(current.displayOpacity, true, maximum)
        owner = life; view = root; composition = compose; params = p
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateWindow() }
        try { window.addView(root, p) }
        catch (failure: RuntimeException) { DiagnosticEvents.failure("DesktopLyrics", "add overlay", failure); remove(); status.value = DesktopWindowStatus(error = "无法显示悬浮歌词，请检查悬浮窗权限"); scope.launch { preferences.edit { it.copy(enabled = false) } } }
    }
    private fun islandSurfaceHeight(safeHeight: Int): Int = desktopIslandSurfaceHeight(
        visual.resources.displayMetrics.density, visual.resources.configuration.fontScale, safeHeight)
    private fun flags() = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
    private fun updateWindow() {
        val v = view ?: return; val p = params ?: return
        if (!Settings.canDrawOverlays(context)) { reconcile(); return }
        val a = area()
        val density = visual.resources.displayMetrics.density
        // Fix both dimensions: a WRAP_CONTENT height can still make SurfaceFlinger
        // stretch the previous buffer while Compose's notice is expanding.
        val desired = 640f
        val requestedWidth = minOf((desired * context.resources.displayMetrics.density).toInt(), a.width)
        val surfaceHeight = islandSurfaceHeight(a.height)
        val placement = placement(a, requestedWidth, surfaceHeight)
        val width = placement.width
        islandMaximumWidth.floatValue = width / density
        val maximum = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch else .8f
        val alpha = desktopWindowAlpha(current.displayOpacity, true, maximum)
        val refreshChanged = applyWindowRefreshRate(p, v.display, refreshRate)
        if (refreshChanged || p.x != placement.x || p.y != placement.y || p.width != width || p.height != surfaceHeight || p.flags != flags() || p.alpha != alpha) {
            p.width = width; p.height = surfaceHeight; p.x = placement.x; p.y = placement.y; p.flags = flags(); p.alpha = alpha
            try { window.updateViewLayout(v, p) } catch (_: RuntimeException) { remove(); return }
        }
        status.value = status.value.copy(attached = true, alpha = p.alpha, width = width, height = v.height, x = p.x, y = p.y, editing = false)
        updateIslandTouchWindow()
    }
    private fun removeIslandTouchWindow() {
        val target = islandTouchView
        islandTouchView = null; islandTouchParams = null
        if (target != null) runCatching { window.removeViewImmediate(target) }
        status.value = status.value.copy(islandTouchable = false)
    }
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun updateIslandTouchWindow() {
        val root = view
        val visualParams = params
        val contentTop = (islandTop ?: 0) + (composition?.top ?: 0)
        if (status.value.contentTop != contentTop) status.value = status.value.copy(contentTop = contentTop)
        if (closed || (effectTransitioning && !recognizing) || root == null || visualParams == null || (!current.enabled && !recognizing) ||
            !status.value.visible || islandTop == null || islandSize.width <= 0 || islandSize.height <= 0) {
            removeIslandTouchWindow(); return
        }
        val bounds = desktopIslandTouchBounds(visualParams.x, visualParams.y, visualParams.width, contentTop,
            islandSize, root.height, if (islandCollapsed.value) 48 else 0, visual.resources.displayMetrics.density)
        val width = bounds.width()
        val height = bounds.height()
        val x = bounds.left
        val y = bounds.top
        val target = islandTouchView
        if (target == null) {
            val input = View(visual).apply {
                setOnClickListener {
                    if (recognizing) RecognitionDesktopService.islandAction(context)
                    else if (effectNotices.value?.action != null) effectNotices.value?.action?.invoke?.invoke()
                    else if (effectNotices.value.isUpdateInstallNotice()) installUpdate()
                    else if (islandCollapsed.value) setIslandCollapsed(false)
                    else if (effectNotices.value == null) islandTapRequest.intValue++
                }
                setOnLongClickListener {
                    if (recognizing) { RecognitionDesktopService.stop(context); true } else false
                }
                var startX = 0f; var startY = 0f; var held = false
                val gestures = GestureDetector(visual, object : GestureDetector.SimpleOnGestureListener() {
                    override fun onDown(e: MotionEvent): Boolean {
                        startX = e.rawX; startY = e.rawY; held = false; return true
                    }
                    override fun onSingleTapUp(e: MotionEvent): Boolean {
                        if (recognizing) {
                            if (e.x > (islandTouchParams?.width ?: width) - 32 * resources.displayMetrics.density) RecognitionDesktopService.stop(context)
                            else performClick()
                            return true
                        }
                        if (effectNotices.value != null) {
                            if (effectNotices.value.isActionableIslandNotice()) performClick()
                            return true
                        }
                        if (islandCollapsed.value) { performClick(); return true }
                        val origin = params ?: return false
                        if (coverBounds.contains(androidx.compose.ui.geometry.Offset(e.rawX - origin.x,
                                e.rawY - origin.y - (composition?.top ?: 0)))) {
                            if (playback.value.song != null && playback.value.canControlPlayback) togglePlayback()
                            return true
                        }
                        return performClick()
                    }
                    override fun onLongPress(e: MotionEvent) { held = true; performLongClick() }
                    override fun onFling(first: MotionEvent?, last: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                        if (recognizing || effectNotices.value != null) return false
                        val threshold = 32 * resources.displayMetrics.density
                        val dy = if (first == null) 0f else last.rawY - first.rawY
                        val dx = if (first == null) 0f else last.rawX - first.rawX
                        when (desktopIslandGesture(dx, dy, threshold, islandCollapsed.value)) {
                            DesktopIslandGesture.COLLAPSE -> setIslandCollapsed(true)
                            DesktopIslandGesture.EXPAND -> setIslandCollapsed(false)
                            else -> return false
                        }
                        held = true
                        return true
                    }
                    override fun onScroll(first: MotionEvent?, last: MotionEvent, dx: Float, dy: Float) = true
                }).apply { setOnDoubleTapListener(null) }
                setOnTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) islandTouching = true
                    // A transient effect result never controls the song or changes the saved display mode.
                    if (!recognizing && effectNotices.value != null && !effectNotices.value.isActionableIslandNotice()) return@setOnTouchListener true
                    gestures.onTouchEvent(event)
                    if (event.actionMasked == MotionEvent.ACTION_UP && !held) {
                        val dx = event.rawX - startX; val dy = event.rawY - startY
                        if (!recognizing && effectNotices.value == null) {
                            when (desktopIslandGesture(dx, dy, 32 * resources.displayMetrics.density, islandCollapsed.value)) {
                                DesktopIslandGesture.COLLAPSE -> setIslandCollapsed(true)
                                DesktopIslandGesture.EXPAND -> setIslandCollapsed(false)
                                DesktopIslandGesture.PREVIOUS -> if (playback.value.song != null && playback.value.canControlPlayback) changeSong(-1)
                                DesktopIslandGesture.NEXT -> if (playback.value.song != null && playback.value.canControlPlayback) changeSong(1)
                                DesktopIslandGesture.NONE -> Unit
                            }
                        }
                    }
                    if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                        islandTouching = false
                        updateIslandTouchWindow()
                    }
                    true
                }
                contentDescription = islandContentDescription()
            }
            val p = WindowManager.LayoutParams(width, height, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                this.x = x; this.y = y; title = "CurrentMusic 灵动岛点击"
                if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = visualParams.layoutInDisplayCutoutMode
            }
            try {
                window.addView(input, p); islandTouchView = input; islandTouchParams = p
                status.value = status.value.copy(islandTouchable = true)
            }
            catch (failure: RuntimeException) { DiagnosticEvents.failure("DesktopLyrics", "add island tap target", failure) }
        } else if (!islandTouching && !collapseTransitioning) islandTouchParams?.let { p ->
            if (p.x != x || p.y != y || p.width != width || p.height != height) {
                p.x = x; p.y = y; p.width = width; p.height = height
                try { window.updateViewLayout(target, p) } catch (_: RuntimeException) { removeIslandTouchWindow() }
            }
        }
        islandTouchView?.contentDescription = if (recognizing) "${io.github.currencortex.music.feature.recognition.recognitionIslandTitle(RecognitionDesktopSession.state.value)}，听歌识曲，点击识别或查看结果，长按关闭"
            else if (effectNotices.value?.action != null) "${effectNotices.value?.message}，点击${effectNotices.value?.action?.label}"
            else if (effectNotices.value.isUpdateInstallNotice()) "CurrentMusic 更新下载完成，点击查看"
            else islandContentDescription()
    }
    private fun setIslandCollapsed(collapsed: Boolean) {
        if (islandCollapsed.value == collapsed) return
        islandCollapsed.value = collapsed
        updateIslandTouchWindow()
    }
    private fun islandContentDescription() = if (islandCollapsed.value) "桌面歌词已收起，点击或下滑展开"
        else "灵动岛：点击封面播放或暂停，点击歌词切换帧率，左右滑动切歌，上滑收起"
    private fun placement(area: DesktopSafeArea, width: Int, height: Int): DesktopPlacement {
        // The pill may cross bar and cutout insets; only the physical bounds keep it on screen.
        val bounds = if (Build.VERSION.SDK_INT >= 30) window.maximumWindowMetrics.bounds else null
        val screen = bounds?.let { DesktopSafeArea(it.left, it.top, it.right, it.bottom) } ?: area
        return desktopIslandPlacement(screen, width, height, current.islandY, (screen.left + screen.right) / 2)
    }
    private fun visibility() {
        val root = view ?: return
        val hardHidden = !power.isInteractive || keyguard.isKeyguardLocked || settingsVisible.value
        val pageConcealed = !recognizing && !desktopIslandContentAllowed(appForeground.value, effectNotices.value)
        val visible = systemVisible && !hardHidden && !pageConcealed
        if (!visible) removeIslandTouchWindow()
        status.value = status.value.copy(visible = visible)
        // Remove the touch window at the start of a fade, before any pixels disappear.
        updateIslandTouchWindow()
        if (hardHidden || !systemVisible) {
            root.animate().cancel(); requestedVisible = visible
            // System-hidden windows keep their own view visible so WindowManager can restore them.
            root.visibility = if (hardHidden || pageConcealed) View.GONE else View.VISIBLE
            root.alpha = 1f; root.scaleX = 1f; root.scaleY = 1f; root.translationY = 0f
            owner?.lifecycleRegistry?.currentState = Lifecycle.State.CREATED
            status.value = status.value.copy(visibilityAnimating = false)
            return
        }
        if (requestedVisible == visible) return
        requestedVisible = visible
        root.animate().cancel()
        root.pivotX = root.width / 2f
        root.pivotY = (composition?.top ?: 0) + (islandTop ?: 0) + islandSize.height / 2f
        if (visible && root.visibility != View.VISIBLE) {
            root.alpha = 0f; root.scaleX = .94f; root.scaleY = .94f
            root.translationY = -4f * visual.resources.displayMetrics.density
        }
        root.visibility = View.VISIBLE
        owner?.lifecycleRegistry?.currentState = Lifecycle.State.STARTED
        status.value = status.value.copy(visibilityAnimating = true)
        root.animate().alpha(if (visible) 1f else 0f)
            .scaleX(if (visible) 1f else .94f).scaleY(if (visible) 1f else .94f)
            .translationY(if (visible) 0f else -4f * visual.resources.displayMetrics.density)
            .setDuration(if (visible) 220L else 180L)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction {
                if (view === root && requestedVisible == visible) {
                    if (!visible && screenHidden()) {
                        root.visibility = View.GONE
                        owner?.lifecycleRegistry?.currentState = Lifecycle.State.CREATED
                    }
                    status.value = status.value.copy(visibilityAnimating = false)
                }
            }.start()
    }
    private fun screenHidden() = !power.isInteractive || keyguard.isKeyguardLocked || settingsVisible.value ||
        (!recognizing && !desktopIslandContentAllowed(appForeground.value, effectNotices.value))
    private fun notification() {
        if (view == null || noticePosted) return
        noticePosted = true
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, "桌面歌词控制", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        fun command(action: String, code: Int) = PendingIntent.getBroadcast(context, code,
            Intent(action).setPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val open = PendingIntent.getActivity(context, 813, settingsIntent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notice = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("桌面歌词")
            .setContentText("点击切换歌词与帧率 · 左右切歌 · 上滑收起 · 点击通知调整高度")
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .addAction(0, "设置", open).addAction(0, "关闭", command(CLOSE, 812)).build()
        try { notifications.notify(NOTICE, notice) } catch (_: SecurityException) { /* The settings page can still disable the overlay. */ }
    }
    private fun remove() {
        removeIslandTouchWindow(); islandSize = androidx.compose.ui.unit.IntSize.Zero; islandTop = null; coverBounds = androidx.compose.ui.geometry.Rect.Zero; islandTapRequest.intValue = 0
        val v = view
        v?.animate()?.cancel()
        view = null; params = null; noticePosted = false; requestedVisible = null
        if (v != null) runCatching { window.removeViewImmediate(v) }
        composition?.disposeComposition(); composition = null; systemVisible = true
        owner?.lifecycleRegistry?.currentState = Lifecycle.State.DESTROYED; owner = null
        notifications.cancel(NOTICE); status.value = DesktopWindowStatus()
    }
    override fun close() {
        if (closed) return
        closed = true; scope.cancel(); remove()
        context.unregisterReceiver(screen); appOps.stopWatchingMode(permission); displays.unregisterDisplayListener(display)
    }
    companion object {
        const val CLOSE = "currentmusic.desktopLyrics.close"
        const val OPEN = "currentmusic.desktopLyrics.settings"
        private const val CHANNEL = "desktop_lyrics"
        private const val NOTICE = 810
        fun settingsIntent(context: Context) = Intent(context, MainActivity::class.java).putExtra(OPEN, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}

private class WindowOwner : LifecycleOwner, SavedStateRegistryOwner {
    val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    private val saved = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
    init { saved.performAttach(); saved.performRestore(null); lifecycleRegistry.currentState = Lifecycle.State.CREATED }
}
