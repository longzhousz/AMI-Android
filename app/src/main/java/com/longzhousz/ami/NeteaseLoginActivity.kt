package com.longzhousz.ami

import android.os.Bundle
import android.webkit.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.longzhousz.ami.core.neteaseLoginUrl
import com.longzhousz.ami.ui.ActionIcon
import com.longzhousz.ami.ui.AmiTheme
import com.longzhousz.ami.ui.GlassBackdropHost
import com.longzhousz.ami.ui.GlassButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Official login in AMI's own WebView; no external browser/app credentials are read. */
class NeteaseLoginActivity : ComponentActivity() {
    private lateinit var web: WebView
    private var confirming by mutableStateOf(false)
    private var loginError by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        web = WebView(this)
        @Suppress("SetJavaScriptEnabled")
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = false
        web.settings.allowContentAccess = false
        web.settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        web.webViewClient =
            object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean = request.isForMainFrame && !neteaseLoginUrl(request.url.toString())
            }
        val tempo = (application as AmiApplication).repository.motionTempo
        setContent {
            val motionTempo by tempo.collectAsStateWithLifecycle()
            AmiTheme(intent.getStringExtra("theme") ?: "system", motionTempo = motionTempo) {
                GlassBackdropHost(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                        LoginToolbar(confirming, ::finish, ::confirmLogin)
                        Text(
                            loginError ?: "在官方页面完成登录后，点「完成登录」。",
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (loginError == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                        )
                        AndroidView(factory = { web }, modifier = Modifier.fillMaxWidth().weight(1f))
                    }
                }
            }
        }
        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        cookies.setAcceptThirdPartyCookies(web, false)
        cookies.removeAllCookies { if (!isFinishing && !isDestroyed) web.loadUrl("https://music.163.com/m/login") }
    }

    private fun confirmLogin() {
        if (confirming) return
        confirming = true
        loginError = null
        lifecycleScope.launch {
            try {
                val ownSession = CookieManager.getInstance().getCookie("https://music.163.com/").orEmpty()
                (application as AmiApplication).repository.cloud.login(ownSession)
                setResult(RESULT_OK)
                finish()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                loginError = error.message?.take(120) ?: "请完成登录后重试"
            } finally {
                confirming = false
            }
        }
    }

    override fun onDestroy() {
        if (::web.isInitialized) {
            web.stopLoading()
            (web.parent as? android.view.ViewGroup)?.removeView(web)
            web.destroy()
        }
        CookieManager.getInstance().removeAllCookies(null)
        super.onDestroy()
    }
}

@Composable
private fun LoginToolbar(
    confirming: Boolean,
    onClose: () -> Unit,
    onConfirm: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ActionIcon(Icons.Rounded.Close, "取消", onClose)
        Text("网易云登录", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        GlassButton(onConfirm, enabled = !confirming, primary = true) {
            if (confirming) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(if (confirming) "正在验证" else "完成登录")
        }
    }
}
