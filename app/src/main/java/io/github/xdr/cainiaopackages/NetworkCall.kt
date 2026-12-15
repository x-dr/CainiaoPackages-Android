package io.github.xdr.cainiaopackages

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resumeWithException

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
