package com.kvt.jarvis.voice

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

enum class GeminiLiveStatus {
    DISCONNECTED,
    CONNECTING,
    LISTENING,
    USER_SPEAKING,
    SPEAKING,
    ERROR
}

data class GeminiLiveVoiceState(
    val status: GeminiLiveStatus = GeminiLiveStatus.DISCONNECTED,
    val muted: Boolean = false,
    val voiceName: String = "Aoede",
    val statusMessage: String = "Tap Start Live Voice (uses your Gemini API key)"
) {
    val isActive: Boolean
        get() = status == GeminiLiveStatus.CONNECTING ||
            status == GeminiLiveStatus.LISTENING ||
            status == GeminiLiveStatus.USER_SPEAKING ||
            status == GeminiLiveStatus.SPEAKING
}

/**
 * Real-time bidirectional voice manager using Google's Gemini Multimodal Live API
 * over WebSocket (ported & hardened from jeshinjs/Jarvis_android_Assistant).
 *
 * - 16 kHz PCM mono microphone capture with AcousticEchoCanceler & NoiseSuppressor
 * - 24 kHz PCM mono streaming AudioTrack playback
 * - Automatic barge-in playback flush when the user interrupts JARVIS
 * - Uses only the user's Keystore-stored Gemini API key (zero hardcoded keys)
 */
class GeminiLiveManager {

    private val tag = "GeminiLiveManager"
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    private val _state = MutableStateFlow(GeminiLiveVoiceState())
    val state: StateFlow<GeminiLiveVoiceState> = _state.asStateFlow()

