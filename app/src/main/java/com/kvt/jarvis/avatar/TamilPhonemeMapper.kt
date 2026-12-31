package com.kvt.jarvis.avatar

/**
 * Full Tamil Unicode + Latin fallback phoneme-to-viseme mapper.
 *
 * Parses Tamil akshara clusters (base consonant + vowel sign / pulli),
 * accounts for short (குறில்) vs long (நெடில்) vowel durations, nasal/bilabial
 * closures (ப, ம), retroflex/dental articulation (ட, த, ள, ழ), and punctuation pauses.
 *
 * When real TTS WAV synthesis succeeds, [alignToAudioDuration] scales the generated
 * timeline proportionally onto the exact PCM audio duration for tight A/V sync.
 */
object TamilPhonemeMapper {

    private const val PULLI = '\u0BCD' // ்

    private val independentVowels: Map<Char, Pair<VisemeType, Long>> = mapOf(
        'அ' to (VisemeType.AA to 85L),
        'ஆ' to (VisemeType.AA to 145L),
        'இ' to (VisemeType.I to 80L),
        'ஈ' to (VisemeType.I to 140L),
        'உ' to (VisemeType.U to 85L),
        'ஊ' to (VisemeType.U to 145L),
        'எ' to (VisemeType.E to 85L),
        'ஏ' to (VisemeType.E to 145L),
        'ஐ' to (VisemeType.AA to 135L), // diphthong handled specially below
        'ஒ' to (VisemeType.O to 85L),
        'ஓ' to (VisemeType.O to 145L),
        'ஔ' to (VisemeType.O to 135L), // diphthong handled specially below
        'ஃ' to (VisemeType.KK to 60L)
    )

    private val vowelSigns: Map<Char, Pair<VisemeType, Long>> = mapOf(
        '\u0BBE' to (VisemeType.AA to 140L), // ா
        '\u0BBF' to (VisemeType.I to 78L),   // ி
        '\u0BC0' to (VisemeType.I to 135L),  // ீ
        '\u0BC1' to (VisemeType.U to 80L),   // ு
        '\u0BC2' to (VisemeType.U to 140L),  // ூ
        '\u0BC6' to (VisemeType.E to 82L),   // ெ
        '\u0BC7' to (VisemeType.E to 140L),  // ே
        '\u0BC8' to (VisemeType.AA to 130L), // ை
        '\u0BCA' to (VisemeType.O to 82L),   // ொ
        '\u0BCB' to (VisemeType.O to 140L),  // ோ
        '\u0BCC' to (VisemeType.O to 135L)   // ௌ
    )

    private val tamilConsonants: Map<Char, Pair<VisemeType, Long>> = mapOf(
        'க' to (VisemeType.KK to 58L),
        'ங' to (VisemeType.NN to 56L),
        'ச' to (VisemeType.CH to 62L),
        'ஞ' to (VisemeType.NN to 58L),
        'ட' to (VisemeType.DD to 56L),
        'ண' to (VisemeType.NN to 60L),
        'த' to (VisemeType.TH to 58L),
        'ந' to (VisemeType.NN to 58L),
        'ப' to (VisemeType.PP to 68L), // crisp bilabial closure
        'ம' to (VisemeType.PP to 66L), // crisp bilabial nasal closure
        'ய' to (VisemeType.I to 54L),
        'ர' to (VisemeType.RR to 52L),
        'ற' to (VisemeType.RR to 56L),
        'ல' to (VisemeType.RR to 56L),
        'ள' to (VisemeType.RR to 60L),
        'ழ' to (VisemeType.RR to 68L), // distinct Tamil retroflex approximant
        'வ' to (VisemeType.FF to 62L),
        'ன' to (VisemeType.NN to 58L),
        // Grantha consonants commonly used in modern Tamil
        'ஜ' to (VisemeType.CH to 60L),
        'ஷ' to (VisemeType.SS to 62L),
        'ஸ' to (VisemeType.SS to 62L),
        'ஹ' to (VisemeType.KK to 52L)
    )

