package com.custom.statushud

import android.annotation.SuppressLint
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import org.json.JSONArray

@Composable
fun LoginScreen(onLoggedIn: (token: String, user: DiscordUser?) -> Unit) {
    val scope = rememberCoroutineScope()
    var useWebView by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val badToken = stringResource(R.string.login_bad_token)
    val netError = stringResource(R.string.login_check_failed)

    /** Asks Discord whose token it is; a rejected token never gets saved. */
    fun accept(token: String, fromWebView: Boolean) {
        checking = true
        error = null
        scope.launch {
            val result = DiscordApi.me(token)
            checking = false
            result.onSuccess { onLoggedIn(token, it) }.onFailure { e ->
                when {
                    e is MeError.BadToken -> { error = badToken; useWebView = false }
                    // Offline or Discord is down: a token from the login page is real, keep it.
                    fromWebView -> onLoggedIn(token, null)
                    else -> error = netError.format((e as? MeError.Other)?.reason ?: e.message)
                }
            }
        }
    }

    if (useWebView && !checking) {
        Column(Modifier.fillMaxSize()) {
            TextButton(onClick = { useWebView = false }) { Text(stringResource(R.string.back)) }
            DiscordLoginWebView { accept(it, fromWebView = true) }
        }
        return
    }
    var manual by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Box(
            Modifier.size(72.dp).clip(RoundedCornerShape(20.dp)).background(Dc.blurple).align(Alignment.CenterHorizontally),
            contentAlignment = Alignment.Center,
        ) { Text("HUD", color = Color.White, fontWeight = FontWeight.Black, fontSize = 22.sp, letterSpacing = 1.sp) }
        Text(
            "StatusHUD", fontSize = 26.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Text(stringResource(R.string.login_intro), fontSize = 14.sp, color = Dc.muted)
        Text(
            stringResource(R.string.login_tos), fontSize = 12.sp, color = Dc.idle,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Dc.idle.copy(alpha = 0.10f)).padding(10.dp),
        )
        Button(
            onClick = { useWebView = true }, enabled = !checking,
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) { Text(stringResource(R.string.login_with_discord), fontWeight = FontWeight.SemiBold) }
        Text(stringResource(R.string.login_or_paste), fontSize = 12.sp, color = Dc.faint)
        OutlinedTextField(
            value = manual,
            onValueChange = { manual = it.trim(); error = null },
            label = { Text(stringResource(R.string.login_token)) },
            singleLine = true,
            isError = error != null,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(
            onClick = { accept(manual.trim('"'), fromWebView = false) },
            enabled = manual.length > 20 && !checking,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.login_save_token)) }
        if (checking) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.login_checking), fontSize = 13.sp, color = Dc.muted)
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
    }
}

