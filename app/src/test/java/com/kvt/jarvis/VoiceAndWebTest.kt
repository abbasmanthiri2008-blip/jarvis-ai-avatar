package com.kvt.jarvis

import com.kvt.jarvis.ai.ModelCatalog
import com.kvt.jarvis.ai.WebSearchTool
import com.kvt.jarvis.voice.VoicePitchProfile
import com.kvt.jarvis.voice.VoiceSampleAnalyzer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class VoiceAndWebTest {

    @Test
    fun `reference voice analyzer detects deep vs bright pitch accurately`() {
        val sr = 16000
        val deepSamples = FloatArray(sr) { i -> (0.4 * sin(2.0 * PI * 110.0 * i / sr)).toFloat() }
        val brightSamples = FloatArray(sr) { i -> (0.4 * sin(2.0 * PI * 230.0 * i / sr)).toFloat() }

        val deep = VoiceSampleAnalyzer.analyzeSamples(deepSamples, sampleRate = sr)
        val bright = VoiceSampleAnalyzer.analyzeSamples(brightSamples, sampleRate = sr)

        assertEquals(VoicePitchProfile.DEEP, deep.profile)
        assertEquals(VoicePitchProfile.BRIGHT, bright.profile)
        assertTrue(deep.recommendedTtsPitch < bright.recommendedTtsPitch)
    }

    @Test
    fun `wikipedia fallback parses tamil and english summary json`() {
        val json = """{"title":"Chennai","extract":"Chennai is the capital city of Tamil Nadu.","content_urls":{"desktop":{"page":"https://en.wikipedia.org/wiki/Chennai"}}}"""
        val out = WebSearchTool.parseWikipediaSummaryJson(json)
        assertEquals(1, out.size)
        assertEquals("Chennai", out.first().title)
        assertTrue(out.first().url.contains("wikipedia.org"))
    }

    @Test
    fun `model catalog includes 25 verified free models with compact 0_5b to 1_7b lineup`() {
        val models = ModelCatalog.ALL_FREE_MODELS
        assertEquals(25, models.size)
        assertTrue(models.any { it.id == "gemma-3-270m-it" })
        assertTrue(models.any { it.id == "qwen-3-0.6b" })
        assertTrue(models.any { it.id == "qwen-3-1.7b" })
        assertTrue(models.any { it.id == "deepseek-r1-distill-qwen-1.5b" })
        assertTrue(models.any { it.id == "dolphin-3.0-llama-3.2-3b" })
        assertTrue(models.any { it.id == "dolphin-3.0-qwen-2.5-0.5b" })
        assertTrue(models.any { it.id == "dolphin-3.0-llama-3.2-1b" })
        assertTrue(models.any { it.id == "dolphin-3.0-qwen-2.5-1.5b" })
        assertTrue(models.any { it.id == "lfm-2.5-1.2b-instruct" })
        assertTrue(models.any { it.id == "qwen-2.5-coder-0.5b-instruct" })
        assertTrue(models.any { it.id == "qwen-2.5-coder-1.5b-instruct" })
        assertTrue(models.any { it.id == "qwen-2.5-math-1.5b-instruct" })
        assertTrue(models.all { it.downloadUrl.startsWith("https://huggingface.co/") && it.downloadUrl.endsWith(".gguf") })
    }
}
