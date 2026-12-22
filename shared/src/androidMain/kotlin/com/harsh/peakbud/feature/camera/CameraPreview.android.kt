package com.harsh.peakbud.feature.camera

import android.hardware.camera2.CameraCharacteristics
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.harsh.peakbud.core.alignment.UprightFrame
import com.harsh.peakbud.core.projection.CameraLens
import com.harsh.peakbud.core.projection.CameraPose
import com.harsh.peakbud.core.model.PeakView
import com.harsh.peakbud.telemetry.Telemetry
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.rememberTrailStrings
import kotlinx.coroutines.delay
import kotlin.math.hypot

@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
@Composable
internal actual fun CameraPreview(modifier: Modifier, onLens: (CameraLens?) -> Unit, onStatus: (String?) -> Unit,
                          alignment: CameraAlignmentController?, rawPose: () -> CameraPose?, peaks: () -> List<PeakView>,
                          capture: PhotoCapture?) {
    val strings = rememberTrailStrings()
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = remember(context) { PreviewView(context).apply {
        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        scaleType = PreviewView.ScaleType.FILL_CENTER
    } }
    val lensCallback by rememberUpdatedState(onLens)
    val statusCallback by rememberUpdatedState(onStatus)
    var optics by remember { mutableStateOf<Triple<Double, Double, Pair<Float, Float>>?>(null) }
    var streaming by remember { mutableStateOf(false) }
    var focalLength by remember { mutableStateOf<Float?>(null) }
    // Read by the analysis thread: preview geometry captured on the main thread.
    val frameGeometry = remember { java.util.concurrent.atomic.AtomicReference<CameraFrameGeometry?>(null) }
    val currentAlignment by rememberUpdatedState(alignment)
    val currentPose by rememberUpdatedState(rawPose)
    val currentPeaks by rememberUpdatedState(peaks)
    // The photo is what the preview shows: PreviewView's own bitmap, already cropped and turned like the screen.
    DisposableEffect(capture, streaming) {
        capture?.grabFrame = if (streaming) ({ view.bitmap?.asImageBitmap() }) else null
        onDispose { capture?.grabFrame = null }
    }
    AndroidView(factory = { view }, modifier = modifier.semantics { contentDescription = if (streaming) strings(Str.live_rear_camera_preview) else strings(Str.camera_preview_starting) })
    DisposableEffect(view, owner) {
        val disposed = java.util.concurrent.atomic.AtomicBoolean(false)
        var provider: ProcessCameraProvider? = null
        var observedCamera: androidx.camera.core.Camera? = null
        var cameraObserver: Observer<androidx.camera.core.CameraState>? = null
        val builder = Preview.Builder().setTargetRotation(view.display?.rotation ?: android.view.Surface.ROTATION_0)
        // Use the focal length actually selected by the camera, rather than guessing
        // from the first entry of a logical multi-camera's supported-lens list.
        androidx.camera.camera2.interop.Camera2Interop.Extender(builder).setSessionCaptureCallback(
            object : android.hardware.camera2.CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(session: android.hardware.camera2.CameraCaptureSession, request: android.hardware.camera2.CaptureRequest, result: android.hardware.camera2.TotalCaptureResult) {
                    val focal = result.get(android.hardware.camera2.CaptureResult.LENS_FOCAL_LENGTH)
                    ContextCompat.getMainExecutor(context).execute { if (!disposed.get() && focal != null) focalLength = focal }
                }
            }
        )
        val preview = builder.build()
        // Frame analysis for "Align with camera": one dedicated worker, latest frame only, small RGBA frames.
        val analysisExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "peakbud-alignment") }
        val analysis = androidx.camera.core.ImageAnalysis.Builder()
            .setBackpressureStrategy(androidx.camera.core.ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(androidx.camera.core.ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setTargetRotation(view.display?.rotation ?: android.view.Surface.ROTATION_0)
            .setResolutionSelector(androidx.camera.core.resolutionselector.ResolutionSelector.Builder()
                .setResolutionStrategy(androidx.camera.core.resolutionselector.ResolutionStrategy(android.util.Size(640, 480),
                    androidx.camera.core.resolutionselector.ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build())
            .build()
        analysis.setAnalyzer(analysisExecutor) { image ->
            try {
                val controller = currentAlignment
                val geometry = frameGeometry.get()
                if (!disposed.get() && geometry != null && controller != null && controller.wantsFrame()) analyseFrame(image, geometry, controller, currentPose(), currentPeaks())
            } catch (error: Exception) {
                Telemetry.error("alignment frame", error)
            } finally {
                image.close()  // every frame, or CameraX stops delivering them
            }
        }
        val streamObserver = Observer<PreviewView.StreamState> { value ->
            streaming = value == PreviewView.StreamState.STREAMING
            if (streaming) statusCallback(null)
            else {
                frameGeometry.set(null)
                lensCallback(null)
                currentAlignment?.reset()
            }
        }
        view.previewStreamState.observe(owner, streamObserver)
        // LiveData does not deliver IDLE while its owner is stopped. Clear camera-derived state immediately.
        val stopObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                streaming = false
                frameGeometry.set(null)
                lensCallback(null)
                currentAlignment?.reset()
            }
        }
        owner.lifecycle.addObserver(stopObserver)
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (!disposed.get()) try {
                provider = future.get()
                check(provider!!.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) { strings(Str.this_phone_has_no_rear_camera_use_home_instead) }
                preview.setSurfaceProvider(view.surfaceProvider)
                // Preview and analysis share the preview's viewport so they cover the same scene. Mapping still goes
                // through sensor coordinates, so it stays correct even if the viewport is not ready yet.
                val group = androidx.camera.core.UseCaseGroup.Builder().addUseCase(preview).addUseCase(analysis)
                view.viewPort?.let { group.setViewPort(it) }
                val camera = provider!!.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, group.build())
                val info = Camera2CameraInfo.from(camera.cameraInfo)
                val physical = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                val pixels = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
                val active = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
                optics = if (physical != null && pixels != null && active != null && physical.width > 0 && physical.height > 0)
                    Triple(pixels.width.toDouble() / physical.width, pixels.height.toDouble() / physical.height,
                        active.exactCenterX() to active.exactCenterY()) else null
                camera.cameraInfo.cameraState.observe(owner, object : Observer<androidx.camera.core.CameraState> {
                    override fun onChanged(value: androidx.camera.core.CameraState) {
                        if (!disposed.get() && value.error != null) { Telemetry.log("camera error ${value.error?.code}"); streaming = false; statusCallback(strings(Str.the_camera_stopped_switch_to_home_and_back_to_restart_it)) }
                    }
                }.also { cameraObserver = it; observedCamera = camera })
            } catch (error: Exception) {
                Telemetry.error("camera start", error)
                statusCallback(strings(Str.couldn_t_start_the_camera_check_camera_access_in_android_settings_or_use_hom))
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            disposed.set(true)
            view.previewStreamState.removeObserver(streamObserver)
            owner.lifecycle.removeObserver(stopObserver)
            cameraObserver?.let { observedCamera?.cameraInfo?.cameraState?.removeObserver(it) }
            cameraObserver = null; observedCamera = null
            analysis.clearAnalyzer()
            provider?.unbind(preview, analysis)
            analysisExecutor.shutdown()
            alignment?.reset()
            frameGeometry.set(null)
            lensCallback(null)
        }
    }
    LaunchedEffect(view, owner, optics, streaming, focalLength) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val o = optics
                val transform = if (streaming) view.sensorToViewTransform else null
                val lens = if (o != null && transform != null && focalLength != null && focalLength!! > 0) {
                    // Transform sensor focal vectors to preview pixels. This incorporates
                    // sensor rotation, stream crop, and PreviewView's FILL_CENTER crop.
                    val (cx, cy) = o.third
                    val points = floatArrayOf(cx, cy, cx + (o.first * focalLength!!).toFloat(), cy, cx, cy + (o.second * focalLength!!).toFloat())
                    transform.mapPoints(points)
                    val fx = hypot((points[2] - points[0]).toDouble(), (points[4] - points[0]).toDouble())
                    val fy = hypot((points[3] - points[1]).toDouble(), (points[5] - points[1]).toDouble())
                    if (fx > 0 && fy > 0) CameraLens(fx, fy, points[0].toDouble(), points[1].toDouble()) else null
                } else null
                frameGeometry.set(if (lens != null && transform != null && view.width > 0 && view.height > 0)
                    CameraFrameGeometry(lens, view.width, view.height, transform) else null)
                lensCallback(lens)
                delay(100)
            }
        }
    }
}

