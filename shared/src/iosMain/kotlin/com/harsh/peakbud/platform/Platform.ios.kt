package com.harsh.peakbud.platform

import platform.Foundation.NSLocale
import platform.Foundation.currentLocale
import platform.Foundation.decimalSeparator
import platform.Foundation.groupingSeparator
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import okio.FileSystem
import okio.Path
import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarUnitDay
import platform.Foundation.NSCalendarUnitMonth
import platform.Foundation.NSCalendarUnitYear
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSNumber
import platform.Foundation.NSRecursiveLock
import platform.Foundation.NSURL

actual fun formatString(pattern: String, vararg args: Any?): String {
    val locale = NSLocale.currentLocale
    return formatPattern(pattern, *args, decimal = locale.decimalSeparator.firstOrNull() ?: '.', grouping = locale.groupingSeparator?.firstOrNull() ?: ',')
}
actual fun formatUs(pattern: String, vararg args: Any?): String = formatPattern(pattern, *args)

actual val fileSystem: FileSystem = FileSystem.SYSTEM

@OptIn(ExperimentalForeignApi::class)
actual fun usableSpace(path: Path): Long {
    // Prefer the "important usage" figure, which counts space iOS can free by purging caches.
    val url = NSURL.fileURLWithPath(path.toString())
    val important = runCatching {
        (url.resourceValuesForKeys(listOf(platform.Foundation.NSURLVolumeAvailableCapacityForImportantUsageKey), null)
            ?.get(platform.Foundation.NSURLVolumeAvailableCapacityForImportantUsageKey) as? NSNumber)?.longLongValue
    }.getOrNull()
    if (important != null && important > 0) return important
    val attributes = NSFileManager.defaultManager.attributesOfFileSystemForPath(path.toString(), null) ?: return 0
    return (attributes[NSFileSystemFreeSize] as? NSNumber)?.longLongValue ?: 0
}

@OptIn(ExperimentalForeignApi::class)
actual fun hardLink(source: Path, target: Path): Boolean =
    NSFileManager.defaultManager.linkItemAtPath(source.toString(), toPath = target.toString(), error = null)

actual class Lock actual constructor() {
    private val lock = NSRecursiveLock()
    actual fun lock() = lock.lock()
    actual fun unlock() = lock.unlock()
}

actual fun parseUrl(address: String): ParsedUrl {
    val url = NSURL.URLWithString(address) ?: throw IllegalArgumentException("Invalid URL")
    val scheme = url.scheme ?: throw IllegalArgumentException("Invalid URL")
    val userInfo = listOfNotNull(url.user, url.password).takeIf { it.isNotEmpty() }?.joinToString(":")
    return ParsedUrl(url.absoluteString ?: address, scheme.lowercase(), url.host, userInfo, url.path ?: "")
}

actual fun resolveUrl(base: String, location: String): String {
    val baseUrl = NSURL.URLWithString(base) ?: throw IllegalArgumentException("Invalid URL")
    return NSURL.URLWithString(location, relativeToURL = baseUrl)?.absoluteString ?: throw IllegalArgumentException("Invalid redirect")
}

actual fun todayIsoDate(): String {
    val parts = NSCalendar.currentCalendar.components(NSCalendarUnitYear or NSCalendarUnitMonth or NSCalendarUnitDay, NSDate())
    return "${parts.year.toString().padStart(4, '0')}-${parts.month.toString().padStart(2, '0')}-${parts.day.toString().padStart(2, '0')}"
}

actual val isIos: Boolean = true
