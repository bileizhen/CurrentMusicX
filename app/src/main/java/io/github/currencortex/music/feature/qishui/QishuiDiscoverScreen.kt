package io.github.currencortex.music.feature.qishui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.style.MusicStyle
import io.github.currencortex.music.feature.profile.ProfileDestination
import io.github.currencortex.music.feature.style.MusicStyleCategories
import io.github.currencortex.music.feature.style.StyleCatalogState
import io.github.currencortex.music.ui.component.LocalMusicBottomInset
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.currencortex.music.ui.component.SpringLazyColumn
import io.github.currencortex.music.ui.component.nativeui.SettingsDivider
import io.github.currencortex.music.ui.component.nativeui.SettingsGroup
import io.github.currencortex.music.ui.component.rootMotionItems

/** Qishui catalog inside the shared Discover shell, matching QQ Music and KuGou. */
@Composable
fun QishuiDiscoverMusicPage(container: AppContainer, navigate: (String) -> Unit) {
    val account by container.qishui.state.collectAsStateWithLifecycle()
    val bottom = LocalMusicBottomInset.current
    var retry by remember { mutableIntStateOf(0) }
    var catalog by remember(account.revision) { mutableStateOf(StyleCatalogState()) }

    LaunchedEffect(account.revision, retry) {
        catalog = StyleCatalogState()
        when (val result = appResult { container.qishui.feedModes() }) {
            is AppResult.Success -> {
                val styles = result.value.mapNotNull { scene ->
                    scene.id.toLongOrNull()?.let { id -> MusicStyle(id, scene.name, scene.group) }
                }.distinctBy(MusicStyle::tagId)
                val ids = styles.map(MusicStyle::tagId).toSet()
                val covers = result.value.mapNotNull { scene ->
                    scene.id.toLongOrNull()?.takeIf(ids::contains)?.let { it to scene.cover }
                }.toMap()
                catalog = StyleCatalogState(loading = false, styles = styles, covers = covers)
            }
            is AppResult.Failure -> catalog = StyleCatalogState(loading = false, error = result.message)
        }
    }

    SpringLazyColumn(
        Modifier.fillMaxSize().testTag("qishui_discover_music"),
        contentPadding = PaddingValues(start = 16.dp, top = 24.dp, end = 16.dp, bottom = 20.dp + bottom),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        rootMotionItems(skipKeys = setOf("qishui-scenes")) {
            item(key = "qishui-destinations") {
                SettingsGroup {
                    ProfileDestination("每日推荐", "今天的专属汽水推荐", MusicIcons.Play, "qishui_discover_daily") {
                        navigate("qishui/explore")
                    }
                    SettingsDivider(52.dp)
                    ProfileDestination("猜你喜欢", "沿着喜欢的旋律继续探索", MusicIcons.Heart, "qishui_discover_foryou") {
                        navigate("qishui/foryou")
                    }
                    SettingsDivider(52.dp)
                    ProfileDestination("场景电台", "按心情与驾驶场景连续播放", MusicIcons.Headphones, "qishui_discover_scenes") {
                        navigate("qishui/scenes")
                    }
                }
            }
            item(key = "qishui-scenes") {
                MusicStyleCategories(
                    state = catalog,
                    retry = { retry++ },
                    navigate = navigate,
                    loadCover = {},
                    listHeader = true,
                    routeFor = { style -> "qishui/scene/${style.tagId}" },
                    title = "场景电台",
                    emptyText = "暂无可用场景",
                )
            }
        }
    }
}
