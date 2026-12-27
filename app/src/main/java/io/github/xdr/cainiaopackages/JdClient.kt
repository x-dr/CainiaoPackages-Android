package io.github.xdr.cainiaopackages

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.FormBody
import org.json.JSONObject
import java.io.IOException

internal enum class JdOrderCall(val function: String) {
    LIST("newUserAllOrderList"), TRACK("orderTrackBusiness");

    fun form(body: JSONObject, visitor: String = "unknown"): FormBody {
        val v = visitor.ifBlank { "unknown" }
        return FormBody.Builder()
            .add("body", body.toString())
            .add("t", System.currentTimeMillis().toString())
            .add("client", "mSite").add("clientVersion", "16.2.50").add("build", "30636")
            .add("loginType", "2").add("isBackground", "N").add("lang", "zh_CN")
            .add("networkType", "unknown").add("uemps", "0-0-999")
            .add("xAPIClientLanguage", "zh_CN").add("xAPIRegion", "CN").add("xAPITz", "Asia/Shanghai")
            .add("xAPIClientMode", "0").add("xAPICurrency", "CNY").add("xAPIDevice", "1")
            .add("xAPILockdownMode", "0").add("xAPINeoType", "999").add("xAPIOSName", "android")
            .add("xAPITaroBizVersion", "2612.08.02").add("openudid", v).add("uuid", v)
            .add("xAPIUserTags", "0").add("screen", "844*390").add("osVersion", "14")
            .add("xAPIScval2", "wx").add("area", "0_0_0_0").build()
    }
}

internal data class JdSync(val rows: List<Parcel>, val warning: String = "")

internal class JdClient(
    private val express: JdExpressClient,
    private val mall: (suspend (JdOrderCall, JSONObject) -> JSONObject)?
) {
    private fun orderBody() = JSONObject()
        .put("latitude", "").put("longitude", "").put("sdkToken", "")
        .put("realLatitude", 0).put("realLongitude", 0)
        .put("realArea", "0_0_0_0").put("locationAccessEnabled", false).put("from", "-100")
        .put("externalLoginType", "1").put("bizType", "2").put("appType", "3").put("platform", 3)
        .put("token", "3852b12f8c4d869b7ed3e2b3c68c9436")
        .put("tenantCode", "jgm").put("bizModelCode", "2").put("bizModeClientType", "M")
        .put("appVersion", "16.2.50").put("businessVersion", "2612.08.02").put("isDegradeToZh", "")

    private suspend fun orderPage(page: Int): List<JSONObject> {
        val body = orderBody().put("fromType","3").put("page",page.toString()).put("pagesize","10")
            .put("newMyOrder","1").put("newUiSwitch","1").put("tabId","0")
            .put("feedsFrequencyControl","").put("paramMap",JSONObject())
        return JdOrders.page(checkNotNull(mall)(JdOrderCall.LIST,body))
    }

    private suspend fun track(id: String): Shipment {
        val body = orderBody().put("orderId",id).put("virtual3cChildOrderId","").put("trackExtendMap",JSONObject())
            .put("packageCode","").put("bigTrack","1").put("showMap","0").put("firstPackage","")
            .put("shareData","").put("fromPage","")
        return JdOrders.shipment(checkNotNull(mall)(JdOrderCall.TRACK,body),id)
    }

    // An unavailable section must never swallow cancellation or an expired JD session.
    private suspend fun <T> optional(call: suspend () -> T): T? = try { call() }
        catch (_: IOException) { null }
        catch (_: ApiFailure) { null }

    suspend fun verify() {
        if (mall == null) return express.verify()
        if (optional { express.verify() } == null) orderPage(1)
    }

    private suspend fun orders(incoming: List<JdRow>): List<Parcel> {
        val orders = linkedMapOf<String,Parcel>()
        val seen = mutableSetOf<String>()
        for (page in 1..3) {
            if (page>1) delay(500)
            val rows = orderPage(page)
            val before = seen.size
            for (raw in rows.take(10)) {
                val order = JdOrders.order(raw)
                val key = first(raw.str("orderId"),order?.mailNo.orEmpty())
                if (key.isNotBlank()) seen.add(key)
                if (order != null) orders.putIfAbsent(key,JdOrders.link(JdRow(order,JdOrders.references(raw)),incoming))
            }
            if (rows.isNotEmpty() && seen.size == before && rows.any { it.str("orderId").isNotBlank() })
                throw ApiFailure("京东商城分页重复")
            if (rows.size<10) break
        }
        val candidates = orders.values.filter { it.mailNo.isBlank() && !JdOrders.virtual(it) && JdOrders.numericId(it.orderId)!=null }
            .sortedBy { it.signed }.take(5)
        var failures = 0
        for ((index,p) in candidates.withIndex()) {
            if (index>0) delay(500)
            val id = checkNotNull(JdOrders.numericId(p.orderId))
            val shipment = optional { withTimeoutOrNull(5000) { track(id) } }
            if (shipment == null) {
                if (++failures >= 2) break
                continue
            }
            failures = 0
            val enriched = shipment.enrich(p)
            val time = maxOf(enriched.updated,p.updated)
            orders[id] = JdOrders.link(JdRow(enriched.copy(updated=time,signedAt=if (p.signed) time else ""),emptySet()),incoming)
        }
        return orders.values.toList()
    }

    suspend fun sync(previous: List<Parcel>): JdSync {
        if (mall == null) return JdSync(express.parcels())
        val incoming = optional { withTimeoutOrNull(41000) { express.entries() } }
        val oldExpress = previous.filter { !it.orderId.startsWith("jd:") }.map { JdRow(it,emptySet()) }
        val expressRows = incoming ?: oldExpress
        val orders = optional { withTimeoutOrNull(41000) { orders(expressRows) } }
        if (incoming==null && orders==null) throw ApiFailure("京东收件与商城订单均未能更新，请检查官网授权或网络")
        val warning = when {
            incoming == null -> "京东快递收件未更新，已保留原收件记录"
            orders == null -> "京东商城订单未更新，已保留原订单记录"
            else -> ""
        }
        // Keep separate records in the account cache. ParcelMerger folds them only for display.
        return JdSync((orders ?: previous.filter { it.orderId.startsWith("jd:") }) + expressRows.map { it.parcel },warning)
    }

    suspend fun detail(no: String, orderId: String, includeCourier: Boolean): Trace {
        val number = JdExpress.traceNumber(no)
        val id = JdOrders.numericId(orderId)?.takeIf { mall != null }
        var trace = if (number != null && id==null) express.trace(number)
            else if (number != null) optional { express.trace(number) } else null
        var shipping = Shipment()
        if (trace?.nodes.isNullOrEmpty() && id != null) {
            shipping = track(id)
            val found = JdExpress.traceNumber(shipping.mailNo)
            if (shipping.nodes.isEmpty() && found != null && found != number) trace = optional { express.trace(found) }
        }
        val resolved = first(no,shipping.mailNo)
        if (includeCourier && JdExpress.traceNumber(resolved) != null) {
            val staff = optional { withTimeoutOrNull(5000) { express.courier(resolved) } }
            if (staff != null) shipping = shipping.copy(courier=staff.courier,phone=staff.phone)
        }
        val company = first(shipping.company,trace?.company.orEmpty())
        return Trace(company,nodes=shipping.nodes.ifEmpty { trace?.nodes.orEmpty() },
            shipment=shipping.copy(mailNo=resolved,company=company,nodes=emptyList()).takeUnless { it==Shipment() })
    }
}
