// SPDX-License-Identifier: GPL-3.0-only
// CurrentMusicX tablet components, macOS platform adapters.
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.semantics.*
import io.github.currencortex.music.ui.theme.*
import io.github.currencortex.music.feature.player.*
import io.github.currencortex.music.feature.lyrics.ui.AppleMusicLyrics
import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import io.github.currencortex.music.data.settings.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.runtime.*
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import io.github.currencortex.music.ui.component.nativeui.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import androidx.compose.ui.awt.ComposeWindow
import io.github.currencortex.music.core.media.PlaybackMode
import java.awt.Frame
import java.awt.Dimension
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.*
import java.io.File
import kotlinx.coroutines.*
import kotlin.math.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.*
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.runtime.saveable.rememberSaveable
import io.github.currencortex.music.ui.component.miuix.animation.DampedDragAnimation
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.suqi8.coui.kmp.squircle.*
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.theme.darkColorScheme
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.preference.PreferenceCategory
import io.github.suqi8.coui.kmp.preference.PreferenceCategoryMarginStartType
import com.materialkolor.hct.Hct
@Composable internal fun desktopColors(light:Boolean=LocalDesktopLight.current)=remember(light) {
    val dark=!light
    val base=if(dark)darkColorScheme() else io.github.suqi8.coui.kmp.theme.lightColorScheme()
    val seed=Hct.fromInt(0xFF007AFF.toInt())
    val colorful=true
        fun tone(hue: Double, chroma: Double, value: Double) =
            Color(Hct.from(hue, chroma, value.coerceIn(0.0, 100.0)).toInt())
        val accentTone = if (dark) (seed.tone + 3).coerceIn(50.0, 75.0) else seed.tone.coerceIn(35.0, 60.0)
        val primary = if (colorful) tone(seed.hue, seed.chroma, accentTone) else base.primary
        val onPrimary = if (colorful) {
            if (accentTone <= 60) Color.White else tone(seed.hue, seed.chroma, 10.0)
        } else base.onPrimary
        val page = when {
            dark && false -> Color.Black
            dark -> Color(0xFF0F1011)
            else -> Color(0xFFF2F5F7)
        }
        val card = if (dark) Color(0xFF1B1C1D) else Color.White
        val block = if (dark) Color(0xFF242526) else Color(0xFFF7F9FA)
        val inset = if (dark) Color(0xFF2B2C2D) else Color(0xFFE8EDF0)
        val container = tone(seed.hue, min(seed.chroma, 48.0), if (dark) 30.0 else 90.0)
        val label = if (dark) Color(0xFFF5F5F5) else Color(0xFF191B1C)
        val tint = container.copy(alpha = if (dark) .25f else .15f)
        base.copy(
            primary = primary,
            onPrimary = onPrimary,
            primaryText = tone(seed.hue, min(seed.chroma, 48.0), if (dark) 90.0 else 30.0),
            labelTheme = primary,
            link = primary,
            disable = primary.copy(alpha = .35f),
            containerTheme = container,
            containerThemeHalftone = tint,
            textColorHighlight = tint,
            secondary = tint,
            secondaryVariant = tint,
            secondaryContainer = container.copy(alpha = if (dark) .30f else .20f),
            disabledSliderThumb = primary.copy(alpha = .35f),
            labelOnColor = onPrimary,
            sliderBackground = block,
            background = page,
            backgroundElevated = page,
            backgroundElevatedWithCard = page,
            backgroundWithCard = page,
            surface = card,
            surfaceTop = block,
            surfaceWithCard = card,
            bar = card,
            bottomBar = card,
            card = card,
            cardBackground = card,
            cardPressed = block,
            divider = if (dark) Color(0x1FFFFFFF) else Color(0x14000000),
            outline = if (dark) Color(0x33FFFFFF) else Color(0x1F000000),
            surfaceContainerHighest = inset,
            labelPrimary = label,
            labelPrimaryVariant = label.copy(alpha = base.labelPrimaryVariant.alpha),
            labelSecondary = label.copy(alpha = base.labelSecondary.alpha),
            labelSecondaryVariant = label.copy(alpha = base.labelSecondaryVariant.alpha),
            labelTertiary = label.copy(alpha = base.labelTertiary.alpha),
            labelQuaternary = label.copy(alpha = base.labelQuaternary.alpha),
        )
    }

private val LocalSideRailAvatarDocked=staticCompositionLocalOf { true }
internal val LocalWideHeaderLyrics=staticCompositionLocalOf<(@Composable ()->Unit)?> { null }
@Composable fun HomeBrandTitle(){
 androidx.compose.foundation.text.BasicText("Current Music",style=TextStyle(fontFamily=LocalAppFont.current,fontSize=24.sp,lineHeight=30.sp,fontWeight=FontWeight.SemiBold,color=COUITheme.colorScheme.labelPrimary))
}
internal val SettingsToolbarHeight=72.dp
@Composable internal fun SettingsRootTopBar(title:String,modifier:Modifier=Modifier,
    titleContent:(@Composable ()->Unit)?=null,
    centerContent:(@Composable RowScope.()->Unit)?=null,
    actions:@Composable RowScope.()->Unit={}) {
    Box(modifier.fillMaxWidth().statusBarsPadding()) {
        Box {
        Row(Modifier.fillMaxWidth().height(SettingsToolbarHeight).padding(horizontal=16.dp)
            ,verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            if(centerContent!=null) {
                if(titleContent!=null)Box{titleContent()}
                else Text(title,Modifier.semantics {heading()},fontSize=24.sp,lineHeight=30.sp,
                    fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis,
                    color=COUITheme.colorScheme.labelPrimary)
                centerContent()
            } else {
                if(titleContent!=null)Box(Modifier.weight(1f)){titleContent()}
                else Text(title,Modifier.weight(1f).semantics {heading()},fontSize=24.sp,lineHeight=30.sp,
                    fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis,
                    color=COUITheme.colorScheme.labelPrimary)
            }
            actions()
        }
        }
    }
}
internal data class HomeShortcutItem(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val tag: String,
    val onClick: () -> Unit,
)

