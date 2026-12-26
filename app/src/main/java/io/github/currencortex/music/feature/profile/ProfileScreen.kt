package io.github.currencortex.music.feature.profile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.currencortex.music.ui.util.collectAsPageState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.data.profile.*
import io.github.currencortex.music.data.settings.MusicPlatform
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.auth.AuthViewModel
import io.github.currencortex.music.feature.auth.LoginScreen
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.feature.account.AccountStatus
import io.github.currencortex.music.feature.account.musicAccounts
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardDefaults
import io.github.suqi8.coui.kmp.basic.CardListGroup
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.Community
import io.github.suqi8.coui.kmp.icon.extended.Contacts
import io.github.suqi8.coui.kmp.preference.ArrowPreference
import io.github.suqi8.coui.kmp.preference.PreferenceCategory
import io.github.suqi8.coui.kmp.preference.PreferenceCategoryMarginStartType
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable fun UserAvatar(user: ProfileUser, container: AppContainer, size: androidx.compose.ui.unit.Dp = 64.dp,
    decoration: String = user.decoration, reserveOverlay: Boolean = true, flightState: AvatarFlightState? = null) {
    val preferences by container.musicSettings.state.collectAsStateWithLifecycle()
    val scales by container.profileRepository.scales.collectAsStateWithLifecycle()
    val versions by container.profileRepository.avatarVersions.collectAsStateWithLifecycle()
    val repository = container.profileRepository
    val avatarUrl = repository.avatarUrl(preferences.server, user.avatar, versions)
    val decorationUrl = repository.decorationUrl(preferences.server, decoration)
    val scale = scales[decoration] ?: 1.0
    val density = LocalDensity.current
    val placement = LocalRootTabPlacement.current
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val originProvider by rememberUpdatedState<() -> AvatarFlightOrigin?>({
        coordinates?.takeIf { it.isAttached }?.boundsInRoot()?.takeIf { it.top >= 0f }?.let {
            val radius = with(density) { size.toPx() / 2f }
            val bounds = Rect(it.center - Offset(radius, radius), it.center + Offset(radius, radius))
            if (placement?.visible(bounds) == false) null else AvatarFlightOrigin(avatarUrl, bounds, decorationUrl, scale)
        }
    })
    DisposableEffect(flightState) {
        val provider = { originProvider() }
        flightState?.profileOrigin = provider
        onDispose { if (flightState != null && flightState.profileOrigin === provider) flightState.profileOrigin = null }
    }
    DecoratedAvatar(avatarUrl, decorationUrl, modifier = if (flightState != null)
        Modifier.onGloballyPositioned { coordinates = it } else Modifier,
        scale = scale, size = size, reserveOverlay = reserveOverlay, onImageError = {
            // Report the failure category only; image URLs can contain signed credentials.
            container.logger.warn("Image", "User image failed: ${it.javaClass.simpleName}", null)
        })
}

@Composable fun MeScreen(vm: ProfileViewModel, auth: AuthViewModel, navigate: (String) -> Unit, onSettings: () -> Unit,
    play: (List<Song>, Int) -> Unit, platform: MusicPlatform = MusicPlatform.NETEASE,
    requireProjectAccount: Boolean = false) {
    val account by vm.container.accountRepository.state.collectAsStateWithLifecycle()
    // The bottom navigation already owns "设置"; a second entry above the login form was redundant.
    if (!requireProjectAccount && account.account == null &&
        (platform != MusicPlatform.NETEASE || vm.container.nativeNetease != null))
        NativeMeScreen(vm.container, navigate, onSettings, platform)
    else if (account.account == null) ProfilePageLayout(navigate, onSettings) { topInset ->
        LoginScreen(auth, showTitle = false, contentTopInset = topInset)
    } else ProfileScreen(vm, navigate, play, onSettings = onSettings, platform = platform)
}

