package com.harsh.peakbud.platform

import okio.BufferedSource
import okio.Closeable

/** One blocking HTTP GET exchange. Redirects are never followed: the caller checks every hop. */
interface HttpConnection : Closeable {
    /** Waits for the response headers. */
    val responseCode: Int
    /** A response header, case-insensitive; null when absent. */
    fun header(name: String): String?
    /** The response body. Reads block; closing the connection aborts it. */
    val body: BufferedSource
    /** Gives up on the exchange from another thread, so the one waiting for it comes free. */
    fun abort() = close()
}

/** Opens [HttpConnection]s. Calls block, so run them on Dispatchers.IO. */
fun interface HttpConnector {
    fun open(url: String, headers: Map<String, String>, connectTimeoutMs: Int, readTimeoutMs: Int): HttpConnection
}

/** HttpURLConnection on Android, NSURLSession on iOS. */
expect fun platformHttp(): HttpConnector

/**
 * For many small fetches from one host (online terrain tiles): connections stay open between requests, so each fetch
 * after the first skips the TLS handshake (half a second from India to the tile bucket in Virginia). Bodies are small
 * and may be held in memory; redirects may be followed by the platform.
 */
expect fun platformTileHttp(): HttpConnector
