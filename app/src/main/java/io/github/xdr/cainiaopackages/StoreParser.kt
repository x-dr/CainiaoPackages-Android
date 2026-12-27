package io.github.xdr.cainiaopackages

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

@kotlinx.serialization.Serializable
data class Shipment(
    val mailNo: String = "", val company: String = "", val nodes: List<TraceNode> = emptyList(),
    val courier: String = "", val phone: String = "", val eta: String = "", val pickup: String = "",
    val station: String = "", val stationAddress: String = ""
) {
    fun enrich(p: Parcel): Parcel {
        val latest = nodes.firstOrNull()
        val text = latest?.text.orEmpty()
        val ready = !p.signed && (p.arrived || pickup.isNotBlank() || PickupText.waiting(text))
        return p.copy(mailNo=first(mailNo,p.mailNo), company=first(company,p.company),
            courier=first(courier,p.courier), courierPhone=first(phone,p.courierPhone),
            latest=first(text,p.latest), updated=first(latest?.time.orEmpty(),p.updated),
            eta=if (ready || p.signed) "" else first(eta,p.eta),
            status=if (ready) "待取件" else p.status, statusCode=if (ready) "ARRIVED" else p.statusCode,
            pickup=if (ready) first(pickup,p.pickup,PickupText.code(text)) else "",
            stationAddress=first(stationAddress,p.stationAddress),
            station=first(station,p.station,if (ready) PickupText.station(text) else ""))
    }
}

internal object StoreParser {
    private val ignored = listOf("取消","关闭","退款","售后","待付","等待付款","待支付","未支付","待分享","待成团","拼团中","待使用")
    private val miIgnored = listOf("处理中","待处理","已提交","审核","定金","订金","尾款","预约","自提","取货")
    private val hwStatus = mapOf("4" to "正在出库","5" to "等待发货","501" to "部分出库","6" to "待收货","601" to "部分发货","7" to "已完成")
    private val rawDataMarker = Regex("""window\.rawData\s*=\s*""")
    private val nextDataMarker = Regex("""<script[^>]*id=["']__NEXT_DATA__["'][^>]*>\s*""")

    // Parse embedded JSON as data only. Never evaluate page scripts.
    fun page(html: String): JSONObject? {
        for (match in rawDataMarker.findAll(html)) {
            val data = runCatching { JSONTokener(html.substring(match.range.last + 1)).nextValue() }.getOrNull()
            if (data is JSONObject) return data
        }
        for (match in nextDataMarker.findAll(html)) {
            val data = runCatching { JSONTokener(html.substring(match.range.last + 1)).nextValue() }.getOrNull()
            if (data is JSONObject) {
                val initial = obj(obj(data.opt("props")).opt("pageProps")).optJSONObject("initialState")
                return if (initial != null && initial.length() > 0) initial else data
            }
        }
        return null
    }

    private fun isNonEmptyValue(v: Any): Boolean = when (v) {
        is String -> v.trim().let { it.isNotEmpty() && !it.equals("null", true) && it != "[]" && it != "{}" }
        is JSONArray -> v.length() > 0
        is JSONObject -> v.length() > 0
        else -> true
    }

    private fun visit(value: Any?, depth: Int = 0, block: (JSONObject) -> Unit) {
        if (depth > 16) return
        when (value) {
            is JSONArray -> for (i in 0 until value.length()) visit(value.opt(i),depth+1,block)
            is JSONObject -> {
                block(value)
                value.keys().asSequence().toList().sorted().forEach { visit(value.opt(it),depth+1,block) }
            }
        }
    }
    private fun find(root: JSONObject, vararg fields: String): Any? {
        var found: Any? = null
        var fallback: Any? = null
        visit(root) { node ->
            if (found != null) return@visit
            for (key in fields) {
                val v = node.opt(key)?.takeUnless { it == JSONObject.NULL } ?: continue
                if (isNonEmptyValue(v)) { found = v; return@visit }
                if (fallback == null) fallback = v
            }
        }
        return found ?: fallback
    }