internal fun defaultHomeShortcuts(
    navigate: (String) -> Unit,
    inRoom: Boolean,
    likesRoute: String = "lib/likes",
    playlistsRoute: String = "lib/playlists",
    fourthTitle: String? = null,
    fourthSubtitle: String? = null,
    fourthIcon: ImageVector = MusicIcons.Headphones,
    fourthTag: String = "open_rooms",
    fourthRoute: String = "room/list",
): List<HomeShortcutItem> = listOf(
    HomeShortcutItem("我喜欢", "红心收藏歌曲", MusicIcons.Heart, "open_likes") { navigate(likesRoute) },
    HomeShortcutItem("歌单", "自建与收藏", MusicIcons.List, "open_playlists") { navigate(playlistsRoute) },
    HomeShortcutItem("听歌识曲", "识别身边旋律", MusicIcons.Microphone, "open_recognition") { navigate("lib/recognition") },
    HomeShortcutItem(
        title = fourthTitle ?: if (inRoom) "回到房间" else "一起听",
        subtitle = fourthSubtitle ?: if (inRoom) "继续同步播放" else "与好友同频",
        icon = fourthIcon,
        tag = fourthTag,
    ) { navigate(fourthRoute) },
)

/**
 * Single-row wide Home top bar that pairs the brand wordmark, centered search capsule, and live
 * synced lyrics capsule (once the profile avatar moves to the right DuoSideRail) on one line.
 */
@Composable
internal fun HomeRootTopBar(
    toolbarTag: String,
    inlineSearch: Boolean,
    searchBar: @Composable () -> Unit,
    avatar: @Composable RowScope.() -> Unit,
) {
    val avatarDockedInRail = inlineSearch && LocalSideRailAvatarDocked.current
    val wideLyrics = LocalWideHeaderLyrics.current
    SettingsRootTopBar(
        title = "Current Music",
        modifier = Modifier.testTag(toolbarTag),
        titleContent = { HomeBrandTitle() },
        centerContent = if (inlineSearch) {
            {
                Box(
                    Modifier.weight(1f).padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.widthIn(max = if (avatarDockedInRail) 460.dp else 520.dp).fillMaxWidth()) {
                        searchBar()
                    }
                }
            }
        } else null,
        actions = {
            if (avatarDockedInRail) {
                wideLyrics?.invoke()
            } else {
                avatar()
            }
        },
    )
}

/**
 * Asymmetric 2-column iPhone Duo bento header:
 * Left pane hosts the interactive 3D Daily Recommendation deck inside a squircle card;
 * Right pane pairs the Personal Roaming quick-launcher with a 2x2 tactile shortcuts grid.
 */
