package com.harsh.peakbud.core

import kotlin.math.PI

/** java.lang.Math helpers the shared geometry uses, for code that also runs on iOS. */
fun toRadians(degrees: Double): Double = degrees / 180.0 * PI
fun toDegrees(radians: Double): Double = radians * 180.0 / PI
