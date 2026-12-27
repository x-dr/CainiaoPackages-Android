package io.github.xdr.cainiaopackages

import kotlinx.serialization.Serializable
import org.json.JSONObject
import java.math.RoundingMode
import java.util.Locale

internal object PickupText {
    private val named = Regex("""(?:取件码|提货码|取货码|自提码|取件密码|开箱码)(?:为|是)?[:：\s【\[（(]*([A-Za-z0-9-]{3,16})(?![A-Za-z0-9-])""")
    private val voucher = Regex("""凭[:：\s【\[（(]*([A-Za-z0-9-]{4,14})[】\]）)\s]*(?:至|到|前往|取件|领取)""")
    private val place = Regex("""【([^】]{0,40}?(?:驿站|自提点|代收点|快递柜|自提柜|丰巢|门卫|超市)[^】]{0,20})】""")
    private val phone = Regex("""(?<!\d)1[3-9]\d{9}(?!\d)""")
    private val waiting = listOf("待取","待自提","待提货","暂存","已投递","已放入","已存放","已入库","已到驿站","凭取件码","取件码")
    fun clean(value: String) = value.removePrefix("取件码").trim(' ',':','：','\n','\r','\t')
        .takeUnless { it.lowercase(Locale.ROOT) in setOf("0","-1","none","null","needsms","need_sms","true","false") || "暂无" in it }.orEmpty()
    fun code(text: String) = clean((named.find(text) ?: voucher.find(text))?.groupValues?.get(1).orEmpty())
    fun station(text: String) = place.find(text)?.groupValues?.get(1).orEmpty()
    fun phone(text: String) = phone.find(text)?.value.orEmpty()
    fun waiting(text: String) = waiting.any(text::contains) || code(text).isNotBlank()
}

@Serializable
data class SfDetail(
    val consignedAt: String = "", val route: String = "", val consignorAddress: String = "",
    val addresseeAddress: String = "", val pickupAddress: String = "", val fees: String = "",
    val courier: String = "", val courierPhone: String = ""
) {
    fun fields() = listOf("线路" to route, "揽收时间" to consignedAt, "费用明细" to fees,
        "寄件地址" to consignorAddress, "收件地址" to addresseeAddress, "取件地址" to pickupAddress,
        "快递员" to courier, "快递员电话" to courierPhone).filter { it.second.isNotBlank() }
}

internal object SfParser {
    const val LOGO_URL = "https://img.alicdn.com/imgextra/i4/6000000002393/O1CN011TY2QUOdnU7UPBc_!!6000000002393-2-urc.png"
    private val status = mapOf("2" to ("运送中" to "TRANSPORT"), "3" to ("派送中" to "DELIVERING"),
        "4" to ("已签收" to "SIGNED"), "8" to ("已退回" to "SIGNED"), "9" to ("已转寄" to "TRANSPORT"),
        "10" to ("已取件" to "SIGNED"), "11" to ("待取件" to "ARRIVED"), "12" to ("异常" to "EXCEPTION"),
        "13" to ("待派送" to "TRANSPORT"))
    private val htmlTag = Regex("<[^>]+>")
    private fun route(from: String, to: String) = listOf(from,to).filter(String::isNotBlank).joinToString(" → ")

    fun nodes(routes: List<JSONObject>) = routes.mapNotNull { item ->
        val text = item.str("remark").replace(htmlTag,"").trim()
        if (text.isEmpty()) null else TraceNode(CarrierParser.time(item.str("scanDateTime")),text)
    }.distinct().sortedByDescending { it.time }

