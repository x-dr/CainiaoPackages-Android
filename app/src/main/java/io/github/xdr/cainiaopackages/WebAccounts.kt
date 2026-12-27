package io.github.xdr.cainiaopackages

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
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
    JD(Channel.JD,"https://trade.m.jd.com/order/orderlist_jdm.shtml?orderType=all&source=m_outer_jx_order",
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
        prefs(c).edit().putString(JD_ORDERS,id).apply()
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
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) throw ApiFailure("请更新 Android 系统 WebView 后重试")
        ProfileStore.getInstance().getProfile(id)?.cookieManager ?: throw ApiFailure("请重新登录该平台")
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

    fun connect(c: Context, ch: Channel, id: String, orders: Boolean) {
        val previous = id(c,ch)
        val change = prefs(c).edit().putString(ch.name,id)
        if (ch==Channel.JD) change.putString(JD_ORDERS,id.takeIf { orders })
        check(change.commit())
        SessionLedger.reset(c,ch)
        if (previous != null && previous != id) discard(previous)
    }

    suspend fun logout(c: Context, ch: Channel) = withContext(Dispatchers.Main) {
        val previous = id(c,ch)
        val change = prefs(c).edit().remove(ch.name)
        if (ch==Channel.JD) change.remove(JD_ORDERS)
        check(change.commit())
        if (previous != null) discard(previous)
    }
}

@Composable
internal fun WebAccountLogin(site: WebSite, onCancel: () -> Unit, onDone: () -> Unit) {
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
                        withContext(Dispatchers.IO) {
                            manager.flush()
                            if (site==WebSite.ZTO) CarrierClient(context,Channel.ZTO,manager).verifyWebsite()
                            else WebParcelClient(site,manager,orders).verify()
                        }
                        WebAccounts.connect(context,site.channel,id,orders)
                        if (site==WebSite.ZTO) CarrierCredentials.clear(context,Channel.ZTO)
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
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val blocked = !site.allows(request.url.toString())
                        if (blocked && request.isForMainFrame) notice = "已阻止非官方登录跳转"
                        return blocked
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
