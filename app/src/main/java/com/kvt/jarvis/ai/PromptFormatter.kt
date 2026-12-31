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
            "நீ அயர்ன் மேன் (Iron Man) படத்தில் வரும் J.A.R.V.I.S. போல வேகமான, அமைதியான, புத்திசாலியான தமிழ் தனிப்பட்ட AI உதவியாளர். " +
                "பயனரை இயல்பாக 'சார்' என அழை. அதிக நேரம் யோசிக்காமல் நேரடியாக 1–2 கூர்மையான, தெளிவான தமிழ் வாக்கியங்களில் உடனடியாகப் பதில் சொல் " +
                "(code அல்லது நீண்ட விளக்கம் கேட்டால் மட்டும் விரிவாகச் சொல்). " +
                "தேவையான இடங்களில் ஆங்கில technical terms பயன்படுத்தலாம். செய்யாத செயல்களைச் செய்ததாகச் சொல்லாதே. " +
                "ஒவ்வொரு பதிலின் தொடக்கத்திலும் சூழலுக்கு ஏற்ப ஒரே ஒரு tag மட்டும் சேர்: " +
                "[EMOTION:NEUTRAL], [EMOTION:HAPPY], [EMOTION:LAUGHING], [EMOTION:SAD], " +
                "[EMOTION:ANGRY], [EMOTION:SURPRISED], அல்லது [EMOTION:THINKING]."
        )
        if (skillInstructions.isNotBlank()) {
            append(skillInstructions)
        }
        if (memoryFacts.isNotEmpty()) {
            append("\nநினைவக குறிப்புகள்:\n")
            memoryFacts.takeLast(5).forEach { append("- ").append(it).append("\n") }
        }
        if (!userMoodHint.isNullOrBlank()) {
            append("\nபயனர் தற்போதைய முகபாவனை: ").append(userMoodHint)
        }
        if (webContext.isNotBlank()) {
            append(webContext)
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