@Composable
internal fun HomeWideHeroBento(
    hero: @Composable () -> Unit,
    roaming: @Composable () -> Unit,
    recommendations: @Composable ColumnScope.() -> Unit,
    modifier: Modifier = Modifier,
    footer: (@Composable () -> Unit)? = null,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Measure the hero pane first (avoiding IntrinsicSize queries on BoxWithConstraints inside
        // DailyRecommendationHero), then match the right bento pane to the hero's exact height.
        Layout(
            content = {
                SettingsGroup(Modifier.heightIn(min = 350.dp)) {
                    hero()
                }
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    roaming()
                    recommendations()
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { measurables, constraints ->
            val gapPx = 16.dp.roundToPx()
            val totalWidth = constraints.maxWidth.coerceAtLeast(0)
            val usableWidth = (totalWidth - gapPx).coerceAtLeast(0)
            val leftWidth = (usableWidth * .54f).toInt().coerceAtLeast(0)
            val rightWidth = (usableWidth - leftWidth).coerceAtLeast(0)
            val leftPlaceable = measurables[0].measure(
                Constraints(
                    minWidth = leftWidth,
                    maxWidth = leftWidth,
                    minHeight = 0,
                    maxHeight = constraints.maxHeight,
                ),
            )
            val rightHeight = leftPlaceable.height.coerceIn(0, constraints.maxHeight)
            val rightPlaceable = measurables[1].measure(
                Constraints.fixed(rightWidth, rightHeight),
            )
            val height = maxOf(leftPlaceable.height, rightPlaceable.height)
            layout(totalWidth, height) {
                leftPlaceable.placeRelative(0, 0)
                rightPlaceable.placeRelative(leftWidth + gapPx, 0)
            }
        }
        footer?.invoke()
    }
}

@Composable
internal fun HomeShortcutTileGrid(
    items: List<HomeShortcutItem>,
    modifier: Modifier = Modifier,
) {
    val rows = remember(items) { items.chunked(2) }
    Column(
        modifier = modifier.testTag("home_shortcuts"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        rows.forEach { row ->
            Row(
                Modifier.fillMaxWidth().weight(1f, fill = true),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                row.forEach { item ->
                    HomeShortcutBentoTile(item, Modifier.weight(1f).fillMaxHeight())
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun HomeShortcutBentoTile(item: HomeShortcutItem, modifier: Modifier = Modifier) {
    val colors = COUITheme.colorScheme
    ElasticPress(
        modifier.testTag(item.tag).pointerGlow().clickable(
            role = Role.Button,
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = item.onClick,
        ),
    ) {
        Row(
            Modifier.fillMaxSize().macSquircleSurface(
                color = colors.cardBackground,
                cornerRadius = 20.dp,
                weight = SquircleDefaults.Weight,
            ).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(40.dp).clip(CircleShape)
                    .background(colors.primary.copy(alpha = .12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(item.icon, null, Modifier.size(20.dp), tint = colors.primary)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    item.title,
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = colors.labelPrimary,
                )
                if (item.subtitle.isNotBlank()) {
                    Text(
                        item.subtitle,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = colors.labelSecondaryVariant,
                    )
                }
            }
        }
    }
}

internal fun computeArtworkCardWidth(availableWidth: Dp): Dp {
    if (availableWidth < 600.dp) {
        return ((availableWidth - 64.dp) / 2.5f).coerceAtLeast(124.dp)
    }
    val contentWidth = (availableWidth - 48.dp).coerceAtLeast(320.dp)
    // Fit 3.5..7.5 cards smoothly across wide shelves with crisp 152..176dp tile sizing.
    val idealTile = if (availableWidth >= 1200.dp) 168.dp else 158.dp
    val approxCards = (contentWidth / (idealTile + 12.dp)).toInt().coerceIn(3, 8)
    val fitted = (contentWidth - 12.dp * approxCards) / (approxCards + 0.35f)
    return fitted.coerceIn(148.dp, 178.dp)
}
@Composable internal fun SettingsGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
        Column(modifier.fillMaxWidth().macSquircleSurface(
            color = COUITheme.colorScheme.cardBackground,
            cornerRadius = 24.dp,
            weight = SquircleDefaults.Weight,
        )) {
            Column(content = content)
        }
    }
@Composable internal fun SettingsPreference(title: String, summary: String? = null, modifier: Modifier = Modifier,
    enabled: Boolean = true, onClick: (() -> Unit)? = null, role: Role = Role.Button,
    leading: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null) {
    val interactions = remember { MutableInteractionSource() }
    val ink = COUITheme.colorScheme.labelPrimary
    Column(modifier.fillMaxWidth().then(if (onClick != null) Modifier.pointerGlow(enabled).clickable(
        enabled = enabled, role = role, interactionSource = interactions, indication = null, onClick = onClick,
    ) else Modifier)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            leading?.invoke()
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = 17.sp, lineHeight = 22.sp, color = ink.copy(alpha = if (enabled) 1f else .38f))
                summary?.takeIf { it.isNotBlank() }?.let {
                    Text(it, fontSize = 13.sp, lineHeight = 18.sp,
                        color = COUITheme.colorScheme.labelSecondaryVariant.let { color ->
                            color.copy(alpha = color.alpha * (if (enabled) 1f else .45f))
                        })
                }
            }
            if (trailing != null) trailing()
            else if (onClick != null && role == Role.Button) Icon(
                MusicIcons.Forward,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = COUITheme.colorScheme.labelTertiary,
            )
        }
        footer?.let { Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) { it() } }
    }
}
@Composable fun MusicTransportButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, playing: Boolean = false, direction: Int = 0, prominent: Boolean = false) {
    val color = if (prominent) COUITheme.colorScheme.labelOnColor else COUITheme.colorScheme.labelPrimary
    val ink = color.copy(alpha = if (enabled) 1f else .3f)
    Box(modifier.size(if (prominent) 64.dp else 48.dp)
        .clip(CircleShape).background(if (prominent) COUITheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent, CircleShape)
        .pointerGlow(enabled).clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = label; if (!enabled) disabled() },
        contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(if (prominent) 28.dp else 22.dp)) {
            if (playing && direction == 0) {
                drawRect(ink, Offset(size.width * .22f, size.height * .16f), Size(size.width * .18f, size.height * .68f))
                drawRect(ink, Offset(size.width * .60f, size.height * .16f), Size(size.width * .18f, size.height * .68f))
            } else {
                val path = Path().apply {
                    if (direction < 0) { moveTo(size.width * .78f, size.height * .14f); lineTo(size.width * .25f, size.height * .5f); lineTo(size.width * .78f, size.height * .86f) }
                    else { moveTo(size.width * .22f, size.height * .14f); lineTo(size.width * .78f, size.height * .5f); lineTo(size.width * .22f, size.height * .86f) }
                    close()
                }
                drawPath(path, ink)
                if (direction != 0) drawRect(ink, Offset(size.width * if (direction > 0) .8f else .12f, size.height * .14f), Size(size.width * .08f, size.height * .72f))
            }
        }
    }
}
@Composable internal fun SettingsListHeader(title: String, modifier: Modifier = Modifier,
    marginStartType: PreferenceCategoryMarginStartType = PreferenceCategoryMarginStartType.Large,
    actions: @Composable RowScope.() -> Unit = {}) {
    PreferenceCategory(
        title = title,
        modifier = modifier,
        marginStartType = marginStartType,
        endWidget = actions,
    )
}
@Composable internal fun HomeSectionHeader(title: String, action: String, onClick: () -> Unit) {
    SettingsListHeader(title) {
        GlassActionButton(action, onClick, fillWidth = false, minHeight = 36.dp)
    }
}

