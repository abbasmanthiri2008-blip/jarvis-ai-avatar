package com.kvt.jarvis.ai

enum class PromptTemplate {
    GEMMA,            // <bos><start_of_turn>user ... <end_of_turn>
    CHATML,           // <|im_start|>system ... <|im_end|> (Qwen 2.5, SmolLM2, Dolphin 3.0)
    QWEN3,            // ChatML + empty <think>\n\n</think>\n\n prefill (disables hidden thought exhaustion)
    CHATML_SOT,       // <|startoftext|><|im_start|>system ... <|im_end|> (Liquid AI LFM 2.5)
    LLAMA3,           // <|begin_of_text|><|start_header_id|>...<|eot_id|>
    PHI3,             // <|system|>...<|end|><|user|>...<|end|><|assistant|>
    TINYLLAMA,        // <|system|>\n...</s>\n<|user|>\n...</s>\n<|assistant|>\n
    DEEPSEEK,         // <｜begin▁of▁sentence｜>...<｜User｜>...<｜Assistant｜>
    DEFAULT_TEMPLATE  // Safe plain-text fallback for unknown custom GGUF models
}

data class LocalModelSpec(
    val id: String,
    val name: String,
    val family: String,
    val fileName: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val minRamGb: Double,
    val tamilRating: String,
    val badge: String,
    val description: String,
    val licenseNote: String,
    val template: PromptTemplate,
    val quantization: String = "Q4_K_M (4-bit)"
) {
    val isCompactFast: Boolean
        get() = sizeBytes < 1_150_000_000L

    val sizeLabel: String
        get() {
            val mb = sizeBytes / (1024.0 * 1024.0)
            return if (mb >= 1024.0) "${"%.2f".format(mb / 1024.0)} GB"
            else "${mb.toInt()} MB"
        }
}

/**
 * Curated catalog of FREE, ungated (no login required), verified HTTP-200 GGUF models
 * optimized for on-device Android execution via llama.cpp (Q4_K_M quantization).
 *
 * Just like PocketPal AI / Google AI Edge Gallery, models are downloaded on demand
 * into app-private storage (`filesDir/models/`) so the APK itself stays compact.
 */
object ModelCatalog {

    /**
     * Single-model development stage lock:
     * Only Dolphin 3.0 Qwen 2.5 1.5B Instruct (Q4_K_M) is active in the inference pipeline.
     * All other catalog entries and downloaded files remain preserved on disk.
     */
    const val SINGLE_MODEL_ONLY_MODE: Boolean = true
    const val SINGLE_MODEL_ID: String = "dolphin-3.0-qwen-2.5-1.5b"

    val SINGLE_MODEL_SPEC: LocalModelSpec
        get() = ALL_FREE_MODELS.first { it.id == SINGLE_MODEL_ID }

    fun isEnabledInCurrentStage(spec: LocalModelSpec): Boolean =
        !SINGLE_MODEL_ONLY_MODE || spec.id == SINGLE_MODEL_ID

    fun isAllowedFileName(fileName: String): Boolean {
        if (!SINGLE_MODEL_ONLY_MODE) return true
        val lower = fileName.lowercase()
        return "dolphin" in lower && "qwen" in lower && "1.5b" in lower
    }

