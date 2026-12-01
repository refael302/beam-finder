package io.github.refael302.beamfinder.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import io.github.refael302.beamfinder.settings.CameraFacing
import io.github.refael302.beamfinder.settings.ExposureLevel
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Camera parameters controlled from the Detect screen. */
data class CameraTuning(
    /** 0..1 CameraX linear zoom on the bound physical lens (session only). */
    val linearZoom: Float = 0f,
    /** Exposure compensation level (from settings). */
    val exposureLevel: ExposureLevel = ExposureLevel.VeryLow,
)

/**
 * CameraX wrapper: Preview + ImageAnalysis (YUV_420_888, ~1280x720, keep-only-latest) bound with
 * the PreviewView's ViewPort so the analysis crop rect equals the visible preview area.
 * Prefers a single physical lens (no logical multi-cam zoom switching). Zoom uses CameraX
 * linear zoom on that lens (sensor crop in the camera pipeline — sharper than UI scale).
 * Main-thread only.
 */
class CameraController(private val context: Context) {
    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "beam-analysis")
    }
    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var tuning = CameraTuning()

    /** The facing actually bound (may differ from the request if that camera is missing). */
    var boundFacing: CameraFacing? = null
        private set

    /**
     * Binds preview + analysis to [owner]. Suspends until the PreviewView is laid out.
     * @throws NoCameraException if the device has no usable camera.
     */
    suspend fun bind(
        owner: LifecycleOwner,
        previewView: PreviewView,
        facing: CameraFacing,
        analyzer: ImageAnalysis.Analyzer,
    ) {
        val provider = provider ?: awaitProvider().also { provider = it }
        val viewPort = awaitViewPort(previewView)

        val selector = pickSelector(provider, facing)
        val resolution = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(
                ResolutionStrategy(ANALYSIS_SIZE, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
            )
            .build()
        val preview = Preview.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .build(),
            )
            .build()
            .also { it.setSurfaceProvider(previewView.surfaceProvider) }
        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(resolution)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
            .build()
            .also { it.setAnalyzer(analysisExecutor, analyzer) }

        val group = UseCaseGroup.Builder()
            .setViewPort(viewPort)
            .addUseCase(preview)
            .addUseCase(analysis)
            .build()

        provider.unbindAll()
        camera = provider.bindToLifecycle(owner, selector, group)
        boundFacing = if (facing == CameraFacing.Front) {
            if (hasFacing(provider, CameraSelector.LENS_FACING_FRONT)) CameraFacing.Front else CameraFacing.Back
        } else {
            if (hasFacing(provider, CameraSelector.LENS_FACING_BACK)) CameraFacing.Back else CameraFacing.Front
        }
        applyAll()
    }

    fun unbind() {
        provider?.unbindAll()
        camera = null
        boundFacing = null
    }

    fun release() {
        unbind()
        analysisExecutor.shutdown()
    }

    /** Stores [newTuning] and applies whatever changed to the bound camera (if any). */
    fun setTuning(newTuning: CameraTuning) {
        val old = tuning
        tuning = newTuning
        val cam = camera ?: return
        // Always push zoom: after screen off/on CameraX may reset hardware zoom while our
        // stored value is unchanged, so an equality check would skip the restore.
        cam.cameraControl.setLinearZoom(newTuning.linearZoom)
        if (old.exposureLevel != newTuning.exposureLevel) applyExposure(cam)
    }

    /** Force-applies the current [tuning] (zoom/exposure/AF). Call on lifecycle START after resume. */
    fun reapplyTuning() = applyAll()

    private fun applyAll() {
        val cam = camera ?: return
        cam.cameraControl.setLinearZoom(tuning.linearZoom)
        applyExposure(cam)
        applyContinuousAf(cam)
    }

    private fun applyExposure(cam: Camera) {
        val exposure = cam.cameraInfo.exposureState
        if (exposure.isExposureCompensationSupported) {
            val range = exposure.exposureCompensationRange
            cam.cameraControl.setExposureCompensationIndex(
                tuning.exposureLevel.compensationIndex(range.lower, range.upper),
            )
        }
    }

    /** Forces continuous autofocus (some OEMs, e.g. Galaxy S25, stay soft/fixed without an explicit mode). */
    @OptIn(ExperimentalCamera2Interop::class)
    private fun applyContinuousAf(cam: Camera) {
        cam.cameraControl.cancelFocusAndMetering()
        val mode = continuousAfMode(cam) ?: return
        val options = CaptureRequestOptions.Builder()
            .setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, mode)
            .build()
        Camera2CameraControl.from(cam.cameraControl).setCaptureRequestOptions(options)
    }

    /** Best supported continuous AF mode, or null on fixed-focus cameras. */
    @OptIn(ExperimentalCamera2Interop::class)
    private fun continuousAfMode(cam: Camera): Int? {
        val modes = Camera2CameraInfo.from(cam.cameraInfo)
            .getCameraCharacteristic(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
            ?: intArrayOf()
        return when {
            modes.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) ->
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
            modes.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO) ->
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
            modes.contains(CaptureRequest.CONTROL_AF_MODE_AUTO) ->
                CaptureRequest.CONTROL_AF_MODE_AUTO
            else -> null
        }
    }

    /**
     * Prefer a single physical lens for [facing] so OEM logical multi-cam does not switch
     * sensors while the user zooms. Falls back to the default facing selector.
     */
    @OptIn(ExperimentalCamera2Interop::class)
    private fun pickSelector(provider: ProcessCameraProvider, facing: CameraFacing): CameraSelector {
        val lensFacing = if (facing == CameraFacing.Front) {
            CameraSelector.LENS_FACING_FRONT
        } else {
            CameraSelector.LENS_FACING_BACK
        }
        val preferred = CameraSelector.Builder()
            .requireLensFacing(lensFacing)
            .addCameraFilter { infos ->
                val forFacing = infos.filter { it.lensFacing == lensFacing }
                val physical = forFacing.filterNot { isLogicalMultiCamera(it) }
                val pool = physical.ifEmpty { forFacing }
                val chosen = pickPrimaryWide(pool)
                if (chosen != null) listOf(chosen) else emptyList()
            }
            .build()
        if (hasCamera(provider, preferred)) return preferred

        val fallbackFacing = if (facing == CameraFacing.Front) {
            CameraSelector.LENS_FACING_BACK
        } else {
            CameraSelector.LENS_FACING_FRONT
        }
        val fallback = CameraSelector.Builder().requireLensFacing(fallbackFacing).build()
        return when {
            hasCamera(provider, fallback) -> fallback
            else -> throw NoCameraException()
        }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun isLogicalMultiCamera(info: CameraInfo): Boolean {
        val caps = Camera2CameraInfo.from(info)
            .getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            ?: return false
        return caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)
    }

    /**
     * Among physical candidates, pick the median focal length — usually the main wide when the
     * set is ultrawide + wide + tele.
     */
    @OptIn(ExperimentalCamera2Interop::class)
    private fun pickPrimaryWide(infos: List<CameraInfo>): CameraInfo? {
        if (infos.isEmpty()) return null
        if (infos.size == 1) return infos[0]
        data class Cand(val info: CameraInfo, val focal: Float)
        val ranked = infos.map { info ->
            val focal = Camera2CameraInfo.from(info)
                .getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                ?.firstOrNull()
                ?: Float.POSITIVE_INFINITY
            Cand(info, focal)
        }.sortedBy { it.focal }
        return ranked[ranked.size / 2].info
    }

    private fun hasFacing(provider: ProcessCameraProvider, lensFacing: Int): Boolean =
        hasCamera(provider, CameraSelector.Builder().requireLensFacing(lensFacing).build())

    private fun hasCamera(provider: ProcessCameraProvider, selector: CameraSelector): Boolean =
        try {
            provider.hasCamera(selector)
        } catch (_: Exception) {
            false
        }

    private suspend fun awaitProvider(): ProcessCameraProvider = suspendCancellableCoroutine { cont ->
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                try {
                    cont.resume(future.get())
                } catch (e: Exception) {
                    cont.resumeWithException(e)
                }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    /** PreviewView.viewPort is null until the view is attached and laid out. */
    private suspend fun awaitViewPort(previewView: PreviewView): ViewPort {
        while (true) {
            previewView.viewPort?.let { return it }
            delay(16)
        }
    }

    class NoCameraException : Exception("No camera available")

    private companion object {
        val ANALYSIS_SIZE = Size(1280, 720)
    }
}
