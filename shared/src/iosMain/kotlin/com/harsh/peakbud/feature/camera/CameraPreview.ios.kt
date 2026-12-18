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
import kotlin.concurrent.AtomicReference
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.tan
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.get
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.useContents
import kotlinx.coroutines.delay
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
import platform.Foundation.NSNumber
import platform.QuartzCore.CATransaction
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
}

/** Hosts the preview layer and keeps it the size of the view. */
@OptIn(ExperimentalForeignApi::class)
private class PreviewHost(val layerView: AVCaptureVideoPreviewLayer) : UIView(frame = CGRectMake(0.0, 0.0, 0.0, 0.0)) {
    init { layer.addSublayer(layerView) }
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
                       private val deliver: (UprightFrame, FrameGeometry) -> Unit) : NSObject(), AVCaptureVideoDataOutputSampleBufferDelegateProtocol {
    override fun captureOutput(output: AVCaptureOutput, didOutputSampleBuffer: CMSampleBufferRef?, fromConnection: AVCaptureConnection) {
        val known = geometry.value ?: return
        if (!ready()) return
        val pixels = CMSampleBufferGetImageBuffer(didOutputSampleBuffer) ?: return
        CVPixelBufferLockBaseAddress(pixels, kCVPixelBufferLock_ReadOnly)
        try {
            val width = CVPixelBufferGetWidth(pixels).toInt(); val height = CVPixelBufferGetHeight(pixels).toInt()
            if (width != known.bufferWidth || height != known.bufferHeight) return
            val base: CPointer<ByteVar> = CVPixelBufferGetBaseAddress(pixels)?.reinterpret() ?: return
            val stride = CVPixelBufferGetBytesPerRow(pixels).toInt()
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
                                  alignment: CameraAlignmentController?, rawPose: () -> CameraPose?, peaks: () -> List<PeakView>) {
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
    var device by remember { mutableStateOf<AVCaptureDevice?>(null) }

    UIKitView(factory = { host }, modifier = modifier.semantics {
        contentDescription = if (streaming) strings(Str.live_rear_camera_preview) else strings(Str.camera_preview_starting)
    })

    DisposableEffect(session) {
        val queue = dispatch_queue_create("peakbud.camera", null)
        val tap = FrameTap(geometry, { currentAlignment?.wantsFrame() == true }) { frame, known ->
            currentAlignment?.process(frame, { x, y -> known.toView(x, y) }, known.lens, currentPose(), currentPeaks())
        }
        val output = AVCaptureVideoDataOutput().apply {
            // kCVPixelBufferPixelFormatTypeKey is the string "PixelFormatType".
            videoSettings = mapOf<Any?, Any>("PixelFormatType" to NSNumber(unsignedInt = kCVPixelFormatType_32BGRA))
            alwaysDiscardsLateVideoFrames = true
            setSampleBufferDelegate(tap, queue)
        }
        val camera = AVCaptureDevice.defaultDeviceWithDeviceType(AVCaptureDeviceTypeBuiltInWideAngleCamera, AVMediaTypeVideo, AVCaptureDevicePositionBack)
        if (camera == null) statusCallback(strings(Str.this_phone_has_no_rear_camera_use_home_instead))
        else {
            val input = AVCaptureDeviceInput.deviceInputWithDevice(camera, null)
            session.beginConfiguration()
            session.sessionPreset = AVCaptureSessionPreset1280x720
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
