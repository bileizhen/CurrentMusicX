package io.github.currencortex.music.feature.roaming

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.theme.COUITheme

/** The dialog previews choices; the embedded listening page applies them on tap. */
@Composable internal fun PersonalRoamingDialog(container: AppContainer, onDismiss: () -> Unit,
    station: PersonalRoamingController = container.activePersonalRoaming, onBinding: () -> Unit) {
    val state by station.state.collectAsStateWithLifecycle()
    val shortcut = state.shortcut
    PersonalRoamingContent(container, { station.dismissShortcut(shortcut); onDismiss() }, onBinding, station = station)
}

@Composable internal fun PersonalRoamingPage(container: AppContainer, modifier: Modifier = Modifier,
    onPlay: () -> Unit, onBinding: () -> Unit, onDialogActive: (Boolean) -> Unit,
    header: @Composable () -> Unit) {
    PersonalRoamingContent(container, onPlay, onBinding, embedded = true, modifier = modifier,
        onDialogActive = onDialogActive, header = header)
}

@Composable private fun PersonalRoamingContent(container: AppContainer, onDismiss: () -> Unit,
    onBinding: () -> Unit, embedded: Boolean = false, modifier: Modifier = Modifier,
    onDialogActive: (Boolean) -> Unit = {}, header: @Composable () -> Unit = {},
    station: PersonalRoamingController = container.activePersonalRoaming) {
    val state by station.state.collectAsStateWithLifecycle()
    val account by station.sessions.state.collectAsStateWithLifecycle(RoamingSessionState())
    var draftKey by rememberSaveable { mutableStateOf<String?>(null) }
    var submitted by remember { mutableStateOf<String?>(null) }
    var settings by remember { mutableStateOf(false) }
    var preferences by remember { mutableStateOf(false) }
    val draft = if (embedded) null else state.catalog.choices.find { it.key == draftKey }
    val shortcutUnavailable = draft == null && state.shortcut != null && state.pendingChoice == null
    val choice = draft ?: state.pendingChoice ?: state.choice
    val qqMusic = station === container.qqMusicPersonalRoaming
    val kugou = station === container.kugouPersonalRoaming
    val qishui = station === container.qishuiPersonalRoaming
    val bili = station === container.biliPersonalRoaming
    val guessYouLike = qqMusic || kugou || qishui || bili
    val loggedIn = qishui || bili || (account.loggedIn && !account.stale)
    val changed = !state.active || choice.key != state.choice.key
    val selectChoice: (io.github.currencortex.music.data.roaming.RoamingChoice) -> Unit = { selected ->
        if (!embedded) draftKey = selected.key
        else if (state.ready && !state.loading) {
            when {
                !loggedIn -> { onDismiss(); onBinding() }
                state.active && selected.key == state.choice.key && state.error == null -> onDismiss()
                else -> { submitted = selected.key; station.start(selected) }
            }
        }
    }
    val colors = if (embedded) COUITheme.colorScheme else musicDialogColors()
    val bodyHeight = (LocalConfiguration.current.screenHeightDp * .48f).dp
    LaunchedEffect(Unit) { station.loadCatalog() }
    LaunchedEffect(account.revision) { draftKey = null; submitted = null }
    LaunchedEffect(state.shortcut) { draftKey = null }
    LaunchedEffect(state.active, state.choice.key, state.loading, state.error) {
        if (submitted != null && state.active && !state.loading && state.error == null && submitted == state.choice.key) onDismiss()
        state.error?.let(container.errorNotices::show)
    }
    LaunchedEffect(settings) { onDialogActive(settings) }
    DisposableEffect(Unit) { onDispose { onDialogActive(false) } }
    SettingsUiScope {
    if (preferences) QqRoamingPreferenceDialog(container) { preferences = false }
    if (settings) MusicDialog("漫游设置", { settings = false }, footer = {
        MusicDialogButton("返回模式选择", { settings = false }, Modifier.testTag("roaming_settings_done"))
    }) {
        SettingsSwitch("提前补充推荐", state.settings.preload,
            { station.updateSettings(state.settings.copy(preload = it)) }, Modifier.testTag("roaming_preload"))
        SettingsSwitch("记住上次风格并直接播放", state.settings.directPlay,
            { station.updateSettings(state.settings.copy(directPlay = it)) }, Modifier.testTag("roaming_direct_play"))
        Text(if (state.settings.directPlay) "再次点击推荐或漫游入口时，直接按上次选择播放；可在播放器顶部或菜单中切换风格。"
            else "每次打开推荐或漫游入口时，先选择模式或风格。",
            style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
        SettingsSwitch("结束时恢复原队列", state.settings.restoreQueue,
            { station.updateSettings(state.settings.copy(restoreQueue = it)) }, Modifier.testTag("roaming_restore_queue"))
        Text(if (state.settings.restoreQueue) "结束后恢复之前的队列与进度，保持暂停。" else "结束后保留当前歌曲与队列。",
            style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
    }
    val footer: @Composable () -> Unit = {
        val primary: @Composable (Modifier) -> Unit = { modifier ->
        MusicDialogButton(if (!loggedIn) when {
            qqMusic -> "登录 QQ 音乐"
            kugou -> "登录酷狗音乐"
            bili -> "登录哔哩哔哩"
            qishui -> "登录汽水音乐"
            else -> "登录网易云"
        } else if (shortcutUnavailable && state.catalogLoading) "正在加载目标场景…"
            else if (shortcutUnavailable) "目标场景暂不可用"
            else if (state.loading) "正在寻找推荐…"
            else if (changed) if (state.active) "切换到${choice.title}" else if (guessYouLike) "播放推荐歌曲" else "开始漫游"
            else if (state.error != null) "重试推荐" else "继续聆听",
            onClick = {
                when {
                    !loggedIn -> { onDismiss(); onBinding() }
                    changed -> { submitted = choice.key; station.start(choice) }
                    state.error != null -> { submitted = choice.key; station.retry() }
                    else -> onDismiss()
                }
            }, modifier.testTag(if (loggedIn) "roaming_start" else "roaming_login"),
            enabled = state.ready && !state.loading && (!loggedIn || !shortcutUnavailable), cornerRadius = 14.dp,
            colors = ButtonDefaults.textButtonColors(color = colors.primary, textColor = colors.labelOnColor))
        }
        if (state.active) MusicDialogActions {
            MusicDialogButton("结束漫游", { station.stop(); onDismiss() },
                Modifier.weight(1f).testTag("roaming_stop"), cornerRadius = 14.dp,
                colors = ButtonDefaults.textButtonColors(textColor = colors.error))
            primary(Modifier.weight(1f))
        } else primary(Modifier.fillMaxWidth())
    }
    val body: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (guessYouLike) "猜你喜欢" else "私人漫游", Modifier.weight(1f).testTag("music_dialog_title"),
                style = MusicTheme.typography.dialogTitle, color = colors.labelPrimary)
            if (qqMusic) MusicTextAction("音乐偏好", { preferences = true }, Modifier.testTag("qq_music_preferences"))
            MusicTextAction("设置", { settings = true }, Modifier.testTag("roaming_settings"))
        }
        Column(Modifier.fillMaxWidth().then(if (embedded) Modifier else
            Modifier.heightIn(max = bodyHeight).verticalScroll(rememberScrollState()))
            .testTag("roaming_choices"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsGroup {
                state.catalog.modes.forEachIndexed { index, mode ->
                    SettingsChoiceRow(mode.title, !shortcutUnavailable && choice.key == mode.key, { selectChoice(mode) },
                        Modifier.testTag("roaming_mode_${mode.code}"), summary = mode.subtitle,
                        enabled = state.ready && !state.loading)
                    if (index < state.catalog.modes.lastIndex) SettingsDivider()
                }
            }
            if (state.catalog.scenes.isNotEmpty()) Text(if (guessYouLike) "音乐风格与生活场景" else "场景模式",
                Modifier.padding(top = MusicTypographySpacing.InnerGapLoose, bottom = MusicTypographySpacing.InnerGapDefault),
                style = MusicTheme.typography.actionLink, color = colors.labelSecondaryVariant)
            state.catalog.scenes.chunked(4).forEach { group ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    group.forEach { scene ->
                        val selected = !shortcutUnavailable && choice.key == scene.key
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                            .background(if (selected) colors.primary.copy(alpha = .1f) else Color.Transparent)
                            .selectable(selected, enabled = state.ready && !state.loading, role = Role.RadioButton,
                                onClick = { selectChoice(scene) }).testTag("roaming_scene_${scene.code}")
                            .padding(horizontal = 2.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (scene.icon.isNotBlank()) AsyncImage(scene.icon, null, Modifier.size(24.dp),
                                colorFilter = ColorFilter.tint(if (selected) colors.primary else colors.labelSecondaryVariant))
                            else Icon(MusicIcons.Headphones, null, Modifier.size(24.dp), tint = colors.labelSecondaryVariant)
                            Text(scene.title, style = MusicTheme.typography.chipLabel, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (selected) colors.primary else colors.labelPrimary)
                        }
                    }
                    repeat(4 - group.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            if (state.catalogLoading) Text("正在刷新场景…", style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
            if (state.catalogError != null) MusicTextAction("重新加载场景", station::loadCatalog, Modifier.testTag("roaming_reload_catalog"))
        }
    }
    if (embedded) Column(modifier.verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)) {
        header()
        SettingsGroup { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            body()
            footer()
        } }
    } else if (!settings) MusicDialog(null, onDismiss, footer = { footer() }) { body() }

    }
}
