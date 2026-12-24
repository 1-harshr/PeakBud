package com.harsh.peakbud.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.harsh.peakbud.core.photo.PhotoTags
import com.harsh.peakbud.telemetry.Telemetry
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.suspendCancellableCoroutine
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringRef
import platform.CoreGraphics.CGImageRelease
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSCalendar
import platform.Foundation.NSData
import platform.Foundation.NSDateComponents
import platform.Foundation.NSDictionary
import platform.Foundation.NSItemProvider
import platform.Foundation.NSNumber
import platform.Foundation.timeIntervalSince1970
import platform.ImageIO.*
import platform.PhotosUI.PHPickerConfiguration
import platform.PhotosUI.PHPickerConfigurationAssetRepresentationModeCurrent
import platform.PhotosUI.PHPickerFilter
import platform.PhotosUI.PHPickerResult
import platform.PhotosUI.PHPickerViewController
import platform.PhotosUI.PHPickerViewControllerDelegateProtocol
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.darwin.NSObject
import platform.posix.memcpy
import kotlin.coroutines.resume

/**
 * PHPicker runs outside the app and needs no photo permission. It hands over the photo's own file with its tags; people
 * can leave the location out themselves with the picker's Options.
 */
@Composable
actual fun rememberPhotoPicker(onPicked: (suspend () -> PickedPhoto?) -> Unit): () -> Unit {
    val callback by rememberUpdatedState(onPicked)
    // UIKit holds its delegate weakly.
    val delegate = remember { PickerDelegate { callback(it) } }
    return remember {
        {
            val configuration = PHPickerConfiguration().apply {
                selectionLimit = 1
                filter = PHPickerFilter.imagesFilter
                // The original, not a converted copy.
                preferredAssetRepresentationMode = PHPickerConfigurationAssetRepresentationModeCurrent
            }
            val picker = PHPickerViewController(configuration)
            picker.delegate = delegate
            topViewController()?.presentViewController(picker, animated = true, completion = null)
        }
    }
}

@Composable
actual fun rememberPhotoPlaceAccess(onResult: (PhotoPlaceAccess) -> Unit): () -> Unit = { onResult(PhotoPlaceAccess.ALLOWED) }

private class PickerDelegate(private val onPicked: (suspend () -> PickedPhoto?) -> Unit) : NSObject(), PHPickerViewControllerDelegateProtocol {
    override fun picker(picker: PHPickerViewController, didFinishPicking: List<*>) {
        val provider = (didFinishPicking.firstOrNull() as? PHPickerResult)?.itemProvider
        // Our own screen is presented next, so wait until the picker is gone.
        picker.dismissViewControllerAnimated(true) { if (provider != null) onPicked { provider.photoData()?.let(::readPhoto) } }
    }
}

private suspend fun NSItemProvider.photoData(): NSData? = suspendCancellableCoroutine { continuation ->
    loadDataRepresentationForTypeIdentifier("public.image") { data, _ -> if (continuation.isActive) continuation.resume(data) }
}

@OptIn(ExperimentalForeignApi::class)
private fun readPhoto(data: NSData): PickedPhoto? {
    @Suppress("UNCHECKED_CAST")
    val retained = CFBridgingRetain(data) as platform.CoreFoundation.CFDataRef?
    val source = CGImageSourceCreateWithData(retained, null)
    if (retained != null) CFRelease(retained)
    if (source == null) { Telemetry.log("photo not read: not a picture"); return null }
    try {
        val properties = CFBridgingRelease(CGImageSourceCopyPropertiesAtIndex(source, 0u, null)) as? NSDictionary
        val width = properties.number(kCGImagePropertyPixelWidth)?.toLong() ?: 0
        val height = properties.number(kCGImagePropertyPixelHeight)?.toLong() ?: 0
        if (width <= 0 || height <= 0 || width > PickedPhoto.MAX_PIXELS / height) { Telemetry.log("photo not read: size"); return null }
        // Upright, and scaled while decoding.
        val options = mapOf<Any?, Any?>(key(kCGImageSourceCreateThumbnailFromImageAlways) to true, key(kCGImageSourceCreateThumbnailWithTransform) to true,
            key(kCGImageSourceThumbnailMaxPixelSize) to minOf(PickedPhoto.MAX_SIDE.toLong(), maxOf(width, height)))
        @Suppress("UNCHECKED_CAST")
        val wanted = CFBridgingRetain(options as Any) as CFDictionaryRef?
        val picture = CGImageSourceCreateThumbnailAtIndex(source, 0u, wanted)
        if (wanted != null) CFRelease(wanted)
        if (picture == null) { Telemetry.log("photo not read: decode"); return null }
        val jpeg = UIImageJPEGRepresentation(UIImage.imageWithCGImage(picture), .95)
        CGImageRelease(picture)
        val image = jpeg?.let { Image.makeFromEncoded(it.copyBytes()).toComposeImageBitmap() } ?: return null
        return PickedPhoto(image, tags(properties))
    } catch (error: Exception) {
        Telemetry.log("photo not read: ${error::class.simpleName}")
        return null
    } finally { CFRelease(source) }
}