@Composable private fun NativeMeScreen(container: AppContainer, navigate: (String) -> Unit, onSettings: () -> Unit,
    platform: MusicPlatform = MusicPlatform.NETEASE) {
    val tasksEnabled by container.neteaseTasksEnabled.collectAsStateWithLifecycle()
    val navidromeAccount by container.navidrome.state.collectAsStateWithLifecycle()
    val embyAccount by container.emby.state.collectAsStateWithLifecycle()
    val netease by container.neteaseSessions.state.collectAsStateWithLifecycle()
    val service = musicAccounts(container).first { it.platform == platform }
    val signedIn = service.status == AccountStatus.SignedIn || service.status == AccountStatus.Expired
    val expired = service.status == AccountStatus.Expired
    val displayName = service.nickname.ifBlank { platform.label }
    val displayAvatar = service.avatar
    val heroUid = if (platform == MusicPlatform.NETEASE) netease.profile?.uid ?: 0L else 0L
    val bottomInset = LocalMusicBottomInset.current
    val avatarFlight = LocalAvatarFlight.current
    val listState = rememberLazyListState()
    var avatarPreview by rememberSaveable(platform, heroUid, displayName, displayAvatar) { mutableStateOf(false) }
    val bannerModel = if (platform == MusicPlatform.NETEASE) {
        netease.profile?.backgroundUrl?.takeIf { it.isNotBlank() }?.let {
            if (it.startsWith("http://")) "https://${it.removePrefix("http://")}" else it
        }
    } else null
    var bannerPreview by rememberSaveable(platform, heroUid, bannerModel) { mutableStateOf(false) }
    LaunchedEffect(avatarFlight?.request) { if (avatarFlight?.active == true && !avatarFlight.returning) listState.scrollToItem(0) }
    LaunchedEffect(listState, avatarFlight) {
        snapshotFlow { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 }
            .collect { if (!it) avatarFlight?.profileLanding = null }
    }
    ProfilePageLayout(navigate, onSettings) { topInset ->
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val isDualPane = maxWidth >= 820.dp
        val leftWidth = (maxWidth * 0.36f).coerceIn(320.dp, 400.dp)
        val identityCard: @Composable () -> Unit = {
            Card(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                val avatarSize = 72.dp
                val ringSize = avatarSize + 7.dp
                val overlap = 70.dp
                ProfileHeroHeader(
                    overlap = overlap,
                    banner = {
                        ProfileBannerHero(
                            model = bannerModel,
                            onClick = if (bannerModel != null) ({ bannerPreview = true }) else null,
                        )
                    },
                    overlay = {
                        ProfileCenteredAvatar(
                            user = ProfileUser(id = heroUid, nickname = displayName, avatar = displayAvatar),
                            container = container,
                            avatarSize = avatarSize,
                            ringSize = ringSize,
                            listState = listState,
                            avatarFlight = avatarFlight,
                            onClick = { avatarPreview = true },
                        )
                    },
                )
                Column(Modifier.fillMaxWidth().padding(start = 18.dp, top = 8.dp, end = 18.dp, bottom = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                    Text(displayName, style = MusicTheme.typography.pageTitle,
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(if (expired) "${platform.label}登录已过期" else platform.label, style = MusicTheme.typography.bodyCompact,
                        textAlign = TextAlign.Center, color = COUITheme.colorScheme.labelSecondaryVariant)
                }
            }
        }
        if (isDualPane) {
            Row(
                Modifier.fillMaxSize().padding(start = 20.dp, end = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                SpringLazyColumn(Modifier.width(leftWidth).fillMaxHeight(),
                    contentPadding = PaddingValues(top = topInset + 8.dp, bottom = 24.dp + bottomInset),
                    verticalArrangement = Arrangement.spacedBy(0.dp)) {
                    if (signedIn) item("identity") { identityCard() }
                    item("services") { ProfileServicesSection(navigate, tasksEnabled == true,
                        navidromeConfigured = navidromeAccount.configured, embyConfigured = embyAccount.configured,
                        service = service) }
                }
                SpringLazyColumn(Modifier.weight(1f).fillMaxHeight().testTag("profile_screen"), state = listState,
                    contentPadding = PaddingValues(top = topInset + 8.dp, bottom = 32.dp + bottomInset),
                    verticalArrangement = Arrangement.spacedBy(0.dp)) {
                    rootMotionItems {
                        item("library") { ProfileLibrarySection(navigate, platform) }
                        item("account") { ProfileAccountSection(navigate, native = true) }
                    }
                }
            }
        } else {
            SpringLazyColumn(Modifier.fillMaxSize().testTag("profile_screen"), state = listState,
                contentPadding = PaddingValues(start = 16.dp, top = topInset + 8.dp, end = 16.dp, bottom = 32.dp + bottomInset),
                verticalArrangement = Arrangement.spacedBy(0.dp)) {
                rootMotionItems {
                    if (signedIn) item("identity") { identityCard() }
                    item("library") { ProfileLibrarySection(navigate, platform) }
                    item("services") { ProfileServicesSection(navigate, tasksEnabled == true,
                        navidromeConfigured = navidromeAccount.configured, embyConfigured = embyAccount.configured,
                        service = service) }
                    item("account") { ProfileAccountSection(navigate, native = true) }
                }
            }
        }
    }
    }
    if (avatarPreview && signedIn) {
        AvatarPreviewDialog(ProfileUser(id = heroUid, nickname = displayName, avatar = displayAvatar),
            container, onDismiss = { avatarPreview = false })
    }
    if (bannerPreview && bannerModel != null) {
        ProfileBannerPreviewDialog(bannerModel, isVideo = false, onDismiss = { bannerPreview = false })
    }
}

private data class BannerPreview(val url: String, val isVideo: Boolean)

@OptIn(ExperimentalLayoutApi::class)
@Composable fun ProfileScreen(vm: ProfileViewModel, navigate: (String) -> Unit, play: (List<Song>, Int) -> Unit,
    onBack: (() -> Unit)? = null, onSettings: (() -> Unit)? = null,
    platform: MusicPlatform = MusicPlatform.NETEASE) {
    val state = vm.state.collectAsPageState().value
    val platformLikedCount by vm.platformLikedCount.collectAsStateWithLifecycle()
    val account by vm.container.accountRepository.state.collectAsStateWithLifecycle()
    val tasksEnabled by vm.container.neteaseTasksEnabled.collectAsStateWithLifecycle()
    val navidromeAccount by vm.container.navidrome.state.collectAsStateWithLifecycle()
    val embyAccount by vm.container.emby.state.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val bannerDraft by vm.bannerDraft.collectAsStateWithLifecycle()
    val bannerStatus by vm.bannerStatus.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val server = vm.container.projectSession().server
    var avatarPreview by rememberSaveable(vm.container.accountRepository.server, account.account?.id) { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) { avatarPreview = false; vm.avatar.value = uri; vm.dialog.value = "avatar" }
    }
    val bannerPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        vm.editBanner(uri, context)
    }
    val user = state.profile?.user ?: account.account?.takeIf { onBack == null }?.let {
        ProfileUser(id = it.id, username = it.username, nickname = it.nickname, avatar = it.avatar,
            isAdmin = it.isAdmin, isSuper = it.isSuper, title = it.title, level = it.level, points = it.points, isOwner = it.isOwner)
    }
    val own = user != null && user.id == account.account?.id
    val privateOwnProfile = own && onBack == null
    val bannerUrl = remember(server, user?.id, user?.bannerUrl) {
        user?.let { vm.container.profileRepository.bannerImageUrl(server, it) }
    }
    val isVideoBanner = user?.isVideoBanner == true
    val sessionRevision by vm.container.accountRepository.sessionRevision.collectAsStateWithLifecycle()
    // Keep the open media through same-session profile refreshes, which temporarily clear user data.
    var preview by remember(vm, server, sessionRevision) { mutableStateOf<BannerPreview?>(null) }
    val pickBanner: (() -> Unit)? = if (privateOwnProfile && !busy && state.profile != null) ({
        if (vm.beginBannerPick()) {
            preview = null
            bannerPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
        }
    }) else null
    val bottomInset = LocalMusicBottomInset.current
    val listState = rememberLazyListState()
    val avatarFlight = LocalAvatarFlight.current.takeIf { onBack == null }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(vm, owner) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.pollStats() } }
    // A failed load is reported as a snackbar with 重试 instead of a banner above the content.
    // Retained tabs keep composing while hidden, so the notice waits until this page is visible.
    io.github.currencortex.music.ui.component.MusicSnackbarLoadError(state.error,
        active = io.github.currencortex.music.ui.component.LocalMusicPageActive.current,
        loading = state.loading, onAction = vm::reload)
    LaunchedEffect(avatarFlight?.request) {
        if (avatarFlight?.active == true && !avatarFlight.returning) listState.scrollToItem(0)
    }
    LaunchedEffect(listState, avatarFlight) {
        snapshotFlow { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 }
            .collect { if (!it) avatarFlight?.profileLanding = null }
    }
    ProfilePageLayout(navigate, onSettings, public = onBack != null, loading = state.loading, reload = vm::reload, onBack = onBack) { topInset ->
    MusicPullToRefresh(state.loading, vm::reload, Modifier.fillMaxSize(), enabled = onBack != null) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val isDualPane = maxWidth >= 820.dp && user != null
    val leftWidth = (maxWidth * 0.35f).coerceIn(320.dp, 384.dp)
    val identityCard: @Composable () -> Unit = {
        if (user != null) {
            Card(Modifier.testTag("profile_identity").fillMaxWidth().padding(bottom = 16.dp)) {
                val colors = COUITheme.colorScheme
                val pageActive = io.github.currencortex.music.ui.component.LocalMusicPageActive.current
                val containerSettled = io.github.currencortex.music.ui.component.LocalPageContainerSettled.current
                val videoActive = pageActive && containerSettled && (isDualPane || listState.firstVisibleItemIndex <= 1)
                val avatarSize = 72.dp
                val ringSize = avatarSize + 7.dp
                val overlap = 70.dp
                ProfileHeroHeader(
                    overlap = overlap,
                    banner = {
                        ProfileBannerHero(
                            model = bannerUrl,
                            onClick = if (bannerUrl != null) ({
                                preview = BannerPreview(bannerUrl, isVideoBanner)
                            }) else pickBanner,
                            isVideo = isVideoBanner,
                            showVideo = preview == null,
                            httpClient = vm.container.mediaHttpClient,
                            videoCache = vm.container.bannerVideoCache,
                            videoActive = videoActive,
                            modifier = Modifier.testTag("profile_banner"),
                        )
                    },
                    overlay = {
                        ProfileCenteredAvatar(
                            user = user,
                            container = vm.container,
                            avatarSize = avatarSize,
                            ringSize = ringSize,
                            listState = listState,
                            avatarFlight = avatarFlight,
                            onClick = { avatarPreview = true },
                        )
                    },
                )
                Column(Modifier.fillMaxWidth().padding(start = 18.dp, top = 8.dp, end = 18.dp, bottom = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(user.nickname.ifBlank { user.username }, style = MusicTheme.typography.pageTitle,
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (user.role != null || user.level != null || user.title.isNotBlank()) {
                        FlowRow(Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            UserRoleBadge(user.role)
                            UserLevelBadge(user.level)
                            UserTitleBadge(user.title)
                        }
                    }
                    UserIdentityDetails("", user.ipRegion, centered = true)
                    Text(
                        text = if (state.loading && state.profile == null) "正在加载资料…" else user.bio.ifBlank { "还没有填写简介" },
                        modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth).padding(top = 2.dp).then(
                            if (privateOwnProfile) Modifier
                                .testTag("edit_profile")
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = !busy && state.profile != null, role = Role.Button) { vm.dialog.value = "edit" }
                                .semantics { contentDescription = "编辑简介" }
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                            else Modifier,
                        ),
                        style = MusicTheme.typography.bodyCompact,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = colors.labelSecondaryVariant,
                    )
                }
                if (state.profile?.stat != null) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(0.5.dp).background(colors.divider.copy(alpha = 0.55f)))
                }
                state.profile?.stat?.let { stats ->
                    ProfileStatsBlock(stats,
                        likesLabel = if (privateOwnProfile) "喜欢" else "点赞",
                        likesValue = if (privateOwnProfile) platformLikedCount?.toString() ?: "—" else "${stats.likes}",
                        onLikes = if (privateOwnProfile && platform != MusicPlatform.BILIBILI) ({ navigate(when (platform) {
                            MusicPlatform.QQ_MUSIC -> "qq/likes"
                            MusicPlatform.KUGOU -> "kugou/likes"
                            MusicPlatform.QISHUI -> "qishui/likes"
                            MusicPlatform.BILIBILI -> "bili/likes"
                            MusicPlatform.NETEASE -> "lib/likes"
                        }) }) else null,
                        onListening = if (privateOwnProfile) ({ navigate("user/listening") }) else null)
                }
            }
        }
    }
    val secondaryItems: LazyListScope.() -> Unit = {
        if (user != null) {
            if (user.id > 0) item("posts") {
                ProfileCardGroup("社区") {
                    CardListGroup {
                        item {
                            ProfileDestination(
                                if (privateOwnProfile) "我的帖子" else "TA 的帖子",
                                if (privateOwnProfile) "查看与管理已发布的动态" else "查看 TA 发布的动态",
                                COUIIcons.Community,
                                "profile_posts_entry",
                                iconColor = COUITheme.colorScheme.blue,
                            ) { navigate("user/posts/${user.id}") }
                        }
                    }
                }
            }
            if (privateOwnProfile) {
                item("library") { ProfileLibrarySection(navigate, platform, showLikes = !privateOwnProfile) }
                item("services") { ProfileServicesSection(navigate, tasksEnabled == true,
                    navidromeConfigured = navidromeAccount.configured, embyConfigured = embyAccount.configured,
                    service = musicAccounts(vm.container).first { it.platform == platform }) }
                item("account") { ProfileAccountSection(navigate) }
            }
            if (platform == MusicPlatform.NETEASE || !privateOwnProfile) {
                state.profile?.activeListening?.let { activeListening -> item("current_song") {
                    ProfileCardGroup("当前在听") {
                        ProfileListeningStatusContent(
                            listening = activeListening,
                            playableSong = state.profile.playableCurrentSong,
                            onPlay = { song -> play(listOf(song), 0) },
                            onNext = { song -> vm.container.playerController.add(song, true) },
                            onQueue = { song -> vm.container.playerController.add(song) },
                        )
                    }
                } }
                val recent = state.profile?.recent.orEmpty().map { it.toDomain() }
                if (recent.isNotEmpty()) item("recent_header") {
                    PreferenceCategory(title = "最近听过", marginStartType = PreferenceCategoryMarginStartType.Small)
                }
                itemsIndexed(recent, key = { _, song -> "recent-${song.id}" }) { index, song ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(bottom = if (index == recent.lastIndex) 16.dp else 0.dp)
                            .clip(groupedCardItemShape(index, recent.size))
                            .background(COUITheme.colorScheme.cardBackground),
                    ) {
                        if (index > 0) SettingsDivider(80.dp)
                        Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                            SongRow(SongRowUi(song), { play(recent, index) },
                                { vm.container.playerController.add(song, true) },
                                { vm.container.playerController.add(song) })
                        }
                    }
                }
                val lists = state.profile?.playlists.orEmpty()
                if (lists.isNotEmpty()) item("playlists_group") {
                    ProfileCardGroup(if (privateOwnProfile) "我的歌单" else "公开歌单") {
                        CardListGroup {
                            lists.forEach { list ->
                                item(key = "playlist-${list.source}-${list.id}") {
                                    ArrowPreference(
                                        title = list.name,
                                        summary = MusicTextFormat.joinMetadata(
                                            MusicTextFormat.valueWithUnit(list.count, "首"),
                                            if (list.source in setOf("ncm", "netease")) "网易云" else null,
                                        ),
                                        startAction = { MusicCover(list.cover, Modifier.size(48.dp), cornerRadius = 12.dp) },
                                        onClick = {
                                            navigate("lib/${if (list.source == "netease") "ncmplaylist" else "playlist"}/${list.id}")
                                        },
                                        modifier = Modifier.testTag("profile_playlist_${list.id}"),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        state.sectionErrors.forEach { item { SettingsHint(it, error = true) } }
    }
    if (isDualPane) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            SpringLazyColumn(
                Modifier.width(leftWidth).fillMaxHeight(),
                contentPadding = PaddingValues(top = topInset + 8.dp, bottom = 32.dp + bottomInset),
            ) {
                item("identity_pane") { identityCard() }
            }
            SpringLazyColumn(
                Modifier.weight(1f).fillMaxHeight().testTag("profile_screen"),
                state = listState,
                contentPadding = PaddingValues(top = topInset + 8.dp, bottom = 32.dp + bottomInset),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                rootMotionItems { secondaryItems() }
            }
        }
    } else {
        SpringLazyColumn(Modifier.fillMaxSize().testTag("profile_screen"), state = listState, contentPadding = PaddingValues(start = 16.dp, top = topInset + 8.dp, end = 16.dp, bottom = 32.dp + bottomInset),
            verticalArrangement = Arrangement.spacedBy(0.dp)) {
            rootMotionItems {
                if ((state.loading || account.loading) && user == null) item { LoadingProfileCard(Modifier.padding(bottom = 16.dp)) }
                if (user != null) item("identity") { identityCard() }
                secondaryItems()
            }
        }
    }
    }
    }
    }
    if (avatarPreview && user != null) AvatarPreviewDialog(user, vm.container,
        onDismiss = { avatarPreview = false },
        onChange = if (privateOwnProfile && !busy) ({ picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) else null,
        onDecorations = if (privateOwnProfile) ({ avatarPreview = false; navigate("user/decorations") }) else null)
    preview?.let { media ->
        ProfileBannerPreviewDialog(
            source = media.url,
            isVideo = media.isVideo,
            onDismiss = { preview = null },
            httpClient = vm.container.mediaHttpClient,
            videoCache = vm.container.bannerVideoCache,
            onChange = pickBanner,
        )
    }
    if (privateOwnProfile) when (val draft = bannerDraft) {
        is ProfileViewModel.BannerDraft.Image -> ProfileBannerCropDialog(
            uri = draft.uri,
            original = draft.original,
            policy = draft.policy,
            busy = busy,
            onCancel = vm::dismissBanner,
            onSave = { crop, useLossless -> vm.saveBanner(context, crop, useLossless) },
        )
        is ProfileViewModel.BannerDraft.Video -> ProfileBannerVideoDialog(
            uri = draft.uri,
            info = draft.info,
            maxDurationMs = draft.policy.maxVideoDurationMs,
            busy = busy,
            statusText = bannerStatus,
            onCancel = vm::dismissBanner,
            allowsOriginalAudio = draft.policy.allowsOriginalMedia,
            onSave = { startMs, endMs, keepAudio -> vm.saveVideoBanner(context, startMs, endMs, keepAudio) },
        )
        null -> Unit
    }
}

/** Accounts and security are one page: switching accounts and changing credentials are the same job. */
@Composable fun AccountSecurityScreen(vm: ProfileViewModel, auth: AuthViewModel, add: () -> Unit, onBack: (() -> Unit)? = null) {
    val container = vm.container
    val accounts by container.accountRepository.savedAccounts.collectAsStateWithLifecycle()
    val account by container.accountRepository.state.collectAsStateWithLifecycle()
    val state by auth.state.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val colors = COUITheme.colorScheme
    var removing by remember { mutableStateOf<io.github.currencortex.music.data.auth.SavedAccount?>(null) }
    var protection by remember { mutableStateOf<String?>(null) }
    MusicSubpage("账号与安全", "security_page", onBack, actions = {
        MusicTextAction("添加账号", add, Modifier.testTag("add_account"), enabled = !state.loading)
    }) { topInset ->
    SpringLazyColumn(Modifier.fillMaxSize().testTag("security_screen"),
        contentPadding = musicScrollPadding(PaddingValues(16.dp, topInset + 8.dp, 16.dp, 32.dp)),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { SettingsListHeader("已保存账号") }
        item { SettingsGroup {
            accounts.forEachIndexed { index, saved ->
                if (index > 0) SettingsDivider(68.dp)
                val active = saved.id == account.account?.id && saved.server == container.accountRepository.server
                SettingsPreference(saved.nickname.ifBlank { saved.username },
                    accountRowSubtitle(saved.nickname, saved.username, saved.server),
                    leading = { UserAvatar(ProfileUser(id = saved.id, avatar = saved.avatar), container, 40.dp, reserveOverlay = false) },
                    trailing = {
                        if (active) SettingsSelectionCheck(true, Modifier.testTag("current_account_${saved.id}"))
                    }, footer = if (active) null else ({
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MusicTextAction("切换", { auth.switch(saved.key) },
                                Modifier.testTag("switch_account_${saved.id}"), enabled = !state.loading)
                            MusicTextAction("移除", { removing = saved },
                                Modifier.testTag("remove_account_${saved.id}"), enabled = !state.loading, destructive = true)
                        }
                    }))
            }
            if (accounts.isEmpty()) SettingsHint("本机还没有保存的账号")
        } }
        item { SettingsListHeader("安全") }
        item { SettingsGroup {
            MusicDestinationRow("登录密保", { protection = "question" }, Modifier.testTag("open_security_question"),
                "设置或关闭登录密保问题", enabled = !busy && account.account != null)
            SettingsDivider()
            MusicDestinationRow("验证器", { protection = "totp" }, Modifier.testTag("open_authenticator"),
                "绑定、关闭与查看恢复码剩余数量", enabled = !busy && account.account != null)
            SettingsDivider()
            MusicDestinationRow("修改密码", { vm.dialog.value = "password" }, Modifier.testTag("open_password"),
                "登录密码至少 6 位", enabled = !busy)
            SettingsDivider()
            MusicDestinationRow("退出登录", { vm.dialog.value = "logout" }, Modifier.testTag("open_logout"),
                "仅移除本机凭据，其他已保存账号保留", enabled = !busy)
        } }
        state.message?.let { item { SettingsHint(it) } }
        if (state.loading) item { SettingsHint("正在验证账号…") }
    }
    }
    SettingsUiScope {
    protection?.let { kind -> io.github.currencortex.music.feature.auth.LoginProtectionDialog(container,
        questionMode = kind == "question", onDismiss = { protection = null }) }
    removing?.let { saved -> MusicDialog("移除已保存账号？", { removing = null }) {
        Text(saved.nickname.ifBlank { saved.username }, style = MusicTheme.typography.subsectionTitle)
        Text("仅移除本机凭据，账号本身不受影响。", style = MusicTheme.typography.bodySecondary, color = colors.labelSecondaryVariant)
        MusicDialogButton("确认移除", onClick = { removing = null; auth.removeSaved(saved.key) },
            modifier = Modifier.testTag("confirm_remove_account"))
    } }
    }
}