/**
 * Opens discord.com/login and, after sign-in, reads the token from localStorage
 * (through a fresh iframe, since Discord hides window.localStorage).
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun DiscordLoginWebView(onToken: (String) -> Unit) {
    val timeoutFormat = stringResource(R.string.login_timeout)
    val handler = remember { Handler(Looper.getMainLooper()) }
    var progress by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var title by remember { mutableStateOf("") }
    var jsErrors by remember { mutableStateOf(listOf<String>()) }
    var blank by remember { mutableStateOf(false) }
    var loadStartedAt by remember { mutableStateOf(System.currentTimeMillis()) }
    DisposableEffect(Unit) { onDispose { handler.removeCallbacksAndMessages(null) } }

    // Watchdog: tell the user if the page never loads or renders nothing.
    LaunchedEffect(loadStartedAt) {
        blank = false
        delay(12_000)
        webView?.evaluateJavascript(
            "(function(){var a=document.getElementById('app-mount');return a?a.innerText.length:-1})()"
        ) { len -> blank = (len?.toIntOrNull() ?: 0) <= 0 }
        delay(8_000)
        if (progress < 100 && error == null) {
            error = timeoutFormat.format(progress)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text(
                "discord.com/login · $progress%" + if (title.isNotBlank()) " · $title" else "",
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = {
                error = null
                loadStartedAt = System.currentTimeMillis()
                webView?.loadUrl("https://discord.com/login")
            }) { Text(stringResource(R.string.reload)) }
        }
        if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
        error?.let {
            Text(
                stringResource(R.string.login_load_failed, it),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(12.dp),
            )
        }
        if (blank) {
            Text(
                stringResource(R.string.login_blank) +
                    (if (jsErrors.isNotEmpty()) "\n" + stringResource(R.string.login_page_errors) + "\n" + jsErrors.joinToString("\n") else "") +
                    "\n" + stringResource(R.string.login_blank_hint),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(12.dp),
            )
        }
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            onRelease = { wv ->
                // Fully shut the web client down when leaving the login page.
                wv.stopLoading()
                wv.loadUrl("about:blank")
                wv.onPause()
                wv.destroy()
            },
            factory = { ctx ->
                WebView(ctx).apply {
                    webView = this
                    // Without this the page gets a zero-height viewport inside Compose,
                    // and Discord (laid out with 100vh) renders a blank screen.
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.databaseEnabled = true
                    // Keep the stock WebView user agent so it matches the Client Hints.
                    // Inspecting the page (and its token) over USB only in debug builds.
                    WebView.setWebContentsDebuggingEnabled(
                        ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
                    )
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().flush()
                    // The captcha (hCaptcha) runs in a third-party iframe.
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView, newProgress: Int) {
                            progress = newProgress
                        }

                        override fun onReceivedTitle(view: WebView, t: String?) {
                            title = t.orEmpty()
                        }

                        override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                            if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                jsErrors = (jsErrors + m.message().take(200)).takeLast(3)
                            }
                            return false
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String?) {
                            CookieManager.getInstance().flush()
                        }

                        override fun onReceivedError(
                            view: WebView, request: WebResourceRequest, err: WebResourceError,
                        ) {
                            if (request.isForMainFrame) error = "${err.description} (${err.errorCode})"
                        }

                        override fun onReceivedHttpError(
                            view: WebView, request: WebResourceRequest, response: WebResourceResponse,
                        ) {
                            if (request.isForMainFrame) error = "HTTP ${response.statusCode}"
                        }
                    }
                    var done = false
                    val poll = object : Runnable {
                        override fun run() {
                            if (done) return
                            evaluateJavascript(EXTRACT_JS) { result ->
                                val token = parseToken(result)
                                if (token != null && !done) {
                                    done = true
                                    // Persist the WebView session (cookies + DOM storage) so Discord
                                    // doesn't see a torn-down login and invalidate the token.
                                    // Park the page so the Discord web client stops running (and keeping its
                                    // own gateway session on this token), but keep cookies/storage.
                                    stopLoading()
                                    loadUrl("about:blank")
                                    CookieManager.getInstance().flush()
                                    onToken(token)
                                } else {
                                    handler.postDelayed(this, 1500)
                                }
                            }
                        }
                    }
                    loadUrl("https://discord.com/login")
                    handler.postDelayed(poll, 3000)
                }
            },
        )
    }
}

private const val EXTRACT_JS = """
(function(){
  try {
    if (!document.body) return null;
    var f = document.createElement('iframe');
    f.style.display = 'none';
    document.body.appendChild(f);
    var t = f.contentWindow.localStorage.getItem('token');
    f.remove();
    return t;
  } catch (e) { return null; }
})()
"""

/** evaluateJavascript returns a JSON value, and the token in localStorage is quoted too. */
private fun parseToken(result: String?): String? {
    if (result.isNullOrBlank() || result == "null") return null
    return runCatching {
        JSONArray("[$result]").optString(0).trim().trim('"').takeIf { it.length > 20 }
    }.getOrNull()
}
