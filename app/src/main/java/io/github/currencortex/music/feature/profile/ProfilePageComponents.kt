package io.github.currencortex.music.feature.profile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import io.github.currencortex.music.ui.component.squircleDp
import androidx.compose.ui.graphics.Shape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.data.profile.ProfileStats
import io.github.currencortex.music.data.profile.listeningDuration
import io.github.currencortex.music.data.settings.MusicPlatform
import io.github.currencortex.music.feature.account.MusicAccount
import io.github.currencortex.music.feature.account.accountRoute
import io.github.currencortex.music.ui.component.LocalRootBackgroundActive
import io.github.currencortex.music.ui.component.rememberPageNavigationSource
import io.github.currencortex.music.ui.component.LocalRootTabSwipe
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.COUIScrollBehavior
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardListGroup
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.basic.Scaffold
import io.github.suqi8.coui.kmp.basic.SmallTopAppBar
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.TopAppBar
import io.github.suqi8.coui.kmp.blur.layerBackdrop
import io.github.suqi8.coui.kmp.effect.LocalPopupMaterialBlur
import io.github.suqi8.coui.kmp.preference.ArrowPreference
import io.github.suqi8.coui.kmp.preference.PreferenceCategory
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.*
import io.github.suqi8.coui.kmp.preference.PreferenceCategoryMarginStartType
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable internal fun ProfilePageTitle(navigate: (String) -> Unit, onSettings: (() -> Unit)?,
    public: Boolean = false, loading: Boolean = false, reload: () -> Unit = {}) {
    val actions: @Composable RowScope.() -> Unit = {
        if (public) IconButton(
            onClick = reload,
            enabled = !loading,
            minWidth = 44.dp,
            minHeight = 44.dp,
            cornerRadius = 22.dp,
        ) { Icon(COUIIcons.Refresh, contentDescription = "刷新") }
        else IconButton(
            onClick = { navigate("user/announcements") },
            modifier = Modifier.testTag("me_announcements"),
            minWidth = 44.dp,
            minHeight = 44.dp,
            cornerRadius = 22.dp,
        ) { Icon(COUIIcons.File, contentDescription = "公告") }
        onSettings?.let { action ->
            IconButton(
                onClick = action,
                modifier = Modifier.testTag("me_settings"),
                minWidth = 44.dp,
                minHeight = 44.dp,
                cornerRadius = 22.dp,
            ) { Icon(COUIIcons.Settings, contentDescription = "设置") }
        }
    }
    SettingsUiScope {
        if (public) Row(Modifier.fillMaxWidth().height(SettingsToolbarHeight).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("用户主页", Modifier.weight(1f), style = MusicTheme.typography.pageTitle, color = COUITheme.colorScheme.labelPrimary)
            actions()
        }
        else SettingsRootTopBar("我的", Modifier.testTag("me_root_toolbar"), actions = actions)
    }
}

