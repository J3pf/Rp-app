package dev.j3pf.rp.ui.onboarding

import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Coordinates safe ML Kit [com.google.mlkit.vision.barcode.BarcodeScanner] teardown so
 * `scanner.close()` is deferred until all in-flight `process(...)` tasks complete.
 */
internal class DeferredScannerCloser(
    private val closeAction: () -> Unit,
) {
    private val inFlight = AtomicInteger(0)
    private val closeRequested = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)

    fun tryAcquire(): Boolean {
        if (closeRequested.get()) return false
        inFlight.incrementAndGet()
        if (closeRequested.get()) {
            release()
            return false
        }
        return true
    }

    fun release() {
        if (inFlight.decrementAndGet() == 0 && closeRequested.get()) {
            closeOnce()
        }
    }

    fun requestClose() {
        closeRequested.set(true)
        if (inFlight.get() == 0) {
            closeOnce()
        }
    }

    private fun closeOnce() {
        if (closed.compareAndSet(false, true)) {
            runCatching { closeAction() }
        }
    }
}

@Composable
actual fun QrScannerView(
    onResult: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnResult by rememberUpdatedState(onResult)
    val currentOnCancel by rememberUpdatedState(onCancel)
    val executor = remember { Executors.newSingleThreadExecutor() }
    val scanner =
        remember {
            BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build())
        }
    val scannerCloser = remember(scanner) { DeferredScannerCloser { scanner.close() } }
    val cameraProvider = remember { mutableStateOf<ProcessCameraProvider?>(null) }
    val disposed = remember { AtomicBoolean(false) }
    val lastRawValue = remember { AtomicReference<String?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            disposed.set(true)
            cameraProvider.value?.unbindAll()
            scannerCloser.requestClose()
            executor.shutdown()
        }
    }

    val errorMessage = cameraError
    if (errorMessage != null) {
        Column(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = errorMessage,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
            TextButton(
                onClick = { currentOnCancel() },
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 48.dp),
            ) {
                Text("Escribir URL y código")
            }
        }
        return
    }

    AndroidView(
        factory = { viewContext ->
            val view = PreviewView(viewContext)
            val providerFuture = ProcessCameraProvider.getInstance(viewContext)
            providerFuture.addListener({
                if (disposed.get()) return@addListener

                runCatching {
                    val provider = providerFuture.get()
                    val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                    val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                    analysis.setAnalyzer(executor) { proxy ->
                        val media = proxy.image
                        if (media == null || disposed.get() || !scannerCloser.tryAcquire()) {
                            proxy.close()
                            return@setAnalyzer
                        }
                        try {
                            scanner
                                .process(InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees))
                                .addOnSuccessListener { codes ->
                                    val raw = codes.firstNotNullOfOrNull { it.rawValue }
                                    if (raw == null) {
                                        lastRawValue.set(null)
                                    } else if (lastRawValue.getAndSet(raw) != raw) {
                                        view.post {
                                            if (!disposed.get()) currentOnResult(raw)
                                        }
                                    }
                                }.addOnCompleteListener {
                                    proxy.close()
                                    scannerCloser.release()
                                }
                        } catch (_: Throwable) {
                            proxy.close()
                            scannerCloser.release()
                        }
                    }
                    provider.unbindAll()
                    provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                    provider
                }.onSuccess { provider ->
                    cameraProvider.value = provider
                }.onFailure {
                    if (!disposed.get()) {
                        cameraError = "No se pudo iniciar la cámara para escanear el código QR."
                    }
                }
            }, ContextCompat.getMainExecutor(viewContext))
            view
        },
        modifier = Modifier.fillMaxSize(),
    )
}
