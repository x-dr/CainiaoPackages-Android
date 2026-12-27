package io.github.xdr.cainiaopackages

import android.webkit.CookieManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import okhttp3.Cookie
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

internal val parcelHttp = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
    .retryOnConnectionFailure(false).connectTimeout(15,TimeUnit.SECONDS).readTimeout(20,TimeUnit.SECONDS)
    .callTimeout(25,TimeUnit.SECONDS).build()

private fun JSONObject.body() = toString().toRequestBody("application/json;charset=utf-8".toMediaType())

internal interface CookieSource {
    fun cookieHeader(url: HttpUrl): String
    fun absorb(url: HttpUrl, setCookies: List<String>)
    fun cookieValue(name: String, host: String, ignoreCase: Boolean = false): String
}

internal class WebViewCookieSource(private val site: WebSite, private val manager: CookieManager) : CookieSource {
    override fun cookieHeader(url: HttpUrl): String = when {
        site == WebSite.PDD -> CookieJarUtil.mergeCookieHeaders(
            manager.getCookie(url.toString()),
            manager.getCookie("https://api.pinduoduo.com/")
        )
        site == WebSite.JD && url.host == "lop-proxy.jd.com" ->
            manager.getCookie("https://jd.com/").takeUnless { it.isNullOrBlank() }
                ?: manager.getCookie(url.toString()).orEmpty()
        else -> manager.getCookie(url.toString()).orEmpty()
    }

    override fun absorb(url: HttpUrl, setCookies: List<String>) {
        if (setCookies.isEmpty()) return
        for (raw in setCookies) manager.setCookie(url.toString(), raw)
        manager.flush()
    }

    override fun cookieValue(name: String, host: String, ignoreCase: Boolean): String {
        val url = "https://$host/".toHttpUrl()
        val header = cookieHeader(url)
        val direct = CookieJarUtil.cookieValue(header, name, ignoreCase)
        if (direct.isNotBlank() || site != WebSite.MI) return direct
        return CookieJarUtil.cookieValue(manager.getCookie("https://account.xiaomi.com/"), name, ignoreCase)
    }
}

internal class StoredCookieSource(
    private val site: WebSite,
    initial: List<StoredCookie>,
    private val persist: (List<StoredCookie>) -> Unit = {}
) : CookieSource {
    private var cookies: List<StoredCookie> = initial.toList()
    private val allowedDomains: List<String> = site.domains.toList()

    @Synchronized
    fun snapshot(): List<StoredCookie> = cookies.toList()

    @Synchronized
    override fun cookieHeader(url: HttpUrl): String =
        if (site == WebSite.PDD) CookieJarUtil.pddCookieHeader(cookies)
        else CookieJarUtil.cookieHeader(url.host, cookies)

    @Synchronized
    override fun absorb(url: HttpUrl, setCookies: List<String>) {
        if (setCookies.isEmpty()) return
        val parsed = setCookies.mapNotNull { Cookie.parse(url, it) }
            .map {
                StoredCookie(
                    name = it.name, value = it.value, domain = it.domain, path = it.path,
                    secure = it.secure, httpOnly = it.httpOnly,
                    expiresAt = if (it.persistent) it.expiresAt else null
                )
            }
            .filter { CookieJarUtil.hostInDomains(it.domain, allowedDomains) }
        if (parsed.isEmpty()) return
        val merged = CookieJarUtil.merge(cookies, parsed)
        if (merged != cookies) {
            cookies = merged
            persist(merged)
        }
    }

    @Synchronized
    override fun cookieValue(name: String, host: String, ignoreCase: Boolean): String {
        val now = System.currentTimeMillis()
        val filtered = cookies.filter {
            it.value.isNotEmpty() && !it.value.equals("EXPIRED", true) &&
                (it.expiresAt == null || it.expiresAt > now)
        }
        val onHost = filtered.firstOrNull {
            CookieJarUtil.hostMatchesDomain(host, it.domain) &&
                (it.name == name || (ignoreCase && it.name.equals(name, true)))
        }
        if (onHost != null) return onHost.value
        return filtered.firstOrNull {
            it.name == name || (ignoreCase && it.name.equals(name, true))
        }?.value.orEmpty()
    }
}

