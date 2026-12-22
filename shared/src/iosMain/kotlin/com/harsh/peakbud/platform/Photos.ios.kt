package com.harsh.peakbud.platform

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.suspendCancellableCoroutine
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import platform.Foundation.NSData
import platform.Foundation.create
import platform.Photos.PHAccessLevelAddOnly
import platform.Photos.PHAssetChangeRequest
import platform.Photos.PHAuthorizationStatusAuthorized
import platform.Photos.PHAuthorizationStatusLimited
import platform.Photos.PHPhotoLibrary
import platform.UIKit.UIImage
import kotlin.coroutines.resume

actual fun softwareCopy(image: ImageBitmap): ImageBitmap = image

/** [image] as a JPEG UIImage, for Photos and the share sheet. */
@OptIn(ExperimentalForeignApi::class)
internal fun photoUiImage(image: ImageBitmap): UIImage? {
    val jpeg = Image.makeFromBitmap(image.asSkiaBitmap()).encodeToData(EncodedImageFormat.JPEG, 92)?.bytes ?: return null
    val data = jpeg.usePinned { NSData.create(bytes = it.addressOf(0), length = jpeg.size.toULong()) }
    return UIImage.imageWithData(data)
}

/** Adds [picture] to Photos, asking for add-only access the first time; false if refused or it failed. */
internal suspend fun saveToPhotos(picture: UIImage): Boolean {
    val status = suspendCancellableCoroutine { continuation ->
        PHPhotoLibrary.requestAuthorizationForAccessLevel(PHAccessLevelAddOnly) { status -> if (continuation.isActive) continuation.resume(status) }
    }
    if (status != PHAuthorizationStatusAuthorized && status != PHAuthorizationStatusLimited) return false
    return suspendCancellableCoroutine { continuation ->
        PHPhotoLibrary.sharedPhotoLibrary().performChanges({ PHAssetChangeRequest.creationRequestForAssetFromImage(picture) }) { ok, _ ->
            if (continuation.isActive) continuation.resume(ok)
        }
    }
}
