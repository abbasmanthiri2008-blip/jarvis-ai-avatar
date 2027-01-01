package com.kvt.jarvis.ai

import com.kvt.jarvis.BuildConfig
import com.kvt.jarvis.avatar.EmotionContextAnalyzer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Native JNI bridge to official ggml-org/llama.cpp C API.
 * Supports ANY GGUF model from the in-app Model Hub (Gemma 3, Gemma 2, Qwen 2.5/3,
 * Llama 3.2, Dolphin 3.0, SmolLM2, Phi 3.5 Mini, TinyLlama) plus custom imported .gguf files.
 */
class LlamaEngine : AiEngine {

    private external fun nativeLoad(path: String, contextSize: Int, threads: Int): Boolean
    private external fun nativeGenerateBytes(promptUtf8: ByteArray, maxTokens: Int): ByteArray?
    private external fun nativeCancel()
    private external fun nativeLastError(): String
    private external fun nativeSupportsGpuOffload(): Boolean
    private external fun nativeAccelerationInfo(): String
    private external fun nativeResetContext()
    private external fun nativeUnload()

    @Volatile private var loaded = false
    @Volatile private var activeTemplate: PromptTemplate = PromptTemplate.GEMMA
    @Volatile private var activeModelName: String = ""
    @Volatile private var firstTokenCallback: (() -> Unit)? = null
    @Volatile private var tokenCallback: ((String) -> Unit)? = null
    private val streamBuffer = java.io.ByteArrayOutputStream()

    /**
     * Called directly from native jarvis_jni.cpp on the very first sampled token so the
     * UI state machine transitions cleanly from THINKING -> GENERATING.
     */
    @Suppress("unused")
    fun onNativeFirstToken() {
        try {
            firstTokenCallback?.invoke()
        } catch (_: Throwable) {}
    }

    /**
     * Called from native jarvis_jni.cpp for every generated token (raw UTF-8 bytes so
     * multi-byte Tamil characters spanning two token pieces decode cleanly).
     */
    @Suppress("unused")
    fun onNativeToken(chunkUtf8: ByteArray?) {
        if (chunkUtf8 == null || chunkUtf8.isEmpty()) return
        try {
            val fullText = synchronized(streamBuffer) {
                streamBuffer.write(chunkUtf8)
                streamBuffer.toString("UTF-8")
            }
            tokenCallback?.invoke(fullText)
        } catch (_: Throwable) {}
    }

    override val isNativeRuntimeAvailable: Boolean
        get() = nativeLibLoaded

    override val isModelLoaded: Boolean
        get() = loaded

    fun supportsGpuOffload(): Boolean = if (nativeLibLoaded) {
        try { nativeSupportsGpuOffload() } catch (_: Throwable) { false }
    } else false

    fun getAccelerationInfo(): String = if (nativeLibLoaded) {
        try { nativeAccelerationInfo() } catch (_: Throwable) { "CPU ARM64 NEON" }
    } else "Native runtime unavailable"

    fun getLastNativeError(): String = if (nativeLibLoaded) {
        try { nativeLastError() } catch (_: Throwable) { "" }
    } else "Native llama.cpp library not compiled into this APK."

    fun getActiveModelName(): String = activeModelName

    fun setTemplate(template: PromptTemplate, modelName: String = "") {
        activeTemplate = template
        activeModelName = modelName
        JarvisDebugLog.i("Template set: $template (model=$modelName)")
    }

    override suspend fun load(modelPath: String, contextSize: Int, threads: Int): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (!nativeLibLoaded) {
                val msg = "Native llama.cpp library not compiled into this APK build."
                JarvisDebugLog.e(msg)
                return@withContext Result.failure(IllegalStateException(msg))
            }
            val modelFile = File(modelPath)
            val validation = GgufValidator.validate(modelFile)
            if (validation.isFailure) {
                val err = validation.exceptionOrNull()!!
                JarvisDebugLog.e("Model validation failed: path=$modelPath err=${err.message}")
                loaded = false
                activeModelName = ""
                return@withContext Result.failure(err)
            }

