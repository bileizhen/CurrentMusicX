package io.github.currencortex.music.feature.kugou

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.R
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.kugou.KugouLoginOutcome
import io.github.currencortex.music.data.kugou.KugouMultiAccountOption
import io.github.currencortex.music.data.kugou.KugouQrStatus
import io.github.currencortex.music.data.kugou.KugouVipInfo
import io.github.currencortex.music.data.settings.MusicPlatform
import io.github.currencortex.music.feature.account.*
import io.github.currencortex.music.feature.binding.qrPixels
import io.github.currencortex.music.ui.component.DecoratedAvatar
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.TextField
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val QR_SIZE = 512
private const val SMS_COOLDOWN_MS = 60_000L

private enum class KugouLoginTab(val label: String) {
    QR("扫码"),
    SMS("验证码"),
    PASSWORD("密码"),
    TOKEN("Token"),
}

@Composable
internal fun KugouAccountScreen(container: AppContainer, page: AccountPage, cooldown: MutableLongState) {
    val platform = MusicPlatform.KUGOU
    val repository = container.kugou
    val account by repository.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun finishInput() { focus.clearFocus(); keyboard?.hide() }

    var tabIndex by rememberSaveable { mutableIntStateOf(KugouLoginTab.QR.ordinal) }
    var showRelogin by rememberSaveable(account.revision) { mutableStateOf(false) }
    var confirmLogout by remember(account.revision) { mutableStateOf(false) }
    var generation by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var vip by remember(account.revision) { mutableStateOf<KugouVipInfo?>(null) }

    // SMS login state
    var countryCode by rememberSaveable { mutableStateOf("86") }
    var phone by rememberSaveable { mutableStateOf("") }
    var smsCode by remember { mutableStateOf("") }
    var smsCooldownUntil by cooldown
    var multiAccounts by remember { mutableStateOf<List<KugouMultiAccountOption>>(emptyList()) }

    // Password login state
    var pwdAccount by rememberSaveable { mutableStateOf("") }
    var pwdPassword by remember { mutableStateOf("") }
    var revealPassword by remember { mutableStateOf(false) }

    // Token login state
    var tokenUid by rememberSaveable { mutableStateOf("") }
    var tokenValue by remember { mutableStateOf("") }

    val loginVisible = !account.loggedIn || showRelogin
    val activeTab = KugouLoginTab.entries[tabIndex.coerceIn(0, KugouLoginTab.entries.lastIndex)]

    LaunchedEffect(account.revision, account.loggedIn) {
        vip = if (account.loggedIn) (appResult { repository.vipInfo() } as? AppResult.Success)?.value else null
    }

    val qr = rememberLoginQr(
        request = if (activeTab == KugouLoginTab.QR && loginVisible) platform else null,
        generation = generation,
        start = repository::startQrLogin,
        image = { session ->
            withContext(Dispatchers.Default) {
                Bitmap.createBitmap(qrPixels(session.content, QR_SIZE), QR_SIZE, QR_SIZE, Bitmap.Config.ARGB_8888)
            }
        },
        check = {
            LoginQr(when (repository.pollQrLogin(it.key).status) {
                KugouQrStatus.WAITING -> ScanPhase.Waiting
                KugouQrStatus.SCANNED -> ScanPhase.Scanned
                KugouQrStatus.CONFIRMED -> ScanPhase.Confirmed
                KugouQrStatus.EXPIRED -> ScanPhase.Unavailable
            })
        },
        retryErrors = true,
        onSuccess = { showRelogin = false },
    )

    fun sendSms() {
        if (busy || SystemClock.elapsedRealtime() < smsCooldownUntil) return
        finishInput()
        busy = true
        multiAccounts = emptyList()
        status = "正在发送短信验证码…"
        scope.launch {
            when (val result = appResult { repository.sendSmsCode(phone, countryCode) }) {
                is AppResult.Success -> {
                    smsCooldownUntil = SystemClock.elapsedRealtime() + SMS_COOLDOWN_MS
                    status = "验证码已发送，请查收短信"
                }
                is AppResult.Failure -> status = result.message
            }
            busy = false
        }
    }

    fun submitSmsLogin(selectedUserId: Long? = null) {
        if (busy) return
        finishInput()
        busy = true
        status = "正在登录酷狗账号…"
        scope.launch {
            when (val result = appResult { repository.loginBySmsCode(phone, smsCode, countryCode, selectedUserId) }) {
                is AppResult.Success -> when (val outcome = result.value) {
                    is KugouLoginOutcome.Success -> {
                        smsCode = ""
                        multiAccounts = emptyList()
                        showRelogin = false
                        status = "登录成功"
                    }
                    is KugouLoginOutcome.MultiAccount -> {
                        multiAccounts = outcome.accounts
                        status = "该手机号绑定了多个酷狗账号，请选择要登录的账号"
                    }
                }
                is AppResult.Failure -> status = result.message
            }
            busy = false
        }
    }

    fun submitPasswordLogin() {
        if (busy) return
        finishInput()
        busy = true
        status = "正在验证账号与密码…"
        scope.launch {
            when (val result = appResult { repository.loginByPassword(pwdAccount, pwdPassword) }) {
                is AppResult.Success -> when (val outcome = result.value) {
                    is KugouLoginOutcome.Success -> {
                        pwdPassword = ""
                        showRelogin = false
                        status = "登录成功"
                    }
                    is KugouLoginOutcome.MultiAccount -> {
                        multiAccounts = outcome.accounts
                        tabIndex = KugouLoginTab.SMS.ordinal
                        status = "该账号绑定了多个子账号，请使用手机验证码登录选择"
                    }
                }
                is AppResult.Failure -> status = result.message
            }
            busy = false
        }
    }

    fun submitTokenLogin() {
        if (busy) return
        finishInput()
        val parsedUid = tokenUid.trim().toLongOrNull() ?: 0L
        if (parsedUid <= 0L || tokenValue.isBlank()) {
            status = "请输入有效的数字 UID 和 Token"
            return
        }
        busy = true
        status = "正在校验 Token…"
        scope.launch {
            when (val result = appResult { repository.loginByToken(parsedUid, tokenValue) }) {
                is AppResult.Success -> {
                    tokenValue = ""
                    showRelogin = false
                    status = "Token 校验通过，登录成功"
                }
                is AppResult.Failure -> status = result.message
            }
            busy = false
        }
    }

    fun resetForm() {
        finishInput()
        status = ""
        smsCode = ""
        multiAccounts = emptyList()
        pwdPassword = ""
        revealPassword = false
        tokenValue = ""
        tabIndex = KugouLoginTab.QR.ordinal
    }
    page.Content("kugou_account", busy, if (showRelogin) ({ resetForm(); showRelogin = false }) else null) {
        if (!loginVisible) {
            item {
                val expiry = vip?.expireTime?.takeIf(String::isNotBlank)?.let {
                    stringResource(R.string.music_account_kugou_expiry, it.substringBefore(' '))
                }
                AccountProfileCard(
                    name = account.nickname.ifBlank { platform.label }, avatar = account.avatar,
                    identifier = "UID ${account.userId}",
                    membership = listOfNotNull(vip?.label, expiry).filter(String::isNotBlank).joinToString(" · "),
                    busy = busy, onRelogin = { resetForm(); showRelogin = true }, onLogout = { confirmLogout = true },
                    reloginTag = "kugou_relogin", logoutTag = "kugou_logout",
                    modifier = Modifier.testTag("kugou_account_card"),
                )
            }
        } else {
            item("login_card") {
                AccountLoginCard(Modifier.testTag("kugou_login_card")) {
                    SettingsSegmentedControl(KugouLoginTab.entries.map { it.label }, tabIndex, { selected ->
                        finishInput()
                        tabIndex = selected
                        status = ""
                        multiAccounts = emptyList()
                    }, enabled = !busy, tag = "kugou_login_method")

                    when (activeTab) {
                        KugouLoginTab.QR -> AccountQrLogin(platform.label, qr, "kugou_login_qr",
                            "kugou_login_status", "kugou_login", { generation++ })
                        KugouLoginTab.SMS -> {
                            val validPhone = phone.length >= 5 && countryCode.isNotBlank()
                            AccountSmsForm(platform, phone, { phone = it.filter(Char::isDigit).take(15); multiAccounts = emptyList() },
                                smsCode, { smsCode = it.filter(Char::isDigit).take(8) }, smsCooldownUntil, busy,
                                canSend = validPhone, canSubmit = validPhone && smsCode.isNotBlank(),
                                onSend = ::sendSms, onSubmit = { submitSmsLogin() },
                                country = countryCode, onCountryChange = { countryCode = it.filter(Char::isDigit).take(4) }) {
                                if (multiAccounts.isNotEmpty()) {
                                    Column(
                                        Modifier.fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(COUITheme.colorScheme.primary.copy(alpha = .05f))
                                            .padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text("请选择要登录的酷狗账号", style = MusicTheme.typography.actionLink)
                                        multiAccounts.forEach { option ->
                                            Row(
                                                Modifier.fillMaxWidth()
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .clickable(enabled = !busy) { submitSmsLogin(option.userId) }
                                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                DecoratedAvatar(option.avatar.takeIf(String::isNotBlank), null, size = 36.dp)
                                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
                                                    Text(option.nickname, style = MusicTheme.typography.trackTitleCompact)
                                                    Text("UID ${option.userId}", style = MusicTheme.typography.numericCounter,
                                                        color = COUITheme.colorScheme.labelSecondaryVariant)
                                                }
                                                Text("登录", style = MusicTheme.typography.actionLink, color = COUITheme.colorScheme.primary)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        KugouLoginTab.PASSWORD -> {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("账号密码登录", style = MusicTheme.typography.subsectionTitle)
                                TextField(
                                    pwdAccount,
                                    { pwdAccount = it },
                                    singleLine = true,
                                    label = "手机号 / 酷狗号",
                                    modifier = Modifier.fillMaxWidth().testTag("kugou_pwd_account"),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Next),
                                )
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TextField(
                                        pwdPassword,
                                        { pwdPassword = it },
                                        singleLine = true,
                                        label = "密码",
                                        modifier = Modifier.weight(1f).testTag("kugou_pwd_password"),
                                        visualTransformation = if (revealPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                                        keyboardActions = KeyboardActions(onDone = {
                                            if (pwdAccount.isNotBlank() && pwdPassword.isNotEmpty() && !busy) submitPasswordLogin()
                                        }),
                                    )
                                    GlassActionButton(
                                        if (revealPassword) "隐藏" else "显示",
                                        { revealPassword = !revealPassword },
                                        Modifier.width(72.dp),
                                        enabled = !busy,
                                    )
                                }
                                GlassActionButton(
                                    "密码登录",
                                    ::submitPasswordLogin,
                                    Modifier.fillMaxWidth().testTag("kugou_pwd_submit"),
                                    primary = true,
                                    enabled = pwdAccount.isNotBlank() && pwdPassword.isNotEmpty() && !busy,
                                )
                                Text(
                                    "密码经 RSA + AES 加密直连酷狗登录服务，本应用不保存明文密码。若酷狗触发安全验证或手机号绑定多账号，请改用验证码或扫码登录。",
                                    style = COUITheme.textStyles.description,
                                    color = COUITheme.colorScheme.labelSecondaryVariant,
                                )
                            }
                        }

                        KugouLoginTab.TOKEN -> {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("Token 凭据登录", style = MusicTheme.typography.subsectionTitle)
                                TextField(
                                    tokenUid,
                                    { tokenUid = it.filter(Char::isDigit).take(20) },
                                    singleLine = true,
                                    label = "酷狗 UID（userid）",
                                    modifier = Modifier.fillMaxWidth().testTag("kugou_token_uid"),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                                )
                                TextField(
                                    tokenValue,
                                    { tokenValue = it.trim() },
                                    singleLine = true,
                                    label = "Token",
                                    modifier = Modifier.fillMaxWidth().testTag("kugou_token_value"),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = {
                                        if (tokenUid.isNotBlank() && tokenValue.isNotBlank() && !busy) submitTokenLogin()
                                    }),
                                )
                                GlassActionButton(
                                    "验证并登录",
                                    ::submitTokenLogin,
                                    Modifier.fillMaxWidth().testTag("kugou_token_submit"),
                                    primary = true,
                                    enabled = tokenUid.isNotBlank() && tokenValue.isNotBlank() && !busy,
                                )
                                Text(
                                    "支持直接导入已有酷狗 UID 与 Token，保存前将自动联网验证凭据是否有效。",
                                    style = COUITheme.textStyles.description,
                                    color = COUITheme.colorScheme.labelSecondaryVariant,
                                )
                            }
                        }
                    }
                }
            }
            if (activeTab == KugouLoginTab.QR) item { SettingsHint(stringResource(R.string.music_account_kugou_hint)) }
        }
        if (status.isNotBlank()) item { AccountNotice(status, Modifier.testTag("kugou_login_status")) }
    }
    if (confirmLogout) AccountLogoutDialog(platform, { confirmLogout = false }, {
        resetForm()
        busy = true
        scope.launch {
            try {
                val result = appResult { repository.logout() }
                if (result is AppResult.Failure) status = result.message
            } finally { busy = false }
        }
    })
}