    fun parcel(item: JSONObject, nodes: List<TraceNode> = emptyList()): Parcel? {
        val no = AccountPolicy.normalized(item.str("waybillno")).ifBlank { return null }
        val (label,code) = status[item.str("waybillStatus")] ?: return null
        val latest = nodes.firstOrNull()?.text.orEmpty()
        val signed = code == "SIGNED"
        val ready = !signed && (code == "ARRIVED" || PickupText.waiting(latest))
        val time = nodes.firstOrNull()?.time.orEmpty()
        val end = if (signed) first(CarrierParser.time(item.str("endTime")), time) else ""
        return Parcel(no, company="顺丰速运", status=if (ready) "待取件" else label, statusCode=if (ready) "ARRIVED" else code,
            channels=setOf(Channel.SF), source="GENERAL_RECEIVER", sourceName="顺丰", sourceIcon="RECEIVE",
            logoUrl=LOGO_URL,
            station=if (ready) PickupText.station(latest) else "", pickup=if (ready) PickupText.code(latest) else "",
            route=route(item.str("originOld","origin"),item.str("destinationOld","destination")),
            latest=latest, updated=first(end,time), signedAt=end, courierPhone=PickupText.phone(latest),
            eta=if (ready || signed) "" else CarrierParser.time(item.str("expectedDeliveryTime","pisDeliveryTm")))
    }

    fun detail(data: JSONObject): SfDetail {
        val hidden = data.opt("isHideFee")?.toString().orEmpty().lowercase(Locale.ROOT) in setOf("true","1")
        val fees = if (hidden) "" else array(data.opt("waybillFees")).mapNotNull { fee ->
            val value = fee.str("feeAmt").toBigDecimalOrNull() ?: return@mapNotNull null
            if (value.signum() <= 0 || value.scale() !in -10..20) return@mapNotNull null
            val name = fee.str("feeName").ifBlank { if (fee.str("feeCode") == "1") "运费" else "费用" }
            val currency = when (val code = fee.str("currencyCode").uppercase(Locale.ROOT)) {
                "", "CNY", "RMB" -> "¥"
                "HKD" -> "HK$"
                "TWD" -> "NT$"
                "MOP" -> "MOP$"
                "USD" -> "$"
                else -> "$code "
            }
            name + " " + currency + value.setScale(2,RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
        }.joinToString(" · ")
        return SfDetail(CarrierParser.time(data.str("consignedTm","consignTime")),
            route(data.str("sourceCityName","originOld","origin"), data.str("destCityName","destinationOld","destination")),
            data.str("consignorAddr"), data.str("addresseeAddr"), data.str("pickupAddr"), fees,
            data.str("empName"), data.str("telPhone"))
    }
}

internal val waybillPattern = Regex("[A-Za-z0-9]{8,30}")

internal object LockerParser {
    fun parcels(cabinets: List<JSONObject>) = buildList {
        for (cabinet in cabinets) {
            val address = cabinet.str("address")
            val station = when {
                address.isBlank() -> "丰巢快递柜"
                "丰巢" in address -> address
                else -> "丰巢 $address"
            }
            for (box in array(cabinet.opt("boxes"))) for (pkg in array(box.opt("packages"))) {
                val id = pkg.str("expressId")
                val code = PickupText.clean(pkg.str("code"))
                if (id.isEmpty() && code.isEmpty()) continue
                val no = if (waybillPattern.matches(id)) AccountPolicy.normalized(id) else ""
                val key = id.ifEmpty { listOf(address,box.str("location"),code).joinToString("|") }
                val status = pkg.str("pickStatusDesc").ifBlank { "待取件" }
                if (Logistics.signed(status,"")) continue
                add(Parcel(no, orderId="fc:$key", company=pkg.str("companyName").ifBlank { "丰巢快递" },
                    status=status, statusCode="ARRIVED", pickup=code, boxSpot=box.str("location"),
                    logoUrl=ParcelParser.safeImage(pkg.str("companyLogoUrl")),
                    station=station, stationAddress=address, phone=pkg.str("clientMobile"), courierPhone=pkg.str("staffMobile"),
                    updated=CarrierParser.time(pkg.str("sendTm")), channels=setOf(Channel.FC), sourceName="丰巢",
                    source="GENERAL_RECEIVER", sourceIcon="RECEIVE"))
            }
        }
    }
}
