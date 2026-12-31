package com.kvt.jarvis.call

import android.graphics.Matrix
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
 * Throttled deliberately to stay cool & light on 8 GB RAM phones alongside OpenGL + Gemma 2.
 */
@Composable
fun UserCameraPiPPreview(
    tracker: FaceLandmarkerTracker,
    useFrontCamera: Boolean,
    enableAnalysis: Boolean,
    onUserContext: (UserVisualContext) -> Unit,
    modifier: Modifier = Modifier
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

    DisposableEffect(useFrontCamera, enableAnalysis, lifecycleOwner) {
        val future = ProcessCameraProvider.getInstance(context)
        var providerRef: ProcessCameraProvider? = null
        future.addListener({
            val provider = future.get()
            providerRef = provider
            provider.unbindAll()

            val selector = if (useFrontCamera) CameraSelector.DEFAULT_FRONT_CAMERA
            else CameraSelector.DEFAULT_BACK_CAMERA

            val preview = Preview.Builder().build().also {
                it.surfaceProvider = previewView.surfaceProvider
            }

            if (enableAnalysis) {
                var lastAnalyzedMs = 0L
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()

                analysis.setAnalyzer(executor) { proxy ->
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
                        val upright = android.graphics.Bitmap.createBitmap(
                            rawBmp, 0, 0, rawBmp.width, rawBmp.height, matrix, true
                        )
                        val ctx = tracker.detectLiveUser(upright, nowMs)
                        if (upright !== rawBmp) upright.recycle()
                        rawBmp.recycle()
                        onUserContext(ctx)
                    } catch (_: Throwable) {
                        // Never crash live call preview on single frame hiccup
                    } finally {
                        proxy.close()
                    }
                }
                try {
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
            try { providerRef?.unbindAll() } catch (_: Throwable) {}
        }
    }

    AndroidView(factory = { previewView }, modifier = modifier)
}
