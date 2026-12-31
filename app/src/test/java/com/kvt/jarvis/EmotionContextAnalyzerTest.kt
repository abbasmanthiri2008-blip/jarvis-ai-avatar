package com.kvt.jarvis

import com.kvt.jarvis.avatar.AvatarExpression
import com.kvt.jarvis.avatar.EmotionContextAnalyzer
import com.kvt.jarvis.avatar.UserVisualContext
import org.junit.Assert.assertEquals
import org.junit.Test

class EmotionContextAnalyzerTest {

    @Test
    fun `explicit gemma emotion tag wins and strips cleanly`() {
        val raw = "[EMOTION:LAUGHING] ஹாஹா! அது சூப்பர்!"
        assertEquals(AvatarExpression.LAUGHING, EmotionContextAnalyzer.extractEmotionTag(raw))
        assertEquals(AvatarExpression.LAUGHING, EmotionContextAnalyzer.analyzeResponse(raw))
        assertEquals("ஹாஹா! அது சூப்பர்!", EmotionContextAnalyzer.stripEmotionTag(raw))
    }

    @Test
    fun `tamil keywords map to expected emotional states`() {
        assertEquals(AvatarExpression.HAPPY, EmotionContextAnalyzer.analyzeResponse("வணக்கம்! மகிழ்ச்சியாக உதவுகிறேன்"))
        assertEquals(AvatarExpression.SAD, EmotionContextAnalyzer.analyzeResponse("மன்னிக்கவும், அந்த கோப்பை திறக்க முடியவில்லை"))
        assertEquals(AvatarExpression.ANGRY, EmotionContextAnalyzer.analyzeResponse("எச்சரிக்கை! அனுமதி இல்லை"))
        assertEquals(AvatarExpression.SURPRISED, EmotionContextAnalyzer.analyzeResponse("வாவ்! இது அற்புதம்!"))
        assertEquals(AvatarExpression.THINKING, EmotionContextAnalyzer.analyzeResponse("சற்று யோசிக்கிறேன்"))
    }

    @Test
    fun `user camera smile cue drives warm happy reaction on neutral text`() {
        val smilingUser = UserVisualContext(faceDetected = true, smileScore = 0.8f)
        assertEquals(
            AvatarExpression.HAPPY,
            EmotionContextAnalyzer.analyzeResponse("சரி", smilingUser)
        )
    }
}
