package io.github.currencortex.music.feature.binding

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.currencortex.music.R
import io.github.currencortex.music.data.binding.BindingState
import io.github.currencortex.music.data.settings.MusicPlatform
import io.github.currencortex.music.feature.account.AccountProfileCard
import io.github.currencortex.music.feature.account.AccountTools
import io.github.currencortex.music.ui.component.nativeui.GlassActionButton
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun BindingAccountCard(
    binding: BindingState,
    busy: Boolean,
    local: Boolean,
    membership: BindingMembershipState,
    onRelogin: () -> Unit,
    onUnbind: () -> Unit,
    onMembershipRetry: () -> Unit,
) {
    val member = membership.takeIf { !binding.stale && it.ownerId == binding.profile?.uid }
    AccountProfileCard(
        name = binding.profile?.nickname?.takeIf(String::isNotBlank) ?: MusicPlatform.NETEASE.label,
        avatar = binding.profile?.avatar,
        identifier = binding.profile?.uid?.takeIf { it > 0 }?.let { "UID $it" }.orEmpty(),
        membership = member?.value?.label, membershipModifier = Modifier.testTag("binding_membership"),
        busy = busy, expired = binding.stale, unlink = !local,
        onRelogin = onRelogin, onLogout = onUnbind, reloginTag = "relogin_binding", logoutTag = "unbind_binding",
        modifier = Modifier.testTag("binding_account_card"),
    ) {
        when {
            binding.stale -> Text(stringResource(R.string.music_account_relogin_required),
                style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.error)
            member?.loading == true -> Text("正在读取会员信息…", style = COUITheme.textStyles.description,
                color = COUITheme.colorScheme.labelSecondaryVariant)
            member?.error != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(member.error, Modifier.weight(1f), style = COUITheme.textStyles.description, color = COUITheme.colorScheme.labelSecondaryVariant)
                GlassActionButton(stringResource(R.string.music_account_retry), onMembershipRetry,
                    Modifier.testTag("binding_membership_retry"), fillWidth = false)
            }
        }
    }
}

@Composable
internal fun BindingTools(vm: BindingViewModel, binding: BindingState, busy: Boolean, mainLibrary: Boolean) {
    val summary = when {
        mainLibrary -> "我喜欢与歌单"
        binding.lastSync > 0 -> {
            val date = remember(binding.lastSync) {
                SimpleDateFormat("MM月dd日 HH:mm", Locale.getDefault()).format(Date(binding.lastSync * 1000))
            }
            MusicTextFormat.joinMetadata("已同步 ${MusicTextFormat.valueWithUnit(binding.lastSyncCount, "个")}歌单", date)
        }
        else -> null
    }
    AccountTools(
        busy, onCheck = vm::live, onRenew = vm::refresh,
        libraryAction = stringResource(if (mainLibrary) R.string.music_account_sync_library else R.string.music_account_sync_playlists),
        librarySummary = summary, libraryModifier = Modifier.testTag("sync_binding"),
        onLibrary = { if (mainLibrary) vm.reloadMusic() else vm.sync() },
    )
}
