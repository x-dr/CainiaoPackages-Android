package io.github.xdr.cainiaopackages

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class JdExpressTest {
    private fun row(no: String = "JDTEST0001", status: Int = 9) = JSONObject()
        .put("baseOrderInfo",JSONObject().put("customOrderNo",no)
            .put("cusBaseInfo",JSONObject().put("orderStatus",status)
                .put("deliveryEndTime","2026-01-03 12:00:00").put("lastOperateTime","2026-01-02 09:00:00")))
        .put("goodsInfos",JSONArray("""[{"goodsName":"示例商品"}]"""))
        .put("cargoInfos",JSONArray("""[{"imageUrl":"//img10.360buyimg.com/example.png"}]"""))
        .put("consigneeInfo",JSONObject().put("consigneeMobile","示例原值"))
        .put("shipmentInfo",JSONObject("""{"receiveCode":"TEST-R","pickupCode":"TEST-S",
            "planDeliveryTime":"2026-01-03 11:00:00","endStation":{"stationName":"测试自提点",
            "addressInfo":{"address":"测试路"},"staffInfo":{"staffName":"示例配送员","staffTelephone":"示例电话"}}}"""))

    private fun page(rows: List<JSONObject>) = JSONObject().put("packageReceiveData",
        JSONObject().put("orderInfos",JSONArray(rows)))

    private fun trace() = JSONObject("""{"data":{"waybillTraceDtos":[{"waybillTraceList":[
        {"operateTime":"2026-01-01","descr":"已揽收"},
        {"operateTime":"2026-01-03","descr":"隐藏节点","hideStatus":1}]},
        {"waybillTraceList":[{"operateTime":"2026-01-02","descr":"已到达"},
        {"operateTime":"2026-01-02","descr":"已到达"}]}]}}""")

    @Test fun onlyReceiverPickupCodeIsUsed() {
        val raw=row()
        val p=JdExpress.parcel(raw)!!
        assertEquals("京东快递",p.company)
        assertEquals("示例商品",p.title)
        assertEquals("TEST-R",p.pickup)
        assertTrue(p.arrived)
        assertEquals("",p.eta)
        assertEquals("测试自提点",p.station)
        assertEquals("测试路",p.stationAddress)
        assertEquals("示例配送员",p.courier)
        assertEquals("示例电话",p.courierPhone)
        assertEquals("示例原值",p.phone)
        assertEquals("https://img10.360buyimg.com/example.png",p.image)
        val shipment=raw.getJSONObject("shipmentInfo")
        shipment.remove("receiveCode")
        assertEquals("",JdExpress.parcel(raw)!!.pickup)
        shipment.put("extendProps",JSONObject().put("waitSelfMessage","取件码：TEST-F"))
        assertEquals("TEST-F",JdExpress.parcel(raw)!!.pickup)
    }

    @Test fun differentExpressStagesDoNotExposeStaleCodes() {
        val delivering=JdExpress.parcel(row(status=3))!!
        assertTrue(delivering.delivering)
        assertEquals("2026-01-03 11:00:00",delivering.eta)
        assertEquals("",delivering.pickup)
        val done=JdExpress.parcel(row(status=4))!!
        assertTrue(done.signed)
        assertEquals("2026-01-03 12:00:00",done.signedAt)
        assertEquals("",done.pickup)
        assertFalse(JdExpress.parcel(row(status=5))!!.signed)
        val negative=row(status=4)
        negative.getJSONObject("baseOrderInfo").getJSONObject("cusBaseInfo").put("orderStatusName","未签收")
        assertFalse(JdExpress.parcel(negative)!!.signed)
        assertTrue(FilterGroup.TRADE.values(done.copy(trade="TRADE_FINISHED")).isEmpty())
    }

    @Test fun mergesWithCainiaoWithoutLosingSourceOrDirection() {
        val cainiao=ParcelParser.parse(JSONObject("""{"mailNo":"jdtest0001","partnerName":"京东快递",
            "pkgSource":"TMALL","packageItem":[{"itemTitle":"天猫示例商品"}]}"""))!!
        val jd=JdExpress.parcel(row())!!
        val merged=ParcelMerger.merge(listOf(cainiao,jd,cainiao.copy(sent=true)))
        assertEquals(2,merged.size)
        val item=merged.first()
        assertEquals(setOf(Channel.TAOBAO,Channel.JD),item.channels)
        assertEquals("天猫示例商品",item.title)
        assertEquals("TEST-R",item.pickup)
        assertEquals(1,ParcelList(Snapshot("test",merged),"",emptyMap(),Channel.JD,false).count(Tab.READY))
    }

    @Test fun jdLoginAndTraceRoutingStayScoped() {
        assertEquals(WebSite.JD,WebSite.forChannel(Channel.JD))
        assertTrue(WebSite.JD.allows(WebSite.JD.login))
        assertFalse(WebSite.JD.allows("https://jd.com.example.org/"))
        assertFalse(WebSite.JD.allows(WebSite.SF.login))
        assertTrue(AccountPolicy.expired(Channel.JD,200,"3",true))
        assertTrue(AccountPolicy.expired(Channel.JD,401,"",true))
        assertFalse(AccountPolicy.expired(Channel.JD,200,"3",false))
        val active=Channel.entries.toSet()
        assertEquals(listOf(Channel.JD),AccountPolicy.traceChannels("JDTEST0001","",emptySet(),active))
        assertEquals(listOf(Channel.JD,Channel.TAOBAO),
            AccountPolicy.traceChannels("JDTEST0001","",setOf(Channel.TAOBAO),active))
        assertTrue(AccountPolicy.traceChannels("JDTEST0001","",setOf(Channel.JD),active-Channel.JD).isEmpty())
        assertFalse(Channel.JD in AccountPolicy.traceChannels("SFTEST0001","",emptySet(),active))
    }

    @Test fun jdLoginEntryAndActionRewriteAvoidWebViewBlock() {
        assertTrue(WebSite.JD.login.startsWith("https://plogin.m.jd.com/login/login?"))
        assertTrue(WebSite.JD.login.contains("appid=300"))
        assertTrue(WebSite.JD.login.contains("returnurl=https%3A%2F%2Ftrade.m.jd.com%2Forder%2Forderlist_jdm.shtml"))
        assertTrue(WebSite.JD.allows(WebSite.JD.login))
        assertNull(WebSite.JD.rewriteLoginNavigation(WebSite.JD.login))

        val action = "https://plogin.m.jd.com/user/login.action?appid=300&returnurl=https%3A%2F%2Ftrade.m.jd.com%2Forder%2Forderlist_jdm.shtml"
        val rewritten = WebSite.JD.rewriteLoginNavigation(action)
        assertEquals(
            "https://plogin.m.jd.com/login/login?appid=300&returnurl=https%3A%2F%2Ftrade.m.jd.com%2Forder%2Forderlist_jdm.shtml",
            rewritten
        )
        assertTrue(WebSite.JD.allows(rewritten!!))
        assertNull(WebSite.JD.rewriteLoginNavigation(rewritten))

        assertEquals(
            "https://plogin.m.jd.com/login/login?appid=300",
            WebSite.JD.rewriteLoginNavigation("https://passport.m.jd.com/user/login.action?appid=300")
        )
        assertNull(WebSite.JD.rewriteLoginNavigation("https://trade.m.jd.com/order/orderlist_jdm.shtml"))
        assertNull(WebSite.JD.rewriteLoginNavigation("http://plogin.m.jd.com/user/login.action?appid=300"))
        assertNull(WebSite.JD.rewriteLoginNavigation("https://plogin.m.jd.com.example.org/user/login.action?appid=300"))
        assertNull(WebSite.SF.rewriteLoginNavigation(action))

        assertFalse(MOBILE_BROWSER_UA.contains("; wv"))
        assertFalse(MOBILE_BROWSER_UA.contains("Version/4.0"))
    }

    @Test fun expiredJdManualLookupDoesNotFallBackToOtherAccounts() {
        val others = setOf(Channel.TAOBAO,Channel.YTO,Channel.ZTO)
        val failure = assertThrows(CarrierSessionRequired::class.java) {
            AccountPolicy.traceChannels("JDTEST0001-1-2-","",emptySet(),others,others+Channel.JD)
        }
        assertEquals(Channel.JD,failure.channel)
        assertEquals(listOf(Channel.TAOBAO),AccountPolicy.traceChannels("JDTEST0001","",emptySet(),others))
        assertTrue(AccountPolicy.traceChannels("JDTEST0001","",emptySet(),others-Channel.TAOBAO).isEmpty())
        assertEquals(listOf(Channel.TAOBAO),AccountPolicy.traceChannels("JDTEST0001","",
            setOf(Channel.JD,Channel.TAOBAO),others,others+Channel.JD))
    }

    @Test fun verifiesListBeforeConnectingAndRejectsMalformedResponse() = runBlocking {
        val client=JdExpressClient { path,body ->
            assertEquals("/order/searchOrderNew",path)
            assertEquals(1,body.getJSONObject(0).getJSONObject("pageInfo").getInt("pageNum"))
            page(emptyList())
        }
        client.verify()
        assertTrue(client.parcels().isEmpty())
        for (invalid in listOf(JSONObject(),page(listOf(JSONObject())))) {
            assertThrows(ApiFailure::class.java) { JdExpress.page(invalid) }
        }
    }

    @Test fun threePagesAtMostAndOnlyIncomingParcels() = runBlocking {
        var calls=0
        val items=JdExpressClient { path,payload ->
            assertEquals("/order/searchOrderNew",path)
            val body=payload.getJSONObject(0)
            assertEquals("[1]",body.getJSONObject("baseCondition").getJSONArray("searchTypeList").toString())
            val info=body.getJSONObject("pageInfo")
            assertEquals(20,info.getInt("pageSize"))
            assertEquals(++calls,info.getInt("pageNum"))
            page((1..20).map { row("JDTEST"+calls+"X"+it,4) })
        }.parcels()
        assertEquals(3,calls)
        assertEquals(60,items.size)
        assertTrue(items.all { !it.sent && it.signed })
    }

    @Test fun repeatedPageIsNotAcceptedAsComplete() {
        val response=page((1..20).map { row("JDTEST000"+it,4) })
        assertThrows(ApiFailure::class.java) { runBlocking { JdExpressClient { _,_ -> response }.parcels() } }
    }

    @Test fun lookupUsesParentWaybillAndSkipsHiddenNodes() = runBlocking {
        val item=JdExpress.parcel(row("JDTEST0001-1-2-"))!!
        assertEquals("JDTEST0001-1-2-",item.mailNo)
        val result=JdExpressClient { path,payload ->
            assertEquals("/order/queryExpressTraceGroupPublicNew",path)
            assertEquals("JDTEST0001",payload.getJSONObject(0).getString("waybillCode"))
            trace()
        }.trace(item.mailNo)
        assertEquals(listOf("已到达","已揽收"),result.nodes.map { it.text })
        assertNull(JdExpress.traceNumber("JDTEST0001/other"))
    }

    @Test fun supplementalTraceFailureKeepsListButPropagatesSessionLossAndCancellation() = runBlocking {
        fun client(error: Exception) = JdExpressClient { path,_ ->
            if (path=="/order/searchOrderNew") page(listOf(row())) else throw error
        }
        assertEquals("TEST-R",client(IOException()).parcels().single().pickup)
        for (failure in listOf(CarrierSessionRequired(Channel.JD),CancellationException())) {
            try {
                client(failure).parcels()
                fail("应停止查询")
            } catch (actual: Exception) {
                assertSame(failure,actual)
            }
        }
    }

    @Test fun syncAddsLatestVisibleEvent() = runBlocking {
        val result=JdExpressClient { path,_ ->
            if (path=="/order/searchOrderNew") page(listOf(row())) else trace()
        }.parcels().single()
        assertEquals("已到达",result.latest)
        assertEquals("2026-01-02",result.updated)
    }
}
