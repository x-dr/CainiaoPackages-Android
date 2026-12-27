package io.github.xdr.cainiaopackages

import android.content.Context
import android.webkit.CookieManager
import android.util.AtomicFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.coroutines.resume

@Serializable
data class Snapshot(val account:String,val parcels:List<Parcel> = emptyList(),
    val manual:List<ManualParcel> = emptyList(),val archived:Set<String> = emptySet(),
    val updated:Long=0,val fullAt:Long=0,val notes:Map<String,String> = emptyMap(),val recent:List<String> = emptyList(),
    @Transient val warnings:List<String> = emptyList(),
    @Transient val lastSync:Map<Channel,Long> = emptyMap(),
    @Transient val pending:Set<Channel> = emptySet()) {
    internal fun applyMetadata(meta:Snapshot?):Snapshot {
        if(meta==null || meta.account!=account) return this
        return copy(manual=meta.manual,archived=meta.archived,notes=meta.notes,recent=meta.recent)
    }
    // The user-entered list belongs to this installation. Never carry private trace data
    // (addresses, pickup codes or courier details) into a different account combination.
    internal fun manualIndex() = Snapshot("local-manual",manual=manual.map{it.copy(trace=Trace())},recent=recent)
    internal fun restoreManual(index: Snapshot?): Snapshot {
        if(index?.account!="local-manual") return this
        val details=manual.associateBy { AccountPolicy.normalized(it.mailNo) }
        return copy(manual=index.manual.map{ entry ->
            details[AccountPolicy.normalized(entry.mailNo)]?.takeIf{it.updated==entry.updated} ?: entry.copy(trace=Trace())
        },recent=index.recent)
    }
}