    fun orders(ch: Channel, json: JSONObject): List<JSONObject> {
        val raw = when (ch) {
            Channel.PDD -> find(json,"orders")
            Channel.MI -> json.optJSONObject("data")?.opt("list")
            Channel.HW -> json.opt("orderList")
            else -> error("仅支持商城订单")
        }
        val list = raw as? JSONArray ?: throw ApiFailure(ch.label+"未返回订单列表，请检查登录状态")
        val rows = array(list)
        if (rows.size != list.length()) throw ApiFailure(ch.label+"订单列表格式异常")
        return if (ch == Channel.PDD) rows.flatMap {
            if (it.str("type") == "2") array(it.opt("orders")).ifEmpty { listOf(it) } else listOf(it)
        } else rows
    }

    fun order(ch: Channel, row: JSONObject): Parcel? {
        val id: String
        val status: String
        val products: List<JSONObject>
        val photo: String
        val created: String
        var completed = ""
        var no = ""
        var shop = ch.title
        when (ch) {
            Channel.PDD -> {
                id = row.str("order_sn","orderSn")
                status = row.str("order_status_prompt","orderStatusPrompt")
                if (ignored.any(status::contains)) return null
                products = array(row.opt("order_goods")).ifEmpty { array(row.opt("orderGoods")) }
                photo = products.firstOrNull()?.str("thumb_url","thumbUrl").orEmpty()
                shop = obj(row.opt("mall")).str("mall_name","mallName")
                no = AccountPolicy.normalized(row.str("tracking_number","trackingNumber"))
                created = CarrierParser.time(row.str("order_time","orderTime"))
            }
            Channel.MI -> {
                if (obj(row.opt("pickup_info")).opt("is_pick_up")?.toString().orEmpty() in setOf("1","true")) return null
                id = row.str("order_id")
                status = obj(row.opt("order_status_info")).str("info")
                if (ignored.any(status::contains) || miIgnored.any(status::contains)) return null
                products = array(row.opt("product"))
                photo = products.firstOrNull()?.str("image_url").orEmpty()
                val rawAdd = row.str("add_time")
                created = CarrierParser.normalizeTime(rawAdd).ifEmpty { CarrierParser.time(rawAdd) }
            }
            Channel.HW -> {
                if (obj(row.opt("ordBaseExt")).str("cancelFlag") == "1" || row.str("deliveryMode") in setOf("2","6")) return null
                id = row.str("orderCode")
                val rawStatus = row.str("status","orderStatus")
                status = hwStatus[rawStatus] ?: if (rawStatus in setOf("1","2","3") && row.str("paymentStatus") == "1") "等待出库" else return null
                products = array(row.opt("ordItemList")).ifEmpty { array(row.opt("orderItemList")) }
                val product = products.firstOrNull()
                val file = product?.str("photoName").orEmpty()
                val path = product?.str("photoPath").orEmpty().trim('/')
                photo = if (file.isBlank()) "" else "https://res.vmallres.com/pimages/" +
                    (if (path.isEmpty()) "" else "$path/") + "428_428_" + file
                val rawOrder = row.str("orderDate")
                val rawDone = row.str("completeDate")
                created = CarrierParser.normalizeTime(rawOrder).ifEmpty { CarrierParser.time(rawOrder) }
                completed = CarrierParser.normalizeTime(rawDone).ifEmpty { CarrierParser.time(rawDone) }
            }
            else -> error("仅支持商城订单")
        }
        if (id.isBlank() || status.isBlank()) return null
        val name = products.firstOrNull()?.str("goods_name","goodsName","product_name","skuName").orEmpty().ifBlank { ch.title+"订单" }
        val title = if (products.size > 1) name+" 等 "+products.size+" 件" else name
        val code = when {
            Logistics.signed(status,"") -> "SIGNED"
            PickupText.waiting(status) -> "ARRIVED"
            listOf("待发货","等待发货","配货","出库").any(status::contains) -> "WAIT_SEND"
            else -> "TRANSPORT"
        }
        return Parcel(no, orderId=ch.name.lowercase()+":"+id, company=ch.title, title=title, shop=shop,
            image=ParcelParser.safeImage(photo), quantity=products.size, status=status, statusCode=code,
            source=ch.name, sourceName=ch.title, sourceIcon="RECEIVE", channels=setOf(ch),
            createdAt=created, updated=first(completed,created), signedAt=if (code=="SIGNED") first(completed,created) else "")
    }