    fun buildTimeline(rawText: String, speechRate: Float = 1.0f): List<VisemeFrame> {
        val text = EmotionContextAnalyzer.stripEmotionTag(rawText).trim()
        if (text.isEmpty()) return listOf(VisemeFrame(0L, 120L, VisemeType.SIL, 0f))

        val rateScale = (1.0f / speechRate.coerceIn(0.5f, 2.0f))
        val frames = mutableListOf<VisemeFrame>()
        var cursorMs = 0L

        fun emit(viseme: VisemeType, baseDurationMs: Long, intensity: Float, syllable: String) {
            val dur = (baseDurationMs * rateScale).toLong().coerceAtLeast(32L)
            // Merge adjacent identical silence frames to keep timeline compact
            val prev = frames.lastOrNull()
            if (prev != null && prev.viseme == VisemeType.SIL && viseme == VisemeType.SIL) {
                frames[frames.lastIndex] = prev.copy(durationMs = prev.durationMs + dur)
            } else {
                frames += VisemeFrame(
                    timestampMs = cursorMs,
                    durationMs = dur,
                    viseme = viseme,
                    intensity = intensity.coerceIn(0f, 1.2f),
                    syllable = syllable
                )
            }
            cursorMs += dur
        }

        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                ch.isWhitespace() -> {
                    emit(VisemeType.SIL, 42L, 0f, " ")
                    i++
                }
                ch == '.' || ch == '!' || ch == '?' || ch == '।' -> {
                    emit(VisemeType.SIL, 240L, 0f, ch.toString())
                    i++
                }
                ch == ',' || ch == ';' || ch == ':' || ch == '—' -> {
                    emit(VisemeType.SIL, 145L, 0f, ch.toString())
                    i++
                }
                independentVowels.containsKey(ch) -> {
                    val (vis, dur) = independentVowels.getValue(ch)
                    if (ch == 'ஐ') {
                        emit(VisemeType.AA, 75L, 0.95f, "ஐ")
                        emit(VisemeType.I, 65L, 0.85f, "ஐ")
                    } else if (ch == 'ஔ') {
                        emit(VisemeType.AA, 65L, 0.95f, "ஔ")
                        emit(VisemeType.U, 75L, 0.9f, "ஔ")
                    } else {
                        emit(vis, dur, vowelIntensity(vis), ch.toString())
                    }
                    i++
                }
                tamilConsonants.containsKey(ch) -> {
                    val (cVis, cDur) = tamilConsonants.getValue(ch)
                    val next = text.getOrNull(i + 1)
                    if (next == PULLI) {
                        // Pure consonant cluster (மெய்யெழுத்து)
                        emit(cVis, cDur, 0.92f, "$ch$PULLI")
                        i += 2
                    } else if (next != null && vowelSigns.containsKey(next)) {
                        val (vVis, vDur) = vowelSigns.getValue(next)
                        val label = "$ch$next"
                        emit(cVis, cDur, 0.95f, label)
                        if (next == '\u0BC8') { // ை -> a + i
                            emit(VisemeType.AA, 72L, 0.92f, label)
                            emit(VisemeType.I, 62L, 0.84f, label)
                        } else if (next == '\u0BCC') { // ௌ -> a + u
                            emit(VisemeType.AA, 64L, 0.92f, label)
                            emit(VisemeType.U, 70L, 0.88f, label)
                        } else {
                            emit(vVis, vDur, vowelIntensity(vVis), label)
                        }
                        i += 2
                    } else {
                        // Inherent short vowel 'அ' (உயிர்மெய் with அ)
                        emit(cVis, cDur, 0.95f, ch.toString())
                        emit(VisemeType.AA, 78L, 0.85f, ch.toString())
                        i++
                    }
                }
                ch.isLetter() && ch.code < 128 -> {
                    val (vis, dur) = mapLatinChar(ch.lowercaseChar(), text.getOrNull(i + 1)?.lowercaseChar())
                    emit(vis, dur, if (isLatinVowel(ch)) 0.9f else 0.82f, ch.toString())
                    i++
                }
                ch.isDigit() -> {
                    // Digits take an approximate spoken syllable beat
                    emit(VisemeType.O, 65L, 0.7f, ch.toString())
                    emit(VisemeType.I, 65L, 0.65f, ch.toString())
                    i++
                }
                else -> i++
            }
        }

        emit(VisemeType.SIL, 90L, 0f, "")
        return frames
    }

    /**
     * Scales a phoneme timeline proportionally to match an exact audio file duration (ms),
     * preventing drift on long Tamil responses.
     */
    fun alignToAudioDuration(frames: List<VisemeFrame>, actualDurationMs: Long): List<VisemeFrame> {
        if (frames.isEmpty() || actualDurationMs <= 0L) return frames
        val estimatedTotal = frames.last().let { it.timestampMs + it.durationMs }.coerceAtLeast(1L)
        val scale = actualDurationMs.toDouble() / estimatedTotal.toDouble()
        var running = 0L
        return frames.mapIndexed { idx, frame ->
            val start = (frame.timestampMs * scale).toLong()
            val end = if (idx == frames.lastIndex) actualDurationMs
            else ((frame.timestampMs + frame.durationMs) * scale).toLong().coerceAtLeast(start + 16L)
            val alignedStart = maxOf(running, start).coerceAtMost(actualDurationMs)
            val alignedDur = (end - alignedStart).coerceAtLeast(16L)
            running = alignedStart + alignedDur
            frame.copy(timestampMs = alignedStart, durationMs = alignedDur)
        }
    }

    /**
     * Binary-searches the active viseme and blend neighbor at [positionMs].
     */
    fun sampleAt(frames: List<VisemeFrame>, positionMs: Long): VisemeSample {
        if (frames.isEmpty()) return VisemeSample(VisemeType.SIL, 0f, VisemeType.SIL, 0f)
        val pos = positionMs.coerceAtLeast(0L)
        val totalEnd = frames.last().let { it.timestampMs + it.durationMs }
        if (pos >= totalEnd) return VisemeSample(VisemeType.SIL, 0f, VisemeType.SIL, 0f)

        var lo = 0
        var hi = frames.lastIndex
        var idx = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val f = frames[mid]
            if (pos < f.timestampMs) {
                hi = mid - 1
            } else if (pos >= f.timestampMs + f.durationMs) {
                lo = mid + 1
            } else {
                idx = mid
                break
            }
        }
        val curr = frames[idx]
        val next = frames.getOrNull(idx + 1)
        val progress = ((pos - curr.timestampMs).toFloat() / curr.durationMs.toFloat()).coerceIn(0f, 1f)
        // Smooth co-articulation transition during the final 30% of each phoneme
        val blendNext = if (next != null && progress > 0.7f) ((progress - 0.7f) / 0.3f) * 0.55f else 0f
        return VisemeSample(
            primary = curr.viseme,
            primaryWeight = curr.intensity * (1f - blendNext),
            secondary = next?.viseme ?: VisemeType.SIL,
            secondaryWeight = (next?.intensity ?: 0f) * blendNext
        )
    }

    private fun vowelIntensity(viseme: VisemeType): Float = when (viseme) {
        VisemeType.AA -> 1.0f
        VisemeType.O -> 0.94f
        VisemeType.E -> 0.88f
        VisemeType.U -> 0.90f
        VisemeType.I -> 0.80f
        else -> 0.85f
    }

    private fun isLatinVowel(c: Char): Boolean = c.lowercaseChar() in "aeiou"

    private fun mapLatinChar(c: Char, next: Char?): Pair<VisemeType, Long> = when (c) {
        'a' -> VisemeType.AA to 78L
        'e' -> VisemeType.E to 70L
        'i', 'y' -> VisemeType.I to 68L
        'o' -> VisemeType.O to 78L
        'u', 'w' -> VisemeType.U to 74L
        'p', 'b', 'm' -> VisemeType.PP to 62L
        'f', 'v' -> VisemeType.FF to 60L
        't' -> if (next == 'h') VisemeType.TH to 60L else VisemeType.DD to 54L
        'd' -> VisemeType.DD to 54L
        'k', 'g', 'q', 'h' -> VisemeType.KK to 54L
        'c' -> if (next == 'h') VisemeType.CH to 60L else VisemeType.SS to 56L
        'j' -> VisemeType.CH to 58L
        's', 'z', 'x' -> VisemeType.SS to 58L
        'n' -> VisemeType.NN to 54L
        'r', 'l' -> VisemeType.RR to 54L
        else -> VisemeType.SIL to 32L
    }
}

data class VisemeSample(
    val primary: VisemeType,
    val primaryWeight: Float,
    val secondary: VisemeType,
    val secondaryWeight: Float
)
