package com.kvt.jarvis.voice

import android.content.Context
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.kvt.jarvis.avatar.AudioEnvelope
import com.kvt.jarvis.avatar.AudioEnvelopeAnalyzer
import com.kvt.jarvis.avatar.EmotionContextAnalyzer
import java.io.File
import java.util.Locale

data class TtsVoiceInfo(
    val name: String,
    val label: String,
    val language: String,
    val quality: Int
)

/**
 * Crash-proof strict offline Tamil TTS engine.
 *
 * - Only selects installed offline voices (`!isNetworkConnectionRequired`), prioritizing Tamil (`ta`).
 * - Guards `MediaPlayer` with `playerLock` so GL-thread lip-sync clock polling can never race
 *   with Main-thread stop/release.
 * - Guards all Android TTS engine calls against vendor ROM exceptions.
 * - Prunes stale synthesized WAV files in cache automatically.
 */
class TamilTts(
    context: Context,
    private val onStatus: (String) -> Unit,
    private val onVoicesLoaded: (List<TtsVoiceInfo>) -> Unit = {}
) : TextToSpeech.OnInitListener {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val playerLock = Any()
    private var tts: TextToSpeech? = try {
        TextToSpeech(appContext, this)
    } catch (e: Throwable) {
        mainHandler.post { onStatus("TTS unavailable: ${e.message ?: "init failed"}") }
        null
    }
    private var mediaPlayer: MediaPlayer? = null
    @Volatile private var ready = false
    private var availableVoices: List<Voice> = emptyList()
    private var selectedVoice: Voice? = null
    private var speechRate: Float = 0.96f
    private var speechPitch: Float = 1.0f

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            ready = false
            mainHandler.post { onStatus("TTS initialization failed") }
            return
        }

        val engine = tts ?: return
        try {
            val allOffline = engine.voices
                ?.filter { !it.isNetworkConnectionRequired }
                ?.sortedByDescending { it.quality }
                .orEmpty()

            val tamilOffline = allOffline.filter { it.locale.language == "ta" }
            availableVoices = if (tamilOffline.isNotEmpty()) tamilOffline else emptyList()

            val infoList = availableVoices.map { v ->
                val qLabel = when {
                    v.quality >= Voice.QUALITY_VERY_HIGH -> "Studio"
                    v.quality >= Voice.QUALITY_HIGH -> "High"
                    else -> "Standard"
                }
                TtsVoiceInfo(
                    name = v.name,
                    label = "${v.locale.displayName} • $qLabel",
                    language = v.locale.toLanguageTag(),
                    quality = v.quality
                )
            }
            mainHandler.post { onVoicesLoaded(infoList) }

            if (availableVoices.isEmpty()) {
                ready = false
                mainHandler.post {
                    onStatus("Offline Tamil voice not installed. Install Tamil (India) offline voice in Android TTS settings.")
                }
                return
            }

            selectedVoice = availableVoices.first()
            try { engine.voice = selectedVoice } catch (_: Throwable) {}
            try { engine.setSpeechRate(speechRate) } catch (_: Throwable) {}
            try { engine.setPitch(speechPitch) } catch (_: Throwable) {}
            val languageResult = try {
                engine.setLanguage(Locale("ta", "IN"))
            } catch (_: Throwable) {
                TextToSpeech.LANG_NOT_SUPPORTED
            }
            ready = languageResult >= TextToSpeech.LANG_AVAILABLE
            val msg = if (ready) "Offline Tamil voice ready (${availableVoices.size} available)" else "Tamil voice unavailable"
            mainHandler.post { onStatus(msg) }
        } catch (e: Throwable) {
            ready = false
            mainHandler.post { onStatus("TTS setup error: ${e.message ?: "unknown"}") }
        }
    }

    fun isReady(): Boolean = ready

    fun selectVoice(voiceName: String?, rate: Float, pitch: Float) {
        speechRate = rate.coerceIn(0.6f, 1.6f)
        speechPitch = pitch.coerceIn(0.7f, 1.35f)
        try { tts?.setSpeechRate(speechRate) } catch (_: Throwable) {}
        try { tts?.setPitch(speechPitch) } catch (_: Throwable) {}
        if (!voiceName.isNullOrBlank()) {
            availableVoices.firstOrNull { it.name == voiceName }?.let { match ->
                selectedVoice = match
                try { tts?.voice = match } catch (_: Throwable) {}
            }
        }
    }

    fun speakSynced(
        rawText: String,
        onAudioReady: (durationMs: Long, envelope: AudioEnvelope?, wavFile: File?, clockProvider: () -> Long) -> Unit,
        onDone: () -> Unit
    ) {
        val text = EmotionContextAnalyzer.stripEmotionTag(rawText).trim()
        if (text.isBlank()) {
            onDone()
            return
        }
        if (!ready) {
            mainHandler.post { onStatus("Offline Tamil TTS not installed — running visual phoneme preview only") }
            onDone()
            return
        }

        val engine = tts ?: run { onDone(); return }
        stop()

        val cacheDir = File(appContext.cacheDir, "tts_sync").apply {
            mkdirs()
            // Prune stale wav files so cache stays tiny
            listFiles()?.filter { it.name.endsWith(".wav") }?.forEach {
                try { it.delete() } catch (_: Throwable) {}
            }
        }
        val wavFile = File(cacheDir, "jarvis_utt_${System.currentTimeMillis()}.wav")
        val utteranceId = "jarvis-sync-${System.currentTimeMillis()}"

        try {
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit

                override fun onDone(id: String?) {
                    if (id != utteranceId) return
                    mainHandler.post {
                        if (wavFile.exists() && wavFile.length() > 44L) {
                            playSyncedWav(wavFile, onAudioReady, onDone)
                        } else {
                            speakDirectFallback(text, onDone)
                        }
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) {
                    if (id != utteranceId) return
                    mainHandler.post { speakDirectFallback(text, onDone) }
                }

                override fun onError(id: String?, errorCode: Int) {
                    if (id != utteranceId) return
                    mainHandler.post { speakDirectFallback(text, onDone) }
                }
            })

            val result = engine.synthesizeToFile(text, null, wavFile, utteranceId)
            if (result != TextToSpeech.SUCCESS) {
                speakDirectFallback(text, onDone)
            }
        } catch (_: Throwable) {
            speakDirectFallback(text, onDone)
        }
    }

    private fun playSyncedWav(
        wavFile: File,
        onAudioReady: (durationMs: Long, envelope: AudioEnvelope?, wavFile: File?, clockProvider: () -> Long) -> Unit,
        onDone: () -> Unit
    ) {
        try {
            val envelope = AudioEnvelopeAnalyzer.analyzeWav(wavFile, frameStepMs = 20)
            val player = MediaPlayer().apply {
                setDataSource(wavFile.absolutePath)
                prepare()
            }
            val durationMs = player.duration.toLong().coerceAtLeast(envelope?.durationMs ?: 0L)

            synchronized(playerLock) {
                cleanupPlayerLocked()
                mediaPlayer = player
            }

            player.setOnCompletionListener {
                cleanupPlayer()
                onDone()
            }
            player.setOnErrorListener { _, _, _ ->
                cleanupPlayer()
                onDone()
                true
            }
            player.start()

            onAudioReady(durationMs, envelope, wavFile) {
                synchronized(playerLock) {
                    val active = mediaPlayer
                    if (active === player) {
                        try {
                            if (active.isPlaying) active.currentPosition.toLong() else durationMs
                        } catch (_: Throwable) {
                            durationMs
                        }
                    } else {
                        durationMs
                    }
                }
            }
        } catch (e: Throwable) {
            cleanupPlayer()
            mainHandler.post { onStatus("Synced playback error: ${e.message ?: "unknown"}") }
            onDone()
        }
    }

    private fun speakDirectFallback(text: String, onDone: () -> Unit) {
        val engine = tts ?: run { onDone(); return }
        val uid = "jarvis-live-${System.currentTimeMillis()}"
        try {
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) { if (id == uid) mainHandler.post { onDone() } }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { if (id == uid) mainHandler.post { onDone() } }
            })
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, uid)
        } catch (_: Throwable) {
            mainHandler.post { onDone() }
        }
    }

    fun speak(text: String) {
        val clean = EmotionContextAnalyzer.stripEmotionTag(text).trim()
        if (!ready || clean.isBlank()) {
            mainHandler.post { onStatus("Tamil offline TTS is not ready") }
            return
        }
        try {
            tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "jarvis-${System.currentTimeMillis()}")
        } catch (_: Throwable) {}
    }

    fun stop() {
        cleanupPlayer()
        try { tts?.stop() } catch (_: Throwable) {}
    }

    private fun cleanupPlayer() {
        synchronized(playerLock) {
            cleanupPlayerLocked()
        }
    }

    private fun cleanupPlayerLocked() {
        val old = mediaPlayer
        mediaPlayer = null
        if (old != null) {
            try { old.stop() } catch (_: Throwable) {}
            try { old.release() } catch (_: Throwable) {}
        }
    }

    fun close() {
        stop()
        try { tts?.shutdown() } catch (_: Throwable) {}
        tts = null
        ready = false
    }
}