@Composable fun ProfileDialogs(vm: ProfileViewModel, auth: AuthViewModel) {
    val dialog by vm.dialog.collectAsStateWithLifecycle()
    val state by vm.state.collectAsPageState()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val avatar by vm.avatar.collectAsStateWithLifecycle()
    val context = LocalContext.current
    fun close() { if (!busy) { vm.dialog.value = null; vm.avatar.value = null } }
    SettingsUiScope {
    when (dialog) {
        "edit" -> state.profile?.user?.let { user ->
            var nickname by rememberSaveable(user.id) { mutableStateOf(user.nickname) }
            var bio by rememberSaveable(user.id) { mutableStateOf(user.bio) }
            var visible by rememberSaveable(user.id) { mutableStateOf(user.visible) }
            MusicDialog("编辑资料", ::close) {
                Text("昵称", style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
                TextField(nickname, { nickname = it }, singleLine = true, modifier = Modifier.fillMaxWidth().then(Modifier.testTag("profile_nickname")))
                Text("简介", style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
                TextField(bio, { bio = it }, modifier = Modifier.fillMaxWidth().then(Modifier.testTag("profile_bio")))
                visible?.let { current -> SettingsSwitch("在用户广场公开资料", current, { visible = it }) }
                MusicDialogButton("保存", onClick = { vm.update(nickname, bio, visible) }, enabled = nickname.isNotBlank() && !busy,
                    modifier = Modifier.testTag("save_profile"))
            }
        }
        "avatar" -> avatar?.let { uri -> AvatarCropDialog(uri, busy, ::close) { crop ->
            vm.upload(context.contentResolver, crop)
        } }
        "password" -> {
            val deadline by vm.passwordCodeUntil.collectAsStateWithLifecycle()
            io.github.currencortex.music.feature.auth.PasswordDialog(false, busy, deadline, ::close,
                onSendCode = { vm.passwordCode() }, onSubmit = { _, credential, new, usingCode ->
                    if (usingCode) vm.passwordWithEmailCode(credential, new) else vm.password(credential, new)
                })
        }
        "logout" -> MusicDialog("退出当前账号？", ::close) {
            Text("会移除本机保存的当前账号凭据，其他已保存账号保留。", style = MusicTheme.typography.bodySecondary,
                color = COUITheme.colorScheme.labelSecondaryVariant)
            MusicDialogButton("确认退出", onClick = { vm.container.playerController.pause(); vm.dialog.value = null; auth.logout() })
        }
    }
}
}

/** Centers the profile avatar ring in the banner seam and reports its stationary landing rect inside RootMotionItem. */
@Composable
private fun ProfileCenteredAvatar(
    user: ProfileUser,
    container: AppContainer,
    avatarSize: Dp,
    ringSize: Dp,
    listState: LazyListState,
    avatarFlight: AvatarFlightState?,
    onClick: () -> Unit,
) {
    val placement = LocalRootTabPlacement.current
    val density = LocalDensity.current
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.size(ringSize).background(COUITheme.colorScheme.cardBackground, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.testTag("my_profile_avatar")
                    .clickable(role = Role.Button, onClick = onClick)
                    .semantics { contentDescription = "查看头像" }
                    .onGloballyPositioned {
                        val center = (placement?.landingBounds(it) ?: it.boundsInRoot()).center
                        val radius = with(density) { (avatarSize / 2).toPx() }
                        val landing = Rect(center - Offset(radius, radius), center + Offset(radius, radius))
                        val atTop = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
                        if (atTop) avatarFlight?.profileLanding = landing
                        if (avatarFlight?.returning != true && (avatarFlight?.active != true || atTop)) {
                            avatarFlight?.destination = landing
                        }
                    }
                    .graphicsLayer { alpha = if (avatarFlight?.active == true) 0f else 1f },
            ) {
                UserAvatar(user, container, avatarSize, reserveOverlay = false, flightState = avatarFlight)
            }
        }
    }
}

