package io.github.xdr.cainiaopackages

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** Only the parsed parcel is cached. References are for joining this response in memory. */
internal data class JdRow(val parcel: Parcel, val references: Set<String>)

internal object JdOrders {
    private val numeric = Regex("[0-9]{1,32}")
    private val ignored = listOf("取消","关闭","退款","售后","待付款","等待付款","待支付","未支付","待分享","待成团","拼团中","待使用")
    private val completed = listOf("订单完成","交易完成","服务完成","配送完成","已完成","签收","已取","交易成功","待评价","已评价","已收货","已送达","妥投")
    private val pending = listOf("未取","待取","待自提","待发货","待出库","未发货","待配送","未配送")
    private val virtualShops = listOf("保障服务","京东服务","充值中心","虚拟商品")
    private val html = Regex("<[^>]*>")
    private val eta = Regex("""预计[^，。；\n]{1,32}?(?:送达|到达|送到)""")
    private val directNumbers = listOf("waybillNo","waybillCode","waybillNumber","mailNo","trackingNo")
    private val children = listOf("orderMessageList","subMessageList","messageList","traceList","detailList","childList","list")
    private val timelines = listOf("orderMessageList","orderTrackList","traceList","trackList","progressList","waybillTraceList")
    private val referenceKeys = setOf("busiOrderNo","orderId","orderNo","businessOrderNo","merchantOrderNo","jdOrderId",
        "expressNo","deliveryId","carriageId","logisticsNo","customOrderNo","billCode") + directNumbers

    fun numericId(id: String): String? = id.takeIf { it.startsWith("jd:") }
        ?.removePrefix("jd:")?.takeIf(numeric::matches)

    fun virtual(p: Parcel) = virtualShops.any(p.shop::contains) || (p.quantity == 0 && p.title in setOf("","京东订单"))

    // The mobile site can nest JSON text inside the response, including in separate floors.
    private fun objects(root: JSONObject): List<JSONObject> = buildList {
        fun walk(value: Any?, depth: Int) {
            if (depth > 18) return
            when (value) {
                is JSONObject -> {
                    add(value)
                    value.keys().forEach { walk(value.opt(it), depth+1) }
                }
                is JSONArray -> for (i in 0 until value.length()) walk(value.opt(i),depth+1)
                is String -> {
                    val text = value.trim()
                    if (text.startsWith("{") || text.startsWith("[")) {
                        val decoded = runCatching { JSONTokener(text).nextValue() }.getOrNull()
                        if (decoded is JSONObject || decoded is JSONArray) walk(decoded,depth+1)
                    }
                }
            }
        }
        walk(root,0)
    }

    fun references(row: JSONObject) = buildSet {
        for (node in objects(row)) for (key in referenceKeys) {
            val value = AccountPolicy.normalized(node.str(key))
            if (value.length in 8..40) add(value)
        }
    }

    private fun bill(row: JSONObject, id: String, keys: List<String> = directNumbers): String =
        keys.asSequence().map { AccountPolicy.normalized(row.str(it)) }
            .map { JdExpress.traceNumber(it) ?: it }
            .firstOrNull { it != id && waybillPattern.matches(it) }.orEmpty()

    private fun company(row: JSONObject) = row.str("carrierName","companyName","expressName","carrierCompany","deliveryCompanyName")
    private fun prompt(info: JSONObject): String {
        var text = info.str("content")
        val args = info.optJSONArray("variableList") ?: return text
        for (i in 0 until args.length()) text = text.replaceFirst("%%%",args.optString(i,""))
        return text
    }

    fun page(json: JSONObject): List<JSONObject> {
        val node = objects(json).firstOrNull { it.has("orderList") }
            ?: throw ApiFailure("京东未返回商城订单列表")
        val list = when (val raw = node.opt("orderList")) {
            is JSONArray -> raw
            is String -> runCatching { JSONArray(raw) }.getOrNull()
            else -> null
        } ?: throw ApiFailure("京东商城订单列表格式异常")
        val rows = array(list)
        if (rows.size != list.length()) throw ApiFailure("京东商城订单内容异常")
        return rows
    }