/** Downsample the frame upright, then map boundary points to preview pixels through sensor coordinates. */
private fun analyseFrame(image: androidx.camera.core.ImageProxy, geometry: CameraFrameGeometry, controller: CameraAlignmentController,
                         pose: CameraPose?, peaks: List<PeakView>) {
    val width = geometry.width; val height = geometry.height
    val toPreview = geometry.bufferToView(image.imageInfo.sensorToBufferTransformMatrix) ?: return
    val plane = image.planes[0]
    val buffer = plane.buffer; val rowStride = plane.rowStride; val pixelStride = plane.pixelStride
    val crop = image.cropRect
    val frame = UprightFrame.sample(crop.left, crop.top, crop.width(), crop.height(), image.imageInfo.rotationDegrees, 320) { x, y ->
        val offset = y * rowStride + x * pixelStride
        (0xff shl 24) or ((buffer.get(offset).toInt() and 255) shl 16) or ((buffer.get(offset + 1).toInt() and 255) shl 8) or (buffer.get(offset + 2).toInt() and 255)
    }
    val point = FloatArray(2)
    controller.process(frame, { bx, by ->
        point[0] = bx.toFloat(); point[1] = by.toFloat()
        toPreview.mapPoints(point)
        if (point[0] in 0f..width.toFloat() && point[1] in 0f..height.toFloat()) point[0].toDouble() to point[1].toDouble() else null
    }, geometry.lens, pose, peaks)
}
