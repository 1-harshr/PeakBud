package com.harsh.peakbud

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.lifecycleScope
import androidx.compose.foundation.layout.Box
import com.harsh.peakbud.platform.AppGraph
import com.harsh.peakbud.platform.IncomingLinks
import com.harsh.peakbud.ui.splash.LaunchSplash
import com.harsh.peakbud.data.settings.Preferences
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        var appearanceReady = false
        installSplashScreen().apply {
            setKeepOnScreenCondition { !appearanceReady }
            // LaunchSplash draws the same screen underneath and animates the exit, so drop the system one at once
            // instead of letting it fade (which dims the hiker for a moment).
            setOnExitAnimationListener { it.remove() }
        }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) takePlace(intent)
        // Release the splash from the Activity coroutine, independently of Compose's first frame.
        lifecycleScope.launch {
            AppGraph.settings.preferences.catch { emit(Preferences()) }.first()
            appearanceReady = true
        }
        setContent {
            // Shown once per launch, not again on rotation.
            var showSplash by rememberSaveable { mutableStateOf(savedInstanceState == null) }
            Box {
                PeakBudRoot()
                if (showSplash) LaunchSplash(BuildConfig.VERSION_NAME, onFinished = { showSplash = false })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takePlace(intent)
    }

    /** A place another app sent (geo: link or shared text), for "Choose a spot". Opened from Recents, it was handled before. */
    private fun takePlace(intent: Intent?) {
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        // Extras come from other apps and may not unpack.
        runCatching {
            when (intent.action) {
                Intent.ACTION_VIEW -> intent.dataString?.takeIf { it.startsWith("geo:", ignoreCase = true) }
                Intent.ACTION_SEND -> intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                else -> null
            }
        }.getOrNull()?.let(IncomingLinks::offer)
    }
}
