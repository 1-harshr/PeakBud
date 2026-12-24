package com.harsh.peakbud.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import com.harsh.peakbud.core.photo.PhotoTags

/**
 * A photo from the phone, upright and no larger than [MAX_SIDE], with its tags as found (unchecked). [placeHidden]: it came
 * without a place and the system may have taken it out ([rememberPhotoPlaceAccess] can change that).
 */
class PickedPhoto(val image: ImageBitmap, val tags: PhotoTags, val placeHidden: Boolean = false) {
    companion object {
        /** Longest side kept, in pixels: sharp when shared, and small enough to draw on twice in memory. */
        const val MAX_SIDE = 3072
        /** Larger pictures than any phone takes are refused before they are decoded. */
        const val MAX_PIXELS = 300_000_000L
    }
}

/**
 * Opens the system's own picker for one photo when the returned function is called: the app is given that photo only,
 * and no permission to the library. [onPicked] gets a loader to run off the main thread; null from it when the photo
 * can't be read. Not called when nothing was picked.
 */
@Composable
expect fun rememberPhotoPicker(onPicked: (suspend () -> PickedPhoto?) -> Unit): () -> Unit

/**
 * Asks to be given the place saved in picked photos when the returned function is called; [onResult] receives the answer.
 * Android only: iOS hands it over with the photo, unless the person leaves it out in the picker.
 */
@Composable
expect fun rememberPhotoPlaceAccess(onResult: (Boolean) -> Unit): () -> Unit

/** Milliseconds since 1970 for this wall-clock time in the phone's own time zone, so formatting it shows the same time. */
expect fun localEpochMs(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long

/** [image] scaled to [width] × [height] as ARGB pixels, row by row. */
expect fun argbPixels(image: ImageBitmap, width: Int, height: Int): IntArray