@Composable internal fun ProfilePageLayout(navigate: (String) -> Unit, onSettings: (() -> Unit)?,
    public: Boolean = false, loading: Boolean = false, reload: () -> Unit = {}, onBack: (() -> Unit)? = null, content: @Composable (Dp) -> Unit) {
    val windowLayout = io.github.currencortex.music.ui.component.LocalMusicWindowLayout.current
    if (public) {
        MusicSubpage("用户主页", "public_profile", onBack, actions = {
            IconButton(
                onClick = reload,
                enabled = !loading,
                minWidth = 44.dp,
                minHeight = 44.dp,
                cornerRadius = 22.dp,
            ) { Icon(COUIIcons.Refresh, contentDescription = "刷新") }
        }, content = content)
        return
    }
    val rootBgActive = LocalRootBackgroundActive.current
    val bgColor = COUITheme.colorScheme.background
    val glowBackdrop = rememberCouiGlowBackdrop(bgColor, enabled = !rootBgActive)
    val popupMaterialBlur = rememberCouiPopupMaterialBlur(glowBackdrop)
    val scrollBehavior = COUIScrollBehavior()
    val wide = isCouiWideWindow()
    val glow = rememberCouiTopBarGlow(
        backdrop = glowBackdrop,
        scrollOffsetPx = { scrollBehavior.state.glowScrollOffsetPx },
        baseColor = bgColor,
        isDark = COUITheme.isDark,
        rootBackgroundActive = rootBgActive,
    )
    val barColor = if (glow != null || rootBgActive) Color.Transparent else bgColor
    val actions: @Composable RowScope.() -> Unit = {
        IconButton(
            onClick = { navigate("user/announcements") },
            modifier = Modifier.testTag("me_announcements"),
            minWidth = 44.dp,
            minHeight = 44.dp,
            cornerRadius = 22.dp,
        ) { Icon(COUIIcons.File, contentDescription = "公告") }
        onSettings?.let { action ->
            IconButton(
                onClick = action,
                modifier = Modifier.testTag("me_settings"),
                minWidth = 44.dp,
                minHeight = 44.dp,
                cornerRadius = 22.dp,
            ) { Icon(COUIIcons.Settings, contentDescription = "设置") }
        }
    }
    SettingsUiScope(couiPage = true) {
        CompositionLocalProvider(LocalPopupMaterialBlur provides popupMaterialBlur) {
            Box(Modifier.fillMaxSize()) {
                Scaffold(
                    modifier = Modifier
                        .widthIn(max = windowLayout.contentMaxWidth)
                        .fillMaxSize()
                        .align(Alignment.TopCenter),
                    containerColor = if (rootBgActive) Color.Transparent else bgColor,
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    topBar = {
                        val barModifier = Modifier.testTag("me_root_toolbar").then(LocalRootTabSwipe.current)
                        if (wide) {
                            SmallTopAppBar(
                                title = "我的",
                                modifier = barModifier,
                                actions = actions,
                                color = barColor,
                                scrollBehavior = scrollBehavior,
                                glow = glow,
                                showDivider = false,
                            )
                        } else {
                            TopAppBar(
                                title = "我的",
                                modifier = barModifier,
                                actions = actions,
                                color = barColor,
                                scrollBehavior = scrollBehavior,
                                glow = glow,
                                showDivider = false,
                            )
                        }
                    },
                ) { inner ->
                    Box(
                        Modifier
                            .fillMaxSize()
                            .then(if (glowBackdrop != null) Modifier.layerBackdrop(glowBackdrop) else Modifier)
                            .nestedScroll(scrollBehavior.nestedScrollConnection),
                    ) {
                        content(inner.calculateTopPadding())
                    }
                }
            }
        }
    }
}

@Composable internal fun ProfileDestination(title: String, summary: String?, icon: ImageVector,
    tag: String, iconColor: androidx.compose.ui.graphics.Color = COUITheme.colorScheme.primary, onClick: () -> Unit) {
    val source = rememberPageNavigationSource(title, summary.orEmpty(), icon)
    ArrowPreference(
        title = title,
        summary = summary,
        startAction = { Icon(icon, null, Modifier.size(24.dp), tint = iconColor) },
        onClick = { source.open(onClick) },
        modifier = Modifier.testTag(tag).then(source.modifier),
    )
}

/** Category title plus one COUI card group; the group draws the rows' corners and dividers. */
@Composable internal fun ProfileCardGroup(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        PreferenceCategory(title = title, marginStartType = PreferenceCategoryMarginStartType.Small)
        Card(Modifier.fillMaxWidth().padding(bottom = 16.dp)) { content() }
    }
}

@Composable internal fun CachedPlaylistDestination(navigate: (String) -> Unit) {
    ProfileDestination("缓存歌单", "全部音源 · 最近缓存的 200 首", COUIIcons.Playlist,
        "open_cached_playlist", iconColor = COUITheme.colorScheme.violet) { navigate("lib/cached") }
}

@Composable internal fun FollowedArtistsDestination(navigate: (String) -> Unit) {
    ProfileDestination("关注的音乐人", "管理本机各音源的关注", COUIIcons.Favorites, "open_followed_artists",
        iconColor = COUITheme.colorScheme.primary) {
        navigate("lib/followed-artists")
    }
}

