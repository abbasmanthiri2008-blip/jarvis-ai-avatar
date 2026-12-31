package com.kvt.jarvis.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * Crash-proof Tamil + English speech recognizer for the Video Call center mic & Chat mic.
 *
 * Fixes Android OEM crashes when tapping the mic button:
 * - Verifies `RECORD_AUDIO` permission before touching SpeechRecognizer.
 * - Wraps `isOnDeviceRecognitionAvailable` / `isRecognitionAvailable` / `create*` / `startListening`
 *   and every `RecognitionListener` callback in `try/catch (Throwable)`.
 * - NEVER calls `cancel()`/`destroy()` synchronously inside `onError()` (which crashes binder
 *   callbacks on Samsung/Xiaomi/Vivo/Realme/Android 12-16) — always posts fallback asynchronously
 *   with a monotonic `sessionId` guard.
 * - Falls back cleanly: on-device recognizer -> standard SpeechRecognizer -> system voice dialog.
 */
class OnDeviceTamilStt(
    private val context: Context,
    private val onResult: (String) -> Unit,
    private val onStatus: (String) -> Unit,
    private val onListeningChanged: (Boolean) -> Unit = {},
    private val onRmsChanged: (Float) -> Unit = {},
    private val onNeedsSystemFallback: (() -> Unit)? = null
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    @Volatile private var listening = false
    private var triedStandardFallback = false
    private var sessionId = 0L
    private var pendingFallback: Runnable? = null

    fun isListening(): Boolean = listening

    fun start(preferOffline: Boolean = false) {
        // Immediate UI feedback before posting to SpeechRecognizer binder thread
        setListening(true)
        onStatus("Listening… Speak now")
        mainHandler.post {
            try {
                if (!hasRecordAudioPermission()) {
                    setListening(false)
                    onStatus("Microphone permission required — allow Mic access and tap again.")
                    return@post
                }
                cancelPendingFallback()
                triedStandardFallback = false
                val useOnDevice = preferOffline && canUseOnDeviceSafe()
                startInternal(useOnDevice = useOnDevice, isFallbackStep = false)
            } catch (e: Throwable) {
                setListening(false)
                onStatus("Mic could not start: ${e.message ?: e::class.simpleName}")
                triggerSystemFallbackSafe()
            }
        }
    }

    fun stop() {
        mainHandler.post {
            sessionId++
            cancelPendingFallback()
            val old = recognizer
            recognizer = null
            setListening(false)
            try { old?.stopListening() } catch (_: Throwable) {}
            try { old?.cancel() } catch (_: Throwable) {}
            try { old?.destroy() } catch (_: Throwable) {}
            onStatus("Mic stopped")
        }
    }

    private fun hasRecordAudioPermission(): Boolean = try {
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    private fun canUseOnDeviceSafe(): Boolean = try {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)
    } catch (_: Throwable) {
        false
    }

    private fun isStandardAvailableSafe(): Boolean = try {
        SpeechRecognizer.isRecognitionAvailable(appContext)
    } catch (_: Throwable) {
        false
    }

    private fun cancelPendingFallback() {
        pendingFallback?.let { mainHandler.removeCallbacks(it) }
        pendingFallback = null
    }

    private fun scheduleAsyncFallback(expectedSession: Long, delayMs: Long = 160L, statusMessage: String) {
        cancelPendingFallback()
        val task = Runnable {
            if (sessionId != expectedSession) return@Runnable
            triedStandardFallback = true
            onStatus(statusMessage)
            startInternal(useOnDevice = false, isFallbackStep = true)
        }
        pendingFallback = task
        mainHandler.postDelayed(task, delayMs)
    }

    private fun triggerSystemFallbackSafe() {
        mainHandler.post {
            try {
                onNeedsSystemFallback?.invoke()
            } catch (_: Throwable) {
                onStatus("Voice input unavailable on this device — please type in Chat.")
            }
        }
    }

    private fun releaseRecognizerAsync(old: SpeechRecognizer?) {
        if (old == null) return
        mainHandler.post {
            try { old.cancel() } catch (_: Throwable) {}
            try { old.destroy() } catch (_: Throwable) {}
        }
    }

    private fun setListening(active: Boolean) {
        listening = active
        try {
            onListeningChanged(active)
            if (!active) onRmsChanged(0f)
        } catch (_: Throwable) {}
    }

    private fun startInternal(useOnDevice: Boolean, isFallbackStep: Boolean) {
        val currentSession = ++sessionId
        val previous = recognizer
        recognizer = null
        try { previous?.cancel() } catch (_: Throwable) {}
        try { previous?.destroy() } catch (_: Throwable) {}

        val standardAvailable = isStandardAvailableSafe()
        if (!useOnDevice && !standardAvailable) {
            setListening(false)
            onStatus("No speech service found — opening system voice mic…")
            triggerSystemFallbackSafe()
            return
        }

        val activeRecognizer = try {
            if (useOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
            } else {
                SpeechRecognizer.createSpeechRecognizer(appContext)
            }
        } catch (_: Throwable) {
            if (useOnDevice && !triedStandardFallback && standardAvailable) {
                scheduleAsyncFallback(
                    expectedSession = currentSession,
                    delayMs = 100L,
                    statusMessage = "Switching to standard Tamil voice recognizer…"
                )
                return
            }
            setListening(false)
            onStatus("Opening system voice mic…")
            triggerSystemFallbackSafe()
            return
        }

        recognizer = activeRecognizer
        try {
            activeRecognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (sessionId != currentSession) return
                    try {
                        setListening(true)
                        onStatus(if (useOnDevice) "கேட்கிறேன் (Offline)… பேசுங்கள்" else "கேட்கிறேன்… பேசுங்கள்")
                    } catch (_: Throwable) {}
                }

                override fun onBeginningOfSpeech() {
                    if (sessionId != currentSession) return
                    try {
                        setListening(true)
                        onStatus("பேசுங்கள்… (Listening)")
                    } catch (_: Throwable) {}
                }

                override fun onRmsChanged(rmsdB: Float) {
                    if (sessionId != currentSession) return
                    try {
                        val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                        onRmsChanged(normalized)
                    } catch (_: Throwable) {}
                }

                override fun onBufferReceived(buffer: ByteArray?) = Unit

                override fun onEndOfSpeech() {
                    if (sessionId != currentSession) return
                    try {
                        onStatus("பேச்சை புரிந்துகொள்கிறேன்…")
                    } catch (_: Throwable) {}
                }

                override fun onError(error: Int) {
                    if (sessionId != currentSession) return
                    try {
                        // Detach recognizer asynchronously — NEVER destroy inside its own binder callback!
                        val failed = recognizer
                        recognizer = null
                        releaseRecognizerAsync(failed)

                        val recoverableWithStandard = useOnDevice && !triedStandardFallback &&
                            standardAvailable && error in RECOVERABLE_ON_DEVICE_ERRORS
                        if (recoverableWithStandard) {
                            scheduleAsyncFallback(
                                expectedSession = currentSession,
                                delayMs = 60L,
                                statusMessage = "Switching to standard Tamil voice recognizer…"
                            )
                            return
                        }

                        // On OEM ROMs where background SpeechRecognizer fails, launch system voice dialog
                        if (!useOnDevice && !isFallbackStep && error in SYSTEM_FALLBACK_ERRORS && onNeedsSystemFallback != null) {
                            setListening(false)
                            onStatus("Opening system voice mic…")
                            triggerSystemFallbackSafe()
                            return
                        }
                        if (!useOnDevice && error == SpeechRecognizer.ERROR_CLIENT && onNeedsSystemFallback != null) {
                            setListening(false)
                            onStatus("Opening system voice mic…")
                            triggerSystemFallbackSafe()
                            return
                        }

                        setListening(false)
                        onStatus(humanReadableError(error))
                    } catch (_: Throwable) {
                        setListening(false)
                        onStatus("Mic error — tap again to retry.")
                    }
                }

                override fun onResults(results: Bundle?) {
                    if (sessionId != currentSession) return
                    try {
                        val finished = recognizer
                        recognizer = null
                        releaseRecognizerAsync(finished)
                        setListening(false)
                        val text = results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull().orEmpty().trim()
                        if (text.isNotBlank()) onResult(text)
                        else onStatus("குரல் புரியவில்லை. மீண்டும் தட்டி பேசுங்கள்.")
                    } catch (_: Throwable) {
                        setListening(false)
                        onStatus("Could not read voice result — please try again.")
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (sessionId != currentSession) return
                    try {
                        val partial = partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull().orEmpty().trim()
                        if (partial.isNotBlank()) onStatus("… $partial")
                    } catch (_: Throwable) {}
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
        } catch (_: Throwable) {
            val broken = recognizer
            recognizer = null
            releaseRecognizerAsync(broken)
            setListening(false)
            triggerSystemFallbackSafe()
            return
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale("ta", "IN").toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, Locale("ta", "IN").toLanguageTag())
            if (useOnDevice) {
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
        }

        try {
            setListening(true)
            onStatus("Starting mic…")
            activeRecognizer.startListening(intent)
        } catch (e: Throwable) {
            val failed = recognizer
            recognizer = null
            releaseRecognizerAsync(failed)
            if (useOnDevice && !triedStandardFallback && standardAvailable) {
                scheduleAsyncFallback(
                    expectedSession = currentSession,
                    delayMs = 180L,
                    statusMessage = "Switching to standard Tamil voice recognizer…"
                )
            } else {
                setListening(false)
                onStatus("Mic error: ${e.message ?: "failed to start"}")
                triggerSystemFallbackSafe()
            }
        }
    }

    fun destroy() {
        mainHandler.post {
            sessionId++
            cancelPendingFallback()
            setListening(false)
            val old = recognizer
            recognizer = null
            try { old?.cancel() } catch (_: Throwable) {}
            try { old?.destroy() } catch (_: Throwable) {}
        }
    }

    companion object {
        private val RECOVERABLE_ON_DEVICE_ERRORS = setOf(
            SpeechRecognizer.ERROR_CLIENT,
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_SERVER,
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS,
            SpeechRecognizer.ERROR_AUDIO
        )

        private val SYSTEM_FALLBACK_ERRORS = setOf(
            SpeechRecognizer.ERROR_CLIENT,
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY
        )

        fun createSystemVoiceIntent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ta-IN")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "தமிழில் அல்லது ஆங்கிலத்தில் பேசுங்கள்…")
        }

        fun canLaunchSystemVoice(context: Context): Boolean = try {
            createSystemVoiceIntent().resolveActivity(context.packageManager) != null
        } catch (_: Throwable) {
            false
        }

        fun humanReadableError(error: Int): String = when (error) {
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