object ParcelRepository {
    private val gate=Mutex()
    private val syncGate=Mutex()
    private val coordinator=RefreshCoordinator()
    private val json=Json{ignoreUnknownKeys=true}
    private fun legacy(c:Context)=AtomicFile(File(c.noBackupFilesDir,"packages.json"))
    private fun rawFile(c:Context,ch:Channel)=AtomicFile(File(c.noBackupFilesDir,"packages-"+ch.name+".json"))
    private fun metaFile(c:Context)=AtomicFile(File(c.noBackupFilesDir,"packages-meta.json"))
    private fun manualFile(c:Context)=AtomicFile(File(c.noBackupFilesDir,"manual-index.json"))
    fun accounts(c:Context):Map<Channel,String> = buildMap{
        MtopClient.accountKey()?.let{put(Channel.TAOBAO,it)}
        for(ch in listOf(Channel.ZTO,Channel.YTO,Channel.FC,Channel.PDD))CarrierCredentials.load(c,ch)?.id?.let{put(ch,it)}
        for(site in WebSite.entries) WebAccounts.id(c,site.channel)?.let{put(site.channel,it)}
    }
    fun hasAccounts(c:Context)=accounts(c).isNotEmpty()
    private fun scope(keys:Map<Channel,String>)=keys.entries.sortedBy{it.key.name}.joinToString("|"){it.key.name+":"+it.value}
    private fun read(file:AtomicFile):Snapshot?=runCatching{json.decodeFromString<Snapshot>(file.readFully().decodeToString())}.getOrNull()
    private fun save(file:AtomicFile,s:Snapshot){
        val out=file.startWrite()
        try{out.write(json.encodeToString(Snapshot.serializer(),s).encodeToByteArray());file.finishWrite(out)}
        catch(t:Throwable){file.failWrite(out);throw t}
    }
    private fun raw(c:Context,ch:Channel,key:String):Snapshot? =
        read(rawFile(c,ch))?.takeIf{it.account==key} ?:
        if(ch==Channel.TAOBAO)read(legacy(c))?.takeIf{it.account==key} else null
    private fun sources(c:Context,keys:Map<Channel,String>) = Channel.entries.mapNotNull { ch ->
        keys[ch]?.let { raw(c,ch,it) }?.let { ch to it }
    }.toMap().toMutableMap()
    private fun aggregate(c:Context,keys:Map<Channel,String>,sources:Map<Channel,Snapshot> = sources(c,keys)):Snapshot?{
        val key=scope(keys)
        val raw=Channel.entries.mapNotNull { sources[it] }
        val merged=Snapshot(key,ParcelMerger.merge(raw.flatMap{it.parcels}),updated=raw.maxOfOrNull{it.updated}?:0,
            lastSync=sources.mapValues { it.value.updated })
        return withMetadata(c,keys,merged)
    }
    private fun withMetadata(c:Context,keys:Map<Channel,String>,list:Snapshot):Snapshot {
        val meta=read(metaFile(c))?.takeIf{it.account==list.account}
            ?:if(keys.size==1&&keys.containsKey(Channel.TAOBAO)) {
                read(legacy(c))?.takeIf{it.account==keys[Channel.TAOBAO]}?.copy(account=list.account)
            } else null
        return list.applyMetadata(meta).restoreManual(read(manualFile(c)))
    }
    suspend fun cached(c:Context):Snapshot?=gate.withLock { aggregate(c,accounts(c)) }
    fun states(c:Context):Map<Channel,AccountState>{
        val keys=accounts(c)
        return Channel.entries.associateWith{ch->
            if(ch!=Channel.TAOBAO&&File(c.noBackupFilesDir,"credential-"+ch.name).exists()&&keys[ch]==null)AccountState.FAILED
            else SessionLedger.state(c,ch,keys[ch])
        }
    }
    fun canSync(c:Context)=accounts(c).any{(ch,id)->SessionLedger.state(c,ch,id)!=AccountState.EXPIRED}
    private suspend fun web(c:Context,ch:Channel,id:String):WebParcelClient {
        val site = checkNotNull(WebSite.forChannel(ch))
        if (ch == Channel.PDD && WebAccounts.id(c, ch) != id) {
            val (cred, cookies) = CarrierCredentials.readPddCookies(c) ?: throw CarrierSessionRequired(ch)
            if (cred.id != id || SessionLedger.state(c, ch, id) == AccountState.EXPIRED) throw CarrierSessionRequired(ch)
            val source = StoredCookieSource(site, cookies) { updated ->
                CarrierCredentials.updatePddCookies(c, cred, updated)
            }
            return WebParcelClient(site, source, false) {
                CarrierCredentials.load(c, ch)?.id == id && SessionLedger.state(c, ch, id) != AccountState.EXPIRED
            }
        }
        return WebParcelClient(site,WebAccounts.cookies(id),ch==Channel.JD && WebAccounts.hasOrders(c,id)) {
            WebAccounts.id(c,ch)==id && SessionLedger.state(c,ch,id)!=AccountState.EXPIRED
        }
    }

    private suspend fun carrier(c: Context,ch: Channel,id: String): CarrierClient {
        if (ch!=Channel.ZTO || WebAccounts.id(c,ch)!=id) return CarrierClient(c,ch)
        return CarrierClient(c,ch,WebAccounts.cookies(id),id)
    }

    private data class Result(val channel:Channel,val id:String,val fresh:List<Parcel>?,val full:Boolean,val error:Exception?,
                              val warning:String="")
    private suspend fun fetch(c:Context,ch:Channel,id:String,old:Snapshot?,force:Boolean):Result {
        val days=if(ch==Channel.ZTO)AccountPolicy.window(old?.parcels,old?.fullAt?:0,System.currentTimeMillis(),force) else 180
        return try {
            var warning = ""
            val fresh=withTimeoutOrNull(90_000L) {
                when(ch) {
                    Channel.TAOBAO -> MtopClient.packages(c)
                    Channel.JD -> web(c,ch,id).jd.sync(old?.parcels.orEmpty()).let { warning=it.warning;it.rows }
                    Channel.ZTO,Channel.YTO -> carrier(c,ch,id).parcels(days)
                    Channel.FC -> LockerClient(c).parcels()
                    else -> web(c,ch,id).parcels()
                }
            } ?: throw ApiFailure("渠道同步超时")
            Result(ch,id,fresh,days==180,null,warning)
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) { Result(ch,id,null,false,e) }
    }

