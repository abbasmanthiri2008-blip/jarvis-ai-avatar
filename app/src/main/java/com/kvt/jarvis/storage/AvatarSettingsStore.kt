package com.kvt.jarvis.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.kvt.jarvis.ai.AiProvider
import com.kvt.jarvis.ai.GeminiApiEngine
import com.kvt.jarvis.avatar.AnimationQuality
import com.kvt.jarvis.avatar.AvatarRenderMode
import com.kvt.jarvis.avatar.AvatarSettings
import java.io.File

/**
 * Persists Avatar Studio settings, custom portrait file (EXIF-normalized),
 * and securely stores optional Mode B cloud GPU tokens & Gemini API keys in Android Keystore.
 */
class AvatarSettingsStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("jarvis_avatar_prefs", Context.MODE_PRIVATE)

    private val securePrefs by lazy {
        try {
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                appContext,
                "jarvis_secure_cloud_prefs",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (_: Exception) {
            null
        }
    }

    fun loadSettings(): AvatarSettings {
        val modeName = prefs.getString("render_mode", AvatarRenderMode.LOCAL_LIGHTWEIGHT.name)
        val qualityName = prefs.getString("quality", AnimationQuality.HIGH.name)
        return AvatarSettings(
            renderMode = runCatching { AvatarRenderMode.valueOf(modeName!!) }
                .getOrDefault(AvatarRenderMode.LOCAL_LIGHTWEIGHT),
            quality = runCatching { AnimationQuality.valueOf(qualityName!!) }
                .getOrDefault(AnimationQuality.HIGH),
            emotionIntensity = prefs.getFloat("emotion_intensity", 0.85f).coerceIn(0f, 1.5f),
            lipSyncSensitivity = prefs.getFloat("lip_sync_sensitivity", 1.0f).coerceIn(0.4f, 1.8f),
            avOffsetMs = prefs.getInt("av_offset_ms", 0).coerceIn(-150, 150),
            enableAudioDrivenSync = prefs.getBoolean("audio_driven_sync", true),
            enableEyeGazeTracking = prefs.getBoolean("eye_gaze_tracking", true),
            enableUserCameraContext = prefs.getBoolean("user_camera_context", false),
            selectedVoiceName = prefs.getString("voice_name", null),
            speechRate = prefs.getFloat("speech_rate", 0.96f).coerceIn(0.6f, 1.6f),
            speechPitch = prefs.getFloat("speech_pitch", 1.0f).coerceIn(0.7f, 1.35f),
            cloudServerUrl = prefs.getString("cloud_url", "").orEmpty(),
            cloudPrivacyConsentGiven = prefs.getBoolean("cloud_consent", false)
        )
    }

    fun saveSettings(s: AvatarSettings) {
        prefs.edit()
            .putString("render_mode", s.renderMode.name)
            .putString("quality", s.quality.name)
            .putFloat("emotion_intensity", s.emotionIntensity)
            .putFloat("lip_sync_sensitivity", s.lipSyncSensitivity)
            .putInt("av_offset_ms", s.avOffsetMs)
            .putBoolean("audio_driven_sync", s.enableAudioDrivenSync)
            .putBoolean("eye_gaze_tracking", s.enableEyeGazeTracking)
            .putBoolean("user_camera_context", s.enableUserCameraContext)
            .putString("voice_name", s.selectedVoiceName)
            .putFloat("speech_rate", s.speechRate)
            .putFloat("speech_pitch", s.speechPitch)
            .putString("cloud_url", s.cloudServerUrl)
            .putBoolean("cloud_consent", s.cloudPrivacyConsentGiven)
            .apply()
    }

    fun loadCloudToken(): String =
        securePrefs?.getString("cloud_bearer_token", "").orEmpty()

    fun saveCloudToken(token: String) {
        securePrefs?.edit()?.putString("cloud_bearer_token", token.trim())?.apply()
    }

    fun loadAiProvider(): AiProvider {
        val default = if (loadGeminiApiKey().isNotBlank()) AiProvider.CLOUD_GEMINI else AiProvider.LOCAL_GEMMA
        val saved = prefs.getString("ai_provider", default.name)
        return runCatching { AiProvider.valueOf(saved ?: default.name) }.getOrDefault(default)
    }

    fun saveAiProvider(provider: AiProvider) {
        prefs.edit().putString("ai_provider", provider.name).apply()
    }

    fun loadGeminiModel(): String =
        prefs.getString("gemini_model", GeminiApiEngine.DEFAULT_MODEL)
            ?.takeIf { it.isNotBlank() } ?: GeminiApiEngine.DEFAULT_MODEL

    fun saveGeminiModel(model: String) {
        prefs.edit().putString("gemini_model", model.trim().ifEmpty { GeminiApiEngine.DEFAULT_MODEL }).apply()
    }

    fun loadGeminiVisionEnabled(): Boolean =
        prefs.getBoolean("gemini_vision_enabled", false)

    fun saveGeminiVisionEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("gemini_vision_enabled", enabled).apply()
    }

    fun loadGeminiApiKey(): String =
        securePrefs?.getString("gemini_api_key", "").orEmpty()

    fun saveGeminiApiKey(apiKey: String) {
        securePrefs?.edit()?.putString("gemini_api_key", apiKey.trim())?.apply()
    }

    fun loadLiveKitUrl(): String =
        prefs.getString("livekit_url", "").orEmpty()

    fun saveLiveKitUrl(url: String) {
        prefs.edit().putString("livekit_url", url.trim()).apply()
    }

    fun loadLiveKitToken(): String =
        securePrefs?.getString("livekit_token", "").orEmpty()

    fun saveLiveKitToken(token: String) {
        securePrefs?.edit()?.putString("livekit_token", token.trim())?.apply()
    }

    fun loadOfflineWebAccess(): Boolean =
        prefs.getBoolean("offline_web_access", true)

    fun saveOfflineWebAccess(enabled: Boolean) {
        prefs.edit().putBoolean("offline_web_access", enabled).apply()
    }

    fun loadGoogleSearchApiKey(): String =
        securePrefs?.getString("google_cse_api_key", "").orEmpty()

    fun saveGoogleSearchApiKey(apiKey: String) {
        securePrefs?.edit()?.putString("google_cse_api_key", apiKey.trim())?.apply()
    }

    fun loadGoogleSearchCx(): String =
        prefs.getString("google_cse_cx", "").orEmpty()

    fun saveGoogleSearchCx(cx: String) {
        prefs.edit().putString("google_cse_cx", cx.trim()).apply()
    }

    fun customPortraitFile(): File {
        val dir = File(appContext.filesDir, "avatars").apply { mkdirs() }
        return File(dir, "custom_portrait.jpg")
    }

    fun hasCustomPortrait(): Boolean = customPortraitFile().exists() && customPortraitFile().length() > 100L

    fun loadActivePortrait(): Pair<Bitmap, String> {
        val custom = customPortraitFile()
        if (custom.exists() && custom.length() > 100L) {
            val bmp = BitmapFactory.decodeFile(custom.absolutePath)
            if (bmp != null) return bmp to "Custom Portrait"
        }
        val defaultBmp = appContext.assets.open("default_avatar.jpg").use {
            BitmapFactory.decodeStream(it)
        }
        return defaultBmp to "Default Studio Portrait"
    }

    fun saveCustomPortraitFromUri(uri: Uri): Result<Bitmap> {
        return try {
            val tmpFile = File(appContext.cacheDir, "tmp_import_portrait.jpg")
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                tmpFile.outputStream().use { out -> input.copyTo(out) }
            } ?: return Result.failure(IllegalArgumentException("Cannot open selected image"))

            // Read EXIF orientation so phone selfies are never sideways
            val orientation = try {
                ExifInterface(tmpFile.absolutePath).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } catch (_: Exception) {
                ExifInterface.ORIENTATION_NORMAL
            }

            // First bounds pass to avoid OOM on 50MP photos on 8 GB phones
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tmpFile.absolutePath, bounds)
            val maxEdge = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxEdge / sample > 1280) sample *= 2

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val raw = BitmapFactory.decodeFile(tmpFile.absolutePath, decodeOpts)
                ?: return Result.failure(IllegalArgumentException("Could not decode image"))

            val matrix = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            }
            val upright = if (!matrix.isIdentity) {
                Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true).also {
                    if (it !== raw) raw.recycle()
                }
            } else raw

            val targetFile = customPortraitFile()
            targetFile.outputStream().use { out ->
                upright.compress(Bitmap.CompressFormat.JPEG, 92, out)
            }
            tmpFile.delete()
            Result.success(upright)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun resetToDefaultPortrait() {
        customPortraitFile().delete()
    }
}
