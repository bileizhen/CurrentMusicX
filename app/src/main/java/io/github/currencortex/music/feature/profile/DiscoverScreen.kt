package io.github.currencortex.music.feature.profile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.util.collectAsPageState
import io.github.currencortex.music.ui.util.viewModelFactory
import kotlinx.coroutines.launch
import io.github.suqi8.coui.kmp.basic.*

@Composable fun DiscoverScreen(vm: DiscoverViewModel, navigate: (String) -> Unit) {
    DiscoverScreen(vm, rememberPagerState { 4 }, navigate)
}

@Composable fun DiscoverScreen(vm: DiscoverViewModel,
    pager: androidx.compose.foundation.pager.PagerState, navigate: (String) -> Unit,
    musicPage: (@Composable () -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    val posts: PostsViewModel = viewModel(factory = viewModelFactory { PostsViewModel(vm.container) })
    val chat: ChatViewModel = viewModel(factory = viewModelFactory { ChatViewModel(vm.container) })
    LaunchedEffect(pager.settledPage) { if (pager.settledPage == 2) posts.ensureLoaded() }
    // A sub-tab backs out to 发现 · 音乐 instead of leaving the app from where it was.
    BackHandler(enabled = pager.currentPage != 0 || pager.targetPage != 0) {
        scope.launch { pager.animateScrollToPage(0) }
    }
    val windowLayout = LocalMusicWindowLayout.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val isWide = maxWidth >= 660.dp
        val isExpanded = maxWidth >= 820.dp
        val tabsControl: @Composable (Modifier) -> Unit = { mod ->
            SettingsSegmentedControl(listOf("音乐", "用户", "帖子", "Chat"), pager.targetPage,
                { index -> scope.launch { pager.animateScrollToPage(index) } },
                mod, tag = "discover_tabs")
        }
        SettingsScrollLayout(Modifier.widthIn(max = windowLayout.contentMaxWidth).fillMaxSize().align(androidx.compose.ui.Alignment.TopCenter).testTag("discover_screen"),
            topBar = {
                SettingsRootTopBar("发现", Modifier.testTag("discover_root_toolbar"),
                    centerContent = if (isWide) {
                        {
                            Box(Modifier.weight(1f), contentAlignment = androidx.compose.ui.Alignment.Center) {
                                tabsControl(Modifier.widthIn(max = 460.dp).fillMaxWidth())
                            }
                        }
                    } else null)
            }) { topInset ->
            // Tabs own a fixed row on narrow screens; on wide screens they live inline in the top bar.
            Column(Modifier.fillMaxSize().padding(top = topInset)) {
                if (!isWide) {
                    tabsControl(Modifier.elasticRootComponent().padding(horizontal = 16.dp).padding(bottom = 12.dp))
                }
                HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth().clipToBounds()
                    .testTag("discover_pager")) { page ->
                    when (page) {
                        0 -> if (musicPage == null) DiscoverMusicPage(vm, navigate, isExpanded = isExpanded) else musicPage()
                        1 -> DiscoverUsersPage(vm, navigate, pager.settledPage == 1)
                        2 -> PostsScreen(posts, navigate)
                        3 -> ChatScreen(chat, navigate, pager.settledPage == 3 && LocalMusicPageActive.current)
                    }
                }
            }
        }
    }
}

@Composable private fun DiscoverMusicPage(vm: DiscoverViewModel, navigate: (String) -> Unit, isExpanded: Boolean = false) {
    val styles by vm.styles.collectAsPageState()
    val bottom = LocalMusicBottomInset.current
    val horizontalPad = if (isExpanded) 20.dp else 16.dp
    SpringLazyColumn(Modifier.fillMaxSize().testTag("discover_music"),
        contentPadding = PaddingValues(start = horizontalPad, top = if (isExpanded) 12.dp else 24.dp, end = horizontalPad, bottom = 20.dp + bottom),
        verticalArrangement = Arrangement.spacedBy(if (isExpanded) 16.dp else 0.dp)) {
        rootMotionItems(skipKeys = setOf("styles")) {
        item {
            if (isExpanded) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    SettingsGroup(Modifier.weight(1f)) {
                        ProfileDestination("每日推荐", "今天的专属歌单", MusicIcons.Play, "discover_daily") { navigate("lib/daily") }
                    }
                    SettingsGroup(Modifier.weight(1f)) {
                        ProfileDestination("猜你喜欢", "沿着喜欢的旋律继续探索", MusicIcons.Heart, "discover_foryou") { navigate("lib/foryou") }
                    }
                }
            } else {
                SettingsGroup {
                    ProfileDestination("每日推荐", "今天的专属歌单", MusicIcons.Play, "discover_daily") { navigate("lib/daily") }
                    SettingsDivider(52.dp)
                    ProfileDestination("猜你喜欢", "沿着喜欢的旋律继续探索", MusicIcons.Heart, "discover_foryou") { navigate("lib/foryou") }
                }
            }
        }
        item(key = "styles") { io.github.currencortex.music.feature.style.MusicStyleCategories(styles, vm::loadStyles, navigate, vm::loadStyleCover, listHeader = true) }
    }
    }
}
