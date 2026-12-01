package app.vyta.ui.scanner

import android.content.Context
import android.util.Size
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfoUnavailableException
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.TorchState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.vyta.shared.scanner.PixelRect
import app.vyta.shared.scanner.ScanFrameProcessor
import app.vyta.shared.scanner.ScanOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

/** What the camera needs to know from the screen; the host reports back through the callbacks. */
@Suppress("LongParameterList") // one flat description of what the screen wants from the camera
class CameraSession(
    /** Codes are read only while this is true (a sheet or another screen on top: false). */
    val analyzing: Boolean,
    /** What the user asked for; the camera's own torch state (reported back) is the truth. */
    val torchWanted: Boolean,
    /** Bumped by "Повторить": a new value binds the camera again. */
    val attempt: Int,
    /** The viewfinder frame in window pixels; only that part of the image is read. */
    val viewfinderInWindow: State<PixelRect?>,
    val onOutcome: (ScanOutcome) -> Unit,
    val onTorchAvailable: (Boolean) -> Unit,
    /** The camera's torch state, as it is (also "off" when the camera closes). */
    val onTorchState: (Boolean) -> Unit,
    val onFailure: () -> Unit,
)

/**
 * The live camera of the scanner screen. An interface so UI tests (no camera under Robolectric) bring a fake that
 * emits codes; the app uses [CameraXScannerHost].
 */
interface ScannerCameraHost {
    @Composable
    fun Camera(session: CameraSession, modifier: Modifier)
}

private const val ANALYSIS_WIDTH = 1280
private const val ANALYSIS_HEIGHT = 720

