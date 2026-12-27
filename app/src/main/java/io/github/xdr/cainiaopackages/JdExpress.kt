package io.github.xdr.cainiaopackages

import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** JD Express incoming parcels. Mall orders use a separate read-only API. */
internal object JdExpress {
    const val LOGO_URL = "https://img.alicdn.com/imgextra/i4/6000000001570/O1CN011NT6Spx0YnDsG2P_!!6000000001570-2-urc.png"
    private val waybill = Regex("""(JD[A-Z0-9]{6,28})(?:-[0-9]+(?:-[0-9]+)*-?)?""")
    private val statuses = mapOf(
        "1" to ("待揽件" to "WAIT_CONSIGN"),
        "2" to ("运输中" to "TRANSPORT"),
        "3" to ("派送中" to "DELIVERING"),
        "4" to ("已签收" to "SIGNED"),
        "5" to ("已拒收" to "REFUSED"),
        "7" to ("异常" to "EXCEPTION"),
        "8" to ("已揽件" to "GOT"),
        "9" to ("待自提" to "ARRIVED")
    )

    // A child waybill retains its original number in the list. JD queries use the parent.
    fun traceNumber(raw: String): String? =
        waybill.matchEntire(AccountPolicy.normalized(raw))?.groupValues?.get(1)

    fun parcel(row: JSONObject): Parcel? {
        val base = obj(row.opt("baseOrderInfo"))
        val info = obj(base.opt("cusBaseInfo"))
        val number = base.str("customOrderNo").ifBlank { return null }
        val raw = info.str("orderStatus")
        val status = info.str("orderStatusName").ifBlank { statuses[raw]?.first ?: return null }
        val code = statuses[raw]?.second.orEmpty()
        val shipment = obj(row.opt("shipmentInfo"))
        val station = obj(shipment.opt("endStation"))
        val staff = obj(station.opt("staffInfo"))
        val goods = array(row.opt("goodsInfos")).firstOrNull()
        val shot = array(row.opt("attachmentInfos")).firstOrNull { it.str("attachmentType") == "pickUp" }
        val photo = array(shot?.opt("cusAttachmentInfoDtoList")).firstOrNull { it.str("fileFormatType") == "2" }
        val image = listOf(array(row.opt("cargoInfos")).firstOrNull()?.str("imageUrl"),
            photo?.optJSONArray("attachmentUrlList")?.optString(0),shot?.str("attachmentUrl"))
            .firstNotNullOfOrNull { ParcelParser.safeImage(it.orEmpty()).ifBlank { null } }.orEmpty()
        val receiver = obj(row.opt("consigneeInfo"))
        val signed = Logistics.signed(status,code)
        val ready = !signed && code == "ARRIVED"
        // shipmentInfo.pickupCode belongs to the sender, not the recipient.
        val pickup = if (ready) first(
            PickupText.clean(shipment.str("receiveCode")),
            PickupText.clean(obj(shipment.opt("extendProps")).str("waitSelfMessage"))
        ) else ""
        val updated = CarrierParser.time(info.str("lastOperateTime","operateTime","updateTime","createTime"))
        val end = if (signed) first(CarrierParser.time(info.str("deliveryEndTime")),updated) else ""
        return Parcel(
            mailNo=number, company=Channel.JD.title, status=status, statusCode=code,
            channels=setOf(Channel.JD), source="JD", sourceName="京东", sourceIcon="RECEIVE",
            title=goods?.str("goodsName").orEmpty(), image=image, logoUrl=LOGO_URL,
            createdAt=CarrierParser.time(info.str("createTime","orderCreateTime")),
            updated=first(end,updated), signedAt=end,
            eta=if (signed || ready || code=="REFUSED") "" else CarrierParser.time(shipment.str("planDeliveryTime","originalPromiseTime")),
            receiver=receiver.str("consigneeName"), phone=receiver.str("consigneeMobile"),
            pickup=pickup, station=if (ready) station.str("stationName") else "",
            stationAddress=obj(station.opt("addressInfo")).str("address"), stationPhone=station.str("telephone"),
            courier=staff.str("staffName"), courierPhone=staff.str("staffTelephone")
        )
    }

