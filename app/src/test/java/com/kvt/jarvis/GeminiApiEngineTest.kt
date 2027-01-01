package com.kvt.jarvis

import com.kvt.jarvis.ai.GeminiApiEngine
import com.kvt.jarvis.avatar.AvatarExpression
import com.kvt.jarvis.avatar.EmotionContextAnalyzer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiApiEngineTest {

    @Test
    fun `interactions payload uses modern schema without deprecated sampling params`() {
        val json = GeminiApiEngine.buildInteractionRequest(
            model = GeminiApiEngine.DEFAULT_MODEL,
            prompt = "வணக்கம்!",
            systemInstruction = "Speak Tamil",
            previousInteractionId = "int_123",
            historyFallback = emptyList(),
            imageJpegBytes = null,
            maxOutputTokens = 256
        )
        val obj = JSONObject(json)
        assertEquals("gemini-3.5-flash-lite", obj.getString("model"))
        assertEquals("int_123", obj.getString("previous_interaction_id"))
        assertEquals("Speak Tamil", obj.getString("system_instruction"))
        assertEquals("வணக்கம்!", obj.getString("input"))
        val genCfg = obj.getJSONObject("generation_config")
        assertEquals(256, genCfg.getInt("max_output_tokens"))
        assertFalse("Must not emit deprecated temperature", genCfg.has("temperature"))
        assertFalse("Must not emit deprecated top_p", genCfg.has("top_p"))
        assertFalse("Must not emit deprecated top_k", genCfg.has("top_k"))
    }

    @Test
    fun `interactions payload encodes optional front-camera jpeg as image block`() {
        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
        val json = GeminiApiEngine.buildInteractionRequest(
            model = "gemini-3.5-flash-lite",
            prompt = "என் கையில் என்ன உள்ளது?",
            systemInstruction = "Tamil",
            previousInteractionId = null,
            historyFallback = emptyList(),
            imageJpegBytes = fakeJpeg
        )
        val obj = JSONObject(json)
        val arr = obj.getJSONArray("input")
        assertEquals(2, arr.length())
        assertEquals("image", arr.getJSONObject(0).getString("type"))
        assertEquals("image/jpeg", arr.getJSONObject(0).getString("mime_type"))
        assertTrue(arr.getJSONObject(0).getString("data").isNotBlank())
        assertEquals("text", arr.getJSONObject(1).getString("type"))
    }

    @Test
    fun `parses interactions steps schema and extracts emotion tag`() {
        val respJson = """
            {
              "id": "int_abc",
              "status": "completed",
              "steps": [
                {"type": "thought", "summary": "Thinking..."},
                {
                  "type": "model_output",
                  "content": [
                    {"type": "text", "text": "[EMOTION:HAPPY] வணக்கம்! உங்கள் முகத்தில் நல்ல புன்னகை உள்ளது."}
                  ]
                }
              ]
            }
        """.trimIndent()
        val parsed = GeminiApiEngine.parseInteractionResponse(respJson)
        assertEquals("int_abc", parsed.interactionId)
        assertEquals(AvatarExpression.HAPPY, EmotionContextAnalyzer.analyzeResponse(parsed.outputText))
        assertEquals("வணக்கம்! உங்கள் முகத்தில் நல்ல புன்னகை உள்ளது.", EmotionContextAnalyzer.stripEmotionTag(parsed.outputText))
    }
}