@Composable internal fun HomePersonalRoamingEntry(onOpen: () -> Unit, guessYouLike: Boolean = false) {
    SettingsGroup {
        SettingsPreference(if (guessYouLike) "猜你喜欢" else "私人漫游",
            if (guessYouLike) "推荐歌曲" else "按你的喜好，连续听点好音乐",
            Modifier.testTag("open_personal_roaming"), onClick = onOpen,
            leading = { Icon(MusicIcons.Headphones, null, Modifier.size(24.dp), tint = COUITheme.colorScheme.primary) },
            trailing = { MusicTransportButton(if (guessYouLike) "播放推荐歌曲" else "打开私人漫游", onOpen) })
    }
}
@Composable fun GlassActionButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    primary: Boolean = false, destructive: Boolean = false, enabled: Boolean = true,
    minHeight: Dp = 44.dp, backdrop: Backdrop? = LocalGlassBackdrop.current, fillWidth:Boolean=true) {
    val colors = COUITheme.colorScheme
    val press = rememberElasticPressState()
    val fill = if (destructive) colors.error else colors.primary
    val ink = if(destructive)Color.White else if(primary)colors.labelOnColor else colors.labelPrimary
    ElasticPress(modifier.clip(CircleShape).clickable(enabled=enabled,role=Role.Button,
        interactionSource=remember{MutableInteractionSource()},indication=LocalIndication.current,onClick=onClick), enabled, press) {
        Box(Modifier.then(if(fillWidth)Modifier.fillMaxWidth()else Modifier).heightIn(min = minHeight).clip(CircleShape)
            .then(if (primary || destructive) Modifier.glassSurface(backdrop, CircleShape, tint = fill,glow={press.amount})
                else Modifier.glassSurface(backdrop, CircleShape,glow={press.amount}))
            .drawBehind { drawRect(ink.copy(alpha = .06f * press.amount.coerceIn(0f, 1f))) }
            .padding(horizontal = 16.dp, vertical = 11.dp), contentAlignment = Alignment.Center) {
            Text(label, color = ink.copy(alpha = if (enabled) 1f else .38f), fontSize = 15.sp,
                lineHeight = 20.sp, fontWeight = FontWeight.Medium)
        }
    }
}
@Composable internal fun MusicArtworkCard(cover: String, title: String, subtitle: String,
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, pixels: Int = 320,
    onLongClick: ((Rect) -> Unit)? = null, longClickLabel: String = "预览歌曲与操作",
    playlistTransition: Boolean = false) {
    val open=onClick
    var coverBounds by remember { mutableStateOf(Rect.Zero) }
    val density = LocalDensity.current
    val coverInset = with(density) { 10.dp.toPx() }
    // Font fallback (notably Japanese) can change measured text height despite minLines.
    // Reserve the same scaled line boxes for every card, including short/empty labels.
    // Include fallback-font top/bottom extents so a two-line Japanese title is not
    // ellipsized down to one line just to fit the shared slot.
    val titleHeight = with(density) { 20.sp.toDp() * 2 + 8.sp.toDp() }
    val subtitleHeight = with(density) { 20.sp.toDp() }
    val labelStyle = COUITheme.textStyles.bodyXL.copy(

        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    )
    val interactions = remember { MutableInteractionSource() }
    val click = if (onLongClick == null) Modifier.pointerGlow(enabled).clickable(enabled = enabled, role = Role.Button,
        interactionSource = interactions, indication = null, onClick = open)
    else Modifier.pointerGlow(enabled).combinedClickable(enabled = enabled, role = Role.Button,
        interactionSource = interactions, indication = null, onClick = open,
        onLongClickLabel = longClickLabel, onLongClick = { if (!coverBounds.isEmpty) onLongClick(coverBounds) })
    // Measure from the resting container, outside ElasticPress's animated child layer.
    // The pressed cover bounds would otherwise become the return target and snap on dismissal.
    ElasticPress(modifier.then(click).onGloballyPositioned { coordinates ->
        coverBounds = Rect(
            coordinates.localToWindow(Offset(coverInset, coverInset)),
            coordinates.localToWindow(Offset(coordinates.size.width - coverInset,
                coordinates.size.width - coverInset)),
        )
    }, enabled = enabled) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(COUITheme.colorScheme.cardBackground)
            .padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            DeckArtwork(cover,Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)))
            Text(title, Modifier.height(titleHeight), color=COUITheme.colorScheme.labelPrimary, style = labelStyle,
                fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium,
                minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, Modifier.height(subtitleHeight), style = labelStyle, fontSize = 12.sp, lineHeight = 16.sp,
                color = COUITheme.colorScheme.labelSecondaryVariant, minLines = 1, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
    }
}
/** The page and mini player reserve this strip; the actual floating panel is narrower. */
internal val SideNavigationSpace = 84.dp
internal data class SideWaterDropFrame(val index: Float, val press: Float, val scaleX: Float, val scaleY: Float)
internal val SideWaterDropVisual = SemanticsPropertyKey<SideWaterDropFrame>("SideWaterDropVisual")
internal val LocalMusicSideWaterDrop = staticCompositionLocalOf<(@Composable
    (Modifier, DampedDragAnimation, @Composable (Modifier) -> Unit) -> Unit)?> { null }
internal val LocalMusicNeutralSideWaterDrop = staticCompositionLocalOf<(@Composable
    (Modifier, DampedDragAnimation, @Composable (Modifier) -> Unit) -> Unit)?> { null }

