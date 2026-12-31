package com.kvt.jarvis.ai

import com.kvt.jarvis.BuildConfig
import com.kvt.jarvis.avatar.EmotionContextAnalyzer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Native JNI bridge to official ggml-org/llama.cpp C API.
 * Supports ANY GGUF model from the in-app Model Hub (Gemma 3, Gemma 2, Qwen 2.5,
 * Llama 3.2, SmolLM2, Phi 3.5 Mini, TinyLlama) plus custom imported .gguf files.
 */
class LlamaEngine : AiEngine {

    private external fun nativeLoad(path: String, contextSize: Int, threads: Int): Boolean
    private external fun nativeGenerateBytes(promptUtf8: ByteArray, maxTokens: Int): ByteArray?
    private external fun nativeCancel()
    private external fun nativeSupportsGpuOffload(): Boolean
    private external fun nativeAccelerationInfo(): String
    private external fun nativeUnload()

    @Volatile private var loaded = false
    @Volatile private var activeTemplate: PromptTemplate = PromptTemplate.GEMMA
    @Volatile private var activeModelName: String = ""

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

    fun getActiveModelName(): String = activeModelName

    fun setTemplate(template: PromptTemplate, modelName: String = "") {
        activeTemplate = template
        activeModelName = modelName
    }

    override suspend fun load(modelPath: String, contextSize: Int, threads: Int): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (!nativeLibLoaded) {
                return@withContext Result.failure(
                    IllegalStateException(
                        "Native llama.cpp library not compiled into this APK build."
                    )
                )
            }
            val ok = try {
                loadModel(modelPath, contextSize, threads)
            } catch (e: Throwable) {
                return@withContext Result.failure(e)
            }
            if (ok) {
                val fileName = modelPath.substringAfterLast('/')
                activeTemplate = ModelCatalog.inferTemplate(fileName)
                activeModelName = ModelCatalog.findByFileName(fileName)?.name ?: fileName
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException("llama.cpp could not load GGUF model at $modelPath"))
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
        webContext: String = ""
    ): Result<AiReply> = withContext(Dispatchers.IO) {
        if (!loaded) {
            return@withContext Result.failure(
                IllegalStateException("No local model is loaded. Download one from the Models tab.")
            )
        }
        try {
            val raw = generate(prompt, conversation, memoryFacts, userMoodHint, skillInstructions, webContext)
            val cleanedTokens = PromptFormatter.cleanOutput(raw)
            val emotion = EmotionContextAnalyzer.analyzeResponse(cleanedTokens)
            val display = EmotionContextAnalyzer.stripEmotionTag(cleanedTokens)
            Result.success(AiReply(displayText = display, emotion = emotion, rawText = cleanedTokens))
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    @Synchronized
    fun loadModel(path: String, contextSize: Int = 2048, threads: Int = 4): Boolean {
        if (!nativeLibLoaded) return false
        loaded = nativeLoad(path, contextSize, threads)
        return loaded
    }

    fun cancelGeneration() {
        if (nativeLibLoaded) {
            try { nativeCancel() } catch (_: Throwable) {}
        }
    }

    @Synchronized
    fun generate(
        userText: String,
        history: List<Pair<String, String>>,
        memoryFacts: List<String> = emptyList(),
        userMoodHint: String? = null,
        skillInstructions: String = "",
        webContext: String = ""
    ): String {
        check(nativeLibLoaded) { "Native llama.cpp library is not built in this APK." }
        check(loaded) { "Local model is not loaded." }

        val systemPrompt = PromptFormatter.buildSystemPrompt(memoryFacts, userMoodHint, skillInstructions, webContext)
        val prompt = PromptFormatter.format(
            template = activeTemplate,
            systemPrompt = systemPrompt,
            history = history,
            userText = userText
        )

        val tokenBudget = if (userText.trim().length <= 14) 48 else 80
        val rawBytes = nativeGenerateBytes(prompt.toByteArray(Charsets.UTF_8), tokenBudget)
            ?: throw IllegalStateException("ERROR: native generator returned null.")
        val result = String(rawBytes, Charsets.UTF_8)
        if (result.startsWith("ERROR:")) throw IllegalStateException(result)
        return result.trim()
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
        val nativeLibLoaded: Boolean = if (BuildConfig.HAS_NATIVE_LLAMA) {
            try {
                System.loadLibrary("jarvis_llama")
                true
            } catch (_: UnsatisfiedLinkError) {
                false
            }
        } else {
            false
        }
    }
}
