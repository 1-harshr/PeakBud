package com.harsh.peakbud

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.harsh.peakbud.platform.AppGraph
import com.harsh.peakbud.data.settings.Preferences
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        var appearanceReady = false
        installSplashScreen().setKeepOnScreenCondition { !appearanceReady }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Release the splash from the Activity coroutine, independently of Compose's first frame.
        lifecycleScope.launch {
            AppGraph.settings.preferences.catch { emit(Preferences()) }.first()
            appearanceReady = true
        }
        setContent {
            // Shown once per launch, not again on rotation.
            var showCredits by rememberSaveable { mutableStateOf(savedInstanceState == null) }
            LaunchedEffect(Unit) { delay(1_200.milliseconds); showCredits = false }
            Box {
                PeakBudRoot()
                AnimatedVisibility(showCredits, exit = fadeOut()) { SplashCredits() }
            }
        }
    }
}

/**
 * Continues the system splash (same background and icon, which the system draws at 240dp) and adds the version and
 * credit line, which the platform splash cannot show.
 */
@Composable
private fun SplashCredits() {
    Box(Modifier.fillMaxSize().background(colorResource(R.color.peakbud_forest)).systemBarsPadding()) {
        Image(painterResource(R.drawable.ic_splash), null, Modifier.size(240.dp).align(Alignment.Center))
        Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(Str.splash_made_by), color = Color.White, fontSize = 14.sp, textAlign = TextAlign.Center)
            Text(stringResource(Str.splash_version, BuildConfig.VERSION_NAME), color = Color.White.copy(alpha = .7f), fontSize = 12.sp,
                modifier = Modifier.padding(top = 4.dp))
        }
    }
}
