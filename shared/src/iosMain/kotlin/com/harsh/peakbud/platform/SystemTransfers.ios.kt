package com.harsh.peakbud.platform

import com.harsh.peakbud.telemetry.Telemetry
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import okio.Path
import okio.Path.Companion.toPath
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSThread
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLSessionDownloadDelegateProtocol
import platform.Foundation.NSURLSessionDownloadTask
import platform.Foundation.NSURLSessionTask
import platform.Foundation.setValue
import platform.darwin.DISPATCH_TIME_FOREVER
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_semaphore_create
import platform.darwin.dispatch_semaphore_signal
import platform.darwin.dispatch_semaphore_wait

actual fun systemTransfers(): SystemTransfers? = BackgroundTransfers

/**
 * Called by the app delegate when iOS wakes the app because background transfers ended
 * (application(_:handleEventsForBackgroundURLSession:completionHandler:)): [done] runs once the events are delivered.
 */
fun handleBackgroundTransferEvents(identifier: String, done: () -> Unit) {
    if (identifier != BackgroundTransfers.IDENTIFIER) { done(); return }
    BackgroundTransfers.wake(done)
}

/**
 * Downloads in a background URLSession: iOS's own download daemon runs them, so they go on while the app is suspended,
 * and finish even if iOS ends the app; the next launch receives them. A task's description holds its address, target
 * file and size limit, so transfers that ended while the app was gone still land in the right place.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private object BackgroundTransfers : SystemTransfers {
    const val IDENTIFIER = "com.harsh.peakbud.transfers"
    private const val POLL_S = 0.2
    /** As long as the app's own downloads wait for a server that doesn't answer. */
    private const val STALLED_S = 30.0

    private class Entry(val target: Path, val maxBytes: Long) {
        @kotlin.concurrent.Volatile var result: TransferResult? = null
        @kotlin.concurrent.Volatile var received = 0L
        @kotlin.concurrent.Volatile var expected: Long? = null
        var task: NSURLSessionTask? = null
        /** The task's taskIdentifier: the delegate is handed a new Kotlin wrapper of the same task, so compare these. */
        var taskId = 0uL
    }

    private val lock = Lock()
    private val entries = HashMap<String, Entry>()
    private var wakeDone: (() -> Unit)? = null
    /** Bytes received by all transfers together: the system decides their order, so a waiting one isn't stuck while others move. */
    @kotlin.concurrent.Volatile private var activity = 0L

    private val delegate = Delegate()
    private val session: NSURLSession by lazy {
        val configuration = NSURLSessionConfiguration.backgroundSessionConfigurationWithIdentifier(IDENTIFIER).apply {
            sessionSendsLaunchEvents = true
            discretionary = false
            HTTPShouldSetCookies = false
            requestCachePolicy = NSURLRequestReloadIgnoringLocalCacheData
            timeoutIntervalForResource = 24.0 * 3600
        }
        val queue = NSOperationQueue().apply { maxConcurrentOperationCount = 1 }
        NSURLSession.sessionWithConfiguration(configuration, delegate, queue).also { session ->
            // Transfers still running from an earlier launch: adopt them rather than start them again.
            val ready = dispatch_semaphore_create(0)
            session.getTasksWithCompletionHandler { _, _, downloads ->
                lock.withLock {
                    downloads.orEmpty().forEach { task ->
                        val download = task as? NSURLSessionTask ?: return@forEach
                        val (address, entry) = describe(download) ?: return@forEach
                        if (address !in entries) entries[address] = entry.also { it.task = download; it.taskId = download.taskIdentifier }
                    }
                }
                dispatch_semaphore_signal(ready)
            }
            // The completion runs on the session's queue, never this thread; don't block the main thread on it.
            if (!NSThread.isMainThread) dispatch_semaphore_wait(ready, DISPATCH_TIME_FOREVER)
        }
    }

    private fun description(address: String, entry: Entry) = "$address\n${entry.target}\n${entry.maxBytes}"

    private fun describe(task: NSURLSessionTask): Pair<String, Entry>? {
        val parts = task.taskDescription?.split('\n')?.takeIf { it.size == 3 } ?: return null
        val limit = parts[2].toLongOrNull() ?: return null
        return parts[0] to Entry(parts[1].toPath(), limit)
    }

    fun wake(done: () -> Unit) {
        lock.withLock { wakeDone = done }
        session  // delivers the waiting events to the delegate
    }

    override fun enqueue(address: String, target: Path, maxBytes: Long) {
        val session = session
        lock.withLock {
            val known = entries[address]
            if (known != null && (known.result == null || known.result == TransferResult.Done && target.isFile)) return
            val url = NSURL.URLWithString(address) ?: return
            val request = NSMutableURLRequest.requestWithURL(url, NSURLRequestReloadIgnoringLocalCacheData, 60.0)
            request.setValue("identity", forHTTPHeaderField = "Accept-Encoding")
            val entry = Entry(target, maxBytes)
            val task = session.downloadTaskWithRequest(request)
            task.taskDescription = description(address, entry)
            entry.task = task
            entry.taskId = task.taskIdentifier
            entries[address] = entry
            task.resume()
        }
    }

    override fun await(address: String, checkpoint: () -> Unit, progress: (Long, Long?) -> Unit): TransferResult {
        session
        val entry = lock.withLock { entries[address] } ?: return TransferResult.Unknown
        var reported = -1L
        // Counted in rounds, not by the clock, so time the app spent suspended isn't taken for a lost connection.
        var idle = 0; var seen = activity
        while (true) {
            checkpoint()
            // Saved already (also by a transfer an earlier launch queued): done, whatever the bookkeeping says.
            if (entry.result == null && entry.target.isFile) entry.result = TransferResult.Done
            entry.result?.let { result ->
                // A failure is handled once: a retry then downloads it directly.
                if (result != TransferResult.Done) lock.withLock { if (entries[address] === entry) entries.remove(address) }
                return result
            }
            if (entry.received != reported) { reported = entry.received; progress(entry.received, entry.expected) }
            if (activity != seen) { seen = activity; idle = 0 }
            else if (++idle * POLL_S >= STALLED_S) { cancel(address); return TransferResult.Stalled }
            NSThread.sleepForTimeInterval(POLL_S)
        }
    }

    override fun cancel(address: String) {
        val entry = lock.withLock { entries.remove(address) } ?: return
        entry.task?.cancel()
    }

    /** Called on the session's own queue, one event at a time. */
    private fun entryFor(task: NSURLSessionTask): Entry? {
        val (address, described) = describe(task) ?: return null
        return lock.withLock {
            val known = entries[address]
            when {
                known?.taskId == task.taskIdentifier -> known
                // A late word from a cancelled transfer must not take the place of the one started since.
                known != null -> described
                else -> described.also { it.task = task; it.taskId = task.taskIdentifier; entries[address] = it }
            }
        }
    }

    private class Delegate : NSObject(), NSURLSessionDownloadDelegateProtocol {
        override fun URLSession(session: NSURLSession, downloadTask: NSURLSessionDownloadTask, didWriteData: Long,
                                totalBytesWritten: Long, totalBytesExpectedToWrite: Long) {
            val entry = entryFor(downloadTask) ?: return
            entry.received = totalBytesWritten
            activity += didWriteData
            entry.expected = totalBytesExpectedToWrite.takeIf { it > 0 }
            if (totalBytesWritten > entry.maxBytes || totalBytesExpectedToWrite > entry.maxBytes) downloadTask.cancel()
        }

        override fun URLSession(session: NSURLSession, downloadTask: NSURLSessionDownloadTask, didFinishDownloadingToURL: NSURL) {
            val entry = entryFor(downloadTask) ?: return
            val response = downloadTask.response as? NSHTTPURLResponse
            val status = response?.statusCode?.toInt() ?: 0
            val encoding = response?.allHeaderFields?.entries?.firstOrNull { (key, _) -> (key as? String)?.equals("Content-Encoding", true) == true }?.value as? String
            if (status != 200) { entry.result = TransferResult.Refused(status); return }
            if (encoding != null && !encoding.equals("identity", true)) { entry.result = TransferResult.Unknown; return }
            // The file is deleted when this returns: move it into place now.
            val manager = NSFileManager.defaultManager
            val source = didFinishDownloadingToURL.path ?: run { entry.result = TransferResult.Unknown; return }
            val size = (manager.attributesOfItemAtPath(source, null)?.get(NSFileSize) as? Number)?.toLong() ?: -1
            if (size <= 0 || size > entry.maxBytes) { entry.result = TransferResult.Unknown; return }
            val target = entry.target.toString()
            val staged = "$target.system"
            manager.removeItemAtPath(staged, null)
            val moved = manager.moveItemAtPath(source, staged, null) && staged.toPath().renameTo(entry.target)
            entry.received = size
            entry.result = if (moved) TransferResult.Done else TransferResult.Unknown
        }

        override fun URLSession(session: NSURLSession, task: NSURLSessionTask, willPerformHTTPRedirection: NSHTTPURLResponse,
                                newRequest: NSURLRequest, completionHandler: (NSURLRequest?) -> Unit) {
            // Only HTTPS hops, as the app's own downloader allows.
            completionHandler(newRequest.takeIf { it.URL?.scheme == "https" && it.URL?.user == null })
        }

        override fun URLSession(session: NSURLSession, task: NSURLSessionTask, didCompleteWithError: NSError?) {
            val entry = entryFor(task) ?: return
            if (didCompleteWithError != null && entry.result == null) {
                Telemetry.log("background transfer failed: ${didCompleteWithError.code}")
                entry.result = TransferResult.Unknown
            }
            if (entry.result == null) entry.result = TransferResult.Unknown
        }

        override fun URLSessionDidFinishEventsForBackgroundURLSession(session: NSURLSession) {
            val done = lock.withLock { wakeDone.also { wakeDone = null } } ?: return
            dispatch_async(dispatch_get_main_queue()) { done() }
        }
    }
}
