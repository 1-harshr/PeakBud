package com.harsh.peakbud.platform

import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalWindowInfo
import com.harsh.peakbud.device.IosDeviceReadings
import platform.AVFoundation.AVAuthorizationStatusAuthorized
import platform.AVFoundation.AVCaptureDevice
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.authorizationStatusForMediaType
import platform.AVFoundation.requestAccessForMediaType
import platform.CoreLocation.CLLocationManager
import platform.CoreLocation.CLLocationManagerDelegateProtocol
import platform.CoreLocation.kCLAuthorizationStatusNotDetermined
import platform.UIKit.UIApplication
import platform.UIKit.UIInterfaceOrientationLandscapeLeft
import platform.UIKit.UIInterfaceOrientationLandscapeRight
import platform.UIKit.UIInterfaceOrientationPortraitUpsideDown
import platform.UIKit.UIStatusBarAnimation
import platform.UIKit.UIStatusBarStyleDarkContent
import platform.UIKit.UIStatusBarStyleLightContent
import platform.UIKit.UIWindowScene
import platform.UIKit.setNeedsUpdateOfSupportedInterfaceOrientations
import platform.UIKit.setStatusBarHidden
import platform.UIKit.setStatusBarStyle
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/** What one screen wants of the status bar. */
private class StatusBarWish(var lightBackground: Boolean, var immersive: Boolean)

/**
 * The screens showing, latest on top. The app has one status bar, and a screen under a dialog isn't composed again when
 * the dialog closes, so its wish is kept here and put back.
 */
private object StatusBar {
    private val wishes = mutableListOf<StatusBarWish>()
    fun add(wish: StatusBarWish) { wishes += wish; apply() }
    fun remove(wish: StatusBarWish) { wishes -= wish; apply() }

    @Suppress("DEPRECATION")
    fun apply() {
        val top = wishes.lastOrNull() ?: return
        UIApplication.sharedApplication.setStatusBarStyle(if (top.lightBackground) UIStatusBarStyleDarkContent else UIStatusBarStyleLightContent, animated = true)
        UIApplication.sharedApplication.setStatusBarHidden(top.immersive, withAnimation = UIStatusBarAnimation.UIStatusBarAnimationFade)
    }
}

/** Needs UIViewControllerBasedStatusBarAppearance = NO in Info.plist, so the app (not a view controller) owns the bar. */
@Composable
actual fun SystemBarsEffect(lightBackground: Boolean, immersive: Boolean) {
    val wish = remember { StatusBarWish(lightBackground, immersive) }
    DisposableEffect(wish) { StatusBar.add(wish); onDispose { StatusBar.remove(wish) } }
    SideEffect { wish.lightBackground = lightBackground; wish.immersive = immersive; StatusBar.apply() }
}

/** iOS has no system back button; screens offer their own close controls. */
@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    // Fires on the iOS edge swipe from the left (Compose recognises it), like Android's back gesture.
    NavigationBackHandler(state = rememberNavigationEventState(NavigationEventInfo.None), isBackEnabled = enabled, onBackCompleted = onBack)
}

/** Quarter turns from portrait, with Android's meaning: 1 is landscape with the phone's top edge on the left. */
internal fun currentDisplayRotation(): Int {
    val scene = UIApplication.sharedApplication.connectedScenes.firstOrNull { it is UIWindowScene } as? UIWindowScene
    return when (scene?.interfaceOrientation) {
        UIInterfaceOrientationLandscapeRight -> 1
        UIInterfaceOrientationPortraitUpsideDown -> 2
        UIInterfaceOrientationLandscapeLeft -> 3
        else -> 0
    }
}

@Composable
actual fun rememberDisplayRotation(): Int {
    val size = LocalWindowInfo.current.containerSize  // changes on every rotation
    return remember(size) { currentDisplayRotation() }
}

@Composable
actual fun rememberPermissionRequest(permission: AppPermission, onResult: (Boolean) -> Unit): () -> Unit {
    val callback by rememberUpdatedState(onResult)
    // CLLocationManager reports the answer to its delegate; keep both alive while the screen is shown.
    val location = remember { LocationAuthorization() }
    return remember(permission) {
        {
            when (permission) {
                AppPermission.CAMERA -> AVCaptureDevice.requestAccessForMediaType(AVMediaTypeVideo) { granted ->
                    dispatch_async(dispatch_get_main_queue()) { callback(granted) }
                }
                AppPermission.LOCATION -> location.request { callback(it) }
            }
        }
    }
}

private class LocationAuthorization : NSObject(), CLLocationManagerDelegateProtocol {
    private val manager = CLLocationManager().also { it.delegate = this }
    private var pending: ((Boolean) -> Unit)? = null

    fun request(onResult: (Boolean) -> Unit) {
        if (manager.authorizationStatus != kCLAuthorizationStatusNotDetermined) { onResult(IosDeviceReadings.hasLocation()); return }
        pending = onResult
        manager.requestWhenInUseAuthorization()
    }

    override fun locationManagerDidChangeAuthorization(manager: CLLocationManager) {
        if (manager.authorizationStatus == kCLAuthorizationStatusNotDetermined) return
        pending?.invoke(IosDeviceReadings.hasLocation())
        pending = null
    }
}

internal fun cameraAuthorized(): Boolean = AVCaptureDevice.authorizationStatusForMediaType(AVMediaTypeVideo) == AVAuthorizationStatusAuthorized

@Composable
actual fun LandscapeLock(enabled: Boolean) {
    DisposableEffect(enabled) {
        OrientationLock.update(enabled)
        onDispose { if (enabled) OrientationLock.update(false) }
    }
}

/**
 * The app's allowed orientations. Swift's app delegate (iosApp/iosApp/iOSApp.swift) answers
 * `supportedInterfaceOrientationsFor` from [landscape]; changing it asks the scene to rotate (iOS 16+ geometry update).
 */
object OrientationLock {
    var landscape: Boolean = false
        private set

    internal fun update(value: Boolean) {
        if (landscape == value) return
        landscape = value
        val scene = UIApplication.sharedApplication.connectedScenes.firstOrNull { it is UIWindowScene } as? UIWindowScene ?: return
        scene.windows.forEach { (it as? platform.UIKit.UIWindow)?.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations() }
        val mask = if (value) platform.UIKit.UIInterfaceOrientationMaskLandscape else platform.UIKit.UIInterfaceOrientationMaskAllButUpsideDown
        // If the request is refused (e.g. an iPad in Split View) the app simply stays in the current orientation.
        scene.requestGeometryUpdateWithPreferences(platform.UIKit.UIWindowSceneGeometryPreferencesIOS(mask), errorHandler = null)
    }
}

actual fun fullScreenDialogProperties() = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, usePlatformInsets = false)
