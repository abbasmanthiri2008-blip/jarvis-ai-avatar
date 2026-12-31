package com.kvt.jarvis.avatar

import android.graphics.Bitmap
import android.opengl.GLSurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

@Composable
fun AvatarGLSurfaceView(
    bitmap: Bitmap?,
    faceData: DetectedFaceData?,
    syncEngine: AvatarSyncEngine,
    settings: AvatarSettings,
    showDebugMesh: Boolean,
    modifier: Modifier = Modifier,
    onDiagnostics: (SyncDiagnostics) -> Unit = {},
    onGpuDetected: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestSettings = remember { arrayOf(settings) }
    latestSettings[0] = settings

    val renderer = remember {
        RealisticAvatarGLRenderer(
            context = context.applicationContext,
            syncEngine = syncEngine,
            settingsProvider = { latestSettings[0] },
            onDiagnostics = onDiagnostics,
            onGpuDetected = onGpuDetected
        )
    }

    val glView = remember {
        GLSurfaceView(context).apply {
            setEGLContextClientVersion(3)
            preserveEGLContextOnPause = true
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
    }

    DisposableEffect(lifecycleOwner, glView) {
        val observer = LifecycleEventObserver { _, event ->
            try {
                when (event) {
                    Lifecycle.Event.ON_RESUME -> glView.onResume()
                    Lifecycle.Event.ON_PAUSE -> glView.onPause()
                    else -> Unit
                }
            } catch (_: Throwable) {}
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    AndroidView(
        factory = { glView },
        modifier = modifier,
        update = {
            renderer.setShowDebugMesh(showDebugMesh)
            if (bitmap != null && !bitmap.isRecycled && faceData != null) {
                renderer.setAvatarData(bitmap, faceData)
            }
        }
    )
}
