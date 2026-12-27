package io.github.xdr.cainiaopackages

import kotlinx.serialization.json.Json
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.security.KeyPairGenerator
import java.util.Base64

class ChannelTest {
    @Test fun sfRouteAndStation() {
        val routes = SfParser.nodes(listOf(
            JSONObject("""{"scanDateTime":"2026-01-01 09:00","remark":"运输中"}"""),
            JSONObject("""{"scanDateTime":"2026-01-02 09:00","remark":"到达【示例驿站】，取件码：T-011，联系<a>13000000000</a>"}""")))
        val item = SfParser.parcel(JSONObject("""{"waybillno":"sfTest001","waybillStatus":11,"origin":"甲","destination":"乙"}"""),routes)!!
        assertEquals("SFTEST001",item.mailNo)
        assertEquals("示例驿站",item.station)
        assertEquals("甲 → 乙",item.route)
        assertEquals("T-011",item.pickup)
        assertFalse(item.latest.contains("<a>"))
        assertEquals("13000000000",item.courierPhone)
        assertTrue(item.arrived)
        assertFalse(item.delivering)
        val signed = SfParser.parcel(JSONObject("""{"waybillno":"SFTEST001","waybillStatus":4}"""),routes)!!
        assertTrue(signed.signed)
        assertEquals("",signed.pickup)
        assertNull(SfParser.parcel(JSONObject("""{"waybillno":"SFTEST001","waybillStatus":99}""")))
        assertFalse(SfParser.parcel(JSONObject("""{"waybillno":"SFTEST001","waybillStatus":13}"""))!!.delivering)
    }

    @Test fun feePrivacyAndFormatting() {
        val raw = JSONObject("""{"sourceCityName":"甲","destCityName":"乙","consignTime":"测试时间",
            "consignorAddr":"甲地","addresseeAddr":"乙地","pickupAddr":"丙地","waybillFees":[
            {"feeCode":1,"feeAmt":7.0},{"feeAmt":"2.50","feeName":"保价费","currencyCode":"HKD"},
            {"feeAmt":0},{"feeAmt":"NaN"},{"feeAmt":-1}]}""")
        val d = SfParser.detail(raw)
        assertEquals("甲 → 乙",d.route)
        assertEquals("测试时间",d.consignedAt)
        assertEquals("丙地",d.pickupAddress)
        assertEquals("运费 ¥7 · 保价费 HK$2.5",d.fees)
        for (hidden in listOf(true,1,"true")) assertEquals("",SfParser.detail(raw.put("isHideFee",hidden)).fees)
    }

    @Test fun cabinetPackagesAndAmbiguousPickup() {
        val lockers = LockerParser.parcels(listOf(JSONObject("""{"address":"示例东门","boxes":[
            {"location":"测试03柜","packages":[{"expressId":"FC-SHORT","code":"TEST-A"},{"expressId":"SFTEST001","code":"TEST-B"}]}]}""")))
        assertEquals("fc:FC-SHORT",lockers.first().id)
        assertEquals("丰巢 示例东门",lockers.first().station)
        assertEquals("测试03柜",lockers.first().boxSpot)
        val a = Parcel("A",pickup="TEST-A")
        val b = Parcel("B",pickup="TEST-A")
        assertEquals(3,ParcelMerger.merge(listOf(a,b,lockers.first())).size)
        assertEquals(2,ParcelMerger.merge(listOf(a.copy(status="已签收"),lockers.first())).size)
        val joined = ParcelMerger.merge(listOf(lockers.first(),a)).single()
        assertEquals("A",joined.mailNo)
        assertEquals("测试03柜",joined.boxSpot)
        assertEquals(setOf(Channel.TAOBAO,Channel.FC),joined.channels)
    }

    @Test fun pddOrderAndStationResolveViaOrderId() {
        val html = """<script>window.rawData = {"nested":{"orders":[{"type":2,"orders":[
            {"orderSn":"TEST-ORDER","orderStatusPrompt":"已发货","mall":{"mallName":"示例店"},"orderGoods":[{"goodsName":"示例商品{}"}]},
            {"order_sn":"TEST-CANCEL","order_status_prompt":"已取消"}]}]}};</script>"""
        val orders = StoreParser.orders(Channel.PDD,StoreParser.page(html)!!).mapNotNull { StoreParser.order(Channel.PDD,it) }
        assertEquals("订单 TEST-ORDER",orders.single().displayNumber)
        val stations = StoreParser.stations(JSONObject("""{"combine_list":[{"station_name":"测试站","combine_track_list":[
            {"tracking_number":"TESTBILL01","order_sn":"TEST-ORDER","pick_code":"取件码：T-111","pickup_status":0},
            {"tracking_number":"TESTBILL02","pickup_status":1,"pick_code":"OLD"}]}]}"""))
        val p = ParcelMerger.merge(orders + Parcel("testbill01",company="测试快递") + stations).single()
        assertEquals("示例店",p.shop)
        assertEquals("示例商品{}",p.title)
        assertEquals("T-111",p.pickup)
        assertEquals("测试站",p.station)
        assertEquals("测试快递",p.company)
        assertEquals("pdd:TEST-ORDER",p.orderId)
        assertNull(StoreParser.page("window.rawData = null;"))
    }

