package com.harsh.peakbud.core.projection

import com.harsh.peakbud.core.toDegrees
import com.harsh.peakbud.core.toRadians
import kotlin.math.*

data class WorldRay(val bearing: Double, val elevation: Double)

/** Inverse of CameraProjector in the same calibrated, rotated preview coordinates. */
object CameraRays {
    fun world(x: Double, y: Double, lens: CameraLens, pose: CameraPose): WorldRay {
        val r = toRadians(pose.roll)
        val p = toRadians(pose.pitch)
        val screenRight = (x - lens.cx) / lens.fx
        val screenUp = (lens.cy - y) / lens.fy
        val right = screenRight * cos(r) - screenUp * sin(r)
        val up = screenRight * sin(r) + screenUp * cos(r)
        val horizontal = cos(p) - up * sin(p)
        val vertical = sin(p) + up * cos(p)
        return WorldRay(((pose.heading + toDegrees(atan2(right, horizontal))) % 360 + 360) % 360,
            toDegrees(atan2(vertical, hypot(right, horizontal))))
    }
}
