package io.github.currencortex.music.feature.profile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.util.collectAsPageState
import io.github.currencortex.music.ui.util.viewModelFactory
import kotlinx.coroutines.launch
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.blur.layerBackdrop
import io.github.suqi8.coui.kmp.effect.LocalPopupMaterialBlur
import io.github.suqi8.coui.kmp.theme.COUITheme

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
    val rootBgActive = LocalRootBackgroundActive.current
    val bgColor = COUITheme.colorScheme.background
    val glowBackdrop = rememberCouiGlowBackdrop(bgColor, enabled = !rootBgActive)
    val popupMaterialBlur = rememberCouiPopupMaterialBlur(glowBackdrop)
    val scrollBehavior = COUIScrollBehavior()
    val glow = rememberCouiTopBarGlow(
        backdrop = glowBackdrop,
        scrollOffsetPx = { scrollBehavior.state.glowScrollOffsetPx },
        baseColor = bgColor,
        isDark = COUITheme.isDark,
        rootBackgroundActive = rootBgActive,
    )
    val barColor = if (glow != null || rootBgActive) Color.Transparent else bgColor
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val isWide = maxWidth >= 660.dp
        val isExpanded = maxWidth >= 820.dp
        val tabsControl: @Composable (Modifier) -> Unit = { mod ->
            SettingsSegmentedControl(listOf("音乐", "用户", "帖子", "Chat"), pager.targetPage,
                { index -> scope.launch { pager.animateScrollToPage(index) } },
                mod, tag = "discover_tabs")
        }
        CompositionLocalProvider(LocalPopupMaterialBlur provides popupMaterialBlur) {
            Scaffold(
                modifier = Modifier
                    .widthIn(max = windowLayout.contentMaxWidth)
                    .fillMaxSize()
                    .align(Alignment.TopCenter)
                    .testTag("discover_screen"),
                containerColor = if (rootBgActive) Color.Transparent else bgColor,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = {
                    val barModifier = Modifier.testTag("discover_root_toolbar").then(LocalRootTabSwipe.current)
                    if (isWide) {
                        SmallTopAppBar(
                            title = "发现",
                            modifier = barModifier,
                            color = barColor,
                            scrollBehavior = scrollBehavior,
                            glow = glow,
                            showDivider = false,
                            actions = {
                                Box(Modifier.widthIn(max = 420.dp)) {
                                    tabsControl(Modifier.fillMaxWidth())
                                }
                            },
                        )
                    } else {
                        TopAppBar(
                            title = "发现",
                            modifier = barModifier,
                            color = barColor,
                            scrollBehavior = scrollBehavior,
                            glow = glow,
                            showDivider = false,
                            bottomContent = {
                                tabsControl(Modifier.elasticRootComponent().padding(horizontal = 16.dp).padding(bottom = 10.dp))
                            },
                        )
                    }
                },
            ) { inner ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .then(if (glowBackdrop != null) Modifier.layerBackdrop(glowBackdrop) else Modifier)
                        .nestedScroll(scrollBehavior.nestedScrollConnection)
                        .padding(top = inner.calculateTopPadding()),
                ) {
                    HorizontalPager(pager, Modifier.fillMaxSize().clipToBounds()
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
}

@Composable private fun DiscoverMusicPage(vm: DiscoverViewModel, navigate: (String) -> Unit, isExpanded: Boolean = false) {
    val styles by vm.styles.collectAsPageState()
    val bottom = LocalMusicBottomInset.current
    val horizontalPad = if (isExpanded) 20.dp else 16.dp
    SpringLazyColumn(Modifier.fillMaxSize().testTag("discover_music"),
        contentPadding = PaddingValues(start = horizontalPad, top = if (isExpanded) 12.dp else 16.dp, end = horizontalPad, bottom = 20.dp + bottom),
        verticalArrangement = Arrangement.spacedBy(if (isExpanded) 16.dp else 0.dp)) {
        rootMotionItems(skipKeys = setOf("styles")) {
        item {
            if (isExpanded) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Card(Modifier.weight(1f)) {
                        CardListGroup {
                            item { ProfileDestination("每日推荐", "今天的专属歌单", MusicIcons.Play, "discover_daily") { navigate("lib/daily") } }
                        }
                    }
                    Card(Modifier.weight(1f)) {
                        CardListGroup {
                            item { ProfileDestination("猜你喜欢", "沿着喜欢的旋律继续探索", MusicIcons.Heart, "discover_foryou") { navigate("lib/foryou") } }
                        }
                    }
                }
            } else {
                Card(Modifier.fillMaxWidth()) {
                    CardListGroup {
                        item { ProfileDestination("每日推荐", "今天的专属歌单", MusicIcons.Play, "discover_daily") { navigate("lib/daily") } }
                        item { ProfileDestination("猜你喜欢", "沿着喜欢的旋律继续探索", MusicIcons.Heart, "discover_foryou") { navigate("lib/foryou") } }
                    }
                }
            }
        }
        item(key = "styles") { io.github.currencortex.music.feature.style.MusicStyleCategories(styles, vm::loadStyles, navigate, vm::loadStyleCover, listHeader = true) }
    }
    }
}
