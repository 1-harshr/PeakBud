package com.harsh.peakbud.platform

import platform.UIKit.UIApplication
import platform.UIKit.UIBackgroundTaskIdentifier
import platform.UIKit.UIBackgroundTaskInvalid
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/**
 * iOS gives an app that leaves the screen some extra time (usually a few minutes) to finish what it was doing, if
 * asked: a short switch to another app then doesn't stop a download. When the time runs out iOS suspends the app, and
 * the download is reported as interrupted ([interrupted]) rather than as a connection problem. Called on the main thread.
 */
internal class IosBackgroundWork(name: String) : BackgroundWork {
    private var task: UIBackgroundTaskIdentifier = UIBackgroundTaskInvalid
    private var expired = false
    override val interrupted: Boolean get() = expired

    init {
        val application = UIApplication.sharedApplication
        task = application.beginBackgroundTaskWithName(name) {
            // Out of time: iOS suspends the app once this returns, cutting the transfer off.
            expired = true
            end()
        }
    }

    private fun end() {
        if (task == UIBackgroundTaskInvalid) return
        UIApplication.sharedApplication.endBackgroundTask(task)
        task = UIBackgroundTaskInvalid
    }

    override fun finish() = dispatch_async(dispatch_get_main_queue()) { end() }
}