@Composable internal fun ProfileLibrarySection(navigate: (String) -> Unit, platform: MusicPlatform = MusicPlatform.NETEASE,
    showLikes: Boolean = true, showAggregate: Boolean = false) {
    val qq = platform == MusicPlatform.QQ_MUSIC
    val kugou = platform == MusicPlatform.KUGOU
    val qishui = platform == MusicPlatform.QISHUI
    val bilibili = platform == MusicPlatform.BILIBILI
    val colors = COUITheme.colorScheme
    ProfileCardGroup("我的音乐") {
        CardListGroup {
            if (showLikes && !bilibili) item {
                ProfileDestination("我喜欢", "收藏的歌曲", COUIIcons.Favorites, "open_likes", iconColor = colors.red) {
                    navigate(when { qishui -> "qishui/likes"; kugou -> "kugou/likes"; qq -> "qq/likes"; else -> "lib/likes" })
                }
            }
            item { FollowedArtistsDestination(navigate) }
            if (showAggregate) item {
                ProfileDestination("流声聚合歌单", "全平台我喜欢自动聚合", COUIIcons.Favorites, "open_aggregate_favorites", iconColor = colors.primary) {
                    navigate("lib/aggregate-favorites")
                }
            }
            if (!bilibili) item {
                ProfileDestination("歌单", if (qishui) "自有与收藏的汽水歌单" else "创建与收藏的歌单",
                    COUIIcons.Playlist, "open_playlists", iconColor = colors.blue) {
                    navigate(when { qishui -> "qishui/playlists"; kugou -> "kugou/playlists"; qq -> "qq/playlists"; else -> "lib/playlists" })
                }
            }
            item {
                val (description, route) = when {
                    qishui -> "汽水音乐最近听过的歌曲" to "qishui/recent"
                    kugou -> "最近听过的酷狗歌曲" to "kugou/recent"
                    qq -> "按最近播放时间记录的 QQ 音乐" to "qq/recently-played"
                    else -> "回顾听过的歌曲" to "lib/recent"
                }
                ProfileDestination("最近播放", description, COUIIcons.Recent, "open_recent", iconColor = colors.green) {
                    navigate(route)
                }
            }
            if (kugou) {
                item {
                    ProfileDestination("每日推荐", "酷狗每日专属推荐", COUIIcons.Recent, "open_kugou_daily", iconColor = colors.green) {
                        navigate("kugou/daily")
                    }
                }
                item {
                    ProfileDestination("排行榜", "酷狗音乐热门榜单", COUIIcons.Playlist, "open_kugou_ranks", iconColor = colors.orange) {
                        navigate("kugou/ranks")
                    }
                }
            } else if (qq) item {
                ProfileDestination("本周常听", "近 7 天按播放次数排序的 QQ 音乐", COUIIcons.Play, "open_qq_listening_rank", iconColor = colors.orange) {
                    navigate("qq/recent")
                }
            } else if (!qishui) item {
                ProfileDestination("音乐云盘", "网易云音乐个人云盘", COUIIcons.CloudFill, "open_cloud_drive", iconColor = colors.blue) { navigate("lib/cloud") }
            }
            item {
                ProfileDestination("听歌时长", when {
                    qishui -> "本机与汽水音乐听歌足迹"
                    kugou -> "本机听歌足迹"
                    qq -> "本机与 QQ 音乐听歌足迹"
                    else -> "本机与网易云听歌足迹"
                },
                    COUIIcons.Stopwatch, "open_listening", iconColor = colors.azure) { navigate("user/listening") }
            }
            item { CachedPlaylistDestination(navigate) }
            item {
                ProfileDestination("本地音乐", "手机上的歌曲", COUIIcons.Phone, "open_local_music", iconColor = colors.azure) { navigate("lib/local") }
            }
        }
    }
}

/** Native and CurrentMusic accounts share destinations and the same list geometry. */
@Composable internal fun ProfileServicesSection(navigate: (String) -> Unit, tasks: Boolean,
    navidromeConfigured: Boolean = false, embyConfigured: Boolean = false,
    service: MusicAccount) {
    val platform = service.platform
    val colors = COUITheme.colorScheme
    ProfileCardGroup("音乐服务") {
        CardListGroup {
            item {
                ServiceRow(service, fromProfile = true) { navigate(platform.accountRoute) }
            }
            if (platform == MusicPlatform.QQ_MUSIC) {
                item {
                    ProfileDestination("收藏的专辑", "管理 QQ 音乐收藏专辑", COUIIcons.Album, "open_qq_albums", iconColor = colors.orange) {
                        navigate("qq/albums")
                    }
                }
            }
            if (tasks && platform == MusicPlatform.NETEASE) item {
                ProfileDestination("网易云任务", "签到、云贝与会员成长", COUIIcons.Tasks, "open_netease_tasks", iconColor = colors.orange) { navigate("user/netease-tasks") }
            }
            if (platform == MusicPlatform.NETEASE) item {
                ProfileDestination("导入歌单", "链接、文字、图片与本地歌曲", COUIIcons.Import, "profile_playlist_import", iconColor = colors.violet) {
                    navigate("user/playlist-import")
                }
            }
            if (navidromeConfigured) item {
                ProfileDestination("Navidrome 曲库", "自己的音乐服务器", COUIIcons.Folder, "profile_navidrome", iconColor = colors.mint) { navigate("navidrome") }
            }
            if (embyConfigured) item {
                ProfileDestination("Emby 曲库", "自己的音乐服务器", COUIIcons.Folder, "profile_emby", iconColor = colors.mint) { navigate("emby") }
            }
        }
    }
}

