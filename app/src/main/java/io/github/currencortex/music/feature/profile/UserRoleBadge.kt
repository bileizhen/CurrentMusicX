package io.github.currencortex.music.feature.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.data.profile.UserRole
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable internal fun UserRoleBadge(role: UserRole?, modifier: Modifier = Modifier) {
    if (role == null) return
    val tint = if (role == UserRole.SUPER_ADMIN || role == UserRole.OWNER) Color(0xffb78324) else COUITheme.colorScheme.primary
    UserIdentityBadge(role.label, tint, .10f, modifier.testTag("user_role_${role.name.lowercase()}"))
}

@Composable internal fun UserTitleBadge(title: String, modifier: Modifier = Modifier) {
    val label = title.trim()
    if (label.isEmpty()) return
    val tint = Color(0xFF9A7025)
    UserIdentityBadge(label, tint, .08f, modifier.testTag("user_title").widthIn(max = 240.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun UserIdentityDetails(title: String, ipRegion: String, centered: Boolean = false) {
    val region = ipRegion.trim()
    if (title.isBlank() && region.isEmpty()) return
    FlowRow(
        modifier = if (centered) Modifier.fillMaxWidth() else Modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp, if (centered) Alignment.CenterHorizontally else Alignment.Start),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        UserTitleBadge(title)
        if (region.isNotEmpty()) Row(Modifier.testTag("user_ip_region").padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            val color = COUITheme.colorScheme.labelTertiary
            Icon(Icons.Default.LocationOn, null, Modifier.size(12.dp), tint = color)
            Text("IP属地：$region", style = COUITheme.textStyles.caption, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable internal fun UserLevelBadge(level: Int?, modifier: Modifier = Modifier) {
    val label = io.github.currencortex.music.data.profile.userLevelLabel(level) ?: return
    val color = COUITheme.colorScheme.primary
    UserIdentityBadge(label, color, .08f, modifier.testTag("user_level"))
}

@Composable private fun UserIdentityBadge(label: String, tint: Color, backgroundAlpha: Float, modifier: Modifier) {
    val tabularFeatures = MusicTheme.typography.numericCounter.fontFeatureSettings
    Text(label, modifier.background(tint.copy(alpha = backgroundAlpha), RoundedCornerShape(5.dp))
        .padding(horizontal = 6.dp, vertical = 2.dp), color = tint,
        style = MusicTheme.typography.navLabel.copy(fontFeatureSettings = tabularFeatures),
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}
