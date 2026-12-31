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
 * Reliable, crash-proof Tamil-first TTS engine with graceful voice fallback.
 *
 * Priority order (so JARVIS actually SPEAKS out loud instead of staying mute!):
 *  1. Offline Tamil voice (`ta`, `!isNetworkConnectionRequired`) — best!
 *  2. Any installed Tamil voice (`ta`, e.g. Google TTS voice before offline download)
 *  3. Offline Indian/US English voice fallback (with honest notice to install Tamil voice pack)
 *
 * Guards `MediaPlayer` with `playerLock` so GL-thread clock reads never race with Main-thread release.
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
    @Volatile private var voiceTierLabel: String = "Checking…"
    private var availableVoices: List<Voice> = emptyList()
    private var selectedVoice: Voice? = null
    private var speechRate: Float = 0.96f
    private var speechPitch: Float = 1.0f

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            ready = false
            voiceTierLabel = "Unavailable"
            mainHandler.post { onStatus("TTS initialization failed") }
            return
        }

        val engine = tts ?: return
        try {
            val allVoices = engine.voices?.sortedByDescending { it.quality }.orEmpty()
            val tamilOffline = allVoices.filter { it.locale.language == "ta" && !it.isNetworkConnectionRequired }
            val tamilAny = allVoices.filter { it.locale.language == "ta" }
            val englishFallback = allVoices.filter {
                !it.isNetworkConnectionRequired && it.locale.language == "en"
            }.sortedByDescending { if (it.locale.country.equals("IN", true)) 1 else 0 }

            val chosenPool: List<Voice>
            val tierMsg: String
            when {
                tamilOffline.isNotEmpty() -> {
                    chosenPool = tamilOffline
                    voiceTierLabel = "Offline Tamil (${tamilOffline.size})"
                    tierMsg = "Offline Tamil voice ready (${tamilOffline.size} installed)"
                }
                tamilAny.isNotEmpty() -> {
                    chosenPool = tamilAny
                    voiceTierLabel = "Tamil Voice (${tamilAny.size})"
                    tierMsg = "Tamil voice ready (download offline pack in TTS settings for zero-data speech)"
                }
                englishFallback.isNotEmpty() -> {
                    chosenPool = englishFallback.take(4)
                    voiceTierLabel = "English Fallback"
                    tierMsg = "Using English fallback voice — install Tamil (India) voice in Android TTS settings for Tamil speech."
                }
                else -> {
                    chosenPool = emptyList()
                    voiceTierLabel = "Missing"
                    tierMsg = "No TTS voice installed. Open Permissions → TTS Settings to install Tamil (India)."
                }
            }

            availableVoices = chosenPool
            val infoList = availableVoices.map { v ->
                val qLabel = when {
                    v.quality >= Voice.QUALITY_VERY_HIGH -> "Studio"
                    v.quality >= Voice.QUALITY_HIGH -> "High"
                    else -> "Standard"
                }
                val netTag = if (v.isNetworkConnectionRequired) " • Net" else ""
                TtsVoiceInfo(
                    name = v.name,
                    label = "${v.locale.displayName} • $qLabel$netTag",
                    language = v.locale.toLanguageTag(),
                    quality = v.quality
                )
            }
            mainHandler.post { onVoicesLoaded(infoList) }

            if (availableVoices.isEmpty()) {
                // Still attempt default system locale as last-chance spoken voice
                val langRes = try { engine.setLanguage(Locale("ta", "IN")) } catch (_: Throwable) { TextToSpeech.LANG_NOT_SUPPORTED }
                ready = langRes >= TextToSpeech.LANG_AVAILABLE
                mainHandler.post { onStatus(if (ready) "System Tamil TTS ready" else tierMsg) }
                return
            }

            selectedVoice = availableVoices.first()
            try { engine.voice = selectedVoice } catch (_: Throwable) {}
            try { engine.setSpeechRate(speechRate) } catch (_: Throwable) {}
            try { engine.setPitch(speechPitch) } catch (_: Throwable) {}
            if (tamilAny.isNotEmpty()) {
                try { engine.setLanguage(Locale("ta", "IN")) } catch (_: Throwable) {}
            } else {
                try { engine.setLanguage(selectedVoice?.locale ?: Locale("en", "IN")) } catch (_: Throwable) {}
            }
            ready = true
            mainHandler.post { onStatus(tierMsg) }
        } catch (e: Throwable) {
            ready = false
            voiceTierLabel = "Error"
            mainHandler.post { onStatus("TTS setup error: ${e.message ?: "unknown"}") }
        }
    }

    fun isReady(): Boolean = ready

    fun getVoiceTierLabel(): String = voiceTierLabel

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
            mainHandler.post { onStatus("No TTS voice ready — install Tamil voice in System → Permissions") }
            onDone()
            return
        }

        val engine = tts ?: run { onDone(); return }
        stop()

        val cacheDir = File(appContext.cacheDir, "tts_sync").apply {
            mkdirs()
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
            mainHandler.post { onStatus("TTS voice is not ready") }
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
