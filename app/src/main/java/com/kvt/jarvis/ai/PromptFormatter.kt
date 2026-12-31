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
        "<|end|>",
        "</s>",
        "<|endoftext|>",
        "<start_of_turn>",
        "<|im_start|>"
    )

    fun buildSystemPrompt(
        memoryFacts: List<String>,
        userMoodHint: String?,
        skillInstructions: String = "",
        webContext: String = ""
    ): String = buildString {
        append(
            "You are J.A.R.V.I.S. (Iron Man style): fast, calm, smart Tamil personal AI. " +
                "Address the user as 'சார்'. Reply directly in 1-2 crisp, clear Tamil sentences " +
                "(English technical terms allowed; explain longer only if asked). Never claim undone actions. " +
                "Start every reply with one tag: [EMOTION:NEUTRAL], [EMOTION:HAPPY], [EMOTION:LAUGHING], " +
                "[EMOTION:SAD], [EMOTION:ANGRY], [EMOTION:SURPRISED], or [EMOTION:THINKING]."
        )
        if (skillInstructions.isNotBlank()) {
            append(skillInstructions.take(600))
        }
        if (memoryFacts.isNotEmpty()) {
            append("\nMemory:\n")
            memoryFacts.takeLast(4).forEach { append("- ").append(it.take(120)).append("\n") }
        }
        if (!userMoodHint.isNullOrBlank()) {
            append("\nUser mood: ").append(userMoodHint)
        }
        if (webContext.isNotBlank()) {
            append(webContext.take(700))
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
        }
    }

    fun cleanOutput(raw: String): String {
        var out = raw
        for (tok in stopTokens) {
            val idx = out.indexOf(tok)
            if (idx >= 0) out = out.substring(0, idx)
        }
        return out.trim()
    }
}
