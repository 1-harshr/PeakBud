package com.harsh.peakbud.device

import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.toDegrees
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.TrailStrings
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import platform.CoreLocation.CLGeocoder
import platform.CoreLocation.CLLocation
import platform.CoreLocation.CLLocationManager
import platform.CoreLocation.CLLocationManagerDelegateProtocol
import platform.CoreLocation.CLPlacemark
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedAlways
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedWhenInUse
import platform.CoreLocation.kCLAuthorizationStatusDenied
import platform.CoreLocation.kCLAuthorizationStatusRestricted
import platform.CoreLocation.kCLLocationAccuracyBest
import platform.CoreLocation.CLAccuracyAuthorization
import platform.CoreMotion.CMAttitudeReferenceFrameXMagneticNorthZVertical
import platform.CoreMotion.CMAttitudeReferenceFrameXTrueNorthZVertical
import platform.CoreMotion.CMMagneticFieldCalibrationAccuracyLow
import platform.CoreMotion.CMMotionManager
import platform.Foundation.NSDate
import platform.Foundation.NSError
import platform.Foundation.NSLocale
import platform.Foundation.NSOperationQueue
import platform.Foundation.timeIntervalSinceDate
import platform.Foundation.currentLocale
import platform.darwin.NSObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.hypot

/** CoreLocation fixes and CoreMotion attitude, in the same shapes the Android providers emit. */
class IosDeviceReadings : DeviceReadings {
    private val strings = TrailStrings.Default

    @OptIn(ExperimentalForeignApi::class)
    override fun poses(displayRotation: Int): Flow<DevicePose> = callbackFlow {
        val motion = CMMotionManager()
        if (!motion.deviceMotionAvailable) {
            trySend(DevicePose(0.0, 0.0, false, strings(Str.this_phone_has_no_compass_drag_the_view_on_home_to_look_around), available = false))
            close(); awaitClose {}; return@callbackFlow
        }
        val frames = CMMotionManager.availableAttitudeReferenceFrames()
        // True north needs location access; without it, fall back to magnetic north and let the app add declination.
        val trueNorth = frames and CMAttitudeReferenceFrameXTrueNorthZVertical != 0uL && hasLocation()
        val frame = if (trueNorth) CMAttitudeReferenceFrameXTrueNorthZVertical else CMAttitudeReferenceFrameXMagneticNorthZVertical
        if (frames and frame == 0uL) {
            trySend(DevicePose(0.0, 0.0, false, strings(Str.this_phone_has_no_compass_drag_the_view_on_home_to_look_around), available = false))
            close(); awaitClose {}; return@callbackFlow
        }
        val queue = NSOperationQueue().apply { maxConcurrentOperationCount = 1 }
        motion.deviceMotionUpdateInterval = 1.0 / 30
        motion.showsDeviceMovementDisplay = true  // lets iOS ask for a figure-eight when the compass needs it
        motion.startDeviceMotionUpdatesUsingReferenceFrame(frame, queue) { data, _ ->
            val update = data ?: return@startDeviceMotionUpdatesUsingReferenceFrame
            val accuracy = update.magneticField.useContents { accuracy }
            // Rows of CoreMotion's matrix are the device axes in reference coordinates (X north, Y west, Z up).
            val m = update.attitude.rotationMatrix.useContents { doubleArrayOf(m11, m12, m13, m21, m22, m23, m31, m32, m33) }
            fun axis(row: Int) = doubleArrayOf(-m[row * 3 + 1], m[row * 3], m[row * 3 + 2])  // east, north, up
            val deviceX = axis(0); val deviceY = axis(1); val z = axis(2)
            // Screen axes, like Android's remapCoordinateSystem for the current display rotation.
            val (sx, sy) = when (displayRotation) {
                1 -> deviceY.map { -it }.toDoubleArray() to deviceX
                2 -> deviceX.map { -it }.toDoubleArray() to deviceY.map { -it }.toDoubleArray()
                3 -> deviceY to deviceX.map { -it }.toDoubleArray()
                else -> deviceX to deviceY
            }
            // Rear-camera direction is -Z. When held flat, use screen-top instead.
            var east = -z[0]; var north = -z[1]
            val flat = hypot(east, north) < 0.2
            if (flat) { east = sy[0]; north = sy[1] }
            val heading = Geography.wrap360(toDegrees(atan2(east, north)))
            val pitch = if (flat) 0.0 else toDegrees(asin((-z[2]).coerceIn(-1.0, 1.0)))
            val reliable = accuracy >= CMMagneticFieldCalibrationAccuracyLow
            trySend(DevicePose(heading, pitch, reliable,
                if (!reliable) strings(Str.compass_is_unsteady_wave_your_phone_in_a_figure_eight_away_from_metal) else null,
                roll = toDegrees(atan2(sx[2], sy[2])), cameraUsable = !flat, source = strings(Str.compass_and_motion_sensors), trueNorth = trueNorth))
        }
        awaitClose { motion.stopDeviceMotionUpdates() }
    }

