package io.github.currencortex.music.feature.qishui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.R
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.qishui.QishuiMembership
import io.github.currencortex.music.data.qishui.QishuiQrStatus
import io.github.currencortex.music.data.settings.MusicPlatform
import io.github.currencortex.music.feature.account.*
import io.github.currencortex.music.feature.binding.qrPixels
import io.github.currencortex.music.ui.component.MusicDialog
import io.github.currencortex.music.ui.component.MusicDialogActions
import io.github.currencortex.music.ui.component.MusicDialogButton
import io.github.currencortex.music.ui.component.nativeui.GlassActionButton
import io.github.currencortex.music.ui.component.nativeui.SettingsGroup
import io.github.currencortex.music.ui.component.nativeui.SettingsHint
import io.github.currencortex.music.ui.component.nativeui.SettingsSectionHeader
import io.github.currencortex.music.ui.component.nativeui.SettingsUiScope
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MOBILE_QR_SIZE = 512

@Composable
internal fun QishuiAccountScreen(container: AppContainer, page: AccountPage) {
    val context = LocalContext.current
    val repository = container.qishui
    val account by repository.state.collectAsStateWithLifecycle()
    val platform = MusicPlatform.QISHUI
    val scope = rememberCoroutineScope()
    var carQrRequested by rememberSaveable(account.userId) { mutableStateOf(false) }
    var mobileRelogin by rememberSaveable(account.mobileUserId) { mutableStateOf(false) }
    var showSecondVerify by remember { mutableStateOf(false) }
    var confirmLogout by remember(account.revision) { mutableStateOf(false) }
    var confirmMobileLogout by remember(account.revision) { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var generation by remember { mutableIntStateOf(0) }
    var mobileGeneration by remember { mutableIntStateOf(0) }
    // Show Qishui App QR by default only when neither channel is logged in or when explicitly requested.
    // Never auto-open the legacy Douyin QR when the user is already signed in with Qishui.
    val mobileLoginVisible = (!account.hasAccountSession && !carQrRequested) || mobileRelogin
    val carLoginVisible = carQrRequested
    val checked = stringResource(R.string.music_account_qishui_check)
    val mobileChecked = stringResource(R.string.music_account_qishui_mobile_check)
    val mobileRenewed = stringResource(R.string.music_account_qishui_mobile_renew)
    val mobileSignedIn = stringResource(R.string.music_account_qishui_mobile_signed_in)

    val passportBridge = remember(mobileLoginVisible) {
        if (mobileLoginVisible) {
            QishuiPassportBridge(context) { msg -> container.logger.info("Network", msg) }
        } else {
            null
        }
    }
    DisposableEffect(passportBridge) {
        onDispose {
            showSecondVerify = false
            passportBridge?.destroy()
        }
    }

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
        request = if (carLoginVisible && !mobileLoginVisible) platform else null,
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
                QishuiQrStatus.ERROR -> LoginQr(
                    if (result.transient) ScanPhase.Waiting else ScanPhase.Unavailable,
                    message = result.message,
                )
            }
        },
        timeout = 300_000L,
        retryErrors = true,
        release = { repository.cancelLogin(it.key) },
        onSuccess = { carQrRequested = false },
    )

    val mobileQr = rememberLoginQr(
        request = if (mobileLoginVisible && passportBridge != null) passportBridge else null,
        generation = mobileGeneration,
        start = { requireNotNull(passportBridge).startQrSession() },
        image = { session ->
            withContext(Dispatchers.Default) {
                Bitmap.createBitmap(
                    qrPixels(session.scanUrl, MOBILE_QR_SIZE),
                    MOBILE_QR_SIZE,
                    MOBILE_QR_SIZE,
                    Bitmap.Config.ARGB_8888,
                )
            }
        },
        check = { session ->
            val bridge = requireNotNull(passportBridge)
            when (val poll = bridge.checkQrSession(session) { visible -> showSecondVerify = visible }) {
                is QishuiPassportPollResult.Waiting -> LoginQr(ScanPhase.Waiting, message = poll.message)
                is QishuiPassportPollResult.Scanned -> LoginQr(ScanPhase.Scanned, message = poll.message)
                is QishuiPassportPollResult.Confirmed -> {
                    repository.completeMobileCookieLogin(poll.cookie)
                    bridge.clearCookies()
                    LoginQr(ScanPhase.Confirmed)
                }
                is QishuiPassportPollResult.Expired -> LoginQr(ScanPhase.Unavailable, message = poll.message)
                is QishuiPassportPollResult.Error -> LoginQr(
                    if (poll.transient) ScanPhase.Waiting else ScanPhase.Unavailable,
                    message = poll.message,
                )
            }
        },
        timeout = 300_000L,
        pollIntervalMs = 3_500L,
        retryErrors = true,
        release = { showSecondVerify = false },
        onSuccess = {
            showSecondVerify = false
            mobileRelogin = false
            carQrRequested = false
            notice = mobileSignedIn
        },
    )

    val backOverride: (() -> Unit)? = when {
        mobileRelogin -> ({
            showSecondVerify = false
            passportBridge?.cancelSecondVerify()
            mobileRelogin = false
        })
        carQrRequested -> ({ carQrRequested = false })
        else -> null
    }

    page.Content("qishui_account_page", busy, backOverride) {
        if (mobileLoginVisible) {
            item { SettingsSectionHeader(stringResource(R.string.music_account_qishui_mobile_section)) }
            item {
                AccountLoginCard(Modifier.testTag("qishui_mobile_login_card")) {
                    AccountQrLogin(
                        scanner = stringResource(R.string.music_account_qishui_mobile_scanner),
                        qr = mobileQr,
                        imageTag = "qishui_mobile_login_qr",
                        statusTag = "qishui_mobile_login_status",
                        refreshTag = "qishui_mobile_login_refresh",
                        onRefresh = { repository.clearMobileAuthorizationError(); mobileGeneration++ },
                        enabled = !busy,
                    )
                    if (passportBridge != null && !showSecondVerify) {
                        AndroidView(
                            factory = { passportBridge.attachForHost() },
                            modifier = Modifier.size(1.dp).alpha(0f),
                        )
                    }
                }
            }
            account.mobileAuthorizationError?.let { item { AccountNotice(it, error = true) } }
            item { SettingsHint(stringResource(R.string.music_account_qishui_mobile_qr_hint)) }
            if (!account.hasAccountSession) {
                item {
                    GlassActionButton(
                        label = stringResource(R.string.music_account_qishui_car_switch),
                        onClick = {
                            notice = null
                            error = null
                            showSecondVerify = false
                            passportBridge?.cancelSecondVerify()
                            mobileRelogin = false
                            generation++
                            carQrRequested = true
                        },
                        modifier = Modifier.fillMaxWidth().testTag("qishui_switch_car_qr"),
                        primary = false,
                        enabled = !busy,
                    )
                }
            }
        } else if (carLoginVisible) {
            item { SettingsSectionHeader(stringResource(R.string.music_account_qishui_car_section)) }
            item {
                AccountLoginCard {
                    AccountQrLogin(
                        scanner = stringResource(R.string.music_account_qishui_scanner),
                        qr = qr,
                        imageTag = "qishui_login_qr",
                        statusTag = "qishui_login_status",
                        refreshTag = "qishui_login",
                        onRefresh = { repository.clearAuthorizationError(); generation++ },
                    )
                }
            }
            account.authorizationError?.let { item { AccountNotice(it, error = true) } }
            item { SettingsHint(stringResource(R.string.music_account_qishui_hint)) }
        } else {
            // Primary Qishui account card (High-Res / Mobile protocol) at the top
            item { SettingsSectionHeader(stringResource(R.string.music_account_qishui_mobile_section)) }
            if (account.mobileLoggedIn) {
                item {
                    val membershipSummary = listOfNotNull(
                        membershipLabel(account.mobileMembership),
                        qualityTierLabel(account.mobileMaxQuality),
                    ).joinToString(" · ").takeIf(String::isNotBlank)
                    AccountProfileCard(
                        name = account.mobileNickname.ifBlank { stringResource(R.string.music_account_qishui_mobile_title) },
                        avatar = account.mobileAvatar,
                        identifier = account.mobileUserId.takeIf(String::isNotBlank)?.let {
                            stringResource(R.string.music_account_account_id, it)
                        }.orEmpty(),
                        membership = membershipSummary,
                        expired = account.mobileAuthorizationError != null,
                        busy = busy,
                        onRelogin = {
                            notice = null
                            error = null
                            repository.clearMobileAuthorizationError()
                            mobileGeneration++
                            mobileRelogin = true
                        },
                        onLogout = { confirmMobileLogout = true },
                        reloginTag = "qishui_mobile_relogin",
                        logoutTag = "qishui_mobile_logout",
                        modifier = Modifier.testTag("qishui_mobile_account_card"),
                    )
                }
                item {
                    AccountTools(
                        busy = busy,
                        onCheck = { action(mobileChecked) { repository.verifyMobileSession() } },
                        onRenew = { action(mobileRenewed) { repository.renewMobileSession() } },
                        modifier = Modifier.testTag("qishui_mobile_tools"),
                    )
                }
            } else {
                item {
                    QishuiChannelEntryCard(
                        title = stringResource(R.string.music_account_qishui_mobile_title),
                        description = stringResource(R.string.music_account_qishui_mobile_desc),
                        actionLabel = stringResource(R.string.music_account_qishui_mobile_start),
                        expired = account.mobileAuthorizationError != null,
                        primary = true,
                        busy = busy,
                        cardTag = "qishui_mobile_entry_card",
                        buttonTag = "qishui_mobile_start_qr",
                        onStartScan = {
                            notice = null
                            error = null
                            repository.clearMobileAuthorizationError()
                            mobileGeneration++
                            mobileRelogin = true
                        },
                    )
                }
            }
            account.mobileAuthorizationError?.let { item { AccountNotice(it, error = true) } }

            // Optional secondary Douyin / Car fallback channel (never auto-expands a QR code)
            item { SettingsSectionHeader(stringResource(R.string.music_account_qishui_car_section)) }
            if (account.loggedIn) {
                item {
                    AccountProfileCard(
                        name = account.nickname.ifBlank { platform.label },
                        avatar = account.avatar,
                        identifier = account.userId.takeIf(String::isNotBlank)?.let {
                            stringResource(R.string.music_account_account_id, it)
                        }.orEmpty(),
                        membership = membershipLabel(account.membership),
                        busy = busy,
                        onRelogin = {
                            notice = null
                            error = null
                            repository.clearAuthorizationError()
                            generation++
                            carQrRequested = true
                        },
                        onLogout = { confirmLogout = true },
                        reloginTag = "qishui_relogin",
                        logoutTag = "qishui_logout",
                        modifier = Modifier.testTag("qishui_account_card"),
                    )
                }
                item { AccountTools(busy, onCheck = { action(checked) { repository.loginStatus() } }) }
            } else {
                item {
                    QishuiChannelEntryCard(
                        title = stringResource(R.string.music_account_qishui_car_title),
                        description = stringResource(R.string.music_account_qishui_car_desc),
                        actionLabel = stringResource(R.string.music_account_qishui_car_start),
                        expired = account.authorizationError != null,
                        primary = false,
                        busy = busy,
                        cardTag = "qishui_car_entry_card",
                        buttonTag = "qishui_car_start_qr",
                        onStartScan = {
                            notice = null
                            error = null
                            repository.clearAuthorizationError()
                            generation++
                            carQrRequested = true
                        },
                    )
                }
            }
            account.authorizationError?.let { item { AccountNotice(it, error = true) } }
        }
        error?.let { item { AccountNotice(it, error = true) } }
        notice?.let { item { AccountNotice(it) } }
    }

    if (showSecondVerify && passportBridge != null) {
        SettingsUiScope {
            MusicDialog(
                title = stringResource(R.string.music_account_qishui_second_verify_title),
                onDismiss = {
                    showSecondVerify = false
                    passportBridge.cancelSecondVerify()
                },
                alignContent = false,
            ) {
                AndroidView(
                    factory = { passportBridge.attachForHost() },
                    modifier = Modifier.fillMaxWidth().height(420.dp),
                )
            }
        }
    }

    if (confirmLogout) {
        AccountLogoutDialog(platform, { confirmLogout = false }, { action { repository.logout() } })
    }
    if (confirmMobileLogout) {
        QishuiMobileLogoutDialog(
            onDismiss = { confirmMobileLogout = false },
            onConfirm = { action { repository.logoutMobile() } },
        )
    }
}

