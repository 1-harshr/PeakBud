package com.harsh.peakbud.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.Buffer
import okio.BufferedSource
import okio.IOException
import okio.Source
import okio.Timeout
import okio.buffer
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData
import platform.Foundation.NSURLResponse
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLSessionDataDelegateProtocol
import platform.Foundation.NSURLSessionDataTask
import platform.Foundation.NSURLSessionResponseAllow
import platform.Foundation.NSURLSessionResponseDisposition
import platform.Foundation.NSURLSessionTask
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.setValue
import platform.darwin.NSObject
import platform.posix.memcpy

actual fun platformHttp(): HttpConnector = UrlSessionConnector
actual fun platformTileHttp(): HttpConnector = SharedSessionConnector

/**
 * Small fetches over one long-lived NSURLSession, so its connections (and their TLS sessions) are reused between
 * requests. Each body is collected whole by the completion handler; terrain tiles are at most a megabyte.
 */
@OptIn(ExperimentalForeignApi::class)
private object SharedSessionConnector : HttpConnector {
    private val session: NSURLSession by lazy {
        val configuration = NSURLSessionConfiguration.ephemeralSessionConfiguration.apply {
            HTTPShouldSetCookies = false
            HTTPMaximumConnectionsPerHost = 32
        }
        NSURLSession.sessionWithConfiguration(configuration)
    }

    override fun open(url: String, headers: Map<String, String>, connectTimeoutMs: Int, readTimeoutMs: Int): HttpConnection {
        val address = NSURL.URLWithString(url) ?: throw IllegalArgumentException("Invalid URL")
        val request = NSMutableURLRequest.requestWithURL(address, NSURLRequestReloadIgnoringLocalCacheData, maxOf(connectTimeoutMs, readTimeoutMs) / 1000.0)
        headers.forEach { (name, value) -> request.setValue(value, forHTTPHeaderField = name) }
        val result = CompletableDeferred<Triple<ByteArray?, NSHTTPURLResponse?, String?>>()
        val task = session.dataTaskWithRequest(request) { data: NSData?, response: NSURLResponse?, error: NSError? ->
            val bytes = data?.let { ByteArray(it.length.toInt()).also { out -> if (out.isNotEmpty()) out.usePinned { pinned -> memcpy(pinned.addressOf(0), it.bytes, it.length) } } }
            result.complete(Triple(bytes, response as? NSHTTPURLResponse, error?.localizedDescription))
        }
        task.resume()
        return object : HttpConnection {
            // Waited for here rather than in open(), so abort() has a connection to end.
            private val answer: Pair<ByteArray?, NSHTTPURLResponse> by lazy {
                val (bytes, response, error) = try {
                    runBlocking { withTimeout(connectTimeoutMs.toLong() + readTimeoutMs) { result.await() } }
                } catch (_: kotlinx.coroutines.TimeoutCancellationException) { abort(); throw IOException("Connection timed out") }
                if (error != null || response == null) throw IOException(error ?: "Not an HTTP response")
                bytes to response
            }
            override val responseCode: Int get() = answer.second.statusCode.toInt()
            override fun header(name: String): String? = answer.second.allHeaderFields.entries
                .firstOrNull { (key, _) -> (key as? String)?.equals(name, ignoreCase = true) == true }?.value as? String
            override val body: BufferedSource by lazy { Buffer().write(answer.first ?: ByteArray(0)) }
            override fun abort() { task.cancel(); result.complete(Triple(null, null, "Cancelled")) }
            override fun close() { if (!result.isCompleted) abort() }
        }
    }
}

/**
 * Blocking HTTP over NSURLSession for the shared downloaders, which run on Dispatchers.IO. Redirects are refused so the
 * caller can vet every hop, and the body streams through a channel rather than being held in memory.
 */
private object UrlSessionConnector : HttpConnector {
    override fun open(url: String, headers: Map<String, String>, connectTimeoutMs: Int, readTimeoutMs: Int): HttpConnection {
        val address = NSURL.URLWithString(url) ?: throw IllegalArgumentException("Invalid URL")
        val request = NSMutableURLRequest.requestWithURL(address, NSURLRequestReloadIgnoringLocalCacheData, maxOf(connectTimeoutMs, readTimeoutMs) / 1000.0)
        headers.forEach { (name, value) -> request.setValue(value, forHTTPHeaderField = name) }
        val exchange = Exchange(readTimeoutMs.toLong())
        val delegate = SessionDelegate(exchange)
        val configuration = NSURLSessionConfiguration.ephemeralSessionConfiguration.apply {
            timeoutIntervalForRequest = readTimeoutMs / 1000.0
            HTTPShouldSetCookies = false
        }
        val queue = NSOperationQueue().apply { maxConcurrentOperationCount = 1 }
        val session = NSURLSession.sessionWithConfiguration(configuration, delegate, queue)
        exchange.session = session
        session.dataTaskWithRequest(request).also { exchange.task = it }.resume()
        return exchange
    }
}

