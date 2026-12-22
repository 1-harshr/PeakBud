package com.harsh.peakbud

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.ComposeUIViewController
import com.harsh.peakbud.ui.splash.LaunchSplash
import platform.Foundation.NSBundle
import com.harsh.peakbud.platform.AppGraph
import com.harsh.peakbud.platform.IosPlatformServices
import com.harsh.peakbud.telemetry.Telemetry
import kotlin.experimental.ExperimentalNativeApi
import platform.UIKit.UIViewController

/**
 * The iOS app's root view controller, called from Swift (iosApp/iosApp/iOSApp.swift) after it has set
 * [Telemetry.backend].
 */
@OptIn(ExperimentalNativeApi::class)
@Suppress("FunctionName", "unused")
fun MainViewController(): UIViewController {
    // Report an uncaught Kotlin exception with its Kotlin stack trace before the runtime ends the process.
    val previous = setUnhandledExceptionHook { error ->
        Telemetry.error("uncaught", error)
        Telemetry.log("fatal: ${error::class.simpleName}")
    }
    check(previous == null) { "MainViewController() called twice" }
    AppGraph.install(IosPlatformServices())
    val version = NSBundle.mainBundle.infoDictionary?.get("CFBundleShortVersionString") as? String ?: ""
    return ComposeUIViewController {
        var showSplash by remember { mutableStateOf(true) }
        Box {
            PeakBudRoot()
            if (showSplash) LaunchSplash(version, onFinished = { showSplash = false })
        }
    }
}
