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

        val ds = PromptFormatter.format(PromptTemplate.DEEPSEEK, sys, hist, "2+2?")
        assertTrue(ds.startsWith("<｜begin▁of▁sentence｜>"))
        assertTrue(ds.endsWith("<｜User｜>2+2?<｜Assistant｜><think>\n\n</think>\n\n"))

        val lfm = PromptFormatter.format(PromptTemplate.CHATML_SOT, sys, hist, "Hi")
        assertTrue(lfm.startsWith("<|startoftext|><|im_start|>system"))

        val q3 = PromptFormatter.format(PromptTemplate.QWEN3, sys, hist, "Hi")
        assertTrue(q3.endsWith("<|im_start|>assistant\n<think>\n\n</think>\n\n"))

        val def = PromptFormatter.format(PromptTemplate.DEFAULT_TEMPLATE, sys, hist, "Hi")
        assertTrue(def.endsWith("User: Hi\nAssistant: "))
    }

    @Test
    fun `cleans trailing stop tokens think blocks emotion tags and role prefixes`() {
        assertEquals("வணக்கம்!", PromptFormatter.cleanOutput("[EMOTION:HAPPY] வணக்கம்!<end_of_turn>\nExtra"))
        assertEquals("சரி", PromptFormatter.cleanOutput("Assistant: சரி<|im_end|>"))
        assertEquals("Hello", PromptFormatter.cleanOutput("<think>internal reasoning</think>Hello<|eot_id|>"))
        assertEquals("", PromptFormatter.cleanOutput("<think>cut off mid thought"))
        assertEquals("Hi there!", PromptFormatter.cleanOutput("JARVIS: [EMOTION:NEUTRAL] Hi there!<|end_of_text|>"))
        assertEquals("4", PromptFormatter.cleanOutput("4<｜end▁of▁sentence｜>"))
    }

    @Test
    fun `local system prompt stays ultra compact and matches user language`() {
        val en = PromptFormatter.buildSystemPrompt(emptyList(), null, userText = "Hello JARVIS")
        val ta = PromptFormatter.buildSystemPrompt(emptyList(), null, userText = "வணக்கம் சார்")
        assertTrue("Expected compact EN prompt < 150 chars, got ${en.length}", en.length < 150)
        assertTrue("Expected compact TA prompt < 150 chars, got ${ta.length}", ta.length < 150)
        assertTrue(en.contains("JARVIS"))
        if (com.kvt.jarvis.ai.ModelCatalog.SINGLE_MODEL_ONLY_MODE) {
            assertEquals(PromptFormatter.FIXED_SINGLE_MODEL_SYSTEM_PROMPT, en)
            assertEquals(PromptFormatter.FIXED_SINGLE_MODEL_SYSTEM_PROMPT, ta)
        } else {
            assertTrue(ta.contains("Tamil"))
        }
        assertTrue(!en.contains("[EMOTION:"))
    }
}
