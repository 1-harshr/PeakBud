package com.harsh.peakbud.platform

import okio.Path

/** How a transfer handed to the system ended (see [SystemTransfers.await]). */
sealed interface TransferResult {
    /** Saved at the target the transfer was queued with. */
    data object Done : TransferResult
    /** The server answered [status] instead of the file. */
    data class Refused(val status: Int) : TransferResult
    /** Not handed to the system, or it failed on the way: download it directly instead. */
    data object Unknown : TransferResult
    /** Nothing has arrived for a while: there is no usable connection. The system would wait for one for hours. */
    data object Stalled : TransferResult
}

/**
 * Transfers the operating system carries on while the app is suspended: iOS stops a backgrounded app after about half a
 * minute, and its own transfers with it, but a background URLSession keeps downloading. Each install hands all its files
 * over at the start ([enqueue]), then takes them one by one ([await]) when it gets to them, so leaving the app for a while
 * no longer pauses a download. Null on Android, where a foreground service keeps the app's own process running instead.
 */
interface SystemTransfers {
    /** Queues [address], to be saved as [target]; does nothing when it is already queued. */
    fun enqueue(address: String, target: Path, maxBytes: Long)
    /** Waits until [address] (queued with [enqueue]) ends, reporting bytes received and expected. */
    fun await(address: String, checkpoint: () -> Unit, progress: (Long, Long?) -> Unit): TransferResult
    /** Stops [address] if it is still running and forgets it. */
    fun cancel(address: String)
}

expect fun systemTransfers(): SystemTransfers?
