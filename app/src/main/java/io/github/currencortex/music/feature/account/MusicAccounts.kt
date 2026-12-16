package io.github.currencortex.music.feature.account

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.R
import io.github.currencortex.music.core.netease.NeteaseAccountState
import io.github.currencortex.music.data.binding.BindingState
import io.github.currencortex.music.data.settings.MusicPlatform

internal val MusicPlatform.accountRoute: String
    get() = when (this) {
        MusicPlatform.NETEASE -> "user/binding"
        MusicPlatform.QQ_MUSIC -> "qq/account"
        MusicPlatform.KUGOU -> "kugou/account"
        MusicPlatform.QISHUI -> "qishui/account"
        MusicPlatform.BILIBILI -> "bili/account"
    }

internal val musicAccountRoutes = MusicPlatform.entries.associateBy { it.accountRoute }

internal enum class AccountStatus(@StringRes val label: Int) {
    SignedOut(R.string.music_account_signed_out),
    SignedIn(R.string.music_account_signed_in),
    Expired(R.string.music_account_expired),
    Unknown(R.string.music_account_unknown),
}

internal data class MusicAccount(
    val platform: MusicPlatform,
    val status: AccountStatus,
    val nickname: String = "",
    val avatar: String = "",
)

internal fun neteaseAccount(local: NeteaseAccountState, binding: BindingState?, hasProjectAccount: Boolean): MusicAccount {
    // The local session takes priority over a previously synced cloud binding.
    val profile = if (local.loggedIn || local.stale) local.profile else binding?.profile
    val status = when {
        local.stale -> AccountStatus.Expired
        local.loggedIn -> AccountStatus.SignedIn
        !hasProjectAccount -> AccountStatus.SignedOut
        binding == null -> AccountStatus.Unknown
        !binding.bound -> AccountStatus.SignedOut
        binding.stale -> AccountStatus.Expired
        else -> AccountStatus.SignedIn
    }
    val visible = profile.takeIf { status == AccountStatus.SignedIn || status == AccountStatus.Expired }
    return MusicAccount(MusicPlatform.NETEASE, status, visible?.nickname.orEmpty(), visible?.avatar.orEmpty())
}

@Composable
internal fun musicAccounts(container: AppContainer): List<MusicAccount> {
    val account by container.accountRepository.state.collectAsStateWithLifecycle()
    val netease by container.neteaseSessions.state.collectAsStateWithLifecycle()
    val binding by container.bindingRepository.state.collectAsStateWithLifecycle()
    val qq by container.qqMusic.state.collectAsStateWithLifecycle()
    val kugou by container.kugou.state.collectAsStateWithLifecycle()
    val qishui by container.qishui.state.collectAsStateWithLifecycle()
    val biliRevision by container.biliSession.profileRevision.collectAsStateWithLifecycle()
    val biliProfile = androidx.compose.runtime.remember(container, biliRevision) { container.biliSession.profile }
    val biliLoggedIn = androidx.compose.runtime.remember(container, biliRevision) { container.biliSession.loggedIn }
    val biliExpired = androidx.compose.runtime.remember(container, biliRevision) { container.biliSession.expired }
    fun status(loggedIn: Boolean) = if (loggedIn) AccountStatus.SignedIn else AccountStatus.SignedOut
    val qishuiStatus = when {
        qishui.authorizationError != null || qishui.mobileAuthorizationError != null -> AccountStatus.Expired
        qishui.loggedIn || qishui.mobileLoggedIn -> AccountStatus.SignedIn
        else -> AccountStatus.SignedOut
    }
    val biliStatus = when {
        biliExpired -> AccountStatus.Expired
        biliLoggedIn -> AccountStatus.SignedIn
        else -> AccountStatus.SignedOut
    }
    return listOf(
        neteaseAccount(netease, binding, account.account != null),
        MusicAccount(MusicPlatform.QQ_MUSIC, status(qq.loggedIn), qq.nickname, qq.avatar),
        MusicAccount(MusicPlatform.KUGOU, status(kugou.loggedIn), kugou.nickname, kugou.avatar),
        MusicAccount(
            MusicPlatform.QISHUI,
            qishuiStatus,
            qishui.nickname.ifBlank { qishui.mobileNickname },
            qishui.avatar.ifBlank { qishui.mobileAvatar },
        ),
        MusicAccount(MusicPlatform.BILIBILI, biliStatus,
            biliProfile?.uname.orEmpty(), biliProfile?.face.orEmpty()),
    )
}
