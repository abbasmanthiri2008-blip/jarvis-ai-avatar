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
 * Upgraded strict offline Tamil TTS engine.
 *
 * - Only selects installed offline voices (`!isNetworkConnectionRequired`), prioritizing Tamil (`ta`).
 * - Exposes all offline Tamil voices for selection in Avatar Studio.
 * - Uses `synthesizeToFile()` -> PCM WAV -> `AudioEnvelopeAnalyzer` + `MediaPlayer`
 *   so the avatar lip-sync clock locks tightly to the REAL audio playback position!
 * - Falls back cleanly to direct `tts.speak()` when an engine rejects WAV file synthesis.
 */
class TamilTts(
    context: Context,
    private val onStatus: (String) -> Unit,
    private val onVoicesLoaded: (List<TtsVoiceInfo>) -> Unit = {}
) : TextToSpeech.OnInitListener {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = TextToSpeech(appContext, this)
    private var mediaPlayer: MediaPlayer? = null
    private var ready = false
    private var availableVoices: List<Voice> = emptyList()
    private var selectedVoice: Voice? = null
    private var speechRate: Float = 0.96f
    private var speechPitch: Float = 1.0f

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            onStatus("TTS initialization failed")
            return
        }

        val engine = tts ?: return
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
            onStatus("Offline Tamil voice not installed. Install Tamil (India) offline voice in Android TTS settings.")
            return
        }

        selectedVoice = availableVoices.first()
        engine.voice = selectedVoice
        engine.setSpeechRate(speechRate)
        engine.setPitch(speechPitch)
        val languageResult = engine.setLanguage(Locale("ta", "IN"))
        ready = languageResult >= TextToSpeech.LANG_AVAILABLE
        onStatus(if (ready) "Offline Tamil voice ready (${availableVoices.size} available)" else "Tamil voice unavailable")
    }

    fun isReady(): Boolean = ready

    fun selectVoice(voiceName: String?, rate: Float, pitch: Float) {
        speechRate = rate.coerceIn(0.6f, 1.6f)
        speechPitch = pitch.coerceIn(0.7f, 1.35f)
        tts?.setSpeechRate(speechRate)
        tts?.setPitch(speechPitch)
        if (!voiceName.isNullOrBlank()) {
            availableVoices.firstOrNull { it.name == voiceName }?.let { match ->
                selectedVoice = match
                tts?.voice = match
            }
        }
    }

    /**
     * Synthesizes Tamil speech to a local app-private WAV file, extracts the real
     * RMS audio envelope, and plays it via MediaPlayer while exposing a monotonic
     * playback position clock for tight A/V lip synchronization.
     */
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
            onStatus("Offline Tamil TTS not installed — running visual phoneme preview only")
            onDone()
            return
        }

        val engine = tts ?: return
        stop()

        val cacheDir = File(appContext.cacheDir, "tts_sync").apply { mkdirs() }
        val wavFile = File(cacheDir, "jarvis_utt_${System.currentTimeMillis()}.wav")
        val utteranceId = "jarvis-sync-${System.currentTimeMillis()}"

        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit

            override fun onDone(id: String?) {
                if (id != utteranceId) return
                mainHandler.post {
                    if (wavFile.exists() && wavFile.length() > 44L) {
                        playSyncedWav(wavFile, onAudioReady, onDone)
                    } else {
                        // Engine didn't write WAV -> fallback direct speak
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
            mediaPlayer = player
            val durationMs = player.duration.toLong().coerceAtLeast(envelope?.durationMs ?: 0L)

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
                try {
                    if (mediaPlayer === player && player.isPlaying) player.currentPosition.toLong()
                    else durationMs
                } catch (_: IllegalStateException) {
                    durationMs
                }
            }
        } catch (e: Exception) {
            cleanupPlayer()
            onStatus("Synced playback error: ${e.message}")
            onDone()
        }
    }

    private fun speakDirectFallback(text: String, onDone: () -> Unit) {
        val engine = tts ?: run { onDone(); return }
        val uid = "jarvis-live-${System.currentTimeMillis()}"
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) { if (id == uid) mainHandler.post { onDone() } }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) { if (id == uid) mainHandler.post { onDone() } }
        })
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, uid)
    }

    fun speak(text: String) {
        val clean = EmotionContextAnalyzer.stripEmotionTag(text).trim()
        if (!ready || clean.isBlank()) {
            onStatus("Tamil offline TTS is not ready")
            return
        }
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "jarvis-${System.currentTimeMillis()}")
    }

    fun stop() {
        cleanupPlayer()
        try { tts?.stop() } catch (_: Throwable) {}
    }

    private fun cleanupPlayer() {
        try {
            mediaPlayer?.stop()
        } catch (_: Throwable) {}
        try {
            mediaPlayer?.release()
        } catch (_: Throwable) {}
        mediaPlayer = null
    }

    fun close() {
        stop()
        try { tts?.shutdown() } catch (_: Throwable) {}
        tts = null
        ready = false
    }
}
