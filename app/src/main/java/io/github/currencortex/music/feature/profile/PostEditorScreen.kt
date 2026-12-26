package io.github.currencortex.music.feature.profile

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.data.profile.PostAttachment
import io.github.currencortex.music.data.profile.POST_CONTENT_LIMIT
import io.github.currencortex.music.data.profile.POST_TITLE_LIMIT
import io.github.currencortex.music.data.profile.postCharacterCount
import io.github.currencortex.music.data.profile.validPostTitle
import io.github.currencortex.music.data.song.NeteaseSongActionsRepository
import io.github.currencortex.music.feature.update.MarkdownText
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.effect.LocalPanelMaterialBlur
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable internal fun PostEditorScreen(vm: PostsViewModel, state: PostsState) {
    var text by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(state.draft.content, TextRange(state.draft.content.length)))
    }
    var preview by rememberSaveable { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    val requester = remember { FocusRequester() }
    val songFlow = remember(vm) { vm.container.playerController.state.map { it.song }.distinctUntilChanged() }
    val song by songFlow.collectAsStateWithLifecycle(initialValue = null)
    val current = song?.let { s -> NeteaseSongActionsRepository.songId(s)?.let { PostAttachment("song", it, s.name, s.artists, s.cover) } }
    val colors = COUITheme.colorScheme
    val appDensity = LocalDensity.current
    fun close() { if (!state.busy) { if (state.picker) vm.picker(false) else vm.editor(false) } }
    Dialog(::close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
        dismissOnBackPress = !state.busy, dismissOnClickOutside = false)) {
        CompositionLocalProvider(
            LocalGlassBackdrop provides null,
            LocalPanelMaterialBlur provides null,
            LocalMusicBottomInset provides 0.dp,
            LocalDensity provides appDensity,
        ) {
            val focus = LocalFocusManager.current
            MusicSubpage(if (state.picker) "添加音乐" else "发布动态", "post_editor", onBack = ::close,
                backTag = "post_editor_close", modifier = Modifier.background(colors.background).imePadding(), actions = {
                    if (state.picker) GlassActionButton("完成", { vm.picker(false) }, Modifier.testTag("post_picker_done"),
                        primary = true, fillWidth = false)
                    else GlassActionButton(if (state.busy) "发布中" else "发布", { focus.clearFocus(); vm.publish() },
                        Modifier.testTag("post_publish"), primary = true, fillWidth = false,
                        enabled = !state.busy && state.draft.canPublish)
                }) { topInset ->
                Column(Modifier.fillMaxSize().padding(top = topInset)) {
                    if (state.picker) {
                        PostAttachmentPicker(vm, state, current, Modifier.weight(1f))
                    } else {
                        SettingsSegmentedControl(listOf("编辑", "预览"), if (preview) 1 else 0, {
                            focus.clearFocus(); preview = it == 1
                        }, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), tag = "post_editor_mode", enabled = !state.busy)
                        SpringLazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("post_editor_content"),
                            contentPadding = musicScrollPadding(PaddingValues(16.dp)), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            if (!state.draft.isEmpty) item(key = "draft") {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(if (state.draftRestored) "已恢复此设备上的草稿" else "草稿保留在此设备",
                                        Modifier.weight(1f), style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                                    MusicTextAction("丢弃草稿", { discard = true }, enabled = !state.busy)
                                }
                            }
                            if (!preview || state.draft.title.isNotBlank()) item(key = "title") {
                                SettingsGroup {
                                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                                        if (preview) {
                                            Text(state.draft.title.trim(), style = COUITheme.textStyles.headlineM)
                                        } else {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text("标题（选填）", Modifier.weight(1f), style = MusicTheme.typography.preferenceTitle)
                                                val title = state.draft.title
                                                Text("${title.codePointCount(0, title.length)}/$POST_TITLE_LIMIT",
                                                    style = MusicTheme.typography.numericCounter,
                                                    color = colors.labelSecondaryVariant)
                                            }
                                            BasicTextField(state.draft.title, { value ->
                                                if (value.validPostTitle())
                                                    vm.draftTitle(value)
                                            }, Modifier.fillMaxWidth().semantics { contentDescription = "帖子标题" }.testTag("post_title"),
                                                singleLine = true, enabled = !state.busy,
                                                textStyle = MusicTheme.typography.sectionTitle.copy(color = colors.labelPrimary),
                                                cursorBrush = SolidColor(colors.primary), decorationBox = { input ->
                                                    Box { if (state.draft.title.isEmpty()) Text("添加标题", style = MusicTheme.typography.sectionTitle, color = colors.labelSecondaryVariant); input() }
                                                })
                                        }
                                    }
                                }
                            }
                            item(key = "content") {
                                SettingsGroup {
                                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Text(if (preview) "正文预览" else "写下此刻", Modifier.weight(1f),
                                            style = MusicTheme.typography.trackTitle)
                                        Text("${text.text.postCharacterCount()}/$POST_CONTENT_LIMIT",
                                            style = MusicTheme.typography.numericCounter,
                                            color = colors.labelSecondaryVariant)
                                    }
                                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp).heightIn(min = 176.dp)) {
                                        if (preview) {
                                            if (text.text.isBlank()) Text("还没有内容", style = MusicTheme.typography.bodySecondary, color = colors.labelSecondaryVariant)
                                            else MarkdownText(text.text, Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth).testTag("post_preview"), compact = true, allowImages = false)
                                        } else BasicTextField(text, {
                                            if (it.text.codePointCount(0, it.text.length) <= POST_CONTENT_LIMIT) {
                                                text = it
                                                vm.draft(it.text)
                                            }
                                        },
                                            Modifier.fillMaxWidth().widthIn(max = MusicTypographySpacing.ProseMaxWidth).heightIn(min = 176.dp).focusRequester(requester)
                                                .semantics { contentDescription = "帖子正文" }.testTag("post_draft"), enabled = !state.busy,
                                            textStyle = MusicTheme.typography.bodyReading.copy(color = colors.labelPrimary),
                                            cursorBrush = SolidColor(colors.primary), decorationBox = { input ->
                                                Box { if (text.text.isEmpty()) Text("最近在听什么？", style = MusicTheme.typography.bodyReading,
                                                    color = colors.labelSecondaryVariant); input() }
                                            })
                                    }
                                    if (!preview) {
                                        SettingsDivider()
                                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(8.dp),
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            PostMarkdownTool.entries.forEach { tool ->
                                                GlassIconButton({
                                                    val edited = applyPostMarkdown(text, tool)
                                                    if (edited.text.codePointCount(0, edited.text.length) <= POST_CONTENT_LIMIT) {
                                                        text = edited
                                                        vm.draft(edited.text)
                                                        requester.requestFocus()
                                                    }
                                                },
                                                    tool.label, Modifier.testTag("post_tool_${tool.name.lowercase()}"), enabled = !state.busy, surface = false) {
                                                    Text(tool.glyph, style = MusicTheme.typography.subsectionTitle, color = colors.labelPrimary)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            item(key = "attachments") {
                                Column(verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.SectionGapBelow)) {
                                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text("分享音乐", Modifier.weight(1f), style = MusicTheme.typography.sectionTitle)
                                        Text("${state.draft.attachments.size}/5", Modifier.testTag("post_attachment_count"),
                                            style = MusicTheme.typography.numericCounter, color = colors.labelSecondaryVariant)
                                    }
                                    SettingsGroup {
                                        state.draft.attachments.forEach { card ->
                                            PostAttachmentTile(card, Modifier.padding(horizontal = 12.dp).padding(top = 12.dp)) {
                                                GlassIconButton({ vm.removeAttachment(card) }, "移除${card.name}",
                                                    Modifier.testTag("post_remove_${card.type}_${card.id}"), enabled = !state.busy, surface = false) {
                                                    Icon(MusicIcons.Close, null, Modifier.size(18.dp))
                                                }
                                            }
                                        }
                                        SettingsPreference("添加音乐", if (state.draft.attachments.isEmpty()) "单曲、专辑、歌手或歌单" else "还可添加 ${MusicTextFormat.valueWithUnit(5 - state.draft.attachments.size, "项")}",
                                            Modifier.testTag("post_add_attachment"), enabled = !state.busy && state.draft.attachments.size < 5,
                                            onClick = { focus.clearFocus(); vm.picker(true) },
                                            leading = { Icon(MusicIcons.Add, null, Modifier.size(22.dp), tint = colors.primary) },
                                            trailing = { Icon(MusicIcons.Forward, null, Modifier.size(16.dp), tint = colors.labelSecondaryVariant) })
                                        if (state.draft.attachments.isEmpty() && current != null) {
                                            SettingsDivider(50.dp)
                                            SettingsPreference("附带当前歌曲", current.name, Modifier.testTag("post_attach_current"),
                                                enabled = !state.busy, onClick = { vm.attach(current) },
                                                leading = { MusicCover(current.pic, Modifier.size(32.dp).clip(RoundedCornerShape(8.dp))) })
                                        }
                                    }
                                }
                            }
                        }
                        state.message?.let { SettingsHint(it, Modifier.testTag("post_editor_message"), error = true) }
                    }
                }
            }
        }
    }
    if (discard) MusicDialog("丢弃草稿？", { discard = false }) {
        Text("将清除这篇草稿的标题、正文和音乐附件。", style = MusicTheme.typography.bodySecondary, color = colors.labelSecondaryVariant)
        MusicDialogButton("丢弃", { discard = false; vm.discardDraft() })
    }
}