    @OptIn(ExperimentalForeignApi::class)
    override fun fixes(): Flow<LocationStatus> = callbackFlow {
        val manager = CLLocationManager()
        if (!hasLocation() || manager.accuracyAuthorization != CLAccuracyAuthorization.CLAccuracyAuthorizationFullAccuracy) {
            // Access refused altogether is a different fix from "approximate only", so say which.
            val status = manager.authorizationStatus
            val refused = status == kCLAuthorizationStatusDenied || status == kCLAuthorizationStatusRestricted
            trySend(LocationStatus.Message(strings(if (refused) Str.location_access_is_off else Str.turn_on_precise_location_so_peak_labels_line_up_you_can_also_choose_a_spot_o)))
            close(); awaitClose {}; return@callbackFlow
        }
        val delegate = object : NSObject(), CLLocationManagerDelegateProtocol {
            override fun locationManager(manager: CLLocationManager, didUpdateLocations: List<*>) {
                val location = didUpdateLocations.lastOrNull() as? CLLocation ?: return
                if (location.horizontalAccuracy < 0) return
                val age = (-location.timestamp.timeIntervalSinceNow).toLong().coerceAtLeast(0)
                val accuracy = location.horizontalAccuracy.toFloat().takeIf { it.isFinite() && it > 0 } ?: 500f
                val vertical = location.verticalAccuracy.toFloat().takeIf { it.isFinite() && it > 0 }
                val altitude = location.altitude.takeIf { vertical != null && it.isFinite() }
                val ellipsoid = location.ellipsoidalAltitude.takeIf { vertical != null && it.isFinite() }
                location.coordinate.useContents {
                    trySend(LocationStatus.Fix(PositionFix(GeoPoint(latitude, longitude), accuracy, age, ellipsoid, altitude, vertical)))
                }
            }
            override fun locationManager(manager: CLLocationManager, didFailWithError: NSError) {
                trySend(LocationStatus.Message(strings(Str.finding_your_location_open_sky_helps), searching = true))
            }
            override fun locationManagerDidChangeAuthorization(manager: CLLocationManager) {
                val status = manager.authorizationStatus
                if (status == kCLAuthorizationStatusDenied || status == kCLAuthorizationStatusRestricted)
                    trySend(LocationStatus.Message(strings(Str.location_access_was_turned_off_you_can_still_choose_a_spot_on_home)))
            }
        }
        manager.delegate = delegate
        manager.desiredAccuracy = kCLLocationAccuracyBest
        // Apple: locationServicesEnabled() can block, so it isn't asked on the main thread.
        val servicesOn = withContext(Dispatchers.Default) { CLLocationManager.locationServicesEnabled() }
        if (!servicesOn) trySend(LocationStatus.Message(strings(Str.location_is_off_turn_it_on_in_android_settings)))
        else trySend(LocationStatus.Message(strings(Str.finding_your_location_open_sky_helps), searching = true))
        manager.startUpdatingLocation()
        // CLLocationManager holds its delegate weakly: without a strong reference here, Kotlin/Native's garbage
        // collector frees it after the first fix and the position silently stops updating. Using it in the close
        // block keeps it alive exactly as long as the flow is collected.
        awaitClose { manager.stopUpdatingLocation(); if (manager.delegate === delegate) manager.delegate = null }
    }

    companion object {
        fun hasLocation(): Boolean = CLLocationManager().authorizationStatus.let {
            it == kCLAuthorizationStatusAuthorizedWhenInUse || it == kCLAuthorizationStatusAuthorizedAlways
        }
    }
}

private val NSDate.timeIntervalSinceNow: Double get() = timeIntervalSinceDate(NSDate())

/** Place names and searches through Apple's geocoder; like Android's, it needs a network connection. */
object IosPlaces {
    @OptIn(ExperimentalForeignApi::class)
    suspend fun name(point: GeoPoint): String? = withTimeoutOrNull(8_000) {
        suspendCancellableCoroutine<String?> { done ->
            val geocoder = CLGeocoder()
            geocoder.reverseGeocodeLocation(CLLocation(point.latitude, point.longitude), NSLocale.currentLocale) { places, _ ->
                val place = places?.firstOrNull() as? CLPlacemark
                val name = place?.let {
                    val local = it.subLocality ?: it.locality ?: it.subAdministrativeArea ?: it.name
                    listOfNotNull(local, it.administrativeArea ?: it.country).distinct().joinToString(", ").ifBlank { null }
                }
                if (done.isActive) done.resume(name)
            }
            done.invokeOnCancellation { geocoder.cancelGeocode() }
        }
    }

    /** Coordinates like "27.98, 86.92" work offline; anything else goes to the geocoder. */
    @OptIn(ExperimentalForeignApi::class)
    suspend fun search(query: String): List<AreaPlace> {
        val coordinates = query.trim().split(Regex("[,\\s]+"))
        if (coordinates.size == 2) {
            val point = runCatching { GeoPoint(coordinates[0].toDouble(), coordinates[1].toDouble()) }.getOrNull()
            if (point != null) return listOf(AreaPlace(query.trim().take(100), "", point))
        }
        return withTimeoutOrNull(12_000) {
            suspendCancellableCoroutine<List<AreaPlace>> { done ->
                val geocoder = CLGeocoder()
                geocoder.geocodeAddressString(query) { places, error ->
                    val results = places.orEmpty().mapNotNull { it as? CLPlacemark }.mapNotNull { place ->
                        val location = place.location ?: return@mapNotNull null
                        val name = place.name ?: place.locality ?: query
                        location.coordinate.useContents {
                            AreaPlace(name.take(100), listOfNotNull(place.locality, place.administrativeArea, place.country).distinct().filter { it != name }.joinToString(", "),
                                GeoPoint(latitude, longitude))
                        }
                    }.distinctBy { it.point }
                    // kCLErrorGeocodeFoundNoResult (8) is "nothing found"; any other error (offline, …) is a failure.
                    if (!done.isActive) return@geocodeAddressString
                    if (results.isEmpty() && error != null && error.code != 8L) done.resumeWithException(IllegalStateException("geocoder error ${error.code}"))
                    else done.resume(results)
                }
                done.invokeOnCancellation { geocoder.cancelGeocode() }
            }
        } ?: throw IllegalStateException("geocoder timed out")
    }
}
