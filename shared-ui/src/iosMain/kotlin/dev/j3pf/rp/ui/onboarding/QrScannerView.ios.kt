package dev.j3pf.rp.ui.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.UIKitView
import dev.j3pf.rp.data.pairing.PairingQrParser
import dev.j3pf.rp.ui.theme.RpShapes
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readValue
import platform.AVFoundation.AVAuthorizationStatusAuthorized
import platform.AVFoundation.AVAuthorizationStatusNotDetermined
import platform.AVFoundation.AVCaptureConnection
import platform.AVFoundation.AVCaptureDevice
import platform.AVFoundation.AVCaptureDeviceInput
import platform.AVFoundation.AVCaptureMetadataOutput
import platform.AVFoundation.AVCaptureMetadataOutputObjectsDelegateProtocol
import platform.AVFoundation.AVCaptureOutput
import platform.AVFoundation.AVCaptureSession
import platform.AVFoundation.AVCaptureSessionPresetHigh
import platform.AVFoundation.AVCaptureVideoPreviewLayer
import platform.AVFoundation.AVLayerVideoGravityResizeAspectFill
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.AVMetadataMachineReadableCodeObject
import platform.AVFoundation.AVMetadataObjectTypeQRCode
import platform.AVFoundation.authorizationStatusForMediaType
import platform.AVFoundation.requestAccessForMediaType
import platform.CoreGraphics.CGRectZero
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UIKit.UIView
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_queue_create
import kotlin.concurrent.Volatile

