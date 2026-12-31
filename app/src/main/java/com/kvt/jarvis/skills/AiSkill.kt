package com.kvt.jarvis.skills

enum class SkillCategory(val label: String) {
    VOICE("Voice & Tamil"),
    PRODUCTIVITY("Productivity"),
    TECH("Coding & Tech"),
    ASSISTANT("Agent Actions"),
    CUSTOM("Custom")
}

data class AiSkill(
    val id: String,
    val name: String,
    val tamilName: String,
    val category: SkillCategory,
    val description: String,
    val systemInstruction: String,
    val quickPrompt: String = "",
    val enabled: Boolean = false,
    val isBuiltIn: Boolean = true,
    val linkedActionId: String? = null
)

object BuiltInSkillPack {

    val ALL: List<AiSkill> = listOf(
        AiSkill(
            id = "voice_concise",
            name = "Voice Concise Mode",
            tamilName = "சுருக்கக் குரல் பதில்",
            category = SkillCategory.VOICE,
            description = "Keeps answers short (1–3 natural spoken sentences) for smooth LiveKit voice & avatar lip-sync.",
            systemInstruction = "Respond concisely in 1 to 3 natural spoken sentences suitable for real-time Tamil voice playback.",
            quickPrompt = "இன்று என் திட்டத்தை சுருக்கமாகக் கூறு.",
            enabled = true
        ),
        AiSkill(
            id = "tamil_translator",
            name = "Tamil Translator & Tutor",
            tamilName = "தமிழ் மொழிபெயர்ப்பு",
            category = SkillCategory.VOICE,
            description = "Instant natural Tamil ↔ English translation, grammar polish, and clear pronunciation tips.",
            systemInstruction = "When asked to translate or teach language, provide natural spoken Tamil alongside clear English explanation.",
            quickPrompt = "Translate to natural spoken Tamil: 'Let's start our meeting in 10 minutes.'",
            enabled = true
        ),
        AiSkill(
            id = "coding_helper",
            name = "Coding & Debug Assistant",
            tamilName = "நிரலாக்க உதவியாளர்",
            category = SkillCategory.TECH,
            description = "Kotlin, Android, Python, SQL debugging, refactoring, and clean minimal code fixes.",
            systemInstruction = "For coding questions, give minimal, clean, bug-free code with brief explanations of the fix.",
            quickPrompt = "Kotlin coroutine-ல் Network call பாதுகாப்பாக செய்வது எப்படி?",
            enabled = false
        ),
        AiSkill(
            id = "daily_planner",
            name = "Daily Planner & Timer",
            tamilName = "தினசரி திட்டமிடல்",
            category = SkillCategory.PRODUCTIVITY,
            description = "Organizes tasks into focused time blocks and links directly to the safe 5-minute focus timer.",
            systemInstruction = "Break user goals into practical short time-blocked steps and prioritize the most important task first.",
            quickPrompt = "என் இன்றைய வேலைகளுக்கு ஒரு 2 மணி நேர focus plan போடு.",
            enabled = false,
            linkedActionId = "timer_5m"
        ),
        AiSkill(
            id = "summarizer",
            name = "Research & Summarizer",
            tamilName = "சுருக்கக் குறிப்பு",
            category = SkillCategory.PRODUCTIVITY,
            description = "Converts long articles or notes into crisp bullet summaries, key takeaways, and action items.",
            systemInstruction = "Summarize text using 3 to 5 clear bullet points plus one actionable next step.",
            quickPrompt = "இந்தக் கருத்தின் 3 முக்கிய புள்ளிகளை மட்டும் சுருக்கமாகச் சொல்: ",
            enabled = false
        ),
        AiSkill(
            id = "memory_keeper",
            name = "Memory Keeper",
            tamilName = "நினைவகக் காவலர்",
            category = SkillCategory.ASSISTANT,
            description = "Helps structure preferences, names, reminders, and study facts for your local SQLite memory.",
            systemInstruction = "When the user mentions a personal preference or important fact, explicitly acknowledge it so they can save it to local memory.",
            quickPrompt = "நான் நினைவில் வைத்திருக்க வேண்டிய முக்கிய குறிப்பு: ",
            enabled = false
        ),
        AiSkill(
            id = "phone_assistant",
            name = "Safe Phone Automation",
            tamilName = "பாதுகாப்பான போன் உதவி",
            category = SkillCategory.ASSISTANT,
            description = "Guides safe Android actions (timer, flashlight, Wi-Fi/TTS settings, dialer draft) with explicit confirmation.",
            systemInstruction = "For phone actions, remind the user that JARVIS only executes actions after explicit confirmation and never touches banking or silent calls.",
            quickPrompt = "என் போன் TTS Tamil voice அமைப்புகளைத் திறக்க வழிகாட்டு.",
            enabled = false,
            linkedActionId = "open_tts"
        ),
        AiSkill(
            id = "wellness_coach",
            name = "Fitness & Study Coach",
            tamilName = "உடற்பயிற்சி & படிப்பு",
            category = SkillCategory.PRODUCTIVITY,
            description = "Simple hydration cues, stretch breaks, Pomodoro study pacing, and encouraging Tamil motivation.",
            systemInstruction = "Offer supportive, practical wellness, hydration, and Pomodoro study tips without giving medical diagnoses.",
            quickPrompt = "படிக்கும்போது சோர்வின்றி இருக்க ஒரு 5 நிமிட break idea சொல்.",
            enabled = false
        )
    )
}
