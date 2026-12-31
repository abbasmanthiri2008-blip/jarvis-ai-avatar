package com.kvt.jarvis.avatar

/**
 * Determines JARVIS's facial expression from:
 * 1. Explicit Gemma 2 structured tag `[EMOTION:HAPPY]` (highest priority)
 * 2. Tamil + English semantic & punctuation analysis
 * 3. Optional live user front-camera expression reaction
 */
object EmotionContextAnalyzer {

    private val emotionTagRegex = Regex("""\[EMOTION\s*:\s*([A-Z_]+)\s*]""", RegexOption.IGNORE_CASE)

    fun extractEmotionTag(text: String): AvatarExpression? {
        val match = emotionTagRegex.find(text) ?: return null
        return when (match.groupValues[1].uppercase()) {
            "HAPPY", "SMILE", "JOY", "WARM" -> AvatarExpression.HAPPY
            "LAUGH", "LAUGHING", "FUNNY" -> AvatarExpression.LAUGHING
            "SAD", "SORRY", "EMPATHY" -> AvatarExpression.SAD
            "ANGRY", "WARN", "WARNING", "STERN" -> AvatarExpression.ANGRY
            "SURPRISED", "WOW", "SHOCK" -> AvatarExpression.SURPRISED
            "THINKING", "ANALYZING", "CURIOUS" -> AvatarExpression.THINKING
            "NEUTRAL", "CALM" -> AvatarExpression.NEUTRAL
            else -> null
        }
    }

    fun stripEmotionTag(text: String): String =
        text.replace(emotionTagRegex, "").trim()

    fun analyzeResponse(
        text: String,
        userContext: UserVisualContext? = null
    ): AvatarExpression {
        extractEmotionTag(text)?.let { return it }

        val clean = text.lowercase()
        val laughingSignals = listOf("haha", "hehe", "lol", "ஹாஹா", "சிரி", "நகைச்சுவை", "😂", "🤣")
        if (laughingSignals.any { clean.contains(it) }) return AvatarExpression.LAUGHING

        val sadSignals = listOf(
            "sorry", "unfortunately", "cannot", "sad", "miss", "error", "failed",
            "மன்னிக்கவும்", "வருத்தம்", "வருந்துகிறேன்", "முடியாது", "பிழை", "சோகம்", "கஷ்டம்", "😢", "😔"
        )
        if (sadSignals.any { clean.contains(it) }) return AvatarExpression.SAD

        val angrySignals = listOf(
            "warning", "danger", "stop!", "never do", "blocked", "unauthorized",
            "எச்சரிக்கை", "ஆபத்து", "கோபம்", "தடை", "அனுமதி இல்லை", "⚠"
        )
        if (angrySignals.any { clean.contains(it) }) return AvatarExpression.ANGRY

        val surprisedSignals = listOf(
            "wow", "amazing", "incredible", "unexpected", "oh!", "really?",
            "ஆச்சரியம்", "வாவ்", "அற்புதம்", "நம்பமுடியவில்லை", "அடடா", "😮", "😲"
        )
        if (surprisedSignals.any { clean.contains(it) } || clean.count { it == '!' } >= 2) {
            return AvatarExpression.SURPRISED
        }

        val thinkingSignals = listOf(
            "let me check", "thinking", "analyzing", "maybe", "depends", "consider", "however",
            "யோசிக்கிறேன்", "பார்க்கலாம்", "சிந்தி", "ஆராய்", "ஒருவேளை", "கணக்கிடுகிறேன்", "🤔"
        )
        if (thinkingSignals.any { clean.contains(it) } || (clean.contains("?") && clean.length > 40)) {
            return AvatarExpression.THINKING
        }

        val happySignals = listOf(
            "hello", "hi", "welcome", "great", "good morning", "good evening", "happy", "glad",
            "thank", "done", "ready", "success", "love",
            "வணக்கம்", "நல்லது", "மகிழ்ச்சி", "நன்றி", "சிறப்பு", "சரி", "தயார்", "உதவ", "வாழ்த்து", "😊", "😄"
        )
        if (happySignals.any { clean.contains(it) }) return AvatarExpression.HAPPY

        // Subtle empathetic reaction to user's live camera expression when no strong text cue exists
        if (userContext != null && userContext.faceDetected) {
            if (userContext.smileScore > 0.55f) return AvatarExpression.HAPPY
            if (userContext.surpriseScore > 0.60f) return AvatarExpression.SURPRISED
            if (userContext.frownScore > 0.55f) return AvatarExpression.THINKING
        }

        return AvatarExpression.NEUTRAL
    }
}