    suspend fun refresh(c:Context,only:Channel?=null,forceFull:Boolean=false,onProgress:suspend(Snapshot)->Unit={}):Snapshot =
        withContext(Dispatchers.IO) {
            val keys = accounts(c)
            if(keys.isEmpty()) throw SessionRequired()
            val request = RefreshRequest(keys,only,forceFull)
            coordinator.run(request,onProgress) { emit ->
                syncGate.withLock { synchronize(c,request,emit) }
            }
        }

    private suspend fun synchronize(c:Context,request:RefreshRequest,emit:(Snapshot)->Unit):Snapshot = coroutineScope {
        val keys = request.accounts
        if(accounts(c)!=keys) throw SessionRequired()
        val sources = gate.withLock { sources(c,keys) }
        var current = gate.withLock { aggregate(c,keys,sources) } ?: throw SessionRequired()
        val pending = keys.filter { (ch,id) ->
            (request.only==null || ch==request.only) && SessionLedger.state(c,ch,id)!=AccountState.EXPIRED
        }.keys.toMutableSet()
        val warnings = mutableListOf<String>()
        emit(current.copy(pending=pending.toSet()))
        val results = kotlinx.coroutines.channels.Channel<Result>(pending.size)
        for(ch in pending) {
            val previous = sources[ch]
            launch { results.send(fetch(c,ch,keys.getValue(ch),previous,request.full)) }
        }
        repeat(pending.size) {
            val result = results.receive()
            val ch = result.channel
            val id = result.id
            pending.remove(ch)
            gate.withLock {
                if(accounts(c)!=keys) throw SessionRequired()
                if(result.fresh!=null) {
                    val old = sources[ch]
                    val now = System.currentTimeMillis()
                    val merged = AccountPolicy.merge(old?.parcels.orEmpty(),result.fresh,result.full)
                    val next = Snapshot(id,parcels=merged,updated=now,fullAt=if(result.full) now else old?.fullAt?:0)
                    save(rawFile(c,ch),next)
                    sources[ch] = next
                    if(result.warning.isNotBlank()) warnings.add(result.warning)
                    SessionLedger.record(c,ch,id,if(result.warning.isBlank()) AccountState.VERIFIED else AccountState.PARTIAL)
                    val after = aggregate(c,keys,sources) ?: throw SessionRequired()
                    if(old!=null) ParcelNotifications.notifyArrivals(c,current.parcels,after.parcels)
                    current = after
                } else {
                    // Edits to notes, manual records and archives can finish while a channel is pending.
                    current = withMetadata(c,keys,current)
                    val expired = result.error is CarrierSessionRequired || result.error is SessionRequired
                    SessionLedger.record(c,ch,id,if(expired) AccountState.EXPIRED else AccountState.FAILED)
                    if(!expired) warnings.add(ch.label+"："+(if(result.error is ApiFailure) result.error.message.orEmpty() else "同步失败，请检查网络后重试"))
                }
                current = current.copy(warnings=warnings.toList(),pending=pending.toSet())
                emit(current)
            }
        }
        results.close()
        current
    }

