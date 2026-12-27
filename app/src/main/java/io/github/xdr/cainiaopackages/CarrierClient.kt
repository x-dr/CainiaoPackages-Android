package io.github.xdr.cainiaopackages

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import java.time.ZonedDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

data class CarrierCredential(val id:String,val phone:String,val token:String,val cookies:List<String> = emptyList())
object CarrierCredentials {
    private val cookieJson = Json { ignoreUnknownKeys = true }
    private fun file(c:Context,ch:Channel)=AtomicFile(File(c.noBackupFilesDir,"credential-"+ch.name))
    private fun alias(ch:Channel)="parcel-credential-"+ch.name
    private fun key(ch:Channel):SecretKey {
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (ks.getKey(alias(ch),null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder(alias(ch),KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }
    @Synchronized fun load(c:Context,ch:Channel):CarrierCredential? = runCatching { read(c,ch) }.getOrNull()
    @Synchronized fun read(c:Context,ch:Channel):CarrierCredential? {
        if(ch==Channel.TAOBAO)return null
        return try{
            val raw=JSONObject(file(c,ch).readFully().decodeToString())
            val cipher=Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE,key(ch),GCMParameterSpec(128,Base64.decode(raw.getString("iv"),Base64.NO_WRAP)))
            val data=JSONObject(cipher.doFinal(Base64.decode(raw.getString("data"),Base64.NO_WRAP)).decodeToString())
            CarrierCredential(data.getString("id"),data.optString("phone",""),data.getString("token"),
                data.optJSONArray("cookies")?.let{arr->(0 until arr.length()).mapNotNull{arr.optString(it).takeIf(String::isNotBlank)}}.orEmpty())
        }catch(e:java.io.FileNotFoundException){
            if(file(c,ch).baseFile.exists())throw ApiFailure("无法读取本地登录凭据")
            null
        }catch(e:Exception){throw ApiFailure("无法解密本地登录凭据，请重新登录")}
    }
    @Synchronized private fun save(c:Context,ch:Channel,value:CarrierCredential){
        val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key(ch))
        val data=JSONObject().put("id",value.id).put("phone",value.phone).put("token",value.token).put("cookies",JSONArray(value.cookies))
        val raw=JSONObject().put("iv",Base64.encodeToString(cipher.iv,Base64.NO_WRAP))
            .put("data",Base64.encodeToString(cipher.doFinal(data.toString().encodeToByteArray()),Base64.NO_WRAP))
        val f=file(c,ch);val out=f.startWrite()
        try{out.write(raw.toString().encodeToByteArray());f.finishWrite(out)}catch(t:Throwable){f.failWrite(out);throw t}
    }
    @Synchronized fun login(c:Context,ch:Channel,phone:String,token:String,cookies:List<String> = emptyList()){
        require(ch!=Channel.TAOBAO&&phone.length==11&&token.isNotBlank())
        save(c,ch,CarrierCredential(UUID.randomUUID().toString(),phone,token,cookies))
        SessionLedger.reset(c,ch)
    }
    @Synchronized fun loginToken(c:Context,ch:Channel,token:String,phone:String="",cookies:List<String> = emptyList()){
        require(ch!=Channel.TAOBAO&&token.isNotBlank())
        save(c,ch,CarrierCredential(UUID.randomUUID().toString(),phone,token,cookies))
        SessionLedger.reset(c,ch)
    }
    @Synchronized fun savePddCookies(c:Context,cookies:List<StoredCookie>){
        val normalized=CookieJarUtil.normalizePddCookies(cookies)
        val token=normalized.firstOrNull{it.name=="PDDAccessToken"&&it.value.isNotBlank()}?.value
            ?: throw ApiFailure("未检测到拼多多登录态（缺少 PDDAccessToken）")
        val uid=normalized.firstOrNull{it.name=="pdd_user_id"&&it.value.isNotBlank()}?.value.orEmpty()
        val encoded=cookieJson.encodeToString(ListSerializer(StoredCookie.serializer()),normalized)
        save(c,Channel.PDD,CarrierCredential(UUID.randomUUID().toString(),uid,token,listOf(encoded)))
        SessionLedger.reset(c,Channel.PDD)
    }
    @Synchronized fun readPddCookies(c:Context):Pair<CarrierCredential,List<StoredCookie>>? {
        val cred=read(c,Channel.PDD) ?: return null
        val raw=cred.cookies.firstOrNull() ?: return null
        val list=runCatching{cookieJson.decodeFromString(ListSerializer(StoredCookie.serializer()),raw)}.getOrNull() ?: return null
        return cred to list
    }
    @Synchronized fun updatePddCookies(c:Context,old:CarrierCredential,cookies:List<StoredCookie>){
        val current=load(c,Channel.PDD)
        if(current?.id==old.id){
            val encoded=cookieJson.encodeToString(ListSerializer(StoredCookie.serializer()),cookies)
            val next=current.copy(cookies=listOf(encoded))
            if(next!=current) save(c,Channel.PDD,next)
        }
    }
    @Synchronized fun updateSession(c:Context,ch:Channel,old:CarrierCredential,token:String,cookies:List<String>){
        val current=load(c,ch)
        if(current?.id==old.id&&current.token==old.token&&current.cookies==old.cookies){
            val next=current.copy(token=token.ifBlank{current.token},cookies=cookies)
            if(next!=current)save(c,ch,next)
        }
    }
    @Synchronized fun clear(c:Context,ch:Channel){
        file(c,ch).delete()
        if(file(c,ch).baseFile.exists())throw ApiFailure("无法删除本地登录凭据")
        SessionLedger.reset(c,ch)
    }
}

private class SessionCookies:CookieJar {
    private val cookies=mutableListOf<Cookie>()
    @Synchronized fun restore(url:HttpUrl,stored:List<String>){
        cookies.clear()
        stored.mapNotNull{Cookie.parse(url,it)}.filter{it.expiresAt>System.currentTimeMillis()}.forEach{cookies.add(it)}
    }
    @Synchronized fun snapshot():List<String>{
        cookies.removeAll{it.expiresAt<=System.currentTimeMillis()}
        return cookies.map{it.toString()}
    }
    @Synchronized override fun saveFromResponse(url:HttpUrl,cookies:List<Cookie>){
        for(cookie in cookies){
            this.cookies.removeAll{it.name==cookie.name&&it.domain==cookie.domain&&it.path==cookie.path}
            if(cookie.expiresAt>System.currentTimeMillis())this.cookies.add(cookie)
        }
    }
    @Synchronized override fun loadForRequest(url:HttpUrl):List<Cookie>{
        cookies.removeAll{it.expiresAt<=System.currentTimeMillis()}
        return cookies.filter{it.matches(url)}
    }
}
class CarrierSessionRequired(val channel:Channel):Exception(channel.label+"登录已过期，请重新登录")
class CarrierClient(private val c:Context,private val ch:Channel,
                    private val website:android.webkit.CookieManager?=null,private val profileId:String?=null){
    init { require(website==null || ch==Channel.ZTO) }
    companion object {
        internal fun extractZtoOfficialToken(manager:android.webkit.CookieManager):String {
            val fromSite=CookieJarUtil.cookieValue(manager.getCookie("https://www.zto.com/"),"OFFICIAL_TOKEN")
            if(fromSite.isNotBlank()) return fromSite
            return CookieJarUtil.cookieValue(manager.getCookie("https://hdgateway.zto.com/"),"OFFICIAL_TOKEN")
        }
    }
    private fun checkProfile() {
        if (profileId!=null && (WebAccounts.id(c,ch)!=profileId || SessionLedger.state(c,ch,profileId)==AccountState.EXPIRED))
            throw CarrierSessionRequired(ch)
    }
    private val base=when(ch){Channel.ZTO->"https://hdgateway.zto.com";Channel.YTO->"https://www.yto.net.cn";else->error("Unsupported channel")}
    private val ua="Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15"
    private val jar=SessionCookies()
    private var activeAccount:String?=null
    private val http=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .cookieJar(jar).connectTimeout(15,TimeUnit.SECONDS).readTimeout(20,TimeUnit.SECONDS).callTimeout(25,TimeUnit.SECONDS).build()
    private val media="application/json".toMediaType()
    private var warmed=false
    private data class Reply(val json:Any,val token:String)
    private suspend fun request(path:String,body:Any?=null,query:Map<String,String> = emptyMap(),auth:Boolean=true,get:Boolean=false):Reply=withContext(Dispatchers.IO){
        checkProfile()
        val credential=if(auth && website==null)CarrierCredentials.read(c,ch)?:throw CarrierSessionRequired(ch) else null
        if(credential!=null){
            if(SessionLedger.state(c,ch,credential.id)==AccountState.EXPIRED)throw CarrierSessionRequired(ch)
            if(activeAccount!=null&&activeAccount!=credential.id)throw CarrierSessionRequired(ch)
            if(activeAccount==null&&ch==Channel.YTO)jar.restore((base+"/").toHttpUrl(),credential.cookies)
            activeAccount=credential.id
        }
        val url=(base+path).toHttpUrl().newBuilder().apply{query.forEach{(k,v)->addQueryParameter(k,v)}}.build()
        val builder=Request.Builder().url(url).header("User-Agent",ua).header("Accept","application/json, text/plain, */*")
            .header("Referer",if(ch==Channel.ZTO)"https://www.zto.com/" else "$base/")
        if(ch==Channel.YTO)builder.header("source","PC")
        if (auth && website!=null) {
            check(url.isHttps && url.host==WebSite.ZTO.api && url.port==443)
            val officialToken=extractZtoOfficialToken(website)
            if(officialToken.isNotBlank()) builder.header("x-token",officialToken)
            val cookies=website.getCookie(url.toString())
            if(officialToken.isBlank() && cookies.isNullOrBlank()) throw CarrierSessionRequired(ch)
            if(!cookies.isNullOrBlank()) builder.header("Cookie",cookies)
        }
        if(credential!=null)builder.header(if(ch==Channel.ZTO)"x-token" else "jwt-token",credential.token)
        if(get)builder.get() else builder.post((body?.toString()?: "").toRequestBody(if(body!=null)media else null))
        val retryable=path in setOf("/Order_GetReceiveList","/Order_GetList","/ec/order/queryRecieveOrderListByDc","/ec/order/orderList")
        http.executeRead(builder.build(),retry=retryable).use{r->
            checkProfile()
            if(credential!=null&&CarrierCredentials.load(c,ch)?.id!=credential.id)throw CarrierSessionRequired(ch)
            if(AccountPolicy.expired(ch,r.code,"",auth)){
                val idToMark=credential?.id ?: profileId
                idToMark?.let{SessionLedger.record(c,ch,it,AccountState.EXPIRED)}
                throw CarrierSessionRequired(ch)
            }
            val parsed=try{JSONTokener(r.body?.string().orEmpty()).nextValue()}catch(_:Exception){
                if(!r.isSuccessful)throw ApiFailure(ch.label+"请求失败（HTTP "+r.code+"）")
                throw ApiFailure(ch.label+"接口返回格式异常")
            }
            if(parsed !is JSONObject && parsed !is JSONArray)throw ApiFailure(ch.label+"接口返回格式异常")
            val dict=parsed as? JSONObject
            val code=dict?.str("statusCode","code").orEmpty()
            if(AccountPolicy.expired(ch,r.code,code,auth)){
                val idToMark=credential?.id ?: profileId
                idToMark?.let{SessionLedger.record(c,ch,it,AccountState.EXPIRED)}
                throw CarrierSessionRequired(ch)
            }
            if(!r.isSuccessful)throw ApiFailure(ch.label+"请求失败（HTTP "+r.code+"）")
            if(ch==Channel.ZTO&&dict?.opt("status")!=true)throw ApiFailure("中通接口拒绝请求，请检查账号或官方验证")
            if(ch==Channel.YTO&&(code !in setOf("","0","200","success","SUCCESS")||dict?.opt("success")==false||dict?.opt("status")==false))
                throw ApiFailure("圆通接口拒绝请求，请检查验证码或账号状态")
            val token=r.header("jwt-token").orEmpty()
            coroutineContext.ensureActive()
            if(credential!=null&&CarrierCredentials.load(c,ch)?.id!=credential.id)throw CarrierSessionRequired(ch)
            if(credential!=null&&ch==Channel.YTO)CarrierCredentials.updateSession(c,ch,credential,token,jar.snapshot())
            Reply(parsed,token)
        }
    }
    private fun find(value:Any?,keys:Set<String>,depth:Int=0):String{
        if(depth>6)return ""
        return when(value){
            is JSONObject->keys.firstNotNullOfOrNull{k->value.str(k).takeIf{it.isNotBlank()}}
                ?:value.keys().asSequence().map{find(value.opt(it),keys,depth+1)}.firstOrNull{it.isNotBlank()}.orEmpty()
            is JSONArray->(0 until value.length()).asSequence().map{find(value.opt(it),keys,depth+1)}.firstOrNull{it.isNotBlank()}.orEmpty()
            else->""
        }
    }
    suspend fun passwordLogin(phone:String,password:String){
        require(ch==Channel.ZTO)
        val json=request("/auth_account_loginByPassword",JSONObject().put("userName",phone).put("password",password).put("isAgainBind",false),auth=false).json
        val token=find(json,setOf("token"))
        if(token.isBlank())throw ApiFailure("中通未返回登录凭据")
        CarrierCredentials.login(c,ch,phone,token)
    }
    data class Captcha(val bytes:ByteArray,val key:String)
    suspend fun captcha():Captcha{
        require(ch==Channel.YTO)
        if(!warmed){
            withContext(Dispatchers.IO){
                http.newCall(Request.Builder().url("$base/").header("User-Agent",ua).build()).awaitResponse().use{
                    if(!it.isSuccessful)throw ApiFailure("圆通官网暂不可用（HTTP "+it.code+"）")
                }
            }
            warmed=true
        }
        val json=request("/ec/user/vcode",auth=false,get=true).json
        val data=find(json,setOf("base64Img","img","image","captcha")).substringAfterLast(',')
        val key=find(json,setOf("randValue","rand","key"))
        val bytes=runCatching{Base64.decode(data,Base64.DEFAULT)}.getOrNull()
        if(bytes==null||bytes.isEmpty()||key.isBlank())throw ApiFailure("圆通图形验证码格式异常")
        return Captcha(bytes,key)
    }
    suspend fun sendSms(phone:String,code:String,key:String){
        require(ch==Channel.YTO)
        request("/ec/loginsendsms",query=mapOf("randValue" to key,"code" to code,"username" to phone),auth=false)
    }
    suspend fun smsLogin(phone:String,code:String){
        require(ch==Channel.YTO)
        val response=request("/ec/user/login",query=mapOf("username" to phone,"smsCode" to code),auth=false)
        val token=first(find(response.json,setOf("token","jwtToken","jwt-token")),response.token)
        if(token.isBlank())throw ApiFailure("圆通未返回登录凭据")
        CarrierCredentials.login(c,ch,phone,token,jar.snapshot())
    }
    private data class Page(val items:List<JSONObject>,val pages:Int?,val total:Int?)
    private fun page(json:Any):Page{
        val root=json as? JSONObject?:throw ApiFailure(ch.label+"列表格式异常")
        val containers=listOf(root,obj(root.opt("result")),obj(root.opt("data")),obj(obj(root.opt("data")).opt("data")))
        for(container in containers)for(k in listOf("items","list","records","rows","data")){
            val raw=container.opt(k)
            val arr=when(raw){is JSONArray->raw;is String->runCatching{JSONArray(raw)}.getOrNull();else->null}?:continue
            val items=array(arr)
            if(items.size!=arr.length())throw ApiFailure(ch.label+"列表包含无法解析的数据")
            return Page(items,container.str("totalPage","totalPages","pages").toIntOrNull()?:root.str("totalPage","totalPages","pages").toIntOrNull(),
                container.str("totalCount","total","count").toIntOrNull()?:root.str("totalCount","total","count").toIntOrNull())
        }
        throw ApiFailure(ch.label+"未返回包裹列表")
    }
    private suspend fun fetch(path:String,sent:Boolean,body:(Int)->JSONObject):List<Parcel>{
        val result=linkedMapOf<String,Parcel>();var rawCount=0
        for(i in 1..20){
            val page=page(request(path,body(i)).json);rawCount+=page.items.size
            val before=result.size
            for(item in page.items){
                val p=(if(ch==Channel.ZTO)CarrierParser.zto(item,sent) else CarrierParser.yto(item,sent))
                    ?:throw ApiFailure(ch.label+"包裹数据无法解析")
                result.putIfAbsent(p.id,p)
            }
            val more=page.pages?.let{i<it}?:page.total?.let{rawCount<it}?:(page.items.size>=50)
            if(!more)return result.values.toList()
            if(page.items.isEmpty()||result.size==before)break
        }
        throw ApiFailure(ch.label+"分页不完整，请重试")
    }
    private fun ztoPage(start:String,end:String,page:Int,sent:Boolean)=JSONObject()
        .put("startTime",start).put("endTime",end).put("keyword","").put("pageIndex",page).put("pageSize",50)
        .apply{if(!sent){put("statusList",JSONArray());put("contactLabelValues",JSONArray());put("loadMore",false)}}

    suspend fun verifyWebsite(): String {
        require(ch==Channel.ZTO && website!=null)
        val token=extractZtoOfficialToken(website)
        if(token.isBlank()) throw ApiFailure("未取到中通登录态，请确认已在官网看到「我的快递」后再点完成")
        val now=ZonedDateTime.now(ZoneId.of("Asia/Shanghai"))
        val fmt=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss",Locale.ROOT)
        page(request("/Order_GetReceiveList",ztoPage(now.minusDays(1).format(fmt),now.format(fmt),1,false)).json)
        return token
    }
    suspend fun parcels(days:Int=180):List<Parcel>{
        if(ch==Channel.YTO){
            val current=CarrierCredentials.read(c,ch)?:throw CarrierSessionRequired(ch)
            if(activeAccount==null)jar.restore((base+"/").toHttpUrl(),current.cookies)
            activeAccount=current.id
            val receive=fetch("/ec/order/queryRecieveOrderListByDc",false){page->JSONObject().put("pageNo",page).put("limit",50).put("receiverPhone",current.phone)}
            val sent=fetch("/ec/order/orderList",true){page->JSONObject().put("pageNo",page).put("limit",50).put("flag",0)}
            return receive+sent
        }
        val now=ZonedDateTime.now(ZoneId.of("Asia/Shanghai"));val fmt=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss",Locale.ROOT)
        val result=linkedMapOf<String,Parcel>()
        val range=days.coerceIn(1,180)
        for(window in 0 until (range+59)/60)for(sent in listOf(false,true)){
            val items=fetch(if(sent)"/Order_GetList" else "/Order_GetReceiveList",sent){page->
                ztoPage(now.minusDays(minOf(range.toLong(),(window+1)*60L)).format(fmt),
                    now.minusDays(window*60L).format(fmt),page,sent)
            }
            items.forEach{result.putIfAbsent(it.id,it)}
        }
        return result.values.toList()
    }
    suspend fun trace(mailNo:String,publicOnly:Boolean=false):Trace{
        if(ch==Channel.ZTO && !publicOnly){
            val detail=request("/getOrderBillDetailForPC",JSONObject().put("billCode",mailNo)).json as? JSONObject?:JSONObject()
            val result=CarrierParser.ztoDetail(obj(detail.opt("result")))
            if(result.nodes.isNotEmpty()) return result
            val fallback=try { trace(mailNo,publicOnly=true).nodes }
                catch (_:ApiFailure){emptyList()}
                catch (_:java.io.IOException){emptyList()}
            return result.copy(nodes=fallback)
        }
        val nodes=if(ch==Channel.ZTO){
            val body=JSONObject().put("items",JSONArray().put(JSONObject().put("billCode",mailNo)))
            val reply=request("/batchGetTrace",body,auth=false).json
            val items=if(reply is JSONArray) array(reply) else try { page(reply).items } catch (_:ApiFailure){emptyList()}
            val first=items.firstOrNull{it.str("billCode").isBlank()||it.str("billCode").equals(mailNo,true)}
            val result=obj((reply as? JSONObject)?.opt("result"))
            CarrierParser.ztoNodes(array(first?.opt("traces")).ifEmpty{array(result.opt("traces"))})
        }else{
            val reply=request("/ec/order/gwWaybillInfoList",JSONArray().put(mailNo),auth=false).json
            val containers=if(reply is JSONArray)array(reply) else {
                val root=reply as? JSONObject?:JSONObject()
                listOf(root,obj(root.opt("result")),obj(root.opt("data")))+array(root.opt("result"))+array(root.opt("data"))+
                    runCatching{page(root).items}.getOrDefault(emptyList())
            }
            containers.asSequence().map{CarrierParser.ytoNodes(array(it.opt("waybillProcessInfo")))}.firstOrNull{it.isNotEmpty()}.orEmpty()
        }
        return Trace(if(ch==Channel.ZTO)"中通快递" else "圆通速递",nodes=nodes)
    }
}
