package com.harsh.peakbud.feature.camera

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.UIKitView
import com.harsh.peakbud.core.alignment.UprightFrame
import com.harsh.peakbud.core.model.PeakView
import com.harsh.peakbud.core.projection.CameraLens
import com.harsh.peakbud.core.projection.CameraPose
import com.harsh.peakbud.platform.currentDisplayRotation
import com.harsh.peakbud.telemetry.Telemetry
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.rememberTrailStrings
import kotlin.concurrent.AtomicInt
import kotlin.concurrent.AtomicReference
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.tan
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.get
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.useContents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import platform.AVFoundation.*
import platform.CoreGraphics.CGPointMake
import platform.CoreGraphics.CGRectMake
import platform.CoreMedia.CMSampleBufferGetImageBuffer
import platform.CoreMedia.CMSampleBufferRef
import platform.CoreVideo.CVPixelBufferGetBaseAddress
import platform.CoreVideo.CVPixelBufferGetBytesPerRow
import platform.CoreVideo.CVPixelBufferGetHeight
import platform.CoreVideo.CVPixelBufferGetWidth
import platform.CoreVideo.CVPixelBufferLockBaseAddress
import platform.CoreVideo.CVPixelBufferUnlockBaseAddress
import platform.CoreVideo.kCVPixelBufferLock_ReadOnly
import platform.CoreVideo.kCVPixelFormatType_32BGRA
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.QuartzCore.CATransaction
import platform.UIKit.UIColor
import platform.UIKit.UIView
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_queue_create

/** Buffer pixel (x, y) to preview pixels: x' = a*x + b*y + c, y' = d*x + e*y + f, for one buffer size. */
private class FrameGeometry(val lens: CameraLens, val widthPx: Double, val heightPx: Double, val bufferWidth: Int, val bufferHeight: Int,
                            val a: Double, val b: Double, val c: Double, val d: Double, val e: Double, val f: Double) {
    fun toView(x: Double, y: Double): Pair<Double, Double>? {
        val px = a * x + b * y + c; val py = d * x + e * y + f
        return if (px in 0.0..widthPx && py in 0.0..heightPx) px to py else null
    }
    /**
     * The same mapping for frames of [width] × [height]: the output's buffers need not match the active format's size
     * (a session preset scales them), and the map is fixed in normalised sensor coordinates.
     */
    fun forBuffer(width: Int, height: Int): FrameGeometry = if (width == bufferWidth && height == bufferHeight) this else {
        val sx = bufferWidth.toDouble() / width; val sy = bufferHeight.toDouble() / height
        FrameGeometry(lens, widthPx, heightPx, width, height, a * sx, b * sy, c, d * sx, e * sy, f)
    }
}

/** A photo frame copied out of the camera buffer (BGRA rows of [stride] bytes), so it can be turned and cropped later. */
private class FrameCopy(val bytes: ByteArray, val stride: Int, val geometry: FrameGeometry)

/**
 * The frame as the preview shows it: [geometry]'s affine map inverted, so each view pixel samples the buffer
 * (bilinear). Same size as the view, so the labels drawn over the view line up exactly.
 */
@OptIn(ExperimentalForeignApi::class)
private fun viewFrame(copy: FrameCopy): ImageBitmap? {
    val base = copy.bytes; val stride = copy.stride; val geometry = copy.geometry
    val width = geometry.widthPx.toInt(); val height = geometry.heightPx.toInt()
    val det = geometry.a * geometry.e - geometry.b * geometry.d
    if (width <= 0 || height <= 0 || det == 0.0) return null
    // Inverse of [a b; d e]: view offset to buffer pixel.
    val ia = geometry.e / det; val ib = -geometry.b / det; val id = -geometry.d / det; val ie = geometry.a / det
    val maxX = geometry.bufferWidth - 1; val maxY = geometry.bufferHeight - 1
    val out = ByteArray(width * height * 4)
    var o = 0
    for (y in 0 until height) {
        val vy = y + .5 - geometry.f
        for (x in 0 until width) {
            val vx = x + .5 - geometry.c
            val bx = (ia * vx + ib * vy - .5).coerceIn(0.0, maxX.toDouble())
            val by = (id * vx + ie * vy - .5).coerceIn(0.0, maxY.toDouble())
            val x0 = bx.toInt(); val y0 = by.toInt()
            val x1 = if (x0 < maxX) x0 + 1 else x0; val y1 = if (y0 < maxY) y0 + 1 else y0
            val fx = bx - x0; val fy = by - y0
            val p00 = y0 * stride + x0 * 4; val p10 = y0 * stride + x1 * 4
            val p01 = y1 * stride + x0 * 4; val p11 = y1 * stride + x1 * 4
            // BGRA in, RGBA out.
            for (channel in 0..2) {
                val top = (base[p00 + channel].toInt() and 255) * (1 - fx) + (base[p10 + channel].toInt() and 255) * fx
                val bottom = (base[p01 + channel].toInt() and 255) * (1 - fx) + (base[p11 + channel].toInt() and 255) * fx
                out[o + 2 - channel] = (top * (1 - fy) + bottom * fy + .5).toInt().toByte()
            }
            out[o + 3] = -1
            o += 4
        }
    }
    val bitmap = Bitmap()
    if (!bitmap.allocPixels(ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.OPAQUE))) return null
    bitmap.installPixels(out)
    return bitmap.asComposeImageBitmap()
}

