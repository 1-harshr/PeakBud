package com.harsh.peakbud.core

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.colorspace.ColorSpace
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import com.harsh.peakbud.core.model.*
import com.harsh.peakbud.core.alignment.BoundaryPoint
import com.harsh.peakbud.core.alignment.TerrainSkyline
import com.harsh.peakbud.core.photo.PhotoAim
import com.harsh.peakbud.core.photo.PhotoTags
import com.harsh.peakbud.core.projection.*
import com.harsh.peakbud.data.online.OnlineUnavailableException
import com.harsh.peakbud.data.online.OnlineView.Names
import com.harsh.peakbud.feature.photo.*
import com.harsh.peakbud.platform.PhotoPlaceAccess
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
        val again = mutableListOf<Boolean>()
        override suspend fun view(point: GeoPoint, again: Boolean, ground: (Double) -> Double?, naming: (Names) -> Unit, show: suspend (PhotoView) -> Unit) { this.again += again; attempts[asked++](naming, show) }
        override fun online(point: GeoPoint) = true
        override suspend fun placeName(point: GeoPoint) = "Kedarnath"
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
            assertTrue(bare.online)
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

    @Test fun thePhotoSaysItsPlaceIsLookedUpOnlineBeforeAnythingIsKnown() {
        val answer = CompletableDeferred<Unit>()
        run(Net({ naming, show -> answer.await(); show(view(90.0)); naming(Names.LOADED) })) { photos ->
            assertTrue(photos.until { it.step == PhotoStep.WORKING }.let { photos.until { s -> s.online }.scene == null })
            answer.complete(Unit)
            assertEquals("Kedarnath", photos.until { it.step == PhotoStep.READY && it.placeName != null }.placeName)
        }
    }

    @Test fun theSkylineIsLinedUpWithoutWaitingForNames() {
        val looked = CompletableDeferred<Unit>(); val never = CompletableDeferred<Unit>()
        fun terrain(final: Boolean) = PhotoView(view().scene, final = final) { _, _, _ -> assertTrue("only the finished terrain will do", final); looked.complete(Unit); null }
        run(Net({ naming, show -> naming(Names.LOADING); show(terrain(false)); show(terrain(true)); never.await() }),
            PhotoTags(30.7352, "N", 79.0669, "E", focal35Mm = 26.0)) { photos ->
            looked.await()
            assertEquals(Names.LOADING, photos.state.value!!.names)
        }
    }

    @Test fun namesThatArriveAfterTheFitAreCheckedAgainstThePhotoToo() {
        val aim = PhotoAim(CameraPose(90.0, 12.0, 0.0), 26.0)
        val lens = aim.lens(640.0, 480.0)
        // The terrain's skyline is at 10°; a tree in the photo reaches 20° around 90° and hides what is 12° up behind it.
        val outline = (0 until 640 step 4).map { x ->
            val bearing = CameraRays.world(x.toDouble(), 240.0, lens, aim.pose).bearing
            CameraProjector.project(bearing, if (bearing in 85.0..95.0) 20.0 else 10.0, aim.pose, lens)!!.let { BoundaryPoint(it.x.toDouble(), it.y.toDouble()) }
        }
        val fit = SkylineFit(aim, outline, lens, TerrainSkyline(view().scene.horizon))
        val early = PhotoLabelState(PhotoStep.READY, scene = view().scene, fit = fit).placed()
        assertEquals(AimSource.SKYLINE, early.source)
        assertTrue(early.covered.isEmpty())
        val named = early.copy(scene = view(90.0, 105.0).scene).placed()
        assertEquals(setOf("90.0"), named.covered)
    }

    @Test fun askingAgainKeepsTheNamesAndWhereAGuessPutThem() {
        val answer = CompletableDeferred<Unit>()
        val net = Net({ naming, show -> show(view(180.0)); naming(Names.SOME_MISSING) }, { naming, show -> naming(Names.LOADING); answer.await(); show(view(180.0, 20.0, 25.0, 30.0)); naming(Names.LOADED) })
        run(net) { photos ->
            val before = photos.until { it.names == Names.SOME_MISSING }
            photos.retry()
            assertEquals(before.scene, photos.until { it.names == Names.LOADING }.scene)
            answer.complete(Unit)
            val after = photos.until { it.names == Names.LOADED }
            assertEquals(4, after.scene!!.peaks.size)
            assertEquals(before.aim, after.aim)
            assertEquals(listOf(false, true), net.again)
        }
    }

    @Test fun movedAndRemovedNamesCanBePutBack() =
        run(Net({ naming, show -> show(view(90.0, 95.0)); naming(Names.LOADED) })) { photos ->
            val first = photos.until { it.names == Names.LOADED }
            photos.adjust { it.zoomed(1.5) }
            photos.reset()
            assertEquals(first.aim, photos.state.value!!.aim)
            assertEquals(first.source, photos.state.value!!.source)
            photos.remove("90.0"); photos.remove("95.0"); photos.undoRemove()
            assertEquals(setOf("90.0"), photos.state.value!!.removed)
            photos.undoRemove(); photos.undoRemove()
            assertTrue(photos.state.value!!.removed.isEmpty())
        }

    @Test fun refusingThePlaceIsNotTakenForAPhotoWithoutOne() = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        try {
            var allowed = false
            val photos = PhotoLabeler(scope, Net({ naming, show -> show(view(90.0)); naming(Names.LOADED) }))
            photos.open { PickedPhoto(Picture(), if (allowed) PhotoTags(30.7352, "N", 79.0669, "E") else PhotoTags(), placeHidden = !allowed) }
            photos.until { it.step == PhotoStep.NEEDS_SPOT }
            photos.placeAccess(PhotoPlaceAccess.BLOCKED)
            assertTrue(photos.state.value!!.let { it.placeHidden && it.placeAccess == PhotoPlaceAccess.BLOCKED && it.step == PhotoStep.NEEDS_SPOT })
            // Allowed in the system's settings later: the same photo is read again.
            allowed = true
            photos.placeAccess(PhotoPlaceAccess.ALLOWED)
            assertEquals(spot, photos.until { it.step == PhotoStep.READY }.point)
        } finally { scope.cancel() }
    }
}
