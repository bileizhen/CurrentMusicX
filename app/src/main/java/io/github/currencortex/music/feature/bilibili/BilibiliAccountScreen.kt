// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.feature.bilibili

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.R
import io.github.currencortex.music.core.alt.BiliAuth
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.settings.MusicPlatform
import io.github.currencortex.music.feature.account.AccountLoginCard
import io.github.currencortex.music.feature.account.AccountLogoutDialog
import io.github.currencortex.music.feature.account.AccountNotice
import io.github.currencortex.music.feature.account.AccountPage
import io.github.currencortex.music.feature.account.AccountProfileCard
import io.github.currencortex.music.feature.account.AccountQrLogin
import io.github.currencortex.music.feature.account.AccountSmsForm
import io.github.currencortex.music.feature.account.AccountTools
import io.github.currencortex.music.feature.account.LoginQr
import io.github.currencortex.music.feature.account.ScanPhase
import io.github.currencortex.music.feature.account.rememberLoginQr
import io.github.currencortex.music.feature.binding.qrPixels
import io.github.currencortex.music.ui.component.nativeui.GlassActionButton
import io.github.currencortex.music.ui.component.nativeui.SettingsGroup
import io.github.currencortex.music.ui.component.nativeui.SettingsHint
import io.github.currencortex.music.ui.component.nativeui.SettingsSegmentedControl
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.BasicComponent
import io.github.suqi8.coui.kmp.basic.CardListGroup
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.TextField
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

private const val BILI_QR_SIZE = 512
private const val BILI_SMS_COOLDOWN_MS = 60_000L

private enum class BiliLoginTab { QR, SMS, PASSWORD }

private data class BiliQrSession(val qr: BiliAuth.QrCode, val expectedRevision: Long)

private sealed interface PendingBiliCaptcha {
    val challenge: BiliAuth.CaptchaChallenge

    data class SmsSend(
        override val challenge: BiliAuth.CaptchaChallenge,
        val countryCode: String,
        val phone: String,
    ) : PendingBiliCaptcha

    data class PasswordLogin(
        override val challenge: BiliAuth.CaptchaChallenge,
        val key: BiliAuth.PasswordKey,
        val username: String,
        val password: String,
        val expectedRevision: Long,
    ) : PendingBiliCaptcha
}

private data class PendingBiliRiskVerify(
    val url: String,
    val cookies: Map<String, String>,
    val expectedRevision: Long,
)