/** CameraX preview plus an analysis use case that reads codes with [ZxingBarcodeDecoder]. */
class CameraXScannerHost : ScannerCameraHost {
    @Composable
    override fun Camera(session: CameraSession, modifier: Modifier) {
        val context = LocalContext.current
        val lifecycleOwner = LocalLifecycleOwner.current
        val current = rememberUpdatedState(session)
        val geometry = remember { AtomicReference<ViewfinderGeometry?>(null) }
        val camera = remember { AtomicReference<Camera?>(null) }
        val previewView =
            remember { PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
        val analyzer =
            remember {
                BarcodeAnalyzer(
                    processor = ScanFrameProcessor<ImageProxy>(ZxingBarcodeDecoder()),
                    geometry = geometry,
                    onOutcome = { current.value.onOutcome(it) },
                    postToMain = { block -> ContextCompat.getMainExecutor(context).execute(block) },
                )
            }
        LaunchedEffect(session.analyzing) { analyzer.setEnabled(session.analyzing) }
        LaunchedEffect(session.torchWanted) { camera.get()?.cameraControl?.enableTorch(session.torchWanted) }
        // Bound again for every attempt; unbound when the screen leaves or the owner stops.
        LaunchedEffect(lifecycleOwner, session.attempt) {
            runCamera(context, lifecycleOwner, previewView, analyzer, camera) { current.value }
        }
        // The crop follows both the frame and the preview: either may be laid out after the other, or move.
        var viewInWindow by remember { mutableStateOf<Rect?>(null) }
        LaunchedEffect(Unit) {
            snapshotFlow { current.value.viewfinderInWindow.value to viewInWindow }.collect { (frame, view) ->
                geometry.set(if (frame == null || view == null) null else viewfinderGeometry(frame, view))
            }
        }
        AndroidView(
            factory = { previewView },
            modifier = modifier.onGloballyPositioned { viewInWindow = it.boundsInWindow() },
        )
    }
}

/** The frame relative to the preview view, both given in window pixels. */
private fun viewfinderGeometry(frame: PixelRect, view: Rect): ViewfinderGeometry {
    val left = view.left.roundToInt()
    val top = view.top.roundToInt()
    return ViewfinderGeometry(
        frame = PixelRect(frame.left - left, frame.top - top, frame.right - left, frame.bottom - top),
        viewWidth = view.width.roundToInt(),
        viewHeight = view.height.roundToInt(),
    )
}

/**
 * One binding of the camera: preview and analysis until the coroutine is cancelled. The analysis thread belongs to
 * the binding: it is stopped, after the use cases are unbound, whatever ends it.
 */
@Suppress("LongParameterList") // the pieces of one camera binding
private suspend fun runCamera(
    context: Context,
    lifecycleOwner: LifecycleOwner,
    previewView: PreviewView,
    analyzer: BarcodeAnalyzer,
    holder: AtomicReference<Camera?>,
    latest: () -> CameraSession,
) {
    val provider =
        try {
            context.awaitCameraProvider()
        } catch (_: ExecutionException) {
            latest().onFailure()
            return
        }
    val executor = Executors.newSingleThreadExecutor()
    val analysis = analysisUseCase().also { it.setAnalyzer(executor, analyzer) }
    var wasOpen = false
    val errorWatcher =
        Observer<CameraState> { state ->
            if (state.isFatal(wasOpen)) latest().onFailure()
            if (state.type == CameraState.Type.OPEN) wasOpen = true
        }
    val torchWatcher = Observer<Int> { latest().onTorchState(it == TorchState.ON) }
    var bound: Camera? = null
    try {
        provider.unbindAll()
        val preview = previewUseCase().also { it.surfaceProvider = previewView.surfaceProvider }
        bound = provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
        holder.set(bound)
        val hasFlash = bound.cameraInfo.hasFlashUnit()
        latest().onTorchAvailable(hasFlash)
        if (hasFlash) {
            bound.cameraInfo.torchState.observe(lifecycleOwner, torchWatcher)
            bound.cameraControl.enableTorch(latest().torchWanted)
        }
        bound.cameraInfo.cameraState.observe(lifecycleOwner, errorWatcher)
        awaitCancellation()
    } catch (e: CancellationException) {
        // The screen left the composition (manual entry, a sheet, navigation): a normal end, not a camera failure.
        // Must come first: a cancellation is an IllegalStateException and would otherwise land in the branch below.
        throw e
    } catch (_: IllegalArgumentException) {
        // No camera matches the selector (a device with only a front camera, a removed external one).
        latest().onFailure()
    } catch (_: IllegalStateException) {
        // The use cases are bound elsewhere or the lifecycle is already destroyed.
        latest().onFailure()
    } catch (_: CameraInfoUnavailableException) {
        latest().onFailure()
    } finally {
        bound?.cameraInfo?.cameraState?.removeObserver(errorWatcher)
        bound?.cameraInfo?.torchState?.removeObserver(torchWatcher)
        analysis.clearAnalyzer()
        holder.set(null)
        provider.unbindAll()
        executor.shutdown()
        // The torch goes out with the camera: the button must not keep claiming it is on.
        latest().onTorchState(false)
        latest().onTorchAvailable(false)
    }
}

/**
 * Only a critical error (camera disabled, fatal) or any error once the camera had been open in this binding ends it.
 * A recoverable one while it is still opening (another app holds the camera for a moment) is retried by CameraX.
 */
internal fun CameraState.isFatal(wasOpen: Boolean): Boolean {
    val error = error ?: return false
    return error.type == CameraState.ErrorType.CRITICAL || wasOpen
}

/** ~1280x720, the newest frame only: a slow decode drops frames instead of queueing them. */
private fun analysisUseCase(): ImageAnalysis =
    ImageAnalysis
        .Builder()
        .setResolutionSelector(
            ResolutionSelector
                .Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(ANALYSIS_WIDTH, ANALYSIS_HEIGHT),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                    ),
                ).build(),
        ).setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
        .build()

/** Same aspect ratio as the analysis, so the frame the user sees is the frame that is read. */
private fun previewUseCase(): Preview =
    Preview
        .Builder()
        .setResolutionSelector(
            ResolutionSelector
                .Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .build(),
        ).build()

private suspend fun Context.awaitCameraProvider(): ProcessCameraProvider =
    suspendCancellableCoroutine { continuation ->
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener(
            {
                try {
                    continuation.resume(future.get())
                } catch (e: ExecutionException) {
                    continuation.resumeWithException(e)
                }
            },
            ContextCompat.getMainExecutor(this),
        )
    }