@Composable private fun PostAttachmentPicker(vm: PostsViewModel, state: PostsState, current: PostAttachment?, modifier: Modifier) {
    val focus = LocalFocusManager.current
    val types = listOf("song", "album", "artist", "playlist")
    Column(modifier.fillMaxWidth()) {
        SettingsSegmentedControl(listOf("单曲", "专辑", "歌手", "歌单"), types.indexOf(state.attachmentType),
            { vm.attachmentType(types[it]) }, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), tag = "post_attachment_type")
        MusicSearchBar(state.attachmentQuery, { focus.clearFocus(); vm.searchAttachments() },
            Modifier.fillMaxWidth().padding(16.dp), onInput = vm::attachmentQuery,
            placeholder = "搜索${postAttachmentLabel(state.attachmentType)}", inputTag = "post_attachment_query",
            submitTag = "post_attachment_search", onCancel = { vm.attachmentQuery("") })
        Text(MusicTextFormat.joinMetadata("已添加 ${state.draft.attachments.size}/5", "点击条目添加或移除"),
            Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            style = MusicTheme.typography.numericCounter, color = COUITheme.colorScheme.labelSecondaryVariant)
        LazyColumn(Modifier.weight(1f).testTag("post_attachment_results"), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!state.attachmentSearched && current != null) item {
                Text("正在播放", style = MusicTheme.typography.actionLink, color = COUITheme.colorScheme.labelSecondaryVariant)
            }
            if (!state.attachmentSearched && current != null) item { AttachmentChoice(current, state, vm) }
            if (!state.attachmentSearched) item { Text("输入关键词，搜索想分享的音乐内容。", style = MusicTheme.typography.bodyCompact,
                color = COUITheme.colorScheme.labelSecondaryVariant) }
            items(state.attachmentResults, key = { "${it.type}:${it.id}" }) { AttachmentChoice(it, state, vm) }
            if (state.attachmentLoading) item { LoadingTextList(3, leading = true) }
            if (state.attachmentSearched && !state.attachmentLoading && state.attachmentError == null && state.attachmentResults.isEmpty()) item {
                Text("没有找到相关内容，换个关键词试试。", Modifier.padding(vertical = 20.dp),
                    style = MusicTheme.typography.bodySecondary, color = COUITheme.colorScheme.labelSecondaryVariant)
            }
            state.attachmentError?.let { error -> item {
                Text(error, style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.error)
                MusicTextAction("重试", vm::retryAttachments, Modifier.testTag("post_attachment_retry"))
            } }
            if (state.attachmentMore && !state.attachmentLoading && state.attachmentError == null) item {
                MusicTextAction("加载更多", { vm.searchAttachments(true) }, Modifier.testTag("post_attachment_more"))
            }
        }
        state.message?.let { Text(it, Modifier.padding(horizontal = 20.dp), style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.primary) }
    }
}

@Composable private fun AttachmentChoice(card: PostAttachment, state: PostsState, vm: PostsViewModel) {
    val selected = state.draft.attachments.any { it.type == card.type && it.id == card.id }
    val enabled = selected || state.draft.attachments.size < 5
    PostAttachmentTile(card, Modifier.testTag("post_pick_${card.type}_${card.id}").semantics { this.selected = selected },
        onClick = { if (selected) vm.removeAttachment(card) else vm.attach(card) }, enabled = enabled) {
        Icon(if (selected) MusicIcons.Check else MusicIcons.Add,
            if (selected) "已添加" else if (enabled) "添加" else "最多添加 5 项", Modifier.size(22.dp),
            tint = if (selected) COUITheme.colorScheme.primary else COUITheme.colorScheme.labelPrimary.copy(alpha = if (enabled) .6f else .25f))
    }
}
