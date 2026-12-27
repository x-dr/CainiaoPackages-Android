package io.github.xdr.cainiaopackages

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.edit
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.UUID

internal enum class WebSite(val channel: Channel, val login: String, val api: String, vararg val domains: String) {
    JD(Channel.JD,
        "https://plogin.m.jd.com/login/login?appid=300&returnurl=https%3A%2F%2Ftrade.m.jd.com%2Forder%2Forderlist_jdm.shtml%3ForderType%3Dall%26source%3Dm_outer_jx_order",
        "lop-proxy.jd.com","jd.com"),
    ZTO(Channel.ZTO,"https://www.zto.com/","hdgateway.zto.com","zto.com"),
    SF(Channel.SF,"https://www.sf-express.com/mobile/cn/sc/login","www.sf-express.com","sf-express.com"),
    PDD(Channel.PDD,"https://mobile.yangkeduo.com/orders.html","mobile.yangkeduo.com","yangkeduo.com","pinduoduo.com"),
    MI(Channel.MI,"https://m.mi.com/order/list","m.mi.com","mi.com","xiaomi.com"),
    HW(Channel.HW,"https://m.vmall.com/member/order","openapi.vmall.com","vmall.com","huawei.com","hicloud.com");

    fun allows(url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        return parsed.isHttps && parsed.port == 443 && parsed.username.isEmpty() && parsed.password.isEmpty() &&
            domains.any { parsed.host == it || parsed.host.endsWith("."+it) }
    }

    /** Android WebView automatically attaches X-Requested-With:<packageName>, which causes JD's legacy
     * /user/login.action redirector to bounce to noticeWarning.html; route directly to the official /login/login SPA. */
    fun rewriteLoginNavigation(url: String): String? {
        if (this != JD || !allows(url)) return null
        val parsed = url.toHttpUrlOrNull() ?: return null
        if (parsed.host !in setOf("plogin.m.jd.com", "passport.m.jd.com") || parsed.encodedPath != "/user/login.action") return null
        return parsed.newBuilder()
            .host("plogin.m.jd.com")
            .encodedPath("/login/login")
            .build()
            .toString()
    }

    companion object {
        fun forChannel(ch: Channel) = entries.firstOrNull { it.channel == ch }
    }
}

/** The default WebView profile remains exclusive to Taobao. A cancelled login never
 * touches the profile used by the last successfully connected account. */
internal object WebAccounts {
    private fun prefs(c: Context) = c.getSharedPreferences("web-profiles",Context.MODE_PRIVATE)
    fun id(c: Context, ch: Channel) = prefs(c).getString(ch.name,null)
    private const val JD_ORDERS = "jd-orders-profile"
    fun hasOrders(c: Context, id: String?) = id!=null && prefs(c).getString(JD_ORDERS,null)==id
    fun enableOrders(c: Context) {
        val id = id(c,Channel.JD) ?: return
        prefs(c).edit { putString(JD_ORDERS, id) }
    }

    private var cleaned = false
    fun cleanup(c: Context) {
        if (cleaned) return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return
        cleaned = true
        val active = WebSite.entries.mapNotNull { id(c,it.channel) }.toSet()
        val store = ProfileStore.getInstance()
        for (name in store.allProfileNames) {
            if (name.startsWith("parcel-") && name !in active) runCatching { store.deleteProfile(name) }
        }
    }

    suspend fun cookies(id: String): CookieManager = withContext(Dispatchers.Main) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            ProfileStore.getInstance().getProfile(id)?.cookieManager ?: throw ApiFailure("请重新登录该平台")
        } else {
            throw ApiFailure("请更新 Android 系统 WebView 后重试")
        }
    }

    fun discard(id: String) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return
        val store = ProfileStore.getInstance()
        val profile = store.getProfile(id) ?: return
        profile.webStorage.deleteAllData()
        profile.cookieManager.removeAllCookies {
            profile.cookieManager.flush()
            // Some providers delay profile deletion until the next process start.
            runCatching { store.deleteProfile(id) }
        }
    }

    // KTX SharedPreferences.edit(commit = true) discards the boolean result of commit().
    @SuppressLint("UseKtx")
    fun connect(c: Context, ch: Channel, id: String, orders: Boolean) {
        val previous = id(c,ch)
        val change = prefs(c).edit().putString(ch.name,id)
        if (ch==Channel.JD) change.putString(JD_ORDERS,id.takeIf { orders })
        check(change.commit())
        SessionLedger.reset(c,ch)
        if (previous != null && previous != id) discard(previous)
    }

    @SuppressLint("UseKtx")
    suspend fun logout(c: Context, ch: Channel) = withContext(Dispatchers.Main) {
        val previous = id(c,ch)
        val change = prefs(c).edit().remove(ch.name)
        if (ch==Channel.JD) change.remove(JD_ORDERS)
        check(change.commit())
        if (previous != null) discard(previous)
    }
}

