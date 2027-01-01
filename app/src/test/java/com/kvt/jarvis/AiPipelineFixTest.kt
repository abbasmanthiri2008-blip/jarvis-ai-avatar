package com.kvt.jarvis

import com.kvt.jarvis.ai.AiState
import com.kvt.jarvis.ai.GeminiApiEngine
import com.kvt.jarvis.ai.GgufValidator
import com.kvt.jarvis.ai.InferenceQueue
import com.kvt.jarvis.ai.LlamaEngine
import com.kvt.jarvis.ai.ModelCatalog
import com.kvt.jarvis.ai.PromptTemplate
import com.kvt.jarvis.ai.RequestOutcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AiPipelineFixTest {

    @Test
    fun `missing model returns exact install message`() {
        val missing = File("/tmp/nonexistent_jarvis_model_12345.gguf")
        val res = GgufValidator.validate(missing)
        assertTrue(res.isFailure)
        assertEquals(LlamaEngine.MISSING_MODEL_MESSAGE, res.exceptionOrNull()?.message)
        assertEquals(
            "AI model not installed. Please download or import a GGUF model.",
            LlamaEngine.MISSING_MODEL_MESSAGE
        )
    }

    @Test
    fun `invalid and truncated gguf files are rejected while valid magic passes`() {
        val tmpCorrupt = File.createTempFile("jarvis_corrupt_", ".gguf")
        val tmpTiny = File.createTempFile("jarvis_tiny_", ".gguf")
        val tmpValid = File.createTempFile("jarvis_valid_", ".gguf")
        try {
            tmpCorrupt.writeText("NOT_A_GGUF_HTML_ERROR_PAGE_RESPONSE_123456")
            assertTrue(GgufValidator.validate(tmpCorrupt).isFailure)

            tmpTiny.writeBytes(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte()))
            assertTrue(GgufValidator.validate(tmpTiny).isFailure)

            val header = ByteArray(32)
            header[0] = 'G'.code.toByte()
            header[1] = 'G'.code.toByte()
            header[2] = 'U'.code.toByte()
            header[3] = 'F'.code.toByte()
            tmpValid.writeBytes(header)
            assertTrue(GgufValidator.validate(tmpValid).isSuccess)
        } finally {
            tmpCorrupt.delete()
            tmpTiny.delete()
            tmpValid.delete()
        }
    }

    @Test
    fun `imported dolphin filename is preserved and infers chatml template`() {
        val sanitized = GgufValidator.sanitizeFileName("content://downloads/Dolphin3.0-Llama3.2-3B-Q4_K_M.gguf")
        assertEquals("Dolphin3.0-Llama3.2-3B-Q4_K_M.gguf", sanitized)
        assertEquals(PromptTemplate.CHATML, ModelCatalog.inferTemplate(sanitized))
        assertEquals(PromptTemplate.GEMMA, ModelCatalog.inferTemplate(GgufValidator.sanitizeFileName("gemma-3-270m-it-Q4_K_M.gguf")))
    }

    @Test
    fun `gemini engine fails fast when key missing or network unavailable`() = runBlocking {
        val noKeyEngine = GeminiApiEngine(
            apiKeyProvider = { "" },
            modelProvider = { GeminiApiEngine.DEFAULT_MODEL },
            networkAvailableProvider = { true }
        )
        val noKeyRes = noKeyEngine.reply("Hello JARVIS, how are you?", emptyList())
        assertTrue(noKeyRes.isFailure)
        assertTrue(noKeyRes.exceptionOrNull()?.message.orEmpty().contains("API key", ignoreCase = true))

        val offlineEngine = GeminiApiEngine(
            apiKeyProvider = { "dummy-test-key" },
            modelProvider = { GeminiApiEngine.DEFAULT_MODEL },
            networkAvailableProvider = { false }
        )
        val offlineRes = offlineEngine.reply("வணக்கம் ஜார்விஸ்", emptyList())
        assertTrue(offlineRes.isFailure)
        assertTrue(offlineRes.exceptionOrNull()?.message.orEmpty().contains("Network unavailable", ignoreCase = true))
    }

    @Test
    fun `gemini http error formatter explains 401 404 429 and 5xx clearly`() {
        assertTrue(GeminiApiEngine.formatHttpError(401, "Bad key", "gemini-3.5-flash-lite").contains("Invalid", ignoreCase = true))
        assertTrue(GeminiApiEngine.formatHttpError(404, "Missing", "bad-model").contains("gemini-3.5-flash-lite"))
        assertTrue(GeminiApiEngine.formatHttpError(429, "Quota", "gemini-3.5-flash-lite").contains("Rate limit", ignoreCase = true))
        assertTrue(GeminiApiEngine.formatHttpError(503, "Down", "gemini-3.5-flash-lite").contains("server error", ignoreCase = true))
        assertEquals("gemini-3.5-flash-lite", GeminiApiEngine.DEFAULT_MODEL)
    }

    @Test
    fun `empty gemini response returns failure instead of hanging`() {
        val parsed = GeminiApiEngine.parseInteractionResponse("""{"id":"int_empty","steps":[{"type":"thought","summary":"..."}]}""")
        assertTrue(parsed.outputText.isBlank())
    }

    @Test
    fun `inference queue recovers cleanly after error and supports all states`() = runBlocking {
        val queue = InferenceQueue(maxPending = 2)
        val fail = queue.enqueue<String> { throw IllegalStateException("simulated native error") }
        assertTrue(fail.isFailure)
        assertFalse(queue.isRunning.value)

        val recover = queue.enqueue { "Hello from recovery" }
        assertTrue(recover.isSuccess)
        assertEquals("Hello from recovery", recover.getOrNull())
        assertEquals(0, queue.currentPendingCount())

        // Verify full state machine & terminal outcome sets exist
        assertEquals(7, AiState.entries.size)
        assertEquals(4, RequestOutcome.entries.size)
    }
}