    val ALL_FREE_MODELS: List<LocalModelSpec> = listOf(
        LocalModelSpec(
            id = "gemma-3-1b-it",
            name = "Gemma 3 1B IT",
            family = "Google Gemma",
            fileName = "gemma-3-1b-it-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/unsloth/gemma-3-1b-it-GGUF/resolve/main/gemma-3-1b-it-Q4_K_M.gguf",
            sizeBytes = 806_058_272L,
            minRamGb = 4.0,
            tamilRating = "Good",
            badge = "RECOMMENDED • FAST GEMMA",
            description = "Fastest official Google Gemma model. Great balance of speed, low RAM, and multilingual chat on 6–8 GB phones.",
            licenseNote = "Gemma Terms of Use apply (Google).",
            template = PromptTemplate.GEMMA
        ),
        LocalModelSpec(
            id = "gemma-2-2b-it",
            name = "Gemma 2 2B IT",
            family = "Google Gemma",
            fileName = "gemma-2-2b-it-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/gemma-2-2b-it-GGUF/resolve/main/gemma-2-2b-it-Q4_K_M.gguf",
            sizeBytes = 1_708_582_752L,
            minRamGb = 6.0,
            tamilRating = "Good",
            badge = "CLASSIC JARVIS GEMMA",
            description = "The original JARVIS Core v0.2 model. Strong instruction following and natural responses on 8 GB phones.",
            licenseNote = "Gemma Terms of Use apply (Google).",
            template = PromptTemplate.GEMMA
        ),
        LocalModelSpec(
            id = "qwen-2.5-1.5b-instruct",
            name = "Qwen 2.5 1.5B Instruct",
            family = "Qwen (Alibaba)",
            fileName = "Qwen2.5-1.5B-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/Qwen2.5-1.5B-Instruct-Q4_K_M.gguf",
            sizeBytes = 986_048_768L,
            minRamGb = 4.0,
            tamilRating = "Very Good",
            badge = "BEST LIGHT TAMIL",
            description = "Compact multilingual powerhouse — faster than 2B/3B models with strong Tamil, English, and tool/JSON reasoning.",
            licenseNote = "Apache 2.0 License.",
            template = PromptTemplate.CHATML
        ),
        LocalModelSpec(
            id = "qwen-2.5-3b-instruct",
            name = "Qwen 2.5 3B Instruct",
            family = "Qwen (Alibaba)",
            fileName = "Qwen2.5-3B-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Qwen2.5-3B-Instruct-GGUF/resolve/main/Qwen2.5-3B-Instruct-Q4_K_M.gguf",
            sizeBytes = 1_929_903_264L,
            minRamGb = 6.5,
            tamilRating = "Best Offline",
            badge = "BEST OFFLINE TAMIL",
            description = "Top offline Tamil fluency and instruction quality among compact models. Smooth on 8–12 GB RAM phones.",
            licenseNote = "Qwen Research / Apache-style terms.",
            template = PromptTemplate.CHATML
        ),
        LocalModelSpec(
            id = "llama-3.2-1b-instruct",
            name = "Llama 3.2 1B Instruct",
            family = "Meta Llama",
            fileName = "Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Llama-3.2-1B-Instruct-GGUF/resolve/main/Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            sizeBytes = 807_694_464L,
            minRamGb = 4.0,
            tamilRating = "Basic",
            badge = "ULTRA FAST",
            description = "Meta's tiny mobile-first Llama model. Blazing token speed for English & quick assistant commands.",
            licenseNote = "Llama 3.2 Community License.",
            template = PromptTemplate.LLAMA3
        ),
        LocalModelSpec(
            id = "llama-3.2-3b-instruct",
            name = "Llama 3.2 3B Instruct",
            family = "Meta Llama",
            fileName = "Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Llama-3.2-3B-Instruct-GGUF/resolve/main/Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            sizeBytes = 2_019_377_696L,
            minRamGb = 7.0,
            tamilRating = "Good",
            badge = "STRONG AGENT",
            description = "High-quality Meta Llama 3.2 3B model for planning, summarization, and daily personal assistant tasks.",
            licenseNote = "Llama 3.2 Community License.",
            template = PromptTemplate.LLAMA3
        ),
        LocalModelSpec(
            id = "smollm2-1.7b-instruct",
            name = "SmolLM2 1.7B Instruct",
            family = "HuggingFace SmolLM",
            fileName = "SmolLM2-1.7B-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/SmolLM2-1.7B-Instruct-GGUF/resolve/main/SmolLM2-1.7B-Instruct-Q4_K_M.gguf",
            sizeBytes = 1_055_609_824L,
            minRamGb = 4.0,
            tamilRating = "Basic",
            badge = "LIGHTWEIGHT",
            description = "Open Apache 2.0 on-device model designed specifically for phones with quick response latency.",
            licenseNote = "Apache 2.0 License.",
            template = PromptTemplate.CHATML
        ),
        LocalModelSpec(
            id = "gemma-3-4b-it",
            name = "Gemma 3 4B IT",
            family = "Google Gemma",
            fileName = "gemma-3-4b-it-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/unsloth/gemma-3-4b-it-GGUF/resolve/main/gemma-3-4b-it-Q4_K_M.gguf",
            sizeBytes = 2_489_894_016L,
            minRamGb = 8.0,
            tamilRating = "Very Good",
            badge = "MAX QUALITY GEMMA",
            description = "Largest Gemma option here. Close background apps first on 8 GB phones; shines on 12 GB+ devices.",
            licenseNote = "Gemma Terms of Use apply (Google).",
            template = PromptTemplate.GEMMA
        ),
        LocalModelSpec(
            id = "phi-3.5-mini-instruct",
            name = "Phi 3.5 Mini Instruct",
            family = "Microsoft Phi",
            fileName = "Phi-3.5-mini-instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Phi-3.5-mini-instruct-GGUF/resolve/main/Phi-3.5-mini-instruct-Q4_K_M.gguf",
            sizeBytes = 2_393_232_672L,
            minRamGb = 8.0,
            tamilRating = "Good",
            badge = "REASONING & MATH",
            description = "Microsoft's 3.8B compact model tuned for logic, coding, math, and structured answers.",
            licenseNote = "MIT License.",
            template = PromptTemplate.PHI3
        ),
        LocalModelSpec(
            id = "tinyllama-1.1b-chat",
            name = "TinyLlama 1.1B Chat",
            family = "TinyLlama",
            fileName = "tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/TheBloke/TinyLlama-1.1B-Chat-v1.0-GGUF/resolve/main/tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf",
            sizeBytes = 668_788_096L,
            minRamGb = 3.0,
            tamilRating = "Minimal",
            badge = "SMALLEST DOWNLOAD",
            description = "Ultra-small 638 MB offline fallback that runs on almost any Android phone (best for English).",
            licenseNote = "Apache 2.0 License.",
            template = PromptTemplate.TINYLLAMA
        ),
        LocalModelSpec(
            id = "gemma-3-270m-it",
            name = "Gemma 3 270M IT",
            family = "Google Gemma",
            fileName = "gemma-3-270m-it-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/unsloth/gemma-3-270m-it-GGUF/resolve/main/gemma-3-270m-it-Q4_K_M.gguf",
            sizeBytes = 253_115_424L,
            minRamGb = 2.0,
            tamilRating = "Basic",
            badge = "INSTANT • TINY GEMMA 3",
            description = "Smallest official Google Gemma 3 (241 MB). Downloads fast and replies near-instantly on almost any phone.",
            licenseNote = "Gemma Terms of Use apply (Google).",
            template = PromptTemplate.GEMMA
        ),
        LocalModelSpec(
            id = "smollm2-360m-instruct",
            name = "SmolLM2 360M Instruct",
            family = "HuggingFace SmolLM",
            fileName = "SmolLM2-360M-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/SmolLM2-360M-Instruct-GGUF/resolve/main/SmolLM2-360M-Instruct-Q4_K_M.gguf",
            sizeBytes = 270_590_880L,
            minRamGb = 2.0,
            tamilRating = "Minimal",
            badge = "ULTRA-LIGHT • 258 MB",
            description = "Featherweight Apache 2.0 chat model built for instant edge replies with minimal battery & heat.",
            licenseNote = "Apache 2.0 License.",
            template = PromptTemplate.CHATML
        ),
        LocalModelSpec(
            id = "qwen-3-0.6b",
            name = "Qwen 3 0.6B",
            family = "Qwen (Alibaba)",
            fileName = "Qwen3-0.6B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/unsloth/Qwen3-0.6B-GGUF/resolve/main/Qwen3-0.6B-Q4_K_M.gguf",
            sizeBytes = 396_705_472L,
            minRamGb = 3.0,
            tamilRating = "Good",
            badge = "FASTEST MULTILINGUAL",
            description = "Next-gen Qwen 3 in just 378 MB. Blazing token speed with solid Tamil & English understanding.",
            licenseNote = "Apache 2.0 License.",
            template = PromptTemplate.QWEN3
        ),
        LocalModelSpec(
            id = "qwen-2.5-0.5b-instruct",
            name = "Qwen 2.5 0.5B Instruct",
            family = "Qwen (Alibaba)",
            fileName = "Qwen2.5-0.5B-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/Qwen2.5-0.5B-Instruct-Q4_K_M.gguf",
            sizeBytes = 397_808_192L,
            minRamGb = 3.0,
            tamilRating = "Good",
            badge = "TINY & RELIABLE",
            description = "Compact 379 MB Qwen 2.5 Instruct model ideal for quick everyday replies with zero thermal throttling.",
            licenseNote = "Apache 2.0 License.",
            template = PromptTemplate.CHATML
        ),
        LocalModelSpec(
            id = "qwen-3-1.7b",
            name = "Qwen 3 1.7B",
            family = "Qwen (Alibaba)",
            fileName = "Qwen3-1.7B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/unsloth/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q4_K_M.gguf",
            sizeBytes = 1_107_409_472L,
            minRamGb = 5.0,
            tamilRating = "Very Good",
            badge = "NEW • BEST 8GB SMART",
            description = "Next-gen Qwen 3 1.7B with strong Tamil fluency, coding, and tool-style instructions in ~1.0 GB.",
            licenseNote = "Apache 2.0 License.",
            template = PromptTemplate.QWEN3
        ),
        LocalModelSpec(
            id = "deepseek-r1-distill-qwen-1.5b",
            name = "DeepSeek R1 Distill 1.5B",
            family = "DeepSeek",
            fileName = "DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/DeepSeek-R1-Distill-Qwen-1.5B-GGUF/resolve/main/DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf",
            sizeBytes = 1_117_320_800L,
            minRamGb = 5.0,
            tamilRating = "Good",
            badge = "REASONING & MATH",
            description = "Compact DeepSeek R1 distilled reasoning model (1.04 GB). Great for step-by-step math & logic offline.",
            licenseNote = "MIT License.",
            template = PromptTemplate.DEEPSEEK
        ),
        LocalModelSpec(
            id = "qwen-3-4b",
            name = "Qwen 3 4B",
            family = "Qwen (Alibaba)",
            fileName = "Qwen3-4B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/unsloth/Qwen3-4B-GGUF/resolve/main/Qwen3-4B-Q4_K_M.gguf",
            sizeBytes = 2_497_281_312L,
            minRamGb = 8.0,
            tamilRating = "Best Offline",
            badge = "FLAGSHIP OFFLINE",
            description = "Powerful Qwen 3 4B for highest offline Tamil quality. Best on 12 GB+ RAM; slower on 8 GB devices.",
            licenseNote = "Apache 2.0 License.",
            template = PromptTemplate.QWEN3
        ),
        LocalModelSpec(
            id = "dolphin-3.0-llama-3.2-3b",
            name = "Dolphin 3.0 Llama 3.2 3B",
            family = "Cognitive Computations / Dolphin",
            fileName = "Dolphin3.0-Llama3.2-3B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Dolphin3.0-Llama3.2-3B-GGUF/resolve/main/Dolphin3.0-Llama3.2-3B-Q4_K_M.gguf",
            sizeBytes = 2_019_382_400L,
            minRamGb = 7.0,
            tamilRating = "Good",
            badge = "DOLPHIN 3.0 • 3B",
            description = "Fine-tuned Llama 3.2 3B instruct model with ChatML formatting for coding, reasoning, and general chat. Close background apps on 8 GB phones.",
            licenseNote = "Llama 3.2 Community License.",
            template = PromptTemplate.CHATML
        ),
        LocalModelSpec(
            id = "dolphin-3.0-qwen-2.5-0.5b",
            name = "Dolphin 3.0 Qwen 2.5 0.5B",
            family = "Cognitive Computations / Dolphin",
            fileName = "Dolphin3.0-Qwen2.5-0.5B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Dolphin3.0-Qwen2.5-0.5B-GGUF/resolve/main/Dolphin3.0-Qwen2.5-0.5B-Q4_K_M.gguf",
            sizeBytes = 397_811_008L,
            minRamGb = 3.0,
            tamilRating = "Basic",
            badge = "NEW • FAST DOLPHIN 0.5B",
            description = "Featherweight 379 MB Dolphin 3.0 built on Qwen 2.5. Instant replies with low battery use and exact ChatML formatting.",
            licenseNote = "Apache 2.0 License.",
            template = PromptTemplate.CHATML
        ),
        LocalModelSpec(
            id = "dolphin-3.0-llama-3.2-1b",
            name = "Dolphin 3.0 Llama 3.2 1B",
            family = "Cognitive Computations / Dolphin",
            fileName = "Dolphin3.0-Llama3.2-1B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Dolphin3.0-Llama3.2-1B-GGUF/resolve/main/Dolphin3.0-Llama3.2-1B-Q4_K_M.gguf",
            sizeBytes = 807_697_440L,
            minRamGb = 4.0,
            tamilRating = "Basic",
            badge = "NEW • FAST DOLPHIN 1B",
            description = "Fast 1B sibling of Dolphin 3.0 3B (~770 MB). Runs much quicker on 6–8 GB phones with crisp English & ChatML chat.",
            licenseNote = "Llama 3.2 Community License.",
            template = PromptTemplate.CHATML
        ),
        LocalModelSpec(
            id = "dolphin-3.0-qwen-2.5-1.5b",
            name = "Dolphin 3.0 Qwen 2.5 1.5B",
            family = "Cognitive Computations / Dolphin",
            fileName = "Dolphin3.0-Qwen2.5-1.5B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Dolphin3.0-Qwen2.5-1.5B-GGUF/resolve/main/Dolphin3.0-Qwen2.5-1.5B-Q4_K_M.gguf",
            sizeBytes = 986_051_648L,
            minRamGb = 4.5,
            tamilRating = "Good",
            badge = "NEW • BEST 8GB DOLPHIN",
            description = "Sweet-spot 1.5B Dolphin 3.0 on Qwen 2.5 (940 MB). Much stronger Tamil/multilingual quality and faster than 3B.",
            licenseNote = "Apache 2.0 License.",
            template = PromptTemplate.CHATML
        ),
        LocalModelSpec(
            id = "lfm-2.5-1.2b-instruct",
            name = "LFM 2.5 1.2B Instruct",
            family = "Liquid AI",
            fileName = "LiquidAI_LFM2.5-1.2B-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/LiquidAI_LFM2.5-1.2B-Instruct-GGUF/resolve/main/LiquidAI_LFM2.5-1.2B-Instruct-Q4_K_M.gguf",
            sizeBytes = 730_895_712L,
            minRamGb = 4.0,
            tamilRating = "Good",
            badge = "NEW • PHONE-FIRST 1.2B",
            description = "Liquid AI's edge-optimized 1.2B model (697 MB). Engineered specifically for ultra-fast on-device mobile chat.",
            licenseNote = "Liquid AI Open License (review terms).",
            template = PromptTemplate.CHATML_SOT
        ),
        LocalModelSpec(
            id = "qwen-2.5-coder-0.5b-instruct",
            name = "Qwen 2.5 Coder 0.5B",
            family = "Qwen (Alibaba)",
            fileName = "Qwen2.5-Coder-0.5B-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Qwen2.5-Coder-0.5B-Instruct-GGUF/resolve/main/Qwen2.5-Coder-0.5B-Instruct-Q4_K_M.gguf",
            sizeBytes = 397_808_288L,
            minRamGb = 3.0,
            tamilRating = "Basic",
            badge = "NEW • TINY CODER",
            description = "Pocket-sized 379 MB Qwen 2.5 Coder for quick Python, Kotlin, JS, and shell snippets offline.",
            licenseNote = "Apache 2.0 License.",
            template = PromptTemplate.CHATML
        ),
        LocalModelSpec(
            id = "qwen-2.5-coder-1.5b-instruct",
            name = "Qwen 2.5 Coder 1.5B",
            family = "Qwen (Alibaba)",
            fileName = "Qwen2.5-Coder-1.5B-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Qwen2.5-Coder-1.5B-Instruct-GGUF/resolve/main/Qwen2.5-Coder-1.5B-Instruct-Q4_K_M.gguf",
            sizeBytes = 986_048_800L,
            minRamGb = 4.5,
            tamilRating = "Good",
            badge = "NEW • BEST MOBILE CODER",
            description = "Top offline coding & debugging model under 1 GB (940 MB). Fast and clean on 6–8 GB RAM phones.",
            licenseNote = "Apache 2.0 License.",
            template = PromptTemplate.CHATML
        ),
        LocalModelSpec(
            id = "qwen-2.5-math-1.5b-instruct",
            name = "Qwen 2.5 Math 1.5B",
            family = "Qwen (Alibaba)",
            fileName = "Qwen2.5-Math-1.5B-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Qwen2.5-Math-1.5B-Instruct-GGUF/resolve/main/Qwen2.5-Math-1.5B-Instruct-Q4_K_M.gguf",
            sizeBytes = 986_048_832L,
            minRamGb = 4.5,
            tamilRating = "Basic",
            badge = "NEW • MATH & LOGIC",
            description = "Specialized 1.5B Qwen math model (940 MB) for step-by-step equations, homework, and calculations offline.",
            licenseNote = "Apache 2.0 License.",
            template = PromptTemplate.CHATML
        )
    )

