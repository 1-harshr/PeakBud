package com.harsh.peakbud.device

import android.content.Context

class AndroidDeviceReadings(context: Context) : DeviceReadings {
    private val orientation = AndroidOrientationProvider(context)
    private val location = AndroidLocationProvider(context)
    override fun poses(displayRotation: Int) = orientation.poses(displayRotation)
    override fun fixes() = location.fixes()
}