    private data class TraceEntry(val trace:Trace,val time:Long)
    private val traces=object:LinkedHashMap<String,TraceEntry>(128,0.75f,true){
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,TraceEntry>?)=size>100
    }
    suspend fun trace(c:Context,no:String,preferred:Set<Channel> = emptySet(),force:Boolean=false,
                      orderId:String=""):Trace = withContext(Dispatchers.IO) {
        val keys=accounts(c)
        val active=keys.filter { (ch,id) -> SessionLedger.state(c,ch,id)!=AccountState.EXPIRED }.keys
        val number=AccountPolicy.normalized(no)
        val manual=preferred.isEmpty() && orderId.isEmpty()
        val baseChannels=if(manual) AccountPolicy.manualChannels(number,active,keys.keys)
            else AccountPolicy.traceChannels(number,orderId,preferred,active,keys.keys)
        val publicDetailYto = !manual && Channel.YTO !in baseChannels && AccountPolicy.allowPublicYtoDetail(number, preferred, active)
        val channels = if (publicDetailYto) baseChannels + Channel.YTO else baseChannels
        if(channels.isEmpty()) {
            if(Channel.JD in preferred && Channel.JD !in active) throw CarrierSessionRequired(Channel.JD)
            if(active.isEmpty()) throw SessionRequired()
            return@withContext Trace()
        }
        var last:Exception?=null
        var fallback:Trace?=null
        val queue = java.util.ArrayDeque(channels)
        while(queue.isNotEmpty()) {
            val ch=queue.removeFirst()
            val lookup=if(ch==Channel.SF && number.isEmpty()) fallback?.shipment?.mailNo.orEmpty() else number
            val public=(manual && (ch==Channel.ZTO || ch==Channel.YTO)) || (publicDetailYto && ch==Channel.YTO)
            val id=if(public) "public" else keys.getValue(ch)
            val key=ch.name+":"+id+":"+lookup+":"+orderId+":"+(Channel.JD in preferred)
            try {
                val cached=if(force) null else synchronized(traces) {
                    traces[key]?.takeIf { System.currentTimeMillis()-it.time in 0L until 300000L }?.trace
                }
                val result=cached ?: when(ch) {
                    Channel.TAOBAO -> MtopClient.trace(c,number)
                    Channel.ZTO,Channel.YTO -> if(public) CarrierClient(c,ch).trace(number,publicOnly=true)
                        else carrier(c,ch,id).trace(number)
                    Channel.JD -> web(c,ch,id).jd.detail(number,orderId,Channel.JD in preferred)
                    Channel.SF -> web(c,ch,id).sfTrace(lookup)
                    Channel.PDD,Channel.MI,Channel.HW -> {
                        val shipment=web(c,ch,id).shipment(orderId)
                        Trace(shipment.company,nodes=shipment.nodes,shipment=shipment.copy(nodes=emptyList()))
                    }
                    Channel.FC -> continue
                }
                if(accounts(c)!=keys) throw SessionRequired()
                if(cached==null && (result.nodes.isNotEmpty() || result.detail!=null || result.shipment!=null))
                    synchronized(traces){traces[key]=TraceEntry(result,System.currentTimeMillis())}
                if(result.nodes.isNotEmpty()) {
                    var finalDetail = result.detail ?: fallback?.detail
                    val resolved = result.shipment?.mailNo.orEmpty()
                    if (ch == Channel.JD && finalDetail == null && Channel.SF in active &&
                        resolved.startsWith("SF") && waybillPattern.matches(resolved)) {
                        finalDetail = try { web(c, Channel.SF, keys.getValue(Channel.SF)).sfDetailOnly(resolved) }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { null }
                    }
                    return@withContext result.copy(detail=finalDetail,
                        shipment=result.shipment ?: fallback?.shipment)
                }
                val resolved=result.shipment?.mailNo.orEmpty()
                if (ch==Channel.JD && number.isEmpty() && Channel.SF in active && resolved.startsWith("SF") &&
                    waybillPattern.matches(resolved) && Channel.SF !in channels) queue.addFirst(Channel.SF)
                if(fallback==null || result.detail!=null || result.shipment!=null) fallback=result.copy(
                    detail=result.detail ?: fallback?.detail,shipment=result.shipment ?: fallback?.shipment)
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                if(accounts(c)!=keys) throw SessionRequired()
                if(!public && (e is CarrierSessionRequired || e is SessionRequired)) SessionLedger.record(c,ch,id,AccountState.EXPIRED)
                last=e
            }
        }
        fallback ?: throw(last ?: ApiFailure("暂无物流轨迹"))
    }

    private fun saveMeta(c:Context,s:Snapshot) {
        save(metaFile(c),s.copy(parcels=emptyList()))
        save(manualFile(c),s.manualIndex())
    }
    internal fun mergeManualMetadata(fetched: Trace, known: Parcel?, previous: Trace?): Trace =
        fetched.copy(
            company = first(fetched.company, known?.company.orEmpty(), previous?.company.orEmpty()),
            status = first(fetched.status, known?.label.orEmpty(), previous?.status.orEmpty()),
            detail = fetched.detail ?: previous?.detail
        )
    suspend fun manual(c:Context,no:String):Pair<Snapshot,Trace> = withContext(Dispatchers.IO) {
        val keys=accounts(c)
        val fetched=trace(c,no,force=true)
        gate.withLock {
            if(accounts(c)!=keys) throw SessionRequired()
            val old=aggregate(c,keys) ?: throw SessionRequired()
            val known=old.parcels.firstOrNull{it.mailNo.equals(no,true)}
            val last=old.manual.firstOrNull{it.mailNo.equals(no,true)}?.trace
            val trace=mergeManualMetadata(fetched, known, last)
            val manual=if(trace.nodes.isEmpty()) old.manual else
                listOf(ManualParcel(no,trace,System.currentTimeMillis()))+old.manual.filterNot { it.mailNo.equals(no,true) }
            val updated=old.copy(manual=manual,recent=AccountPolicy.numbers(listOf(no)+old.recent).take(10))
            saveMeta(c,updated)
            updated to trace
        }
    }

    suspend fun refreshManual(c:Context):Snapshot = withContext(Dispatchers.IO) {
        val old=cached(c) ?: throw SessionRequired()
        val refreshed=mutableMapOf<String,ManualParcel>()
        val completed=withTimeoutOrNull(90_000L) {
            for(item in old.manual) {
                if(scope(accounts(c))!=old.account) throw SessionRequired()
                try {
                    val value=trace(c,item.mailNo,force=true)
                    if(value.nodes.isNotEmpty()) {
                        val known=old.parcels.firstOrNull{it.mailNo.equals(item.mailNo,true)}
                        refreshed[item.mailNo]=item.copy(trace=mergeManualMetadata(value,known,item.trace),updated=System.currentTimeMillis())
                    }
                } catch(e:CancellationException) { throw e }
                catch(_:Exception) { /* Retain the last known trace on partial failure. */ }
            }
            true
        }
        val result=update(c) { snapshot ->
            if(snapshot.account!=old.account) throw SessionRequired()
            snapshot.copy(manual=snapshot.manual.map { refreshed[it.mailNo] ?: it })
        } ?: throw SessionRequired()
        if(completed==true && refreshed.size==old.manual.size) result
        else result.copy(warnings=listOf("部分运单未能更新，已保留原轨迹"))
    }
    suspend fun update(c:Context,transform:(Snapshot)->Snapshot):Snapshot?=gate.withLock{
        withContext(Dispatchers.IO){
            val keys=accounts(c)
            val old=aggregate(c,keys)?:return@withContext null
            val next=transform(old)
            if(next.account!=old.account || accounts(c)!=keys) return@withContext null
            saveMeta(c,next)
            next
        }
    }
    suspend fun logout(c:Context,ch:Channel)=gate.withLock{
        if(!manualFile(c).baseFile.exists()) {
            withContext(Dispatchers.IO) {
                val index=aggregate(c,accounts(c))?.manualIndex()
                if(index!=null)save(manualFile(c),index)
            }
        }
        if(ch==Channel.TAOBAO){
            withContext(Dispatchers.Main){
                suspendCancellableCoroutine<Unit>{continuation->
                    CookieManager.getInstance().removeAllCookies{if(continuation.isActive)continuation.resume(Unit)}
                }
                CookieManager.getInstance().flush()
                android.webkit.WebStorage.getInstance().deleteAllData()
            }
        }else {
            if(WebSite.forChannel(ch)!=null) WebAccounts.logout(c,ch)
            if(ch in setOf(Channel.ZTO,Channel.YTO,Channel.FC,Channel.PDD)) CarrierCredentials.clear(c,ch)
        }
        SessionLedger.reset(c,ch)
        synchronized(traces){traces.clear()}
        withContext(Dispatchers.IO){
            rawFile(c,ch).delete()
            if(ch==Channel.TAOBAO)legacy(c).delete()
            metaFile(c).delete()
        }
    }
}
