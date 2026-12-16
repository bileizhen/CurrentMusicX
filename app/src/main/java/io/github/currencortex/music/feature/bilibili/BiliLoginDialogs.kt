// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.feature.bilibili

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.Keep
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.currencortex.music.R
import io.github.currencortex.music.core.alt.BiliAuth
import io.github.currencortex.music.ui.component.MusicDialog
import io.github.currencortex.music.ui.component.MusicTextAction
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

private const val BILI_WEBVIEW_UA =
    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

private fun colorToCssHex(argb: Int): String = String.format(Locale.ROOT, "#%06X", argb and 0xFFFFFF)

internal fun isAllowedGeetestHost(host: String?): Boolean {
    val clean = host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return false
    return clean == "bilibili.com" || clean.endsWith(".bilibili.com") ||
        clean == "geetest.com" || clean.endsWith(".geetest.com") ||
        clean == "hdslb.com" || clean.endsWith(".hdslb.com")
}

internal fun buildBiliGeetestHtml(
    gt: String,
    challenge: String,
    bgHex: String = "#FFFFFF",
    textHex: String = "#222222",
    accentHex: String = "#007AFF",
): String {
    val safeGt = JsonPrimitive(gt).toString()
    val safeChallenge = JsonPrimitive(challenge).toString()
    return """
<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
  <style>
    * { box-sizing: border-box; }
    html, body {
      margin: 0;
      padding: 0;
      width: 100%;
      min-height: 100%;
      background: $bgHex;
      color: $textHex;
      font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
    }
    .wrap {
      display: flex;
      flex-direction: column;
      align-items: center;
      justify-content: center;
      min-height: 360px;
      padding: 20px 16px;
      text-align: center;
      gap: 14px;
    }
    #status {
      font-size: 14px;
      line-height: 1.5;
      opacity: 0.78;
    }
    #trigger {
      display: none;
      border: none;
      border-radius: 999px;
      padding: 10px 22px;
      font-size: 14px;
      font-weight: 600;
      background: $accentHex;
      color: #FFFFFF;
    }
  </style>
</head>
<body>
  <div class="wrap">
    <div id="status">正在加载安全验证…</div>
    <button id="trigger" type="button">点击开始安全验证</button>
  </div>
  <script>
    (function () {
      var gt = $safeGt;
      var challenge = $safeChallenge;
      var statusEl = document.getElementById("status");
      var triggerEl = document.getElementById("trigger");
      var captchaInstance = null;

      function setStatus(msg) {
        if (statusEl) statusEl.textContent = msg;
      }

      function showTrigger(label) {
        if (triggerEl) {
          triggerEl.textContent = label || "点击开始安全验证";
          triggerEl.style.display = "inline-block";
        }
      }

      function startCaptcha() {
        if (typeof initGeetest !== "function") {
          setStatus("验证组件加载失败，请重试");
          if (window.BiliGeetestBridge) window.BiliGeetestBridge.onError("验证组件加载失败");
          return;
        }
        initGeetest({
          gt: gt,
          challenge: challenge,
          offline: false,
          new_captcha: true,
          product: "bind",
          width: "100%",
          https: true,
          lang: "zh-cn"
        }, function (captchaObj) {
          captchaInstance = captchaObj;
          captchaObj.onReady(function () {
            setStatus("请完成人机安全验证");
            showTrigger("重新弹出验证");
            try { captchaObj.verify(); } catch (e) {}
          });
          captchaObj.onSuccess(function () {
            var result = captchaObj.getValidate();
            if (result && result.geetest_validate && result.geetest_seccode) {
              setStatus("验证通过，正在提交…");
              if (triggerEl) triggerEl.style.display = "none";
              if (window.BiliGeetestBridge) {
                window.BiliGeetestBridge.onSuccess(
                  result.geetest_challenge || challenge,
                  result.geetest_validate,
                  result.geetest_seccode
                );
              }
            } else if (window.BiliGeetestBridge) {
              window.BiliGeetestBridge.onError("验证结果无效，请重试");
            }
          });
          captchaObj.onError(function (err) {
            var msg = (err && (err.msg || err.message)) || "安全验证异常，请重试";
            setStatus(msg);
            showTrigger("重试验证");
            if (window.BiliGeetestBridge) window.BiliGeetestBridge.onError(msg);
          });
          captchaObj.onClose(function () {
            setStatus("验证已取消，点击下方按钮可重新验证");
            showTrigger("重新弹出验证");
          });
        });
      }

      triggerEl.addEventListener("click", function () {
        if (captchaInstance) {
          try { captchaInstance.verify(); } catch (e) {}
        } else {
          startCaptcha();
        }
      });

      function loadScript(src, fallback) {
        var s = document.createElement("script");
        s.src = src;
        s.async = true;
        s.onload = startCaptcha;
        s.onerror = function () {
          if (fallback) {
            loadScript(fallback, null);
          } else {
            setStatus("无法加载极验组件，请检查网络后重试");
            if (window.BiliGeetestBridge) window.BiliGeetestBridge.onError("无法加载极验组件，请检查网络后重试");
          }
        };
        document.head.appendChild(s);
      }

      loadScript(
        "https://static.geetest.com/static/tools/gt.js",
        "https://static.geetest.com/static/js/gt.0.4.9.js"
      );
    })();
  </script>
</body>
</html>
    """.trimIndent()
}

