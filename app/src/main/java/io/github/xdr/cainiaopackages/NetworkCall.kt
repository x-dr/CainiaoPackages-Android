package io.github.xdr.cainiaopackages

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resumeWithException

internal const val MOBILE_BROWSER_UA =
    "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

/** Only idempotent reads may retry once on transient network or 5xx gateway faults. Never retry TLS/SSL or auth. */
internal object ReadPolicy {
    fun retryableHttp(code: Int): Boolean = code in setOf(502, 503, 504)
    fun retryableError(error: Throwable): Boolean = when (error) {
        is CancellationException, is SSLException -> false
        is SocketTimeoutException, is ConnectException, is EOFException, is SocketException -> true
        else -> false
    }
}

/** Cancel the actual HTTP call when a request or channel deadline is cancelled. */
internal suspend fun Call.awaitResponse():Response=suspendCancellableCoroutine{continuation->
    continuation.invokeOnCancellation{cancel()}
    enqueue(object:Callback{
        override fun onFailure(call:Call,e:IOException){continuation.resumeWithException(e)}
        override fun onResponse(call:Call,response:Response){
            continuation.resume(response){_,value,_->value.close()}
        }
    })
}

internal suspend fun OkHttpClient.executeRead(request: Request, retry: Boolean): Response {
    var retried = false
    while (true) {
        coroutineContext.ensureActive()
        try {
            val response = newCall(request).awaitResponse()
            coroutineContext.ensureActive()
            if (retry && !retried && ReadPolicy.retryableHttp(response.code)) {
                response.close()
                retried = true
                delay(800)
                continue
            }
            return response
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            if (!retry || retried || !ReadPolicy.retryableError(e)) throw e
            retried = true
            delay(800)
        }
    }
}