@Composable
internal fun BilibiliAccountScreen(
    container: AppContainer,
    page: AccountPage,
    cooldown: MutableLongState = rememberSaveable { mutableLongStateOf(0L) },
) {
    val platform = MusicPlatform.BILIBILI
    val store = container.biliSession
    val revision by store.revision.collectAsStateWithLifecycle()
    val profileRevision by store.profileRevision.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun finishInput() { focus.clearFocus(); keyboard?.hide() }

    val account = remember(store, profileRevision) { store.profile }
    val loggedIn = remember(store, profileRevision) { store.loggedIn }
    val expired = remember(store, profileRevision) { store.expired }

    var tabIndex by rememberSaveable { mutableIntStateOf(BiliLoginTab.QR.ordinal) }
    var relogin by rememberSaveable(account?.mid) { mutableStateOf(false) }
    var confirmLogout by remember(revision) { mutableStateOf(false) }
    var generation by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var folderCount by remember(account?.mid) { mutableIntStateOf(0) }
    var syncedMid by rememberSaveable { mutableStateOf<Long?>(null) }

    // SMS login state
    var countryCode by rememberSaveable { mutableStateOf("86") }
    var phone by rememberSaveable { mutableStateOf("") }
    var smsCode by remember { mutableStateOf("") }
    var smsCaptchaKey by remember { mutableStateOf("") }
    var smsCooldownUntil by cooldown

    // Password login state
    var pwdUsername by rememberSaveable { mutableStateOf("") }
    var pwdPassword by remember { mutableStateOf("") }
    var revealPassword by remember { mutableStateOf(false) }

    // Verification & cookie context shared between captcha, SMS/password, and optional risk verify
    var authCookies by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var pendingCaptcha by remember { mutableStateOf<PendingBiliCaptcha?>(null) }
    var pendingRiskVerify by remember { mutableStateOf<PendingBiliRiskVerify?>(null) }
    var showRiskDialog by remember { mutableStateOf(false) }

    val loginVisible = !loggedIn || account == null || relogin
    val activeTab = BiliLoginTab.entries[tabIndex.coerceIn(0, BiliLoginTab.entries.lastIndex)]
    val checkOkText = stringResource(R.string.music_account_bili_check_ok)
    val expiredText = stringResource(R.string.music_account_bili_expired)
    val libraryRefreshedText = stringResource(R.string.music_account_bili_library_refreshed)
    val qrFailedText = stringResource(R.string.music_account_bili_qr_failed)
    val profileFailedText = stringResource(R.string.music_account_bili_profile_failed)
    val signedInTemplate = stringResource(R.string.music_account_bili_signed_in)
    val smsSentText = stringResource(R.string.music_account_bili_sms_sent)
    val smsNeedSendText = stringResource(R.string.music_account_bili_sms_need_send)
    val captchaFailedText = stringResource(R.string.music_account_bili_captcha_failed)
    val keyFailedText = stringResource(R.string.music_account_bili_key_failed)
    val riskRetryText = stringResource(R.string.music_account_bili_risk_verify_retry)
    val tabLabels = listOf(
        stringResource(R.string.music_account_qr_method),
        stringResource(R.string.music_account_sms_method),
        stringResource(R.string.music_account_bili_pwd_method),
    )

    fun resetLoginForm(resetTab: Boolean = true) {
        finishInput()
        smsCode = ""
        smsCaptchaKey = ""
        pwdPassword = ""
        revealPassword = false
        pendingCaptcha = null
        pendingRiskVerify = null
        showRiskDialog = false
        error = null
        notice = null
        if (resetTab) tabIndex = BiliLoginTab.QR.ordinal
    }

    // Silently sync rich account details (VIP, expiry, coins, exp, folders) once per signed-in account.
    // Pause/cancel background sync while re-login is open so it never races with pending authentication.
    LaunchedEffect(loggedIn, account?.mid, relogin) {
        if (!loggedIn || account == null || relogin || syncedMid == account.mid) return@LaunchedEffect
        val expected = store.revision.value
        val header = store.cookieHeader()
        when (val check = withContext(Dispatchers.IO) { BiliAuth.checkProfile(header) }) {
            is BiliAuth.ProfileCheck.Valid -> {
                store.refreshProfile(expected, check.profile)
                syncedMid = account.mid
            }
            BiliAuth.ProfileCheck.Expired -> {
                store.markExpired(expected)
                syncedMid = account.mid
            }
            is BiliAuth.ProfileCheck.Error -> Unit
        }
        val latestRevision = store.revision.value
        if (store.loggedIn && !store.expired) {
            when (val count = appResult { container.bilibili.folderCount(latestRevision) }) {
                is AppResult.Success -> folderCount = count.value
                is AppResult.Failure -> Unit
            }
        }
    }

    val qr = rememberLoginQr(
        request = if (loginVisible && activeTab == BiliLoginTab.QR) (platform to loggedIn) else null,
        generation = generation,
        start = {
            val expected = store.revision.value
            val generated = withContext(Dispatchers.IO) { BiliAuth.generate() }
                ?: throw ApiException(ErrorKind.Server, userMessage = qrFailedText)
            BiliQrSession(generated, expected)
        },
        image = { session ->
            withContext(Dispatchers.Default) {
                Bitmap.createBitmap(qrPixels(session.qr.url, BILI_QR_SIZE), BILI_QR_SIZE, BILI_QR_SIZE, Bitmap.Config.ARGB_8888)
            }
        },
        check = { session ->
            val poll = withContext(Dispatchers.IO) { BiliAuth.poll(session.qr.key) }
            when (poll.state) {
                BiliAuth.Poll.WAITING -> LoginQr(ScanPhase.Waiting)
                BiliAuth.Poll.SCANNED -> LoginQr(ScanPhase.Scanned)
                BiliAuth.Poll.EXPIRED -> LoginQr(ScanPhase.Unavailable)
                BiliAuth.Poll.SUCCESS -> {
                    val (cookies, profile) = withContext(Dispatchers.IO) {
                        val completed = BiliAuth.completeCookies(poll.cookies)
                        completed to BiliAuth.profile(BiliAuth.cookieHeader(completed))
                    }
                    if (profile != null && store.login(session.expectedRevision, cookies, profile)) {
                        val name = profile.uname.ifBlank { platform.label }
                        LoginQr(ScanPhase.Confirmed, message = String.format(signedInTemplate, name))
                    } else {
                        LoginQr(ScanPhase.Unavailable, message = profileFailedText)
                    }
                }
                BiliAuth.Poll.UNKNOWN -> LoginQr(ScanPhase.Waiting, message = poll.message)
            }
        },
        timeout = 180_000L,
        pollIntervalMs = 1_500L,
        retryErrors = true,
        onSuccess = {
            syncedMid = null
            resetLoginForm()
            relogin = false
        },
    )

    suspend fun finalizeCookiesLogin(expectedRevision: Long, rawCookies: Map<String, String>) {
        val (completed, profile) = withContext(Dispatchers.IO) {
            val full = BiliAuth.completeCookies(rawCookies)
            full to BiliAuth.profile(BiliAuth.cookieHeader(full))
        }
        if (profile != null && store.login(expectedRevision, completed, profile)) {
            val name = profile.uname.ifBlank { platform.label }
            syncedMid = null
            resetLoginForm()
            relogin = false
            notice = String.format(signedInTemplate, name)
        } else {
            error = profileFailedText
        }
    }

    suspend fun handleCredentialResult(expectedRevision: Long, result: BiliAuth.CredentialLoginResult) {
        when (result) {
            is BiliAuth.CredentialLoginResult.Success -> finalizeCookiesLogin(expectedRevision, result.cookies)
            is BiliAuth.CredentialLoginResult.NeedsRiskVerify -> {
                authCookies = authCookies + result.cookies
                pendingRiskVerify = PendingBiliRiskVerify(result.url, authCookies, expectedRevision)
                showRiskDialog = true
                notice = result.message
            }
            is BiliAuth.CredentialLoginResult.Error -> error = result.message
        }
    }

    fun startSmsSend() {
        if (busy || SystemClock.elapsedRealtime() < smsCooldownUntil) return
        finishInput()
        busy = true
        error = null
        notice = null
        val cid = countryCode
        val tel = phone
        scope.launch {
            try {
                val challenge = withContext(Dispatchers.IO) { BiliAuth.requestCaptcha(authCookies) }
                if (challenge == null) {
                    error = captchaFailedText
                } else {
                    authCookies = authCookies + challenge.cookies
                    pendingCaptcha = PendingBiliCaptcha.SmsSend(challenge, cid, tel)
                }
            } finally {
                busy = false
            }
        }
    }

    fun submitSmsLogin() {
        if (busy) return
        finishInput()
        if (smsCaptchaKey.isBlank()) {
            error = smsNeedSendText
            return
        }
        busy = true
        error = null
        notice = null
        val expected = store.revision.value
        val cid = countryCode
        val tel = phone
        val code = smsCode
        val key = smsCaptchaKey
        val cookies = authCookies
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { BiliAuth.loginBySms(cid, tel, code, key, cookies) }
                handleCredentialResult(expected, result)
            } finally {
                busy = false
            }
        }
    }

    fun startPasswordLogin() {
        if (busy) return
        finishInput()
        val username = pwdUsername.trim()
        val password = pwdPassword
        if (username.isBlank() || password.isEmpty()) return
        busy = true
        error = null
        notice = null
        val expected = store.revision.value
        scope.launch {
            try {
                val key = withContext(Dispatchers.IO) { BiliAuth.fetchPasswordKey(authCookies) }
                if (key == null) {
                    error = keyFailedText
                    return@launch
                }
                val merged = authCookies + key.cookies
                val challenge = withContext(Dispatchers.IO) { BiliAuth.requestCaptcha(merged) }
                if (challenge == null) {
                    error = captchaFailedText
                    return@launch
                }
                authCookies = merged + challenge.cookies
                pendingCaptcha = PendingBiliCaptcha.PasswordLogin(challenge, key, username, password, expected)
            } finally {
                busy = false
            }
        }
    }

    fun onCaptchaVerified(action: PendingBiliCaptcha, proof: BiliAuth.CaptchaProof) {
        pendingCaptcha = null
        if (busy) return
        busy = true
        error = null
        notice = null
        scope.launch {
            try {
                when (action) {
                    is PendingBiliCaptcha.SmsSend -> {
                        when (val result = withContext(Dispatchers.IO) {
                            BiliAuth.sendSmsCode(action.countryCode, action.phone, proof, action.challenge.cookies)
                        }) {
                            is BiliAuth.SmsSendResult.Sent -> {
                                authCookies = authCookies + result.cookies
                                smsCaptchaKey = result.captchaKey
                                smsCooldownUntil = SystemClock.elapsedRealtime() + BILI_SMS_COOLDOWN_MS
                                pendingRiskVerify = null
                                notice = smsSentText
                            }
                            is BiliAuth.SmsSendResult.Error -> error = result.message
                        }
                    }
                    is PendingBiliCaptcha.PasswordLogin -> {
                        val result = withContext(Dispatchers.IO) {
                            BiliAuth.loginByPassword(
                                username = action.username,
                                password = action.password,
                                key = action.key,
                                proof = proof,
                                existingCookies = action.challenge.cookies,
                            )
                        }
                        handleCredentialResult(action.expectedRevision, result)
                    }
                }
            } finally {
                busy = false
            }
        }
    }

    fun checkStatus() {
        if (busy) return
        busy = true
        notice = null
        error = null
        val expected = store.revision.value
        val header = store.cookieHeader()
        scope.launch {
            try {
                when (val result = withContext(Dispatchers.IO) { BiliAuth.checkProfile(header) }) {
                    is BiliAuth.ProfileCheck.Valid -> {
                        if (store.refreshProfile(expected, result.profile)) {
                            notice = checkOkText
                        }
                    }
                    BiliAuth.ProfileCheck.Expired -> {
                        store.markExpired(expected)
                        error = expiredText
                    }
                    is BiliAuth.ProfileCheck.Error -> error = result.message
                }
            } finally {
                busy = false
            }
        }
    }

    fun refreshLibrary() {
        if (busy) return
        busy = true
        notice = null
        error = null
        val expected = store.revision.value
        scope.launch {
            try {
                when (val result = appResult { container.bilibili.refreshLibrary(expected) }) {
                    is AppResult.Success -> {
                        folderCount = result.value
                        notice = libraryRefreshedText
                    }
                    is AppResult.Failure -> {
                        if (result.kind == ErrorKind.Unauthorized) store.markExpired(expected)
                        error = result.message
                    }
                }
            } finally {
                busy = false
            }
        }
    }

    val cancelLogin: (() -> Unit)? = if (relogin && account != null) ({
        resetLoginForm()
        relogin = false
    }) else null
    val vipTitle = account?.let {
        biliVipLabel(
            profile = it,
            defaultVip = stringResource(R.string.music_account_bili_vip_default),
            annualVip = stringResource(R.string.music_account_bili_vip_annual),
        )
    }
    val expiryText = account?.let { formatBiliExpiryDate(it.vipDueDate) }
        ?.let { stringResource(R.string.music_account_kugou_expiry, it) }
    val membershipSummary = when {
        account == null -> null
        account.isVip -> listOfNotNull(vipTitle, expiryText).joinToString(" · ")
        account.synced -> stringResource(R.string.music_account_bili_non_vip)
        else -> null
    }

    page.Content("bilibili_account_page", busy, cancelLogin) {
        if (loginVisible) {
            item("login") {
                AccountLoginCard(Modifier.testTag("bilibili_login_card")) {
                    SettingsSegmentedControl(
                        tabLabels,
                        tabIndex,
                        { selected ->
                            finishInput()
                            tabIndex = selected
                            error = null
                            notice = null
                        },
                        enabled = !busy,
                        tag = "bilibili_login_method",
                    )

                    when (activeTab) {
                        BiliLoginTab.QR -> {
                            AccountQrLogin(
                                scanner = platform.label,
                                qr = qr,
                                imageTag = "bilibili_login_qr",
                                statusTag = "bilibili_login_status",
                                refreshTag = "bilibili_login_refresh",
                                onRefresh = { generation++ },
                                enabled = !busy,
                            )
                        }
                        BiliLoginTab.SMS -> {
                            val validPhone = phone.length >= 5 && countryCode.isNotBlank()
                            AccountSmsForm(
                                platform = platform,
                                phone = phone,
                                onPhoneChange = {
                                    val digits = it.filter(Char::isDigit).take(15)
                                    if (digits != phone) {
                                        phone = digits
                                        smsCaptchaKey = ""
                                        pendingRiskVerify = null
                                    }
                                    error = null
                                },
                                code = smsCode,
                                onCodeChange = {
                                    smsCode = it.filter(Char::isDigit).take(6)
                                    error = null
                                },
                                cooldownUntil = smsCooldownUntil,
                                busy = busy,
                                canSend = validPhone,
                                canSubmit = validPhone && smsCode.length >= 4,
                                onSend = ::startSmsSend,
                                onSubmit = ::submitSmsLogin,
                                country = countryCode,
                                onCountryChange = {
                                    val digits = it.filter(Char::isDigit).take(4)
                                    if (digits != countryCode) {
                                        countryCode = digits
                                        smsCaptchaKey = ""
                                        pendingRiskVerify = null
                                    }
                                    error = null
                                },
                            ) {
                                if (pendingRiskVerify != null) {
                                    GlassActionButton(
                                        stringResource(R.string.music_account_bili_risk_verify_open),
                                        { showRiskDialog = true },
                                        Modifier.fillMaxWidth().testTag("bilibili_sms_risk_verify"),
                                        enabled = !busy,
                                    )
                                }
                            }
                            Text(
                                stringResource(R.string.music_account_bili_sms_hint),
                                style = COUITheme.textStyles.description,
                                color = COUITheme.colorScheme.labelSecondaryVariant,
                            )
                        }
                        BiliLoginTab.PASSWORD -> {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(
                                    stringResource(R.string.music_account_bili_pwd_title),
                                    style = MusicTheme.typography.subsectionTitle,
                                )
                                TextField(
                                    pwdUsername,
                                    {
                                        pwdUsername = it
                                        pendingRiskVerify = null
                                        error = null
                                    },
                                    singleLine = true,
                                    enabled = !busy,
                                    label = stringResource(R.string.music_account_bili_pwd_account),
                                    modifier = Modifier.fillMaxWidth().testTag("bilibili_pwd_account"),
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Email,
                                        imeAction = ImeAction.Next,
                                    ),
                                )
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TextField(
                                        pwdPassword,
                                        {
                                            pwdPassword = it
                                            error = null
                                        },
                                        singleLine = true,
                                        enabled = !busy,
                                        label = stringResource(R.string.music_account_bili_pwd_password),
                                        modifier = Modifier.weight(1f).testTag("bilibili_pwd_password"),
                                        visualTransformation = if (revealPassword) VisualTransformation.None
                                        else PasswordVisualTransformation(),
                                        keyboardOptions = KeyboardOptions(
                                            keyboardType = KeyboardType.Password,
                                            imeAction = ImeAction.Done,
                                        ),
                                        keyboardActions = KeyboardActions(onDone = {
                                            if (pwdUsername.isNotBlank() && pwdPassword.isNotEmpty() && !busy) {
                                                startPasswordLogin()
                                            }
                                        }),
                                    )
                                    GlassActionButton(
                                        stringResource(
                                            if (revealPassword) R.string.music_account_bili_pwd_hide
                                            else R.string.music_account_bili_pwd_show,
                                        ),
                                        { revealPassword = !revealPassword },
                                        Modifier.width(72.dp).testTag("bilibili_pwd_toggle"),
                                        enabled = !busy,
                                    )
                                }
                                if (pendingRiskVerify != null) {
                                    GlassActionButton(
                                        stringResource(R.string.music_account_bili_risk_verify_open),
                                        { showRiskDialog = true },
                                        Modifier.fillMaxWidth().testTag("bilibili_pwd_risk_verify"),
                                        enabled = !busy,
                                    )
                                }
                                GlassActionButton(
                                    stringResource(R.string.music_account_bili_pwd_submit),
                                    ::startPasswordLogin,
                                    Modifier.fillMaxWidth().testTag("bilibili_pwd_submit"),
                                    primary = true,
                                    enabled = pwdUsername.isNotBlank() && pwdPassword.isNotEmpty() && !busy,
                                )
                                Text(
                                    stringResource(R.string.music_account_bili_pwd_hint),
                                    style = COUITheme.textStyles.description,
                                    color = COUITheme.colorScheme.labelSecondaryVariant,
                                )
                            }
                        }
                    }
                }
            }
            if (activeTab == BiliLoginTab.QR) {
                item("hint") { SettingsHint(stringResource(R.string.music_account_bili_hint)) }
            }
        } else {
            item("profile") {
                AccountProfileCard(
                    name = account.uname.ifBlank { platform.label },
                    avatar = account.face,
                    identifier = biliAccountIdentifier(account),
                    membership = membershipSummary,
                    membershipModifier = Modifier.testTag("bilibili_membership"),
                    expired = expired,
                    busy = busy,
                    onRelogin = {
                        resetLoginForm()
                        generation++
                        relogin = true
                    },
                    onLogout = { confirmLogout = true },
                    reloginTag = "bilibili_relogin",
                    logoutTag = "bilibili_logout",
                    modifier = Modifier.testTag("bilibili_account_card"),
                ) {
                    if (expired) {
                        Text(
                            stringResource(R.string.music_account_relogin_required),
                            style = MusicTheme.typography.bodyCompact,
                            color = COUITheme.colorScheme.error,
                        )
                    }
                }
            }
            item("tools") {
                AccountTools(
                    busy = busy,
                    onCheck = ::checkStatus,
                    libraryAction = stringResource(R.string.music_account_sync_library),
                    librarySummary = if (folderCount > 0) {
                        pluralStringResource(R.plurals.music_account_bili_folders, folderCount, folderCount)
                    } else {
                        stringResource(R.string.music_account_bili_library_summary)
                    },
                    libraryModifier = Modifier.testTag("refresh_bilibili_library"),
                    onLibrary = ::refreshLibrary,
                    modifier = Modifier.testTag("bilibili_tools"),
                )
            }
            item("details") {
                val colors = COUITheme.colorScheme
                val levelSummary = when {
                    !account.synced -> null
                    account.nextExp > 0 -> stringResource(
                        R.string.music_account_bili_level_exp,
                        account.currentExp,
                        account.nextExp,
                    )
                    account.level >= 6 && account.currentExp > 0 -> stringResource(
                        R.string.music_account_bili_level_max,
                        account.currentExp,
                    )
                    else -> null
                }
                SettingsGroup(Modifier.testTag("bilibili_account_details")) {
                    CardListGroup {
                        item {
                            BasicComponent(
                                title = stringResource(R.string.music_account_bili_vip_title),
                                summary = stringResource(
                                    if (account.isVip) R.string.music_account_bili_vip_quality_unlocked
                                    else R.string.music_account_bili_vip_quality_locked,
                                ),
                                endActions = {
                                    Text(
                                        text = if (account.isVip) vipTitle.orEmpty()
                                        else stringResource(R.string.music_account_bili_vip_inactive),
                                        style = COUITheme.textStyles.bodyM,
                                        color = if (account.isVip) colors.primary else colors.labelSecondaryVariant,
                                    )
                                },
                            )
                        }
                        item {
                            BasicComponent(
                                title = stringResource(R.string.music_account_bili_level_title),
                                summary = levelSummary,
                                endActions = {
                                    Text(
                                        text = "Lv${account.level}",
                                        style = COUITheme.textStyles.bodyM.copy(fontFeatureSettings = "tnum, lnum, kern"),
                                        color = colors.labelSecondaryVariant,
                                    )
                                },
                            )
                        }
                        if (account.synced) {
                            item {
                                BasicComponent(
                                    title = stringResource(R.string.music_account_bili_coins_title),
                                    summary = if (account.bcoinBalance > 0.0) {
                                        stringResource(
                                            R.string.music_account_bili_bcoin_summary,
                                            formatBiliAmount(account.bcoinBalance),
                                        )
                                    } else {
                                        null
                                    },
                                    endActions = {
                                        Text(
                                            text = formatBiliAmount(account.coins),
                                            style = COUITheme.textStyles.bodyM.copy(fontFeatureSettings = "tnum, lnum, kern"),
                                            color = colors.labelSecondaryVariant,
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }
            item("hint") { SettingsHint(stringResource(R.string.music_account_bili_hint)) }
        }
        error?.let { item("error") { AccountNotice(it, Modifier.testTag("bilibili_account_status"), error = true) } }
        notice?.let { item("notice") { AccountNotice(it, Modifier.testTag("bilibili_account_status")) } }
    }

    pendingCaptcha?.let { action ->
        BiliGeetestDialog(
            challenge = action.challenge,
            onDismiss = { pendingCaptcha = null },
            onVerified = { proof -> onCaptchaVerified(action, proof) },
            onError = { msg -> error = msg },
        )
    }

    val risk = pendingRiskVerify
    if (showRiskDialog && risk != null) {
        BiliRiskVerifyDialog(
            verifyUrl = risk.url,
            seedCookies = risk.cookies,
            onDismiss = { showRiskDialog = false },
            onCookiesCaptured = { captured ->
                showRiskDialog = false
                if (!busy) {
                    busy = true
                    error = null
                    notice = null
                    scope.launch {
                        try {
                            finalizeCookiesLogin(risk.expectedRevision, captured)
                        } finally {
                            busy = false
                        }
                    }
                }
            },
            onCompletedWithoutSession = {
                showRiskDialog = false
                notice = riskRetryText
            },
        )
    }

    if (confirmLogout) {
        AccountLogoutDialog(
            platform = platform,
            onDismiss = { confirmLogout = false },
            onConfirm = {
                syncedMid = null
                resetLoginForm()
                relogin = false
                folderCount = 0
                store.clear()
            },
            confirmTag = "confirm_bilibili_logout",
        )
    }
}

internal fun biliAccountIdentifier(profile: BiliAuth.Profile): String = buildList {
    if (profile.mid > 0L) add("UID ${profile.mid}")
    if (profile.level > 0) add("Lv${profile.level}")
}.joinToString(" · ")

internal fun biliVipLabel(profile: BiliAuth.Profile, defaultVip: String, annualVip: String): String? {
    if (!profile.isVip) return null
    return profile.vipLabel.ifBlank { if (profile.vipType >= 2) annualVip else defaultVip }
}

internal fun formatBiliExpiryDate(epochMillis: Long): String? {
    if (epochMillis <= 0L) return null
    return Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).toLocalDate().toString()
}

internal fun formatBiliAmount(value: Double): String {
    if (!value.isFinite() || value <= 0.0) return "0"
    val rounded = value.roundToLong()
    return if (abs(value - rounded) < 0.005) rounded.toString()
    else String.format(Locale.ROOT, "%.1f", value).removeSuffix(".0")
}
