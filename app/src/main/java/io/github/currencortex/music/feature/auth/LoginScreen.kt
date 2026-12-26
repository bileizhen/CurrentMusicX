package io.github.currencortex.music.feature.auth

import io.github.currencortex.music.R
import io.github.currencortex.music.ui.component.musicScrollPadding
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.theme.COUITheme
import android.os.SystemClock
import kotlinx.coroutines.delay
import io.github.currencortex.music.data.auth.RegistrationInput

@Composable fun LoginScreen(vm: AuthViewModel, addingAccount: Boolean = false, onDone: () -> Unit = {},
    showTitle: Boolean = true, contentTopInset: androidx.compose.ui.unit.Dp = 0.dp, onBack: (() -> Unit)? = null) {
    val state by vm.state.collectAsStateWithLifecycle()
    val account by vm.account.collectAsStateWithLifecycle()
    val challenge by vm.loginChallenge.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    DisposableEffect(vm) { onDispose { vm.dismissLogin() } }
    var username by rememberSaveable { mutableStateOf("") }
    // Password is intentionally not saved in SavedState or a persistent store.
    var password by remember { mutableStateOf("") }
    var register by rememberSaveable { mutableStateOf(false) }
    var emailLogin by rememberSaveable { mutableStateOf(false) }
    var phone by rememberSaveable { mutableStateOf(false) }
    var nickname by rememberSaveable { mutableStateOf("") }
    var contact by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var revealPassword by remember { mutableStateOf(false) }
    var recovering by remember { mutableStateOf(false) }
    val resetDeadline by vm.resetCodeUntil.collectAsStateWithLifecycle()
    LaunchedEffect(state.message) {
        if (state.message == "密码已重置，请使用新密码登录") { recovering = false; password = ""; revealPassword = false }
    }
    val deadline by vm.codeUntil.collectAsStateWithLifecycle()
    val emailDeadline by vm.loginEmailCodeUntil.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(deadline, emailDeadline) {
        now = SystemClock.elapsedRealtime()
        while (now < maxOf(deadline, emailDeadline)) { delay(1000); now = SystemClock.elapsedRealtime() }
    }
    LaunchedEffect(state.message) { if (addingAccount && state.message in listOf("登录成功", "注册成功")) onDone() }
    // Entering the page starts a clean attempt: a stale error must not greet the user.
    LaunchedEffect(Unit) { vm.clearMessage() }
    LaunchedEffect(state.message, state.failed, account.error) {
        if (challenge == null) (if (state.failed) state.message else account.error)?.let(vm.errorNotices::show)
    }
    // Editing any field clears the previous outcome, so the message never describes stale input.
    fun edit(block: () -> Unit) { block(); if (state.message != null) vm.clearMessage() }
    val colors = COUITheme.colorScheme
    val secondary = colors.labelSecondaryVariant
    val form: @Composable (androidx.compose.ui.unit.Dp) -> Unit = { topInset ->
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState())
        .padding(musicScrollPadding(PaddingValues(16.dp, topInset + 8.dp, 16.dp, 32.dp))).testTag("login_screen"),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (challenge != null) TwoFactorLoginCard(requireNotNull(challenge), state.loading,
            state.message.takeIf { state.failed }, vm::clearMessage, vm::verifyLogin, vm::dismissLogin)
        else {
        account.account?.takeIf { !addingAccount }?.let {
            Text(it.nickname, style = MusicTheme.typography.pageTitle)
            GlassActionButton("退出登录", onClick = { vm.logout() }, enabled = !state.loading)
        } ?: run {
            val canLogin = !state.loading && if (emailLogin) contact.isNotBlank() && code.isNotBlank()
                else username.isNotBlank() && password.isNotBlank()
            val canRegister = username.isNotBlank() && password.length >= 6 && contact.isNotBlank() &&
                code.isNotBlank() && !state.loading
            fun submit() {
                if (emailLogin) vm.loginWithEmail(contact, code) else vm.login(username, password)
                password = ""; code = ""
            }
            SettingsGroup(Modifier.fillMaxWidth().testTag(if (register) "register_card" else "login_card")) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // The mode switch lives in the header so it stays visible without scrolling.
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (register) "注册 CurrentMusic" else "登录 CurrentMusic", Modifier.weight(1f),
                            style = MusicTheme.typography.dialogTitle)
                        GlassActionButton(if (register) "返回登录" else "注册", {
                            register = !register; password = ""; code = ""; contact = ""; revealPassword = false
                        }, Modifier.testTag("login_switch_mode"), enabled = !state.loading, fillWidth = false)
                    }
                    if (!register) SettingsSegmentedControl(listOf("密码登录", "邮箱验证码"), if (emailLogin) 1 else 0, {
                        edit { emailLogin = it == 1; password = ""; code = ""; revealPassword = false }
                    }, enabled = !state.loading, tag = "login_method")
                    if (!register && emailLogin) {
                        Text("使用已绑定的邮箱登录。", style = MusicTheme.typography.bodyCompact, color = secondary)
                        TextField(contact, { edit { contact = it } }, label = "邮箱", singleLine = true,
                            enabled = !state.loading,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                            modifier = Modifier.fillMaxWidth().testTag("login_email"))
                        TextField(code, { edit { code = it.filter { char -> char in '0'..'9' }.take(6) } },
                            label = "邮箱验证码", singleLine = true, enabled = !state.loading,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { if (canLogin) submit() }),
                            modifier = Modifier.fillMaxWidth().testTag("login_email_code"))
                        GlassActionButton(if (emailDeadline > now) "${(emailDeadline - now + 999) / 1000}s 后重发" else "获取登录验证码",
                            { vm.loginEmailCode(contact) }, enabled = contact.isNotBlank() && !state.loading && now >= emailDeadline,
                            modifier = Modifier.testTag("login_email_send_code"))
                    } else {
                    Text(if (register) "注册后可同步我喜欢与歌单。" else "用户名或手机号均可。",
                        style = MusicTheme.typography.bodyCompact, color = secondary)
                    // One label per field, keyboard hints and a reveal toggle replace the bare rows.
                    TextField(username, { edit { username = it } }, singleLine = true, label = "用户名",
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Next, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth().testTag("login_username"))
                    TextField(password, { edit { password = it } }, singleLine = true, label = "密码",
                        visualTransformation = if (revealPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = if (register) ImeAction.Next else ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { if (canLogin) submit() }),
                        trailingIcon = {
                            Box(Modifier.size(48.dp).clickable(role = Role.Button,
                                    interactionSource = remember { MutableInteractionSource() }, indication = null) { revealPassword = !revealPassword }
                                    .testTag("login_password_toggle"),
                                contentAlignment = Alignment.Center) {
                                Image(painterResource(if (revealPassword) R.drawable.auth_password_hidden else R.drawable.auth_password_visible),
                                    contentDescription = if (revealPassword) "隐藏密码" else "显示密码",
                                    modifier = Modifier.size(20.dp), colorFilter = ColorFilter.tint(secondary))
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("login_password"))
                    }
                    if (!register) GlassActionButton("忘记密码？", onClick = { vm.clearMessage(); recovering = true }, fillWidth = false,
                        enabled = !state.loading, modifier = Modifier.testTag("forgot_password"))
                    // Registration needs a 6-character password; say so instead of only greying the button.
                    if (register && password.isNotEmpty() && password.length < 6)
                        Text("密码至少 6\u00A0位（当前 ${password.length}\u00A0位）", style = MusicTheme.typography.numericCounter,
                            color = colors.error, modifier = Modifier.testTag("register_password_hint"))
                    if (register) {
                        TextField(nickname, { edit { nickname = it } }, singleLine = true, label = "昵称（可选）",
                            modifier = Modifier.fillMaxWidth().testTag("register_nickname"))
                        SettingsSegmentedControl(listOf("邮箱验证", "手机验证"), if (phone) 1 else 0, {
                            phone = it == 1; contact = ""; code = ""
                        }, enabled = !state.loading, tag = "register_verification")
                        TextField(contact, { edit { contact = it } }, singleLine = true,
                            label = if (phone) "手机号" else "邮箱",
                            keyboardOptions = KeyboardOptions(keyboardType = if (phone) KeyboardType.Phone else KeyboardType.Email),
                            modifier = Modifier.fillMaxWidth().testTag("register_contact"))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextField(code, { edit { code = it } }, singleLine = true, label = "验证码",
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { if (canRegister) {
                                    vm.register(RegistrationInput(username, password, nickname, contact, code, phone)); password = ""; code = ""
                                } }),
                                modifier = Modifier.weight(1f).testTag("register_code"))
                            GlassActionButton(if (deadline > now) "${(deadline - now + 999) / 1000}s" else "获取验证码",
                                onClick = { vm.code(contact, phone) },
                                enabled = contact.isNotBlank() && !state.loading && now >= deadline,
                                modifier = Modifier.testTag("register_send_code"), fillWidth = false)
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    GlassActionButton(if (state.loading) (if (register) "正在注册…" else "正在登录…") else (if (register) "注册" else "登录"), {
                        if (register) { vm.register(RegistrationInput(username, password, nickname, contact, code, phone)); password = ""; code = "" }
                        else submit()
                    }, enabled = if (register) canRegister else canLogin, primary = true,
                        modifier = Modifier.fillMaxWidth().testTag("login_submit"))
                    if (!register) GlassActionButton("使用通行密钥登录", {
                        password = ""; code = ""; vm.loginWithPasskey(context)
                    }, enabled = !state.loading, modifier = Modifier.fillMaxWidth().testTag("login_passkey"))
                }
            }
        }
        }
        if (account.loading) Text("正在验证会话…", style = MusicTheme.typography.bodyCompact, color = secondary)
        state.message?.takeIf { !state.failed }?.let {
            Text(it, style = MusicTheme.typography.bodyCompact, color = secondary, modifier = Modifier.testTag("login_message"))
        }
        if (account.offline) {
            Text("当前离线，会话凭据已保留", style = MusicTheme.typography.bodyCompact, color = secondary)
            GlassActionButton("重新连接", onClick = { vm.retry() })
        }
    }
    }
    SettingsUiScope {
        if (showTitle) MusicSubpage("CurrentMusic 账号", "login_page", onBack, content = form)
        else form(contentTopInset + 16.dp)
    }
    if (recovering) PasswordDialog(true, state.loading, resetDeadline,
        onDismiss = { recovering = false; vm.clearMessage() }, onSendCode = vm::passwordCode,
        onSubmit = { email, code, newPassword, _ -> vm.resetPassword(email, code, newPassword) })
}
