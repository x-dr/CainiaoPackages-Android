package io.github.xdr.cainiaopackages
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ParcelTest {
    @Test fun signedHidesStaleCode() {
        val p=ParcelParser.parse(JSONObject("""{"mailNo":"TEST1","logisticsStatus":"SIGN","packageStation":{"authCode":"needSms"}}"""))!!
        assertTrue(p.signed);assertFalse(p.arrived);assertEquals("",p.pickup);assertFalse(p.codeHidden)
    }
    @Test fun shopAndRawPhone() {
        val p=ParcelParser.parse(JSONObject("""{"mailNo":"TEST2","pkgSource":"TMALL","receiverTel":"00000000000","guoguoBizPackInfoList":[{"feature":"{\"sellerNick\":\"测试店\"}"}]}"""))!!
        assertEquals("测试店",p.shop);assertEquals("00000000000",p.phone);assertFalse(p.friend)
    }
    @Test fun tradeNotLogistics() {
        val p=Parcel("TEST3",source="TMALL",statusCode="SIGN")
        assertTrue(FilterGroup.TRADE.values(p).isEmpty())
        assertEquals(setOf("已确认收货"),FilterGroup.TRADE.values(p.copy(trade="TRADE_FINISHED")))
        assertTrue(FilterGroup.TRADE.values(p.copy(source="GENERAL_RECEIVER",trade="TRADE_FINISHED")).isEmpty())
    }
    @Test fun filtersCombine() {
        val p=Parcel("TEST4",company="京东快递",source="XIANYU",relation="1",statusCode="DELIVERING")
        val f:Filters=mapOf(FilterGroup.OWNER to setOf("我的","亲友"),FilterGroup.CARRIER to setOf("京东快递"))
        assertTrue(f.matches(p));assertFalse(f.matches(p.copy(company="申通快递")))
    }
    @Test fun explicitHiddenAndNegativeStatus() {
        val p=ParcelParser.parse(JSONObject("""{"mailNo":"TEST5","logisticsStatus":"SIGN","logisticsStatusDesc":"未签收","showPickupCode":false,"packageStation":{"authCode":"A123"}}"""))!!
        assertFalse(p.signed);assertEquals("",p.pickup)
    }
    @Test fun ztoWapAndFriend(){
        val p=CarrierParser.zto(JSONObject("""{"billCode":"TEST-ZTO","orderBillStatus":"SIGNED","isReceiver":false,"contactTag":"家人","senderName":"测试商家","orderChannel":{"code":"PDD"},"latestTrace":{"traceTypeCode":"SIGNED","traceTime":1796982994000,"traceDescText":"测试轨迹","traceAgentPointName":"测试驿站"}}"""),false)!!
        assertTrue(p.signed);assertTrue(p.friend);assertEquals("拼多多",p.sourceName);assertEquals("测试商家",p.sender)
        assertEquals("2026-12-11 17:56:34",p.signedAt);assertEquals(setOf(Channel.ZTO),p.channels)
        assertEquals("测试轨迹",p.latest);assertEquals(setOf("收件"),FilterGroup.KIND.values(p))
    }
    @Test fun ytoAndMergeByDirection(){
        val y=CarrierParser.yto(JSONObject("""{"waybillNo":"TEST-YTO","trackInfoDto":{"opCode":"745","opTime":"2026-12-13 12:14:37"}}"""),false)!!
        val a=Parcel("TEST-YTO",title="测试商品",pickup="A123")
        val s=y.copy(sent=true)
        val merged=ParcelMerger.merge(listOf(a,y,s))
        assertEquals(2,merged.size)
        assertTrue(merged.first().signed);assertEquals("",merged.first().pickup)
        assertEquals(setOf(Channel.TAOBAO,Channel.YTO),merged.first().channels)
        assertTrue(merged.last().sent)
    }
    @Test fun carrierNegativeStatus(){
        val p=CarrierParser.zto(JSONObject("""{"billCode":"TEST-NEG","orderBillStatus":"SIGNED","latestTrace":{"traceTypeDesc":"未签收"}}"""),false)!!
        assertFalse(p.signed)
    }
}
