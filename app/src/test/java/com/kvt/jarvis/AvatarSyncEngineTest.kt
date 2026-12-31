package com.kvt.jarvis

import com.kvt.jarvis.avatar.AudioEnvelopeAnalyzer
import com.kvt.jarvis.avatar.AvatarExpression
import com.kvt.jarvis.avatar.AvatarSettings
import com.kvt.jarvis.avatar.AvatarSyncEngine
import com.kvt.jarvis.avatar.TamilPhonemeMapper
import com.kvt.jarvis.avatar.VisemeFrame
import com.kvt.jarvis.avatar.VisemeType
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

class AvatarSyncEngineTest {

    @Test
    fun `wav envelope analyzer accurately measures duration and RMS energy`() {
        val tmp = File.createTempFile("jarvis_test_", ".wav")
        try {
            val sampleRate = 16000
            val numSamples = sampleRate // 1.0 second
            val pcmBytes = ByteArray(numSamples * 2)
            val bb = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until numSamples) {
                // First half loud sine wave, second half silent
                val amp = if (i < numSamples / 2) 18000.0 * sin(2.0 * PI * 300.0 * i / sampleRate) else 0.0
                bb.putShort(amp.toInt().toShort())
            }
            writeWav(tmp, sampleRate, pcmBytes)

            val env = AudioEnvelopeAnalyzer.analyzeWav(tmp, frameStepMs = 20)
            assertNotNull(env)
            assertTrue("Duration expected ~1000ms, got ${env!!.durationMs}", kotlin.math.abs(env.durationMs - 1000L) <= 5L)
            assertTrue("Active speech half should have strong RMS", env.sampleAt(200L) > 0.7f)
            assertTrue("Silent half should gate down near zero", env.sampleAt(800L) < 0.05f)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun `jaw opens strongly on AA viseme and closes tightly on bilabial PP`() {
        val engine = AvatarSyncEngine()
        val settings = AvatarSettings(enableAudioDrivenSync = false)
        val timeline = listOf(
            VisemeFrame(0L, 400L, VisemeType.AA, 1.0f),
            VisemeFrame(400L, 400L, VisemeType.PP, 1.0f)
        )
        engine.startSpeech(timeline, 800L, envelope = null, nowMs = 1000L)

        var aaJaw = 0f
        for (t in 1016L..1360L step 16L) {
            aaJaw = engine.step(t, settings).first.jawOpen
        }
        var ppPress = 0f
        var ppJaw = 1f
        for (t in 1416L..1760L step 16L) {
            val b = engine.step(t, settings).first
            ppPress = b.mouthPress
            ppJaw = b.jawOpen
        }

        assertTrue("Expected open jaw on AA, got $aaJaw", aaJaw > 0.55f)
        assertTrue("Expected closed lip press on PP, got $ppPress", ppPress > 0.55f)
        assertTrue("Expected PP jaw ($ppJaw) lower than AA jaw ($aaJaw)", ppJaw < aaJaw)
    }

    @Test
    fun `emotion intensity scales smile and brow weights`() {
        val low = AvatarSyncEngine()
        val high = AvatarSyncEngine()
        low.setExpression(AvatarExpression.HAPPY, nowMs = 0L)
        high.setExpression(AvatarExpression.HAPPY, nowMs = 0L)

        var lowSmile = 0f
        var highSmile = 0f
        for (t in 16L..800L step 16L) {
            lowSmile = low.step(t, AvatarSettings(emotionIntensity = 0.2f)).first.mouthSmileLeft
            highSmile = high.step(t, AvatarSettings(emotionIntensity = 1.2f)).first.mouthSmileLeft
        }
        assertTrue("High intensity smile ($highSmile) should exceed low ($lowSmile)", highSmile > lowSmile * 2.5f)
    }

    private fun writeWav(file: File, sampleRate: Int, pcmData: ByteArray) {
        val totalDataLen = pcmData.size + 36
        val byteRate = sampleRate * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(totalDataLen)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1) // PCM
            putShort(1) // mono
            putInt(sampleRate)
            putInt(byteRate)
            putShort(2) // block align
            putShort(16) // bits per sample
            put("data".toByteArray())
            putInt(pcmData.size)
        }.array()
        file.outputStream().use {
            it.write(header)
            it.write(pcmData)
        }
    }
}