/** Hosts the preview layer and keeps it the size of the view. */
@OptIn(ExperimentalForeignApi::class)
private class PreviewHost(val layerView: AVCaptureVideoPreviewLayer) : UIView(frame = CGRectMake(0.0, 0.0, 0.0, 0.0)) {
    // Black like any viewfinder, so no camera (or the moment before the first frame) isn't a white box in dark scenes.
    init { backgroundColor = UIColor.blackColor; layer.addSublayer(layerView) }
    override fun layoutSubviews() {
        super.layoutSubviews()
        CATransaction.begin(); CATransaction.setDisableActions(true)
        layerView.frame = bounds
        CATransaction.commit()
    }
}

/** Receives camera frames on the capture queue and hands upright copies to the alignment controller. */
@OptIn(ExperimentalForeignApi::class)
private class FrameTap(private val geometry: AtomicReference<FrameGeometry?>, private val ready: () -> Boolean,
                       private val grab: AtomicReference<((FrameCopy?) -> Unit)?>,
                       private val deliver: (UprightFrame, FrameGeometry) -> Unit) : NSObject(), AVCaptureVideoDataOutputSampleBufferDelegateProtocol {
    /** Frames the camera delivered, and how many arrived with no frame mapping yet: for diagnosing a stalled camera. */
    val arrived = AtomicInt(0)
    val unmapped = AtomicInt(0)
    override fun captureOutput(output: AVCaptureOutput, didOutputSampleBuffer: CMSampleBufferRef?, fromConnection: AVCaptureConnection) {
        arrived.incrementAndGet()
        val current = geometry.value ?: run { unmapped.incrementAndGet(); return }
        val photo = grab.value
        if (photo == null && !ready()) return
        val pixels = CMSampleBufferGetImageBuffer(didOutputSampleBuffer) ?: return
        CVPixelBufferLockBaseAddress(pixels, kCVPixelBufferLock_ReadOnly)
        try {
            val width = CVPixelBufferGetWidth(pixels).toInt(); val height = CVPixelBufferGetHeight(pixels).toInt()
            val known = current.forBuffer(width, height)
            val base: CPointer<ByteVar> = CVPixelBufferGetBaseAddress(pixels)?.reinterpret() ?: return
            val stride = CVPixelBufferGetBytesPerRow(pixels).toInt()
            // A photo only copies the buffer here (fast); turning and cropping it happens off the camera queue.
            if (photo != null && grab.compareAndSet(photo, null)) {
                photo(try { FrameCopy(base.readBytes(stride * height), stride, known) } catch (error: Exception) { Telemetry.error("photo frame", error); null })
                if (!ready()) return
            }
            // The buffer is in the sensor's landscape orientation; turn it upright for the current screen orientation.
            val rotation = when (lastRotation.value) { 1 -> 0; 2 -> 270; 3 -> 180; else -> 90 }
            val frame = UprightFrame.sample(0, 0, width, height, rotation, 320) { x, y ->
                val offset = y * stride + x * 4  // BGRA
                (0xff shl 24) or ((base[offset + 2].toInt() and 255) shl 16) or ((base[offset + 1].toInt() and 255) shl 8) or (base[offset].toInt() and 255)
            }
            deliver(frame, known)
        } catch (error: Exception) {
            Telemetry.error("alignment frame", error)
        } finally {
            CVPixelBufferUnlockBaseAddress(pixels, kCVPixelBufferLock_ReadOnly)
        }
    }

}

/** Screen rotation for the capture queue, published from the main thread. */
private val lastRotation = AtomicReference(0)

