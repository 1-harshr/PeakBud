package com.harsh.peakbud.platform

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * A place another app sent: a geo: link or shared text on Android, a peakbud: link on iOS. Held in memory only, until a
 * screen is ready to open "Choose a spot" with it. Nothing is looked up or downloaded until the person taps there.
 */
object IncomingLinks {
    private const val MAX_LENGTH = 4_096
    private val waiting = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> get() = waiting

    /** An open photo is asking where it was taken: the next place is the answer, so the app's own screens leave it alone. */
    val photoAsks = MutableStateFlow(false)

    fun offer(text: String?) { text?.trim()?.take(MAX_LENGTH)?.takeIf { it.isNotEmpty() }?.let { waiting.value = it } }
    fun taken() { waiting.value = null }
}
