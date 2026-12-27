package io.github.xdr.cainiaopackages

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher

/** User-initiated FC SMS verification. The challenge lives only on the login screen. */
internal class LockerClient(private val context: Context) {
    private val channel = Channel.FC
    private val opCode = "30b2718363204beeae98b7d03a75c3a4"
    private var pending: Challenge? = null
    private class Challenge(val phone: String, val key: PublicKey, val suffix: String) {
        fun proof(value: String): String {
            val digest = MessageDigest.getInstance("MD5").digest(("86"+phone+value+suffix).encodeToByteArray())
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
            cipher.init(Cipher.ENCRYPT_MODE,key)
            return Base64.getEncoder().encodeToString(cipher.doFinal(("86"+phone+digest).encodeToByteArray()))
        }
    }

    private class Reply(val json: JSONObject, val authorization: String)
    private suspend fun request(path: String, params: Map<String,String>, post: Boolean = false,
                                account: CarrierCredential? = null, retry: Boolean = false) = withContext(Dispatchers.IO) {
        val url = ("https://consumer.fcbox.com"+path).toHttpUrl().newBuilder()
        params.forEach { (key,value) -> url.addQueryParameter(key,value) }
        val builder = Request.Builder().url(url.build()).header("User-Agent", MOBILE_BROWSER_UA)
        if (post) builder.post(ByteArray(0).toRequestBody())
        if (account != null) builder.header("Authorization",account.token)
        parcelHttp.executeRead(builder.build(), retry = retry).use { response ->
            coroutineContext.ensureActive()
            if (account != null && (response.code == 401 || CarrierCredentials.load(context,channel)?.id != account.id))
                throw CarrierSessionRequired(channel)
            if (!response.isSuccessful) throw ApiFailure("丰巢请求失败，请在官网检查账号状态")
            val json = JSONObject(response.body?.string().orEmpty())
            if (json.opt("success") == false) throw ApiFailure("丰巢未接受请求，请检查验证码或账号状态")
            Reply(json,response.header("Authorization").orEmpty())
        }
    }

    private fun params(phone: String) = mapOf("mobile" to phone,"nationCode" to "86","opCode" to opCode)

    suspend fun sendSms(phone: String) {
        pending = null
        val query = params(phone) + ("type" to "11")
        val check = request("/v1/account/secureCheckMobile",query).json
        val data = check.optJSONObject("data") ?: throw ApiFailure("丰巢验证暂不可用")
        if (data.opt("needSliderCode")?.toString().orEmpty().lowercase() !in setOf("false","0"))
            throw ApiFailure("丰巢要求额外验证，请前往官方 App 完成")
        val keyOrder = data.str("keyOrder").ifBlank { throw ApiFailure("丰巢验证信息不完整") }
        val key = keyOrder.split(',').joinToString("") { data.str("key"+it.trim()) }
        val suffix = data.str("timestamp")+data.str("clientIp")+data.str("requestCode")+opCode
        val challenge = Challenge(phone,lockerPublicKey(key),suffix)
        val reply = request("/v1/account/secureSendCode",query + mapOf("sliderTicket" to "",
            "sliderRandstr" to "","sign" to challenge.proof("11")),post=true).json
        if (!reply.optBoolean("success") && (reply.str("code").isBlank() || reply.str("code") != check.str("code")))
            throw ApiFailure("丰巢未确认短信已发送")
        pending = challenge
    }

    suspend fun login(phone: String, code: String) {
        val challenge = pending?.takeIf { it.phone == phone } ?: throw ApiFailure("请重新获取验证码")
        val query = params(phone) + mapOf("verifyCode" to code,"channel" to "0","type" to "1",
            "weiXinUser" to "","sign" to challenge.proof(code+"01"))
        val result = request("/v1/account/secureLoginByPhone",query,post=true)
        if (result.authorization.isBlank()) throw ApiFailure("丰巢登录失败，请检查短信验证码")
        pending = null
        CarrierCredentials.login(context,channel,phone,result.authorization)
    }

    suspend fun parcels(): List<Parcel> {
        val account = CarrierCredentials.read(context,channel) ?: throw CarrierSessionRequired(channel)
        if (SessionLedger.state(context,channel,account.id) == AccountState.EXPIRED) throw CarrierSessionRequired(channel)
        val response = request("/post/mobilePick/queryWaitPick",mapOf("channelCode" to "ANDROID_FC_APP"),account=account,retry=true)
        val cabinets = response.json.optJSONObject("data")?.optJSONArray("cabinets") ?: throw ApiFailure("丰巢未返回柜件列表")
        return LockerParser.parcels(array(cabinets))
    }
}

// Android's RSA KeyFactory accepts SubjectPublicKeyInfo. Some responses contain only PKCS#1.
internal fun lockerPublicKey(pem: String): PublicKey {
    val raw = Base64.getMimeDecoder().decode(pem.lines().filterNot { it.trim().startsWith("-----") }.joinToString(""))
    require(raw.size in 64..8192)
    val factory = KeyFactory.getInstance("RSA")
    fun wrap(tag: Int, body: ByteArray): ByteArray {
        val size = body.size
        val length = when {
            size < 128 -> byteArrayOf(size.toByte())
            size < 256 -> byteArrayOf(0x81.toByte(),size.toByte())
            else -> byteArrayOf(0x82.toByte(),(size shr 8).toByte(),size.toByte())
        }
        return byteArrayOf(tag.toByte()) + length + body
    }
    return try { factory.generatePublic(X509EncodedKeySpec(raw)) }
    catch (_: java.security.spec.InvalidKeySpecException) {
        val rsa = Base64.getDecoder().decode("MA0GCSqGSIb3DQEBAQUA")
        val info = wrap(0x30,rsa + wrap(3,byteArrayOf(0) + raw))
        factory.generatePublic(X509EncodedKeySpec(info))
    }
}
