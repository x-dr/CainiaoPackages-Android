package io.github.xdr.cainiaopackages

import android.content.Context
import android.webkit.CookieManager
import android.util.AtomicFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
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
    val updated:Long=0,val fullAt:Long=0,val notes:Map<String,String> = emptyMap(),@Transient val warnings:List<String> = emptyList())

object ParcelRepository {
    private val gate=Mutex()
    private val json=Json{ignoreUnknownKeys=true}
    private fun legacy(c:Context)=AtomicFile(File(c.noBackupFilesDir,"packages.json"))
    private fun rawFile(c:Context,ch:Channel)=AtomicFile(File(c.noBackupFilesDir,"packages-"+ch.name+".json"))
    private fun metaFile(c:Context)=AtomicFile(File(c.noBackupFilesDir,"packages-meta.json"))
    fun accounts(c:Context):Map<Channel,String> = buildMap{
        MtopClient.accountKey()?.let{put(Channel.TAOBAO,it)}
        for(ch in listOf(Channel.ZTO,Channel.YTO))CarrierCredentials.load(c,ch)?.id?.let{put(ch,it)}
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
    private fun aggregate(c:Context,keys:Map<Channel,String>):Snapshot?{
        if(keys.isEmpty())return null
        val key=scope(keys)
        val raw=Channel.entries.mapNotNull{ch->keys[ch]?.let{raw(c,ch,it)}}
        val meta=read(metaFile(c))?.takeIf{it.account==key}
            ?:if(keys.size==1&&keys.containsKey(Channel.TAOBAO))read(legacy(c))?.takeIf{it.account==keys[Channel.TAOBAO]} else null
        return Snapshot(key,ParcelMerger.merge(raw.flatMap{it.parcels}),meta?.manual.orEmpty(),meta?.archived.orEmpty(),raw.maxOfOrNull{it.updated}?:0,notes=meta?.notes.orEmpty())
    }
    fun cached(c:Context):Snapshot?=aggregate(c,accounts(c))
    fun states(c:Context):Map<Channel,AccountState>{
        val keys=accounts(c)
        return Channel.entries.associateWith{ch->
            if(ch!=Channel.TAOBAO&&File(c.noBackupFilesDir,"credential-"+ch.name).exists()&&keys[ch]==null)AccountState.FAILED
            else SessionLedger.state(c,ch,keys[ch])
        }
    }
    fun canSync(c:Context)=accounts(c).any{(ch,id)->SessionLedger.state(c,ch,id)!=AccountState.EXPIRED}
    fun lastSync(c:Context,ch:Channel):Long=accounts(c)[ch]?.let{raw(c,ch,it)?.updated}?:0
    private data class Result(val channel:Channel,val id:String,val fresh:List<Parcel>?,val full:Boolean,val error:Exception?)
    suspend fun refresh(c:Context,only:Channel?=null,forceFull:Boolean=false,onProgress:suspend(Snapshot)->Unit={}):Snapshot=gate.withLock{
        withContext(Dispatchers.IO){
            val keys=accounts(c);if(keys.isEmpty())throw SessionRequired()
            val previous=aggregate(c,keys)
            val eligible=keys.filter{(ch,id)->(only==null||ch==only)&&SessionLedger.state(c,ch,id)!=AccountState.EXPIRED}
            val warnings=mutableListOf<String>()
            if(eligible.isEmpty())return@withContext previous?:throw SessionRequired()
            coroutineScope {
                val results=kotlinx.coroutines.channels.Channel<Result>(eligible.size)
                eligible.forEach{(ch,id)->async {
                    val old=raw(c,ch,id)
                    val days=if(ch==Channel.ZTO)AccountPolicy.window(old?.parcels,old?.fullAt?:0,System.currentTimeMillis(),forceFull)else 180
                    val outcome=try{
                        val fresh=withTimeoutOrNull(90_000L){
                            if(ch==Channel.TAOBAO)MtopClient.packages(c) else CarrierClient(c,ch).parcels(days)
                        }?:throw ApiFailure("渠道同步超时")
                        Result(ch,id,fresh,days==180,null)
                    }catch(e:CancellationException){throw e}catch(e:Exception){Result(ch,id,null,false,e)}
                    results.send(outcome)
                }}
                repeat(eligible.size){
                    val result=results.receive();val ch=result.channel;val id=result.id
                    if(accounts(c)[ch]!=id)return@repeat
                    if(result.fresh!=null){
                        val old=raw(c,ch,id);val now=System.currentTimeMillis()
                        val before=aggregate(c,keys)
                        val merged=AccountPolicy.merge(old?.parcels.orEmpty(),result.fresh,result.full)
                        save(rawFile(c,ch),Snapshot(id,parcels=merged,updated=now,fullAt=if(result.full)now else old?.fullAt?:0))
                        SessionLedger.record(c,ch,id,AccountState.VERIFIED)
                        val after=aggregate(c,accounts(c))
                        if(old!=null&&before!=null&&after!=null&&before.account==after.account)
                            ParcelNotifications.notifyArrivals(c,before.parcels.filter{!it.sent},after.parcels.filter{!it.sent})
                    }else{
                        val expired=result.error is CarrierSessionRequired||result.error is SessionRequired
                        SessionLedger.record(c,ch,id,if(expired)AccountState.EXPIRED else AccountState.FAILED)
                        if(!expired)warnings.add(ch.label+"："+(if(result.error is ApiFailure)result.error.message.orEmpty() else "同步失败，请检查网络后重试"))
                    }
                    aggregate(c,accounts(c))?.let{onProgress(it.copy(warnings=warnings.toList()))}
                }
                results.close()
            }
            val fresh=aggregate(c,accounts(c))?:throw SessionRequired()
            fresh.copy(warnings=warnings)
        }
    }
    private data class TraceEntry(val trace:Trace,val time:Long)
    private val traces=object:LinkedHashMap<String,TraceEntry>(128,0.75f,true){
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,TraceEntry>?)=size>100
    }
    suspend fun trace(c:Context,no:String,preferred:Set<Channel> = emptySet(),force:Boolean=false):Trace{
        val keys=accounts(c)
        val channels=Channel.entries.filter{it in keys && SessionLedger.state(c,it,keys[it])!=AccountState.EXPIRED && (preferred.isEmpty()||it in preferred)}
        if(channels.isEmpty())throw SessionRequired()
        var last:Exception?=null;var empty:Trace?=null
        for(ch in channels){
            val key=ch.name+":"+keys[ch]+":"+no.uppercase(java.util.Locale.ROOT)
            try{
                if(!force)synchronized(traces){traces[key]?.takeIf{System.currentTimeMillis()-it.time in 0L until 300000L}?.trace}?.let{return it}
                val result=if(ch==Channel.TAOBAO)MtopClient.trace(c,no) else CarrierClient(c,ch).trace(no)
                if(accounts(c)[ch]!=keys[ch])throw CarrierSessionRequired(ch)
                if(result.nodes.isNotEmpty()){
                    synchronized(traces){traces[key]=TraceEntry(result,System.currentTimeMillis())}
                    return result
                }
                empty=result
            }catch(e:CancellationException){throw e}
            catch(e:Exception){last=e}
        }
        return empty?:throw(last?:ApiFailure("暂无物流轨迹"))
    }
    suspend fun manual(c:Context,no:String):Pair<Snapshot,Trace> = gate.withLock{
        withContext(Dispatchers.IO){
            val keys=accounts(c);if(keys.isEmpty())throw SessionRequired()
            val trace=trace(c,no)
            if(accounts(c)!=keys)throw SessionRequired()
            val old=aggregate(c,keys)?:Snapshot(scope(keys))
            val updated=if(trace.nodes.isNotEmpty())old.copy(manual=listOf(ManualParcel(no,trace,System.currentTimeMillis()))+old.manual.filter{it.mailNo!=no}) else old
            save(metaFile(c),updated.copy(parcels=emptyList()))
            updated to trace
        }
    }
    suspend fun update(c:Context,transform:(Snapshot)->Snapshot):Snapshot?=gate.withLock{
        withContext(Dispatchers.IO){val old=cached(c)?:return@withContext null;transform(old).also{save(metaFile(c),it.copy(parcels=emptyList()))}}
    }
    suspend fun logout(c:Context,ch:Channel)=gate.withLock{
        if(ch==Channel.TAOBAO){
            withContext(Dispatchers.Main){
                suspendCancellableCoroutine<Unit>{continuation->
                    CookieManager.getInstance().removeAllCookies{if(continuation.isActive)continuation.resume(Unit)}
                }
                CookieManager.getInstance().flush()
                android.webkit.WebStorage.getInstance().deleteAllData()
            }
        }else CarrierCredentials.clear(c,ch)
        SessionLedger.reset(c,ch)
        synchronized(traces){traces.clear()}
        withContext(Dispatchers.IO){
            rawFile(c,ch).delete()
            if(ch==Channel.TAOBAO)legacy(c).delete()
            metaFile(c).delete()
        }
    }
}
