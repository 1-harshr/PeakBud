package com.harsh.peakbud.core

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.colorspace.ColorSpace
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import com.harsh.peakbud.core.model.*
import com.harsh.peakbud.core.photo.PhotoTags
import com.harsh.peakbud.data.online.OnlineUnavailableException
import com.harsh.peakbud.data.online.OnlineView.Names
import com.harsh.peakbud.feature.photo.*
import com.harsh.peakbud.platform.PickedPhoto
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test

/** Naming a photo's peaks from a view that comes from the internet in stages, with nothing downloaded. */
class PhotoOnlineTest {
    private class Picture : ImageBitmap {
        override val width = 1200; override val height = 900
        override val colorSpace: ColorSpace = ColorSpaces.Srgb
        override val hasAlpha = false
        override val config = ImageBitmapConfig.Argb8888
        override fun readPixels(buffer: IntArray, startX: Int, startY: Int, width: Int, height: Int, bufferOffset: Int, stride: Int) = Unit
        override fun prepareToDraw() = Unit
    }
    private val spot = GeoPoint(30.7352, 79.0669)
    private fun view(vararg bearings: Double) = PhotoView(MountainScene(Observer(spot, 3_500.0, 1.6),
        List(360) { HorizonSample(it.toDouble(), 10.0, 9_000.0, true) },
        bearings.map { PeakView(Peak("$it", "p$it", spot, 6_000.0, "t"), 9_000.0, it, 12.0, 6_000.0, Visibility.TERRAIN_VISIBLE, reason = PeakReason.VISIBLE) }, 50_000.0)) { _, _, _ -> null }

    /** What the internet answers, one answer per attempt. */
    private class Net(vararg val attempts: suspend (naming: (Names) -> Unit, show: suspend (PhotoView) -> Unit) -> Unit) : PhotoTerrain {
        var asked = 0
        override suspend fun view(point: GeoPoint, ground: (Double) -> Double?, naming: (Names) -> Unit, show: suspend (PhotoView) -> Unit) = attempts[asked++](naming, show)
        override fun declination(point: GeoPoint, altitudeM: Double, epochMs: Long) = 0.0
    }
    private fun run(net: PhotoTerrain, tags: PhotoTags = PhotoTags(30.7352, "N", 79.0669, "E"), check: suspend (PhotoLabeler) -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        try { withTimeout(10_000) { check(PhotoLabeler(scope, net).also { it.open { PickedPhoto(Picture(), tags) } }) } } finally { scope.cancel() }
    }
    private suspend fun PhotoLabeler.until(what: (PhotoLabelState) -> Boolean) = state.first { it != null && what(it) }!!

    @Test fun mountainsShowFirstAndTheGuessTurnsToTheNamesWhenTheyCome() {
        val names = CompletableDeferred<Unit>()
        run(Net({ naming, show -> naming(Names.LOADING); show(view()); names.await(); show(view(180.0)); naming(Names.LOADED) })) { photos ->
            val bare = photos.until { it.step == PhotoStep.READY }
            assertEquals(Names.LOADING, bare.names)
            assertNull(bare.areaName)
            names.complete(Unit)
            val named = photos.until { it.names == Names.LOADED }
            assertEquals(1, named.scene!!.peaks.size)
            assertEquals(180.0, named.aim!!.pose.heading, 30.0)
        }
    }

    @Test fun namesArrivingLateLeaveAPhotoLinedUpByHandAlone() {
        val names = CompletableDeferred<Unit>()
        run(Net({ naming, show -> naming(Names.LOADING); show(view()); names.await(); show(view(180.0)); naming(Names.LOADED) })) { photos ->
            photos.until { it.step == PhotoStep.READY }
            photos.adjust { it.zoomed(1.5) }
            val mine = photos.state.value!!.aim
            names.complete(Unit)
            val named = photos.until { it.names == Names.LOADED }
            assertEquals(mine, named.aim)
            assertEquals(AimSource.HAND, named.source)
            assertEquals(1, named.scene!!.peaks.size)
        }
    }

    @Test fun withoutInternetItSaysSoAndTryingAgainWorks() =
        run(Net({ naming, _ -> naming(Names.LOADING); throw OnlineUnavailableException(null) }, { naming, show -> show(view(90.0)); naming(Names.LOADED) })) { photos ->
            assertNull(photos.until { it.step == PhotoStep.OFFLINE }.scene)
            photos.retry()
            assertEquals(1, photos.until { it.step == PhotoStep.READY && it.names == Names.LOADED }.scene!!.peaks.size)
        }

    @Test fun missingNamesCanBeAskedForAgainWithThePhotoStillOnScreen() =
        run(Net({ naming, show -> show(view()); naming(Names.MISSING) }, { _, _ -> throw OnlineUnavailableException(null) }, { naming, show -> show(view(90.0)); naming(Names.LOADED) })) { photos ->
            photos.until { it.step == PhotoStep.READY && it.names == Names.MISSING }
            photos.retry(); yield()
            assertEquals(PhotoStep.READY, photos.state.value!!.step)
            photos.retry()
            assertEquals(1, photos.until { it.names == Names.LOADED }.scene!!.peaks.size)
        }

    @Test fun anotherPlaceStartsOver() =
        run(Net({ naming, show -> show(view(90.0)); naming(Names.LOADED) }, { naming, show -> show(view(270.0)); naming(Names.LOADED) })) { photos ->
            photos.until { it.scene != null && it.names == Names.LOADED }
            photos.adjust { it.zoomed(1.5) }
            photos.place(GeoPoint(46.0, 7.7))
            val moved = photos.until { it.scene?.peaks?.firstOrNull()?.bearingDeg == 270.0 }
            assertEquals(AimSource.GUESS, moved.source)
        }
}
