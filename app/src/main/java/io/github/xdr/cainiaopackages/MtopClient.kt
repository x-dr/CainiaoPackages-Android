package io.github.xdr.cainiaopackages

import android.webkit.CookieManager
import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

class SessionRequired:Exception("请登录淘宝账号，或重新登录已过期账号")
class ApiFailure(message:String):Exception(message)
object MtopClient {
    private const val host="https://h5api.m.taobao.com"
    private const val appKey="12574478"
    private val gate=Mutex()
    private val http=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(15,TimeUnit.SECONDS).readTimeout(20,TimeUnit.SECONDS).callTimeout(25,TimeUnit.SECONDS).build()
    private fun cookies(url:String)=CookieManager.getInstance().getCookie(url).orEmpty()
    private fun cookie(header:String,key:String)=header.split(';').map{it.trim()}.firstOrNull{it.substringBefore('=')==key}?.substringAfter('=').orEmpty()
    fun accountKey():String?=cookie(cookies(host+"/"),"unb").takeIf{it.isNotBlank()}?.let{digest("SHA-256",it)}
    private fun digest(algorithm:String,s:String)=MessageDigest.getInstance(algorithm).digest(s.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
    private suspend fun request(c:Context,api:String,data:JSONObject):JSONObject=gate.withLock {
        withContext(Dispatchers.IO) {
            val endpoint="$host/h5/${api.lowercase(Locale.ROOT)}/1.0/"
            val payload=data.toString()
            val canRetry=api=="mtop.cainiao.lpc.packageservice.queryPdsPackageDataList"
            repeat(4) {
                val header=cookies(endpoint)
                val identity=accountKey()?:throw SessionRequired()
                val user=cookie(header,"unb")
                if(user.isBlank()||digest("SHA-256",user)!=identity||SessionLedger.state(c,Channel.TAOBAO,identity)==AccountState.EXPIRED)throw SessionRequired()
                val token=cookie(header,"_m_h5_tk").substringBefore('_')
                val timestamp=System.currentTimeMillis().toString()
                val sign=digest("MD5","$token&$timestamp&$appKey&$payload")
                val url=endpoint.toHttpUrl().newBuilder()
                    .addQueryParameter("jsv","2.7.4").addQueryParameter("appKey",appKey)
                    .addQueryParameter("t",timestamp).addQueryParameter("sign",sign)
                    .addQueryParameter("api",api).addQueryParameter("v","1.0")
                    .addQueryParameter("type","originaljson").addQueryParameter("dataType","json")
                    .addQueryParameter("data",payload).build()
                val req=Request.Builder().url(url).header("Referer","https://h5.m.taobao.com/").header("Cookie",header).build()
                http.executeRead(req,retry=canRetry).use { response ->
                    coroutineContext.ensureActive()
                    if(accountKey()!=identity)throw SessionRequired()
                    if(response.code==401){
                        SessionLedger.record(c,Channel.TAOBAO,identity,AccountState.EXPIRED);throw SessionRequired()
                    }
                    val jar=CookieManager.getInstance()
                    response.headers("Set-Cookie").forEach{jar.setCookie(endpoint,it)}
                    jar.flush()
                    if(!response.isSuccessful) throw ApiFailure("接口请求失败（HTTP ${response.code}）")
                    val json=try { JSONObject(response.body?.string().orEmpty()) } catch(_:Exception){throw ApiFailure("接口返回格式异常")}
                    val ret=json.optJSONArray("ret")?.optString(0).orEmpty().substringBefore("::").uppercase(Locale.ROOT)
                    if(ret.startsWith("SUCCESS")) return@withContext json
                    if(ret.contains("SESSION_EXPIRED")||ret.contains("NO_LOGIN")){
                        SessionLedger.record(c,Channel.TAOBAO,identity,AccountState.EXPIRED);throw SessionRequired()
                    }
                    // Only normal MTOP token lifecycle; never retry risk-control or verification challenges.
                    if(!ret.contains("TOKEN_EXPIRED")&&!ret.contains("TOKEN_EMPTY")&&!ret.contains("TOKEN_ILLEGAL")) throw ApiFailure("接口拒绝请求，请在官方登录页检查账号状态")
                }
            }
            throw ApiFailure("会话令牌未能更新，请重新登录")
        }
    }
    suspend fun packages(c:Context):List<Parcel> {
        val result=linkedMapOf<String,Parcel>()
        for(page in 1..20) {
            val json=request(c,"mtop.cainiao.lpc.packageservice.queryPdsPackageDataList",JSONObject()
                .put("pageSize",50).put("currentPage",page).put("needTemporality",false)
                .put("needDynInfo","{'needFindTemporality':true,'needAppointment':true}"))
            val outer=json.optJSONObject("data")?:throw ApiFailure("接口数据结构变化")
            val inner=outer.optJSONObject("data")?:outer
            val entries=inner.optJSONArray("packages")?:throw ApiFailure("接口未返回包裹列表")
            if(entries.length()==0) return result.values.toList()
            val parsed=array(entries).mapNotNull(ParcelParser::parse)
            if(parsed.size!=entries.length()) throw ApiFailure("包裹数据无法完整解析")
            val before=result.size
            parsed.forEach{result.putIfAbsent(it.id,it)}
            if(result.size==before) throw ApiFailure("分页重复，已保留原缓存")
        }
        throw ApiFailure("达到分页上限，已保留原缓存")
    }
    suspend fun trace(c:Context,mailNo:String):Trace {
        val primary=request(c,"mtop.cainiao.logisticsdetail.packages.pid.orderCode.mailNo.get",JSONObject().put("mailNo",mailNo))
        val first=parseTrace(primary)
        if(first.nodes.isNotEmpty()) return first
        val cpCode=try {
            val cp=request(c,"mtop.taobao.logisticsDetailTraceQueryService.queryCpByMailNo",JSONObject().put("mailNo",mailNo))
            array(cp.optJSONObject("data")?.opt("result")).firstOrNull()?.str("tpCode","cpCode").orEmpty()
        } catch(e:CancellationException){ throw e }
        catch(_:Exception){ "" }
        val data=JSONObject().put("mailNo",mailNo).put("cpCode",cpCode).put("actor","RECEIVER")
        listOf("isShowAllDetail","isShowExceptionDetail","isShowExpressMan","isShowConsignDetail","isShowDeliveryProgress","isShowStationProxyOrder","isShowServiceProvider","isStandard","isUnique","ignoreInvalidNode").forEach{data.put(it,true)}
        return parseTrace(request(c,"mtop.taobao.logisticstracedetailservice.queryalltrace",data))
    }
    private fun parseTrace(json:JSONObject):Trace {
        val outer=obj(json.opt("data"));val inner=outer.optJSONObject("data")?:outer
        val containers=listOfNotNull(array(inner.opt("result")).firstOrNull(),inner.optJSONObject("result"),inner,outer)
        val company=containers.firstNotNullOfOrNull{it.str("partnerName","cpName","companyName","logisticsCompanyName").takeIf(String::isNotBlank)}.orEmpty()
        val status=containers.firstNotNullOfOrNull{c ->
            val code=c.str("logisticsStatus","packageStatus","status")
            when {
                code.equals("SIGN",true) -> "已签收"
                else -> c.str("logisticsStatusDesc","statusDesc").ifBlank { code.takeIf{it.length<=12}.orEmpty() }
            }.takeIf(String::isNotBlank)
        }.orEmpty()
        for(c in containers) for(key in listOf("detailList","traceList","transitList","traces","routeList")) {
            val nodes=array(c.opt(key)).mapNotNull{val s=it.str("standerdDesc","standardDesc","statusDesc","desc","content");if(s.isBlank()) null else TraceNode(it.str("time","ocurrTimeStr","occurTimeStr","gmtCreate"),s)}
            if(nodes.isNotEmpty()) return Trace(company,status,if(nodes.all{it.time.length>=10}) nodes.sortedByDescending{it.time} else nodes.reversed())
        }
        return Trace(company,status)
    }
}
