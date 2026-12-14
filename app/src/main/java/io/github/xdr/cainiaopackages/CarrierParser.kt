package io.github.xdr.cainiaopackages

import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object CarrierParser {
    fun time(raw:String):String {
        val n=raw.toLongOrNull() ?: return raw
        return runCatching {
            val millis=if(n in 1..99_999_999_999L) n*1000 else n
            if(millis<=0 || millis>32_503_680_000_000L) "" else
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss",Locale.ROOT)
                    .withZone(ZoneId.of("Asia/Shanghai")).format(Instant.ofEpochMilli(millis))
        }.getOrDefault("")
    }
    private fun ztoText(t:JSONObject):String = first(t.str("traceDescText","originalDesc"),
        array(t.opt("traceDesc")).joinToString(""){it.str("value")},
        t.str("traceDesc","description","desc","content","remark","simplifiedDescText","traceTypeDesc"))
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
    private fun negative(s:String)=listOf("未签收","待签收","拒签","拒收","拒绝签收","签收失败","签收异常","签收中","未妥投","未取件","待取件","待确认签收").any{s.contains(it)}
    fun zto(item:JSONObject,sent:Boolean):Parcel? {
        val no=item.str("billCode","waybillCode","mailNo","billNo").ifBlank{return null}
        val t=obj(item.opt("latestTrace"));val pick=obj(item.opt("pickAgent"));val ch=obj(item.opt("orderChannel"))
        val traceCode=t.str("traceTypeCode","traceScanType").uppercase(Locale.ROOT)
        var code=first(item.str("orderBillStatus"),traceCode).uppercase(Locale.ROOT)
        var status=first(t.str("traceTypeDesc"),item.str("billStatusDesc","statusDesc","status"))
        if(!negative(status)&&(code in setOf("SIGNED","SIGN","DELIVERED")||traceCode in setOf("SIGNED","SIGN","DELIVERED","6")||t.str("traceSceneCode")=="SIGNED_PICKUP"||status.contains("已签收")||status.contains("妥投"))){status="已签收";code="SIGNED"}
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
            "745","311","310"->if(!negative(status)){status="已签收";code="SIGN"}
            "710","741","746"->{status=status.ifBlank{"派送中"};code="DELIVERING"}
        }
        val stamp=time(t.str("opTime","time"))
        val p=Parcel(no,company="圆通速递",status=status.ifBlank{"运输中"},statusCode=code,
            title=item.str("goodsName","itemName","title"),station=item.str("stationName"),receiver=item.str("receiverName"),
            sourceName="圆通",sourceIcon=if(sent) "SEND" else "RECEIVE",latest=t.str("description","desc"),updated=stamp,
            route=route(item.str("senderCityName","senderCity"),item.str("receiverCityName","receiverCity")),
            consignAt=time(item.str("canvassTime")),createdAt=time(item.str("orderCreateTime","createTime")),
            sender=item.str("senderName"),channels=setOf(Channel.YTO),sent=sent)
        return if(p.signed) p.copy(signedAt=stamp) else p
    }
}

// Same waybill and direction merge, with the Cainiao product metadata preferred.
// Raw channel snapshots remain separate and are never overwritten by the merged view.
object ParcelMerger {
    fun merge(parcels:List<Parcel>):List<Parcel> {
        val out=linkedMapOf<String,Parcel>()
        for(p in parcels){
            val a=out[p.id]
            if(a==null){out[p.id]=p;continue}
            val signed=a.signed||p.signed
            val winner=if(!a.signed&&p.signed) p else a
            out[p.id]=a.copy(channels=a.channels+p.channels,
                company=first(a.company,p.company),title=first(a.title,p.title),image=first(a.image,p.image),shop=first(a.shop,p.shop),
                status=winner.status,statusCode=winner.statusCode,pickup=if(signed) "" else first(a.pickup,p.pickup),
                codeHidden=!signed&&a.pickup.isBlank()&&p.pickup.isBlank()&&(a.codeHidden||p.codeHidden),
                station=first(a.station,p.station),stationAddress=first(a.stationAddress,p.stationAddress),stationPhone=first(a.stationPhone,p.stationPhone),
                receiver=first(a.receiver,p.receiver),phone=first(a.phone,p.phone),remark=first(a.remark,p.remark),
                relation=if(a.friend||p.friend) "1" else first(a.relation,p.relation),route=first(a.route,p.route),
                sender=first(a.sender,p.sender),courier=first(a.courier,p.courier),courierPhone=first(a.courierPhone,p.courierPhone),
                createdAt=first(a.createdAt,p.createdAt),consignAt=first(a.consignAt,p.consignAt),
                latest=first(winner.latest,a.latest,p.latest),updated=first(winner.updated,a.updated,p.updated),
                signedAt=first(winner.signedAt,a.signedAt,p.signedAt),source=first(a.source,p.source),sourceName=first(a.sourceName,p.sourceName))
        }
        return out.values.toList()
    }
}
