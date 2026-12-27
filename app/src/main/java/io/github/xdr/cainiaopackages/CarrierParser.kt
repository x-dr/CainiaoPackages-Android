package io.github.xdr.cainiaopackages

import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

object CarrierParser {
    private val shanghai: ZoneId = ZoneId.of("Asia/Shanghai")
    private val timestampFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
    private val fullDateRegex = Regex("""(?:(20\d\d)\s*[-/.年]\s*)?(\d{1,2})\s*[-/.月]\s*(\d{1,2})""")
    private val clockRegex = Regex("""(\d{1,2}):(\d\d)(?::(\d\d))?""")

    fun time(raw:String):String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val n = trimmed.toLongOrNull() ?: return trimmed
        return runCatching {
            val millis = if (n in 1..99_999_999_999L) n * 1000 else n
            if (millis <= 0 || millis > 32_503_680_000_000L) "" else
                timestampFmt.withZone(shanghai).format(Instant.ofEpochMilli(millis))
        }.getOrDefault("")
    }

    /** Compatible with epoch ms/s, YYYY-MM-DD HH:mm:ss, MM-DD HH:mm (cross-year), and 今天/昨天/前天. */
    fun normalizeTime(raw: String, now: Instant = Instant.now()): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.length in 10..13 && trimmed.all { it in '0'..'9' }) return time(trimmed)
        val clock = clockRegex.find(trimmed)
        val hour = clock?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(0, 23) ?: 0
        val minute = clock?.groupValues?.get(2)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
        val second = clock?.groupValues?.get(3)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
        val nowZoned = now.atZone(shanghai)
        val dayMatch = fullDateRegex.find(trimmed)
        if (dayMatch != null) {
            val hasYear = dayMatch.groupValues[1].isNotEmpty()
            var year = dayMatch.groupValues[1].toIntOrNull() ?: nowZoned.year
            val month = dayMatch.groupValues[2].toIntOrNull() ?: return ""
            val day = dayMatch.groupValues[3].toIntOrNull() ?: return ""
            var candidate = runCatching { LocalDateTime.of(year, month, day, hour, minute, second).atZone(shanghai) }.getOrNull() ?: return ""
            if (!hasYear && candidate.isAfter(nowZoned)) {
                year -= 1
                candidate = runCatching { LocalDateTime.of(year, month, day, hour, minute, second).atZone(shanghai) }.getOrNull() ?: return ""
            }
            return timestampFmt.format(candidate)
        }
        val relative = listOf("今天" to 0L, "昨天" to -1L, "前天" to -2L)
        for ((word, offset) in relative) {
            if (word in trimmed) {
                val baseDate: LocalDate = nowZoned.toLocalDate().plusDays(offset)
                val dt = ZonedDateTime.of(baseDate.year, baseDate.monthValue, baseDate.dayOfMonth, hour, minute, second, 0, shanghai)
                return timestampFmt.format(dt)
            }
        }
        return ""
    }
    private fun ztoText(t:JSONObject):String = first(t.str("traceDescText","originalDesc"),
        array(t.opt("traceDesc")).joinToString(""){it.str("value")},
        t.str("traceDesc","description","desc","content","remark","simplifiedDescText","traceTypeDesc"))
    internal fun ztoDetail(result:JSONObject):Trace {
        val info=obj(result.opt("orderDetailInfo"))
        val pick=obj(info.opt("pickAgent"))
        val detail=Shipment(pickup=PickupText.clean(pick.str("pickCode")),station=pick.str("agentName"),
            stationAddress=pick.str("agentAddress"))
        val nodes=ztoNodes(array(info.opt("traces")).ifEmpty{array(result.opt("traces"))})
        return Trace(Channel.ZTO.title,nodes=nodes,shipment=detail.takeUnless{it==Shipment()})
    }
    fun ztoNodes(items:List<JSONObject>)=items.mapNotNull{t->
        ztoText(t).takeIf{it.isNotBlank()}?.let{TraceNode(time(t.str("traceTime","time","scanTime")),it)}
    }.distinct().sortedByDescending{it.time}
    fun ytoNodes(items:List<JSONObject>)=items.mapNotNull{t->
        t.str("description","desc","content").takeIf{it.isNotBlank()}?.let{TraceNode(time(t.str("opTime","time")),it)}
    }.distinct().sortedByDescending{it.time}
    private fun route(a:String,b:String)=listOf(a,b).filter{it.isNotBlank()}.joinToString(" → ")
    private fun pickup(s:String)=s.trim().takeUnless{it.lowercase(Locale.ROOT) in setOf("","0","-1","null","none","needsms","need_sms","true","false") || it.contains("暂无")}.orEmpty()
    private fun role(v:Any?):Boolean?=when(v){
        is Boolean->v
        is Number->when(v.toInt()){0->false;1->true;else->null}
        is String->when(v.lowercase(Locale.ROOT)){"0","false"->false;"1","true"->true;else->null}
        else->null
    }
    fun zto(item:JSONObject,sent:Boolean):Parcel? {
        val no=item.str("billCode","waybillCode","mailNo","billNo").ifBlank{return null}
        val t=obj(item.opt("latestTrace"));val pick=obj(item.opt("pickAgent"));val ch=obj(item.opt("orderChannel"))
        val traceCode=t.str("traceTypeCode","traceScanType").uppercase(Locale.ROOT)
        var code=first(item.str("orderBillStatus"),traceCode).uppercase(Locale.ROOT)
        var status=first(t.str("traceTypeDesc"),item.str("billStatusDesc","statusDesc","status"))
        if(!Logistics.negative(status)&&(code in setOf("SIGNED","SIGN","DELIVERED")||traceCode in setOf("SIGNED","SIGN","DELIVERED","6")||t.str("traceSceneCode")=="SIGNED_PICKUP"||status.contains("已签收")||status.contains("妥投"))){status="已签收";code="SIGNED"}
        else if(traceCode=="5"||status.contains("待取")||status.contains("到站")||status.contains("已入库")){status="待取件";code="ARRIVED"}
        val stamp=time(first(t.str("traceTime","time"),item.str("scanTime","formattedScanTime","updateDate")))
        val tag=item.str("contactTag")
        val relation=if(sent) "" else when(role(item.opt("isReceiver"))?:role(obj(item.opt("orderRole")).opt("isReceiver"))){true->"0";false->"1";null->if(tag.isNotBlank()) "1" else ""}
        val pdd=ch.str("code")=="PDD"||item.str("partnerId")=="PDD_WAY_BILL"
        val phone=array(t.opt("traceDesc")).firstOrNull{it.str("type")=="AGENT_PHONE"}?.str("value").orEmpty()
        val p=Parcel(no,company="中通快递",status=status,statusCode=code,title=item.str("goodsName","itemName","title"),
            station=first(pick.str("agentName"),t.str("traceAgentPointName")),pickup=pickup(pick.str("pickCode")),
            receiver=item.str("receiveName","receiverName"),phone=item.str("receiveMobile","receivePhone","receiverMobile"),remark=tag,relation=relation,
            source=if(pdd) "PDD" else ch.str("code"),sourceName=if(pdd) "拼多多" else first(ch.str("name"),"中通"),
            sourceIcon=if(sent) "SEND" else "RECEIVE",route=route(item.str("senderCity","sendCity","sendCityName"),item.str("receiveCity","receiverCity","receiveCityName")),
            updated=stamp,latest=first(ztoText(t),item.str("describe")),consignAt=time(item.str("sendTime")),
            stationAddress=pick.str("agentAddress"),stationPhone=first(pick.str("agentPhone"),phone),courierPhone=t.str("traceCourierPhone"),
            channels=setOf(Channel.ZTO),sent=sent,sender=item.str("senderName","sendName"),courier=t.str("traceCourierName"),createdAt=time(item.str("orderCreateTime","createTime")))
        return if(p.signed) p.copy(pickup="",codeHidden=false,signedAt=stamp) else p
    }
    fun yto(item:JSONObject,sent:Boolean):Parcel? {
        val no=item.str("mailNo","waybillNo","billCode").ifBlank{return null}
        val t=obj(item.opt("trackInfoDto"));val op=t.str("opCode")
        var status=item.str("orderStatusName","statusName","status")
        var code=""
        when(op){
            "751"->{status="待取件";code="ARRIVED"}
            "745","311","310"->if(!Logistics.negative(status)){status="已签收";code="SIGN"}
            "710","741","746"->{status=status.ifBlank{"派送中"};code="DELIVERING"}
        }
        val stamp=time(t.str("opTime","time"))
        val p=Parcel(no,company="圆通速递",status=status.ifBlank{"运输中"},statusCode=code,
            title=item.str("goodsName","itemName","title"),station=item.str("stationName"),receiver=item.str("receiverName"),
            sourceName="圆通",sourceIcon=if(sent) "SEND" else "RECEIVE",latest=t.str("description","desc"),updated=stamp,
            route=route(item.str("senderCityName","senderCity"),item.str("receiverCityName","receiverCity")),
            consignAt=time(item.str("canvassTime")),createdAt=time(item.str("orderCreateTime","createTime")),
            sender=item.str("senderName"),channels=setOf(Channel.YTO),sent=sent)
        return when {
            p.signed -> p.copy(signedAt=stamp)
            p.arrived -> p.copy(pickup=PickupText.code(p.latest),station=first(p.station,PickupText.station(p.latest)))
            else -> p
        }
    }
}
