package com.dwip.flux.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dwip.flux.data.StremioAddonClient
import com.dwip.flux.data.WebSetupTransfer
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * In-app camera QR scanner used to pair the phone with a local FluxWeb server
 * (`flux://web-setup?id=…&url=…`) or install addon/plugin links from QR codes.
 * Every CameraX / ML Kit initialization call is guarded so OEM or R8/runtime
 * anomalies degrade gracefully instead of crashing, with a paste fallback.
 */
@Composable
fun QrScannerScreen(
    onResult: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var hasPermission by remember {
        mutableStateOf(
            runCatching {
                ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false),
        )
    }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var manualOpen by remember { mutableStateOf(false) }
    var manualText by remember { mutableStateOf("") }
    var statusText by remember {
        mutableStateOf("Point the camera at the QR code shown in FluxWeb")
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> hasPermission = granted }

    LaunchedEffect(Unit) {
        if (!hasPermission) {
            runCatching { permissionLauncher.launch(Manifest.permission.CAMERA) }
                .onFailure { cameraError = "Could not request camera permission on this device." }
        }
    }

    fun submitScannedValue(raw: String): Boolean {
        val trimmed = raw.trim()
        val isWebSetup = WebSetupTransfer.parseSetupLink(trimmed) != null
        val isInstallLink = StremioAddonClient.extractInstallUrlFromIntent(trimmed) != null
        return if (isWebSetup || isInstallLink) {
            onResult(trimmed)
            true
        } else {
            statusText = "Not a FluxWeb setup or addon QR code. Try again."
            false
        }
    }

    Box(modifier = modifier.fillMaxSize().background(Color.Black)) {
        if (manualOpen || cameraError != null) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                cameraError?.let { err ->
                    Text(
                        text = err,
                        color = Color(0xFFFF9CA8),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Text(
                    text = "Paste a FluxWeb setup link (flux://web-setup?…) or addon URL",
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = manualText,
                    onValueChange = { manualText = it },
                    singleLine = true,
                    label = { Text("Setup or Addon Link") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFF9AD1FF),
                        unfocusedBorderColor = Color.White.copy(alpha = 0.35f),
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = statusText,
                    color = Color.White.copy(alpha = 0.75f),
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { submitScannedValue(manualText) }) {
                        Text("Continue")
                    }
                    if (cameraError == null && hasPermission) {
                        TextButton(onClick = { manualOpen = false }) {
                            Text("Use Camera", color = Color(0xFF9AD1FF))
                        }
                    }
                }
            }
        } else if (hasPermission) {
            CameraPreview(
                onError = { msg -> cameraError = msg },
                onRawValue = { value -> submitScannedValue(value) },
            )
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(240.dp)
                    .border(2.dp, Color(0xFF9AD1FF).copy(alpha = 0.85f), RoundedCornerShape(24.dp)),
            )
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 28.dp, vertical = 68.dp)
                    .background(Color.Black.copy(alpha = 0.68f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            )
        } else {
            Column(
                modifier = Modifier.align(Alignment.Center).padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "Camera permission is needed to scan the FluxWeb QR code.",
                    color = Color.White,
                    textAlign = TextAlign.Center,
                )
                Button(
                    onClick = {
                        runCatching { permissionLauncher.launch(Manifest.permission.CAMERA) }
                            .onFailure { cameraError = "Could not open permission prompt." }
                    },
                ) {
                    Text("Grant camera permission")
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(onClick = onClose) { Text("Close") }
            if (!manualOpen && cameraError == null) {
                TextButton(onClick = { manualOpen = true }) {
                    Text("Paste Link", color = Color(0xFF9AD1FF), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@OptIn(ExperimentalGetImage::class)
@Composable
private fun CameraPreview(
    onError: (String) -> Unit,
    onRawValue: (String) -> Boolean,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val done = remember { AtomicBoolean(false) }
    val inFlightFrames = remember { AtomicInteger(0) }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val scanner = remember {
        runCatching {
            val opts = BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .build()
            BarcodeScanning.getClient(opts)
        }.onFailure { e ->
            Log.w("QrScanner", "ML Kit barcode init failed", e)
        }.getOrNull()
    }
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var imageAnalysis by remember { mutableStateOf<ImageAnalysis?>(null) }

    LaunchedEffect(scanner) {
        if (scanner == null) {
            onError("QR scanner engine unavailable on this device. Paste the link below instead.")
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            done.set(true)
            runCatching { imageAnalysis?.clearAnalyzer() }
            runCatching { cameraProvider?.unbindAll() }
            runCatching { executor.shutdownNow() }
            if (inFlightFrames.get() == 0) {
                runCatching { scanner?.close() }
            }
        }
    }

    if (scanner == null) return

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            val previewView = PreviewView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            }
            val providerFutureResult = runCatching { ProcessCameraProvider.getInstance(ctx) }
            val cameraProviderFuture = providerFutureResult.getOrElse { e ->
                Log.w("QrScanner", "CameraProvider init failed", e)
                mainHandler.post { onError("Camera unavailable (${e.message ?: "init failed"}). Paste the link below.") }
                return@AndroidView previewView
            }
            cameraProviderFuture.addListener({
                if (done.get()) return@addListener
                val provider = runCatching { cameraProviderFuture.get() }.getOrElse { e ->
                    Log.w("QrScanner", "CameraProvider get failed", e)
                    onError("Could not start camera preview. Paste the link below.")
                    return@addListener
                }
                cameraProvider = provider
                val hasBack = runCatching {
                    provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
                }.getOrDefault(false)
                val selector = when {
                    hasBack -> CameraSelector.DEFAULT_BACK_CAMERA
                    runCatching { provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) }.getOrDefault(false) ->
                        CameraSelector.DEFAULT_FRONT_CAMERA
                    else -> {
                        onError("No usable camera found on this device. Paste the link below.")
                        return@addListener
                    }
                }
                val preview = runCatching {
                    Preview.Builder().build().also { p ->
                        p.setSurfaceProvider(previewView.surfaceProvider)
                    }
                }.getOrElse {
                    onError("Camera preview failed. Paste the link below.")
                    return@addListener
                }
                val analyzer = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                imageAnalysis = analyzer
                analyzer.setAnalyzer(executor) { imageProxy ->
                    if (done.get()) {
                        imageProxy.close()
                        return@setAnalyzer
                    }
                    val mediaImage = imageProxy.image
                    if (mediaImage != null) {
                        val inputResult = runCatching {
                            InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
                        }
                        val image = inputResult.getOrNull()
                        if (image == null) {
                            imageProxy.close()
                            return@setAnalyzer
                        }
                        inFlightFrames.incrementAndGet()
                        runCatching {
                            scanner.process(image)
                                .addOnSuccessListener { barcodes ->
                                    val value = barcodes.firstOrNull()?.rawValue
                                    if (!value.isNullOrBlank() && !done.get()) {
                                        mainHandler.post {
                                            if (!done.get() && onRawValue(value)) {
                                                done.set(true)
                                            }
                                        }
                                    }
                                }
                                .addOnFailureListener { e -> Log.w("QrScanner", "scan failed", e) }
                                .addOnCompleteListener {
                                    imageProxy.close()
                                    if (inFlightFrames.decrementAndGet() == 0 && done.get()) {
                                        runCatching { scanner.close() }
                                    }
                                }
                        }.onFailure {
                            imageProxy.close()
                            if (inFlightFrames.decrementAndGet() == 0 && done.get()) {
                                runCatching { scanner.close() }
                            }
                        }
                    } else {
                        imageProxy.close()
                    }
                }
                runCatching {
                    provider.unbindAll()
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        selector,
                        preview,
                        analyzer,
                    )
                }.onFailure { e ->
                    Log.w("QrScanner", "camera bind failed", e)
                    onError("Could not bind camera (${e.message ?: "error"}). Paste the link below.")
                }
            }, ContextCompat.getMainExecutor(ctx))
            previewView
        },
    )
}
