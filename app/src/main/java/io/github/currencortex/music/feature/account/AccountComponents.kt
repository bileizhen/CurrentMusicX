package io.github.currencortex.music.feature.account

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.R
import io.github.currencortex.music.data.settings.MusicPlatform
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable
internal fun AccountProfileCard(
    name: String,
    avatar: String?,
    identifier: String,
    busy: Boolean,
    onRelogin: () -> Unit,
    onLogout: () -> Unit,
    reloginTag: String,
    logoutTag: String,
    modifier: Modifier = Modifier,
    membership: String? = null,
    membershipModifier: Modifier = Modifier,
    expired: Boolean = false,
    unlink: Boolean = false,
    extra: @Composable ColumnScope.() -> Unit = {},
) {
    val colors = COUITheme.colorScheme
    SettingsGroup(modifier) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DecoratedAvatar(avatar?.takeIf(String::isNotBlank), null, size = 56.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(name, Modifier.weight(1f), style = COUITheme.textStyles.headlineXS,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val color = if (expired) colors.error else colors.primary
                        Text(stringResource(if (expired) R.string.music_account_expired else R.string.music_account_signed_in),
                            Modifier.background(color.copy(alpha = .09f), CircleShape).padding(horizontal = 9.dp, vertical = 4.dp),
                            style = MusicTheme.typography.chipLabel, color = color)
                    }
                    if (identifier.isNotBlank()) Text(identifier,
                        style = MusicTheme.typography.bodyCompact.copy(fontFeatureSettings = "tnum, lnum, kern"),
                        color = colors.labelSecondaryVariant,
                        maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    if (!membership.isNullOrBlank()) Text(membership, membershipModifier,
                        style = MusicTheme.typography.actionLink.copy(fontFeatureSettings = "tnum, lnum, kern"),
                        color = colors.primary)
                }
            }
            extra()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassActionButton(stringResource(R.string.music_account_relogin), onRelogin,
                    Modifier.weight(1f).testTag(reloginTag), enabled = !busy, primary = true)
                GlassActionButton(stringResource(if (unlink) R.string.music_account_unlink else R.string.music_account_logout),
                    onLogout, Modifier.weight(1f).testTag(logoutTag), enabled = !busy)
            }
        }
    }
}

@Composable
internal fun AccountTools(
    busy: Boolean,
    onCheck: () -> Unit,
    modifier: Modifier = Modifier,
    onRenew: (() -> Unit)? = null,
    libraryAction: String? = null,
    librarySummary: String? = null,
    libraryModifier: Modifier = Modifier,
    onLibrary: (() -> Unit)? = null,
) {
    SettingsGroup(modifier) {
        CardListGroup {
            if (onLibrary != null && libraryAction != null) item {
                BasicComponent(title = libraryAction, summary = librarySummary, modifier = libraryModifier,
                    startAction = { Icon(MusicIcons.Headphones, null, tint = COUITheme.colorScheme.primary) },
                    enabled = !busy, onClick = onLibrary)
            }
            item {
                BasicComponent(title = stringResource(R.string.music_account_check),
                    startAction = { Icon(MusicIcons.Check, null, tint = COUITheme.colorScheme.primary) },
                    enabled = !busy, onClick = onCheck)
            }
            if (onRenew != null) item {
                BasicComponent(title = stringResource(R.string.music_account_renew),
                    startAction = { Icon(MusicIcons.Update, null, tint = COUITheme.colorScheme.primary) },
                    enabled = !busy, onClick = onRenew)
            }
        }
    }
}

@Composable
internal fun AccountLoginCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    SettingsGroup(modifier) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content)
    }
}

@Composable
internal fun AccountNotice(text: String, modifier: Modifier = Modifier, error: Boolean = false) {
    SettingsHint(text, modifier.semantics { liveRegion = LiveRegionMode.Polite }, error)
}

@Composable
internal fun AccountLogoutDialog(
    platform: MusicPlatform,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    message: String = stringResource(R.string.music_account_logout_message, platform.label),
    unlink: Boolean = false,
    confirmTag: String = "confirm_music_logout",
) {
    val title = stringResource(if (unlink) R.string.music_account_unlink_title else R.string.music_account_logout_title, platform.label)
    SettingsUiScope {
        MusicDialog(title, onDismiss) {
            Text(message, style = MusicTheme.typography.bodySecondary, color = COUITheme.colorScheme.labelSecondaryVariant)
            MusicDialogActions {
                MusicDialogButton(stringResource(R.string.music_account_cancel), onDismiss, Modifier.weight(1f))
                MusicDialogButton(stringResource(if (unlink) R.string.music_account_unlink else R.string.music_account_logout),
                    { onDismiss(); onConfirm() }, Modifier.weight(1f).testTag(confirmTag), destructive = true)
            }
        }
    }
}
