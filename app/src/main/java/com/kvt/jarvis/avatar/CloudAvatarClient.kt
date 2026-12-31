package com.kvt.jarvis.avatar

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

data class CloudHealthStatus(
    val reachable: Boolean,
    val gpuName: String = "Unknown",
    val vramGb: Double = 0.0,
    val musetalkReady: Boolean = false,
    val livePortraitReady: Boolean = false,
    val message: String = ""
)

data class CloudRenderResponse(
    val avatarId: String,
    val videoBytesUrl: String,
    val durationMs: Long,
    val fps: Int,
    val engineUsed: String,
    val serverLatencyMs: Long
)

/**
 * Secure optional Mode B client for self-hosted/cloud GPU servers running
 * MuseTalk (audio-driven lip sync) and LivePortrait (expressive portrait animation).
 *
 * Security invariants:
 * - Enforces HTTPS by default (only explicit `https://` URLs allowed unless user tests local dev server).
 * - Sends Bearer token stored via AndroidX EncryptedSharedPreferences / Android Keystore.
 * - Requires explicit user privacy consent before uploading any portrait image or audio.
 */
class CloudAvatarClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    fun validateServerUrl(rawUrl: String): Result<String> {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("Cloud GPU server URL is empty"))
        if (!trimmed.startsWith("https://")) {
            return Result.failure(
                IllegalArgumentException("For privacy, Cloud GPU endpoint must use HTTPS (TLS).")
            )
        }
        return Result.success(trimmed)
    }

    suspend fun checkHealth(serverUrl: String, bearerToken: String): CloudHealthStatus =
        withContext(Dispatchers.IO) {
            val url = validateServerUrl(serverUrl).getOrElse {
                return@withContext CloudHealthStatus(false, message = it.message ?: "Invalid URL")
            }
            try {
                val req = Request.Builder()
                    .url("$url/health")
                    .apply { if (bearerToken.isNotBlank()) header("Authorization", "Bearer $bearerToken") }
                    .get()
                    .build()
                http.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@withContext CloudHealthStatus(
                            false,
                            message = "Server returned HTTP ${resp.code}: ${body.take(120)}"
                        )
                    }
                    parseHealthJson(body)
                }
            } catch (e: Exception) {
                CloudHealthStatus(false, message = "Unreachable: ${e.message ?: "network error"}")
            }
        }

    suspend fun uploadPortrait(
        serverUrl: String,
        bearerToken: String,
        imageFile: File,
        consentGiven: Boolean
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!consentGiven) {
            return@withContext Result.failure(
                SecurityException("Explicit privacy consent is required before uploading portraits to a cloud GPU.")
            )
        }
        val url = validateServerUrl(serverUrl).getOrElse { return@withContext Result.failure(it) }
        try {
            val multipart = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart(
                    "portrait",
                    imageFile.name,
                    imageFile.asRequestBody("image/jpeg".toMediaType())
                )
                .build()
            val req = Request.Builder()
                .url("$url/api/v1/avatars")
                .apply { if (bearerToken.isNotBlank()) header("Authorization", "Bearer $bearerToken") }
                .post(multipart)
                .build()
            http.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("HTTP ${resp.code}: $body"))
                }
                val id = JSONObject(body).optString("avatar_id")
                if (id.isBlank()) Result.failure(IllegalStateException("Server did not return avatar_id"))
                else Result.success(id)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun requestRender(
        serverUrl: String,
        bearerToken: String,
        avatarId: String,
        text: String,
        emotion: AvatarExpression,
        emotionIntensity: Float,
        audioWavFile: File?,
        consentGiven: Boolean
    ): Result<CloudRenderResponse> = withContext(Dispatchers.IO) {
        if (!consentGiven) {
            return@withContext Result.failure(SecurityException("Cloud GPU privacy consent not granted."))
        }
        val url = validateServerUrl(serverUrl).getOrElse { return@withContext Result.failure(it) }
        try {
            val builder = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("avatar_id", avatarId)
                .addFormDataPart("text", text)
                .addFormDataPart("emotion", emotion.name)
                .addFormDataPart("emotion_intensity", emotionIntensity.toString())
            if (audioWavFile != null && audioWavFile.exists()) {
                builder.addFormDataPart(
                    "audio",
                    audioWavFile.name,
                    audioWavFile.asRequestBody("audio/wav".toMediaType())
                )
            }
            val req = Request.Builder()
                .url("$url/api/v1/render")
                .apply { if (bearerToken.isNotBlank()) header("Authorization", "Bearer $bearerToken") }
                .post(builder.build())
                .build()
            http.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("HTTP ${resp.code}: $body"))
                }
                Result.success(parseRenderJson(body))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    companion object {
        fun parseHealthJson(json: String): CloudHealthStatus {
            val obj = JSONObject(json)
            return CloudHealthStatus(
                reachable = obj.optBoolean("ok", true),
                gpuName = obj.optString("gpu_name", "No CUDA GPU"),
                vramGb = obj.optDouble("vram_gb", 0.0),
                musetalkReady = obj.optBoolean("musetalk_ready", false),
                livePortraitReady = obj.optBoolean("liveportrait_ready", false),
                message = obj.optString("message", "Connected")
            )
        }

        fun parseRenderJson(json: String): CloudRenderResponse {
            val obj = JSONObject(json)
            return CloudRenderResponse(
                avatarId = obj.getString("avatar_id"),
                videoBytesUrl = obj.getString("video_url"),
                durationMs = obj.optLong("duration_ms", 0L),
                fps = obj.optInt("fps", 25),
                engineUsed = obj.optString("engine", "musetalk+liveportrait"),
                serverLatencyMs = obj.optLong("latency_ms", 0L)
            )
        }

        fun buildRenderMetadataJson(avatarId: String, emotion: AvatarExpression, intensity: Float): String =
            JSONObject()
                .put("avatar_id", avatarId)
                .put("emotion", emotion.name)
                .put("emotion_intensity", intensity)
                .toString()
    }
}
