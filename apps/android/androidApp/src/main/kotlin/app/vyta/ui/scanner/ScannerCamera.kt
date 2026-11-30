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
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.vyta.shared.scanner.PixelRect
import app.vyta.shared.scanner.ScanFrameProcessor
import app.vyta.shared.scanner.ScanOutcome
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** What the camera needs to know from the screen; the host reports back through the callbacks. */
@Suppress("LongParameterList") // one flat description of what the screen wants from the camera
class CameraSession(
    /** Codes are read only while this is true (a sheet or another screen on top: false). */
    val analyzing: Boolean,
    val torchOn: Boolean,
    /** Bumped by "Повторить": a new value binds the camera again. */
    val attempt: Int,
    /** The viewfinder frame in window pixels; only that part of the image is read. */
    val viewfinderInWindow: State<PixelRect?>,
    val onOutcome: (ScanOutcome) -> Unit,
    val onTorchAvailable: (Boolean) -> Unit,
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
        val executor = remember { Executors.newSingleThreadExecutor() }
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
        LaunchedEffect(session.torchOn) { camera.get()?.cameraControl?.enableTorch(session.torchOn) }
        // Bound again for every attempt; unbound when the screen leaves or the owner stops.
        LaunchedEffect(lifecycleOwner, session.attempt) {
            runCamera(context, lifecycleOwner, previewView, analyzer, executor, camera, current.value) { current.value }
        }
        DisposableEffect(Unit) { onDispose { executor.shutdown() } }
        AndroidView(
            factory = { previewView },
            modifier =
                modifier.onGloballyPositioned { coordinates ->
                    val origin = coordinates.positionInWindow()
                    geometry.set(
                        current.value.viewfinderInWindow.value?.let { frame ->
                            ViewfinderGeometry(
                                frame =
                                    PixelRect(
                                        frame.left - origin.x.toInt(),
                                        frame.top - origin.y.toInt(),
                                        frame.right - origin.x.toInt(),
                                        frame.bottom - origin.y.toInt(),
                                    ),
                                viewWidth = coordinates.size.width,
                                viewHeight = coordinates.size.height,
                            )
                        },
                    )
                },
        )
    }
}

@Suppress("LongParameterList") // the pieces of one camera binding
private suspend fun runCamera(
    context: Context,
    lifecycleOwner: androidx.lifecycle.LifecycleOwner,
    previewView: PreviewView,
    analyzer: BarcodeAnalyzer,
    executor: java.util.concurrent.Executor,
    holder: AtomicReference<Camera?>,
    first: CameraSession,
    latest: () -> CameraSession,
) {
    val provider =
        try {
            context.awaitCameraProvider()
        } catch (_: ExecutionException) {
            first.onFailure()
            return
        }
    val analysis = analysisUseCase().also { it.setAnalyzer(executor, analyzer) }
    val errorWatcher = Observer<CameraState> { state -> if (state.error != null) latest().onFailure() }
    var bound: Camera? = null
    try {
        provider.unbindAll()
        val preview = previewUseCase().also { it.surfaceProvider = previewView.surfaceProvider }
        bound = provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
        holder.set(bound)
        val hasFlash = bound.cameraInfo.hasFlashUnit()
        latest().onTorchAvailable(hasFlash)
        if (hasFlash) bound.cameraControl.enableTorch(latest().torchOn)
        bound.cameraInfo.cameraState.observe(lifecycleOwner, errorWatcher)
        awaitCancellation()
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
        analysis.clearAnalyzer()
        holder.set(null)
        provider.unbindAll()
    }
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
