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
    fun `google search tool detects queries and parses custom search json and news rss`() {
        assertTrue(WebSearchTool.shouldSearch("இன்று சென்னை வானிலை என்ன?"))
        assertTrue(WebSearchTool.shouldSearch("/google latest android release"))
        assertTrue(WebSearchTool.shouldSearch("/web chennai news"))
        assertFalse(WebSearchTool.shouldSearch("வணக்கம் நண்பா"))
        assertEquals("latest android release", WebSearchTool.stripPrefix("/google latest android release"))

        val cseParsed = WebSearchTool.parseGoogleCustomSearchJson(
            """{"items":[{"title":"Chennai - Wikipedia","snippet":"Chennai is the capital city of Tamil Nadu.","link":"https://en.wikipedia.org/wiki/Chennai"}]}"""
        )
        assertEquals(1, cseParsed.size)
        assertEquals("Chennai - Wikipedia", cseParsed.first().title)
        assertTrue(WebSearchTool.formatSnippetsForPrompt(cseParsed).contains("Live Google search results"))

        val rssParsed = WebSearchTool.parseGoogleNewsRss(
            """<rss><channel><item><title>Rain likely in Chennai - DD News</title><link>https://news.google.com/rss/articles/abc</link><pubDate>Thu, 31 Dec 2026 10:00:00 GMT</pubDate><source url="https://ddnews.gov.in">DD News</source></item></channel></rss>"""
        )
        assertEquals(1, rssParsed.size)
        assertEquals("Rain likely in Chennai", rssParsed.first().title)
        assertTrue(rssParsed.first().snippet.contains("DD News"))
    }
}
