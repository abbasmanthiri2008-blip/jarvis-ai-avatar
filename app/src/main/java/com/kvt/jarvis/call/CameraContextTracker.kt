package com.kvt.jarvis.call

import android.graphics.Bitmap
import android.graphics.Matrix
import java.io.ByteArrayOutputStream
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kvt.jarvis.avatar.FaceLandmarkerTracker
import com.kvt.jarvis.avatar.UserVisualContext
import java.util.concurrent.Executors

/**
 * Live CameraX front/rear preview + throttled MediaPipe user face tracking (~6–8 fps)
 * so JARVIS can see the user's position & expression when explicitly enabled by permission.
 *
 * Also optionally emits a lightweight <=512px JPEG snapshot (~25-40 KB) when the user
 * explicitly enables Gemini Vision Snapshot mode.
 */
@Composable
fun UserCameraPiPPreview(
    tracker: FaceLandmarkerTracker,
    useFrontCamera: Boolean,
    enableAnalysis: Boolean,
    onUserContext: (UserVisualContext) -> Unit,
    modifier: Modifier = Modifier,
    captureSnapshot: Boolean = false,
    onSnapshotJpeg: (ByteArray) -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val executor = remember { Executors.newSingleThreadExecutor() }

    DisposableEffect(Unit) {
        onDispose { executor.shutdown() }
    }

    DisposableEffect(useFrontCamera, enableAnalysis, captureSnapshot, lifecycleOwner) {
        var disposed = false
        val future = ProcessCameraProvider.getInstance(context)
        var providerRef: ProcessCameraProvider? = null
        future.addListener({
            if (disposed) return@addListener
            val provider = try {
                future.get()
            } catch (_: Throwable) {
                return@addListener
            }
            if (disposed) return@addListener
            providerRef = provider
            try { provider.unbindAll() } catch (_: Throwable) {}

            val selector = if (useFrontCamera) CameraSelector.DEFAULT_FRONT_CAMERA
            else CameraSelector.DEFAULT_BACK_CAMERA

            val preview = Preview.Builder().build().also {
                it.surfaceProvider = previewView.surfaceProvider
            }

            if (enableAnalysis) {
                var lastAnalyzedMs = 0L
                var lastSnapshotMs = 0L
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()

                try {
                    analysis.setAnalyzer(executor) { proxy ->
                        if (disposed) {
                            proxy.close()
                            return@setAnalyzer
                        }
                        val nowMs = System.nanoTime() / 1_000_000L
                        if (nowMs - lastAnalyzedMs < 150L) {
                            proxy.close()
                            return@setAnalyzer
                        }
                        lastAnalyzedMs = nowMs
                        try {
                            val rawBmp = proxy.toBitmap()
                            val rotation = proxy.imageInfo.rotationDegrees
                            val matrix = Matrix().apply {
                                if (rotation != 0) postRotate(rotation.toFloat())
                                if (useFrontCamera) postScale(-1f, 1f)
                            }
                            val upright = Bitmap.createBitmap(
                                rawBmp, 0, 0, rawBmp.width, rawBmp.height, matrix, true
                            )
                            val ctx = tracker.detectLiveUser(upright, nowMs)
                            onUserContext(ctx)

                            // Lightweight JPEG snapshot only when explicitly enabled (max ~1 per second)
                            if (captureSnapshot && nowMs - lastSnapshotMs >= 1000L) {
                                lastSnapshotMs = nowMs
                                val maxEdge = maxOf(upright.width, upright.height).coerceAtLeast(1)
                                val scale = minOf(1f, 480f / maxEdge.toFloat())
                                val scaled = if (scale < 0.99f) {
                                    Bitmap.createScaledBitmap(
                                        upright,
                                        (upright.width * scale).toInt().coerceAtLeast(1),
                                        (upright.height * scale).toInt().coerceAtLeast(1),
                                        true
                                    )
                                } else upright
                                val out = ByteArrayOutputStream()
                                scaled.compress(Bitmap.CompressFormat.JPEG, 72, out)
                                if (scaled !== upright) scaled.recycle()
                                onSnapshotJpeg(out.toByteArray())
                            }

                            if (upright !== rawBmp) upright.recycle()
                            rawBmp.recycle()
                        } catch (_: Throwable) {
                            // Never crash live call preview on single frame hiccup
                        } finally {
                            proxy.close()
                        }
                    }
                    provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                } catch (_: Throwable) {
                    try { provider.bindToLifecycle(lifecycleOwner, selector, preview) } catch (_: Throwable) {}
                }
            } else {
                try {
                    provider.bindToLifecycle(lifecycleOwner, selector, preview)
                } catch (_: Throwable) {}
            }
        }, ContextCompat.getMainExecutor(context))

        onDispose {
            disposed = true
            try { providerRef?.unbindAll() } catch (_: Throwable) {}
        }
    }

    AndroidView(factory = { previewView }, modifier = modifier)
}