private enum class IosQrCameraState {
    SCANNING,
    PERMISSION_DENIED,
    UNAVAILABLE,
}

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun QrScannerView(
    onResult: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val currentOnResult = rememberUpdatedState(onResult)
    val currentOnCancel = rememberUpdatedState(onCancel)
    var cameraState by remember { mutableStateOf(IosQrCameraState.SCANNING) }
    var invalidQr by remember { mutableStateOf(false) }

    val scanner =
        remember {
            IosQrScanner(
                onResult = { raw ->
                    invalidQr = false
                    currentOnResult.value(raw)
                },
                onInvalidQr = { invalidQr = true },
                onStateChange = { state -> cameraState = state },
            )
        }
    DisposableEffect(scanner) {
        onDispose { scanner.dispose() }
    }

    when (cameraState) {
        IosQrCameraState.PERMISSION_DENIED -> {
            Column(
                modifier = Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "Se necesita permiso de cámara para escanear el código QR.",
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                )
                Button(
                    onClick = ::openIosAppSettings,
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 48.dp),
                ) {
                    Text("Abrir Ajustes")
                }
                TextButton(
                    onClick = { currentOnCancel.value() },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text("Escribir URL y código")
                }
            }
        }

        IosQrCameraState.UNAVAILABLE -> {
            Column(
                modifier = Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "La cámara no está disponible en este dispositivo.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
                TextButton(
                    onClick = { currentOnCancel.value() },
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 48.dp),
                ) {
                    Text("Escribir URL y código")
                }
            }
        }

        IosQrCameraState.SCANNING -> {
            Box(modifier = Modifier.fillMaxSize()) {
                UIKitView(
                    factory = { scanner.createView() },
                    modifier = Modifier.fillMaxSize(),
                    update = { scanner.updateView(it) },
                )
                Column(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (invalidQr) {
                        Surface(
                            shape = RpShapes.small,
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                            modifier = Modifier.padding(bottom = 8.dp),
                        ) {
                            Text(
                                text = "Ese QR no es de RP (rp://pair…)",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier =
                                    Modifier
                                        .padding(horizontal = 12.dp, vertical = 8.dp)
                                        .semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                    }
                    TextButton(
                        onClick = { currentOnCancel.value() },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text("Escribir URL y código")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun openIosAppSettings() {
    val url = NSURL.URLWithString(UIApplicationOpenSettingsURLString) ?: return
    UIApplication.sharedApplication.openURL(
        url = url,
        options = emptyMap<Any?, Any?>(),
        completionHandler = null,
    )
}

@OptIn(ExperimentalForeignApi::class)
private class QrPreviewContainerView : UIView(frame = CGRectZero.readValue()) {
    var previewLayer: AVCaptureVideoPreviewLayer? = null

    override fun layoutSubviews() {
        super.layoutSubviews()
        previewLayer?.frame = bounds
    }
}

@OptIn(ExperimentalForeignApi::class)
private class IosQrScanner(
    private val onResult: (String) -> Unit,
    private val onInvalidQr: () -> Unit,
    private val onStateChange: (IosQrCameraState) -> Unit,
) {
    private val session = AVCaptureSession()
    private val output = AVCaptureMetadataOutput()
    private val sessionQueue = dispatch_queue_create("dev.j3pf.rp.qr", null)
    private val delegate =
        QrMetadataDelegate { raw ->
            if (disposed) return@QrMetadataDelegate
            if (PairingQrParser.parse(raw) == null) {
                onInvalidQr()
                return@QrMetadataDelegate
            }
            stopSessionAsync()
            onResult(raw)
        }
    private var previewLayer: AVCaptureVideoPreviewLayer? = null
    private var configured = false

    @Volatile
    private var disposed = false

    fun createView(): UIView {
        val view = QrPreviewContainerView()
        when (AVCaptureDevice.authorizationStatusForMediaType(AVMediaTypeVideo)) {
            AVAuthorizationStatusAuthorized -> {
                attachPreviewAndStart(view)
            }

            AVAuthorizationStatusNotDetermined -> {
                AVCaptureDevice.requestAccessForMediaType(AVMediaTypeVideo) { granted ->
                    dispatch_async(dispatch_get_main_queue()) {
                        if (disposed) return@dispatch_async
                        if (granted) {
                            attachPreviewAndStart(view)
                        } else {
                            onStateChange(IosQrCameraState.PERMISSION_DENIED)
                        }
                    }
                }
            }

            else -> {
                dispatchStateAsync(IosQrCameraState.PERMISSION_DENIED)
            }
        }
        return view
    }

    fun updateView(view: UIView) {
        previewLayer?.frame = view.bounds
    }

    fun dispose() {
        disposed = true
        stopSessionAsync()
        previewLayer?.removeFromSuperlayer()
        previewLayer = null
    }

    private fun attachPreviewAndStart(view: QrPreviewContainerView) {
        if (disposed) return
        val layer =
            previewLayer ?: AVCaptureVideoPreviewLayer(session = session).also {
                it.videoGravity = AVLayerVideoGravityResizeAspectFill
                view.layer.addSublayer(it)
                view.previewLayer = it
                previewLayer = it
            }
        layer.frame = view.bounds

        dispatch_async(sessionQueue) {
            if (disposed) return@dispatch_async
            if (!configured) {
                configured = configureSession()
            }
            if (disposed) {
                output.setMetadataObjectsDelegate(null, null)
                return@dispatch_async
            }
            if (!configured) {
                dispatch_async(dispatch_get_main_queue()) {
                    previewLayer?.removeFromSuperlayer()
                    view.previewLayer = null
                    previewLayer = null
                    if (!disposed) {
                        onStateChange(IosQrCameraState.UNAVAILABLE)
                    }
                }
                return@dispatch_async
            }
            if (!session.isRunning()) {
                session.startRunning()
            }
        }
    }

    private fun dispatchStateAsync(state: IosQrCameraState) {
        dispatch_async(dispatch_get_main_queue()) {
            if (!disposed) {
                onStateChange(state)
            }
        }
    }

    private fun stopSessionAsync() {
        dispatch_async(sessionQueue) {
            output.setMetadataObjectsDelegate(null, null)
            if (session.isRunning()) {
                session.stopRunning()
            }
        }
    }

    private fun configureSession(): Boolean {
        val device = AVCaptureDevice.defaultDeviceWithMediaType(AVMediaTypeVideo) ?: return false
        val input = AVCaptureDeviceInput.deviceInputWithDevice(device, null) ?: return false

        session.beginConfiguration()
        session.sessionPreset = AVCaptureSessionPresetHigh
        val canConfigure = session.canAddInput(input) && session.canAddOutput(output)
        if (canConfigure) {
            session.addInput(input)
            session.addOutput(output)
            output.metadataObjectTypes = listOf(AVMetadataObjectTypeQRCode)
            output.setMetadataObjectsDelegate(delegate, dispatch_get_main_queue())
        }
        session.commitConfiguration()
        return canConfigure
    }
}

@OptIn(ExperimentalForeignApi::class)
private class QrMetadataDelegate(
    private val onResult: (String) -> Unit,
) : NSObject(),
    AVCaptureMetadataOutputObjectsDelegateProtocol {
    private var lastRawValue: String? = null

    override fun captureOutput(
        output: AVCaptureOutput,
        didOutputMetadataObjects: List<*>,
        fromConnection: AVCaptureConnection,
    ) {
        val rawValue =
            didOutputMetadataObjects
                .asSequence()
                .mapNotNull { it as? AVMetadataMachineReadableCodeObject }
                .firstOrNull { it.type == AVMetadataObjectTypeQRCode }
                ?.stringValue

        if (rawValue == null) {
            lastRawValue = null
        } else if (rawValue != lastRawValue) {
            lastRawValue = rawValue
            onResult(rawValue)
        }
    }
}
