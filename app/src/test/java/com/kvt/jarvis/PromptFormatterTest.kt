package com.kvt.jarvis

import com.kvt.jarvis.ai.PromptFormatter
import com.kvt.jarvis.ai.PromptTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptFormatterTest {

    @Test
    fun `formats gemma chatml llama3 and phi3 templates cleanly`() {
        val sys = "Speak Tamil"
        val hist = listOf("Hi" to "வணக்கம்")

        val gemma = PromptFormatter.format(PromptTemplate.GEMMA, sys, hist, "எப்படி இருக்கீங்க?")
        assertTrue(gemma.startsWith("<bos><start_of_turn>user"))
        assertTrue(gemma.endsWith("<start_of_turn>model\n"))

        val qwen = PromptFormatter.format(PromptTemplate.CHATML, sys, hist, "எப்படி?")
        assertTrue(qwen.contains("<|im_start|>system"))
        assertTrue(qwen.endsWith("<|im_start|>assistant\n"))

        val llama = PromptFormatter.format(PromptTemplate.LLAMA3, sys, hist, "How?")
        assertTrue(llama.contains("<|start_header_id|>system<|end_header_id|>"))
        assertTrue(llama.endsWith("<|start_header_id|>assistant<|end_header_id|>\n\n"))

        val phi = PromptFormatter.format(PromptTemplate.PHI3, sys, hist, "2+2?")
        assertTrue(phi.contains("<|system|>"))
        assertTrue(phi.endsWith("<|assistant|>\n"))
    }

    @Test
    fun `cleans trailing stop tokens from local model outputs`() {
        assertEquals("[EMOTION:HAPPY] வணக்கம்!", PromptFormatter.cleanOutput("[EMOTION:HAPPY] வணக்கம்!<end_of_turn>\nExtra"))
        assertEquals("சரி", PromptFormatter.cleanOutput("சரி<|im_end|>"))
        assertEquals("Hello", PromptFormatter.cleanOutput("Hello<|eot_id|>"))
    }

    @Test
    fun `local system prompt stays compact for mobile batching and speed`() {
        val sys = PromptFormatter.buildSystemPrompt(emptyList(), null)
        assertTrue("Expected compact prompt < 260 chars, got ${sys.length}", sys.length < 260)
        assertTrue(sys.contains("JARVIS"))
        assertTrue(sys.contains("sir"))
        assertTrue(sys.contains("Tamil"))
    }
}
