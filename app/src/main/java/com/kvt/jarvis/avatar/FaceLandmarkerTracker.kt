package com.kvt.jarvis.avatar

import android.content.Context
import android.graphics.Bitmap
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult

/**
 * Real on-device Google MediaPipe Face Landmarker wrapper.
 * Uses the bundled 3.6 MB `assets/face_landmarker.task` (100% offline).
 *
 * - Portrait mode (IMAGE): Detects 478 3D facial landmarks on any user-uploaded portrait
 *   to construct the real deformable OpenGL ES 3.0 avatar mesh.
 * - Live Camera mode (VIDEO): Tracks the user's live face blendshapes and gaze position
 *   when the user explicitly enables the front camera in Video Call.
 */
class FaceLandmarkerTracker(context: Context) {

    private val appContext = context.applicationContext
    private var imageLandmarker: FaceLandmarker? = null
    private var videoLandmarker: FaceLandmarker? = null
    private var lastInitError: String? = null

    fun getLastError(): String? = lastInitError

    @Synchronized
    private fun ensureImageLandmarker(): FaceLandmarker? {
        imageLandmarker?.let { return it }
        return try {
            val baseOptions = BaseOptions.builder()
                .setModelAssetPath(MODEL_ASSET)
                .build()
            val options = FaceLandmarker.FaceLandmarkerOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.IMAGE)
                .setNumFaces(1)
                .setMinFaceDetectionConfidence(0.45f)
                .setMinFacePresenceConfidence(0.45f)
                .setOutputFaceBlendshapes(true)
                .build()
            FaceLandmarker.createFromOptions(appContext, options).also {
                imageLandmarker = it
                lastInitError = null
            }
        } catch (e: Throwable) {
            lastInitError = "MediaPipe FaceLandmarker init failed: ${e.message ?: e::class.simpleName}"
            null
        }
    }

    @Synchronized
    private fun ensureVideoLandmarker(): FaceLandmarker? {
        videoLandmarker?.let { return it }
        return try {
            val baseOptions = BaseOptions.builder()
                .setModelAssetPath(MODEL_ASSET)
                .build()
            val options = FaceLandmarker.FaceLandmarkerOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.VIDEO)
                .setNumFaces(1)
                .setMinFaceDetectionConfidence(0.45f)
                .setMinTrackingConfidence(0.45f)
                .setMinFacePresenceConfidence(0.45f)
                .setOutputFaceBlendshapes(true)
                .build()
            FaceLandmarker.createFromOptions(appContext, options).also {
                videoLandmarker = it
                lastInitError = null
            }
        } catch (e: Throwable) {
            lastInitError = "Live camera tracker init failed: ${e.message ?: e::class.simpleName}"
            null
        }
    }

    fun detectPortrait(bitmap: Bitmap, sourceLabel: String): Result<DetectedFaceData> {
        val landmarker = ensureImageLandmarker()
            ?: return Result.failure(IllegalStateException(lastInitError ?: "Face landmarker unavailable"))

        return try {
            val argb = if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap
            else bitmap.copy(Bitmap.Config.ARGB_8888, false)
            val mpImage = BitmapImageBuilder(argb).build()
            val result: FaceLandmarkerResult = landmarker.detect(mpImage)
            val face = result.faceLandmarks().firstOrNull()
                ?: return Result.failure(
                    IllegalArgumentException(
                        "No human face detected in portrait. Please choose a clear, front-facing photo."
                    )
                )

            val pts = face.map { FacePoint(it.x(), it.y(), it.z()) }
            val minX = pts.minOf { it.x }
            val maxX = pts.maxOf { it.x }
            val bboxW = (maxX - minX).coerceIn(0f, 1f)
            val qualityNote = when {
                bboxW < 0.18f -> "Face looks small — closer portrait gives sharper lip-sync."
                bboxW > 0.78f -> "Face is very close to edges — centered headshot works best."
                else -> "478 3D landmarks locked • Ready for realistic mesh animation"
            }

            Result.success(
                DetectedFaceData(
                    landmarks = pts,
                    imageWidth = argb.width,
                    imageHeight = argb.height,
                    hasIris = pts.size >= 478,
                    sourceLabel = sourceLabel,
                    boundingBoxWidthRatio = bboxW,
                    faceConfidenceNote = qualityNote
                )
            )
        } catch (e: Throwable) {
            Result.failure(IllegalStateException("Landmark detection error: ${e.message}", e))
        }
    }

    fun detectLiveUser(bitmap: Bitmap, timestampMs: Long): UserVisualContext {
        val landmarker = ensureVideoLandmarker() ?: return UserVisualContext(timestampMs = timestampMs)
        return try {
            val argb = if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap
            else bitmap.copy(Bitmap.Config.ARGB_8888, false)
            val mpImage = BitmapImageBuilder(argb).build()
            val result = landmarker.detectForVideo(mpImage, timestampMs)
            val face = result.faceLandmarks().firstOrNull()
                ?: return UserVisualContext(faceDetected = false, timestampMs = timestampMs)

            // Extract ARKit blendshape scores directly from MediaPipe
            val scores = mutableMapOf<String, Float>()
            val blendshapesOpt = result.faceBlendshapes()
            if (blendshapesOpt.isPresent && blendshapesOpt.get().isNotEmpty()) {
                for (cat in blendshapesOpt.get()[0]) {
                    scores[cat.categoryName()] = cat.score()
                }
            }

            val nose = face.getOrNull(1) ?: face[0]
            // Front camera is mirrored in selfie view
            val gazeX = ((0.5f - nose.x()) * 2.2f).coerceIn(-1f, 1f)
            val gazeY = ((0.46f - nose.y()) * 2.0f).coerceIn(-1f, 1f)

            val smile = ((scores["mouthSmileLeft"] ?: 0f) + (scores["mouthSmileRight"] ?: 0f)) * 0.5f
            val blink = ((scores["eyeBlinkLeft"] ?: 0f) + (scores["eyeBlinkRight"] ?: 0f)) * 0.5f
            val browUp = ((scores["browOuterUpLeft"] ?: 0f) + (scores["browOuterUpRight"] ?: 0f) + (scores["browInnerUp"] ?: 0f)) / 3f
            val jaw = scores["jawOpen"] ?: 0f
            val surprise = (browUp * 0.6f + jaw * 0.4f).coerceIn(0f, 1f)
            val frown = ((scores["browDownLeft"] ?: 0f) + (scores["browDownRight"] ?: 0f)) * 0.5f

            UserVisualContext(
                faceDetected = true,
                smileScore = smile,
                blinkScore = blink,
                surpriseScore = surprise,
                frownScore = frown,
                gazeOffsetX = gazeX,
                gazeOffsetY = gazeY,
                timestampMs = timestampMs
            )
        } catch (_: Throwable) {
            UserVisualContext(faceDetected = false, timestampMs = timestampMs)
        }
    }

    @Synchronized
    fun close() {
        try { imageLandmarker?.close() } catch (_: Throwable) {}
        try { videoLandmarker?.close() } catch (_: Throwable) {}
        imageLandmarker = null
        videoLandmarker = null
    }

    companion object {
        const val MODEL_ASSET = "face_landmarker.task"
    }
}
