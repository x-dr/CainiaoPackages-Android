package io.github.xdr.cainiaopackages

import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

private const val LOGIN_URL = "https://h5.m.taobao.com/mlapp/olist.html"
private const val SESSION_URL = "https://h5api.m.taobao.com/"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.fillMaxSize()) { PilotScreen() }
            }
        }
    }
}

/** P0 only: interactive first-party login and non-sensitive local session probe. */
@Composable
private fun PilotScreen() {
    var loginOpen by rememberSaveable { mutableStateOf(false) }
    var result by rememberSaveable { mutableStateOf("尚未检查登录状态") }
    fun checkSession() {
        val manager = CookieManager.getInstance()
        manager.flush()
        // Inspect only cookie names. Never display, persist separately, or log values.
        val names = manager.getCookie(SESSION_URL).orEmpty().split(';')
            .map { it.substringBefore('=').trim() }.toSet()
        result = if ("unb" in names) "检测到候选登录 Cookie；仍需通过菜鸟接口验证。"
                 else "未检测到候选登录 Cookie，请确认已完成登录。"
    }
    BackHandler(loginOpen) { loginOpen = false }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("我的包裹", style = MaterialTheme.typography.headlineMedium)
        if (loginOpen) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { loginOpen = false }) { Text("取消") }
                Button(onClick = { checkSession(); loginOpen = false }) { Text("登录完成") }
            }
            var navigationNotice by remember { mutableStateOf("") }
            if (navigationNotice.isNotEmpty()) Text(navigationNotice, style = MaterialTheme.typography.bodySmall)
            AndroidView(
                factory = { context ->
                    WebView(context).apply {
                        CookieManager.getInstance().setAcceptCookie(true)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                if (!request.isForMainFrame) return false
                                val url = request.url
                                val host = url.host?.lowercase().orEmpty()
                                val allowed = url.scheme == "https" && (host == "taobao.com" || host.endsWith(".taobao.com"))
                                if (!allowed) navigationNotice = "登录跳转至未验证域名，已阻止。请记录域名以供 P0 审核。"
                                return !allowed
                            }
                        }
                        loadUrl(LOGIN_URL)
                    }
                },
                modifier = Modifier.fillMaxWidth().weight(1f),
                onRelease = { view -> view.stopLoading(); view.destroy() }
            )
        } else {
            Text("Android P0 · 登录可行性验证", style = MaterialTheme.typography.titleMedium)
            Text(result)
            Button(onClick = { loginOpen = true }, modifier = Modifier.fillMaxWidth()) { Text("登录淘宝账号") }
            OutlinedButton(onClick = { checkSession() }, modifier = Modifier.fillMaxWidth()) { Text("检查登录 Cookie") }
            Text("此版本仅验证 WebView 登录入口，不代表菜鸟包裹接口已可用。", style = MaterialTheme.typography.bodySmall)
        }
    }
}