/** Places the overlapping avatar/actions across the bottom edge of the banner without extra gaps. */
@Composable
private fun ProfileHeroHeader(
    overlap: Dp,
    banner: @Composable () -> Unit,
    overlay: @Composable () -> Unit,
) {
    Layout(
        content = {
            banner()
            overlay()
        },
    ) { measurables, constraints ->
        val bannerPlaceable = measurables[0].measure(constraints)
        val overlayPlaceable = measurables[1].measure(constraints.copy(minHeight = 0))
        val overlapPx = overlap.roundToPx().coerceIn(0, bannerPlaceable.height)
        val overlayY = bannerPlaceable.height - overlapPx
        val totalHeight = maxOf(bannerPlaceable.height, overlayY + overlayPlaceable.height)
        layout(constraints.maxWidth, totalHeight) {
            bannerPlaceable.placeRelative(0, 0)
            overlayPlaceable.placeRelative(0, overlayY)
        }
    }
}

private fun groupedCardItemShape(index: Int, count: Int): Shape {
    val radius = CardDefaults.CornerRadius
    val top = if (index == 0) radius else 0.dp
    val bottom = if (index == count - 1) radius else 0.dp
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

/** The account row keeps the nickname as title; the username joins the subtitle only when distinct. */
internal fun accountRowSubtitle(nickname: String, username: String, server: String): String {
    val usernameLine = username.takeIf { nickname.isNotBlank() && it.isNotBlank() && it != nickname }
        ?.let { "用户名 $it" }
    return listOfNotNull(usernameLine, server).joinToString(" · ")
}
