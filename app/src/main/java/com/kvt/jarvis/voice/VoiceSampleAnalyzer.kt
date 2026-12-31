package com.kvt.jarvis.voice

import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs

enum class VoicePitchProfile(val label: String) {
    DEEP("Deep Voice (Lower Pitch)"),
    BALANCED("Natural Balanced Voice"),
    BRIGHT("Bright Voice (Higher Pitch)")
}

data class VoiceSampleAnalysis(
    val estimatedPitchHz: Float,
    val durationSec: Float,
    val profile: VoicePitchProfile,
    val recommendedTtsPitch: Float,
    val recommendedSpeechRate: Float,
    val summary: String
)

/**
 * Pure JVM-testable reference voice acoustic analyzer (16-bit PCM WAV).
 *
 * Uses autocorrelation F0 estimation on voiced windows to measure fundamental pitch
 * and map it honestly to the closest Android TTS pitch/rate preset.
 * (Exact vocal timbre cloning requires a cloud GPU neural model like XTTS-v2/F5-TTS/CosyVoice.)
 */
object VoiceSampleAnalyzer {

    fun analyzeWav(file: File): VoiceSampleAnalysis? {
        if (!file.exists() || file.length() < 44L) return null
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val hdr = ByteArray(12)
                raf.readFully(hdr)
                if (String(hdr, 0, 4) != "RIFF" || String(hdr, 8, 4) != "WAVE") return null

                var sampleRate = 16000
                var channels = 1
                var bitsPerSample = 16
                var dataOffset = -1L
                var dataSize = 0L

                val chunkHdr = ByteArray(8)
                while (raf.filePointer + 8 <= raf.length()) {
                    raf.readFully(chunkHdr)
                    val id = String(chunkHdr, 0, 4)
                    val sz = readUInt32LE(chunkHdr, 4)
                    val payloadPos = raf.filePointer
                    when (id) {
                        "fmt " -> {
                            val fmt = ByteArray(minOf(sz.toInt(), 40))
                            raf.readFully(fmt)
                            channels = readUInt16LE(fmt, 2).coerceAtLeast(1)
                            sampleRate = readUInt32LE(fmt, 4).toInt().coerceAtLeast(8000)
                            bitsPerSample = readUInt16LE(fmt, 14).coerceAtLeast(8)
                        }
                        "data" -> {
                            dataOffset = payloadPos
                            dataSize = minOf(sz, raf.length() - payloadPos)
                            break
                        }
                    }
                    val next = payloadPos + sz + (sz and 1L)
                    if (next <= payloadPos || next > raf.length()) break
                    raf.seek(next)
                }
                if (dataOffset < 0L || dataSize <= 0L || bitsPerSample != 16) return null

                val bytesPerFrame = 2 * channels
                val totalFrames = (dataSize / bytesPerFrame).toInt()
                val durationSec = totalFrames.toFloat() / sampleRate.toFloat()

                // Cap analysis to first 8 seconds for fast on-device responsiveness
                val readFrames = minOf(totalFrames, sampleRate * 8)
                val samples = FloatArray(readFrames)
                val buf = ByteArray(readFrames * bytesPerFrame)
                raf.seek(dataOffset)
                val got = raf.read(buf)
                val actualFrames = got / bytesPerFrame
                for (i in 0 until actualFrames) {
                    val off = i * bytesPerFrame
                    val lo = buf[off].toInt() and 0xFF
                    val hi = buf[off + 1].toInt()
                    samples[i] = ((hi shl 8) or lo).toShort() / 32768f
                }

                analyzeSamples(samples, actualFrames, sampleRate, durationSec)
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun analyzeSamples(
        samples: FloatArray,
        length: Int = samples.size,
        sampleRate: Int = 16000,
        durationSec: Float = length.toFloat() / sampleRate.toFloat()
    ): VoiceSampleAnalysis {
        val windowSize = (sampleRate * 0.04f).toInt().coerceIn(256, 2048)
        val hop = windowSize / 2
        val minLag = (sampleRate / 340).coerceAtLeast(1) // max 340 Hz
        val maxLag = (sampleRate / 70).coerceAtLeast(minLag + 1) // min 70 Hz

        val pitches = mutableListOf<Float>()
        var voicedFrames = 0
        var totalFrames = 0

        var start = 0
        while (start + windowSize <= length) {
            totalFrames++
            var energy = 0.0
            for (i in 0 until windowSize) {
                val s = samples[start + i]
                energy += s * s
            }
            val rms = kotlin.math.sqrt(energy / windowSize)
            if (rms > 0.025) {
                voicedFrames++
                val maxLagClamped = minOf(maxLag, windowSize / 2)
                val corrs = DoubleArray(maxLagClamped + 1)
                var bestCorr = 0.0
                for (lag in minLag..maxLagClamped) {
                    var num = 0.0
                    var denA = 0.0
                    var denB = 0.0
                    val limit = windowSize - lag
                    for (i in 0 until limit) {
                        val a = samples[start + i]
                        val b = samples[start + i + lag]
                        num += a * b
                        denA += a * a
                        denB += b * b
                    }
                    val den = kotlin.math.sqrt(denA * denB)
                    val norm = if (den > 1e-6) num / den else 0.0
                    corrs[lag] = norm
                    if (norm > bestCorr) bestCorr = norm
                }
                if (bestCorr > 0.45) {
                    // Pick the FIRST local peak close to bestCorr (avoids classic sub-harmonic octave errors)
                    val threshold = bestCorr * 0.88
                    var chosenLag = -1
                    for (lag in (minLag + 1) until maxLagClamped) {
                        if (corrs[lag] >= threshold && corrs[lag] >= corrs[lag - 1] && corrs[lag] >= corrs[lag + 1]) {
                            chosenLag = lag
                            break
                        }
                    }
                    if (chosenLag > 0) {
                        pitches += sampleRate.toFloat() / chosenLag.toFloat()
                    }
                }
            }
            start += hop
        }

        val medianHz = if (pitches.isNotEmpty()) {
            val sorted = pitches.sorted()
            sorted[sorted.size / 2]
        } else {
            155f
        }

        val voicedRatio = if (totalFrames > 0) voicedFrames.toFloat() / totalFrames else 0.5f
        val profile = when {
            medianHz < 135f -> VoicePitchProfile.DEEP
            medianHz > 190f -> VoicePitchProfile.BRIGHT
            else -> VoicePitchProfile.BALANCED
        }

        // Map reference pitch cleanly relative to typical neutral Android TTS baseline (~155 Hz)
        val recommendedPitch = (medianHz / 155f).coerceIn(0.78f, 1.28f)
        val recommendedRate = when {
            voicedRatio > 0.72f -> 1.04f
            voicedRatio < 0.35f -> 0.90f
            else -> 0.98f
        }

        val summary = "${profile.label} • ~${medianHz.toInt()} Hz (${"%.1f".format(durationSec)}s) → " +
            "Matched TTS pitch ${"%.2f".format(recommendedPitch)}x, rate ${"%.2f".format(recommendedRate)}x"
        return VoiceSampleAnalysis(
            estimatedPitchHz = medianHz,
            durationSec = durationSec,
            profile = profile,
            recommendedTtsPitch = recommendedPitch,
            recommendedSpeechRate = recommendedRate,
            summary = summary
        )
    }

    private fun readUInt16LE(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun readUInt32LE(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFF) or
            ((b[off + 1].toLong() and 0xFF) shl 8) or
            ((b[off + 2].toLong() and 0xFF) shl 16) or
            ((b[off + 3].toLong() and 0xFF) shl 24)
}
