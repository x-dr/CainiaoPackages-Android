package io.github.xdr.cainiaopackages

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class UpstreamTest {
    private val id="900000001001"
    private fun order(number:String=id,status:String="待收货")=JSONObject()
        .put("orderId",number).put("orderStatusShow",status).put("shopInfo",JSONObject().put("shopName","模拟商店"))
        .put("dataSubmit","2026-01-01 10:00:00")
        .put("orderMsg",JSONObject("""{"wareInfoList":[{"wname":"示例商品","imageurl":"//img.jd.com/test.png"}]}"""))

    private fun page(vararg rows:JSONObject)=JSONObject().put("body",JSONObject().put("orderList",JSONArray(rows.toList())).toString())

    private fun express()=JSONObject().put("packageReceiveData",JSONObject().put("orderInfos",JSONArray().put(
        JSONObject("""{"baseOrderInfo":{"customOrderNo":"JDDEMO0001","busiOrderNo":"900000001001",
            "cusBaseInfo":{"orderStatus":"4"}}}"""))))
    private fun client(mall:suspend (JdOrderCall,JSONObject)->JSONObject)=JdClient(JdExpressClient { _,_->express() },mall)

    @Test fun decodesTextAndNestedMallFields() {
        val raw=order().put("promptInfo",JSONObject("""{"content":"预计%%%送达","variableList":["明天中午"]}"""))
        val item=JdOrders.order(JdOrders.page(page(raw)).single())!!
        assertEquals("jd:$id",item.id)
        assertEquals("示例商品",item.title)
        assertEquals("模拟商店",item.shop)
        assertEquals("https://img.jd.com/test.png",item.image)
        assertEquals("预计明天中午送达",item.eta)
        assertFalse(item.signed)
        assertFalse(JdOrders.virtual(item))
        assertTrue(FilterGroup.TRADE.values(item).isEmpty())
        assertThrows(ApiFailure::class.java){JdOrders.page(JSONObject())}
        assertThrows(ApiFailure::class.java){JdOrders.page(JSONObject("""{"orderList":[1]}"""))}
    }

    @Test fun recognizesCompleteOrdersAndRejectsNegativeStatuses() {
        for(status in listOf("完成","配送完成","已收货","待评价","已签收")) {
            val p=JdOrders.order(order(status=status).put("trackProgress",JSONObject("""{"checkCode":"OLD","content":"取件码 OLD"}""")))!!
            assertTrue(status,p.signed)
            assertEquals(p.createdAt,p.signedAt)
            assertEquals("",p.pickup)
        }
        for(status in listOf("未完成","待收货","待自提","未签收","签收失败","待出库","拒收","部分完成"))
            assertFalse(status,JdOrders.order(order(status=status))!!.signed)
        for(status in listOf("已取消","申请退款","待付款","待成团","售后处理中"))
            assertNull(JdOrders.order(order(status=status)))
        assertTrue(JdOrders.virtual(JdOrders.order(order().put("shopName","保障服务"))!!))
    }

    @Test fun orderNumbersAreNotWaybillsAndPickupNeedsArrival() {
        val raw=order().put("waybillFloor",JSONObject().put("waybillNo",id))
            .put("trackProgress",JSONObject("""{"content":"暂存【示例驿站】","checkCode":"BOX-TEST"}"""))
        val p=JdOrders.order(raw)!!
        assertEquals("",p.mailNo)
        assertTrue(p.arrived)
        assertEquals("BOX-TEST",p.pickup)
        assertEquals("示例驿站",p.station)
        assertEquals("jd:$id",p.orderId)
        val shipping=JdOrders.shipment(JSONObject().put("waybillNo",id),id)
        assertEquals("",shipping.mailNo)
    }

    @Test fun deepOrderHistoryFiltersAddressesAndResolvesChildNumbers() {
        val data=JSONObject("""{"floors":[{"data":{"orderMessageList":[]}},{"data":{"orderMessageList":[
            {"message":"收货地址：示例地址"}]}},{"data":{"orderTrack":{"packageList":[{
            "carrierInfos":[{"waybillNumber":"JDDEMO1234-1-3-"}],"traceStatusFloor":{"promiseTime":"明天"},
            "virtualNumberInfo":{"stationName":"模拟柜","virtualNumber":"TEST123"},
            "orderMessageList":[{"messageList":[{"message":"<b>发货</b>","crateTime":"2026-01-01"},
              {"message":"已到站","crateTime":"2026-01-02"},{"message":"已到站","crateTime":"2026-01-02"},
              {"message":"隐藏","hideStatus":1}]}]}]}}}]}""")
        val result=JdOrders.shipment(JSONObject().put("body",data.toString()),id)
        assertEquals(listOf("已到站","发货"),result.nodes.map{it.text})
        assertEquals("JDDEMO1234",result.mailNo)
        assertEquals("京东快递",result.company)
        assertEquals("明天",result.eta)
        assertEquals("模拟柜",result.station)
        assertEquals("TEST123",result.pickup)
        assertEquals("",result.enrich(JdOrders.order(order(status="完成"))!!).pickup)
    }

    @Test fun joinsExpressAndMallWithoutExtraRequest()=runBlocking {
        val rows=client { call,_->
            assertEquals(JdOrderCall.LIST,call)
            page(order())
        }.sync(emptyList()).rows
        assertEquals(2,rows.size)
        val result=ParcelMerger.merge(rows).single()
        assertEquals("JDDEMO0001",result.mailNo)
        assertEquals("示例商品",result.title)
        assertEquals("京东快递",result.company)
        assertTrue(result.signed)
        assertEquals("jd:$id",result.orderId)
    }

    @Test fun ambiguousBusinessIdsNeverCollapseSiblingParcels() {
        val first=JdExpress.page(express()).single()
        val second=first.copy(parcel=first.parcel.copy(mailNo="JDDEMO0002"))
        val pending=JdRow(JdOrders.order(order())!!,emptySet())
        assertEquals("",JdOrders.link(pending,listOf(first,second)).mailNo)
        val nested=order("900000001002").put("detail",JSONObject().put("logisticsNo","JDDEMO0002-1-2-"))
        val entry=JdRow(JdOrders.order(nested)!!,JdOrders.references(nested))
        assertEquals("JDDEMO0002",JdOrders.link(entry,listOf(first,second)).mailNo)
    }

    @Test fun readsAtMostThirtyMallOrdersWithoutTrackingVirtualProducts()=runBlocking {
        var n=0
        val list=client { call,body->
            assertEquals(JdOrderCall.LIST,call)
            assertEquals((++n).toString(),body.getString("page"))
            assertEquals("10",body.getString("pagesize"))
            page(*(0..9).map{order("80000000$n$it").put("shopName","充值中心")}.toTypedArray())
        }.sync(emptyList())
        assertEquals(3,n)
        assertEquals(30,list.rows.count{it.orderId.isNotEmpty()})
        assertEquals("",list.warning)
    }

    @Test fun limitsLookupsAndPrioritizesActiveOrders()=runBlocking {
        val calls=mutableListOf<String>()
        val items=(0..6).map{order("800000000$it",if(it<2)"完成" else "运输中")}
        val response=client { call,body->
            if(call==JdOrderCall.LIST) page(*items.toTypedArray()) else {
                calls.add(body.getString("orderId"))
                JSONObject().put("waybillNumber","SFDEMO000"+calls.size).put("carrierName","顺丰速运")
            }
        }.sync(emptyList())
        assertEquals((2..6).map{"800000000$it"},calls)
        assertEquals(5,response.rows.count{it.company=="顺丰速运"})
    }

    @Test fun sessionLossAndCancellationPropagateButIndividualFailuresPreserveCache()=runBlocking {
        val old=JdOrders.order(order("900000001005"))!!
        val partial=client { _,_->throw IOException() }.sync(listOf(old))
        assertTrue(partial.warning.isNotBlank())
        assertTrue(old in partial.rows)
        assertTrue(partial.rows.any{it.mailNo=="JDDEMO0001"})
        val fallback=JdClient(JdExpressClient { _,_->throw ApiFailure("模拟故障") }) { _,_->
            page(order().put("waybillNo","SFDEMO9999"))
        }.sync(listOf(JdExpress.page(express()).single().parcel))
        assertEquals(2,fallback.rows.size)
        assertTrue(fallback.warning.isNotBlank())
        for(error in listOf(CarrierSessionRequired(Channel.JD),CancellationException("模拟取消"))) {
            try { client { _,_->throw error }.sync(emptyList());fail("应停止同步") }
            catch(actual:Exception){
                assertEquals(error.javaClass,actual.javaClass)
                assertEquals(error.message,actual.message)
                if (actual is CarrierSessionRequired) assertEquals(Channel.JD,actual.channel)
            }
        }
    }

    @Test fun detailResolvesShippingWhenNoWaybillExists()=runBlocking {
        val result=client { call,body->
            assertEquals(JdOrderCall.TRACK,call)
            assertEquals(id,body.str("orderId"))
            JSONObject("""{"carrierInfos":[{"waybillNo":"SFDEMO4321","carrierName":"顺丰速运"}],
                "orderMessageList":[{"message":"已入库"}],"pickCode":"READY","idPickSiteAddress":"模拟驿站"}""")
        }.detail("","jd:$id",false)
        val enriched=result.shipment!!.enrich(JdOrders.order(order())!!)
        assertEquals("顺丰速运",result.company)
        assertEquals("SFDEMO4321",enriched.mailNo)
        assertEquals("READY",enriched.pickup)
        assertEquals("模拟驿站",enriched.station)
        assertEquals("已入库",result.nodes.single().text)
    }

    @Test fun fallsBackToOrderThenReadsExpressStaff()=runBlocking {
        val jd=JdClient(JdExpressClient { path,_->when(path) {
            "/order/queryExpressTraceGroupPublicNew" -> throw IOException()
            "/order/queryStaffInfoFromTrace" -> JSONObject("""{"data":{"staffName":"模拟员工","phone":"模拟电话"}}""")
            else -> error(path)
        } }) { _,_->JSONObject("""{"traceList":[{"message":"配送中"}]}""") }
        val result=jd.detail("JDDEMO0001","jd:$id",true)
        assertEquals("配送中",result.nodes.single().text)
        val shipment = checkNotNull(result.shipment)
        assertEquals("模拟员工",shipment.courier)
        assertEquals("模拟电话",shipment.phone)
    }

    @Test fun storeRoutingAndWebsiteLoginAreScoped() {
        val active=Channel.entries.toSet()
        assertEquals(listOf(Channel.JD),AccountPolicy.traceChannels("","jd:$id",setOf(Channel.JD),active))
        assertEquals(listOf(Channel.JD),AccountPolicy.traceChannels("OTHER000001","jd:$id",setOf(Channel.JD),active))
        assertTrue(AccountPolicy.traceChannels("","jd:$id",setOf(Channel.PDD),active).isEmpty())
        assertTrue(WebSite.ZTO.allows("https://www.zto.com/"))
        assertFalse(WebSite.ZTO.allows("http://www.zto.com/"))
        assertFalse(WebSite.ZTO.allows("https://zto.com.invalid/"))
        assertFalse(WebSite.ZTO.allows(WebSite.JD.login))
        assertFalse(WebSite.JD.allows(WebSite.ZTO.login))
    }

    @Test fun notificationPreviewIncludesAvailableFieldsOnly() {
        val p=Parcel("DEMO",company="示例",title="商品",pickup="DEMO",station="测试驿站")
        assertEquals("示例 · 商品 · 取件码 DEMO · 测试驿站",ParcelNotifications.description(p))
        assertFalse(ParcelNotifications.description(p.copy(pickup="",station="")).contains("DEMO"))
    }

    @Test fun manualLookupUsesPublicTrackingOnlyForEligibleNumbers() {
        assertEquals(listOf(Channel.YTO,Channel.ZTO),AccountPolicy.manualChannels("YTDEMO1000",emptySet(),emptySet()))
        assertEquals(listOf(Channel.ZTO,Channel.YTO),AccountPolicy.manualChannels("OTHER001",emptySet(),emptySet()))
        val active=setOf(Channel.TAOBAO,Channel.JD,Channel.SF)
        assertEquals(listOf(Channel.JD),AccountPolicy.manualChannels("JDDEMO001",active,active))
        assertEquals(listOf(Channel.SF,Channel.TAOBAO),AccountPolicy.manualChannels("SFDEMO001",active,active))
        assertTrue(AccountPolicy.manualChannels("JDDEMO001",emptySet(),emptySet()).isEmpty())
    }

    @Test fun manualIndexNeverExposesAccountDetailsAcrossLogins() {
        val item=ManualParcel("DEMO001",Trace("示例",nodes=listOf(TraceNode("","旧账号轨迹")),
            shipment=Shipment(pickup="DEMO",station="示例驿站")),123L)
        val a=Snapshot("A",manual=listOf(item),recent=listOf("DEMO001"),notes=mapOf("DEMO001" to "备注"))
        val index=a.manualIndex()
        assertEquals(a,a.restoreManual(index))
        assertTrue(index.notes.isEmpty())
        assertEquals(Trace(),index.manual.single().trace)
        val b=Snapshot("B").restoreManual(index)
        assertEquals(listOf("DEMO001"),b.recent)
        assertEquals("DEMO001",b.manual.single().mailNo)
        assertEquals(Trace(),b.manual.single().trace)
        assertTrue(a.restoreManual(index.copy(manual=emptyList())).manual.isEmpty())
    }

    @Test fun ztoStationDetailAndSignedClearing() {
        val result=CarrierParser.ztoDetail(JSONObject("""{"orderDetailInfo":{"pickAgent":{"pickCode":"TEST",
            "agentName":"示例驿站","agentAddress":"示例路"},"traces":[{"traceDescText":"已入库"}]}}"""))
        val shipping=checkNotNull(result.shipment)
        assertEquals("已入库",result.nodes.single().text)
        val p=shipping.enrich(Parcel("DEMO0001"))
        assertEquals("TEST",p.pickup)
        assertEquals("示例驿站",p.station)
        assertEquals("示例路",p.stationAddress)
        assertEquals("",shipping.enrich(p.copy(status="已签收",statusCode="SIGNED")).pickup)
    }

    @Test fun pddStationResponsesDistinguishEmptyFromMissing() {
        assertTrue(StoreParser.hasStations(JSONObject("""{"data":{"combine_list":[]}}""")))
        assertFalse(StoreParser.hasStations(JSONObject("""{"data":{}}""")))
        assertFalse(StoreParser.hasStations(JSONObject("""{"combine_list":false}""")))
    }

    @Test fun expressOnlyLoginNeverNeedsAnOrderRequest()=runBlocking {
        val client=JdClient(JdExpressClient{ _,_->express() },null)
        client.verify()
        val rows=client.sync(emptyList())
        assertEquals("JDDEMO0001",rows.rows.single().mailNo)
        assertTrue(rows.warning.isEmpty())
    }
}
