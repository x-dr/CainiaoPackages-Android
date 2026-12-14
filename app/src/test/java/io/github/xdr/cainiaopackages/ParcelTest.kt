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
}