@OptIn(ExperimentalForeignApi::class)
private fun key(name: CFStringRef?): Any? = CFBridgingRelease(platform.CoreFoundation.CFRetain(name))

@OptIn(ExperimentalForeignApi::class)
private fun NSDictionary?.value(name: CFStringRef?): Any? = key(name)?.let { this?.objectForKey(it) }
@OptIn(ExperimentalForeignApi::class)
private fun NSDictionary?.number(name: CFStringRef?): Double? = when (val value = value(name)) { is Number -> value.toDouble(); is NSNumber -> value.doubleValue; else -> null }
@OptIn(ExperimentalForeignApi::class)
private fun NSDictionary?.text(name: CFStringRef?): String? = value(name) as? String
@OptIn(ExperimentalForeignApi::class)
private fun NSDictionary?.inner(name: CFStringRef?): NSDictionary? = value(name) as? NSDictionary

@OptIn(ExperimentalForeignApi::class)
private fun tags(properties: NSDictionary?): PhotoTags {
    val gps = properties.inner(kCGImagePropertyGPSDictionary)
    val exif = properties.inner(kCGImagePropertyExifDictionary)
    return PhotoTags(latitude = gps.number(kCGImagePropertyGPSLatitude), latitudeRef = gps.text(kCGImagePropertyGPSLatitudeRef),
        longitude = gps.number(kCGImagePropertyGPSLongitude), longitudeRef = gps.text(kCGImagePropertyGPSLongitudeRef),
        altitudeM = gps.number(kCGImagePropertyGPSAltitude), belowSeaLevel = gps.number(kCGImagePropertyGPSAltitudeRef) == 1.0,
        direction = gps.number(kCGImagePropertyGPSImgDirection), directionRef = gps.text(kCGImagePropertyGPSImgDirectionRef),
        focal35Mm = exif.number(kCGImagePropertyExifFocalLenIn35mmFilm),
        taken = exif.text(kCGImagePropertyExifDateTimeOriginal) ?: properties.inner(kCGImagePropertyTIFFDictionary).text(kCGImagePropertyTIFFDateTime))
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.copyBytes(): ByteArray = ByteArray(length.toInt()).also { out -> if (out.isNotEmpty()) out.usePinned { memcpy(it.addressOf(0), bytes, length) } }

actual fun localEpochMs(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long {
    val parts = NSDateComponents().apply { this.year = year.toLong(); this.month = month.toLong(); this.day = day.toLong(); this.hour = hour.toLong(); this.minute = minute.toLong() }
    return ((NSCalendar(platform.Foundation.NSCalendarIdentifierGregorian).dateFromComponents(parts)?.timeIntervalSince1970 ?: 0.0) * 1000).toLong()
}

actual fun argbPixels(image: ImageBitmap, width: Int, height: Int): IntArray {
    val small = Bitmap().apply { allocPixels(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL)) }
    org.jetbrains.skia.Canvas(small).drawImageRect(Image.makeFromBitmap(image.asSkiaBitmap()), Rect.makeWH(image.width.toFloat(), image.height.toFloat()),
        Rect.makeWH(width.toFloat(), height.toFloat()), SamplingMode.MITCHELL, null, true)
    val bytes = small.readPixels() ?: return IntArray(width * height)
    return IntArray(width * height) { i ->
        val at = i * 4
        (bytes[at + 3].toInt() and 255 shl 24) or (bytes[at + 2].toInt() and 255 shl 16) or (bytes[at + 1].toInt() and 255 shl 8) or (bytes[at].toInt() and 255)
    }
}
