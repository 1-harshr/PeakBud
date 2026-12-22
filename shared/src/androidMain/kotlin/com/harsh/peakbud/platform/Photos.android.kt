package com.harsh.peakbud.platform

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap

actual fun softwareCopy(image: ImageBitmap): ImageBitmap {
    val bitmap = image.asAndroidBitmap()
    return if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false).asImageBitmap() else image
}
