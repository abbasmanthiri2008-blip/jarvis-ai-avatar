package com.kvt.jarvis.ai

import com.kvt.jarvis.avatar.AvatarExpression

/**
 * Stable interface for local/cloud AI model adapters.
 * Preserved from v0.1 and upgraded to carry optional context-driven emotion tags.
 */
interface AiEngine {
    val isNativeRuntimeAvailable: Boolean
    val isModelLoaded: Boolean
    suspend fun load(modelPath: String, contextSize: Int = 2048, threads: Int = 4): Result<Unit>
    suspend fun reply(
        prompt: String,
        conversation: List<Pair<String, String>>,
        memoryFacts: List<String> = emptyList(),
        userMoodHint: String? = null
    ): Result<AiReply>
    fun unload()
}

data class AiReply(
    val displayText: String,
    val emotion: AvatarExpression,
    val rawText: String
)