private fun previewAngle(rotation: Int): Double = when (rotation) { 1 -> 0.0; 2 -> 270.0; 3 -> 180.0; else -> 90.0 }

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
@Composable
internal actual fun CameraPreview(modifier: Modifier, onLens: (CameraLens?) -> Unit, onStatus: (String?) -> Unit,
                                  alignment: CameraAlignmentController?, rawPose: () -> CameraPose?, peaks: () -> List<PeakView>,
                                  capture: PhotoCapture?) {
    val strings = rememberTrailStrings()
    val density = LocalDensity.current.density.toDouble()
    val lensCallback by rememberUpdatedState(onLens)
    val statusCallback by rememberUpdatedState(onStatus)
    val currentAlignment by rememberUpdatedState(alignment)
    val currentPose by rememberUpdatedState(rawPose)
    val currentPeaks by rememberUpdatedState(peaks)
    var streaming by remember { mutableStateOf(false) }
    val session = remember { AVCaptureSession() }
    val previewLayer = remember { AVCaptureVideoPreviewLayer(session = session).apply { videoGravity = AVLayerVideoGravityResizeAspectFill } }
    val host = remember { PreviewHost(previewLayer) }
    val geometry = remember { AtomicReference<FrameGeometry?>(null) }
    val grab = remember { AtomicReference<((FrameCopy?) -> Unit)?>(null) }
    val queue = remember { dispatch_queue_create("peakbud.camera", null) }
    // The session can stop behind the app's back (a share extension or another app taking the camera, a media
    // services reset); start it again rather than leave a frozen preview and a shutter that never gets a frame.
    fun restart(why: String) = dispatch_async(queue) {
        if (!session.running && !session.interrupted) { Telemetry.log("camera: restarting after $why"); session.startRunning() }
    }
    val tap = remember { AtomicReference<FrameTap?>(null) }
    // A photo is the next camera frame, copied on the camera queue, then turned and cropped like the preview off the main thread.
    DisposableEffect(capture, streaming) {
        capture?.grabFrame = if (streaming) ({
            suspend fun nextFrame() = withTimeoutOrNull(2_000) {
                suspendCancellableCoroutine { continuation ->
                    val handler: (FrameCopy?) -> Unit = { frame -> dispatch_async(dispatch_get_main_queue()) { if (continuation.isActive) continuation.resume(frame) } }
                    grab.value = handler
                    continuation.invokeOnCancellation { grab.compareAndSet(handler, null) }
                }
            }
            // A stalled camera (seen after the share sheet) gets a full restart and one more try, so the tap still counts.
            val copy = nextFrame() ?: run {
                val counts = tap.value?.let { "frames=${it.arrived.value}, unmapped=${it.unmapped.value}" } ?: "no tap"
                Telemetry.log("photo: no camera frame within 2 s (running=${session.running}, interrupted=${session.interrupted}, mapped=${geometry.value != null}, $counts)")
                dispatch_async(queue) { session.stopRunning(); session.startRunning() }
                nextFrame().also { Telemetry.log("photo: after restarting the camera, frame=${it != null}") }
            }
            copy?.let { withContext(Dispatchers.Default) { viewFrame(it) } }
        }) else null
        onDispose { capture?.grabFrame = null }
    }
    var device by remember { mutableStateOf<AVCaptureDevice?>(null) }
    var noCamera by remember { mutableStateOf(false) }

    UIKitView(factory = { host }, modifier = modifier.semantics {
        contentDescription = if (noCamera) strings(Str.this_phone_has_no_rear_camera_use_home_instead) else if (streaming) strings(Str.live_rear_camera_preview) else strings(Str.camera_preview_starting)
    })

    DisposableEffect(session) {
        val center = NSNotificationCenter.defaultCenter
        val observers = listOf(
            center.addObserverForName(AVCaptureSessionRuntimeErrorNotification, session, null) { _ -> restart("a camera error") },
            center.addObserverForName(AVCaptureSessionInterruptionEndedNotification, session, null) { _ -> restart("an interruption") },
            center.addObserverForName(UIApplicationDidBecomeActiveNotification, null, null) { _ -> restart("returning to the app") },
        )
        val frameTap = FrameTap(geometry, { currentAlignment?.wantsFrame() == true }, grab) { frame, known ->
            currentAlignment?.process(frame, { x, y -> known.toView(x, y) }, known.lens, currentPose(), currentPeaks())
        }
        tap.value = frameTap
        val output = AVCaptureVideoDataOutput().apply {
            // kCVPixelBufferPixelFormatTypeKey is the string "PixelFormatType".
            videoSettings = mapOf<Any?, Any>("PixelFormatType" to NSNumber(unsignedInt = kCVPixelFormatType_32BGRA))
            alwaysDiscardsLateVideoFrames = true
            setSampleBufferDelegate(frameTap, queue)
        }
        val camera = AVCaptureDevice.defaultDeviceWithDeviceType(AVCaptureDeviceTypeBuiltInWideAngleCamera, AVMediaTypeVideo, AVCaptureDevicePositionBack)
        if (camera == null) { noCamera = true; statusCallback(strings(Str.this_phone_has_no_rear_camera_use_home_instead)) }
        else {
            val input = AVCaptureDeviceInput.deviceInputWithDevice(camera, null)
            session.beginConfiguration()
            // 1080p so photos stay sharp; alignment samples its frames down anyway.
            session.sessionPreset = if (session.canSetSessionPreset(AVCaptureSessionPreset1920x1080)) AVCaptureSessionPreset1920x1080 else AVCaptureSessionPreset1280x720
            if (input != null && session.canAddInput(input)) session.addInput(input)
            if (session.canAddOutput(output)) session.addOutput(output)
            session.commitConfiguration()
            if (input == null) statusCallback(strings(Str.couldn_t_start_the_camera_check_camera_access_in_android_settings_or_use_hom))
            else {
                device = camera
                dispatch_async(queue) {
                    session.startRunning()
                    dispatch_async(dispatch_get_main_queue()) {
                        streaming = session.running
                        if (session.running) statusCallback(null)
                        else statusCallback(strings(Str.couldn_t_start_the_camera_check_camera_access_in_android_settings_or_use_hom))
                    }
                }
            }
        }
        onDispose {
            observers.forEach { center.removeObserver(it) }
            output.setSampleBufferDelegate(null, null)
            dispatch_async(queue) { session.stopRunning() }
            alignment?.reset()
            geometry.value = null
            lensCallback(null)
        }
    }

    // Recompute the lens and frame mapping as layout and orientation change, like Android's 100 ms poll.
    LaunchedEffect(streaming, device) {
        val camera = device ?: return@LaunchedEffect
        if (!streaming) return@LaunchedEffect
        while (true) {
            val rotation = currentDisplayRotation()
            lastRotation.value = rotation
            previewLayer.connection?.let { connection ->
                val angle = previewAngle(rotation)
                if (connection.isVideoRotationAngleSupported(angle) && connection.videoRotationAngle != angle) connection.videoRotationAngle = angle
            }
            val dimensions = camera.activeFormat.formatDescription.let { platform.CoreMedia.CMVideoFormatDescriptionGetDimensions(it) }
            val bufferWidth = dimensions.useContents { width }; val bufferHeight = dimensions.useContents { height }
            val viewWidth = host.bounds.useContents { size.width } * density
            val viewHeight = host.bounds.useContents { size.height } * density
            val fieldOfView = camera.activeFormat.videoFieldOfView.toDouble()
            val known = if (viewWidth > 0 && viewHeight > 0 && fieldOfView > 0 && bufferWidth > 0 && bufferHeight > 0) {
                // Normalised capture-device points (0..1 across the landscape sensor) to preview pixels.
                fun map(u: Double, v: Double) = previewLayer.pointForCaptureDevicePointOfInterest(CGPointMake(u, v)).useContents { x * density to y * density }
                val origin = map(0.0, 0.0); val right = map(1.0, 0.0); val down = map(0.0, 1.0)
                val a = (right.first - origin.first) / bufferWidth; val d = (right.second - origin.second) / bufferWidth
                val b = (down.first - origin.first) / bufferHeight; val e = (down.second - origin.second) / bufferHeight
                // Focal length in buffer pixels from the horizontal field of view of the sensor's long side.
                val focal = bufferWidth / 2.0 / tan(fieldOfView * PI / 360)
                val cx = bufferWidth / 2.0; val cy = bufferHeight / 2.0
                fun view(x: Double, y: Double) = (a * x + b * y + origin.first) to (d * x + e * y + origin.second)
                val centre = view(cx, cy); val alongX = view(cx + focal, cy); val alongY = view(cx, cy + focal)
                val fx = hypot(alongX.first - centre.first, alongY.first - centre.first)
                val fy = hypot(alongX.second - centre.second, alongY.second - centre.second)
                if (fx > 0 && fy > 0) FrameGeometry(CameraLens(fx, fy, centre.first, centre.second), viewWidth, viewHeight, bufferWidth, bufferHeight,
                    a, b, origin.first, d, e, origin.second) else null
            } else null
            geometry.value = known
            lensCallback(known?.lens)
            delay(100)
        }
    }
}
