package io.github.currencortex.music.feature.recognition

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.os.Build
import android.media.projection.MediaProjectionManager
import android.media.projection.MediaProjectionConfig
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable fun MusicRecognitionScreen(onBack: () -> Unit, play: (List<Song>, Int) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current
    val controller = remember {
        val encoder = NeteaseFingerprint(context)
        val aacEncoder = RecognitionAacEncoder()
        val repository = NeteaseRecognitionRepository()
        RecognitionController(scope, MicrophoneRecorder(), encoder::encode, repository::recognize,
            recognizeInSession = repository::recognize, recognizeLyrics = { samples, session ->
                val audio = aacEncoder.encode(samples)
                try { repository.recognizeLyrics(audio, session) } finally { audio.fill(0) }
            })
    }
    val localState by controller.state.collectAsStateWithLifecycle()
    val desktopState by RecognitionDesktopSession.state.collectAsStateWithLifecycle()
    val desktopAttached by RecognitionDesktopSession.attached.collectAsStateWithLifecycle()
    val serviceRunning by RecognitionDesktopSession.running.collectAsStateWithLifecycle()
    val state = if (serviceRunning || (localState.phase == RecognitionPhase.IDLE && desktopState.phase != RecognitionPhase.IDLE)) desktopState else localState
    val historyStore = remember { RecognitionHistory(context) }
    var history by remember { mutableStateOf(historyStore.read()) }
    var showingHistory by remember { mutableStateOf(false) }
    var permissionMessage by remember { mutableStateOf<String?>(null) }
    var pendingRecord by remember { mutableStateOf(false) }
    var pendingDesktop by remember { mutableStateOf(false) }
    var desktopStarting by remember { mutableStateOf(false) }
    var source by rememberSaveable { mutableStateOf(if (Build.VERSION.SDK_INT >= 29) RecognitionAudioSource.SYSTEM else RecognitionAudioSource.MICROPHONE) }
    var pendingProjection by remember { mutableStateOf<Intent?>(null) }
    var useProjection by rememberSaveable { mutableStateOf(false) }
    fun launchService(consent: Intent?, desktop: Boolean, systemMix: Boolean = false) {
        desktopStarting = desktop
        scope.launch {
            try {
                // Finish the previous source before starting a new foreground-service type.
                RecognitionDesktopService.stop(context)
                check(withTimeoutOrNull(2_000) { RecognitionDesktopSession.running.first { !it } } != null)
                if (!lifecycle.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
                controller.reset()
                RecognitionDesktopSession.clearResult()
                if (consent != null) RecognitionDesktopService.startSystem(context, consent, desktop)
                else if (systemMix) RecognitionDesktopService.startSystemMix(context, desktop)
                else RecognitionDesktopService.start(context)
                if (desktop) {
                    val ready = withTimeoutOrNull(4_000) { RecognitionDesktopSession.attached.first { it } } == true
                    if (ready && lifecycle.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
                        context.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    else if (!ready) permissionMessage = "桌面识曲启动失败，请检查权限后重试"
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { permissionMessage = "暂时无法开始识曲，请重新授权后重试" }
            finally { desktopStarting = false }
        }
    }
    fun startSystem() {
        if (!lifecycle.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        val consent = pendingProjection ?: return
        pendingProjection = null
        pendingRecord = false
        val desktop = pendingDesktop
        pendingDesktop = false
        launchService(consent, desktop)
    }
    val projectionConsent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            pendingProjection = result.data
            startSystem()
        } else {
            pendingDesktop = false
            permissionMessage = "已取消系统音频授权，可重新开始或切换麦克风"
        }
    }
    fun startChosen() {
        pendingRecord = false
        permissionMessage = null
        if (source == RecognitionAudioSource.SYSTEM) {
            if (!useProjection) {
                val desktop = pendingDesktop
                pendingDesktop = false
                launchService(null, desktop, systemMix = true)
                return
            }
            RecognitionDesktopService.stop(context)
            val manager = context.getSystemService(MediaProjectionManager::class.java)
            val consent = if (Build.VERSION.SDK_INT >= 34) manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                else manager.createScreenCaptureIntent()
            projectionConsent.launch(consent)
            return
        }
        if (pendingDesktop) {
            pendingDesktop = false
            if (!lifecycle.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
            launchService(null, desktop = true)
        } else {
            RecognitionDesktopService.stop(context)
            RecognitionDesktopSession.clearResult()
            controller.start()
        }
    }
    BackHandler(showingHistory) { showingHistory = false }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        pendingRecord = granted && lifecycle.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        if (granted && lifecycle.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            startChosen()
        } else if (!granted) permissionMessage = "需要录音权限才能识曲，可在系统设置中开启"
    }
    DisposableEffect(controller, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                controller.cancel()
                if (RecognitionDesktopSession.running.value && !RecognitionDesktopSession.attached.value) RecognitionDesktopService.stop(context)
            }
            if (event == Lifecycle.Event.ON_RESUME && pendingRecord) {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startChosen()
            }
            if (event == Lifecycle.Event.ON_RESUME) history = historyStore.read()
            if (event == Lifecycle.Event.ON_RESUME && pendingProjection != null) startSystem()
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose {
            lifecycle.lifecycle.removeObserver(observer); pendingRecord = false; pendingProjection = null; controller.cancel()
            if (RecognitionDesktopSession.running.value && !RecognitionDesktopSession.attached.value) RecognitionDesktopService.stop(context)
        }
    }
    LaunchedEffect(state.phase, state.songs) {
        if (localState.phase == RecognitionPhase.MATCHED && localState.songs.isNotEmpty())
            history = withContext(Dispatchers.IO) { historyStore.add(localState.songs.first()) }
    }
    fun begin(desktop: Boolean = false) {
        if (desktopStarting || state.busy) return
        permissionMessage = null
        pendingDesktop = desktop
        if (desktop && !Settings.canDrawOverlays(context)) {
            pendingDesktop = false
            permissionMessage = "开启悬浮窗权限后，点击桌面灵动岛识曲"
            context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
            return
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startChosen()
        else permission.launch(Manifest.permission.RECORD_AUDIO)
    }
    val colors = COUITheme.colorScheme
    val bottom = LocalMusicBottomInset.current
    MusicSubpage(if (showingHistory) "识别记录" else "听歌识曲", "music_recognition",
        onBack = { if (showingHistory) showingHistory = false else { controller.cancel(); onBack() } },
        backTag = "recognition_back", toolbarTag = "recognition_header", actions = {
            if (showingHistory) GlassActionButton("清空", { historyStore.clear(); history = emptyList() },
                Modifier.testTag("recognition_clear_history"), fillWidth = false, minHeight = 36.dp)
            else GlassIconButton({ controller.cancel(); showingHistory = true }, "识别记录", Modifier.testTag("recognition_history")) {
                Icon(MusicIcons.Update, null)
            }
        }) { topInset ->
        if (showingHistory) {
            SpringLazyColumn(Modifier.fillMaxSize().testTag("recognition_history_list"),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = topInset + 8.dp, bottom = bottom + 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (history.isEmpty()) item { Text("还没有识别记录，听见喜欢的音乐就来试试", Modifier.padding(vertical = 30.dp),
                    color = colors.labelSecondaryVariant, style = MusicTheme.typography.bodySecondary) }
                itemsIndexed(history, key = { _, item -> item.song.id }) { index, entry ->
                    RecognitionSongCard(entry.song, DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(entry.recognizedAt)),
                        "recognition_history_song_$index", tabularSubtitle = true) { play(history.map { it.song }, index) }
                }
            }
        } else {
            MusicRecognitionContent(state, permissionMessage, bottom,
                onAction = { when (state.phase) {
                    RecognitionPhase.RECORDING -> if (serviceRunning) RecognitionDesktopService.finish(context) else controller.finishRecording()
                    RecognitionPhase.RECOGNIZING -> if (serviceRunning) RecognitionDesktopService.stop(context) else controller.cancel()
                    else -> begin()
                } }, onSettings = {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                }, onPlay = play, onDesktop = { begin(desktop = true) }, desktopStarting = desktopStarting,
                source = source, onSource = { if (!state.busy) source = it }, useProjection = useProjection,
                onProjectionMode = { if (!state.busy) useProjection = !useProjection }, topInset = topInset)
        }
    }
}

@Composable internal fun MusicRecognitionContent(state: RecognitionState, permissionMessage: String?, bottom: androidx.compose.ui.unit.Dp,
    onAction: () -> Unit, onSettings: () -> Unit, onPlay: (List<Song>, Int) -> Unit,
    onDesktop: (() -> Unit)? = null, desktopStarting: Boolean = false,
    source: RecognitionAudioSource = RecognitionAudioSource.MICROPHONE, onSource: ((RecognitionAudioSource) -> Unit)? = null,
    useProjection: Boolean = false, onProjectionMode: (() -> Unit)? = null, topInset: androidx.compose.ui.unit.Dp = 0.dp) {
    val colors = COUITheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Center the listening group in the usable area above the floating player, rather than
        // anchoring a fixed-height stack to the top of a full-screen scene.
        val usableHeight = (maxHeight - topInset - bottom - 24.dp).coerceAtLeast(0.dp)
        val orbSize = minOf(maxWidth - 44.dp,
            if (state.songs.isEmpty()) (usableHeight * .48f).coerceIn(190.dp, 300.dp)
            else (usableHeight * .34f).coerceIn(160.dp, 220.dp))
        val topSpace = if (state.songs.isEmpty() && permissionMessage == null)
            ((usableHeight - orbSize - 238.dp) / 2).coerceIn(12.dp, 64.dp) else 12.dp
        SpringLazyColumn(Modifier.fillMaxSize().padding(bottom = bottom + 12.dp).testTag("recognition_content"), horizontalAlignment = Alignment.CenterHorizontally,
            contentPadding = PaddingValues(start = 22.dp, end = 22.dp, top = topInset + topSpace, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            item {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapLoose)) {
                    Text("让好音乐，有名有姓", style = MusicTheme.typography.pageTitle, color = colors.labelPrimary, textAlign = TextAlign.Center)
                    Text(if (source == RecognitionAudioSource.SYSTEM) "识别手机里正在播放的音乐" else "靠近音源，听一小段就好",
                        style = MusicTheme.typography.bodySecondary, color = colors.labelSecondaryVariant, textAlign = TextAlign.Center)
                    if (onSource != null) Row(Modifier.clip(RoundedCornerShape(20.dp)).background(colors.cardBackground).padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        (if (Build.VERSION.SDK_INT >= 29) RecognitionAudioSource.entries else listOf(RecognitionAudioSource.MICROPHONE)).forEach { option ->
                            Text(if (option == RecognitionAudioSource.SYSTEM) "系统音频" else "麦克风",
                                Modifier.clip(RoundedCornerShape(16.dp)).background(if (source == option) colors.primary.copy(alpha = .12f) else androidx.compose.ui.graphics.Color.Transparent)
                                    .clickable(enabled = !state.busy, role = Role.Button) { onSource(option) }
                                    .padding(horizontal = 16.dp, vertical = 8.dp).testTag("recognition_source_${option.name}"),
                                color = if (source == option) colors.primary else colors.labelSecondaryVariant,
                                style = MusicTheme.typography.actionLink)
                        }
                    }
                    if (source == RecognitionAudioSource.SYSTEM && onProjectionMode != null) Text(
                        if (useProjection) "录制授权方式 · 切换为系统混音" else "系统混音不可用？切换录制授权方式",
                        Modifier.clickable(enabled = !state.busy, role = Role.Button, onClick = onProjectionMode)
                            .padding(horizontal = 10.dp, vertical = 6.dp).testTag("recognition_capture_mode"),
                        style = MusicTheme.typography.chipLabel, color = colors.primary)
                }
            }
            item {
                RecognitionOrb(state, orbSize, onAction)
            }
            item {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapLoose)) {
                    Text(when (state.phase) {
                        RecognitionPhase.RECORDING -> "正在聆听 · ${MusicTextFormat.valueWithUnit(state.seconds, "秒")}"
                        RecognitionPhase.RECOGNIZING -> "正在识别音乐…"
                        RecognitionPhase.MATCHED -> "找到这首歌了"
                        RecognitionPhase.NO_MATCH -> "再听一次试试"
                        RecognitionPhase.ERROR -> "这次没能完成识别"
                        else -> "点击开始听歌识曲"
                    }, Modifier.testTag("recognition_status"),
                        style = MusicTheme.typography.dialogTitle.copy(fontFeatureSettings = "tnum, lnum, kern"),
                        color = colors.labelPrimary, textAlign = TextAlign.Center)
                    Text(when (state.phase) {
                        RecognitionPhase.RECORDING -> if (state.round == 0) "边听边识别，最快 ${MusicTextFormat.valueWithUnit(2, "秒")}，最长 ${MusicTextFormat.valueWithUnit(15, "秒")}" else "正在第 ${state.round} 次匹配 · 点击结束聆听"
                        RecognitionPhase.RECOGNIZING -> (if (state.step == RecognitionStep.MATCH) "正在匹配歌曲" else "正在分析声音") + " · 点击可取消"
                        RecognitionPhase.MATCHED -> "点击歌曲即可播放，也可继续识别"
                        else -> state.message ?: "支持识别正在播放的歌曲原声"
                    }, style = MusicTheme.typography.bodyCompact.copy(fontFeatureSettings = "tnum, lnum, kern"),
                        color = colors.labelSecondaryVariant, textAlign = TextAlign.Center)
                    permissionMessage?.let {
                        Text(it, Modifier.testTag("recognition_permission_message"), color = colors.error,
                            style = MusicTheme.typography.bodyCompact, textAlign = TextAlign.Center)
                        Text("去设置", Modifier.clickable(role = Role.Button, onClick = onSettings).padding(10.dp),
                            color = colors.primary, style = MusicTheme.typography.buttonSecondary)
                    }
                }
            }
            itemsIndexed(state.songs, key = { _, song -> song.id }) { index, song ->
                RecognitionSongCard(song, if (index == 0) "网易云识别结果" else "你也许在听", "recognition_result_$index") { onPlay(state.songs, index) }
            }
            item {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                if (onDesktop != null) Text(if (desktopStarting) "正在开启桌面识曲…" else "桌面灵动岛识曲  ↗",
                    Modifier.clip(RoundedCornerShape(20.dp)).background(colors.primary.copy(alpha = .08f))
                        .clickable(enabled = !state.busy && !desktopStarting, role = Role.Button, onClick = onDesktop)
                        .padding(horizontal = 18.dp, vertical = 12.dp).testTag("recognition_desktop"),
                    color = colors.primary.copy(alpha = if (state.busy) .45f else 1f), style = MusicTheme.typography.buttonSecondary)
                Text((if (source == RecognitionAudioSource.SYSTEM) {
                    if (useProjection) "需系统录制/投射授权，仅采集声音，不录制画面\n部分应用不允许采集，可切换麦克风\n"
                    else "读取系统正在播放的音乐，不使用麦克风\n设备不支持时可切换录制授权方式\n"
                } else "识别时使用麦克风\n") +
                    "向网易云发送音频指纹；未命中时发送前 ${MusicTextFormat.valueWithUnit(10, "秒")}音频辅助识别歌词\n本机仅保存歌曲记录，普通模式离页即停，桌面模式关闭或锁屏即停",
                    Modifier.fillMaxWidth().widthIn(max = MusicTypographySpacing.ProseMaxWidth)
                        .padding(horizontal = 8.dp, vertical = 10.dp).testTag("recognition_disclosure"),
                    style = MusicTheme.typography.wideHeaderMeta, color = colors.labelTertiary, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable private fun RecognitionOrb(state: RecognitionState, diameter: androidx.compose.ui.unit.Dp, onAction: () -> Unit) {
    val colors = COUITheme.colorScheme
    val active = state.busy
    val pulse = if (active) {
        val transition = rememberInfiniteTransition(label = "recognition")
        transition.animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "ripple").value
    } else 0f
    Box(Modifier.fillMaxWidth().height(diameter), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(diameter)) {
            val radius = size.minDimension / 2
            drawCircle(colors.primary.copy(alpha = .035f), radius)
            drawCircle(colors.primary.copy(alpha = .055f), radius * .79f)
            drawCircle(colors.primary.copy(alpha = .09f), radius * (.57f + state.level * .05f))
            if (active) drawCircle(colors.primary.copy(alpha = (1 - pulse) * .12f), radius * (.54f + pulse * .46f))
        }
        Box(Modifier.size(diameter * .486f).clip(CircleShape).background(colors.primary)
            .clickable(role = Role.Button, onClick = onAction).testTag("recognition_action"), contentAlignment = Alignment.Center) {
            Icon(if (state.phase == RecognitionPhase.RECORDING) MusicIcons.Stop else if (state.phase == RecognitionPhase.RECOGNIZING) MusicIcons.Close else MusicIcons.Microphone,
                when (state.phase) { RecognitionPhase.RECORDING -> "停止录音并识别"; RecognitionPhase.RECOGNIZING -> "取消识别"; else -> "开始听歌识曲" },
                Modifier.size(diameter * .2f), tint = colors.labelOnColor)
        }
    }
}

@Composable private fun RecognitionSongCard(song: Song, subtitle: String, tag: String, tabularSubtitle: Boolean = false, onPlay: () -> Unit) {
    val colors = COUITheme.colorScheme
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.cardBackground)
        .clickable(role = Role.Button, onClick = onPlay).testTag(tag).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        MusicCover(song.cover, Modifier.size(62.dp), cornerRadius = 14.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
            Text(subtitle,
                style = if (tabularSubtitle) MusicTheme.typography.numericTimer else MusicTheme.typography.navLabel,
                color = colors.primary)
            Text(song.name, style = MusicTheme.typography.subsectionTitle, color = colors.labelPrimary,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(song.artists, style = MusicTheme.typography.trackSubtitle, maxLines = 1,
                overflow = TextOverflow.Ellipsis, color = colors.labelSecondaryVariant)
        }
        Icon(MusicIcons.Play, "播放", Modifier.size(24.dp), tint = colors.labelPrimary)
    }
}

@Composable private fun RecognitionIconButton(description: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tag: String, onClick: () -> Unit) {
    Box(Modifier.size(42.dp).clip(CircleShape).background(COUITheme.colorScheme.cardBackground)
        .clickable(role = Role.Button, onClick = onClick).testTag(tag), contentAlignment = Alignment.Center) {
        Icon(icon, description, Modifier.size(22.dp))
    }
}
