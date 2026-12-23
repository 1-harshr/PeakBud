package com.harsh.peakbud.device

import com.harsh.peakbud.core.model.GeoPoint
import kotlinx.coroutines.flow.Flow

data class PositionFix(val point: GeoPoint, val accuracyM: Float, val ageSeconds: Long,
                       val ellipsoidAltitudeM: Double? = null, val seaLevelAltitudeM: Double? = null,
                       val verticalAccuracyM: Float? = null)
sealed interface LocationStatus {
    data class Fix(val value: PositionFix) : LocationStatus
    /**
     * [searching] marks the "finding your location" note sent when updates (re)start: it says nothing about the last
     * fix, so a fix that is still fresh is kept (re-collecting, as on entering Camera or rotating, isn't a new search).
     */
    data class Message(val text: String, val searching: Boolean = false) : LocationStatus
}

/**
 * Where the rear camera points. [magneticHeading] is relative to magnetic north unless [trueNorth] is set (iOS can
 * reference true north itself), in which case no declination is added.
 */
data class DevicePose(val magneticHeading: Double, val pitch: Double, val reliable: Boolean, val message: String? = null, val available: Boolean = true, val roll: Double = 0.0, val cameraUsable: Boolean = true, val source: String = "", val trueNorth: Boolean = false)

data class AreaPlace(val name: String, val detail: String, val point: GeoPoint)

/** Allows UI tests to supply stable observations without depending on emulator sensor noise. */
interface DeviceReadings {
    /** [displayRotation] is the screen's quarter turns from the device's natural orientation, 0..3. */
    fun poses(displayRotation: Int): Flow<DevicePose>
    fun fixes(): Flow<LocationStatus>
}
