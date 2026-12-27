package io.github.xdr.cainiaopackages

import kotlinx.serialization.Serializable
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

@Serializable
enum class Channel(val label: String, val title: String) {
    TAOBAO("淘宝", "淘宝 / 菜鸟"), JD("京东", "京东快递"), ZTO("中通", "中通快递"), YTO("圆通", "圆通速递"),
    SF("顺丰", "顺丰速运"), PDD("拼多多", "拼多多"), MI("小米", "小米商城"),
    HW("华为", "华为商城"), FC("丰巢", "丰巢快递柜")
}

internal object Logistics {
    private val negative = listOf("未签收","待签收","拒签","拒收","拒绝签收","签收失败","签收异常","签收中",
        "未妥投","未送达","未取件","待取件","待确认签收","未完成","待完成","部分完成","待收货","等待收货")
    private val codes = setOf("SIGN","SIGNED","DELIVERED","FINISH","FINISHED","DONE","RECEIVED")
    private val complete = setOf("签收","完成","已完成","订单完成","交易完成","服务完成","配送完成","送达","已送达","已收货")
    private val signedWords = listOf("已签收","本人签收","代签收","签收成功","已取件","妥投")
    private val ready = setOf("待取件","待领取","已到驿站","已入库")
    fun negative(status: String) = negative.any(status::contains)
    fun signed(status: String, code: String) = !negative(status) &&
        (code.trim().uppercase(Locale.ROOT) in codes || status.trim() in complete || signedWords.any(status::contains))
    fun arrived(status: String, code: String) = code.equals("ARRIVED", true) || status in ready
}

@Serializable
data class Parcel(
    val mailNo: String, val company: String = "", val status: String = "",
    val statusCode: String = "", val title: String = "", val image: String = "",
    val shop: String = "", val station: String = "", val pickup: String = "",
    val codeHidden: Boolean = false, val source: String = "", val sourceName: String = "",
    val sourceIcon: String = "", val relation: String = "", val receiver: String = "",
    val phone: String = "", val remark: String = "", val route: String = "",
    val latest: String = "", val updated: String = "", val signedAt: String = "",
    val consignAt: String = "", val address: String = "", val stationAddress: String = "",
    val stationPhone: String = "", val courierPhone: String = "", val officeTime: String = "",
    val trade: String = "", val quantity: Int = 0,
    val channels:Set<Channel> = setOf(Channel.TAOBAO),val sent:Boolean=false,
    val sender:String="",val courier:String="",val createdAt:String="",
    val orderId: String = "", val boxSpot: String = "", val eta: String = "",
    val logoUrl: String = "", val coordinate: String = "", val stationCoordinate: String = ""
) {
    val id get() = mailNo.trim().uppercase(Locale.ROOT).ifBlank { orderId } + if(sent) "-sent" else ""
    val displayNumber get() = mailNo.ifBlank {
        if(orderId.startsWith("fc:")) "柜内待取" else "订单 " + orderId.substringAfter(':')
    }
    val signed get() = Logistics.signed(status, statusCode)
    val arrived get() = !signed && (pickup.isNotBlank() || codeHidden || Logistics.arrived(status,statusCode))
    val delivering get() = !signed && !arrived && !status.contains("待派") && !status.contains("未派") &&
        (statusCode.equals("DELIVERING", true) || status.contains("派送") || status.contains("派件"))
    val signedSortKey get() = signedAt.ifBlank { updated }
    val friend get() = relation == "1"
    val recipient get() = listOf(receiver,remark,phone).filter(String::isNotBlank).joinToString(" · ")
    val label get() = if (signed) "已签收" else status.ifBlank { if (arrived) "待取件" else statusCode.ifBlank { "状态未知" } }
    val searchable get() = listOf(displayNumber,orderId,boxSpot,company,title,shop,pickup,station,recipient,sourceName,route,latest,sender,courier,channels.joinToString("+"){it.label})
    fun fields(): List<Pair<String,String>> = listOf(
        "运单号" to mailNo, "订单号" to orderId.takeUnless { it.startsWith("fc:") }.orEmpty().substringAfter(':'),
        "格口位置" to boxSpot, "预计送达" to if(signed) "" else eta, "快递公司" to company,"状态" to label,"商品" to title,"店铺" to shop,
        "来源" to sourceName,"数据渠道" to channels.joinToString("+"){it.label},"寄件方" to sender,"快递员姓名" to courier,"订单创建时间" to createdAt,"类型" to if(sent) "寄件" else if(friend) "亲友件" else "收件","收件人" to receiver,"绑定备注" to remark,"收件号码" to phone,
        "线路" to route,"收件地址" to address,"驿站" to station,"驿站地址" to stationAddress,
        "驿站电话" to stationPhone,"快递员电话" to courierPhone,"驿站营业" to officeTime,
        "订单关联坐标" to coordinate,"驿站坐标" to stationCoordinate,
        "揽收时间" to consignAt,"签收时间" to signedAt,"更新时间" to updated,
        "取件码" to if(signed) "" else pickup,"商品件数" to if(quantity>0) quantity.toString() else "",
        "最新物流" to latest
    ).filter { it.second.isNotBlank() }
}
@Serializable data class TraceNode(val time: String, val text: String)
@Serializable data class Trace(val company: String = "", val status: String = "", val nodes: List<TraceNode> = emptyList(),
    val detail: SfDetail? = null, val shipment: Shipment? = null)