    fun hasStations(json: JSONObject) = find(json,"combine_list") is JSONArray

    fun stations(json: JSONObject): List<Parcel> = buildList {
        for (group in array(find(json,"combine_list"))) for (item in array(group.opt("combine_track_list"))) {
            if (item.str("pickup_status") in setOf("1","2")) continue
            val no = AccountPolicy.normalized(item.str("tracking_number"))
            val sn = item.str("order_sn")
            if (no.isBlank() && sn.isBlank()) continue
            add(Parcel(no,orderId=if (sn.isEmpty()) "" else "pdd:$sn",company=item.str("ship_name").ifBlank { "拼多多" },
                status="待取件",statusCode="ARRIVED",image=ParcelParser.safeImage(item.str("pic_url")),
                title=item.str("package_alias_line1"),station=group.str("station_name"),pickup=PickupText.clean(item.str("pick_code")),
                channels=setOf(Channel.PDD),source="PDD",sourceName="拼多多",sourceIcon="RECEIVE"))
        }
    }

    fun shipment(ch: Channel, json: JSONObject): Shipment {
        val nodes = mutableListOf<TraceNode>()
        var no = ""
        var company = ""
        fun node(time: String, text: String, normalize: Boolean = false) {
            if (text.isNotBlank()) {
                val stamp = if (normalize) CarrierParser.normalizeTime(time).ifEmpty { CarrierParser.time(time) }
                    else CarrierParser.time(time)
                nodes.add(TraceNode(stamp,text))
            }
        }
        when (ch) {
            Channel.MI -> {
                val delivery = array(json.optJSONObject("data")?.opt("delivers"))
                    .firstOrNull { waybillPattern.matches(it.str("express_sn")) } ?: return Shipment()
                no = delivery.str("express_sn")
                company = delivery.str("express_name")
                array(delivery.opt("express_trace")).forEach { node(it.str("time"),it.str("track"),normalize=true) }
            }
            Channel.HW -> {
                for (key in listOf("orderDetail","orderDetails")) visit(json.opt(key)) { part ->
                    val bill = part.str("logisticsRefId","logisticsNumbers")
                    if (no.isEmpty() && part.str("logisticsType") in setOf("","0") && waybillPattern.matches(bill)) {
                        no = bill
                        company = part.str("logisticsName","expressName")
                    }
                    if (part.str("logType") != "1") node(part.str("disposeTimeInfo","disposeDate"),part.str("logDescription","disposeInfo"),normalize=true)
                }
            }
            Channel.PDD -> {
                val shipping = obj(find(json,"shipping"))
                val courier = obj(find(json,"postmanInfo","postman_info"))
                val eta = obj(find(json,"timeForecast","time_forecast")).str("timeForecastDesc","time_forecast_desc")
                array(shipping.opt("traces")).forEach { node(it.str("time","timestamp"),it.str("info","desc")) }
                return Shipment(AccountPolicy.normalized(shipping.str("trackingNumber","tracking_number")),
                    shipping.str("shippingName","shipping_name"),nodes.distinct().sortedByDescending { it.time },
                    courier.str("name"),courier.str("phone"),eta.takeIf { it.length < 40 }.orEmpty(),
                    PickupText.clean(obj(find(json,"cabinetData")).str("code")))
            }
            else -> error("仅支持商城订单")
        }
        return Shipment(AccountPolicy.normalized(no),company,nodes.distinct().sortedByDescending { it.time })
    }
}
