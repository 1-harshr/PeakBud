package com.harsh.peakbud.platform

import android.os.StatFs
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.Paths
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.locks.ReentrantLock
import okio.BufferedSource
import okio.FileSystem
import okio.Path
import okio.buffer
import okio.source

actual fun formatString(pattern: String, vararg args: Any?): String = String.format(pattern, *args)
actual fun formatUs(pattern: String, vararg args: Any?): String = String.format(Locale.US, pattern, *args)

actual val fileSystem: FileSystem = FileSystem.SYSTEM

actual fun usableSpace(path: Path): Long = path.toFile().usableSpace.takeIf { it > 0 }
    ?: runCatching { StatFs(path.toString()).availableBytes }.getOrDefault(0L)

actual fun hardLink(source: Path, target: Path): Boolean =
    runCatching { Files.createLink(Paths.get(target.toString()), Paths.get(source.toString())) }.isSuccess

actual class Lock actual constructor() {
    private val lock = ReentrantLock()
    actual fun lock() = lock.lock()
    actual fun unlock() = lock.unlock()
}

actual fun parseUrl(address: String): ParsedUrl {
    val url = runCatching { URL(address) }.getOrElse { throw IllegalArgumentException("Invalid URL", it) }
    return ParsedUrl(url.toString(), url.protocol, url.host, url.userInfo, url.path)
}

actual fun resolveUrl(base: String, location: String): String = URL(URL(base), location).toString()

actual fun todayIsoDate(): String = LocalDate.now().toString()

/** Wraps HttpURLConnection; tests pass their own [connect] to serve fake connections. */
class JvmHttpConnector(/** Return finished connections to the JDK's keep-alive pool instead of closing them. */
                       private val keepAlive: Boolean = false,
                       private val connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }) : HttpConnector {
    override fun open(url: String, headers: Map<String, String>, connectTimeoutMs: Int, readTimeoutMs: Int): HttpConnection {
        val connection = connect(URL(url))
        connection.instanceFollowRedirects = false
        connection.connectTimeout = connectTimeoutMs
        connection.readTimeout = readTimeoutMs
        headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
        return object : HttpConnection {
            override val responseCode: Int get() = connection.responseCode
            override fun header(name: String): String? = connection.getHeaderField(name)
            override val body: BufferedSource by lazy { connection.inputStream.source().buffer().also { opened = it } }
            private var opened: BufferedSource? = null
            // Not close(): that may wait for the very answer being given up on.
            override fun abort() = connection.disconnect()
            override fun close() {
                if (!keepAlive) return connection.disconnect()
                // A connection goes back to the pool only once its response has been read to the end and closed.
                try {
                    val source = opened
                    if (source != null) { if (source.exhausted()) source.close() else connection.disconnect() }
                    else if (connection.responseCode >= 400) connection.errorStream?.use { it.readBytes() }
                    else connection.disconnect()
                } catch (_: java.io.IOException) { connection.disconnect() }
            }
        }
    }
}

actual fun platformHttp(): HttpConnector = JvmHttpConnector()
actual fun platformTileHttp(): HttpConnector = JvmHttpConnector(keepAlive = true)

actual val isIos: Boolean = false