@Serializable data class ManualParcel(val mailNo:String,val trace:Trace,val updated:Long)

internal fun JSONObject.str(vararg keys:String):String = keys.firstNotNullOfOrNull { key ->
    val v = opt(key)
    when(v) { is String -> v.trim(); is Number -> v.toString(); else -> "" }
        .takeUnless { it.isBlank() || it.equals("null",true) }
}.orEmpty()
internal fun obj(v:Any?):JSONObject = when(v){is JSONObject -> v; is String -> runCatching{JSONObject(v)}.getOrDefault(JSONObject());else -> JSONObject()}
internal fun array(v:Any?):List<JSONObject> {
    val a = when(v){is JSONArray -> v;is String -> runCatching{JSONArray(v)}.getOrNull();else -> null} ?: return emptyList()
    return (0 until a.length()).mapNotNull{a.optJSONObject(it)}
}
internal fun first(vararg values:String)=values.firstOrNull{it.isNotBlank()}.orEmpty()
private fun flag(v:Any?):Boolean?=when(v){is Boolean->v;is Number->v.toInt()!=0;is String->when(v.lowercase(Locale.ROOT)){"true","1"->true;"false","0"->false;else->null};else->null}

object ParcelParser {
    private val sources=mapOf("TMALL" to "天猫","TAOBAO" to "淘宝","XIANYU" to "闲鱼","XIAOHONGSHU" to "小红书","GENERAL_RECEIVER" to "普通收件","STATIONUNTAO" to "末端非淘包裹","GUOGUO_QUERY" to "菜鸟","JD" to "京东")
    fun parse(p:JSONObject):Parcel? {
        val no=p.str("mailNo","mail_no"); if(no.isBlank()) return null
        val f=obj(p.opt("featureObj")); val s=obj(p.opt("packageStation"))
        val bs=array(p.opt("guoguoBizPackInfoList")).ifEmpty{array(p.opt("guoguoBizPackInfoListJson"))}
        val b=bs.firstOrNull{obj(it.opt("feature")).str("mailNo").equals(no,true)} ?: bs.firstOrNull() ?: JSONObject()
        val bf=obj(b.opt("feature"))
        val items=array(p.opt("packageItem"))+array(b.opt("packageItem"))
        val source=first(p.str("pkgSource"),b.str("pkgSource"),bf.str("pkgSource")).uppercase(Locale.ROOT)
        val sourceName=first(p.str("pkgSourceDesc"),b.str("pkgSourceDesc"),sources[source].orEmpty())
        val code=first(s.str("authCode","pickUpCode","pickupCode"),f.str("stationOrderPickUpCode")).replace("取件码","").trim(' ',':','：','\n','\r','\t')
        val allowed=flag(p.opt("showPickupCode"))!=false && flag(s.opt("showAuthCode"))!=false
        val hidden=code.lowercase(Locale.ROOT) in setOf("needsms","need_sms")
        val pickup=if(allowed && code.lowercase(Locale.ROOT) !in setOf("","0","-1","needsms","need_sms","null","none","true","false")) code.take(50) else ""
        val relation=f.str("receiverPhoneRelation").takeIf{it in setOf("0","1")}.orEmpty()
        val shop=if(source in setOf("TAOBAO","TMALL") || sourceName in setOf("淘宝","天猫"))
            first(*listOf(p,f,b,bf).map{it.str("shopName","sellerShopName","storeName")}.toTypedArray(),bf.str("sellerNick"),b.str("sellerNick"),f.str("sellerNick"),p.str("sellerNick")) else ""
        val image=first(*items.map{it.str("itemPic")}.toTypedArray())
        val logo=p.str("partnerLogoUrl")
        val parcel=Parcel(no, company=first(p.str("partnerName","cpName","companyName"),obj(p.opt("cpInfo")).str("cpName","name")),
            status=p.str("logisticsStatusDesc","statusDesc","status"),statusCode=p.str("logisticsStatus","packageStatus","status"),
            title=first(f.str("recommendPackageTitle"),*items.map{it.str("itemTitle")}.toTypedArray()),
            image=safeImage(image),logoUrl=safeImage(logo),shop=shop,station=s.str("stationName","pointName","name"),pickup=pickup,
            codeHidden=hidden && flag(s.opt("stationPackage"))!=false,
            source=source,sourceName=sourceName,sourceIcon=f.str("iconFromSource"),relation=relation,
            receiver=first(p.str("receiverName"),b.str("receiverName")),phone=first(p.str("receiverTel"),b.str("receiverTel"),s.str("contactPhone")),
            remark=f.str("bindingRemark"),route=listOf(first(p.str("senderAddr"),b.str("senderAddr")),first(p.str("receiverAddr"),b.str("receiverAddr"))).filter{it.isNotBlank()}.joinToString(" → "),
            latest=p.str("lastLogisticDetail","structureLogisticDetail"),updated=p.str("logisticsGmtModified","logisticsGmtCreated"),
            signedAt=p.str("signedDate"),consignAt=first(p.str("consignDate"),b.str("consignDate")),
            address=f.str("combineReceiverAddress"),stationAddress=s.str("stationDeliveryAddress").replace("^^^",""),
            stationPhone=s.str("mobile"),courierPhone=p.str("postmanMobile"),officeTime=s.str("officeTime"),
            coordinate=coordinate(bf.str("latitude"),bf.str("longitude")),
            stationCoordinate=coordinate(s.str("stationLat"),s.str("stationLng"),scaled=true),
            eta=p.str("deliveryDate"),
            sent=source=="GENERAL_SENDER" || f.str("iconFromSource").uppercase(Locale.ROOT) in setOf("SEND","SENDER"),
            trade=first(bf.str("tradeStatus"),b.str("tradeStatus"),p.str("tradeStatus")),quantity=first(p.str("goodsNum"),b.str("goodsNum")).toIntOrNull()?:0)
        return if(parcel.signed) parcel.copy(pickup="",codeHidden=false) else parcel
    }
    internal fun coordinate(lat:String,lng:String,scaled:Boolean=false):String {
        var y=lat.toDoubleOrNull() ?: return ""
        var x=lng.toDoubleOrNull() ?: return ""
        if(!y.isFinite() || !x.isFinite()) return ""
        if(scaled && (kotlin.math.abs(y)>90 || kotlin.math.abs(x)>180) && '.' !in lat && '.' !in lng) {
            y /= 100_000.0
            x /= 100_000.0
        }
        if(kotlin.math.abs(y)>90 || kotlin.math.abs(x)>180 || (y==0.0 && x==0.0)) return ""
        return "$y,$x"
    }
    internal fun safeImage(raw:String):String {
        val url=when{raw.startsWith("//")->"https:"+raw;raw.startsWith("http://")->"https://"+raw.removePrefix("http://");raw.startsWith("i")->"https://img.alicdn.com/imgextra/"+raw;else->raw}
        val uri=runCatching{java.net.URI(url)}.getOrNull()?:return ""
        val host=uri.host?.lowercase(Locale.ROOT).orEmpty()
        return if(uri.scheme=="https" && uri.userInfo==null && uri.port in listOf(-1,443) &&
            listOf("alicdn.com","taobao.com","pddpic.com","mi-img.com","vmallres.com","fcbox.com","360buyimg.com","img.jd.com").any { host==it || host.endsWith("."+it) }) url else ""
    }
}
enum class FilterGroup(val label:String) {
    KIND("包裹类型"), OWNER("包裹所属"), LOGISTICS("物流状态"), TRADE("交易状态"), CARRIER("快递公司"), SOURCE("电商及包裹来源"), RECIPIENT("收件人及绑定号码");
    fun values(p:Parcel):Set<String> {
        val code=p.statusCode.uppercase(Locale.ROOT)
        val platform=p.source.uppercase(Locale.ROOT)
        val icon=p.sourceIcon.uppercase(Locale.ROOT)
        val list=when(this) {
            KIND -> buildList {
                if(p.sent||icon in setOf("SEND","SENDER")||platform=="GENERAL_SENDER") add("寄件")
                else if(p.channels.any { it!=Channel.TAOBAO } || icon in setOf("RECEIVE","RECEIVER")||platform in setOf("GENERAL_RECEIVER","STATIONUNTAO")||(platform in setOf("TAOBAO","TMALL","XIANYU","XIAOHONGSHU")&&p.relation.isNotBlank())) add("收件")
                if(!p.signed && (code in setOf("STAGNANT","STALLED")||p.status.contains("停滞")||p.status.contains("滞留"))) add("停滞件")
            }.ifEmpty{listOf("未识别")}
            OWNER -> listOf(when(p.relation){"0"->"我的";"1"->"亲友";else->"未识别"})
            LOGISTICS -> listOf(when {
                p.signed->"已签收";p.arrived->"待取件";p.delivering->"派送中"
                code in setOf("WAIT_SEND","WAIT_CONSIGN","WAIT_DELIVERY","CREATED")||p.status in setOf("待发货","待揽收","等待发货","等待揽收")->"待发货"
                code in setOf("TRANSPORT","IN_TRANSIT","GOT","COLLECTED","TRANSIT","TRANSPORTING")||p.status in setOf("运输中","运输途中","已揽收")->"运输中"
                else->"其他状态"})
            TRADE -> if(platform in setOf("TAOBAO","TMALL","XIANYU") || (platform.isBlank()&&(p.sourceName in setOf("淘宝","天猫","闲鱼")||icon in setOf("TAOBAO","TMALL","XIANYU"))))
                when(p.trade.uppercase(Locale.ROOT)){"REFUND_SUCCESS","退款成功"->listOf("退款成功");"TRADE_FINISHED","CONFIRM_RECEIPT","已确认收货"->listOf("已确认收货");else->emptyList()} else emptyList()
            CARRIER->listOf(p.company);SOURCE->listOf(p.sourceName);RECIPIENT->listOf(p.recipient)
        }
        return list.filter(String::isNotBlank).toSet()
    }
    fun options(parcels:List<Parcel>):List<String> = when(this){
        KIND->listOf("收件","寄件","停滞件","未识别");OWNER->listOf("我的","亲友","未识别")
        LOGISTICS->listOf("待取件","派送中","运输中","待发货","已签收","其他状态")
        TRADE->listOf("退款成功","已确认收货")
        else->parcels.flatMap{values(it)}.distinct().sorted()
    }
}
typealias Filters=Map<FilterGroup,Set<String>>
fun Filters.matches(p:Parcel)=all{(group,values)->values.isEmpty()||group.values(p).any{it in values}}
