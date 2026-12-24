package com.harsh.peakbud.data.online

import com.harsh.peakbud.platform.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import okio.use

/**
 * The online view's requests, which block a thread each for as long as a weak connection makes them wait. They run on
 * at most [threads] threads of their own, never on those the rest of the app shares (saving a setting needs one). A
 * caller that is cancelled is free at once: its request is given up, and one not yet begun never starts.
 */
internal class OnlineRequests(private val http: HttpConnector, threads: Int) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(threads))

    /** Asks for [url] and hands the answer to [read], which calls its checkpoint while it goes through the body. */
    suspend fun <T> get(url: String, connectTimeoutMs: Int, readTimeoutMs: Int, read: (HttpConnection, checkpoint: () -> Unit) -> T): T {
        val lock = Lock()
        var open: HttpConnection? = null
        val request = scope.async {
            http.open(url, mapOf("User-Agent" to USER_AGENT), connectTimeoutMs, readTimeoutMs).use { connection ->
                lock.withLock { open = connection }
                ensureActive()
                read(connection) { ensureActive() }
            }
        }
        try { return request.await() }
        catch (cancelled: CancellationException) {
            request.cancel()
            lock.withLock { open }?.let { runCatching { it.abort() } }
            throw cancelled
        }
    }

    private companion object { const val USER_AGENT = "PeakBud/1.0 (online view)" }
}
