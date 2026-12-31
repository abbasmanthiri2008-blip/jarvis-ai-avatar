package com.kvt.jarvis.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

/**
 * Reliable Tamil + English speech recognizer for the Video Call center mic & Chat mic.
 *
 * Fixes the common Android failure where `createOnDeviceSpeechRecognizer` fails silently
 * on phones without an offline Google Tamil pack or when called off the main thread:
 * - Always executes on the Main Looper.
 * - Exposes live `onListeningChanged(Boolean)` and `onRmsChanged(Float)` UI state.
 * - Attempts strict on-device recognition first when available, then falls back cleanly
 *   to standard Android SpeechRecognizer (explicit user tap only — never background!).
 * - Provides [createSystemVoiceIntent] fallback for OEM ROMs (Vivo/Xiaomi) that require
 *   the system voice dialog activity.
 */
class OnDeviceTamilStt(
    private val context: Context,
    private val onResult: (String) -> Unit,
    private val onStatus: (String) -> Unit,
    private val onListeningChanged: (Boolean) -> Unit = {},
    private val onRmsChanged: (Float) -> Unit = {},
    private val onNeedsSystemFallback: (() -> Unit)? = null
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    @Volatile private var listening = false
    private var triedStandardFallback = false

    fun isListening(): Boolean = listening

    fun start(preferOffline: Boolean = true) {
        mainHandler.post {
            triedStandardFallback = false
            startInternal(useOnDevice = preferOffline && canUseOnDevice())
        }
    }

    fun stop() {
        mainHandler.post {
            try { recognizer?.stopListening() } catch (_: Throwable) {}
            try { recognizer?.cancel() } catch (_: Throwable) {}
            setListening(false)
            onStatus("Mic stopped")
        }
    }

    private fun canUseOnDevice(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    private fun setListening(active: Boolean) {
        listening = active
        onListeningChanged(active)
        if (!active) onRmsChanged(0f)
    }

    private fun startInternal(useOnDevice: Boolean) {
        try {
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Throwable) {}
        recognizer = null

        val standardAvailable = SpeechRecognizer.isRecognitionAvailable(context)
        if (!useOnDevice && !standardAvailable) {
            setListening(false)
            onStatus("No speech recognition service found — opening system voice prompt…")
            onNeedsSystemFallback?.invoke()
            return
        }

        val activeRecognizer = try {
            if (useOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context)
            }
        } catch (_: Throwable) {
            if (useOnDevice && !triedStandardFallback && standardAvailable) {
                triedStandardFallback = true
                startInternal(useOnDevice = false)
                return
            }
            setListening(false)
            onStatus("Speech service unavailable")
            onNeedsSystemFallback?.invoke()
            return
        }

        recognizer = activeRecognizer
        activeRecognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                setListening(true)
                onStatus(if (useOnDevice) "கேட்கிறேன் (Offline)… பேசுங்கள்" else "கேட்கிறேன்… பேசுங்கள்")
            }

            override fun onBeginningOfSpeech() {
                setListening(true)
                onStatus("பேசுங்கள்… (Listening)")
            }

            override fun onRmsChanged(rmsdB: Float) {
                val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                onRmsChanged(normalized)
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                onStatus("பேச்சை புரிந்துகொள்கிறேன்…")
            }

            override fun onError(error: Int) {
                // Auto-fallback from offline recognizer to standard recognizer on language/service errors
                val recoverableWithStandard = useOnDevice && !triedStandardFallback && error in setOf(
                    SpeechRecognizer.ERROR_CLIENT,
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_SERVER
                )
                if (recoverableWithStandard) {
                    triedStandardFallback = true
                    onStatus("Switching to standard Tamil voice recognizer…")
                    startInternal(useOnDevice = false)
                    return
                }

                // If even background SpeechRecognizer fails with client/busy error on OEM ROMs, offer system dialog
                if (!useOnDevice && error == SpeechRecognizer.ERROR_CLIENT && onNeedsSystemFallback != null) {
                    setListening(false)
                    onStatus("Opening system voice mic…")
                    onNeedsSystemFallback.invoke()
                    return
                }

                setListening(false)
                onStatus(humanReadableError(error))
            }

            override fun onResults(results: Bundle?) {
                setListening(false)
                val text = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty().trim()
                if (text.isNotBlank()) onResult(text)
                else onStatus("குரல் புரியவில்லை. மீண்டும் தட்டி பேசுங்கள்.")
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty().trim()
                if (partial.isNotBlank()) onStatus("… $partial")
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale("ta", "IN").toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, Locale("ta", "IN").toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, useOnDevice)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }

        try {
            setListening(true)
            onStatus("Starting mic…")
            activeRecognizer.startListening(intent)
        } catch (e: Throwable) {
            if (useOnDevice && !triedStandardFallback) {
                triedStandardFallback = true
                startInternal(useOnDevice = false)
            } else {
                setListening(false)
                onStatus("Mic error: ${e.message ?: "failed to start"}")
                onNeedsSystemFallback?.invoke()
            }
        }
    }

    fun destroy() {
        mainHandler.post {
            setListening(false)
            try { recognizer?.cancel() } catch (_: Throwable) {}
            try { recognizer?.destroy() } catch (_: Throwable) {}
            recognizer = null
        }
    }

    companion object {
        fun createSystemVoiceIntent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ta-IN")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "தமிழில் அல்லது ஆங்கிலத்தில் பேசுங்கள்…")
        }

        private fun humanReadableError(error: Int): String = when (error) {
            SpeechRecognizer.ERROR_AUDIO -> "Audio recording error — check mic isn't used by another app."
            SpeechRecognizer.ERROR_CLIENT -> "Speech client busy — tap mic again."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required."
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                "Network unavailable for online speech. Install offline Tamil speech pack in Settings."
            SpeechRecognizer.ERROR_NO_MATCH -> "குரல் புரியவில்லை. மீண்டும் தெளிவாக பேசுங்கள்."
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer busy — wait 1s and tap again."
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech heard — tap mic and speak."
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                "Tamil speech pack not installed on device."
            else -> "Speech error ($error) — tap mic to retry."
        }
    }
}
