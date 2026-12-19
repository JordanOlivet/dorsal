package io.lakio.dorsal.ui.pairing

import android.Manifest
import android.content.pm.PackageManager
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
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

/** Calls [onCode] with the text of the first QR code the camera sees, once. */
@Composable
fun QrScan(onCode: (String) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var fired by remember { mutableStateOf(false) }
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
                                        .build()
                                        .also {
                                            it.setAnalyzer(analysisExecutor) { proxy ->
                                                analyze(proxy) { text ->
                                                    if (!fired) {
                                                        fired = true
                                                        onCode(text)
                                                    }
                                                }
                                                proxy.close()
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
                            ContextCompat.getMainExecutor(ctx),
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

// ZXing reads packed luma rows; when the camera pads them (rowStride wider than the image), the
// buffer is repacked so the decoder sees one full row after the other.
private fun analyze(proxy: ImageProxy, onText: (String) -> Unit) {
    val image = proxy.image ?: return
    val plane = image.planes[0]
    val buffer = plane.buffer
    buffer.rewind()
    val raw = ByteArray(buffer.remaining())
    buffer.get(raw)
    val width = image.width
    val height = image.height
    val stride = plane.rowStride
    val luma = if (stride == width) {
        raw
    } else {
        ByteArray(width * height).also { packed ->
            for (row in 0 until height) {
                System.arraycopy(raw, row * stride, packed, row * width, width)
            }
        }
    }
    val source = PlanarYUVLuminanceSource(luma, width, height, 0, 0, width, height, false)
    val result = runCatching { QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))) }.getOrNull()
    result?.let { onText(it.text) }
}

private const val TAG = "QrScan"
