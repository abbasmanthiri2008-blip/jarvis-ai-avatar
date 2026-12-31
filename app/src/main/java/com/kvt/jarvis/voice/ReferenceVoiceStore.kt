package com.kvt.jarvis.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * Manages the user's private reference voice sample (`filesDir/voice_samples/`).
 * Supports recording a clean 6-second 16 kHz PCM WAV sample in-app, importing an audio file,
 * preview playback, and acoustic pitch/rate matching.
 */
class ReferenceVoiceStore(context: Context) {

    private val appContext = context.applicationContext
    private val sampleDir = File(appContext.filesDir, "voice_samples").apply { mkdirs() }
    private var previewPlayer: MediaPlayer? = null

    fun referenceFile(): File = File(sampleDir, "reference_voice.wav")
    fun importedFile(): File = File(sampleDir, "reference_imported.audio")

    fun activeSampleFile(): File? = when {
        referenceFile().exists() && referenceFile().length() > 44L -> referenceFile()
        importedFile().exists() && importedFile().length() > 100L -> importedFile()
        else -> null
    }

    fun hasSample(): Boolean = activeSampleFile() != null

    fun clearSample() {
        stopPlayback()
        runCatching { referenceFile().delete() }
        runCatching { importedFile().delete() }
    }

    fun importFromUri(uri: Uri): Result<File> {
        return try {
            stopPlayback()
            runCatching { referenceFile().delete() }
            val target = importedFile()
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { out -> input.copyTo(out) }
            } ?: return Result.failure(IllegalArgumentException("Cannot open selected audio file"))
            if (target.length() < 100L) {
                target.delete()
                return Result.failure(IllegalArgumentException("Selected audio file is empty"))
            }
            Result.success(target)
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    suspend fun recordWavSample(durationSec: Int = 6): Result<File> = withContext(Dispatchers.IO) {
        val permOk = try {
            ContextCompat.checkSelfPermission(
                appContext, Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
        if (!permOk) {
            return@withContext Result.failure(SecurityException("Microphone permission required to record a voice sample."))
        }

        val sampleRate = 16000
        val channelConfig = AudioFormat.CHANNEL_IN_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, channelConfig, encoding).coerceAtLeast(2048)

        var recorder: AudioRecord? = null
        try {
            recorder = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                channelConfig,
                encoding,
                minBuf * 2
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                return@withContext Result.failure(IllegalStateException("Microphone failed to initialize"))
            }

            stopPlayback()
            runCatching { importedFile().delete() }
            val outFile = referenceFile()
            val targetBytes = sampleRate * 2 * durationSec.coerceIn(3, 10)
            val buf = ByteArray(minBuf)
            var totalWritten = 0

            FileOutputStream(outFile).use { fos ->
                // Write placeholder 44-byte WAV header
                fos.write(ByteArray(44))
                recorder.startRecording()
                while (totalWritten < targetBytes) {
                    val toRead = minOf(buf.size, targetBytes - totalWritten)
                    val read = recorder.read(buf, 0, toRead)
                    if (read > 0) {
                        fos.write(buf, 0, read)
                        totalWritten += read
                    } else if (read < 0) {
                        break
                    }
                }
                fos.flush()
            }
            patchWavHeader(outFile, totalWritten, sampleRate, 1, 16)
            Result.success(outFile)
        } catch (e: Throwable) {
            Result.failure(e)
        } finally {
            try { recorder?.stop() } catch (_: Throwable) {}
            try { recorder?.release() } catch (_: Throwable) {}
        }
    }

    fun playSample(onComplete: () -> Unit = {}): Result<Unit> {
        val file = activeSampleFile() ?: return Result.failure(IllegalStateException("No reference voice sample saved"))
        stopPlayback()
        return try {
            val mp = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                prepare()
                setOnCompletionListener {
                    stopPlayback()
                    onComplete()
                }
                setOnErrorListener { _, _, _ ->
                    stopPlayback()
                    onComplete()
                    true
                }
                start()
            }
            previewPlayer = mp
            Result.success(Unit)
        } catch (e: Throwable) {
            stopPlayback()
            Result.failure(e)
        }
    }

    fun stopPlayback() {
        val old = previewPlayer
        previewPlayer = null
        if (old != null) {
            try { old.stop() } catch (_: Throwable) {}
            try { old.release() } catch (_: Throwable) {}
        }
    }

    private fun patchWavHeader(file: File, pcmBytes: Int, sampleRate: Int, channels: Int, bits: Int) {
        val byteRate = sampleRate * channels * (bits / 8)
        val blockAlign = (channels * (bits / 8)).toShort()
        val totalDataLen = pcmBytes + 36
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.writeBytes("RIFF")
            raf.writeIntLE(totalDataLen)
            raf.writeBytes("WAVE")
            raf.writeBytes("fmt ")
            raf.writeIntLE(16)
            raf.writeShortLE(1)
            raf.writeShortLE(channels.toShort())
            raf.writeIntLE(sampleRate)
            raf.writeIntLE(byteRate)
            raf.writeShortLE(blockAlign)
            raf.writeShortLE(bits.toShort())
            raf.writeBytes("data")
            raf.writeIntLE(pcmBytes)
        }
    }

    private fun RandomAccessFile.writeIntLE(v: Int) {
        write(v and 0xFF)
        write((v ushr 8) and 0xFF)
        write((v ushr 16) and 0xFF)
        write((v ushr 24) and 0xFF)
    }

    private fun RandomAccessFile.writeShortLE(v: Short) {
        write(v.toInt() and 0xFF)
        write((v.toInt() ushr 8) and 0xFF)
    }
}
