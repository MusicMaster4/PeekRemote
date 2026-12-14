package com.peekremote.mobile.ui.onboarding

import android.Manifest
import android.content.pm.PackageManager
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.peekremote.mobile.ui.theme.PeekColors
import java.util.concurrent.Executors

@Composable
fun QrScannerView(
    enabled: Boolean,
    onQrDetected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    if (!hasCameraPermission) {
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(8.dp))
                .background(PeekColors.PanelSolid)
                .border(1.dp, PeekColors.LineStrong, RoundedCornerShape(8.dp))
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = "CAMERA PERMISSION NEEDED",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    letterSpacing = 1.6.sp,
                    color = PeekColors.Ink,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Allow camera access to scan the QR code shown in Peek Remote on your computer.",
                    fontSize = 13.sp,
                    color = PeekColors.Muted,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PeekColors.Ink,
                        contentColor = PeekColors.OnInk,
                    ),
                    shape = RoundedCornerShape(4.dp),
                ) {
                    Text("ALLOW CAMERA", fontFamily = FontFamily.Monospace, fontSize = 11.sp, letterSpacing = 1.4.sp)
                }
            }
        }
        return
    }

    val analyzerExecutor = remember { Executors.newSingleThreadExecutor() }
    val decoder = remember { QrDecoder() }
    // The analyzer is created once inside the AndroidView factory; read the
    // latest values through these so it never acts on stale parameters.
    val currentEnabled by rememberUpdatedState(enabled)
    val currentOnQrDetected by rememberUpdatedState(onQrDetected)
    var lastHitTime by remember { mutableStateOf(0L) }
    var cameraError by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose { analyzerExecutor.shutdown() }
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black)
            .border(1.dp, PeekColors.LineStrong, RoundedCornerShape(8.dp))
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val previewView = PreviewView(ctx).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                }
                val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                cameraProviderFuture.addListener({
                    try {
                        val cameraProvider = cameraProviderFuture.get()
                        val preview = Preview.Builder().build().also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }
                        val resolutionSelector = ResolutionSelector.Builder()
                            .setResolutionStrategy(
                                ResolutionStrategy(
                                    Size(1280, 720),
                                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                                )
                            )
                            .build()
                        val analysis = ImageAnalysis.Builder()
                            .setResolutionSelector(resolutionSelector)
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()

                        analysis.setAnalyzer(analyzerExecutor) { imageProxy ->
                            try {
                                if (!currentEnabled) return@setAnalyzer
                                val now = System.currentTimeMillis()
                                if (now - lastHitTime < 1400L) return@setAnalyzer

                                val plane = imageProxy.planes.firstOrNull() ?: return@setAnalyzer
                                val buf = plane.buffer.duplicate().apply { rewind() }
                                val bytes = ByteArray(buf.remaining())
                                buf.get(bytes)

                                val text = decoder.decode(
                                    bytes,
                                    imageProxy.width,
                                    imageProxy.height,
                                    plane.rowStride,
                                )
                                if (!text.isNullOrBlank()) {
                                    lastHitTime = now
                                    previewView.post { currentOnQrDetected(text) }
                                }
                            } finally {
                                imageProxy.close()
                            }
                        }

                        cameraProvider.unbindAll()
                        cameraProvider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            analysis,
                        )
                        cameraError = null
                    } catch (e: Exception) {
                        cameraError = e.message ?: "Camera unavailable"
                    }
                }, ContextCompat.getMainExecutor(ctx))
                previewView
            }
        )

        // Engraved darkroom viewfinder reticle + subtle scanning beam
        val infinite = rememberInfiniteTransition(label = "qrBeam")
        val beamProgress by infinite.animateFloat(
            initialValue = 0.12f,
            targetValue = 0.88f,
            animationSpec = infiniteRepeatable(
                animation = tween(1900, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "beam",
        )

        Canvas(modifier = Modifier.fillMaxSize()) {
            val pad = size.minDimension * 0.16f
            val left = pad
            val top = pad
            val right = size.width - pad
            val bottom = size.height - pad
            val corner = 26.dp.toPx()
            val stroke = 2.dp.toPx()
            val ink = PeekColors.Ink

            // Corner brackets
            drawLine(ink, Offset(left, top), Offset(left + corner, top), stroke)
            drawLine(ink, Offset(left, top), Offset(left, top + corner), stroke)

            drawLine(ink, Offset(right, top), Offset(right - corner, top), stroke)
            drawLine(ink, Offset(right, top), Offset(right, top + corner), stroke)

            drawLine(ink, Offset(left, bottom), Offset(left + corner, bottom), stroke)
            drawLine(ink, Offset(left, bottom), Offset(left, bottom - corner), stroke)

            drawLine(ink, Offset(right, bottom), Offset(right - corner, bottom), stroke)
            drawLine(ink, Offset(right, bottom), Offset(right, bottom - corner), stroke)

            // Subtle scan line
            val y = top + (bottom - top) * beamProgress
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, PeekColors.Ink.copy(alpha = 0.72f), Color.Transparent),
                    startX = left,
                    endX = right,
                ),
                start = Offset(left + 8f, y),
                end = Offset(right - 8f, y),
                strokeWidth = 1.5.dp.toPx(),
            )
        }

        cameraError?.let { msg ->
            Text(
                text = "Camera error: $msg. Use URL + PIN instead.",
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = PeekColors.Danger,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color.Black.copy(alpha = 0.8f))
                    .padding(12.dp),
            )
        }
    }
}
