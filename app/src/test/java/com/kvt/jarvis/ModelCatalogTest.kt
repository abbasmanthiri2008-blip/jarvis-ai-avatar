package com.kvt.jarvis

import com.kvt.jarvis.ai.ModelCatalog
import com.kvt.jarvis.ai.PromptTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCatalogTest {

    @Test
    fun `catalog includes gemma and diverse free models with valid https huggingface urls`() {
        val models = ModelCatalog.ALL_FREE_MODELS
        assertTrue("Expected at least 8 free models", models.size >= 8)
        assertTrue(models.any { it.id == "gemma-3-1b-it" })
        assertTrue(models.any { it.id == "gemma-2-2b-it" })
        assertTrue(models.any { it.id == "qwen-2.5-1.5b-instruct" })
        assertTrue(models.any { it.id == "llama-3.2-1b-instruct" })
        assertTrue(models.any { it.id == "dolphin-3.0-llama-3.2-3b" && it.template == PromptTemplate.CHATML })
        assertTrue(models.all { it.downloadUrl.startsWith("https://huggingface.co/") && it.downloadUrl.endsWith(".gguf") })
        assertTrue(models.all { it.sizeBytes > 100_000_000L })
    }

    @Test
    fun `template inference matches model family names`() {
        assertEquals(PromptTemplate.GEMMA, ModelCatalog.inferTemplate("gemma-3-1b-it-Q4_K_M.gguf"))
        assertEquals(PromptTemplate.CHATML, ModelCatalog.inferTemplate("Qwen2.5-1.5B-Instruct-Q4_K_M.gguf"))
        assertEquals(PromptTemplate.QWEN3, ModelCatalog.inferTemplate("Qwen3-0.6B-Q4_K_M.gguf"))
        assertEquals(PromptTemplate.CHATML, ModelCatalog.inferTemplate("Dolphin3.0-Llama3.2-3B-Q4_K_M.gguf"))
        assertEquals(PromptTemplate.CHATML_SOT, ModelCatalog.inferTemplate("LiquidAI_LFM2.5-1.2B-Instruct-Q4_K_M.gguf"))
        assertEquals(PromptTemplate.DEEPSEEK, ModelCatalog.inferTemplate("DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf"))
        assertEquals(PromptTemplate.LLAMA3, ModelCatalog.inferTemplate("Llama-3.2-3B-Instruct-Q4_K_M.gguf"))
        assertEquals(PromptTemplate.PHI3, ModelCatalog.inferTemplate("Phi-3.5-mini-instruct-Q4_K_M.gguf"))
        assertEquals(PromptTemplate.TINYLLAMA, ModelCatalog.inferTemplate("tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf"))
        assertEquals(PromptTemplate.DEFAULT_TEMPLATE, ModelCatalog.inferTemplate("custom-unknown-model.gguf"))
    }

    @Test
    fun `single model mode enables only dolphin 3_0 qwen 2_5 1_5b without removing catalog entries`() {
        assertEquals(25, ModelCatalog.ALL_FREE_MODELS.size)
        val enabled = ModelCatalog.ALL_FREE_MODELS.filter { ModelCatalog.isEnabledInCurrentStage(it) }
        assertEquals(1, enabled.size)
        assertEquals("dolphin-3.0-qwen-2.5-1.5b", enabled.first().id)
        assertEquals(PromptTemplate.CHATML, enabled.first().template)
        assertTrue(ModelCatalog.isAllowedFileName("Dolphin3.0-Qwen2.5-1.5B-Q4_K_M.gguf"))
        assertTrue(!ModelCatalog.isAllowedFileName("gemma-3-1b-it-Q4_K_M.gguf"))
    }
}