    fun order(row: JSONObject): Parcel? {
        val floor = obj(row.opt("waybillFloor"))
        val id = row.str("orderId")
        val status = first(row.str("orderStatusShow"),obj(row.opt("orderStatusInfo")).str("orderStatusName"),floor.str("status"))
        if (ignored.any(status::contains)) return null
        val msg = obj(row.opt("orderMsg"))
        val goods = array(msg.opt("wareInfoList")).ifEmpty { array(row.opt("wareInfoList")) }
        val progress = listOfNotNull(row.opt("trackProgress"),array(row.opt("trackProgressList")).firstOrNull(),
            row.opt("stepFloor"),row.opt("progressInfo")).map(::obj).firstOrNull { it.length()>0 } ?: JSONObject()
        val prompt = prompt(obj(row.opt("promptInfo")))
        val description = listOf("messageTitle","title","subTitle","message").map { progress.str(it) }
            .filter(String::isNotEmpty).joinToString(" ")
        val latest = first(progress.str("content"),description,prompt).replace(html,"").trim()
        val text = "$latest $prompt"
        val holders = listOf(floor,progress,msg,row)
        val number = holders.firstNotNullOfOrNull { bill(it,id).ifBlank { null } }.orEmpty()
        if ((id.isEmpty() && number.isEmpty()) || status.isEmpty()) throw ApiFailure("京东商城订单缺少编号或状态")
        val done = !Logistics.negative(status) && pending.none(status::contains) &&
            (status == "完成" || status == "送达" || completed.any(status::contains))
        val ready = !done && PickupText.waiting("$status $text")
        val code = when {
            done -> "SIGNED"
            ready -> "ARRIVED"
            "派送" in status -> "DELIVERING"
            listOf("待发货","等待出库","正在出库","待出库","待揽").any(status::contains) -> "WAIT_SEND"
            else -> "TRANSPORT"
        }
        val product = goods.firstOrNull()
        val name = product?.str("wname","wareName","skuName","goodsName","title","name").orEmpty().ifBlank { "京东订单" }
        val rawCreated = row.str("dataSubmit","dateSubmit","createTime")
        val created = CarrierParser.normalizeTime(rawCreated).ifEmpty { CarrierParser.time(rawCreated) }
        val rawTip = progress.str("tip","messageTime")
        val tipTime = CarrierParser.normalizeTime(rawTip)
        val updated = first(tipTime,created)
        val company = holders.firstNotNullOfOrNull { company(it).ifBlank { null } }
            ?: if (number.startsWith("JD")) "京东快递" else "京东商城"
        return Parcel(mailNo=number,orderId=if (id.isEmpty()) "" else "jd:$id",channels=setOf(Channel.JD),
            company=company,source="JD",sourceName="京东",sourceIcon="RECEIVE",
            status=if (ready) "待取件" else status,statusCode=code,latest=latest,
            title=if (goods.size>1) "$name 等 "+goods.size+" 件" else name,quantity=goods.size,
            shop=first(row.str("shopName"),obj(row.opt("shopInfo")).str("shopName")),
            image=ParcelParser.safeImage(product?.str("imageurl","imageUrl").orEmpty()),
            logoUrl=JdExpress.LOGO_URL,
            createdAt=created,updated=updated,signedAt=if (done) updated else "",
            station=PickupText.station(text),pickup=if (ready) first(PickupText.clean(progress.str("checkCode")),PickupText.code(text)) else "",
            eta=if (!done && !ready) eta.find(text)?.value.orEmpty() else "")
    }

    fun link(order: JdRow, express: List<JdRow>): Parcel {
        val p = order.parcel
        val id = numericId(p.orderId)?.takeIf { it.length>=8 }
        val matches = express.filter { candidate ->
            val mail = candidate.parcel.id
            val parent = JdExpress.traceNumber(mail)
            when {
                p.mailNo.isNotBlank() -> p.mailNo == mail || p.mailNo == parent
                id != null && id in candidate.references -> true
                else -> mail in order.references || (parent != null && order.references.any { JdExpress.traceNumber(it)==parent })
            }
        }
        // Do not collapse sibling packages based solely on their shared order number.
        val match = matches.singleOrNull()?.parcel ?: return p
        return p.copy(mailNo=match.mailNo,company=match.company)
    }

    private fun nodes(raw: Any?): List<TraceNode> = buildList {
        fun walk(rows: List<JSONObject>, depth: Int) {
            if (depth>12) return
            for (item in rows) {
                if (item.str("hideStatus")=="1" || item.opt("hideStatus")==true) continue
                val nested = children.flatMap { array(item.opt(it)) }
                if (nested.isNotEmpty()) { walk(nested,depth+1); continue }
                val text = item.str("message","content","opeRemark","desc","description","trackNodeState","opeTitle","descr")
                    .replace(html,"").trim()
                if (text.isEmpty() || text.startsWith("收货地址：") || text.startsWith("收货地址:")) continue
                val rawTime = item.str("crateTime","createTime","opeTime","operateTime","msgTime","time")
                val stamp = CarrierParser.normalizeTime(rawTime).ifEmpty { CarrierParser.time(rawTime) }
                add(TraceNode(stamp,text))
            }
        }
        walk(array(raw),0)
    }.distinct().sortedByDescending { it.time }

    fun shipment(json: JSONObject, orderId: String): Shipment {
        val parts = objects(json)
        fun field(key: String) = parts.firstNotNullOfOrNull { it.str(key).ifBlank { null } }.orEmpty()
        fun section(key: String) = parts.firstNotNullOfOrNull { obj(it.opt(key)).takeIf { data -> data.length()>0 } } ?: JSONObject()
        val trace = timelines.firstNotNullOfOrNull { k ->
            parts.asSequence().filter { it.has(k) }.map { nodes(it.opt(k)) }.filter { it.isNotEmpty() }.maxByOrNull { it.size }
        }.orEmpty()
        val carriers = parts.flatMap { array(it.opt("carrierInfos")) }
        val keys = directNumbers + listOf("carriageId","deliveryId")
        val (no,carrier) = (carriers+parts).firstNotNullOfOrNull {
            val number = bill(it,orderId,keys)
            if (number.isEmpty()) null else number to company(it)
        } ?: ("" to "")
        val spot = section("virtualNumberInfo")
        return Shipment(mailNo=no,company=carrier.ifBlank { if (no.startsWith("JD")) "京东快递" else "" },nodes=trace,
            station=first(field("idPickSiteAddress"),spot.str("stationName")),
            pickup=PickupText.clean(first(field("pickCode"),spot.str("virtualNumber"))),
            eta=section("traceStatusFloor").str("promiseTime").takeIf { it.length<40 }.orEmpty())
    }
}
