package io.github.currencortex.music.feature.profile

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.currencortex.music.data.profile.ListeningPlatform
import io.github.currencortex.music.data.profile.SquareUser
import io.github.currencortex.music.data.profile.listeningDuration
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.currencortex.music.ui.util.collectAsPageState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable internal fun DiscoverUsersPage(vm: DiscoverViewModel, navigate: (String) -> Unit, active: Boolean) {
    val state by vm.state.collectAsPageState()
    val latest by rememberUpdatedState(state)
    val bottom = LocalMusicBottomInset.current
    val owner = LocalLifecycleOwner.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var sorting by rememberSaveable { mutableStateOf(false) }
    fun search() { focus.clearFocus(); keyboard?.hide(); scope.launch { list.scrollToItem(0); vm.submit() } }
    LaunchedEffect(vm, owner, active) {
        if (active) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.pollStats() }
    }
    LaunchedEffect(active) { if (!active) { focus.clearFocus(); keyboard?.hide(); sorting = false } }
    LaunchedEffect(state.submitted, state.sort, state.listening, state.platform) { list.scrollToItem(0) }
    LaunchedEffect(list, active) {
        if (active) snapshotFlow {
            val last = list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            Triple(last, list.layoutInfo.totalItemsCount, latest.users.size)
        }.distinctUntilChanged().collect { (last, total, _) ->
            val current = latest
            if (current.loaded && current.users.isNotEmpty() && !current.loading && current.error == null &&
                current.hasMore && total > 0 && last >= total - 3) vm.submit(more = true)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("discover_users")) {
        val columns = when {
            maxWidth >= 1060.dp -> 3
            maxWidth >= 680.dp -> 2
            else -> 1
        }
        val wideFilterBar = maxWidth >= 680.dp
        val userRows = remember(state.users, columns) { state.users.chunked(columns) }
        Column(Modifier.fillMaxSize()) {
            if (wideFilterBar) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    MusicSearchBar(state.query, ::search, Modifier.weight(1f),
                        onInput = { if (it.isEmpty()) vm.clearQuery() else vm.query(it) },
                        placeholder = "搜索昵称或简介", inputTag = "discover_query", submitTag = "discover_submit",
                        clearTag = "discover_clear", onCancel = vm::clearQuery)
                    UserFilterChip(state.listening) { focus.clearFocus(); keyboard?.hide(); vm.filter(!state.listening) }
                    Row(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) {
                        focus.clearFocus(); keyboard?.hide(); sorting = true
                    }.padding(horizontal = 10.dp).testTag("discover_sort"),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(userSortOptions.first { it.first == state.sort }.second, style = MusicTheme.typography.chipLabel,
                            color = COUITheme.colorScheme.labelSecondaryVariant)
                        Icon(MusicIcons.Sort, "排序方式", Modifier.size(17.dp), tint = COUITheme.colorScheme.labelSecondaryVariant)
                    }
                }
            } else {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MusicSearchBar(state.query, ::search, Modifier.fillMaxWidth(),
                        onInput = { if (it.isEmpty()) vm.clearQuery() else vm.query(it) },
                        placeholder = "搜索昵称或简介", inputTag = "discover_query", submitTag = "discover_submit",
                        clearTag = "discover_clear", onCancel = vm::clearQuery)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        UserFilterChip(state.listening) { focus.clearFocus(); keyboard?.hide(); vm.filter(!state.listening) }
                        Spacer(Modifier.weight(1f))
                        Row(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) {
                            focus.clearFocus(); keyboard?.hide(); sorting = true
                        }.padding(start = 12.dp, end = 4.dp).testTag("discover_sort"),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(userSortOptions.first { it.first == state.sort }.second, style = MusicTheme.typography.chipLabel,
                                color = COUITheme.colorScheme.labelSecondaryVariant)
                            Icon(MusicIcons.Sort, "排序方式", Modifier.size(17.dp), tint = COUITheme.colorScheme.labelSecondaryVariant)
                        }
                    }
                }
            }
            ListeningPlatformFilterRow(
                platforms = state.stats.platforms,
                selectedPlatform = state.platform,
                listeningOnly = state.listening,
                onSelectPlatform = { selected ->
                    focus.clearFocus()
                    keyboard?.hide()
                    vm.selectPlatform(selected)
                },
                modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
            )
            MusicPullToRefresh(state.loading && !state.loadingMore, vm::refresh, Modifier.weight(1f).fillMaxWidth()) {
                SpringLazyColumn(Modifier.fillMaxSize().testTag("discover_users_list"), state = list,
                    contentPadding = PaddingValues(start = 20.dp, top = 8.dp, end = 20.dp, bottom = 20.dp + bottom),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    rootMotionItems {
                        item(key = "summary") {
                            val platformLabel = state.platform?.let(ListeningPlatform::label)
                            val tabularFeatures = MusicTheme.typography.numericCounter.fontFeatureSettings
                            Text(when {
                                !state.loaded && state.loading -> "正在查找用户…"
                                state.submitted.isNotEmpty() && platformLabel != null -> MusicTextFormat.joinMetadata(
                                    "“${state.submitted}”",
                                    platformLabel,
                                    MusicTextFormat.valueWithUnit(state.total, "位用户"),
                                )
                                state.submitted.isNotEmpty() -> MusicTextFormat.joinMetadata(
                                    "“${state.submitted}”",
                                    MusicTextFormat.valueWithUnit(state.total, "位用户"),
                                )
                                platformLabel != null -> "${MusicTextFormat.valueWithUnit(state.total, "位")}正在使用 $platformLabel 听歌的用户"
                                state.listening -> "${MusicTextFormat.valueWithUnit(state.total, "位")}正在听歌的用户"
                                else -> MusicTextFormat.joinMetadata(
                                    MusicTextFormat.valueWithUnit(state.stats.users, "位用户"),
                                    "${MusicTextFormat.valueWithUnit(state.stats.listening, "人")}正在听歌",
                                )
                            }, Modifier.padding(start = 2.dp, bottom = 4.dp),
                                style = COUITheme.textStyles.caption.copy(fontFeatureSettings = tabularFeatures),
                                maxLines = 1, overflow = TextOverflow.Ellipsis, color = COUITheme.colorScheme.labelTertiary)
                        }
                        if (state.loading && state.users.isEmpty()) items(4, key = { "placeholder-$it" }) { UserRowPlaceholder() }
                        if (state.loaded && !state.loading && state.users.isEmpty() && state.error == null) item(key = "empty") {
                            val platformLabel = state.platform?.let(ListeningPlatform::label)
                            Column(Modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapLoose)) {
                                Icon(Icons.Default.Person, null, Modifier.size(32.dp), tint = COUITheme.colorScheme.labelTertiary)
                                Text(MusicTextFormat.stripTrailingTitlePeriod(when {
                                    platformLabel != null -> "当前没有正在使用 $platformLabel 听歌的用户"
                                    state.listening -> "当前没有正在听歌的用户"
                                    else -> "没有匹配的用户"
                                }), style = MusicTheme.typography.bodySecondary, textAlign = TextAlign.Center)
                                Text(if (state.submitted.isNotEmpty()) "换个关键词，或清除搜索试试" else "稍后刷新，看看谁来了",
                                    style = MusicTheme.typography.trackSubtitle,
                                    color = COUITheme.colorScheme.labelSecondaryVariant, textAlign = TextAlign.Center)
                                if (state.submitted.isNotEmpty()) MusicTextAction("清除搜索", vm::clearQuery)
                                else if (state.platform != null) MusicTextAction("查看全部正在听歌", { vm.selectPlatform(null) })
                                else if (state.listening) MusicTextAction("查看全部用户", { vm.filter(false) })
                            }
                        }
                        if (columns > 1) {
                            items(userRows, key = { row -> "user-row-${row.first().id}" }) { row ->
                                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    row.forEach { user ->
                                        Box(Modifier.weight(1f).fillMaxHeight()) {
                                            UserDirectoryRow(user, vm) { navigate("user/profile/${user.id}") }
                                        }
                                    }
                                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        } else {
                            items(state.users, key = { "user-${it.id}" }) { user -> UserDirectoryRow(user, vm) { navigate("user/profile/${user.id}") } }
                        }
                        state.error?.let { error -> item(key = "error") {
                            Column(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(error, style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant,
                                    textAlign = TextAlign.Center)
                                MusicTextAction(if (state.failedMore) "重试加载更多" else "重新加载", vm::retry, Modifier.testTag("discover_retry"))
                            }
                        } }
                        if (state.users.isNotEmpty() && state.error == null) item(key = "pagination") {
                            val tabularFeatures = MusicTheme.typography.numericCounter.fontFeatureSettings
                            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                when {
                                    state.loadingMore -> CircularProgressIndicator(Modifier.size(18.dp))
                                    state.hasMore -> MusicTextAction("加载更多", { vm.submit(more = true) }, Modifier.testTag("discover_more"), enabled = !state.loading)
                                    else -> Text("已显示全部 ${MusicTextFormat.valueWithUnit(state.users.size, "位用户")}",
                                        style = COUITheme.textStyles.caption.copy(fontFeatureSettings = tabularFeatures),
                                        color = COUITheme.colorScheme.labelTertiary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (sorting) MusicChoiceDialog("用户排序", { sorting = false }) {
        Column(Modifier.selectableGroup()) {
            userSortOptions.forEach { (key, label) ->
                MusicDialogChoiceRow(label, state.sort == key, { sorting = false; vm.sort(key) },
                    Modifier.testTag("discover_sort_$key"))
            }
        }
    }
}

@Composable private fun UserFilterChip(selected: Boolean, click: () -> Unit) {
    val colors = COUITheme.colorScheme
    val background by animateColorAsState(if (selected) colors.primary.copy(alpha = .1f) else Color.Transparent, tween(180), label = "listener filter")
    Row(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).background(background)
        .toggleable(selected, role = Role.Checkbox, onValueChange = { click() }).padding(horizontal = 10.dp).testTag("discover_listening"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(MusicIcons.Headphones, null, Modifier.size(16.dp), tint = if (selected) colors.primary else colors.labelSecondaryVariant)
        Text("正在听歌", Modifier.semantics { contentDescription = "仅显示正在听歌" },
            style = if (selected) MusicTheme.typography.chipLabel else MusicTheme.typography.trackSubtitle,
            color = if (selected) colors.primary else colors.labelSecondaryVariant)
        if (selected) Icon(Icons.Default.Check, null, Modifier.size(14.dp), tint = colors.primary)
    }
}

@Composable private fun UserDirectoryRow(user: SquareUser, vm: DiscoverViewModel, open: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .985f else 1f, tween(120), label = "user row press")
    val tabularFeatures = MusicTheme.typography.numericCounter.fontFeatureSettings
    Row(Modifier.fillMaxWidth().graphicsLayer { scaleX = scale; scaleY = scale }.clip(RoundedCornerShape(18.dp))
        .background(COUITheme.colorScheme.cardBackground).clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = open)
        .testTag("discover_user_${user.id}").heightIn(min = 84.dp).padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        UserAvatar(user.profileUser(), vm.container, 44.dp, reserveOverlay = false)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(user.nickname, Modifier.weight(1f), style = MusicTheme.typography.subsectionTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                UserRoleBadge(user.role)
                UserLevelBadge(user.level)
            }
            UserIdentityDetails(user.title, user.ipRegion)
            if (user.bio.isNotBlank()) Text(user.bio, style = MusicTheme.typography.trackSubtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = COUITheme.colorScheme.labelSecondaryVariant)
            Text(
                MusicTextFormat.joinMetadata("听歌 ${MusicTextFormat.valueWithUnit(user.days, "天")}", listeningDuration(user.listenMs)),
                style = COUITheme.textStyles.caption.copy(fontFeatureSettings = tabularFeatures),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = COUITheme.colorScheme.labelTertiary,
            )
            user.activeListening?.let { activeListening ->
                SquareListeningRow(activeListening)
            }
        }
    }
}

@Composable private fun UserRowPlaceholder() {
    MusicPlaceholderScope {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(COUITheme.colorScheme.cardBackground).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MusicPlaceholder(Modifier.size(44.dp), shape = CircleShape)
            Column(Modifier.weight(1f)) {
                LoadingTextLine(.45f, MusicTheme.typography.subsectionTitle.lineHeight)
                LoadingTextLine(.8f, MusicTheme.typography.bodyCompact.lineHeight)
                LoadingTextLine(.55f, MusicTheme.typography.trackSubtitle.lineHeight)
            }
        }
    }
}