@Composable internal fun ProfileAccountSection(navigate: (String) -> Unit, native: Boolean = false) {
    val colors = COUITheme.colorScheme
    ProfileCardGroup("账号") {
        CardListGroup {
            if (native) item {
                ProfileDestination("CurrentMusic 账户", "注册与登录、头像装饰与一起听", COUIIcons.Contacts,
                    "open_currentmusic_login", iconColor = COUITheme.colorScheme.blue) { navigate("user/login") }
            }
            else {
                item {
                    ProfileDestination("等级与成长", "查看积分、每日进度与等级试炼", COUIIcons.Ok, "open_levels", iconColor = colors.orange) { navigate("user/levels") }
                }
                item {
                    ProfileDestination("头像挂件", "装饰你的头像", COUIIcons.Image, "open_decorations", iconColor = colors.violet) { navigate("user/decorations") }
                }
            }
        }
    }
}

@Composable internal fun ProfileStatsBlock(stats: ProfileStats, likesLabel: String = "点赞",
    likesValue: String = "${stats.likes}", onLikes: (() -> Unit)? = null, onListening: (() -> Unit)? = null) {
    val colors = COUITheme.colorScheme
    val muted = colors.labelSecondaryVariant
    val statFeatures = MusicTheme.typography.numericStat.fontFeatureSettings
    Column(Modifier.fillMaxWidth().padding(start = 18.dp, top = 14.dp, end = 18.dp, bottom = 18.dp).testTag("profile_stats"),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val entries = listOf(Triple(likesLabel, likesValue, onLikes), Triple("收藏", "${stats.favs}", null),
            Triple("歌单", "${stats.playlists}", null))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            entries.forEachIndexed { index, (label, value, action) ->
                if (index > 0) Box(
                    Modifier.width(0.5.dp).height(26.dp).background(colors.divider.copy(alpha = 0.55f)),
                )
                Column(Modifier.weight(1f).clip(squircleDp(12.dp)).semantics(mergeDescendants = true) {}
                    .then(if (action != null) Modifier.clickable(role = Role.Button, onClick = action)
                        .testTag("profile_platform_likes") else Modifier)
                    .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
                    Text(value, style = COUITheme.textStyles.headlineM.copy(fontFeatureSettings = statFeatures), color = colors.labelPrimary)
                    Text(label, style = MusicTheme.typography.trackSubtitle, color = muted)
                }
            }
        }
        val tileShape = squircleDp(14.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ProfileStatTile(
                label = "听歌天数",
                value = MusicTextFormat.valueWithUnit(stats.playDays, "天"),
                shape = tileShape,
            )
            ProfileStatTile(
                label = "听歌时长",
                value = listeningDuration(stats.listenMs),
                shape = tileShape,
                onClick = onListening,
                tag = "profile_listening_duration",
            )
        }
    }
}

@Composable
private fun RowScope.ProfileStatTile(
    label: String,
    value: String,
    shape: Shape,
    onClick: (() -> Unit)? = null,
    tag: String? = null,
) {
    val colors = COUITheme.colorScheme
    val counterFeatures = MusicTheme.typography.numericCounter.fontFeatureSettings
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .clip(shape)
            .background(colors.fillThin)
            .semantics(mergeDescendants = true) {}
            .then(
                onClick?.let {
                    Modifier
                        .clickable(role = Role.Button, onClick = it)
                        .then(if (tag != null) Modifier.testTag(tag) else Modifier)
                } ?: Modifier,
            )
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight),
    ) {
        Text(label, style = MusicTheme.typography.trackSubtitle, color = colors.labelSecondaryVariant)
        Text(
            value,
            style = MusicTheme.typography.trackTitle.copy(fontFeatureSettings = counterFeatures),
            color = colors.labelPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