@Keep
private class BiliGeetestJsBridge(
    private val token: String,
    private val onVerified: (BiliAuth.CaptchaProof) -> Unit,
    private val onError: (String) -> Unit,
) {
    private val finished = AtomicBoolean(false)

    @Keep
    @JavascriptInterface
    fun onSuccess(challenge: String?, validate: String?, seccode: String?) {
        val c = challenge?.trim().orEmpty()
        val v = validate?.trim().orEmpty()
        val s = seccode?.trim().orEmpty()
        if (c.isBlank() || v.isBlank() || s.isBlank()) {
            onError("安全验证结果无效，请重试")
            return
        }
        if (finished.compareAndSet(false, true)) {
            onVerified(BiliAuth.CaptchaProof(token, c, v, s))
        }
    }

    @Keep
    @JavascriptInterface
    fun onError(message: String?) {
        val msg = message?.trim().orEmpty().ifBlank { "安全验证失败，请重试" }
        onError(msg)
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun BiliGeetestDialog(
    challenge: BiliAuth.CaptchaChallenge,
    onDismiss: () -> Unit,
    onVerified: (BiliAuth.CaptchaProof) -> Unit,
    onError: (String) -> Unit,
) {
    val colors = COUITheme.colorScheme
    val latestVerified by rememberUpdatedState(onVerified)
    val latestError by rememberUpdatedState(onError)
    var loadError by remember(challenge) { mutableStateOf<String?>(null) }
    val bgHex = colorToCssHex(colors.cardBackground.toArgb())
    val textHex = colorToCssHex(colors.labelPrimary.toArgb())
    val accentHex = colorToCssHex(colors.primary.toArgb())
    val html = remember(challenge.gt, challenge.challenge, bgHex, textHex, accentHex) {
        buildBiliGeetestHtml(challenge.gt, challenge.challenge, bgHex, textHex, accentHex)
    }

    MusicDialog(
        title = stringResource(R.string.music_account_bili_captcha_title),
        onDismiss = onDismiss,
        alignContent = false,
    ) {
        Column(Modifier.fillMaxWidth().testTag("bilibili_captcha_dialog"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AndroidView(
                factory = { context ->
                    WebView(context).apply {
                        setBackgroundColor(AndroidColor.TRANSPARENT)
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            allowFileAccess = false
                            allowContentAccess = false
                            loadsImagesAutomatically = true
                            userAgentString = BILI_WEBVIEW_UA
                        }
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(this, true)
                        challenge.cookies.forEach { (k, v) ->
                            cm.setCookie("https://passport.bilibili.com/", "$k=$v")
                        }
                        webChromeClient = WebChromeClient()
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val uri = request?.url ?: return true
                                val scheme = uri.scheme?.lowercase(Locale.ROOT)
                                return scheme != "https" || !isAllowedGeetestHost(uri.host)
                            }
                        }
                        addJavascriptInterface(
                            BiliGeetestJsBridge(
                                token = challenge.token,
                                onVerified = { proof -> post { latestVerified(proof) } },
                                onError = { msg ->
                                    post {
                                        loadError = msg
                                        latestError(msg)
                                    }
                                },
                            ),
                            "BiliGeetestBridge",
                        )
                        loadDataWithBaseURL("https://passport.bilibili.com/", html, "text/html", "UTF-8", null)
                    }
                },
                onRelease = { view ->
                    runCatching {
                        view.removeJavascriptInterface("BiliGeetestBridge")
                        view.stopLoading()
                        view.loadUrl("about:blank")
                        view.destroy()
                    }
                },
                modifier = Modifier.fillMaxWidth().height(380.dp),
            )
            loadError?.let { msg ->
                Text(msg, fontSize = 12.sp, color = colors.error)
            }
            MusicTextAction(stringResource(R.string.music_account_cancel), onDismiss)
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun BiliRiskVerifyDialog(
    verifyUrl: String,
    seedCookies: Map<String, String>,
    onDismiss: () -> Unit,
    onCookiesCaptured: (Map<String, String>) -> Unit,
    onCompletedWithoutSession: () -> Unit,
) {
    if (!BiliAuth.isTrustedBiliVerifyUrl(verifyUrl)) {
        LaunchedEffect(verifyUrl) { onDismiss() }
        return
    }
    val latestCaptured by rememberUpdatedState(onCookiesCaptured)
    val latestCompleted by rememberUpdatedState(onCompletedWithoutSession)
    val capturedFlag = remember(verifyUrl) { AtomicBoolean(false) }

    fun readCapturedCookies(): Map<String, String> {
        val cm = CookieManager.getInstance()
        val merged = LinkedHashMap<String, String>()
        merged.putAll(seedCookies)
        listOf("https://passport.bilibili.com/", "https://www.bilibili.com/").forEach { origin ->
            merged.putAll(BiliAuth.parseCookieHeader(cm.getCookie(origin)))
        }
        return merged
    }

    fun tryCaptureSession(): Boolean {
        val cookies = readCapturedCookies()
        if (cookies["SESSDATA"].isNullOrBlank()) return false
        if (!capturedFlag.compareAndSet(false, true)) return true
        runCatching { CookieManager.getInstance().removeAllCookies(null) }
        latestCaptured(cookies)
        return true
    }

    MusicDialog(
        title = stringResource(R.string.music_account_bili_risk_verify_title),
        onDismiss = onDismiss,
        alignContent = false,
    ) {
        Column(Modifier.fillMaxWidth().testTag("bilibili_risk_verify_dialog"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AndroidView(
                factory = { context ->
                    WebView(context).apply {
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            allowFileAccess = false
                            allowContentAccess = false
                            loadsImagesAutomatically = true
                            userAgentString = BILI_WEBVIEW_UA
                        }
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(this, true)
                        seedCookies.forEach { (k, v) ->
                            cm.setCookie("https://passport.bilibili.com/", "$k=$v")
                            cm.setCookie("https://www.bilibili.com/", "$k=$v")
                        }
                        cm.flush()
                        webChromeClient = WebChromeClient()
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val target = request?.url?.toString().orEmpty()
                                if (tryCaptureSession()) return true
                                val uri = request?.url ?: return true
                                val scheme = uri.scheme?.lowercase(Locale.ROOT)
                                if (scheme != "https") return true
                                return !BiliAuth.isTrustedBiliVerifyUrl(target) && !isAllowedGeetestHost(uri.host)
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                tryCaptureSession()
                            }
                        }
                        loadUrl(verifyUrl)
                    }
                },
                onRelease = { view ->
                    runCatching {
                        view.stopLoading()
                        view.loadUrl("about:blank")
                        view.destroy()
                    }
                },
                modifier = Modifier.fillMaxWidth().height(420.dp),
            )
            MusicTextAction(
                stringResource(R.string.music_account_bili_risk_verify_done),
                {
                    if (!tryCaptureSession()) latestCompleted()
                },
                Modifier.testTag("bilibili_risk_verify_done"),
            )
        }
    }
}
