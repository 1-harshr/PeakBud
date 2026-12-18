package com.harsh.peakbud.platform

import kotlin.time.Clock
import kotlin.time.TimeSource
import okio.FileSystem
import okio.Path

/** Wall-clock time, like System.currentTimeMillis(). */
fun currentTimeMillis(): Long = Clock.System.now().toEpochMilliseconds()

private val processStart = TimeSource.Monotonic.markNow()

/** Monotonic time since an arbitrary fixed point, like SystemClock.elapsedRealtime() or System.nanoTime(). */
fun monotonicNanos(): Long = processStart.elapsedNow().inWholeNanoseconds
fun monotonicMillis(): Long = monotonicNanos() / 1_000_000

/** The device file system (okio FileSystem.SYSTEM). */
expect val fileSystem: FileSystem

/** Bytes free for this app at [path], like File.usableSpace. */
expect fun usableSpace(path: Path): Long

/** A second name for [source] at [target] without copying bytes; false if the file system cannot. */
expect fun hardLink(source: Path, target: Path): Boolean

/** A reentrant mutual-exclusion lock, standing in for the JVM's synchronized blocks. */
expect class Lock() {
    fun lock()
    fun unlock()
}

inline fun <T> Lock.withLock(block: () -> T): T {
    lock()
    try { return block() } finally { unlock() }
}

/** The parts of a URL the downloaders check. */
data class ParsedUrl(val text: String, val scheme: String, val host: String?, val userInfo: String?, val path: String)

/** Parses an absolute URL; throws IllegalArgumentException when it is not one. */
expect fun parseUrl(address: String): ParsedUrl

/** Resolves a redirect [location] against [base], like java.net.URL(base, location). */
expect fun resolveUrl(base: String, location: String): String

/** Today's date in the phone's time zone, ISO-8601 (2026-01-31), like LocalDate.now().toString(). */
expect fun todayIsoDate(): String

/** True on iOS; picks iOS wording from shared/strings/strings-ios.xml. */
expect val isIos: Boolean

/** application/x-www-form-urlencoded, like URLEncoder.encode(value, "UTF-8"). */
fun formUrlEncode(value: String): String = buildString {
    for (byte in value.encodeToByteArray()) {
        val c = byte.toInt() and 0xff
        when {
            c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code || c in '0'.code..'9'.code || c == '-'.code || c == '_'.code ||
                c == '.'.code || c == '*'.code -> append(c.toChar())
            c == ' '.code -> append('+')
            else -> append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
        }
    }
}
