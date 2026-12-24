package com.harsh.peakbud.platform

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import android.view.ViewTreeObserver
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

internal fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/** Refresh on theme changes and when a dialog returns focus to the Activity window. */
@Composable
actual fun SystemBarsEffect(lightBackground: Boolean, immersive: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return
    val window = (view.parent as? DialogWindowProvider)?.window ?: view.context.activity()?.window ?: return
    fun applyAppearance() {
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = lightBackground
            isAppearanceLightNavigationBars = lightBackground
        }
    }
    SideEffect { applyAppearance() }
    DisposableEffect(view, window, lightBackground) {
        val listener = ViewTreeObserver.OnWindowFocusChangeListener { focused -> if (focused) applyAppearance() }
        view.viewTreeObserver.addOnWindowFocusChangeListener(listener)
        onDispose { if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnWindowFocusChangeListener(listener) }
    }
    // Full screen hides the status and navigation bars until swiped in.
    DisposableEffect(view, window, immersive) {
        val controller = WindowCompat.getInsetsController(window, view)
        if (immersive) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else controller.show(WindowInsetsCompat.Type.systemBars())
        onDispose { if (immersive) controller.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) = BackHandler(enabled, onBack)

@Composable
actual fun rememberDisplayRotation(): Int {
    val context = LocalContext.current
    LocalConfiguration.current  // re-read after rotation
    @Suppress("DEPRECATION")
    return if (Build.VERSION.SDK_INT >= 30) context.display?.rotation ?: 0
        else (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation
}

internal fun AppPermission.manifestNames(): Array<String> = when (this) {
    AppPermission.LOCATION -> arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    AppPermission.CAMERA -> arrayOf(Manifest.permission.CAMERA)
}

internal fun Context.has(permission: AppPermission): Boolean =
    ContextCompat.checkSelfPermission(this, permission.manifestNames().first()) == PackageManager.PERMISSION_GRANTED

@Composable
actual fun rememberPermissionRequest(permission: AppPermission, onResult: (Boolean) -> Unit): () -> Unit {
    val callback by rememberUpdatedState(onResult)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        callback(result[permission.manifestNames().first()] == true)
    }
    return remember(launcher) { { launcher.launch(permission.manifestNames()) } }
}

actual fun fullScreenDialogProperties() = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)

@Composable
actual fun LandscapeLock(enabled: Boolean) {
    val activity = LocalContext.current.activity() ?: return
    DisposableEffect(activity, enabled) {
        if (enabled) activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        // Leave the lock in place across the recreation a rotation causes; when the Simple UI really leaves, go back to the
        // manifest's default (follow the phone). Not "the orientation before": after a rotation that is the lock itself,
        // which used to keep Classic stuck in landscape.
        onDispose { if (enabled && !activity.isChangingConfigurations) activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
}
