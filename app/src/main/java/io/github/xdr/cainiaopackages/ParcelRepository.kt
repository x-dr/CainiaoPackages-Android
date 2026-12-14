package io.github.xdr.cainiaopackages

import android.content.Context
import android.webkit.CookieManager
import android.util.AtomicFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
    val updated:Long=0,@Transient val warnings:List<String> = emptyList())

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
        return Snapshot(key,ParcelMerger.merge(raw.flatMap{it.parcels}),meta?.manual.orEmpty(),meta?.archived.orEmpty(),raw.maxOfOrNull{it.updated}?:0)
    }
    fun cached(c:Context):Snapshot?=aggregate(c,accounts(c))
    suspend fun refresh(c:Context):Snapshot=gate.withLock{
        withContext(Dispatchers.IO){
            val keys=accounts(c);if(keys.isEmpty())throw SessionRequired()
            val previous=aggregate(c,keys)
            val warnings=mutableListOf<String>();var success=0
            for(ch in Channel.entries){
                val id=keys[ch]?:continue
                try{
                    val fresh=if(ch==Channel.TAOBAO)MtopClient.packages() else CarrierClient(c,ch).parcels()
                    if(accounts(c)[ch]!=id)throw ApiFailure(ch.label+"账号发生变化")
                    save(rawFile(c,ch),Snapshot(id,parcels=fresh,updated=System.currentTimeMillis()))
                    success++
                }catch(e:CancellationException){throw e}
                catch(e:Exception){warnings.add(when(e){
                    is CarrierSessionRequired->e.message.orEmpty()
                    is SessionRequired->"淘宝登录已过期，请重新登录"
                    is ApiFailure->ch.label+"："+e.message.orEmpty()
                    else->ch.label+"同步失败，请检查网络后重试"
                })}
            }
            val fresh=aggregate(c,accounts(c))?:throw SessionRequired()
            if(success==0&&fresh.updated==0L)throw ApiFailure(warnings.joinToString("；"))
            ParcelWidget.updateAll(c)
            if(success>0&&previous!=null&&previous.account==fresh.account&&previous.updated>0L)
                ParcelNotifications.notifyArrivals(c,previous.parcels.filter{!it.sent},fresh.parcels.filter{!it.sent})
            fresh.copy(warnings=warnings)
        }
    }
    suspend fun trace(c:Context,no:String,preferred:Set<Channel> = emptySet()):Trace{
        val keys=accounts(c)
        val channels=Channel.entries.filter{it in keys && (preferred.isEmpty()||it in preferred)}
        if(channels.isEmpty())throw SessionRequired()
        var last:Exception?=null;var empty:Trace?=null
        for(ch in channels){
            try{
                val result=if(ch==Channel.TAOBAO)MtopClient.trace(no) else CarrierClient(c,ch).trace(no)
                if(accounts(c)[ch]!=keys[ch])throw CarrierSessionRequired(ch)
                if(result.nodes.isNotEmpty())return result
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
        withContext(Dispatchers.IO){
            rawFile(c,ch).delete()
            if(ch==Channel.TAOBAO)legacy(c).delete()
            metaFile(c).delete()
            ParcelWidget.updateAll(c)
        }
    }
}
