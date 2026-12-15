package io.github.currencortex.music.feature.account

import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.currencortex.music.R
import io.github.currencortex.music.data.settings.MusicPlatform
import io.github.currencortex.music.ui.component.nativeui.GlassActionButton
import io.github.suqi8.coui.kmp.basic.TextField
import kotlinx.coroutines.delay

private enum class SmsFormSpec(
    val countryTag: String,
    val phoneTag: String,
    val codeTag: String,
    val sendTag: String,
    val submitTag: String,
    @StringRes val submitLabel: Int,
) {
    Netease("binding_country", "binding_phone", "binding_code",
        "send_binding_code", "confirm_phone_binding", R.string.account_sms_bind),
    Kugou("kugou_sms_country", "kugou_sms_phone", "kugou_sms_code",
        "kugou_send_sms", "kugou_sms_submit", R.string.account_sms_login),
    Qq("qq_phone_country", "qq_phone_input", "qq_phone_code_input",
        "qq_phone_send_code", "qq_phone_submit", R.string.account_sms_login_qq),
    Bilibili("bili_sms_country", "bili_sms_phone", "bili_sms_code",
        "bili_send_sms", "bili_sms_submit", R.string.account_sms_login),
}

@Composable
internal fun AccountSmsForm(
    platform: MusicPlatform,
    phone: String,
    onPhoneChange: (String) -> Unit,
    code: String,
    onCodeChange: (String) -> Unit,
    cooldownUntil: Long,
    busy: Boolean,
    canSend: Boolean,
    canSubmit: Boolean,
    onSend: () -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
    country: String? = null,
    onCountryChange: (String) -> Unit = {},
    extra: @Composable ColumnScope.() -> Unit = {},
) {
    val spec = when (platform) {
        MusicPlatform.NETEASE -> SmsFormSpec.Netease
        MusicPlatform.KUGOU -> SmsFormSpec.Kugou
        MusicPlatform.QQ_MUSIC -> SmsFormSpec.Qq
        MusicPlatform.BILIBILI -> SmsFormSpec.Bilibili
        MusicPlatform.QISHUI -> return // QR login only.
    }
    val focus = LocalFocusManager.current
    val submitEnabled = canSubmit && !busy
    fun submit() {
        if (!submitEnabled) return
        focus.clearFocus()
        onSubmit()
    }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val compact = maxWidth < 280.dp * scale
        val countryWidth = minOf(72.dp * scale, maxWidth * .32f)
        val sendWidth = minOf((if (compact) 88.dp else 128.dp) * scale, maxWidth * .46f)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (country != null) {
                    TextField(
                        country, onCountryChange, modifier = Modifier.width(countryWidth).testTag(spec.countryTag),
                        label = stringResource(R.string.account_sms_country), singleLine = true, enabled = !busy,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                    )
                }
                TextField(
                    phone, onPhoneChange, modifier = Modifier.weight(1f).testTag(spec.phoneTag),
                    label = stringResource(R.string.account_sms_phone), singleLine = true, enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                TextField(
                    code, onCodeChange, modifier = Modifier.weight(1f).testTag(spec.codeTag),
                    label = stringResource(R.string.account_sms_code), singleLine = true, enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                )
                SmsSendButton(cooldownUntil, canSend && !busy, compact, onSend,
                    Modifier.width(sendWidth).testTag(spec.sendTag))
            }
            extra()
            GlassActionButton(
                stringResource(spec.submitLabel), ::submit, Modifier.fillMaxWidth().testTag(spec.submitTag),
                primary = true, enabled = submitEnabled,
            )
        }
    }
}

@Composable
private fun SmsSendButton(
    cooldownUntil: Long,
    enabled: Boolean,
    compact: Boolean,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    fun remainingMillis() = cooldownUntil - SystemClock.elapsedRealtime()
    var remaining by remember(cooldownUntil) { mutableLongStateOf(remainingMillis()) }
    if (remaining > 0) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(lifecycle, cooldownUntil) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                remaining = remainingMillis()
                while (remaining > 0) {
                    // Wake at the next displayed second, including a partial first second on resume.
                    delay((remaining - 1) % 1_000 + 1)
                    remaining = remainingMillis()
                }
            }
        }
    }
    val label = if (remaining > 0) {
        stringResource(if (compact) R.string.account_sms_retry_short else R.string.account_sms_retry,
            (remaining + 999) / 1_000)
    } else {
        stringResource(if (compact) R.string.account_sms_send_short else R.string.account_sms_send)
    }
    GlassActionButton(label, onSend, modifier, enabled = enabled && remaining <= 0)
}
