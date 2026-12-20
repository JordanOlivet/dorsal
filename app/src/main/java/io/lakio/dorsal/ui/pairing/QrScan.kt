package io.lakio.dorsal.ui.pairing

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.util.Log
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

// The QR scan of the pairing sheet (D.3, R-1.5 E.10): the CameraX preview with a ZXing analysis.
// The camera is asked at runtime when the sheet opens; a refused permission reads as "paste the
// link below". The scan itself needs a real camera — no emulator in CI — so it stays a manual
// verification on the device (the journal and PROTOCOL.md say so).
//
// The first device run (R-1.6) showed the preview and nothing else: the hardening below answers
// the four ways that symptom has — the decode ran off the main thread, an analysis exception left
// the image unclosed and stopped the pipeline for good, the default 640x480 was too coarse for a
// QR on a monitor, and no log said which of the four it was.

/** Calls [onCode] with the text of a QR code the camera sees, once per distinct text; a text whose
 * [onCode] answered false fires again, so re-presenting the QR after a failed pair retries. */
@Composable
fun QrScan(onCode: (String) -> Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    // The analysis decodes on its own thread, never the main one: a QR frame on the main executor
    // janks the sheet. The executor and the camera both end when the sheet leaves the composition.
    val analysisExecutor = remember {
        java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "qr-analysis").apply { isDaemon = true }
        }
    }
    // Keyed on the executor alone: keying on the provider would fire this onDispose when the
    // async bind sets it, unbinding the camera and shutting the executor mid-scan. The provider
    // reads live at dispose, when the sheet really leaves the composition.
    DisposableEffect(analysisExecutor) {
        onDispose {
            cameraProvider?.unbindAll()
            analysisExecutor.shutdown()
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        granted = allowed
    }
    LaunchedEffect(Unit) {
        if (!granted) permission.launch(Manifest.permission.CAMERA)
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (granted) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    // The dedup and the diagnostics live in the factory closure, touched by the
                    // analysis thread alone. Compose state written off the main thread does not
                    // recompose reliably, so the decoded text goes to [onCode] on the main one.
                    val mainExecutor = ContextCompat.getMainExecutor(ctx)
                    val dedup = QrDedup()
                    var decoded = false
                    var frames = 0
                    var firstFrameLogged = false
                    var frameErrorLogged = false
                    PreviewView(ctx).apply {
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                        val providerFuture = ProcessCameraProvider.getInstance(ctx)
                        providerFuture.addListener(
                            {
                                runCatching {
                                    val provider = providerFuture.get()
                                    cameraProvider = provider
                                    val preview = Preview.Builder().build().also {
                                        it.setSurfaceProvider(surfaceProvider)
                                    }
                                    val analysis = ImageAnalysis.Builder()
                                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                        // The default 640x480 is too coarse for a QR on a monitor
                                        // at arm's length: 1080p gives the decoder enough modules
                                        // per QR to read it at distance, and bounds the per-frame
                                        // copy where the highest available would not.
                                        .setResolutionSelector(
                                            ResolutionSelector.Builder()
                                                .setResolutionStrategy(
                                                    ResolutionStrategy(
                                                        Size(1920, 1080),
                                                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER,
                                                    ),
                                                )
                                                .build(),
                                        )
                                        .build()
                                        .also {
                                            it.setAnalyzer(analysisExecutor) { proxy ->
                                                frames += 1
                                                if (!firstFrameLogged) {
                                                    firstFrameLogged = true
                                                    Log.i(TAG, "the first analysis frame: format ${proxy.format}, ${proxy.width}x${proxy.height}, rotation ${proxy.imageInfo.rotationDegrees}")
                                                } else if (!decoded && frames % 90 == 0) {
                                                    Log.i(TAG, "analyzed $frames frames; no QR decoded yet")
                                                }
                                                try {
                                                    analyze(proxy) { text ->
                                                        if (dedup.accepted(text)) {
                                                            Log.i(TAG, "the scan decoded a QR")
                                                            decoded = true
                                                            mainExecutor.execute { dedup.settle(text, onCode(text)) }
                                                        }
                                                    }
                                                } catch (error: Exception) {
                                                    if (!frameErrorLogged) {
                                                        frameErrorLogged = true
                                                        Log.w(TAG, "a frame could not be analyzed", error)
                                                    }
                                                } finally {
                                                    // The image must close even when the analysis
                                                    // threw: an unclosed image fills the reader and
                                                    // the analysis stops for good while the preview
                                                    // lives on — the sheet would scan nothing, ever.
                                                    proxy.close()
                                                }
                                            }
                                        }
                                    provider.unbindAll()
                                    provider.bindToLifecycle(
                                        lifecycleOwner,
                                        CameraSelector.DEFAULT_BACK_CAMERA,
                                        preview,
                                        analysis,
                                    )
                                }.onFailure { Log.w(TAG, "the camera could not start", it) }
                            },
                            mainExecutor,
                        )
                    }
                },
            )
        } else {
            Text(
                text = "The camera is refused; paste the pairing link below.",
                modifier = Modifier.align(Alignment.Center).padding(16.dp),
            )
        }
    }
}

// The luma ZXing reads: the Y plane when the camera packs the rows, repacked when it pads them
// (rowStride wider than the image). Any other format answers null and the frame is skipped — the
// camera's format is its own choice, and reading a non-YUV plane as luma never decodes.
internal fun extractLuma(format: Int, width: Int, height: Int, rowStride: Int, raw: ByteArray): ByteArray? {
    if (format != ImageFormat.YUV_420_888) return null
    if (raw.size.toLong() < rowStride.toLong() * height) return null
    return if (rowStride == width) {
        raw
    } else {
        ByteArray(width * height).also { packed ->
            for (row in 0 until height) {
                System.arraycopy(raw, row * rowStride, packed, row * width, width)
            }
        }
    }
}

private fun analyze(proxy: ImageProxy, onText: (String) -> Unit) {
    val image = proxy.image ?: return
    val plane = image.planes[0]
    val buffer = plane.buffer
    buffer.rewind()
    val raw = ByteArray(buffer.remaining())
    buffer.get(raw)
    val luma = extractLuma(image.format, image.width, image.height, plane.rowStride, raw) ?: return
    val source = PlanarYUVLuminanceSource(luma, image.width, image.height, 0, 0, image.width, image.height, false)
    val result = runCatching { QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))) }.getOrNull()
    result?.let { onText(it.text) }
}

private const val TAG = "QrScan"
