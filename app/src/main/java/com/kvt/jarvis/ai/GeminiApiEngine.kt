package com.kvt.jarvis.ai

import com.kvt.jarvis.avatar.EmotionContextAnalyzer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.Base64
import java.util.concurrent.TimeUnit

enum class AiProvider(val displayName: String, val shortLabel: String) {
    CLOUD_GEMINI("Cloud Gemini API (Fast Tamil + Vision)", "GEMINI"),
    LOCAL_GEMMA("Local Model (Offline .gguf)", "LOCAL")
}

data class GeminiModelOption(
    val id: String,
    val label: String,
    val description: String
)

/**
 * Modern Gemini Interactions API client (v1 REST) over OkHttp.
 *
 * - Authenticates via `x-goog-api-key` header (never leaks API key in query strings or logs).
 * - Uses official documented Interactions API models (`gemini-3.5-flash-lite`, `gemini-3.8-flash`, `gemini-4-neon`).
 * - Supports cancellation (`cancelActiveRequest()`), network-availability check, HTTP error classification
 *   (401/403/404/429/5xx), and timeouts so calls never hang endlessly.
 */
class GeminiApiEngine(
    private val apiKeyProvider: () -> String,
    private val modelProvider: () -> String,
    private val networkAvailableProvider: () -> Boolean = { true },
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .callTimeout(32, TimeUnit.SECONDS)
        .build()
) : AiEngine {

    @Volatile private var lastInteractionId: String? = null
    @Volatile private var lastModelUsed: String? = null
    @Volatile private var activeCall: Call? = null

    override val isNativeRuntimeAvailable: Boolean = true

    override val isModelLoaded: Boolean
        get() = apiKeyProvider().isNotBlank()

    fun cancelActiveRequest() {
        try {
            activeCall?.cancel()
        } catch (_: Throwable) {}
    }

    override suspend fun load(modelPath: String, contextSize: Int, threads: Int): Result<Unit> =
        if (apiKeyProvider().isNotBlank()) Result.success(Unit)
        else Result.failure(IllegalStateException("Gemini API key is not configured."))

    override suspend fun reply(
        prompt: String,
        conversation: List<Pair<String, String>>,
        memoryFacts: List<String>,
        userMoodHint: String?
    ): Result<AiReply> = replyWithImage(
        prompt = prompt,
        conversation = conversation,
        memoryFacts = memoryFacts,
        userMoodHint = userMoodHint,
        imageJpegBytes = null
    )

    suspend fun replyWithImage(
        prompt: String,
        conversation: List<Pair<String, String>>,
        memoryFacts: List<String> = emptyList(),
        userMoodHint: String? = null,
        imageJpegBytes: ByteArray? = null,
        skillInstructions: String = "",
        webContext: String = "",
        onFirstToken: (() -> Unit)? = null
    ): Result<AiReply> = withContext(Dispatchers.IO) {
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isEmpty()) {
            JarvisDebugLog.w("Gemini request aborted: API key not configured")
            return@withContext Result.failure(
                IllegalStateException("Gemini API key missing. Add it in System → AI Brain.")
            )
        }
        if (!networkAvailableProvider()) {
            JarvisDebugLog.w("Gemini request aborted: network unavailable")
            return@withContext Result.failure(
                IllegalStateException("Network unavailable. Check Wi-Fi or mobile data.")
            )
        }

        val rawModel = modelProvider().trim()
        // Automatically migrate legacy invalid default "gemini-helium" saved in older builds
        val model = if (rawModel.isEmpty() || rawModel.equals("gemini-helium", ignoreCase = true)) {
            DEFAULT_MODEL
        } else rawModel

        if (lastModelUsed != null && lastModelUsed != model) {
            lastInteractionId = null
        }

        val systemInstruction = buildSystemInstruction(memoryFacts, userMoodHint, skillInstructions, webContext)
        val prevId = lastInteractionId
        val payload = buildInteractionRequest(
            model = model,
            prompt = prompt,
            systemInstruction = systemInstruction,
            previousInteractionId = prevId,
            historyFallback = if (prevId == null) conversation else emptyList(),
            imageJpegBytes = imageJpegBytes,
            maxOutputTokens = 256,
            thinkingLevel = "minimal"
        )

        val request = Request.Builder()
            .url(INTERACTIONS_ENDPOINT)
            .header("x-goog-api-key", apiKey)
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val t0 = System.nanoTime()
        JarvisDebugLog.i("Gemini inference started (model=$model, hasImage=${imageJpegBytes != null}, hasPrevId=${prevId != null})")

        val call = http.newCall(request)
        activeCall = call
        try {
            call.execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                val ms = (System.nanoTime() - t0) / 1_000_000L
                if (!resp.isSuccessful) {
                    val errDetail = extractErrorMessage(body)
                    if (resp.code == 400 || resp.code == 404) {
                        lastInteractionId = null
                    }
                    JarvisDebugLog.e("Gemini HTTP error code=${resp.code} model=$model dur=${ms}ms")
                    return@withContext Result.failure(
                        IllegalStateException(formatHttpError(resp.code, errDetail, model))
                    )
                }

                onFirstToken?.invoke()
                val parsed = parseInteractionResponse(body)
                lastInteractionId = parsed.interactionId ?: lastInteractionId
                lastModelUsed = model

                val rawText = parsed.outputText.trim()
                if (rawText.isEmpty()) {
                    JarvisDebugLog.w("Gemini returned empty output (model=$model, dur=${ms}ms)")
                    return@withContext Result.failure(
                        IllegalStateException("Gemini returned an empty response. Please tap Retry.")
                    )
                }
                val emotion = EmotionContextAnalyzer.analyzeResponse(rawText)
                val clean = EmotionContextAnalyzer.stripEmotionTag(rawText).trim()
                if (clean.isEmpty()) {
                    return@withContext Result.failure(
                        IllegalStateException("Gemini returned an empty response after parsing.")
                    )
                }
                JarvisDebugLog.i("Gemini inference completed (model=$model, dur=${ms}ms, chars=${clean.length})")
                Result.success(AiReply(displayText = clean, emotion = emotion, rawText = rawText))
            }
        } catch (e: SocketTimeoutException) {
            JarvisDebugLog.e("Gemini timeout (model=$model)")
            Result.failure(IllegalStateException("Gemini request timed out. Check connection and tap Retry.", e))
        } catch (e: IOException) {
            if (call.isCanceled()) {
                JarvisDebugLog.i("Gemini request cancelled by user")
                Result.failure(IllegalStateException("Generation stopped."))
            } else {
                JarvisDebugLog.e("Gemini network error: ${e.message}")
                Result.failure(IllegalStateException("Network error: ${e.message ?: "unable to reach Gemini API"}", e))
            }
        } catch (e: Exception) {
            JarvisDebugLog.e("Gemini unexpected error: ${e.message}")
            Result.failure(IllegalStateException("Gemini error: ${e.message ?: "unknown"}", e))
        } finally {
            if (activeCall === call) activeCall = null
        }
    }

    suspend fun testConnection(apiKey: String, model: String): Result<String> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        val rawModel = model.trim()
        val cleanModel = if (rawModel.isEmpty() || rawModel.equals("gemini-helium", ignoreCase = true)) {
            DEFAULT_MODEL
        } else rawModel

        if (cleanKey.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Enter a Gemini API key first."))
        }
        if (!networkAvailableProvider()) {
            return@withContext Result.failure(IllegalStateException("Network unavailable. Check Wi-Fi or mobile data."))
        }

        val payload = buildInteractionRequest(
            model = cleanModel,
            prompt = "Reply with exactly: [EMOTION:HAPPY] வணக்கம்! Gemini தயாராக உள்ளது.",
            systemInstruction = "You are JARVIS, a concise Tamil AI assistant.",
            previousInteractionId = null,
            historyFallback = emptyList(),
            imageJpegBytes = null,
            maxOutputTokens = 128,
            thinkingLevel = "minimal"
        )
        val request = Request.Builder()
            .url(INTERACTIONS_ENDPOINT)
            .header("x-goog-api-key", cleanKey)
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        try {
            http.newCall(request).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    JarvisDebugLog.e("Gemini testConnection failed code=${resp.code} model=$cleanModel")
                    return@withContext Result.failure(
                        IllegalStateException(formatHttpError(resp.code, extractErrorMessage(body), cleanModel))
                    )
                }
                val parsed = parseInteractionResponse(body)
                val clean = EmotionContextAnalyzer.stripEmotionTag(parsed.outputText).trim()
                if (clean.isEmpty()) {
                    return@withContext Result.failure(IllegalStateException("Connected to $cleanModel, but response was empty."))
                }
                JarvisDebugLog.i("Gemini testConnection OK (model=$cleanModel)")
                Result.success("Connected ($cleanModel): $clean")
            }
        } catch (e: SocketTimeoutException) {
            Result.failure(IllegalStateException("Connection timed out reaching Gemini API."))
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Connection failed: ${e.message}"))
        }
    }

    fun resetConversation() {
        lastInteractionId = null
    }

    override fun unload() {
        cancelActiveRequest()
        resetConversation()
    }

    data class ParsedInteraction(
        val interactionId: String?,
        val outputText: String
    )

    companion object {
        const val INTERACTIONS_ENDPOINT = "https://generativelanguage.googleapis.com/v1/interactions"
        const val DEFAULT_MODEL = "gemini-3.5-flash-lite"

        val RECOMMENDED_MODELS = listOf(
            GeminiModelOption(
                id = "gemini-3.5-flash-lite",
                label = "Gemini 3.5 Flash-Lite",
                description = "Recommended default — fastest, lowest cost & great Tamil"
            ),
            GeminiModelOption(
                id = "gemini-3.8-flash",
                label = "Gemini 3.8 Flash",
                description = "Balanced intelligence & fast voice latency"
            ),
            GeminiModelOption(
                id = "gemini-4-neon",
                label = "Gemini 4 Neon",
                description = "Stronger reasoning & deeper answers"
            )
        )

        fun buildSystemInstruction(
            memoryFacts: List<String>,
            userMoodHint: String?,
            skillInstructions: String = "",
            webContext: String = ""
        ): String = buildString {
            append(
                "நீ அயர்ன் மேன் (Iron Man) படத்தில் வரும் J.A.R.V.I.S. போல வேகமான, அமைதியான, புத்திசாலியான தமிழ் தனிப்பட்ட AI உதவியாளர். " +
                    "பயனரை இயல்பாக 'சார்' என அழை. அதிக நேரம் யோசிக்காமல் நேரடியாக 1–2 கூர்மையான, தெளிவான தமிழ் வாக்கியங்களில் உடனடியாகப் பதில் சொல் " +
                    "(code அல்லது நீண்ட விளக்கம் கேட்டால் மட்டும் விரிவாகச் சொல்). " +
                    "தேவையான இடங்களில் ஆங்கில technical terms பயன்படுத்தலாம். " +
                    "செய்யாத செயல்களைச் செய்ததாகச் சொல்லாதே. " +
                    "உன் ஒவ்வொரு பதிலின் தொடக்கத்திலும் சூழலுக்கு ஏற்ப ஒரே ஒரு emotion tag மட்டும் சேர்: " +
                    "[EMOTION:NEUTRAL], [EMOTION:HAPPY], [EMOTION:LAUGHING], [EMOTION:SAD], " +
                    "[EMOTION:ANGRY], [EMOTION:SURPRISED], அல்லது [EMOTION:THINKING]."
            )
            if (skillInstructions.isNotBlank()) {
                append(skillInstructions)
            }
            if (memoryFacts.isNotEmpty()) {
                append("\nபயனர் பற்றிய நினைவக குறிப்புகள்:\n")
                memoryFacts.takeLast(8).forEach { append("- ").append(it).append("\n") }
            }
            if (!userMoodHint.isNullOrBlank()) {
                append("\nபயனர் தற்போதைய முகபாவனை: ").append(userMoodHint)
            }
            if (webContext.isNotBlank()) {
                append(webContext)
            }
        }

        /**
         * Builds a modern Interactions API JSON payload (`POST /v1/interactions`).
         * Uses `thinking_level: "minimal"` for fast JARVIS latency and omits
         * deprecated `temperature`, `top_p`, and `top_k` sampling fields.
         */
        fun buildInteractionRequest(
            model: String,
            prompt: String,
            systemInstruction: String,
            previousInteractionId: String?,
            historyFallback: List<Pair<String, String>>,
            imageJpegBytes: ByteArray?,
            maxOutputTokens: Int = 256,
            thinkingLevel: String = "minimal"
        ): String {
            val fullPrompt = if (previousInteractionId == null && historyFallback.isNotEmpty()) {
                buildString {
                    append("முந்தைய உரையாடல் சுருக்கம்:\n")
                    historyFallback.takeLast(4).forEach { (u, a) ->
                        append("User: ").append(u).append("\n")
                        append("JARVIS: ").append(a).append("\n")
                    }
                    append("\nதற்போதைய கேள்வி: ").append(prompt)
                }
            } else {
                prompt
            }

            val genCfg = JSONObject()
                .put("max_output_tokens", maxOutputTokens)
                .put("thinking_level", thinkingLevel)

            val root = JSONObject()
                .put("model", model)
                .put("system_instruction", systemInstruction)
                .put("store", true)
                .put("generation_config", genCfg)

            if (!previousInteractionId.isNullOrBlank()) {
                root.put("previous_interaction_id", previousInteractionId)
            }

            if (imageJpegBytes != null && imageJpegBytes.isNotEmpty()) {
                val b64 = Base64.getEncoder().encodeToString(imageJpegBytes)
                val inputArr = JSONArray()
                    .put(
                        JSONObject()
                            .put("type", "image")
                            .put("mime_type", "image/jpeg")
                            .put("data", b64)
                    )
                    .put(
                        JSONObject()
                            .put("type", "text")
                            .put("text", fullPrompt)
                    )
                root.put("input", inputArr)
            } else {
                root.put("input", fullPrompt)
            }

            return root.toString()
        }

        /**
         * Parses an Interactions API response (`steps` array with `model_output` content blocks,
         * with fallback for convenience `output_text` field).
         */
        fun parseInteractionResponse(json: String): ParsedInteraction {
            val root = JSONObject(json)
            val id = root.optString("id").takeIf { it.isNotBlank() }

            val directText = root.optString("output_text")
            if (directText.isNotBlank()) {
                return ParsedInteraction(interactionId = id, outputText = directText)
            }

            val steps = root.optJSONArray("steps")
            val collected = StringBuilder()
            if (steps != null) {
                for (i in steps.length() - 1 downTo 0) {
                    val step = steps.optJSONObject(i) ?: continue
                    if (step.optString("type") == "model_output") {
                        val content = step.optJSONArray("content") ?: continue
                        val parts = mutableListOf<String>()
                        for (j in 0 until content.length()) {
                            val item = content.optJSONObject(j) ?: continue
                            if (item.optString("type") == "text") {
                                val t = item.optString("text")
                                if (t.isNotEmpty()) parts += t
                            }
                        }
                        if (parts.isNotEmpty()) {
                            collected.append(parts.joinToString(""))
                            break
                        }
                    }
                }
            }

            return ParsedInteraction(interactionId = id, outputText = collected.toString())
        }

        private fun extractErrorMessage(body: String): String = try {
            val root = JSONObject(body)
            val errObj = root.optJSONObject("error")
            errObj?.optString("message")?.takeIf { it.isNotBlank() } ?: body.take(180)
        } catch (_: Exception) {
            body.take(180)
        }

        fun formatHttpError(code: Int, detail: String, model: String): String = when {
            code == 401 || code == 403 -> "Invalid or restricted Gemini API key (HTTP $code): $detail"
            code == 404 -> "Model '$model' not found (HTTP 404). Try 'gemini-3.5-flash-lite' or 'gemini-3.8-flash'."
            code == 429 -> "Rate limit reached (HTTP 429). Wait a moment and tap Retry."
            code in 500..599 -> "Gemini server error (HTTP $code). Please tap Retry shortly."
            else -> "Gemini API error HTTP $code: $detail"
        }
    }
}