@Composable
private fun QishuiChannelEntryCard(
    title: String,
    description: String,
    actionLabel: String,
    expired: Boolean,
    primary: Boolean,
    busy: Boolean,
    cardTag: String,
    buttonTag: String,
    onStartScan: () -> Unit,
) {
    val colors = COUITheme.colorScheme
    SettingsGroup(Modifier.testTag(cardTag)) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    title,
                    Modifier.weight(1f),
                    style = COUITheme.textStyles.headlineXS,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val badgeColor = if (expired) colors.error else colors.labelSecondaryVariant
                Text(
                    stringResource(
                        if (expired) R.string.music_account_expired
                        else R.string.music_account_qishui_mobile_inactive,
                    ),
                    Modifier
                        .background(badgeColor.copy(alpha = .09f), CircleShape)
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                    style = MusicTheme.typography.chipLabel,
                    color = badgeColor,
                )
            }
            Text(
                description,
                style = MusicTheme.typography.bodyCompact,
                color = colors.labelSecondaryVariant,
            )
            GlassActionButton(
                label = actionLabel,
                onClick = onStartScan,
                modifier = Modifier.fillMaxWidth().testTag(buttonTag),
                primary = primary,
                enabled = !busy,
            )
        }
    }
}

@Composable
private fun QishuiMobileLogoutDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    SettingsUiScope {
        MusicDialog(stringResource(R.string.music_account_qishui_mobile_logout_title), onDismiss) {
            Text(
                stringResource(R.string.music_account_qishui_mobile_logout_message),
                style = MusicTheme.typography.bodySecondary,
                color = COUITheme.colorScheme.labelSecondaryVariant,
            )
            MusicDialogActions {
                MusicDialogButton(stringResource(R.string.music_account_cancel), onDismiss, Modifier.weight(1f))
                MusicDialogButton(
                    stringResource(R.string.music_account_logout),
                    { onDismiss(); onConfirm() },
                    Modifier.weight(1f).testTag("confirm_qishui_mobile_logout"),
                    destructive = true,
                )
            }
        }
    }
}

@Composable
private fun membershipLabel(membership: QishuiMembership): String? = when (membership) {
    QishuiMembership.SVIP -> "SVIP"
    QishuiMembership.VIP -> "VIP"
    QishuiMembership.MEMBER -> stringResource(R.string.music_account_qishui_member)
    QishuiMembership.NONE -> null
}

@Composable
private fun qualityTierLabel(maxQuality: String): String? = when (maxQuality.lowercase()) {
    "hi_res", "hires", "original" -> stringResource(R.string.music_account_qishui_quality_hires)
    "lossless" -> stringResource(R.string.music_account_qishui_quality_lossless)
    "highest", "exhigh", "higher" -> stringResource(R.string.music_account_qishui_quality_highest)
    else -> null
}
