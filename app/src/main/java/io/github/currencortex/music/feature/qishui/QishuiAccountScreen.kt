package io.github.currencortex.music.feature.qishui

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.R
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.qishui.QishuiMembership
import io.github.currencortex.music.data.qishui.QishuiQrStatus
import io.github.currencortex.music.data.settings.MusicPlatform
import io.github.currencortex.music.feature.account.*
import io.github.currencortex.music.ui.component.nativeui.SettingsHint
import kotlinx.coroutines.launch

@Composable
internal fun QishuiAccountScreen(container: AppContainer, page: AccountPage) {
    val repository = container.qishui
    val account by repository.state.collectAsStateWithLifecycle()
    val platform = MusicPlatform.QISHUI
    val scope = rememberCoroutineScope()
    var relogin by rememberSaveable(account.userId) { mutableStateOf(false) }
    var confirmLogout by remember(account.revision) { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var generation by remember { mutableIntStateOf(0) }
    val loginVisible = !account.loggedIn || relogin
    val checked = stringResource(R.string.music_account_qishui_check)
    fun action(success: String? = null, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        notice = null
        error = null
        scope.launch {
            try {
                when (val result = appResult(block)) {
                    is AppResult.Success -> notice = success
                    is AppResult.Failure -> error = result.message
                }
            } finally { busy = false }
        }
    }
    val qr = rememberLoginQr(
        request = if (loginVisible) platform else null,
        generation = generation,
        start = repository::startLogin,
        image = { decodeQrImage(it.imageUrl) },
        check = {
            val result = repository.pollLogin(it.key)
            when (result.status) {
                QishuiQrStatus.WAITING -> LoginQr(ScanPhase.Waiting)
                QishuiQrStatus.SCANNED -> LoginQr(ScanPhase.Scanned)
                QishuiQrStatus.CONFIRMED -> LoginQr(ScanPhase.Confirmed)
                QishuiQrStatus.EXPIRED -> LoginQr(ScanPhase.Unavailable, message = result.message)
                QishuiQrStatus.ERROR -> LoginQr(if (result.transient) ScanPhase.Waiting else ScanPhase.Unavailable,
                    message = result.message)
            }
        },
        timeout = 300_000L,
        retryErrors = true,
        release = { repository.cancelLogin(it.key) },
        onSuccess = { relogin = false },
    )
    page.Content("qishui_account_page", busy, if (relogin) ({ relogin = false }) else null) {
        if (loginVisible) {
            item {
                AccountLoginCard {
                    AccountQrLogin(stringResource(R.string.music_account_qishui_scanner), qr,
                        "qishui_login_qr", "qishui_login_status", "qishui_login",
                        onRefresh = { repository.clearAuthorizationError(); generation++ })
                }
            }
            account.authorizationError?.let { item { AccountNotice(it, error = true) } }
            item { SettingsHint(stringResource(R.string.music_account_qishui_hint)) }
        } else {
            item {
                AccountProfileCard(
                    name = account.nickname.ifBlank { platform.label }, avatar = account.avatar,
                    identifier = account.userId.takeIf(String::isNotBlank)?.let {
                        stringResource(R.string.music_account_account_id, it)
                    }.orEmpty(),
                    membership = when (account.membership) {
                        QishuiMembership.SVIP -> "SVIP"
                        QishuiMembership.VIP -> "VIP"
                        QishuiMembership.MEMBER -> stringResource(R.string.music_account_qishui_member)
                        QishuiMembership.NONE -> null
                    },
                    busy = busy, onRelogin = { notice = null; error = null; relogin = true },
                    onLogout = { confirmLogout = true }, reloginTag = "qishui_relogin", logoutTag = "qishui_logout",
                    modifier = Modifier.testTag("qishui_account_card"),
                )
            }
            item { AccountTools(busy, onCheck = { action(checked) { repository.loginStatus() } }) }
        }
        error?.let { item { AccountNotice(it, error = true) } }
        notice?.let { item { AccountNotice(it) } }
    }
    if (confirmLogout) AccountLogoutDialog(platform, { confirmLogout = false }, { action { repository.logout() } })
}
