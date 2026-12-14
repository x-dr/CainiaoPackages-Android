package io.github.xdr.cainiaopackages

import android.content.Context
import android.webkit.CookieManager
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.coroutines.resume

@Serializable
data class Snapshot(val account:String,val parcels:List<Parcel> = emptyList(),
    val manual:List<ManualParcel> = emptyList(),val archived:Set<String> = emptySet(),
    val updated:Long=0)

object ParcelRepository {
    private val gate=Mutex()
    private val json=Json{ignoreUnknownKeys=true}
    private fun file(c:Context)=AtomicFile(File(c.noBackupFilesDir,"packages.json"))
    fun cached(c:Context):Snapshot? {
        val key=MtopClient.accountKey()?:return null
        return runCatching { json.decodeFromString<Snapshot>(file(c).readFully().decodeToString()) }.getOrNull()?.takeIf{it.account==key}
    }
    private fun save(c:Context,s:Snapshot) {
        val f=file(c);val out=f.startWrite()
        try {out.write(json.encodeToString(Snapshot.serializer(),s).encodeToByteArray());f.finishWrite(out)}
        catch(t:Throwable){f.failWrite(out);throw t}
    }
    suspend fun refresh(c:Context):Snapshot=gate.withLock {
        withContext(Dispatchers.IO) {
            val key=MtopClient.accountKey()?:throw SessionRequired()
            val previous=cached(c)
            val fresh=MtopClient.packages()
            if(MtopClient.accountKey()!=key) throw SessionRequired()
            val snapshot=(previous?:Snapshot(key)).copy(parcels=fresh,updated=System.currentTimeMillis())
            save(c,snapshot)
            ParcelWidget.updateAll(c)
            if(previous!=null && previous.updated>0L) ParcelNotifications.notifyArrivals(c,previous.parcels,fresh)
            snapshot
        }
    }
    suspend fun manual(c:Context,no:String):Pair<Snapshot,Trace> = gate.withLock {
        withContext(Dispatchers.IO) {
            val key=MtopClient.accountKey()?:throw SessionRequired()
            val trace=MtopClient.trace(no)
            if(MtopClient.accountKey()!=key) throw SessionRequired()
            val old=cached(c)?:Snapshot(key)
            val updated=if(trace.nodes.isNotEmpty()) old.copy(manual=listOf(ManualParcel(no,trace,System.currentTimeMillis()))+old.manual.filter{it.mailNo!=no}) else old
            save(c,updated)
            updated to trace
        }
    }
    suspend fun update(c:Context,transform:(Snapshot)->Snapshot):Snapshot?=gate.withLock {
        withContext(Dispatchers.IO){val old=cached(c)?:return@withContext null;transform(old).also{save(c,it)}}
    }
    suspend fun logout(c:Context)=gate.withLock {
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<Unit>{continuation->
                CookieManager.getInstance().removeAllCookies { if(continuation.isActive) continuation.resume(Unit) }
            }
            CookieManager.getInstance().flush()
            android.webkit.WebStorage.getInstance().deleteAllData()
        }
        withContext(Dispatchers.IO){file(c).delete();ParcelWidget.updateAll(c)}
    }
}
