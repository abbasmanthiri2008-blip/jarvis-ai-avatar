package com.kvt.jarvis.ai

import com.kvt.jarvis.BuildConfig
import com.kvt.jarvis.avatar.EmotionContextAnalyzer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Preserved v0.2 JNI bridge to the official llama.cpp C API for Gemma 2 2B IT Q4_K_M.
 *
 * Safely checks whether `libjarvis_llama.so` was compiled (when `app/src/main/cpp/llama.cpp`
 * is present at build time) so the APK never crashes with UnsatisfiedLinkError on launch.
 */
class LlamaEngine : AiEngine {

    private external fun nativeLoad(path: String, contextSize: Int, threads: Int): Boolean
    private external fun nativeGenerate(prompt: String, maxTokens: Int): String
    private external fun nativeUnload()

    @Volatile private var loaded = false

    override val isNativeRuntimeAvailable: Boolean
        get() = nativeLibLoaded

    override val isModelLoaded: Boolean
        get() = loaded

    override suspend fun load(modelPath: String, contextSize: Int, threads: Int): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (!nativeLibLoaded) {
                return@withContext Result.failure(
                    IllegalStateException(
                        "Native llama.cpp library not compiled into this APK build. " +
                            "Clone ggml-org/llama.cpp into app/src/main/cpp/llama.cpp and rebuild with NDK/CMake."
                    )
                )
            }
            val ok = try {
                loadModel(modelPath, contextSize, threads)
            } catch (e: Throwable) {
                return@withContext Result.failure(e)
            }
            if (ok) Result.success(Unit)
            else Result.failure(IllegalStateException("llama.cpp could not load GGUF model at $modelPath"))
        }

    override suspend fun reply(
        prompt: String,
        conversation: List<Pair<String, String>>,
        memoryFacts: List<String>,
        userMoodHint: String?
    ): Result<AiReply> = withContext(Dispatchers.IO) {
        if (!loaded) {
            return@withContext Result.failure(
                IllegalStateException("Gemma 2 model is not loaded.")
            )
        }
        try {
            val raw = generate(prompt, conversation, memoryFacts, userMoodHint)
            val emotion = EmotionContextAnalyzer.analyzeResponse(raw)
            val clean = EmotionContextAnalyzer.stripEmotionTag(raw)
            Result.success(AiReply(displayText = clean, emotion = emotion, rawText = raw))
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

    @Synchronized
    fun generate(
        userText: String,
        history: List<Pair<String, String>>,
        memoryFacts: List<String> = emptyList(),
        userMoodHint: String? = null
    ): String {
        check(nativeLibLoaded) { "Native llama.cpp library is not built in this APK." }
        check(loaded) { "Gemma model is not loaded." }

        // Gemma 2 IT prompt format: behavior instructions go in the first user turn.
        // Instruct Gemma to emit a single [EMOTION:...] prefix so the avatar reacts naturally.
        val systemInstructions = buildString {
            append(
                "நீ JARVIS என்ற தமிழ் தனிப்பட்ட உதவியாளர். " +
                    "முதன்மையாக தெளிவான இயல்பான தமிழில் பதில் சொல். " +
                    "தேவையானால் ஆங்கில technical terms பயன்படுத்தலாம். " +
                    "செய்யாத செயல்களைச் செய்ததாகச் சொல்லாதே. " +
                    "பாதுகாப்பு அல்லது அனுமதி தேவைப்படும் செயலுக்கு முன் கேள். " +
                    "உன் ஒவ்வொரு பதிலின் தொடக்கத்திலும் சூழலுக்கு ஏற்ப " +
                    "[EMOTION:NEUTRAL], [EMOTION:HAPPY], [EMOTION:LAUGHING], " +
                    "[EMOTION:SAD], [EMOTION:ANGRY], [EMOTION:SURPRISED], அல்லது [EMOTION:THINKING] " +
                    "என்ற ஒரே ஒரு tag மட்டும் சேர்."
            )
            if (memoryFacts.isNotEmpty()) {
                append("\nநினைவக குறிப்புகள்:\n")
                memoryFacts.takeLast(5).forEach { append("- ").append(it).append("\n") }
            }
            if (!userMoodHint.isNullOrBlank()) {
                append("\nபயனர் தற்போதைய முகபாவனை: ").append(userMoodHint)
            }
        }

        val prompt = buildString {
            append("<bos><start_of_turn>user\n")
            append(systemInstructions)
            append("<end_of_turn>\n")

            history.takeLast(4).forEach { (user, assistant) ->
                append("<start_of_turn>user\n")
                append(user)
                append("<end_of_turn>\n")
                append("<start_of_turn>model\n")
                append(assistant)
                append("<end_of_turn>\n")
            }

            append("<start_of_turn>user\n")
            append(userText)
            append("<end_of_turn>\n")
            append("<start_of_turn>model\n")
        }

        val result = nativeGenerate(prompt, 256)
        if (result.startsWith("ERROR:")) throw IllegalStateException(result)
        return result.trim()
    }

    @Synchronized
    override fun unload() {
        if (loaded && nativeLibLoaded) {
            try { nativeUnload() } catch (_: Throwable) {}
        }
        loaded = false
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