            JarvisDebugLog.i("Loading model via JNI: path=$modelPath size=${modelFile.length()} ctx=$contextSize threads=$threads")
            val ok = try {
                loadModel(modelPath, contextSize, threads)
            } catch (e: Throwable) {
                loaded = false
                activeModelName = ""
                JarvisDebugLog.e("Exception during nativeLoad", e)
                return@withContext Result.failure(e)
            }
            if (ok) {
                val fileName = modelPath.substringAfterLast('/')
                activeTemplate = ModelCatalog.inferTemplate(fileName)
                activeModelName = ModelCatalog.findByFileName(fileName)?.name ?: fileName
                JarvisDebugLog.i("Model ready: name=$activeModelName template=$activeTemplate")
                Result.success(Unit)
            } else {
                val detail = getLastNativeError().ifBlank {
                    "llama.cpp could not load GGUF model at $modelPath"
                }
                JarvisDebugLog.e("Model load returned false: $detail")
                Result.failure(IllegalStateException(detail))
            }
        }

    override suspend fun reply(
        prompt: String,
        conversation: List<Pair<String, String>>,
        memoryFacts: List<String>,
        userMoodHint: String?
    ): Result<AiReply> = replyWithContext(prompt, conversation, memoryFacts, userMoodHint, "", "")

    suspend fun replyWithContext(
        prompt: String,
        conversation: List<Pair<String, String>>,
        memoryFacts: List<String> = emptyList(),
        userMoodHint: String? = null,
        skillInstructions: String = "",
        webContext: String = "",
        requestId: String = "req_local",
        onFirstToken: (() -> Unit)? = null,
        onToken: ((String) -> Unit)? = null
    ): Result<AiReply> = withContext(Dispatchers.IO) {
        if (!loaded) {
            return@withContext Result.failure(
                IllegalStateException(MISSING_MODEL_MESSAGE)
            )
        }
        synchronized(streamBuffer) { streamBuffer.reset() }
        firstTokenCallback = {
            JarvisDebugLog.i("[req=$requestId] FIRST_TOKEN_RECEIVED")
            onFirstToken?.invoke()
        }
        tokenCallback = onToken
        try {
            val raw = generate(prompt, conversation, memoryFacts, userMoodHint, skillInstructions, webContext, requestId)
            val cleanedTokens = PromptFormatter.cleanOutput(raw)
            JarvisDebugLog.i("[req=$requestId] TOKEN_STREAM_COMPLETED rawBytes=${raw.toByteArray(Charsets.UTF_8).size} cleanChars=${cleanedTokens.length}")
            val emotion = EmotionContextAnalyzer.analyzeResponse(cleanedTokens)
            val display = EmotionContextAnalyzer.stripEmotionTag(cleanedTokens).trim()
            if (display.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("Model returned an empty response. Try again or switch to a larger model.")
                )
            }
            Result.success(AiReply(displayText = display, emotion = emotion, rawText = cleanedTokens))
        } catch (e: Throwable) {
            JarvisDebugLog.e("[req=$requestId] Local inference failed: ${e.message}")
            Result.failure(e)
        } finally {
            firstTokenCallback = null
            tokenCallback = null
        }
    }

    @Synchronized
    fun loadModel(path: String, contextSize: Int = 1536, threads: Int = 4): Boolean {
        if (!nativeLibLoaded) return false
        loaded = nativeLoad(path, contextSize, threads)
        return loaded
    }

    fun cancelGeneration() {
        if (nativeLibLoaded) {
            try { nativeCancel() } catch (_: Throwable) {}
        }
    }

    fun generate(
        userText: String,
        history: List<Pair<String, String>>,
        memoryFacts: List<String> = emptyList(),
        userMoodHint: String? = null,
        skillInstructions: String = "",
        webContext: String = "",
        requestId: String = "req_local"
    ): String {
        check(nativeLibLoaded) { "Native llama.cpp library is not built in this APK." }
        check(loaded) { MISSING_MODEL_MESSAGE }

        val systemPrompt = PromptFormatter.buildSystemPrompt(
            memoryFacts = memoryFacts,
            userMoodHint = userMoodHint,
            skillInstructions = skillInstructions,
            webContext = webContext,
            userText = userText
        )
        val prompt = PromptFormatter.format(
            template = activeTemplate,
            systemPrompt = systemPrompt,
            history = history,
            userText = userText
        )
        JarvisDebugLog.i(
            "[req=$requestId] PROMPT_FORMATTED template=$activeTemplate chars=${prompt.length} " +
                "sysChars=${systemPrompt.length} skillsChars=${skillInstructions.length} " +
                "memFacts=${memoryFacts.size} webChars=${webContext.length} historyTurns=${history.size}"
        )

        val tokenBudget = if (ModelCatalog.SINGLE_MODEL_ONLY_MODE) DEFAULT_MAX_TOKENS
            else if (userText.trim().length <= 16) 96 else 192
        JarvisDebugLog.i(
            "[req=$requestId] NATIVE_INFERENCE_STARTED model=$activeModelName " +
                "temp=0.6 top_p=0.9 top_k=40 repeat_penalty=1.1 maxTokens=$tokenBudget"
        )
        val rawBytes = nativeGenerateBytes(prompt.toByteArray(Charsets.UTF_8), tokenBudget)
            ?: throw IllegalStateException("ERROR: native generator returned null.")
        val result = String(rawBytes, Charsets.UTF_8)
        if (result.startsWith("ERROR:")) throw IllegalStateException(result)
        val trimmed = result.trim()
        if (trimmed.isEmpty()) throw IllegalStateException("ERROR: Model returned an empty response.")
        return trimmed
    }

    fun resetContext() {
        if (loaded && nativeLibLoaded) {
            try { nativeResetContext() } catch (_: Throwable) {}
        }
    }

    @Synchronized
    override fun unload() {
        if (loaded && nativeLibLoaded) {
            try { nativeUnload() } catch (_: Throwable) {}
        }
        loaded = false
        activeModelName = ""
    }

    companion object {
        const val DEFAULT_MAX_TOKENS = 512
        const val MISSING_MODEL_MESSAGE = "AI model not installed. Please download or import a GGUF model."

        val nativeLibLoaded: Boolean = if (BuildConfig.HAS_NATIVE_LLAMA) {
            try {
                JarvisDebugLog.i("AI initialization started: loading libjarvis_llama.so")
                System.loadLibrary("jarvis_llama")
                JarvisDebugLog.i("Native library loaded: libjarvis_llama.so")
                true
            } catch (e: UnsatisfiedLinkError) {
                JarvisDebugLog.e("Native library load FAILED: libjarvis_llama.so", e)
                false
            }
        } else {
            JarvisDebugLog.w("Native library unavailable (BuildConfig.HAS_NATIVE_LLAMA=false)")
            false
        }
    }
}