// Official login pages require JavaScript; navigation is locked to site.allows() official HTTPS domains,
// with file/content access disabled, mixed content blocked, and no JavaScript bridge exposed.
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun WebAccountLogin(site: WebSite, onCancel: () -> Unit, onDone: () -> Unit, ztoPhone: String = "") {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val id = remember(site) { "parcel-" + site.name + "-" + UUID.randomUUID() }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var orders by remember(site) { mutableStateOf(site==WebSite.JD) }
    val supported = remember { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }
    BackHandler(busy) {}
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceBetween) {
            TextButton(onClick=onCancel,enabled=!busy) { Text("取消") }
            Button(enabled=supported && !busy,onClick={
                busy = true
                notice = ""
                scope.launch {
                    try {
                        val manager = WebAccounts.cookies(id)
                        if (site == WebSite.ZTO) {
                            val token = withContext(Dispatchers.IO) {
                                manager.flush()
                                CarrierClient(context, Channel.ZTO, manager).verifyWebsite()
                            }
                            withContext(Dispatchers.IO) {
                                CarrierCredentials.loginToken(context, Channel.ZTO, token, ztoPhone.takeIf { it.length == 11 }.orEmpty())
                            }
                            if (WebAccounts.id(context, Channel.ZTO) != null) WebAccounts.logout(context, Channel.ZTO)
                        } else {
                            withContext(Dispatchers.IO) {
                                manager.flush()
                                WebParcelClient(site, manager, orders).verify()
                            }
                            WebAccounts.connect(context, site.channel, id, orders)
                            if (site == WebSite.PDD) withContext(Dispatchers.IO) {
                                CarrierCredentials.clear(context, Channel.PDD)
                            }
                        }
                        onDone()
                    } catch (e: CancellationException) { throw e }
                    catch (_: CarrierSessionRequired) { notice = "请先在官网完成登录" }
                    catch (e: Exception) { notice = message(e) }
                    finally { busy = false }
                }
            }) { Text(if (busy) "验证中…" else "登录完成") }
        }
        if (!supported) {
            Text("此渠道需要支持独立账号存储的 Android 系统 WebView，请更新后重试。")
            return@Column
        }
        Meta("请用本人账号登录"+site.channel.title+"官网，看到订单或运单页后点击「登录完成」，授权只读同步。")
        if (site==WebSite.ZTO) Meta("请在官网选择短信登录并完成滑块验证，进入「我的快递」后再确认。")
        if (site == WebSite.JD) Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
            Checkbox(checked=orders,onCheckedChange={orders=it},enabled=!busy)
            Meta("除快递收件外，同时同步商城订单及物流（最多 30 单）")
        }
        if (site == WebSite.PDD) Meta("网页登录可能使手机上的拼多多 App 退出登录。")
        if (notice.isNotBlank()) Text(notice,color=MaterialTheme.colorScheme.error)
        AndroidView(factory={ c ->
            WebView(c).apply {
                if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return@apply
                WebViewCompat.setProfile(this,id)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                settings.userAgentString = MOBILE_BROWSER_UA
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val url = request.url.toString()
                        val blocked = !site.allows(url)
                        if (blocked) {
                            if (request.isForMainFrame) notice = "已阻止非官方登录跳转"
                            return true
                        }
                        if (request.isForMainFrame) {
                            val rewritten = site.rewriteLoginNavigation(url)
                            if (rewritten != null) {
                                view.loadUrl(rewritten)
                                return true
                            }
                        }
                        return false
                    }
                    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                        (view.parent as? android.view.ViewGroup)?.removeView(view)
                        view.destroy()
                        notice = "登录页面渲染进程异常退出，请取消后重试。"
                        return true
                    }
                }
                loadUrl(site.login)
            }
        },modifier=Modifier.fillMaxWidth().weight(1f),onRelease={
            it.stopLoading()
            it.destroy()
            if (WebAccounts.id(context,site.channel) != id) WebAccounts.discard(id)
        })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PddLoginScreen(onCancel: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var showWeb by remember { mutableStateOf(false) }
    var pastedCookie by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    if (showWeb) {
        BackHandler { showWeb = false }
        WebAccountLogin(WebSite.PDD, onCancel = { showWeb = false }, onDone = onDone)
        return
    }
    BackHandler(busy) {}
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("登录拼多多", fontWeight = FontWeight.SemiBold) },
                navigationIcon = { TextButton(onClick = onCancel, enabled = !busy) { Text("取消") } }
            )
        }
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Card(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("官方网页登录", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Meta("在拼多多官方网页点「手机登录」完成登录，看到订单页后点右上角「登录完成」。网页登录可能会使本机拼多多 App 退出登录。")
                    Button(
                        onClick = { showWeb = true },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("打开拼多多网页登录") }
                }
            }
            Card(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("粘贴 Cookie（不挤掉拼多多 App）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Meta("支持抓包请求头 Cookie、AccessToken、Set-Cookie、cURL、JSON（如 Cookie-Editor）、Netscape 或单独的 PDDAccessToken 值。凭据将由 Android Keystore 加密保存于本机。")
                    OutlinedTextField(
                        value = pastedCookie,
                        onValueChange = { pastedCookie = it; error = "" },
                        enabled = !busy,
                        minLines = 4,
                        maxLines = 8,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        placeholder = { Text("粘贴拼多多请求头或 Cookie") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (error.isNotBlank()) {
                        Surface(
                            Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.errorContainer
                        ) {
                            Text(
                                error,
                                Modifier.padding(12.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty()
                                if (text.isBlank()) {
                                    error = "剪贴板为空或未授予粘贴权限，也可直接长按上方输入框手动粘贴。"
                                } else {
                                    pastedCookie = text
                                    error = ""
                                }
                            },
                            enabled = !busy
                        ) { Text("从剪贴板粘贴") }
                        Button(
                            onClick = {
                                busy = true
                                error = ""
                                scope.launch {
                                    try {
                                        val cookies = PastedCookieParser.validatePddImport(pastedCookie)
                                        withContext(Dispatchers.IO) {
                                            CarrierCredentials.savePddCookies(context, cookies)
                                        }
                                        if (WebAccounts.id(context, Channel.PDD) != null) {
                                            WebAccounts.logout(context, Channel.PDD)
                                        }
                                        onDone()
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        error = message(e)
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            enabled = !busy && pastedCookie.isNotBlank(),
                            modifier = Modifier.weight(1f)
                        ) { Text(if (busy) "导入中…" else "导入 Cookie") }
                    }
                }
            }
        }
    }
}
