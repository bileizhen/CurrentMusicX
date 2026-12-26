package io.github.currencortex.music.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.currencortex.music.ui.component.nativeui.SettingsSegmentedControl

/** Unified COUI 17 segmented tab strip shared across Search, Artist, Library, and Room pages. */
@Composable fun MusicCategoryTabs(tabs: List<Pair<String, String>>, selectedKey: String, onSelect: (String) -> Unit,
    tagPrefix: String, modifier: Modifier = Modifier) {
    if (tabs.isEmpty()) return
    val selectedIndex = tabs.indexOfFirst { it.first == selectedKey }.coerceAtLeast(0)
    SettingsSegmentedControl(
        labels = tabs.map { it.second },
        selected = selectedIndex,
        onSelect = { onSelect(tabs[it].first) },
        modifier = modifier,
        tag = tagPrefix,
    )
}
