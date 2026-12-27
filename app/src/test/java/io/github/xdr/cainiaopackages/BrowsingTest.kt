package io.github.xdr.cainiaopackages

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BrowsingTest {
    private val ready = Parcel("A",station="测试站",pickup="T-100",channels=setOf(Channel.TAOBAO,Channel.ZTO))
    private val delivery = Parcel("B",status="正在派件",relation="1",channels=setOf(Channel.ZTO))
    private val signed = Parcel("C",status="已完成",updated="2026-01-01",relation="1")
    private val sent = Parcel("A",sent=true,channels=setOf(Channel.ZTO))
    private val transit = Parcel("E",status="待派送")
    private val snapshot = Snapshot("demo",parcels=listOf(ready,delivery,signed,sent,transit),
        notes=mapOf("B" to "测试备注"),manual=listOf(ManualParcel("M",Trace(),1)))

    @Test fun categoriesSeparateDirectionsAndStatus() {
        val list=ParcelList(snapshot,"",emptyMap(),null,true)
        assertEquals(listOf("测试站","派送中","运输中"),list.groups(Tab.ACTIVE).map { it.first })
        assertEquals(3,list.count(Tab.ACTIVE))
        assertEquals(5,list.count(Tab.ALL))
        assertEquals(2,list.count(Tab.TRANSIT))
        assertEquals(1,list.count(Tab.SIGNED))
        assertEquals(1,list.count(Tab.SENT))
        assertEquals(listOf("B","C"),list.groups(Tab.FRIEND).single().second.map { it.mailNo })
        assertEquals(1,list.count(Tab.MANUAL))
        assertFalse(transit.delivering)
        assertFalse(ready.copy(statusCode="DELIVERING").delivering)
        assertTrue(delivery.delivering)
        assertEquals(setOf("派送中"),FilterGroup.LOGISTICS.values(delivery))
    }

    @Test fun independentChannelAndFilterCounts() {
        val list=ParcelList(snapshot,"",emptyMap(),Channel.TAOBAO,false)
        assertEquals(2,list.count(Tab.ACTIVE))
        assertEquals(3,list.count(Tab.ALL))
        assertEquals(mapOf(null to 3,Channel.TAOBAO to 2,Channel.ZTO to 2),list.channelCounts(Tab.ACTIVE))
        assertEquals(mapOf(null to 1,Channel.TAOBAO to 1,Channel.ZTO to 1),list.channelCounts(Tab.READY))
        val filters=mapOf(FilterGroup.KIND to setOf("寄件"))
        val filtered=ParcelList(snapshot,"",filters,Channel.ZTO,false)
        assertEquals(1,filtered.count(Tab.ALL))
        assertEquals(1,filtered.count(Tab.MANUAL))
        assertEquals(1,ParcelList(snapshot,"  备注 ",emptyMap(),null,false).count(Tab.ALL))
    }

    @Test fun signedOrderingAndArchiveVisibility() {
        val newer = signed.copy(mailNo="F",signedAt="2026-01-02")
        val list = ParcelList(snapshot.copy(parcels=listOf(newer,signed)),"",emptyMap(),null,false)
        assertEquals(listOf(newer,signed),list.groups(Tab.SIGNED).single().second)
        val hidden=ParcelList(snapshot.copy(archived=setOf("c","a")),"",emptyMap(),null,false)
        assertEquals(0,hidden.count(Tab.SIGNED))
        assertEquals(1,hidden.count(Tab.READY))
        for (description in listOf("未完成","待完成","部分完成","待收货","未送达","等待收货"))
            assertFalse(Parcel("T",status=description,statusCode="SIGNED").signed)
        assertTrue(FilterGroup.TRADE.values(signed.copy(source="TMALL")).isEmpty())
    }

    @Test fun senderClassificationAndYtoPickup() {
        val sender=ParcelParser.parse(JSONObject("""{"mailNo":"TEST-SEND","pkgSource":"GENERAL_SENDER"}"""))!!
        assertTrue(sender.sent)
        val yto=CarrierParser.yto(JSONObject("""{"mailNo":"TEST-YTO","trackInfoDto":{"opCode":751,
            "description":"请凭【AB-102】到【示例快递柜】取件"}}"""),false)!!
        assertEquals("AB-102",yto.pickup)
        assertEquals("示例快递柜",yto.station)
    }

    @Test fun distinctOrderKeysAndNotifications() {
        val order=Parcel("",orderId="pdd:T1",pickup="T-102")
        val other=order.copy(orderId="pdd:T2")
        assertEquals(listOf(other),AccountPolicy.arrivals(listOf(order),listOf(order,other,sent)))
        assertTrue(AccountPolicy.arrivals(listOf(order),listOf(order.copy(mailNo="TEST"))).isEmpty())
        assertEquals(1,AccountPolicy.arrivals(listOf(order),listOf(order.copy(pickup="T-103"))).size)
        assertTrue(AccountPolicy.arrivals(listOf(ready),listOf(ready.copy(status="已签收"),ready.copy(sent=true))).isEmpty())
        assertTrue(AccountPolicy.archived(listOf(""),listOf(order.copy(status="已完成"))).isEmpty())
    }

    @Test fun traceRoutingRespectsLoggedInAccounts() {
        val active=Channel.entries.toSet()
        assertEquals(listOf(Channel.SF,Channel.TAOBAO,Channel.YTO,Channel.ZTO),AccountPolicy.traceChannels("SFTEST001","",emptySet(),active))
        assertEquals(listOf(Channel.MI),AccountPolicy.traceChannels("","mi:order",setOf(Channel.MI),active))
        assertTrue(AccountPolicy.traceChannels("","fc:locker",setOf(Channel.FC),active).isEmpty())
        assertEquals(listOf(Channel.YTO),AccountPolicy.traceChannels("TEST","",setOf(Channel.YTO),active))
        assertEquals(listOf(Channel.TAOBAO),AccountPolicy.traceChannels("SFTEST001","",emptySet(),setOf(Channel.TAOBAO)))
    }

    @Test fun metadataEditsSurviveRefreshWithoutCrossingAccounts() {
        val edits=Snapshot("demo",notes=mapOf("B" to "更新备注"),archived=setOf("C"),recent=listOf("TEST"))
        val updated=snapshot.applyMetadata(edits)
        assertEquals(snapshot.parcels,updated.parcels)
        assertEquals(edits.notes,updated.notes)
        assertEquals(edits.archived,updated.archived)
        assertEquals(edits.recent,updated.recent)
        assertTrue(updated.manual.isEmpty())
        assertEquals(snapshot,snapshot.applyMetadata(edits.copy(account="other")))
    }

    @Test fun overlappingSyncSharesWorkAndProgress() = runBlocking {
        withTimeout(5000) {
            val coordinator=RefreshCoordinator()
            val request=RefreshRequest(mapOf(Channel.SF to "demo"),null,false)
            val finish=CompletableDeferred<Unit>()
            val progress=CompletableDeferred<Snapshot>()
            val worker=async(start=CoroutineStart.UNDISPATCHED) {
                coordinator.run(request,{}) { emit -> emit(snapshot); finish.await();snapshot }
            }
            val foreground=async(start=CoroutineStart.UNDISPATCHED) {
                coordinator.run(request.copy(only=Channel.SF),{ progress.complete(it) }) { error("重复同步") }
            }
            assertEquals(snapshot,progress.await())
            finish.complete(Unit)
            assertEquals(worker.await(),foreground.await())
            assertFalse(request.covers(request.copy(full=true)))
            assertFalse(request.covers(request.copy(accounts=mapOf(Channel.SF to "different"))))
            assertFalse(request.copy(only=Channel.SF).covers(request))
        }
    }

    @Test fun workerCancellationLetsForegroundFinish() = runBlocking {
        withTimeout(5000) {
            val coordinator=RefreshCoordinator()
            val request=RefreshRequest(mapOf(Channel.ZTO to "demo"),null,false)
            val worker=async(start=CoroutineStart.UNDISPATCHED) {
                coordinator.run(request,{}) { awaitCancellation() }
            }
            val foreground=async(start=CoroutineStart.UNDISPATCHED) {
                coordinator.run(request,{}) { snapshot }
            }
            worker.cancelAndJoin()
            assertEquals(snapshot,foreground.await())
        }
    }
}
