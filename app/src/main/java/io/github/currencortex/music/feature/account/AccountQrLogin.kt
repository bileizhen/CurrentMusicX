package io.github.currencortex.music.feature.account

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.R
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.ui.component.LocalMusicPageActive
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.currencortex.music.ui.component.nativeui.GlassActionButton
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.CircularProgressIndicator
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.*

internal enum class ScanPhase { Loading, Waiting, Scanned, Confirmed, Unavailable }

internal data class LoginQr(
    val phase: ScanPhase = ScanPhase.Loading,
    val bitmap: Bitmap? = null,
    val message: String = "",
)

internal suspend fun decodeQrImage(value: String): Bitmap? = withContext(Dispatchers.Default) {
    val bytes = Base64.decode(value.substringAfter("base64,"), Base64.DEFAULT)
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}

/** Acquisition and polling belong to the same job. Switching tabs cancels both, opening a scanner app does not. */
@Composable
internal fun <T> rememberLoginQr(
    request: Any?,
    generation: Int,
    start: suspend () -> T,
    image: suspend (T) -> Bitmap?,
    check: suspend (T) -> LoginQr,
    timeout: Long = 180_000L,
    pollIntervalMs: Long = 2_000L,
    retryErrors: Boolean = false,
    release: suspend (T) -> Unit = {},
    onSuccess: () -> Unit,
): LoginQr {
    val active = LocalMusicPageActive.current
    var qr by remember(request, generation, active) { mutableStateOf(LoginQr()) }
    LaunchedEffect(request, generation, active) {
        if (!active || request == null) return@LaunchedEffect
        val result = appResult {
            val session = start()
            try {
                val bitmap = image(session) ?: return@appResult LoginQr(ScanPhase.Unavailable)
                qr = LoginQr(ScanPhase.Waiting, bitmap)
                withTimeoutOrNull(timeout) {
                    while (qr.phase == ScanPhase.Waiting || qr.phase == ScanPhase.Scanned) {
                        delay(pollIntervalMs)
                        qr = when (val poll = appResult { check(session) }) {
                            is AppResult.Success -> poll.value.copy(bitmap = bitmap)
                            is AppResult.Failure -> {
                                if (!retryErrors) return@withTimeoutOrNull LoginQr(ScanPhase.Unavailable, message = poll.message)
                                qr.copy(message = poll.message)
                            }
                        }
                    }
                    qr.copy(bitmap = null)
                } ?: LoginQr(ScanPhase.Unavailable)
            } finally {
                withContext(NonCancellable) { withTimeoutOrNull(3_000) { appResult { release(session) } } }
            }
        }
        ensureActive()
        when (result) {
            is AppResult.Failure -> qr = LoginQr(ScanPhase.Unavailable, message = result.message)
            is AppResult.Success -> {
                qr = result.value
                if (result.value.phase == ScanPhase.Confirmed) onSuccess()
            }
        }
    }
    return qr
}

@Composable
internal fun AccountQrLogin(
    scanner: String,
    qr: LoginQr,
    imageTag: String,
    statusTag: String,
    refreshTag: String,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = COUITheme.colorScheme
    val title = stringResource(R.string.music_account_scan_title, scanner)
    val loading = qr.phase == ScanPhase.Loading
    val failed = qr.phase == ScanPhase.Unavailable
    val confirmed = qr.phase == ScanPhase.Confirmed
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = COUITheme.textStyles.headlineXS, textAlign = TextAlign.Center)
        // QR symbols need a white quiet zone even in dark mode.
        Box(Modifier.widthIn(max = 224.dp).fillMaxWidth().aspectRatio(1f)
            .background(if (qr.bitmap != null) Color.White else colors.labelPrimary.copy(alpha = .04f),
                RoundedCornerShape(20.dp)).padding(8.dp), contentAlignment = Alignment.Center) {
            when {
                qr.bitmap != null -> Image(qr.bitmap.asImageBitmap(), title, Modifier.fillMaxSize().testTag(imageTag),
                    filterQuality = FilterQuality.None)
                loading -> CircularProgressIndicator(Modifier.size(28.dp))
                else -> Icon(if (confirmed) MusicIcons.Check else MusicIcons.Update, null,
                    Modifier.size(36.dp), tint = colors.labelSecondaryVariant)
            }
        }
        Row(Modifier.widthIn(max = 240.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val step = when (qr.phase) {
                ScanPhase.Confirmed -> 2
                ScanPhase.Scanned -> 1
                ScanPhase.Waiting -> 0
                else -> -1
            }
            listOf(R.string.music_account_scan, R.string.music_account_confirm, R.string.music_account_finish)
                .forEachIndexed { index, label ->
                    if (index > 0) Spacer(Modifier.weight(1f).height(2.dp)
                        .background(if (index <= step) colors.primary else colors.labelPrimary.copy(alpha = .10f), CircleShape))
                    Text(stringResource(label),
                        style = if (index <= step) MusicTheme.typography.actionLink else MusicTheme.typography.bodyCompact,
                        color = if (index <= step) colors.primary else colors.labelSecondaryVariant)
                }
        }
        val message = qr.message.ifBlank {
            stringResource(when (qr.phase) {
                ScanPhase.Loading -> R.string.music_account_loading
                ScanPhase.Waiting -> R.string.music_account_waiting
                ScanPhase.Scanned -> R.string.music_account_scanned
                ScanPhase.Confirmed -> R.string.music_account_signed_in
                ScanPhase.Unavailable -> R.string.music_account_expired_qr
            })
        }
        Text(message, Modifier.testTag(statusTag).semantics { liveRegion = LiveRegionMode.Polite },
            color = if (failed) colors.error else colors.labelSecondaryVariant,
            style = MusicTheme.typography.bodyCompact, textAlign = TextAlign.Center)
        GlassActionButton(stringResource(R.string.music_account_refresh_qr), onRefresh,
            Modifier.testTag(refreshTag), primary = failed, enabled = enabled && !loading && !confirmed, fillWidth = false)
    }
}
