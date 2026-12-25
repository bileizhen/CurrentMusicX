package io.github.currencortex.music.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.isInDarkTheme
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.NavigationBar
import io.github.suqi8.coui.kmp.basic.NavigationBarItem
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable
fun PlainFloatingBar(selected: Int, labels: List<String>, icons: List<ImageVector>, onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier, embedded: Boolean = false) {
    val background = if (isInDarkTheme()) COUITheme.colorScheme.cardBackground else Color.White
    Row(
        modifier.fillMaxWidth().height(64.dp).testTag("plain_floating_bar").then(rootNavigationSwipe(selected, onSelect))
            .then(if (embedded) Modifier else Modifier.shadow(8.dp, CircleShape).clip(CircleShape).background(background))
            .padding(4.dp).selectableGroup(),
    ) {
        labels.forEachIndexed { index, label ->
            val tint = if (selected == index) COUITheme.colorScheme.primary else COUITheme.colorScheme.labelPrimary
            Column(
                Modifier.weight(1f).fillMaxHeight().testTag("tab_$index").clip(CircleShape)
                    .background(if (selected == index) tint.copy(alpha = .12f) else Color.Transparent)
                    .selectable(selected == index, interactionSource = null, indication = null,
                        role = Role.Tab, onClick = { onSelect(index) }),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
            ) {
                Icon(icons[index], null, tint = tint)
                Text(label, style = MusicTheme.typography.navLabel, color = tint)
            }
        }
    }
}

@Composable
fun StandardNavigationBar(selected: Int, labels: List<String>, icons: List<ImageVector>, onSelect: (Int) -> Unit) {
    NavigationBar(modifier = Modifier.testTag("standard_navigation_bar").then(rootNavigationSwipe(selected, onSelect))) {
        labels.forEachIndexed { index, label ->
            NavigationBarItem(
                modifier = Modifier.weight(1f).testTag("tab_$index"),
                selected = selected == index,
                onClick = { onSelect(index) },
                icon = icons[index],
                label = label,
            )
        }
    }
}

@Composable
fun MainSidebar(selected: Int, labels: List<String>, icons: List<ImageVector>, onSelect: (Int) -> Unit) {
    Column(
        Modifier.width(200.dp).fillMaxHeight().background(COUITheme.colorScheme.cardBackground)
            .padding(16.dp).selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("CurrentMusic", style = MusicTheme.typography.pageTitle, color = COUITheme.colorScheme.labelPrimary)
        labels.forEachIndexed { index, label ->
            val tint = if (selected == index) COUITheme.colorScheme.primary else COUITheme.colorScheme.labelSecondaryVariant
            Row(
                Modifier.fillMaxWidth().height(56.dp).clip(CircleShape)
                    .background(if (selected == index) tint.copy(alpha = .12f) else Color.Transparent)
                    .selectable(selected == index, interactionSource = null, indication = null,
                        role = Role.Tab, onClick = { onSelect(index) })
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icons[index], null, tint = tint)
                Text(label, style = MusicTheme.typography.buttonSecondary, color = tint)
            }
        }
    }
}