    @Test fun pddEnrichment() {
        val root = StoreParser.page("""<script id="__NEXT_DATA__" type="application/json">{"props":{
            "shipping":{"tracking_number":"TESTBILL01","shipping_name":"测试快递","traces":[{"info":"已放入【示例快递柜】","time":"今天"}]},
            "cabinetData":{"code":"T-121"},"postman_info":{"name":"测试快递员"}}}</script>""")!!
        val parcel=StoreParser.shipment(Channel.PDD,root).enrich(Parcel("",orderId="pdd:TEST"))
        assertEquals("TESTBILL01",parcel.mailNo)
        assertEquals("示例快递柜",parcel.station)
        assertEquals("T-121",parcel.pickup)
        assertEquals("测试快递员",parcel.courier)
    }

    @Test fun miAndHwDoNotCombineUnrelatedOrders() {
        val mi = JSONObject("""{"order_id":"T1","order_status_info":{"info":"已发货"},
            "product":[{"product_name":"测试手机","image_url":"https://cdn.mi-img.com/example.png"}]}""")
        val hw = JSONObject("""{"orderCode":"T1","status":6,"ordItemList":[{"skuName":"测试平板","photoPath":"/p/","photoName":"pic.png"}]}""")
        val a=StoreParser.order(Channel.MI,mi)!!
        val b=StoreParser.order(Channel.HW,hw)!!
        assertEquals("https://res.vmallres.com/pimages/p/428_428_pic.png",b.image)
        assertEquals("https://cdn.mi-img.com/example.png",a.image)
        assertEquals(2,ParcelMerger.merge(listOf(a,b)).size)
        assertFalse(b.signed)
        assertNull(StoreParser.order(Channel.MI,mi.put("pickup_info",JSONObject().put("is_pick_up",true))))
        assertNull(StoreParser.order(Channel.HW,hw.put("deliveryMode",2)))
        assertTrue(StoreParser.order(Channel.HW,hw.put("deliveryMode",1).put("status",7))!!.signed)
        assertEquals("",ParcelParser.safeImage("https://cdn.mi-img.com.example.com/logo.png"))
    }

    @Test fun detailExcludesInvoicesAndInternalLogs() {
        val mi = StoreParser.shipment(Channel.MI,JSONObject("""{"data":{"delivers":[{"express_sn":"SFTEST001","express_name":"顺丰速运",
            "express_trace":[{"time":"昨天","track":"已揽收"}]}]}}"""))
        assertEquals("SFTEST001",mi.mailNo)
        assertEquals("已揽收",mi.nodes.single().text)
        val hw = StoreParser.shipment(Channel.HW,JSONObject("""{"orderDetail":{"logistics":[
            {"logisticsRefId":"INVOICE123","logisticsType":1},{"logisticsRefId":"SFTEST002","logisticsType":0}],
            "logs":[{"logType":1,"logDescription":"审核"},{"logType":2,"logDescription":"已发出"}]}}"""))
        assertEquals("SFTEST002",hw.mailNo)
        assertEquals("已发出",hw.nodes.single().text)
    }

    @Test fun officialLoginOriginsOnly() {
        for (site in WebSite.entries) {
            assertTrue(site.allows(site.login))
            assertFalse(site.allows("http://"+site.api))
            assertFalse(site.allows("https://"+site.api+".example.com"))
            assertFalse(site.allows("https://"+site.api+":8080/"))
            assertFalse(site.allows("file:///example"))
        }
    }

    @Test fun expiredOnlyAfterAuthenticatedResponse() {
        val codes=mapOf(Channel.SF to "121",Channel.MI to "10001002",Channel.HW to "200002",Channel.PDD to "43025")
        codes.forEach { (ch,code) ->
            assertTrue(AccountPolicy.expired(ch,200,code,true))
            assertFalse(AccountPolicy.expired(ch,200,code,false))
        }
        assertTrue(AccountPolicy.expired(Channel.FC,401,"",true))
        assertFalse(AccountPolicy.expired(Channel.FC,401,"",false))
    }

    @Test fun publicKeyFormatCompatibility() {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().public
        val encoded = key.encoded
        val base64 = Base64.getEncoder()
        assertEquals(key,lockerPublicKey(base64.encodeToString(encoded)))
        // A 2048-bit RSA SPKI generated above has a 24-byte AlgorithmIdentifier/bit string header.
        assertEquals(key,lockerPublicKey(base64.encodeToString(encoded.copyOfRange(24,encoded.size))))
    }

    @Test fun legacyCacheDefaultsAndNewFieldsRoundTrip() {
        val legacy = Json.decodeFromString<Snapshot>("""{"account":"test","parcels":[{"mailNo":"TEST1"}]}""")
        assertEquals(setOf(Channel.TAOBAO),legacy.parcels.single().channels)
        assertTrue(legacy.recent.isEmpty())
        val next=legacy.copy(manual=listOf(ManualParcel("TEST2",Trace(detail=SfDetail(fees="测试费用")),1)),
            parcels=listOf(Parcel("",orderId="hw:test",channels=setOf(Channel.HW))))
        assertEquals(next,Json.decodeFromString<Snapshot>(Json.encodeToString(Snapshot.serializer(),next)))
    }
}