internal data class DuoSideAction(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val active: Boolean = false,
    val onClick: () -> Unit,
)
@Composable internal fun DuoSideRail(
    selected: Int,
    labels: List<String>,
    icons: List<ImageVector>,
    onSelect: (Int) -> Unit,
    actions: List<DuoSideAction> = emptyList(),
    compact: Boolean = false,
    tabTags: List<String>? = null,
    avatarTabIndex: Int? = null,
    avatarContent: (@Composable (mirror: Boolean) -> Unit)? = null,
    middleContent: (@Composable () -> Unit)? = null,
    bottomContent: (@Composable (compact: Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxHeight().width(60.dp).testTag("duo_side_rail")) {
        val compactPlayer = compact || maxHeight < 630.dp
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            FloatingSideBar(
                selected = selected,
                labels = labels,
                icons = icons,
                onSelect = onSelect,
                showLabels = !compact,
                tabTags = tabTags,
                avatarTabIndex = avatarTabIndex,
                avatarContent = avatarContent,
            )
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                middleContent?.invoke()
            }
            if (bottomContent != null) {
                bottomContent(compactPlayer)
            } else if (actions.isNotEmpty()) {
                actions.forEach { RoundIconButton(it.onClick){Icon(it.icon,it.label)} }
            }
        }
    }
}
@Composable internal fun FloatingSideBar(selected: Int, labels: List<String>, icons: List<ImageVector>,
    onSelect: (Int) -> Unit, modifier: Modifier = Modifier, showLabels: Boolean = true,
    tabTags: List<String>? = null, avatarTabIndex: Int? = null,
    avatarContent: (@Composable (mirror: Boolean) -> Unit)? = null, pinFooter: Boolean = false) {

    val dark = !LocalDesktopLight.current
    val shape = remember { RoundedCornerShape(30.dp) }
    val primary = COUITheme.colorScheme.primary
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val waterDrop = LocalMusicSideWaterDrop.current
    val scope = rememberCoroutineScope()
    val select by rememberUpdatedState(onSelect)
    val currentSelected by rememberUpdatedState(selected)
    val touchSlop = LocalViewConfiguration.current.touchSlop
    BoxWithConstraints(modifier.width(60.dp).testTag("wide_navigation")) {
        val gap = 4.dp
        val padding = 6.dp
        // Keep every tab button and selection highlight a true square/circle (48x48dp or 44x44dp).
        val minItem = 44.dp
        val maxItem = 48.dp
        val itemHeight = ((maxHeight - padding * 2 - gap * (labels.size - 1)) / labels.size).coerceIn(minItem, maxItem)
        val stride = itemHeight + gap
        val contentHeight = itemHeight * labels.size + gap * (labels.size - 1) + padding * 2
        val panelHeight = if (pinFooter && maxHeight.value.isFinite()) maxHeight else contentHeight.coerceAtMost(maxHeight)
        val footerGap = (panelHeight - contentHeight).coerceAtLeast(0.dp)
        val split = labels.size - 2
        val extra = with(density) { footerGap.toPx() }
        val scrollable = contentHeight > maxHeight
        val stridePx = with(density) { stride.toPx() }
        val indicatorCenter = with(density) { (padding + itemHeight / 2).toPx() }
        var dragging by remember { mutableStateOf(false) }
        // Keep the hit test, mirrored glass and selection animation on the same track.
        fun offset(index: Float) = index * stridePx + extra * (index - split + 1f).coerceIn(0f,1f)
        fun indexAt(y: Float): Float {
            val boundary = (split - 1) * stridePx
            return when {
                y <= boundary -> y / stridePx
                y < boundary + stridePx + extra -> split - 1f + (y - boundary) / (stridePx + extra)
                else -> (y - extra) / stridePx
            }.coerceIn(0f, labels.lastIndex.toFloat())
        }
        val motion = remember(scope, stridePx, extra, indicatorCenter, labels.size, touchSlop) {
            var distance = Offset.Zero
            var draggedPastSlop = false
            var startIndex = selected.toFloat()
            var dragTarget = startIndex
            DampedDragAnimation(scope, selected.toFloat(), 0f..labels.lastIndex.toFloat(), .001f, 1f, 78f / 56f,
                onDragStarted = { position ->
                    dragging = true
                    distance = Offset.Zero
                    draggedPastSlop = false
                    startIndex = indexAt(position.y - indicatorCenter).roundToInt().coerceIn(labels.indices).toFloat()
                    dragTarget = startIndex
                    updateValue(dragTarget)
                },
                onDragStopped = {
                    val target = if (draggedPastSlop) dragTarget.roundToInt().coerceIn(labels.indices) else currentSelected
                    dragging = false
                    animateToValue(target.toFloat())
                    if (target != currentSelected) select(target)
                },
                onDragCancelled = {
                    dragging = false
                    animateToValue(currentSelected.toFloat())
                },
                onDrag = { _, amount ->
                    distance += amount
                    if (distance.getDistance() >= touchSlop) draggedPastSlop = true
                    dragTarget = indexAt(offset(startIndex) + distance.y)
                    updateValue(dragTarget)
                })
        }
        LaunchedEffect(selected, motion) {
            if (!dragging && motion.targetValue != selected.toFloat()) motion.animateToValue(selected.toFloat())
        }
        // In short split windows keep touch targets intact and reveal the selected item.
        LaunchedEffect(selected, itemHeight, panelHeight, scrollable) {
            if (!scrollable) {
                scroll.scrollTo(0)
                return@LaunchedEffect
            }
            val top = with(density) { (padding + stride * selected).toPx() }
            val bottom = top + with(density) { itemHeight.toPx() }
            val viewport = with(density) { panelHeight.toPx() }
            val offset = scroll.value.toFloat()
            val target = when {
                top < offset -> top
                bottom > offset + viewport -> bottom - viewport
                else -> offset
            }
            scroll.animateScrollTo(target.toInt().coerceAtLeast(0))
        }
        ElasticPress(Modifier.fillMaxWidth().height(panelHeight).testTag("side_surface_press")
            .then(if (scrollable) Modifier else motion.modifier)) {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize()
                    .dropShadow(shape, Shadow(radius = 8.dp, color = Color.Black, alpha = if (dark) .18f else .07f)).dockGlass(LocalGlassBackdrop.current,shape)) {
                    Box(Modifier.fillMaxSize().clip(shape)) {
                        // A fitted rail is a tab control. Even a zero-range verticalScroll installs
                        // overscroll handling and steals drags that start on unselected tabs.
                        Box(Modifier.fillMaxWidth().then(if (scrollable) Modifier.verticalScroll(scroll) else Modifier)) {
                            if (waterDrop == null) Box(Modifier.align(Alignment.TopCenter).padding(top = padding).size(itemHeight)
                                .graphicsLayer { translationY = offset(motion.value); scaleX = motion.scaleX; scaleY = motion.scaleY }
                                .testTag("side_tab_indicator").clip(CircleShape)
                                .background(primary.copy(alpha = if (dark) .20f else .12f)))
                            SideTabLabels(selected, labels, icons, onSelect, itemHeight, footerGap, showLabels = showLabels,
                                tabTags = tabTags, avatarTabIndex = avatarTabIndex, avatarContent = avatarContent)
                        }
                    }
                }
                if (waterDrop != null) Box(Modifier.fillMaxSize().then(if (scrollable) Modifier.clipToBounds() else Modifier)) {
                    waterDrop(Modifier.align(Alignment.TopCenter).padding(top = padding).size(itemHeight)
                        .graphicsLayer { translationY = offset(motion.value) - if (scrollable) scroll.value else 0 }, motion) { mirrorModifier ->
                        Box(mirrorModifier.fillMaxSize().clip(shape)) {
                            SideTabLabels(selected, labels, icons, {}, itemHeight, footerGap, showLabels = showLabels, mirror = true,
                                modifier = Modifier.graphicsLayer { translationY = if (scrollable) -scroll.value.toFloat() else 0f },
                                mirrorScale = { 1f + .2f * motion.pressProgress },
                                tabTags = tabTags, avatarTabIndex = avatarTabIndex, avatarContent = avatarContent)
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun SideTabLabels(selected: Int, labels: List<String>, icons: List<ImageVector>,
    onSelect: (Int) -> Unit, itemHeight: Dp, footerGap: Dp, showLabels: Boolean = true, mirror: Boolean = false,
    modifier: Modifier = Modifier, mirrorScale: () -> Float = { 1f },
    tabTags: List<String>? = null, avatarTabIndex: Int? = null,
    avatarContent: (@Composable (mirror: Boolean) -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(6.dp).then(if (mirror) Modifier else Modifier.selectableGroup()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        labels.forEachIndexed { index, label ->
            val interactions = remember { MutableInteractionSource() }
            val pressed by interactions.collectIsPressedAsState()
            val scale = animateFloatAsState(if (pressed) .94f else 1f,
                tween(if (pressed) 90 else 150), label = "side tab press")
            val tint = animateColorAsState(if (selected == index) COUITheme.colorScheme.primary else COUITheme.colorScheme.labelPrimary,
                tween(180), label = "side tab tint")
            val isAvatarTab = avatarTabIndex == index && avatarContent != null
            val tag = tabTags?.getOrNull(index) ?: "tab_$index"
            Column(Modifier.padding(top = if (index == labels.size - 2) footerGap else 0.dp).size(itemHeight)
                .then(if (mirror) Modifier else Modifier.testTag(tag).clip(CircleShape)
                    .selectable(selected == index, role = Role.Tab, interactionSource = interactions,
                        indication = null, onClick = { onSelect(index) })
                    .semantics { contentDescription = label })
                .graphicsLayer { scaleX = scale.value; scaleY = scaleX },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically)) {
                if (isAvatarTab) {
                    Box(Modifier.graphicsLayer { if (mirror) { scaleX = mirrorScale(); scaleY = scaleX } },
                        contentAlignment = Alignment.Center) {
                        avatarContent(mirror)
                    }
                } else {
                    Column(Modifier.graphicsLayer { if (mirror) { scaleX = mirrorScale(); scaleY = scaleX } },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Icon(icons[index], null, Modifier.size(if (showLabels) 20.dp else 23.dp), tint = tint.value)
                        if (showLabels) {
                            Text(label, Modifier.clearAndSetSemantics {}, color = tint.value,
                                fontSize = 9.5.sp, lineHeight = 11.sp,
                                fontWeight = if (selected == index) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
@Composable internal fun HighApiSideWaterDrop(backdrop: Backdrop, modifier: Modifier,
    motion: DampedDragAnimation, glass: Boolean, mirror: @Composable (Modifier) -> Unit,
    neutralTint: Boolean = false) {
    val tabs = rememberGlassBackdrop()
    val combined = rememberCombinedBackdrop(backdrop, tabs)
    val shape = CircleShape
    val primary = COUITheme.colorScheme.primary
    val dark = !LocalDesktopLight.current
    val surfaceTint = if (neutralTint) (if (dark) Color.White else Color.Black) else primary
    val surfaceAlpha = if (neutralTint) (if (dark) .15f else .08f) else .12f
    val shadowTint = if (neutralTint) (if (dark) Color.White else Color.Black) else primary
    mirror(Modifier.clearAndSetSemantics {}.alpha(0f).layerBackdrop(tabs)
        .then(if (neutralTint) Modifier else Modifier.graphicsLayer(colorFilter = ColorFilter.tint(primary))))
    Box(modifier.testTag("side_water_drop")
        .semantics { this[SideWaterDropVisual] = SideWaterDropFrame(motion.value, motion.pressProgress, motion.scaleX, motion.scaleY) }

        .graphicsLayer {
                val velocity = (motion.velocity / 10f).coerceIn(-.2f, .2f)
                scaleX = motion.scaleX * (1f - velocity * .25f)
                scaleY = motion.scaleY / (1f - velocity * .75f)
        }.glassSurface(combined,shape,lens=true,strength={motion.pressProgress})
        .drawBehind { drawRect(surfaceTint.copy(alpha=surfaceAlpha*(1f-motion.pressProgress))) })
}

@Composable fun MusicTextAction(label:String,action:()->Unit,modifier:Modifier=Modifier, enabled:Boolean=true){
 Text(label,modifier.clip(CircleShape).pointerGlow(enabled).clickable(enabled=enabled,onClick=action).padding(8.dp),color=COUITheme.colorScheme.primary,fontSize=13.sp)
}
@Composable internal fun DailyRecommendationHero(
    songs: List<CloudSong>, loading: Boolean, error: String?, discovery: Boolean,
    playback: Library, onPlay: (Int) -> Unit, onOpen: () -> Unit, onRetry: () -> Unit,
    onConnect: () -> Unit, modifier: Modifier = Modifier, dateLabel: String = "",
     discoveryProvider: String = "网易云",
    connectTag: String = "home_connect_netease", compactCard: Boolean = false,
) {
    val colors = COUITheme.colorScheme
    var selectedId by rememberSaveable { mutableStateOf<Long?>(null) }
    val selectedIndex = songs.indexOfFirst { it.id == selectedId }.takeIf { it >= 0 } ?: 0
    val selected = songs.getOrNull(selectedIndex)
    // Keep the same song selected through a refresh or a reordered recommendation response.
    LaunchedEffect(selected?.id) { selectedId = selected?.id }
    val sameSong = selected != null && playback.current?.song?.musicSource==selected.musicSource && playback.current?.song?.id == -selected.id
    val requesting = selected?.let { (playback.desk.loading==it.id) } == true
    val canPlay = selected != null && !requesting
    val primaryLabel = when {
        requesting -> "正在提交点歌"

        sameSong && playback.playing -> "暂停推荐歌曲"
        else -> "播放推荐歌曲"
    }
    Column(modifier.fillMaxWidth().testTag("home_daily_hero")
        .then(if (compactCard) Modifier.padding(top = 12.dp, bottom = 14.dp) else Modifier)) {
        if (compactCard) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("每日推荐", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = colors.labelPrimary)
                    Text(listOfNotNull(dateLabel.takeIf(String::isNotBlank),
                        if (loading) "更新中" else if (songs.isNotEmpty()) "${songs.size} 首${if (discovery) "新歌推荐" else "为你精选"}" else null).joinToString(" · "),
                        fontSize = 11.sp, color = colors.labelPrimary.copy(alpha = .50f))
                }
                GlassActionButton("全部", onOpen, Modifier.testTag("open_daily"), fillWidth = false, minHeight = 34.dp)
            }
        } else {
            SettingsListHeader("每日推荐") {
                GlassActionButton("全部", onOpen, Modifier.testTag("open_daily"), fillWidth = false, minHeight = 36.dp)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(listOfNotNull(dateLabel.takeIf(String::isNotBlank),
                        if (loading) "更新中" else if (songs.isNotEmpty()) "${songs.size} 首${if (discovery) "新歌推荐" else "为你精选"}" else null).joinToString(" · "),
                        fontSize = 11.sp, color = colors.labelPrimary.copy(alpha = .48f))
                }
            }
        }
        when {
            songs.isNotEmpty() -> {
                val playSelected = { if (canPlay) onPlay(selectedIndex) }
                key(songs.map { it.id }) {
                    RecommendationCoverFlow(songs, selectedIndex, { selectedId = songs[it].id },
                        sameSong && playback.playing, playSelected, canPlay, primaryLabel, compactCard = compactCard)
                }
                Crossfade(selected!!, Modifier.fillMaxWidth().heightIn(min = if (compactCard) 46.dp else 52.dp),
                    animationSpec = tween(240, easing = FastOutSlowInEasing), label = "recommendation caption") { song ->
                    if (compactCard) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(song.name, Modifier.testTag("home_daily_title"), color=colors.labelPrimary, fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(song.artists.ifBlank { song.album }, Modifier.padding(top = 2.dp), fontSize = 12.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.labelPrimary.copy(alpha = .55f))
                            }
                            Box(Modifier.size(38.dp).clip(CircleShape)
                                .background(colors.primary.copy(alpha = if (canPlay) .16f else .06f))
                                .pointerGlow(canPlay).clickable(enabled = canPlay, role = Role.Button, onClickLabel = primaryLabel, onClick = playSelected),
                                contentAlignment = Alignment.Center) {
                                Icon(if (sameSong && playback.playing) MusicIcons.Pause else MusicIcons.Play,
                                    primaryLabel, Modifier.size(18.dp),
                                    tint = colors.primary.copy(alpha = if (canPlay) 1f else .35f))
                            }
                        }
                    } else {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(song.name, Modifier.testTag("home_daily_title"), color=colors.labelPrimary, fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(song.artists.ifBlank { song.album }, Modifier.padding(top = 4.dp), fontSize = 12.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.labelPrimary.copy(alpha = .55f))
                        }
                    }
                }
                if (error != null) MusicTextAction("推荐更新失败，点击重试", onRetry, Modifier.testTag("home_daily_retry"), !loading)
            }
            loading -> Box(Modifier.fillMaxWidth().height(214.dp),contentAlignment=Alignment.Center){ CircularProgressIndicator() }
            else -> Column(Modifier.fillMaxWidth().padding(vertical = if (compactCard) 18.dp else 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(MusicIcons.List, null, Modifier.size(34.dp), tint = colors.primary.copy(alpha = .55f))
                Text(if (error != null) "推荐暂时没加载出来" else "今日推荐还没有内容", fontSize = 16.sp)
                Text(error ?: if (discovery) "连接$discoveryProvider，发现适合你的音乐" else "稍后刷新，再来听点新歌",
                    Modifier.padding(horizontal = 12.dp), fontSize = 12.sp, textAlign = TextAlign.Center,
                    color = colors.labelPrimary.copy(alpha = .55f))
                MusicTextAction(if (discovery && error == null) "连接$discoveryProvider ›" else "重新加载",
                    if (discovery && error == null) onConnect else onRetry, Modifier.testTag("home_daily_retry"))
            }
        }
        if (discovery && songs.isNotEmpty()) MusicTextAction("登录$discoveryProvider，获取你的专属推荐 ›", onConnect,
            Modifier.align(Alignment.CenterHorizontally).testTag(connectTag))
    }
}
@Composable fun WideHeaderLyrics(s:Library,modifier:Modifier=Modifier,onOpen:()->Unit){
 val song=s.current?.song
 val lyric by remember{derivedStateOf{s.lyrics.lastOrNull{it.startTimeMs<=s.pos*1000+s.lyricOffset&&!it.isBackground}?.text.orEmpty()}}
 val opening=s.desk.opening
 val status=if(opening!=null){if(opening.isBiliVideo)"正在加载 AI 字幕…" else if(s.opt.on(autoLabel))"正在匹配歌词…" else "正在缓冲音频…"}else s.auto.state[s.key]
 val primaryLine=status?:lyric.ifBlank{song?.name?:"暂无播放"}
    val secondaryLine = if(status!=null)(opening?:song)?.name.orEmpty() else if (lyric.isNotBlank()) {
        listOfNotNull(song?.name?.takeIf(String::isNotBlank), song?.artists?.takeIf(String::isNotBlank)).joinToString(" · ")
    } else {
        song?.artists.orEmpty()
    }
    val colors = COUITheme.colorScheme
    val shape = CircleShape
    val press = rememberElasticPressState()
    val glass = LocalLiquidGlassEnabled.current
    val dark = colors.labelPrimary.luminance() > .5f
    val backdrop = LocalGlassBackdrop.current
    val surface = if (glass) {
        Modifier.glassSurface(backdrop, shape, glow = { press.amount })
    } else {
        Modifier
            .dropShadow(shape, Shadow(24.dp, Color.Black.copy(alpha = if (dark) .24f else .08f), offset = DpOffset(0.dp, 8.dp)))
            .dropShadow(shape, Shadow(3.dp, Color.Black.copy(alpha = if (dark) .12f else .04f), offset = DpOffset(0.dp, 1.dp)))
            .clip(shape)
            .background(if (dark) colors.cardPressed else colors.cardBackground)
    }
    val playing = s.playing
    val wavePhase = if (playing) {
        val transition = rememberInfiniteTransition(label = "header lyrics wave")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * kotlin.math.PI).toFloat(),
            animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing)),
            label = "header lyrics wave phase",
        )
    } else remember { mutableFloatStateOf(0f) }
    ElasticPress(
        modifier = modifier
            .height(DockedSearchHeight.dp)
            .widthIn(min = 180.dp, max = 320.dp)
            .pointerGlow().clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onOpen,
            )
            .testTag("wide_header_lyrics")
            .semantics { contentDescription = "当前歌词：$primaryLine，打开播放页" },
        state = press,
    ) {
        Row(
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(min = 180.dp, max = 320.dp)
                .then(surface)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val barColor = if (playing) colors.primary else colors.labelPrimary.copy(alpha = .45f)
            Canvas(Modifier.size(14.dp, 14.dp)) {
                val barWidth = 2.2.dp.toPx()
                val gap = (size.width - barWidth * 3f) / 2f
                val baseHeights = floatArrayOf(0.45f, 0.85f, 0.6f)
                val offsets = floatArrayOf(0f, 1.9f, 3.7f)
                for (i in 0 until 3) {
                    val fraction = if (playing) {
                        (0.32f + 0.64f * ((kotlin.math.sin((wavePhase.value + offsets[i]).toDouble()).toFloat() + 1f) * 0.5f))
                    } else {
                        baseHeights[i]
                    }
                    val h = size.height * fraction
                    val x = i * (barWidth + gap) + barWidth / 2f
                    drawLine(
                        color = barColor,
                        start = Offset(x, size.height - (size.height - h) / 2f),
                        end = Offset(x, (size.height - h) / 2f),
                        strokeWidth = barWidth,
                        cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center,
            ) {
                AnimatedContent(
                    targetState = primaryLine,
                    transitionSpec = {
                        (fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 3 }) togetherWith
                            (fadeOut(tween(160)) + slideOutVertically(tween(160)) { -it / 3 })
                    },
                    label = "wide header lyric line",
                ) { line ->
                    io.github.suqi8.coui.kmp.basic.Text(
                        text = line,
                        style = androidx.compose.ui.text.TextStyle(fontFamily=if(status!=null||lyric.isBlank())LocalAppFont.current else LocalSongFont.current),
                        fontSize = 13.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.labelPrimary.copy(alpha = .92f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (secondaryLine.isNotBlank()) {
                    io.github.suqi8.coui.kmp.basic.Text(
                        text = secondaryLine,
                        fontSize = 10.sp,
                        lineHeight = 12.sp,
                        color = colors.labelPrimary.copy(alpha = .48f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
// COUI 2.1 ShaderBrush uses a different Desktop ABI. Keep its exact Shape and tokens.
private fun Modifier.macSquircleSurface(color:Color,cornerRadius:Dp,weight:Float)=clip(SquircleShape(cornerRadius,weight)).background(color)