    fun findById(id: String): LocalModelSpec? = ALL_FREE_MODELS.firstOrNull { it.id == id }

    fun findByFileName(fileName: String): LocalModelSpec? =
        ALL_FREE_MODELS.firstOrNull { it.fileName.equals(fileName, ignoreCase = true) }

    /**
     * Always prioritizes smaller 4-bit quantized models that fit comfortably in device RAM
     * to avoid severe CPU throttling and memory pressure on mobile devices.
     */
    fun prioritizeForDevice(totalRamGb: Double, models: List<LocalModelSpec> = ALL_FREE_MODELS): List<LocalModelSpec> {
        val ramBudget = if (totalRamGb > 0.0) totalRamGb else 8.0
        return models.sortedWith(
            compareBy<LocalModelSpec>(
                // 1. Models that comfortably fit with headroom for Android OS + Avatar GL
                { if (it.minRamGb <= ramBudget - 1.0) 0 else if (it.minRamGb <= ramBudget) 1 else 2 },
                // 2. Compact 4-bit models (<1.15 GB) ahead of heavier 2B-4B weights
                { if (it.isCompactFast) 0 else 1 },
                // 3. Smaller file size first (lower bandwidth & thermal load)
                { it.sizeBytes }
            )
        )
    }

    fun recommendBestForRam(totalRamGb: Double): LocalModelSpec =
        prioritizeForDevice(totalRamGb).first()

    fun inferTemplate(fileName: String): PromptTemplate {
        val lower = fileName.lowercase()
        return when {
            "dolphin" in lower -> PromptTemplate.CHATML
            "lfm" in lower -> PromptTemplate.CHATML_SOT
            "deepseek" in lower -> PromptTemplate.DEEPSEEK
            "gemma" in lower -> PromptTemplate.GEMMA
            "qwen3" in lower || "qwen-3" in lower -> PromptTemplate.QWEN3
            "qwen" in lower || "smollm" in lower -> PromptTemplate.CHATML
            "llama-3" in lower || "llama3" in lower -> PromptTemplate.LLAMA3
            "phi" in lower -> PromptTemplate.PHI3
            "tinyllama" in lower -> PromptTemplate.TINYLLAMA
            else -> PromptTemplate.DEFAULT_TEMPLATE
        }
    }
}
