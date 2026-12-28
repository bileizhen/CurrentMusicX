package io.github.currencortex.music.feature.profile

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import io.github.suqi8.coui.kmp.squircle.SquircleDefaults
import io.github.suqi8.coui.kmp.squircle.squircleBorder
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.data.profile.*
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.currencortex.music.ui.util.collectAsPageState
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.effect.rememberSpringChainState
import io.github.suqi8.coui.kmp.effect.springChain
import io.github.suqi8.coui.kmp.effect.springChainItem
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable fun DecorationScreen(vm: DecorationViewModel, onBack: () -> Unit = {}) {
    val state by vm.state.collectAsPageState()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val account by vm.container.accountRepository.state.collectAsStateWithLifecycle()
    val user = ProfileUser(id = account.account?.id ?: 0L, avatar = account.account?.avatar.orEmpty())
    DecorationPage(state, busy, message, onBack, vm::reload, vm::query, vm::preview, vm::set) { id, size ->
        UserAvatar(user, vm.container, size, id, reserveOverlay = false)
    }
}

private fun Decoration.label() = name.ifBlank { id }.removePrefix("key-").ifBlank { "不佩戴" }

@Composable internal fun DecorationPage(state: DecorationState, busy: Boolean, message: String?, onBack: () -> Unit,
    reload: () -> Unit, query: (String) -> Unit, preview: (Decoration?) -> Unit, apply: (String) -> Unit,
    avatar: @Composable (String, Dp) -> Unit) {
    val colors = COUITheme.colorScheme
    val hint = colors.labelSecondaryVariant
    val catalog = state.catalog
    val selectedId = state.preview?.id ?: catalog?.current.orEmpty()
    val chosen = state.preview ?: catalog?.decorations?.firstOrNull { it.id == selectedId }
    val changed = catalog != null && selectedId != catalog.current
    val name = if (selectedId.isEmpty()) "不佩戴挂件" else chosen?.label() ?: selectedId.removePrefix("key-")
    val focus = LocalFocusManager.current
    val grid = rememberLazyGridState()
    val chain = rememberSpringChainState(grid)
    LaunchedEffect(state.query) { grid.scrollToItem(0) }
    MusicSubpage("头像挂件", "decoration_screen", onBack, backTag = "decoration_back", actions = {
        MusicTextAction(if (state.loading) "更新中" else "刷新", reload, enabled = !busy && !state.loading)
    }) { topInset ->
    BoxWithConstraints(Modifier.fillMaxSize().padding(top = topInset)) {
        val compact = maxHeight < 480.dp
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(bottom = LocalMusicBottomInset.current)) {
            if (catalog != null && !compact) {
                SettingsGroup(Modifier.fillMaxWidth().testTag("decoration_preview")) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.size(64.dp), Alignment.Center) {
                            Crossfade(selectedId, label = "decoration_preview") { id ->
                                Box(Modifier.fillMaxSize(), Alignment.Center) { avatar(id, 26.dp) }
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                            Text(name, Modifier.testTag("decoration_preview_name"), style = MusicTheme.typography.subsectionTitle,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(if (changed) "正在试戴" else "当前装扮", Modifier.weight(1f), style = MusicTheme.typography.navLabel,
                                    color = colors.primary, maxLines = 1)
                                if (!catalog.unlocked) Text("${catalog.listenMs.coerceAtLeast(0) / 60000} / ${MusicTextFormat.valueWithUnit(catalog.minListenMs.coerceAtLeast(0) / 60000, "分钟")}解锁",
                                    style = MusicTheme.typography.numericTimer, color = hint)
                            }
                            if (!catalog.unlocked) {
                                val progress = if (catalog.minListenMs > 0) (catalog.listenMs.toFloat() / catalog.minListenMs).coerceIn(0f, 1f) else 0f
                                Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(colors.labelPrimary.copy(alpha = .06f))) {
                                    if (progress > 0f) Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(colors.primary))
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
            if (catalog != null) {
                MusicSearchBar(state.query, { focus.clearFocus() }, onInput = query, placeholder = "搜索挂件名称或 ID",
                    inputTag = "decoration_query", modifier = Modifier.testTag("decoration_search"))
                Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(if (state.query.isBlank()) "全部挂件" else "搜索结果", style = MusicTheme.typography.cardTitle)
                    val count = catalog.decorations.count { it.name.contains(state.query.trim(), true) || it.id.contains(state.query.trim(), true) }
                    Text(MusicTextFormat.valueWithUnit(count, "款"), style = MusicTheme.typography.numericCounter, color = hint)
                }
            }
            when {
                catalog == null -> Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
                    Text(if (state.loading) "正在加载挂件…" else state.error ?: "暂无可用挂件", style = MusicTheme.typography.bodySecondary, color = hint, textAlign = TextAlign.Center)
                    if (!state.loading) MusicTextAction("重新加载", reload)
                }
                else -> {
                    val matches = catalog.decorations.filter { it.name.contains(state.query.trim(), true) || it.id.contains(state.query.trim(), true) }
                    state.error?.let { Text("更新失败，可刷新重试", style = MusicTheme.typography.trackSubtitle, color = hint, modifier = Modifier.padding(bottom = 8.dp)) }
                    if (matches.isEmpty() && state.query.isNotBlank()) Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
                        Text("没有找到相关挂件", style = MusicTheme.typography.bodyPrimary, textAlign = TextAlign.Center)
                        MusicTextAction("清除搜索", { focus.clearFocus(); query("") })
                    } else BoxWithConstraints(Modifier.weight(1f)) {
                        // The chain moves a whole grid row, so cells share their row number. This
                        // Box already sits inside the page's 16dp padding, and the grid adds no
                        // horizontal content padding, so the width here is the grid's own width.
                        val gridColumns = ((maxWidth + 10.dp) / (92.dp + 10.dp)).toInt().coerceAtLeast(1)
                        var cells = 0
                        LazyVerticalGrid(GridCells.Adaptive(92.dp), Modifier.fillMaxSize().testTag("decoration_grid").springChain(chain), state = grid,
                            contentPadding = PaddingValues(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (state.query.isBlank()) {
                                val row = cells / gridColumns
                                cells++
                                item(key = "none") {
                                    Box(Modifier.springChainItem(chain, row)) {
                                        DecorationTile(Decoration("", "不佩戴"), selectedId.isEmpty(), catalog.current.isEmpty(), busy,
                                            { focus.clearFocus(); preview(Decoration("", "不佩戴")) }, avatar)
                                    }
                                }
                            }
                            // Absolute cell index, so the leading "none" tile keeps its column.
                            val firstCell = cells
                            cells += matches.size
                            itemsIndexed(matches, key = { _, item -> "frame:${item.id}" }) { index, item ->
                                Box(Modifier.springChainItem(chain, (firstCell + index) / gridColumns)) {
                                    DecorationTile(item, selectedId == item.id, catalog.current == item.id, busy,
                                        { focus.clearFocus(); preview(item) }, avatar)
                                }
                            }
                            if (matches.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                                Text("暂时没有上架的挂件", Modifier.padding(vertical = 20.dp), style = MusicTheme.typography.bodyCompact, color = hint)
                            }
                        }
                    }
                    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        message?.let { Text(it, style = MusicTheme.typography.trackSubtitle, color = colors.primary,
                            modifier = Modifier.testTag("decoration_status")) }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            GlassActionButton("还原", { preview(null) }, enabled = changed && !busy,
                                fillWidth = false, minHeight = 44.dp)
                            GlassActionButton(if (busy) "正在保存…" else if (!changed) "当前装扮" else if (selectedId.isEmpty()) "取消佩戴"
                                else if (!catalog.unlocked) "听歌后解锁" else "佩戴此挂件", { apply(selectedId) },
                                Modifier.weight(1f).testTag("wear_decoration"), primary = true,
                                enabled = !busy && changed && (selectedId.isEmpty() || catalog.unlocked))
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable private fun DecorationTile(item: Decoration, selected: Boolean, worn: Boolean, busy: Boolean,
    onClick: () -> Unit, avatar: @Composable (String, Dp) -> Unit) {
    val colors = COUITheme.colorScheme
    val shape = squircleDp(16.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(if (selected) colors.primary.copy(alpha = .08f) else colors.cardBackground)
        .squircleBorder(width = if (selected) 1.5.dp else 0.dp, color = if (selected) colors.primary.copy(alpha = .65f) else androidx.compose.ui.graphics.Color.Transparent, cornerRadius = 16.dp, weight = SquircleDefaults.Weight)
        .clickable(enabled = !busy, role = Role.RadioButton, onClick = onClick).semantics { this.selected = selected }
        .testTag("decoration_${item.id.ifEmpty { "none" }}").padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(78.dp), Alignment.Center) {
            avatar(item.id, 30.dp)
            SettingsSelectionCheck(selected, Modifier.align(Alignment.TopEnd).size(18.dp))
        }
        Text(item.label(), style = if (selected) MusicTheme.typography.chipLabel else MusicTheme.typography.trackSubtitle,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(if (worn) (if (item.id.isEmpty()) "当前" else "已佩戴") else if (selected) "试戴中" else "",
            style = COUITheme.textStyles.caption,
            color = if (selected) colors.primary else colors.labelSecondaryVariant)
    }
}