    private val httpClient = OkHttpClient.Builder()
        .pingInterval(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private var webSocket: WebSocket? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var recordingJob: Job? = null
    private var playbackJob: Job? = null

    private val audioPlaybackChannel = Channel<ByteArray>(Channel.UNLIMITED)

    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null

    private val sampleRateIn = 16000
    private val channelConfigIn = AudioFormat.CHANNEL_IN_MONO
    private val audioFormatIn = AudioFormat.ENCODING_PCM_16BIT

    private val sampleRateOut = 24000
    private val channelConfigOut = AudioFormat.CHANNEL_OUT_MONO
    private val audioFormatOut = AudioFormat.ENCODING_PCM_16BIT

    fun connect(apiKey: String, voiceName: String = "Aoede") {
        val cleanKey = apiKey.trim()
        val chosenVoice = voiceName.takeIf { it in AVAILABLE_VOICES } ?: "Aoede"

        if (_state.value.isActive) return
        if (cleanKey.isBlank()) {
            _state.value = GeminiLiveVoiceState(
                status = GeminiLiveStatus.ERROR,
                voiceName = chosenVoice,
                statusMessage = "Gemini API key is required for Live Voice."
            )
            return
        }

        _state.value = GeminiLiveVoiceState(
            status = GeminiLiveStatus.CONNECTING,
            muted = false,
            voiceName = chosenVoice,
            statusMessage = "Connecting to Gemini Live ($chosenVoice)…"
        )

        initAudioTrack()
        startPlaybackConsumer()

        val url =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1alpha.GenerativeService.BidiGenerateContent?key=$cleanKey"
        val request = Request.Builder().url(url).build()

        webSocket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                Log.i(tag, "WebSocket opened; sending Gemini Live setup")
                sendSetupMessage(ws, chosenVoice)
            }

            override fun onMessage(ws: WebSocket, text: String) {
                handleIncomingMessage(text)
            }

            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                handleIncomingMessage(bytes.utf8())
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                Log.e(tag, "Gemini Live WebSocket failure: ${t.message}")
                cleanupAudio()
                _state.value = _state.value.copy(
                    status = GeminiLiveStatus.ERROR,
                    statusMessage = t.localizedMessage ?: "Live voice connection failed"
                )
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                Log.i(tag, "Gemini Live WebSocket closed ($code): $reason")
                cleanupAudio()
                _state.value = if (code != 1000 && code != 1001) {
                    _state.value.copy(
                        status = GeminiLiveStatus.ERROR,
                        statusMessage = "Disconnected ($code): ${reason.ifBlank { "check API key / model" }}"
                    )
                } else {
                    _state.value.copy(
                        status = GeminiLiveStatus.DISCONNECTED,
                        statusMessage = "Disconnected"
                    )
                }
            }
        })
    }

    private fun sendSetupMessage(ws: WebSocket, voiceName: String) {
        try {
            val setupJson = JSONObject().apply {
                put("setup", JSONObject().apply {
                    put("model", DEFAULT_LIVE_MODEL)
                    put("generationConfig", JSONObject().apply {
                        put("responseModalities", JSONArray().apply { put("AUDIO") })
                        put("speechConfig", JSONObject().apply {
                            put("voiceConfig", JSONObject().apply {
                                put("prebuiltVoiceConfig", JSONObject().apply {
                                    put("voiceName", voiceName)
                                })
                            })
                        })
                    })
                    put("systemInstruction", JSONObject().apply {
                        put("parts", JSONArray().apply {
                            put(JSONObject().apply {
                                put(
                                    "text",
                                    "You are JARVIS, an intelligent, witty, concise real-time voice AI assistant. " +
                                        "Reply naturally in the user's language (English or Tamil) in 1 to 3 brief sentences. " +
                                        "Do not read markdown aloud."
                                )
                            })
                        })
                    })
                })
            }
            ws.send(setupJson.toString())
        } catch (e: Exception) {
            Log.e(tag, "Failed sending Gemini Live setup", e)
        }
    }

    private fun handleIncomingMessage(text: String) {
        try {
            val json = JSONObject(text)
            if (json.has("setupComplete")) {
                _state.value = _state.value.copy(
                    status = GeminiLiveStatus.LISTENING,
                    statusMessage = "ONLINE // LISTENING (${_state.value.voiceName})"
                )
                startAudioRecording()
                return
            }

            if (json.has("serverContent")) {
                val serverContent = json.getJSONObject("serverContent")
                if (serverContent.optBoolean("interrupted", false)) {
                    flushAudioPlayback()
                    _state.value = _state.value.copy(
                        status = GeminiLiveStatus.LISTENING,
                        statusMessage = "ONLINE // LISTENING"
                    )
                    return
                }

                if (serverContent.has("modelTurn")) {
                    val parts = serverContent.getJSONObject("modelTurn").optJSONArray("parts")
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            val part = parts.optJSONObject(i) ?: continue
                            val inlineData = part.optJSONObject("inlineData") ?: continue
                            val base64Data = inlineData.optString("data")
                            if (base64Data.isNotBlank()) {
                                val audioBytes = Base64.decode(base64Data, Base64.DEFAULT)
                                audioPlaybackChannel.trySend(audioBytes)
                                _state.value = _state.value.copy(
                                    status = GeminiLiveStatus.SPEAKING,
                                    statusMessage = "JARVIS speaking…"
                                )
                            }
                        }
                    }
                }

                if (serverContent.optBoolean("turnComplete", false)) {
                    if (_state.value.status == GeminiLiveStatus.SPEAKING) {
                        _state.value = _state.value.copy(
                            status = GeminiLiveStatus.LISTENING,
                            statusMessage = "ONLINE // LISTENING"
                        )
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(tag, "Error parsing Gemini Live message", e)
        }
    }

    private fun initAudioTrack() {
        val minBufferSize = AudioTrack.getMinBufferSize(sampleRateOut, channelConfigOut, audioFormatOut)
            .coerceAtLeast(4800)
        audioTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(audioFormatOut)
                    .setSampleRate(sampleRateOut)
                    .setChannelMask(channelConfigOut)
                    .build()
            )
            .setBufferSizeInBytes(minBufferSize * 4)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        audioTrack?.play()
    }

    private fun startPlaybackConsumer() {
        playbackJob?.cancel()
        playbackJob = scope.launch(Dispatchers.IO) {
            for (chunk in audioPlaybackChannel) {
                if (!isActive) break
                val track = audioTrack ?: continue
                try {
                    track.write(chunk, 0, chunk.size)
                } catch (e: Exception) {
                    Log.e(tag, "AudioTrack write error", e)
                }
            }
        }
    }

    private fun flushAudioPlayback() {
        try {
            while (audioPlaybackChannel.tryReceive().isSuccess) {
                // drain buffered chunks on barge-in
            }
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.play()
        } catch (e: Exception) {
            Log.e(tag, "Error flushing AudioTrack", e)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startAudioRecording() {
        recordingJob?.cancel()
        recordingJob = scope.launch(Dispatchers.IO) {
            val minBufferSize = AudioRecord.getMinBufferSize(sampleRateIn, channelConfigIn, audioFormatIn)
            if (minBufferSize <= 0) {
                _state.value = _state.value.copy(
                    status = GeminiLiveStatus.ERROR,
                    statusMessage = "AudioRecord unavailable on this device."
                )
                return@launch
            }
            val bufferSize = minBufferSize.coerceAtLeast(3200)
            val record = try {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    sampleRateIn,
                    channelConfigIn,
                    audioFormatIn,
                    bufferSize
                )
            } catch (e: SecurityException) {
                _state.value = _state.value.copy(
                    status = GeminiLiveStatus.ERROR,
                    statusMessage = "Microphone permission required. Grant it in Permissions."
                )
                return@launch
            } catch (e: Throwable) {
                _state.value = _state.value.copy(
                    status = GeminiLiveStatus.ERROR,
                    statusMessage = "Mic init failed: ${e.message ?: "unknown"}"
                )
                return@launch
            }
            audioRecord = record

            runCatching {
                if (AcousticEchoCanceler.isAvailable()) {
                    echoCanceler = AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true }
                }
                if (NoiseSuppressor.isAvailable()) {
                    noiseSuppressor = NoiseSuppressor.create(record.audioSessionId)?.apply { enabled = true }
                }
            }

            try {
                record.startRecording()
            } catch (e: Throwable) {
                _state.value = _state.value.copy(
                    status = GeminiLiveStatus.ERROR,
                    statusMessage = "Mic start failed: ${e.message ?: "busy"}"
                )
                return@launch
            }

            val audioBuffer = ByteArray(bufferSize)
            while (isActive && record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                val bytesRead = record.read(audioBuffer, 0, audioBuffer.size)
                val current = _state.value
                val isSpeaking = current.status == GeminiLiveStatus.SPEAKING

                if (bytesRead > 0 && !current.muted) {
                    var maxAmplitude = 0
                    var i = 0
                    while (i + 1 < bytesRead) {
                        val sample = (audioBuffer[i + 1].toInt() shl 8) or (audioBuffer[i].toInt() and 0xFF)
                        val abs = kotlin.math.abs(sample.toShort().toInt())
                        if (abs > maxAmplitude) maxAmplitude = abs
                        i += 2
                    }

                    if (maxAmplitude > 2500) {
                        if (current.status == GeminiLiveStatus.LISTENING) {
                            _state.value = current.copy(
                                status = GeminiLiveStatus.USER_SPEAKING,
                                statusMessage = "Listening to you…"
                            )
                        }
                    } else if (current.status == GeminiLiveStatus.USER_SPEAKING) {
                        _state.value = current.copy(
                            status = GeminiLiveStatus.LISTENING,
                            statusMessage = "ONLINE // LISTENING"
                        )
                    }

                    if (!isSpeaking && (webSocket?.queueSize() ?: 0L) < 64L * 1024L) {
                        val base64Pcm = Base64.encodeToString(audioBuffer, 0, bytesRead, Base64.NO_WRAP)
                        val payload = JSONObject().apply {
                            put("realtimeInput", JSONObject().apply {
                                put("mediaChunks", JSONArray().apply {
                                    put(JSONObject().apply {
                                        put("mimeType", "audio/pcm;rate=$sampleRateIn")
                                        put("data", base64Pcm)
                                    })
                                })
                            })
                        }
                        webSocket?.send(payload.toString())
                    }
                }
            }
        }
    }

    fun toggleMute() {
        val next = !_state.value.muted
        _state.value = _state.value.copy(
            muted = next,
            statusMessage = if (next) "Gemini Live Mic Muted" else "ONLINE // LISTENING"
        )
    }

    fun disconnect() {
        try {
            webSocket?.close(1000, "User disconnected")
            webSocket = null
        } catch (e: Exception) {
            Log.e(tag, "Error closing Gemini Live WebSocket", e)
        }
        cleanupAudio()
        _state.value = _state.value.copy(
            status = GeminiLiveStatus.DISCONNECTED,
            muted = false,
            statusMessage = "Disconnected"
        )
    }

    fun release() {
        disconnect()
        scope.cancel()
    }

    private fun cleanupAudio() {
        try {
            recordingJob?.cancel()
            recordingJob = null
            playbackJob?.cancel()
            playbackJob = null

            while (audioPlaybackChannel.tryReceive().isSuccess) {
                // drain leftover chunks
            }

            echoCanceler?.release()
            echoCanceler = null
            noiseSuppressor?.release()
            noiseSuppressor = null

            audioRecord?.let {
                runCatching {
                    if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) it.stop()
                }
                runCatching { it.release() }
            }
            audioRecord = null

            audioTrack?.let {
                runCatching {
                    if (it.playState == AudioTrack.PLAYSTATE_PLAYING) it.stop()
                }
                runCatching { it.release() }
            }
            audioTrack = null
        } catch (e: Exception) {
            Log.e(tag, "Error cleaning up Gemini Live audio", e)
        }
    }

    companion object {
        const val DEFAULT_LIVE_MODEL = "models/gemini-2.5-flash-native-audio-preview-12-2025"
        val AVAILABLE_VOICES = listOf("Aoede", "Puck", "Charon", "Kore", "Fenrir")
    }
}
