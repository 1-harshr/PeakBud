package com.harsh.peakbud.platform

/**
 * Keeps a user-started download going while the app is in the background: a foreground service with a progress
 * notification on Android (without one, Android cuts a background app off the network), background time on iOS.
 * Call [finish] when the work ends, however it ends.
 */
interface BackgroundWork {
    /** The latest progress line, for the notification. Cheap to call often. */
    fun update(text: String) {}
    /**
     * True once the system stopped protecting the work while the app was out of sight (iOS background time ran out,
     * Android refused or ended the foreground service): a failure after that is the interruption, not the network.
     */
    val interrupted: Boolean get() = false
    fun finish() {}
}

/** Labels for [PlatformServices.beginBackgroundWork], already in the person's language. */
data class BackgroundWorkText(val title: String, val channel: String)

object NoBackgroundWork : BackgroundWork
