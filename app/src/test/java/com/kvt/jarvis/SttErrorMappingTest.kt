package com.kvt.jarvis

import android.speech.SpeechRecognizer
import com.kvt.jarvis.voice.OnDeviceTamilStt
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SttErrorMappingTest {

    @Test
    fun humanReadableErrorsCoverMicFailureCases() {
        val perm = OnDeviceTamilStt.humanReadableError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
        val audio = OnDeviceTamilStt.humanReadableError(SpeechRecognizer.ERROR_AUDIO)
        val client = OnDeviceTamilStt.humanReadableError(SpeechRecognizer.ERROR_CLIENT)
        val lang = OnDeviceTamilStt.humanReadableError(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
        val noMatch = OnDeviceTamilStt.humanReadableError(SpeechRecognizer.ERROR_NO_MATCH)

        assertTrue(perm.contains("permission", ignoreCase = true))
        assertTrue(audio.contains("Audio", ignoreCase = true))
        assertTrue(client.isNotBlank())
        assertTrue(lang.contains("Tamil", ignoreCase = true))
        assertTrue(noMatch.isNotBlank())
    }

    @Test
    fun utf8ByteDecodeHandlesTruncatedTamilAndEmojiSafely() {
        val sample = "வணக்கம் சார்! 🚀 தயாராக உள்ளது."
        val bytes = sample.toByteArray(Charsets.UTF_8)
        // Truncate inside multi-byte Tamil/emoji sequence (simulates hitting max_tokens mid-character)
        val truncated = bytes.copyOf(bytes.size - 2)
        val decoded = String(truncated, Charsets.UTF_8)
        assertTrue(decoded.startsWith("வணக்கம் சார்!"))
        assertFalse(decoded.isEmpty())
    }
}
