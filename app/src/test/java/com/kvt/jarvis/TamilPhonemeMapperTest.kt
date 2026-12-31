package com.kvt.jarvis

import com.kvt.jarvis.avatar.TamilPhonemeMapper
import com.kvt.jarvis.avatar.VisemeType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TamilPhonemeMapperTest {

    @Test
    fun `tamil greeting decomposes into expected visemes including bilabial closure`() {
        // வணக்கம் -> வ(FF)+அ(AA), ண(NN)+அ(AA), க்(KK), க(KK)+அ(AA), ம்(PP)
        val frames = TamilPhonemeMapper.buildTimeline("வணக்கம்")
        val visemes = frames.map { it.viseme }
        assertTrue("Expected labiodental FF for வ", VisemeType.FF in visemes)
        assertTrue("Expected velar KK for க", VisemeType.KK in visemes)
        assertTrue("Expected bilabial PP closure for ம்", VisemeType.PP in visemes)
        assertTrue("Expected open AA vowel", VisemeType.AA in visemes)
    }

    @Test
    fun `long vowel sign gets longer duration than short vowel sign`() {
        val shortFrames = TamilPhonemeMapper.buildTimeline("க") // க + inherent அ
        val longFrames = TamilPhonemeMapper.buildTimeline("கா") // க + ா
        val shortAa = shortFrames.first { it.viseme == VisemeType.AA }.durationMs
        val longAa = longFrames.first { it.viseme == VisemeType.AA }.durationMs
        assertTrue("Expected long vowel ($longAa ms) > short vowel ($shortAa ms)", longAa > shortAa)
    }

    @Test
    fun `timeline aligns tightly to exact WAV audio duration`() {
        val raw = TamilPhonemeMapper.buildTimeline("வணக்கம்! இன்று எப்படி இருக்கிறீர்கள்?")
        val targetMs = 3420L
        val aligned = TamilPhonemeMapper.alignToAudioDuration(raw, targetMs)
        val endMs = aligned.last().timestampMs + aligned.last().durationMs
        assertTrue("Expected endMs=$endMs within ±40ms of $targetMs", kotlin.math.abs(endMs - targetMs) <= 40L)
        assertEquals(0L, aligned.first().timestampMs)
    }

    @Test
    fun `sampling returns silence past end of timeline`() {
        val frames = TamilPhonemeMapper.buildTimeline("சரி")
        val total = frames.last().timestampMs + frames.last().durationMs
        val sample = TamilPhonemeMapper.sampleAt(frames, total + 500L)
        assertEquals(VisemeType.SIL, sample.primary)
        assertEquals(0f, sample.primaryWeight, 0.001f)
    }

    @Test
    fun `diphthong ai decomposes into AA followed by I`() {
        val frames = TamilPhonemeMapper.buildTimeline("கை")
        val types = frames.filter { it.viseme != VisemeType.SIL }.map { it.viseme }
        assertTrue(types.indexOf(VisemeType.AA) < types.lastIndexOf(VisemeType.I))
    }
}
