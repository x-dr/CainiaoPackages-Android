package io.github.xdr.cainiaopackages

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

internal data class RefreshRequest(val accounts: Map<Channel,String>, val only: Channel?, val full: Boolean) {
    fun covers(other: RefreshRequest) = accounts == other.accounts && (only == null || only == other.only) && (full || !other.full)
}

/** A foreground refresh may join a WorkManager refresh. Each caller owns only its observer. */
internal class RefreshCoordinator {
    private class Flight(val request: RefreshRequest) {
        val result = CompletableDeferred<Snapshot>()
        val progress = MutableStateFlow<Snapshot?>(null)
    }
    private val flights = mutableListOf<Flight>()

    suspend fun run(request: RefreshRequest, progress: suspend (Snapshot) -> Unit,
                    work: suspend ((Snapshot) -> Unit) -> Snapshot): Snapshot {
        while (true) {
            coroutineContext.ensureActive()
            val (flight,owner) = synchronized(flights) {
                val active = flights.firstOrNull { !it.result.isCompleted && it.request.covers(request) }
                if (active != null) active to false else Flight(request).also(flights::add) to true
            }
            try {
                return coroutineScope {
                    val observer = launch { flight.progress.filterNotNull().collect { progress(it) } }
                    try {
                        if (owner) {
                            val result = work { flight.progress.value = it }
                            flight.result.complete(result)
                            result
                        } else flight.result.await()
                    } finally { observer.cancel() }
                }
            } catch (e: Throwable) {
                if (owner) flight.result.completeExceptionally(e)
                if (owner || e !is CancellationException) throw e
                // The initiating activity/worker stopped. Retry only if this caller is still active.
                coroutineContext.ensureActive()
            } finally {
                if (owner) synchronized(flights) { flights.remove(flight) }
            }
        }
    }
}
