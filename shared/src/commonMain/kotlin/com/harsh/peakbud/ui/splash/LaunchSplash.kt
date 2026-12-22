package com.harsh.peakbud.ui.splash

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.stringResource
import kotlin.math.pow

/** The launch background, the same colour as the platform splash (Android peakbud_forest, iOS LaunchBackground). */
val SplashBackground = Color(0xFF1F4D3A)

/**
 * The launch splash: the hiker from the platform splash, with the credit line, then an X-style exit. The hiker
 * crouches a little, then grows until the screen is inside its head; the figure is a window onto the app beneath,
 * so the app opens through it. Draw it over the app and remove it when [onFinished] is called.
 *
 * The hiker is drawn at the size and place the Android system splash uses (a 240 dp box in the middle of the screen),
 * so the hand-off from the system splash is seamless.
 */
@Composable
fun LaunchSplash(version: String, onFinished: () -> Unit, modifier: Modifier = Modifier) {
    val clock = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        clock.animateTo(SplashTimeline.TOTAL_MS.toFloat(), tween(SplashTimeline.TOTAL_MS, easing = LinearEasing))
        onFinished()
    }
    val path = remember { PathParser().parsePathString(HIKER_PATH).toPath() }
    val frame = SplashTimeline.frame(clock.value)
    Box(modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; alpha = frame.overlayAlpha }) {
            drawRect(SplashBackground)
            val unit = ICON_BOX.toPx() / VIEWPORT
            val boxTopLeft = Offset(center.x - ICON_BOX.toPx() / 2, center.y - ICON_BOX.toPx() / 2)
            val pivot = boxTopLeft + SplashTimeline.PIVOT * unit
            drawContext.transform.apply {
                scale(frame.scale, frame.scale, pivot)
                translate(boxTopLeft.x, boxTopLeft.y)
                scale(unit, unit, Offset.Zero)
                translate(GROUP_TRANSLATE.x, GROUP_TRANSLATE.y)
                scale(GROUP_SCALE, GROUP_SCALE, Offset.Zero)
            }
            if (frame.window) drawPath(path, Color.Black, blendMode = BlendMode.Clear)
            if (frame.iconAlpha > 0f) drawPath(path, Color.White.copy(alpha = frame.iconAlpha))
        }
        if (frame.creditsAlpha > 0f) {
            Column(Modifier.align(Alignment.BottomCenter).systemBarsPadding().padding(bottom = 32.dp)
                .graphicsLayer { alpha = frame.creditsAlpha }, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(Str.splash_made_by), color = Color.White, fontSize = 14.sp, textAlign = TextAlign.Center)
                Text(stringResource(Str.splash_version, version), color = Color.White.copy(alpha = .7f), fontSize = 12.sp,
                    modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

/** One moment of the splash. */
data class SplashFrame(
    /** Zoom of the hiker about its head. */
    val scale: Float,
    /** Opacity of the white hiker. */
    val iconAlpha: Float,
    /** Whether the hiker is cut out of the background, showing the app through it. */
    val window: Boolean,
    /** Opacity of the whole splash. */
    val overlayAlpha: Float,
    val creditsAlpha: Float,
)

/** The splash's timeline, in milliseconds from when it appears. */
object SplashTimeline {
    /** The still splash, with the credit line. */
    const val HOLD_MS = 700
    /** The hiker crouches before the leap. */
    const val CROUCH_MS = 220
    /** The hiker grows until the screen is inside its head. */
    const val ZOOM_MS = 600
    const val TOTAL_MS = HOLD_MS + CROUCH_MS + ZOOM_MS

    const val CROUCH_SCALE = 0.86f
    /** Enough for the head (10 dp across on a 240 dp splash icon) to cover any phone or tablet screen. */
    const val END_SCALE = 160f

    /** The middle of the hiker's head, in the 192-unit icon viewport: zooming about it ends with the screen inside it. */
    val PIVOT = Offset(43f + 530f * 0.11f, 149f - 827f * 0.11f)

    fun frame(tMs: Float): SplashFrame {
        val crouch = ((tMs - HOLD_MS) / CROUCH_MS).coerceIn(0f, 1f)
        val zoom = ((tMs - HOLD_MS - CROUCH_MS) / ZOOM_MS).coerceIn(0f, 1f)
        val crouchScale = 1f - (1f - CROUCH_SCALE) * easeOut(crouch)
        // Zoom grows geometrically so it feels steady, and speeds up like a leap.
        val scale = if (zoom <= 0f) crouchScale else CROUCH_SCALE * (END_SCALE / CROUCH_SCALE).pow(zoom * zoom)
        return SplashFrame(
            scale = scale,
            iconAlpha = 1f - (zoom / 0.2f).coerceIn(0f, 1f),
            window = zoom > 0f,
            overlayAlpha = 1f - ((zoom - 0.6f) / 0.4f).coerceIn(0f, 1f),
            creditsAlpha = 1f - crouch,
        )
    }

    private fun easeOut(t: Float) = 1f - (1f - t) * (1f - t)
}

private val ICON_BOX = 240.dp
private const val VIEWPORT = 192f
private val GROUP_TRANSLATE = Offset(43f, 149f)
private const val GROUP_SCALE = 0.11f

/** The hiker from app/src/main/res/drawable/ic_splash.xml. */
private const val HIKER_PATH =
    "M420,-379L351,-65q-2,11 -11,18t-20,7q-15,0 -24.5,-11.5T289,-77l114,-583q5,-24 23,-37t38,-13q20,0 37.5,9t28.5,26l39,64q19,32 52.5,57t78.5,39v-55q0,-8 6,-14t14,-6q8,0 14,6t6,14v510q0,8 -6,14t-14,6q-8,0 -14,-6t-6,-14v-394q-51,-11 -96,-39t-80,-69l-29,145 76,72q5,5 7,10.5t2,11.5v253q0,13 -8.5,21.5T550,-40q-13,0 -21.5,-8.5T520,-70v-214l-100,-95ZM270,-448l-46,-9q-12,-2 -18.5,-12.5T201,-492l30,-157q5,-29 31,-44.5t57,-9.5q12,2 19,13t5,23l-38,195q-2,12 -12.5,19t-22.5,5ZM530,-754q-30,0 -51.5,-21.5T457,-827q0,-30 21.5,-51.5T530,-900q30,0 51.5,21.5T603,-827q0,30 -21.5,51.5T530,-754Z"
