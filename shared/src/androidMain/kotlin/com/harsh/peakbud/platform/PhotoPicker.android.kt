package com.harsh.peakbud.platform

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.harsh.peakbud.core.photo.PhotoTags
import com.harsh.peakbud.telemetry.Telemetry
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * The document picker: the person hands over one file, with no access to the rest of the library. From Android 10 the
 * photo's place is blanked out of it (as in the newer photo picker) unless the app holds ACCESS_MEDIA_LOCATION, which is
 * asked for only once a photo has turned out to need it ([PickedPhoto.placeHidden]).
 */
@Composable
actual fun rememberPhotoPicker(onPicked: (suspend () -> PickedPhoto?) -> Unit): () -> Unit {
    val context = LocalContext.current.applicationContext
    val callback by rememberUpdatedState(onPicked)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) callback { readPhoto(context, uri) }
    }
    return remember(launcher) { { try { launcher.launch(arrayOf("image/*")) } catch (_: ActivityNotFoundException) { Telemetry.log("no document picker") } } }
}

@Composable
actual fun rememberPhotoPlaceAccess(onResult: (PhotoPlaceAccess) -> Unit): () -> Unit {
    val callback by rememberUpdatedState(onResult)
    val context = LocalContext.current
    var refused by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        refused = !allowed
        callback(when {
            allowed -> PhotoPlaceAccess.ALLOWED
            // After a second refusal the system answers for the person without asking.
            context.activity()?.let { ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.ACCESS_MEDIA_LOCATION) } == true -> PhotoPlaceAccess.REFUSED
            else -> PhotoPlaceAccess.BLOCKED
        })
    }
    LifecycleResumeEffect(Unit) {
        if (refused && !needsPlaceAccess(context)) { refused = false; callback(PhotoPlaceAccess.ALLOWED) }
        onPauseOrDispose {}
    }
    return remember(ask) { { if (Build.VERSION.SDK_INT >= 29) ask.launch(Manifest.permission.ACCESS_MEDIA_LOCATION) else callback(PhotoPlaceAccess.ALLOWED) } }
}

private fun needsPlaceAccess(context: Context): Boolean = Build.VERSION.SDK_INT >= 29 &&
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_MEDIA_LOCATION) != PackageManager.PERMISSION_GRANTED

private fun readPhoto(context: Context, uri: Uri): PickedPhoto? = try {
    val resolver = context.contentResolver
    val exif = resolver.openInputStream(uri)?.use { stream -> runCatching { ExifInterface(stream) }.getOrNull() }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    val width = bounds.outWidth; val height = bounds.outHeight
    if (width <= 0 || height <= 0 || width.toLong() * height > PickedPhoto.MAX_PIXELS) null
    else {
        val longest = maxOf(width, height)
        val options = BitmapFactory.Options().apply {
            // Halve while it stays at least as large as needed; the rest is scaled smoothly below.
            inSampleSize = 1
            while (longest / (inSampleSize * 2) >= PickedPhoto.MAX_SIDE) inSampleSize *= 2
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }?.let { decoded ->
            val scale = minOf(1f, PickedPhoto.MAX_SIDE.toFloat() / maxOf(decoded.width, decoded.height))
            val matrix = Matrix().apply {
                postScale(if (exif?.isFlipped == true) -scale else scale, scale)
                postRotate((exif?.rotationDegrees ?: 0).toFloat())
            }
            val upright = if (matrix.isIdentity) decoded else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            if (upright !== decoded) decoded.recycle()
            PickedPhoto(upright.asImageBitmap(), exif?.let(::tags) ?: PhotoTags(), placeHidden = exif?.latLong == null && needsPlaceAccess(context))
        }
    }
} catch (error: Exception) {
    // The type only: a message can carry the file's name.
    Telemetry.log("photo not read: ${error::class.simpleName}")
    null
} catch (_: OutOfMemoryError) { Telemetry.log("photo not read: too large"); null }

private fun tags(exif: ExifInterface): PhotoTags {
    val place = exif.latLong  // signed degrees
    fun number(tag: String) = exif.getAttributeDouble(tag, Double.NaN).takeIf { !it.isNaN() }
    return PhotoTags(latitude = place?.getOrNull(0), longitude = place?.getOrNull(1),
        altitudeM = number(ExifInterface.TAG_GPS_ALTITUDE), belowSeaLevel = exif.getAttributeInt(ExifInterface.TAG_GPS_ALTITUDE_REF, 0) == 1,
        direction = number(ExifInterface.TAG_GPS_IMG_DIRECTION), directionRef = exif.getAttribute(ExifInterface.TAG_GPS_IMG_DIRECTION_REF),
        focal35Mm = number(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM),
        taken = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: exif.getAttribute(ExifInterface.TAG_DATETIME))
}

actual fun localEpochMs(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
    LocalDateTime.of(year, month, day, hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

actual fun argbPixels(image: ImageBitmap, width: Int, height: Int): IntArray {
    val source = image.asAndroidBitmap()
    val small = Bitmap.createScaledBitmap(source, width, height, true)
    return IntArray(width * height).also { small.getPixels(it, 0, width, 0, 0, width, height); if (small !== source) small.recycle() }
}