    fun page(response: JSONObject): List<JdRow> {
        val rows = response.optJSONObject("packageReceiveData")?.optJSONArray("orderInfos")
            ?: throw ApiFailure("京东未返回快递收件列表，请检查登录或验证要求")
        return (0 until rows.length()).map { index ->
            val raw = rows.optJSONObject(index) ?: throw ApiFailure("京东快递列表格式异常")
            val p = parcel(raw) ?: throw ApiFailure("京东快递列表格式异常，已保留原缓存")
            JdRow(p,JdOrders.references(raw))
        }
    }

    fun nodes(response: JSONObject): List<TraceNode> {
        val groups = response.optJSONObject("data")?.optJSONArray("waybillTraceDtos")
            ?: throw ApiFailure("京东未返回轨迹，请在官网检查运单或验证要求")
        return array(groups).flatMap { group ->
            array(group.opt("waybillTraceList")).mapNotNull { item ->
                val text = item.str("descr")
                if (item.opt("hideStatus") == true || item.str("hideStatus") == "1" || text.isBlank()) null
                else TraceNode(CarrierParser.time(item.str("operateTime")),text)
            }
        }.distinct().sortedByDescending { it.time }
    }
}

internal class JdExpressClient(private val post: suspend (String, JSONArray) -> JSONObject) {
    private val pageSize = 20

    private suspend fun page(number: Int): List<JdRow> {
        val body = JSONObject().put("operator","")
            .put("channelInfo",JSONObject().put("versionRequest",0).put("orderMedium","JD-H5").put("businessEntry","800"))
            .put("baseCondition",JSONObject().put("searchTypeList",JSONArray().put(1)))
            .put("pageInfo",JSONObject().put("pageSize",pageSize).put("pageNum",number))
            .put("extendProps",JSONObject().put("volumeUnit","M3").put("version",1))
        return JdExpress.page(post("/order/searchOrderNew",JSONArray().put(body)))
    }

    suspend fun verify() { page(1) }

    suspend fun trace(no: String): Trace {
        val number = JdExpress.traceNumber(no) ?: throw ApiFailure("请输入有效的京东快递运单号")
        val body = JSONObject().put("entrance","JDAPP").put("client","2").put("apiVersion","1.0.0")
            .put("source",4).put("productType",10).put("waybillCode",number)
            .put("phoneLast4","").put("pin","")
        val json = post("/order/queryExpressTraceGroupPublicNew",JSONArray().put(body))
        return Trace(company=Channel.JD.title,nodes=JdExpress.nodes(json))
    }

    suspend fun courier(no: String): Shipment {
        val number = JdExpress.traceNumber(no) ?: return Shipment()
        val body = JSONObject().put("waybillCode",number).put("pin","")
        val data = obj(post("/order/queryStaffInfoFromTrace",JSONArray().put(body)).opt("data"))
        return Shipment(courier=data.str("staffName"),phone=data.str("phone"))
    }

    suspend fun parcels(): List<Parcel> = entries().map { it.parcel }

    suspend fun entries(): List<JdRow> {
        val items = linkedMapOf<String,JdRow>()
        for (number in 1..3) {
            if (number > 1) delay(500)
            val rows = page(number)
            val before = items.size
            for (row in rows.take(pageSize)) items.putIfAbsent(row.parcel.id,row)
            if (rows.isNotEmpty() && items.size == before)
                throw ApiFailure("京东分页重复，已保留原缓存")
            if (rows.size < pageSize) break
        }
        // Limit optional enrichment. Authentication and cancellation must still propagate.
        val active = items.values.map { it.parcel }.filter { !it.signed && it.statusCode != "REFUSED" && JdExpress.traceNumber(it.mailNo) != null }
        for ((index,p) in active.take(5).withIndex()) {
            if (index > 0) delay(300)
            val first = try { trace(p.mailNo).nodes.firstOrNull() }
            catch (_: IOException) { continue }
            catch (_: ApiFailure) { continue }
            if (first != null) items[p.id] = items.getValue(p.id).copy(parcel=p.copy(latest=first.text,updated=first.time.ifBlank { p.updated }))
        }
        return items.values.toList()
    }
}