/** NSURLSession callbacks, forwarded to the [Exchange] that the downloader reads from. */
@OptIn(ExperimentalForeignApi::class)
private class SessionDelegate(private val exchange: Exchange) : NSObject(), NSURLSessionDataDelegateProtocol {
    private val response get() = exchange.response
    private val chunks get() = exchange.chunks

    override fun URLSession(session: NSURLSession, dataTask: NSURLSessionDataTask, didReceiveResponse: NSURLResponse,
                            completionHandler: (NSURLSessionResponseDisposition) -> Unit) {
        (didReceiveResponse as? NSHTTPURLResponse)?.let { response.complete(it) }
            ?: response.completeExceptionally(IOException("Not an HTTP response"))
        completionHandler(NSURLSessionResponseAllow)
    }

    override fun URLSession(session: NSURLSession, dataTask: NSURLSessionDataTask, didReceiveData: NSData) {
        val bytes = ByteArray(didReceiveData.length.toInt())
        if (bytes.isNotEmpty()) bytes.usePinned { memcpy(it.addressOf(0), didReceiveData.bytes, didReceiveData.length) }
        chunks.trySend(bytes)
    }

    override fun URLSession(session: NSURLSession, task: NSURLSessionTask, willPerformHTTPRedirection: NSHTTPURLResponse,
                            newRequest: NSURLRequest, completionHandler: (NSURLRequest?) -> Unit) {
        completionHandler(null)  // deliver the 3xx itself
    }

    override fun URLSession(session: NSURLSession, task: NSURLSessionTask, didCompleteWithError: NSError?) {
        val failure = didCompleteWithError?.let { IOException(it.localizedDescription) }
        if (failure != null) response.completeExceptionally(failure)
        chunks.trySend(failure ?: END)
        chunks.close()
        session.finishTasksAndInvalidate()
    }
}

private class Exchange(private val readTimeoutMs: Long) : HttpConnection {
    var session: NSURLSession? = null
    var task: NSURLSessionTask? = null
    val response = CompletableDeferred<NSHTTPURLResponse>()
    val chunks = Channel<Any>(Channel.UNLIMITED)  // ByteArray chunks, then END or an IOException

    override val responseCode: Int get() = awaitResponse().statusCode.toInt()

    override fun header(name: String): String? {
        val headers = awaitResponse().allHeaderFields
        return headers.entries.firstOrNull { (key, _) -> (key as? String)?.equals(name, ignoreCase = true) == true }?.value as? String
    }

    private fun awaitResponse(): NSHTTPURLResponse = blocking(readTimeoutMs + 5_000) { response.await() }

    /** Waits on this (background) thread; a timeout is an I/O failure, not a coroutine cancellation. */
    private fun <T> blocking(timeoutMs: Long, block: suspend () -> T): T = runBlocking {
        try { withTimeout(timeoutMs) { block() } }
        catch (_: kotlinx.coroutines.TimeoutCancellationException) { close(); throw IOException("Connection timed out") }
    }

    override val body: BufferedSource by lazy {
        awaitResponse()
        object : Source {
            private var pending: ByteArray? = null
            private var offset = 0
            private var done = false
            override fun read(sink: Buffer, byteCount: Long): Long {
                while (true) {
                    pending?.let { chunk ->
                        val count = minOf(byteCount, (chunk.size - offset).toLong()).toInt()
                        sink.write(chunk, offset, count)
                        offset += count
                        if (offset == chunk.size) { pending = null; offset = 0 }
                        return count.toLong()
                    }
                    if (done) return -1
                    val next = blocking(readTimeoutMs) { chunks.receiveCatching().getOrNull() }
                    when (next) {
                        is ByteArray -> if (next.isNotEmpty()) pending = next
                        is IOException -> throw next
                        else -> done = true
                    }
                }
            }
            override fun timeout(): Timeout = Timeout.NONE
            override fun close() = this@Exchange.close()
        }.buffer()
    }

    override fun close() {
        task?.cancel()
        session?.invalidateAndCancel()
        chunks.close()
    }

}

private object END
