package com.kvt.jarvis.ai

/**
 * Formats multi-turn prompts and cleans special end-of-turn tokens accurately
 * for each open-weight model family supported in the Model Hub.
 */
object PromptFormatter {

    private val stopTokens = listOf(
        "<end_of_turn>",
        "<|im_end|>",
        "<|eot_id|>",
        "<|end_of_text|>",
        "<|end|>",
        "</s>",
        "<|endoftext|>",
        "<start_of_turn>",
        "<|im_start|>",
        "<|user|>",
        "<|assistant|>",
        "<|system|>",
        "<｜end▁of▁sentence｜>",
        "<｜User｜>",
        "<｜Assistant｜>"
    )

    private val closedThinkRegex = Regex("""<think>.*?</think>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val openThinkRegex = Regex("""<think>.*$""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val emotionTagRegex = Regex("""\[EMOTION\s*:\s*[^\]]*]""", RegexOption.IGNORE_CASE)
    private val partialEmotionRegex = Regex("""\[EMOTION[^\]]*$""", RegexOption.IGNORE_CASE)
    private val leadingRoleRegex = Regex("""^(?:JARVIS|Assistant|Model|AI)\s*:\s*""", RegexOption.IGNORE_CASE)

    fun isTamilScript(text: String): Boolean = text.any { it in '\u0B80'..'\u0BFF' }

    const val FIXED_SINGLE_MODEL_SYSTEM_PROMPT =
        "You are JARVIS, a helpful AI assistant. Reply clearly, accurately, and concisely in the user's language."

    fun buildSystemPrompt(
        memoryFacts: List<String>,
        userMoodHint: String?,
        skillInstructions: String = "",
        webContext: String = "",
        userText: String = ""
    ): String {
        if (ModelCatalog.SINGLE_MODEL_ONLY_MODE) {
            return FIXED_SINGLE_MODEL_SYSTEM_PROMPT
        }
        return buildString {
        if (isTamilScript(userText)) {
            append("You are JARVIS, a helpful AI assistant. Follow the user's instructions and reply clearly in natural Tamil.")
        } else {
            append("You are JARVIS, a helpful AI assistant. Follow the user's instructions and reply concisely in the user's language.")
        }
        if (skillInstructions.isNotBlank()) {
            append("\n").append(skillInstructions.trim().take(500))
        }
        if (memoryFacts.isNotEmpty()) {
            append("\nMemory:\n")
            memoryFacts.takeLast(4).forEach { append("- ").append(it.take(120)).append("\n") }
        }
        if (!userMoodHint.isNullOrBlank()) {
            append("\nUser mood: ").append(userMoodHint)
        }
        if (webContext.isNotBlank()) {
            append("\n").append(webContext.trim().take(700))
        }
        }
    }

    fun format(
        template: PromptTemplate,
        systemPrompt: String,
        history: List<Pair<String, String>>,
        userText: String
    ): String {
        val recent = history.takeLast(4)
        return when (template) {
            PromptTemplate.GEMMA -> buildString {
                // Gemma 2/3 IT folds instructions into the opening user turn
                append("<bos><start_of_turn>user\n")
                append(systemPrompt)
                append("\n\n")
                if (recent.isEmpty()) {
                    append(userText)
                    append("<end_of_turn>\n<start_of_turn>model\n")
                } else {
                    append(recent.first().first)
                    append("<end_of_turn>\n<start_of_turn>model\n")
                    append(recent.first().second)
                    append("<end_of_turn>\n")
                    recent.drop(1).forEach { (u, a) ->
                        append("<start_of_turn>user\n").append(u).append("<end_of_turn>\n")
                        append("<start_of_turn>model\n").append(a).append("<end_of_turn>\n")
                    }
                    append("<start_of_turn>user\n").append(userText).append("<end_of_turn>\n")
                    append("<start_of_turn>model\n")
                }
            }
            PromptTemplate.CHATML -> buildString {
                append("<|im_start|>system\n").append(systemPrompt).append("<|im_end|>\n")
                recent.forEach { (u, a) ->
                    append("<|im_start|>user\n").append(u).append("<|im_end|>\n")
                    append("<|im_start|>assistant\n").append(a).append("<|im_end|>\n")
                }
                append("<|im_start|>user\n").append(userText).append("<|im_end|>\n")
                append("<|im_start|>assistant\n")
            }
            PromptTemplate.QWEN3 -> buildString {
                append("<|im_start|>system\n").append(systemPrompt).append("<|im_end|>\n")
                recent.forEach { (u, a) ->
                    append("<|im_start|>user\n").append(u).append("<|im_end|>\n")
                    append("<|im_start|>assistant\n").append(a).append("<|im_end|>\n")
                }
                append("<|im_start|>user\n").append(userText).append("<|im_end|>\n")
                // Official Qwen 3 no-think prefill: prevents hidden <think> blocks from exhausting mobile token budgets
                append("<|im_start|>assistant\n<think>\n\n</think>\n\n")
            }
            PromptTemplate.CHATML_SOT -> buildString {
                append("<|startoftext|><|im_start|>system\n").append(systemPrompt).append("<|im_end|>\n")
                recent.forEach { (u, a) ->
                    append("<|im_start|>user\n").append(u).append("<|im_end|>\n")
                    append("<|im_start|>assistant\n").append(a).append("<|im_end|>\n")
                }
                append("<|im_start|>user\n").append(userText).append("<|im_end|>\n")
                append("<|im_start|>assistant\n")
            }
            PromptTemplate.LLAMA3 -> buildString {
                append("<|begin_of_text|><|start_header_id|>system<|end_header_id|>\n\n")
                append(systemPrompt).append("<|eot_id|>")
                recent.forEach { (u, a) ->
                    append("<|start_header_id|>user<|end_header_id|>\n\n").append(u).append("<|eot_id|>")
                    append("<|start_header_id|>assistant<|end_header_id|>\n\n").append(a).append("<|eot_id|>")
                }
                append("<|start_header_id|>user<|end_header_id|>\n\n").append(userText).append("<|eot_id|>")
                append("<|start_header_id|>assistant<|end_header_id|>\n\n")
            }
            PromptTemplate.PHI3 -> buildString {
                append("<|system|>\n").append(systemPrompt).append("<|end|>\n")
                recent.forEach { (u, a) ->
                    append("<|user|>\n").append(u).append("<|end|>\n")
                    append("<|assistant|>\n").append(a).append("<|end|>\n")
                }
                append("<|user|>\n").append(userText).append("<|end|>\n")
                append("<|assistant|>\n")
            }
            PromptTemplate.TINYLLAMA -> buildString {
                append("<|system|>\n").append(systemPrompt).append("</s>\n")
                recent.forEach { (u, a) ->
                    append("<|user|>\n").append(u).append("</s>\n")
                    append("<|assistant|>\n").append(a).append("</s>\n")
                }
                append("<|user|>\n").append(userText).append("</s>\n")
                append("<|assistant|>\n")
            }
            PromptTemplate.DEEPSEEK -> buildString {
                append("<｜begin▁of▁sentence｜>").append(systemPrompt)
                recent.forEach { (u, a) ->
                    append("<｜User｜>").append(u).append("<｜Assistant｜>").append(a).append("<｜end▁of▁sentence｜>")
                }
                // Prefill empty think block so DeepSeek R1 answers directly instead of exhausting mobile token budget
                append("<｜User｜>").append(userText).append("<｜Assistant｜><think>\n\n</think>\n\n")
            }
            PromptTemplate.DEFAULT_TEMPLATE -> buildString {
                append(systemPrompt).append("\n\n")
                recent.forEach { (u, a) ->
                    append("User: ").append(u).append("\nAssistant: ").append(a).append("\n")
                }
                append("User: ").append(userText).append("\nAssistant: ")
            }
        }
    }

    fun cleanOutput(raw: String): String {
        var out = raw
        // Cut off at any leaked end-of-turn / next-turn marker
        for (tok in stopTokens) {
            val idx = out.indexOf(tok)
            if (idx >= 0) out = out.substring(0, idx)
        }
        // Strip Qwen 3 / DeepSeek R1 <think>...</think> reasoning blocks (closed and unclosed)
        out = out.replace(closedThinkRegex, "").replace(openThinkRegex, "")
        // Strip any stray/partial [EMOTION:...] tags and leading role prefixes
        out = out.replace(emotionTagRegex, "").replace(partialEmotionRegex, "")
        out = out.trimStart().replaceFirst(leadingRoleRegex, "")
        return out.trim()
    }
}