internal data class ProtocolHop(val status: Int, val location: String, val setCookies: List<String>, val body: String = "")

internal object ChannelProtocolHelpers {
    private val hwCsrfRegex = Regex("""csrftoken\s*=\s*"([A-Za-z0-9]+)"""")
    private val miSsoDomains = listOf("mi.com", "xiaomi.com")

    fun extractHwCsrf(script: String): String? =
        hwCsrfRegex.find(script)?.groupValues?.getOrNull(1)?.takeIf(String::isNotBlank)

    fun extractJdVisitor(jdaCookie: String): String =
        jdaCookie.split('.').getOrNull(1)?.trim().orEmpty().ifBlank { "unknown" }

    fun isAllowedMiSsoUrl(url: HttpUrl): Boolean =
        url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
            CookieJarUtil.hostInDomains(url.host, miSsoDomains)

    /** Renew expired Xiaomi Mall serviceToken using passToken (max 6 hops, strictly mi.com/xiaomi.com HTTPS). */
    suspend fun renewMiSso(
        cookies: CookieSource,
        fetchHop: suspend (HttpUrl, String) -> ProtocolHop
    ): Boolean {
        val passToken = cookies.cookieValue("passToken", "account.xiaomi.com")
        if (passToken.isBlank()) return false
        val beforeToken = cookies.cookieValue("serviceToken", "m.mi.com")
        var current: HttpUrl = ("https://m.mi.com/v1/authorize/sso?client_id=180100031051&callback=" +
            URLEncoder.encode("https://m.mi.com/order/list", "UTF-8")).toHttpUrl()
        repeat(6) {
            if (!isAllowedMiSsoUrl(current)) return false
            val hop = fetchHop(current, cookies.cookieHeader(current))
            cookies.absorb(current, hop.setCookies)
            val afterToken = cookies.cookieValue("serviceToken", "m.mi.com")
            if (afterToken.isNotBlank() && afterToken != beforeToken) return true
            if (hop.location.isBlank()) return false
            current = current.resolve(hop.location) ?: return false
        }
        return false
    }

    /** Refresh Huawei Mall CSRF token via https://openapi.vmall.com/csrftoken.js (no JS execution). */
    suspend fun refreshHwCsrf(
        cookies: CookieSource,
        fetchScript: suspend (HttpUrl, String) -> ProtocolHop
    ): String? {
        val url = "https://openapi.vmall.com/csrftoken.js".toHttpUrl()
        val hop = fetchScript(url, cookies.cookieHeader(url))
        cookies.absorb(url, hop.setCookies)
        val token = extractHwCsrf(hop.body) ?: return null
        cookies.absorb(url, listOf("CSRF-TOKEN=$token; Domain=.vmall.com; Path=/; Secure"))
        return token
    }
}

/** One WebView profile or encrypted cookie source per platform. Only explicitly selected HTTPS services are queried. */
internal class WebParcelClient(
    private val site: WebSite, private val cookies: CookieSource,
    private val jdOrders: Boolean = false,
    private val current: () -> Boolean = { true }
) {
    constructor(
        site: WebSite, manager: CookieManager,
        jdOrders: Boolean = false,
        current: () -> Boolean = { true }
    ) : this(site, WebViewCookieSource(site, manager), jdOrders, current)

    private val ch = site.channel
    internal val jd by lazy {
        check(site == WebSite.JD)
        val express = JdExpressClient { path, payload ->
            request(
                path, payload.toString().toRequestBody("application/json;charset=utf-8".toMediaType()),
                retry = path in setOf("/order/searchOrderNew", "/order/queryExpressTraceGroupPublicNew")
            )
        }
        JdClient(express, if (jdOrders) { call, body ->
            val visitor = ChannelProtocolHelpers.extractJdVisitor(cookies.cookieValue("__jda", "api.m.jd.com"))
            request("/api", call.form(body, visitor), order = call, retry = false)
        } else null)
    }

    private fun invalid(): Nothing = throw ApiFailure(ch.label+"未返回有效数据，请在官网检查登录或验证要求")

    private suspend fun executeProtocolHop(url: HttpUrl, cookieHeader: String, referer: String, origin: String? = null): ProtocolHop {
        val builder = Request.Builder().url(url)
            .header("User-Agent", MOBILE_BROWSER_UA)
            .header("Referer", referer)
        if (origin != null) builder.header("Origin", origin)
        if (cookieHeader.isNotBlank()) builder.header("Cookie", cookieHeader)
        parcelHttp.newCall(builder.build()).awaitResponse().use { r ->
            return ProtocolHop(r.code, r.header("Location").orEmpty(), r.headers("Set-Cookie"), r.body?.string().orEmpty())
        }
    }

    private suspend fun performRequest(
        path: String, body: RequestBody?, query: Map<String, String>,
        html: Boolean, order: JdOrderCall?, retry: Boolean
    ): Pair<Int, JSONObject> {
        coroutineContext.ensureActive()
        if (!current()) throw CarrierSessionRequired(ch)
        val origin = when {
            order != null -> "https://o.m.jd.com"
            site == WebSite.JD -> "https://logistics-mrd.jd.com"
            else -> "https://" + site.login.toHttpUrl().host
        }
        val host = if (order == null) site.api else "api.m.jd.com"
        val isPddProxy = site == WebSite.PDD && path.startsWith("/proxy/api/api/")
        val url = ("https://" + host + path).toHttpUrl().newBuilder().apply {
            if (order != null) {
                check(site == WebSite.JD && jdOrders && path == "/api" && query.isEmpty())
                addQueryParameter("appid", "order")
                addQueryParameter("functionId", order.function)
            }
            if (isPddProxy && "pdduid" !in query) {
                val uid = cookies.cookieValue("pdd_user_id", host, ignoreCase = true).ifBlank { "0" }
                addQueryParameter("pdduid", uid)
            }
            query.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()
        check(url.host == host && url.isHttps && url.port == 443)
        val cookieHeader = cookies.cookieHeader(url)
        if (cookieHeader.isBlank()) throw CarrierSessionRequired(ch)
        val referer = when {
            site == WebSite.SF -> "$origin/chn/sc/waybill/list"
            isPddProxy -> "$origin/orders.html"
            else -> "$origin/"
        }
        val builder = Request.Builder().url(url)
            .header("User-Agent", MOBILE_BROWSER_UA)
            .header("Cookie", cookieHeader)
            .header("Referer", referer)
        if (isPddProxy) {
            val accessToken = cookies.cookieValue("PDDAccessToken", host, ignoreCase = true)
            if (accessToken.isNotBlank()) builder.header("AccessToken", accessToken)
        }
        if (body != null) {
            builder.post(body).header("Origin", origin)
            when {
                site == WebSite.JD && order == null -> {
                    builder.header("LOP-DN", "logistics-mrd.jd.com")
                        .header("AppParams", """{"appid":158,"ticket_type":"m","biz":"express"}""")
                        .header("ClientInfo", """{"appName":"c2c","client":"m"}""")
                }
                site == WebSite.MI -> {
                    builder.header("X-Requested-With", "XMLHttpRequest")
                        .header("X-User-Agent", "channel/mishop platform/mishop.m")
                }
                order == null -> builder.header("X-Requested-With", "XMLHttpRequest")
            }
            if (site == WebSite.HW) {
                val csrf = cookies.cookieValue("CSRF-TOKEN", host)
                if (csrf.isNotBlank()) builder.header("CsrfToken", csrf)
            }
        }
        parcelHttp.executeRead(builder.build(), retry = retry).use { response ->
            coroutineContext.ensureActive()
            if (!current()) throw CarrierSessionRequired(ch)
            if (response.code == 401 || (response.isRedirect && response.header("Location").orEmpty().contains("/login")))
                throw CarrierSessionRequired(ch)
            if (!response.isSuccessful) invalid()
            cookies.absorb(url, response.headers("Set-Cookie"))
            val text = response.body?.string().orEmpty()
            val result = if (html) StoreParser.page(text) ?: invalid() else
                try { JSONObject(text) } catch (_: org.json.JSONException) { invalid() }
            return response.code to result
        }
    }

    private suspend fun request(path: String, body: RequestBody? = null, query: Map<String,String> = emptyMap(),
                                html: Boolean = false, order: JdOrderCall? = null, retry: Boolean = false): JSONObject {
        if (site == WebSite.HW && body != null && cookies.cookieValue("CSRF-TOKEN", site.api).isBlank()) {
            runCatching {
                ChannelProtocolHelpers.refreshHwCsrf(cookies) { u, h ->
                    executeProtocolHop(u, h, referer = "https://m.vmall.com/", origin = "https://m.vmall.com")
                }
            }
        }
        var (httpCode, result) = performRequest(path, body, query, html, order, retry)
        var code = when (site) {
            WebSite.PDD -> result.str("error_code", "errorCode")
            WebSite.HW -> result.str("resultCode")
            else -> result.str("code")
        }
        if (site == WebSite.MI && code == "10001002") {
            val renewed = runCatching {
                ChannelProtocolHelpers.renewMiSso(cookies) { u, h ->
                    executeProtocolHop(u, h, referer = "https://m.mi.com/order/list")
                }
            }.getOrDefault(false)
            if (renewed) {
                val retried = performRequest(path, body, query, html, order, retry = false)
                httpCode = retried.first
                result = retried.second
                code = result.str("code")
            }
        } else if (site == WebSite.HW && code == "200917") {
            val refreshed = runCatching {
                ChannelProtocolHelpers.refreshHwCsrf(cookies) { u, h ->
                    executeProtocolHop(u, h, referer = "https://m.vmall.com/", origin = "https://m.vmall.com")
                }
            }.getOrNull() != null
            if (refreshed) {
                val retried = performRequest(path, body, query, html, order, retry = false)
                httpCode = retried.first
                result = retried.second
                code = result.str("resultCode")
            }
        }
        if (AccountPolicy.expired(ch, httpCode, code, true)) throw CarrierSessionRequired(ch)
        if (order != null && code != "0") invalid()
        if (site == WebSite.SF) {
            if (code != "0") invalid()
            return result.optJSONObject("result") ?: invalid()
        }
        if (code.isNotEmpty() && code !in setOf("0", "200", "000000") || result.opt("success") == false) invalid()
        return result
    }

    private suspend fun sf(path: String, body: JSONObject? = null, extra: Map<String,String> = emptyMap(), retry: Boolean = false) =
        request("/sf-service-core-web/service/"+path, body?.body(), mapOf("lang" to "sc","region" to "cn","translate" to "sc")+extra, retry=retry)

    private suspend fun sfPage(page: Int, retry: Boolean = true) = sf("waybillList/getPaginatedWaybillList",
        JSONObject().put("pageNo",page).put("pageSize",20)
            .put("condition",JSONObject().put("dataType",1).put("supportWaybillStatusNew",true)), retry=retry)

    private suspend fun routes(numbers: List<String>): Map<String,List<TraceNode>> {
        require(numbers.size in 1..20 && numbers.all { waybillPattern.matches(it) })
        val response = sf("waybillRoute/"+numbers.joinToString(",")+"/routes", retry=true)
        return array(response.opt("routes")).associate {
            AccountPolicy.normalized(it.str("id").ifBlank { numbers.singleOrNull().orEmpty() }) to SfParser.nodes(array(it.opt("routes")))
        }
    }

    private suspend fun sfParcels(): List<Parcel> {
        val rows = linkedMapOf<String,JSONObject>()
        for (page in 1..3) {
            if (page > 1) delay(500)
            val data = sfPage(page, retry=true)
            val list = data.optJSONArray("data") ?: invalid()
            val size = rows.size
            for (row in array(list)) {
                val no = AccountPolicy.normalized(row.str("waybillno"))
                if (!waybillPattern.matches(no)) invalid()
                rows.putIfAbsent(no,row)
            }
            if (list.length() > 0 && rows.size == size) invalid()
            if (page >= data.optInt("totalPage",1)) break
            if (list.length() == 0) invalid()
        }
        val active = rows.values.mapNotNull { SfParser.parcel(it) }.filterNot { it.signed }.map { it.mailNo }
        val traces = mutableMapOf<String,List<TraceNode>>()
        for (batch in active.chunked(20)) {
            try { traces.putAll(routes(batch)) } catch (_: IOException) { break }
        }
        return rows.mapNotNull { (no,item) -> SfParser.parcel(item,traces[no].orEmpty()) }
    }

    suspend fun sfDetailOnly(no: String): SfDetail? {
        require(site == WebSite.SF && waybillPattern.matches(no))
        return try {
            val raw = sf("waybill/$no/detail", retry = false)
            val base = SfParser.detail(raw)
            var detail = base.takeIf { it.fields().isNotEmpty() }
            val worker = raw.str("deliverEmpCode")
            if (worker.isNotEmpty()) {
                val courier = try { sf("general/emp/query", extra = mapOf("courierNo" to worker, "bno" to no), retry = false) }
                catch (_: IOException) { null }
                catch (_: ApiFailure) { null }
                if (courier != null) {
                    detail = base.copy(courier = courier.str("empName"), courierPhone = courier.str("telPhone"))
                        .takeIf { it.fields().isNotEmpty() }
                }
            }
            detail
        } catch (_: IOException) { null }
        catch (_: ApiFailure) { null }
    }

    suspend fun sfTrace(no: String): Trace {
        require(site == WebSite.SF && waybillPattern.matches(no))
        val nodes = try { routes(listOf(no))[no].orEmpty() } catch (_: IOException) { emptyList() }
        var detail: SfDetail? = null
        try {
            val raw = sf("waybill/$no/detail", retry = false)
            val base = SfParser.detail(raw)
            detail = base.takeIf { it.fields().isNotEmpty() }
            val worker = raw.str("deliverEmpCode")
            if (worker.isNotEmpty()) {
                val courier = sf("general/emp/query",extra=mapOf("courierNo" to worker,"bno" to no), retry=false)
                detail = base.copy(courier=courier.str("empName"),courierPhone=courier.str("telPhone"))
                    .takeIf { it.fields().isNotEmpty() }
            }
        } catch (e: IOException) { if (nodes.isEmpty() && detail == null) throw e }
        catch (e: ApiFailure) { if (nodes.isEmpty() && detail == null) throw e }
        return Trace(ch.title,nodes=nodes,detail=detail)
    }

    private suspend fun mi(path: String, params: Map<String,String>, retry: Boolean = false): JSONObject {
        val form = FormBody.Builder().add("client_id","180100031051").add("channel_id","").add("webp","1")
        params.forEach { (key,value) -> form.add(key,value) }
        return request("/v1/miorder/"+path,form.build(), retry=retry)
    }
    private fun hwBody() = JSONObject().put("portal",2).put("country","CN").put("lang","zh_CN")

    private suspend fun storePage(page: Int, offset: String, retry: Boolean = true): List<JSONObject> {
        val data = when (site) {
            WebSite.PDD -> {
                if (page==1) {
                    val html = try { request("/orders.html",html=true, retry=retry) }
                    catch (e: CarrierSessionRequired) { throw e }
                    catch (_: IOException) { null }
                    catch (_: ApiFailure) { null }
                    val embedded = if (html != null) try { StoreParser.orders(ch,html) }
                        catch (_: ApiFailure) { emptyList() } else emptyList()
                    if (embedded.isNotEmpty()) return embedded
                }
                val body = JSONObject().put("type","all").put("page",page).put("size",20)
                    .put("origin_host_name",site.api).put("scene","order_list_h5")
                if (offset.isNotEmpty()) body.put("offset",offset)
                request("/proxy/api/api/aristotle/order_list_v4",body.body(), retry=retry)
            }
            WebSite.MI -> mi("order_list", if (page > 1) mapOf("type" to "","pageindex" to page.toString()) else mapOf("type" to ""), retry=retry)
            WebSite.HW -> request("/mcp/order/queryOrderListNoneCar",hwBody().put("pageNo",page).put("pageSize",10)
                .put("queryHis",false).put("live",1).put("fromRN",true).put("sortType","DESC")
                .put("optionalDataForEopRtn",JSONArray().put("shopBaseInfo"))
                .put("optionalDataList",JSONArray().put("skuCodeTopicDTO")).body(), retry=retry)
            WebSite.SF, WebSite.JD, WebSite.ZTO -> error("快递渠道使用运单列表")
        }
        return StoreParser.orders(ch,data)
    }

    suspend fun shipment(orderId: String, retry: Boolean = true): Shipment {
        require(orderId.startsWith(ch.name.lowercase()+":"))
        val id = orderId.substringAfter(':')
        val json = when (site) {
            WebSite.PDD -> request("/goods_express.html",query=mapOf("order_sn" to id),html=true, retry=retry)
            WebSite.MI -> mi("order_view",mapOf("order_id" to id), retry=retry)
            WebSite.HW -> request("/mcp/v2/order/queryOrderDetail",hwBody().put("orderCode",id).put("live",0)
                .put("optionalDataList",JSONArray(listOf(
                    "orderDetail","orderContactList","orderDelivery",
                    "orderShipmentList","orderLogisticsList","orderLogList","orderServiceLog"
                )))
                .put("optionalDataForEopRtn",JSONArray(listOf(
                    "orderShipmentPackages","unShipProductInfoList","fromRN","shippingTimeMsg","storeFlashSendLogistics"
                ))).body(), retry=retry)
            WebSite.SF, WebSite.JD, WebSite.ZTO -> error("快递渠道使用运单号")
        }
        return StoreParser.shipment(ch,json)
    }

    private suspend fun pddStations(): List<Parcel> {
        val html = try { request("/mdkd/package",html=true, retry=true) }
        catch (e: CarrierSessionRequired) { throw e }
        catch (_: IOException) { null }
        catch (_: ApiFailure) { null }
        val data = html?.takeIf(StoreParser::hasStations)
            ?: request("/proxy/api/api/express_trackbox/station/package",JSONObject().body(), retry=false)
        if (!StoreParser.hasStations(data)) invalid()
        return StoreParser.stations(data)
    }

    private suspend fun storeParcels(): List<Parcel> {
        val orders = linkedMapOf<String,Parcel>()
        var offset = ""
        for (page in 1..3) {
            if (page > 1) delay(500)
            val rows = storePage(page,offset, retry=true)
            val before = orders.size
            for (row in rows) {
                val order = StoreParser.order(ch,row) ?: continue
                orders.putIfAbsent(order.orderId,order)
            }
            if (rows.isEmpty() || orders.size == before) break
            offset = rows.last().str("offset","order_sn","orderSn")
            if (site == WebSite.PDD && rows.size < 20) break
        }
        val stations = if (site == WebSite.PDD) try { pddStations() }
            catch (e: ApiFailure) { if (orders.isEmpty()) throw e else emptyList() }
            catch (e: IOException) { if (orders.isEmpty()) throw e else emptyList() }
            else emptyList()
        val limit = if (site == WebSite.PDD) 5 else 6
        val active = if (site == WebSite.PDD) {
            orders.values.filter { !it.signed && it.mailNo.isEmpty() && it.statusCode != "WAIT_SEND" }
        } else {
            orders.values.filter { !it.signed && it.mailNo.isEmpty() }
        }
        for (order in active.take(limit)) {
            delay(if (site == WebSite.PDD) 500 else 400)
            try { orders[order.orderId] = shipment(order.orderId, retry=false).enrich(order) }
            catch (_: IOException) { continue }
            catch (_: ApiFailure) { continue }
        }
        return ParcelMerger.merge(orders.values + stations)
    }

    suspend fun verify() {
        when (site) {
            WebSite.JD -> jd.verify()
            WebSite.ZTO -> error("中通使用 CarrierClient")
            WebSite.SF -> if (sfPage(1, retry=false).optJSONArray("data") == null) invalid()
            else -> storePage(1,"", retry=false)
        }
    }

    suspend fun parcels() = when (site) {
        WebSite.JD -> error("京东使用分列表缓存")
        WebSite.ZTO -> error("中通使用 CarrierClient")
        WebSite.SF -> sfParcels()
        else -> storeParcels()
    }
}
