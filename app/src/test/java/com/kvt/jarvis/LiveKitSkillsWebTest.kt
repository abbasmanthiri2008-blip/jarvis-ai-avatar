package com.kvt.jarvis

import com.kvt.jarvis.ai.WebSearchTool
import com.kvt.jarvis.skills.BuiltInSkillPack
import com.kvt.jarvis.skills.SkillPromptComposer
import com.kvt.jarvis.voice.LiveKitVoiceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveKitSkillsWebTest {

    @Test
    fun `livekit url validator enforces wss tls`() {
        assertTrue(LiveKitVoiceManager.validateServerUrl("ws://demo.livekit.cloud").isFailure)
        assertTrue(LiveKitVoiceManager.validateServerUrl("https://demo.livekit.cloud").isFailure)
        assertTrue(LiveKitVoiceManager.validateServerUrl("wss://demo.livekit.cloud/").isSuccess)
    }

    @Test
    fun `skill pack composes active instructions and round-trips custom skills`() {
        val skills = BuiltInSkillPack.ALL.map {
            if (it.id == "coding_helper") it.copy(enabled = true) else it
        }
        val prompt = SkillPromptComposer.composeInstructions(skills)
        assertTrue(prompt.contains("Voice Concise Mode"))
        assertTrue(prompt.contains("Coding & Debug Assistant"))

        val custom = BuiltInSkillPack.ALL.first().copy(
            id = "custom_1",
            name = "My Tamil Tutor",
            systemInstruction = "Use poetic Tamil",
            isBuiltIn = false,
            enabled = true
        )
        val json = SkillPromptComposer.serializeCustomSkills(listOf(custom))
        val restored = SkillPromptComposer.deserializeCustomSkills(json)
        assertEquals(1, restored.size)
        assertEquals("My Tamil Tutor", restored.first().name)
        assertEquals("Use poetic Tamil", restored.first().systemInstruction)
    }

    @Test
    fun `web search tool detects real-time queries and parses instant answer json`() {
        assertTrue(WebSearchTool.shouldSearch("இன்று சென்னை வானிலை என்ன?"))
        assertTrue(WebSearchTool.shouldSearch("/web latest android release"))
        assertFalse(WebSearchTool.shouldSearch("வணக்கம் நண்பா"))
        assertEquals("latest android release", WebSearchTool.stripPrefix("/web latest android release"))

        val parsed = WebSearchTool.parseInstantAnswerJson(
            """{"Heading":"Chennai","AbstractText":"Chennai is the capital of Tamil Nadu.","AbstractURL":"https://en.wikipedia.org/wiki/Chennai"}"""
        )
        assertEquals(1, parsed.size)
        assertEquals("Chennai", parsed.first().title)
        assertTrue(WebSearchTool.formatSnippetsForPrompt(parsed).contains("Live web search results"))
    }
}
