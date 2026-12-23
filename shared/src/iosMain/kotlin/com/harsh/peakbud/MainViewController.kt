package com.harsh.peakbud

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.ComposeUIViewController
import com.harsh.peakbud.ui.splash.LaunchSplash
import platform.Foundation.NSBundle
import com.harsh.peakbud.platform.AppGraph
import com.harsh.peakbud.platform.IosPlatformServices
import com.harsh.peakbud.platform.LocalNativeTabBar
import com.harsh.peakbud.platform.NativeTabBarBridge
import com.harsh.peakbud.telemetry.Telemetry
import kotlin.experimental.ExperimentalNativeApi
import platform.UIKit.UIViewController

/**
 * The iOS app's root view controller, called from Swift (iosApp/iosApp/iOSApp.swift) after it has set
 * [Telemetry.backend].
 */
@Suppress("FunctionName", "unused")
fun MainViewController(): UIViewController = MainViewController(null)

/**
 * The shared UI with a system tab bar: Swift's TabBarHostController (iosApp/iosApp/iOSApp.swift) lays the bar
 * over this view controller and passes [tabBar], which the screens use instead of drawing their own bars.
 */
@OptIn(ExperimentalNativeApi::class)
@Suppress("FunctionName")
fun MainViewController(tabBar: NativeTabBarBridge?): UIViewController {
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
        // Read here (not inside the effect) so this scope recomposes when the splash ends.
        val splash = showSplash
        SideEffect { tabBar?.suppressed = splash }
        CompositionLocalProvider(LocalNativeTabBar provides tabBar) {
            Box {
                PeakBudRoot()
                if (showSplash) LaunchSplash(version, onFinished = { showSplash = false })
            }
        }
    }
}
