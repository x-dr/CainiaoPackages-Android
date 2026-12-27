package io.github.xdr.cainiaopackages

import android.webkit.CookieManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

internal val parcelHttp = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
    .retryOnConnectionFailure(false).connectTimeout(15,TimeUnit.SECONDS).readTimeout(20,TimeUnit.SECONDS)
    .callTimeout(25,TimeUnit.SECONDS).build()

private fun JSONObject.body() = toString().toRequestBody("application/json;charset=utf-8".toMediaType())

/** One WebView profile per platform. Only explicitly selected HTTPS services are queried. */
internal class WebParcelClient(
    private val site: WebSite, private val manager: CookieManager,
    private val jdOrders: Boolean = false,
    private val current: () -> Boolean = { true }
) {
    private val ch = site.channel
    internal val jd by lazy {
        check(site == WebSite.JD)
        val express = JdExpressClient { path, payload ->
            request(path,payload.toString().toRequestBody("application/json;charset=utf-8".toMediaType()))
        }
        JdClient(express,if (jdOrders) { call, body ->
            request("/api",call.form(body),order=call)
        } else null)
    }

    private fun invalid(): Nothing = throw ApiFailure(ch.label+"未返回有效数据，请在官网检查登录或验证要求")

    private suspend fun request(path: String, body: RequestBody? = null, query: Map<String,String> = emptyMap(),
                                html: Boolean = false, order: JdOrderCall? = null): JSONObject {
        coroutineContext.ensureActive()
        if (!current()) throw CarrierSessionRequired(ch)
        val origin = when {
            order != null -> "https://o.m.jd.com"
            site == WebSite.JD -> "https://logistics-mrd.jd.com"
            else -> "https://"+site.login.toHttpUrl().host
        }
        val host = if (order==null) site.api else "api.m.jd.com"
        val url = ("https://"+host+path).toHttpUrl().newBuilder().apply {
            if (order != null) {
                check(site==WebSite.JD && jdOrders && path=="/api" && query.isEmpty())
                addQueryParameter("appid","order")
                addQueryParameter("functionId",order.function)
            }
            query.forEach { (key,value) -> addQueryParameter(key,value) }
        }.build()
        check(url.host == host && url.isHttps && url.port == 443)
        val cookies = manager.getCookie(url.toString())
        if (cookies.isNullOrBlank()) throw CarrierSessionRequired(ch)
        val builder = Request.Builder().url(url).header("Cookie",cookies)
            .header("Referer",if (site == WebSite.SF) "$origin/chn/sc/waybill/list" else "$origin/")
        if (body != null) {
            builder.post(body).header("Origin",origin)
            if (site == WebSite.JD && order==null) {
                builder.header("LOP-DN","logistics-mrd.jd.com")
                    .header("AppParams", """{"appid":158,"ticket_type":"m","biz":"express"}""")
                    .header("ClientInfo", """{"appName":"c2c","client":"m"}""")
            } else if (order==null) builder.header("X-Requested-With","XMLHttpRequest")
            if (site == WebSite.HW) {
                val csrf = cookies.split(';').map { it.trim() }.firstOrNull { it.startsWith("CSRF-TOKEN=") }
                    ?.substringAfter('=')
                if (!csrf.isNullOrEmpty()) builder.header("CsrfToken",csrf)
            }
        }
        parcelHttp.newCall(builder.build()).awaitResponse().use { response ->
            coroutineContext.ensureActive()
            if (!current()) throw CarrierSessionRequired(ch)
            if (response.code == 401 || (response.isRedirect && response.header("Location").orEmpty().contains("/login")))
                throw CarrierSessionRequired(ch)
            if (!response.isSuccessful) invalid()
            response.headers("Set-Cookie").forEach { manager.setCookie(url.toString(),it) }
            val text = response.body?.string().orEmpty()
            val result = if (html) StoreParser.page(text) ?: invalid() else
                try { JSONObject(text) } catch (_: org.json.JSONException) { invalid() }
            val code = when (site) {
                WebSite.PDD -> result.str("error_code","errorCode")
                WebSite.HW -> result.str("resultCode")
                else -> result.str("code")
            }
            if (AccountPolicy.expired(ch,response.code,code,true)) throw CarrierSessionRequired(ch)
            if (order!=null && code!="0") invalid()
            if (site == WebSite.SF) {
                if (code != "0") invalid()
                return result.optJSONObject("result") ?: invalid()
            }
            if (code.isNotEmpty() && code !in setOf("0","200","000000") || result.opt("success") == false) invalid()
            return result
        }
    }

    private suspend fun sf(path: String, body: JSONObject? = null, extra: Map<String,String> = emptyMap()) =
        request("/sf-service-core-web/service/"+path, body?.body(), mapOf("lang" to "sc","region" to "cn","translate" to "sc")+extra)

    private suspend fun sfPage(page: Int) = sf("waybillList/getPaginatedWaybillList",
        JSONObject().put("pageNo",page).put("pageSize",20)
            .put("condition",JSONObject().put("dataType",1).put("supportWaybillStatusNew",true)))

    private suspend fun routes(numbers: List<String>): Map<String,List<TraceNode>> {
        require(numbers.size in 1..20 && numbers.all { waybillPattern.matches(it) })
        val response = sf("waybillRoute/"+numbers.joinToString(",")+"/routes")
        return array(response.opt("routes")).associate {
            AccountPolicy.normalized(it.str("id").ifBlank { numbers.singleOrNull().orEmpty() }) to SfParser.nodes(array(it.opt("routes")))
        }
    }

    private suspend fun sfParcels(): List<Parcel> {
        val rows = linkedMapOf<String,JSONObject>()
        for (page in 1..3) {
            if (page > 1) delay(500)
            val data = sfPage(page)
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

    suspend fun sfTrace(no: String): Trace {
        require(site == WebSite.SF && waybillPattern.matches(no))
        val nodes = try { routes(listOf(no))[no].orEmpty() } catch (_: IOException) { emptyList() }
        var detail: SfDetail? = null
        try {
            val raw = sf("waybill/$no/detail")
            val base = SfParser.detail(raw)
            detail = base.takeIf { it.fields().isNotEmpty() }
            val worker = raw.str("deliverEmpCode")
            if (worker.isNotEmpty()) {
                val courier = sf("general/emp/query",extra=mapOf("courierNo" to worker,"bno" to no))
                detail = base.copy(courier=courier.str("empName"),courierPhone=courier.str("telPhone"))
                    .takeIf { it.fields().isNotEmpty() }
            }
        } catch (e: IOException) { if (nodes.isEmpty() && detail == null) throw e }
        catch (e: ApiFailure) { if (nodes.isEmpty() && detail == null) throw e }
        return Trace(ch.title,nodes=nodes,detail=detail)
    }

    private suspend fun mi(path: String, params: Map<String,String>): JSONObject {
        val form = FormBody.Builder().add("client_id","180100031051").add("channel_id","").add("webp","1")
        params.forEach { (key,value) -> form.add(key,value) }
        return request("/v1/miorder/"+path,form.build())
    }
    private fun hwBody() = JSONObject().put("portal",2).put("country","CN").put("lang","zh_CN")

    private suspend fun storePage(page: Int, offset: String): List<JSONObject> {
        val data = when (site) {
            WebSite.PDD -> {
                if (page==1) {
                    val html = request("/orders.html",html=true)
                    val embedded = try { StoreParser.orders(ch,html) }
                        catch (_: ApiFailure) { emptyList() }
                    if (embedded.isNotEmpty()) return embedded
                }
                val body = JSONObject().put("type","all").put("page",page).put("size",20)
                    .put("origin_host_name",site.api).put("scene","order_list_h5")
                if (offset.isNotEmpty()) body.put("offset",offset)
                request("/proxy/api/api/aristotle/order_list_v4",body.body())
            }
            WebSite.MI -> mi("order_list",mapOf("type" to "","pageindex" to page.toString()))
            WebSite.HW -> request("/mcp/order/queryOrderListNoneCar",hwBody().put("pageNo",page).put("pageSize",10)
                .put("queryHis",false).put("live",1).put("fromRN",true).put("sortType","DESC")
                .put("optionalDataForEopRtn",JSONArray().put("shopBaseInfo"))
                .put("optionalDataList",JSONArray().put("skuCodeTopicDTO")).body())
            WebSite.SF, WebSite.JD, WebSite.ZTO -> error("快递渠道使用运单列表")
        }
        return StoreParser.orders(ch,data)
    }

    suspend fun shipment(orderId: String): Shipment {
        require(orderId.startsWith(ch.name.lowercase()+":"))
        val id = orderId.substringAfter(':')
        val json = when (site) {
            WebSite.PDD -> request("/goods_express.html",query=mapOf("order_sn" to id),html=true)
            WebSite.MI -> mi("order_view",mapOf("order_id" to id))
            WebSite.HW -> request("/mcp/v2/order/queryOrderDetail",hwBody().put("orderCode",id).put("live",0)
                .put("optionalDataList",JSONArray(listOf("orderDetail","orderDelivery","orderShipmentList","orderLogisticsList","orderLogList")))
                .put("optionalDataForEopRtn",JSONArray(listOf("orderShipmentPackages","shippingTimeMsg"))).body())
            WebSite.SF, WebSite.JD, WebSite.ZTO -> error("快递渠道使用运单号")
        }
        return StoreParser.shipment(ch,json)
    }

    private suspend fun pddStations(): List<Parcel> {
        val html = request("/mdkd/package",html=true)
        val data = html.takeIf(StoreParser::hasStations)
            ?: request("/proxy/api/api/express_trackbox/station/package",JSONObject().body())
        if (!StoreParser.hasStations(data)) invalid()
        return StoreParser.stations(data)
    }

    private suspend fun storeParcels(): List<Parcel> {
        val orders = linkedMapOf<String,Parcel>()
        var offset = ""
        for (page in 1..3) {
            if (page > 1) delay(500)
            val rows = storePage(page,offset)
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
        val active = orders.values.filter { !it.signed && it.mailNo.isEmpty() && it.statusCode != "WAIT_SEND" }
        for (order in active.take(limit)) {
            delay(500)
            try { orders[order.orderId] = shipment(order.orderId).enrich(order) }
            catch (_: IOException) { break }
            catch (_: ApiFailure) { break }
        }
        return ParcelMerger.merge(orders.values + stations)
    }

    suspend fun verify() {
        when (site) {
            WebSite.JD -> jd.verify()
            WebSite.ZTO -> error("中通使用 CarrierClient")
            WebSite.SF -> if (sfPage(1).optJSONArray("data") == null) invalid()
            else -> storePage(1,"")
        }
    }

    suspend fun parcels() = when (site) {
        WebSite.JD -> error("京东使用分列表缓存")
        WebSite.ZTO -> error("中通使用 CarrierClient")
        WebSite.SF -> sfParcels()
        else -> storeParcels()
    }
}
