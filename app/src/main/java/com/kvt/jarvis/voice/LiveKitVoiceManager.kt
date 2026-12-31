package com.kvt.jarvis.voice

import android.content.Context
import io.livekit.android.LiveKit
import io.livekit.android.events.RoomEvent
import io.livekit.android.events.collect
import io.livekit.android.room.Room
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class LiveKitStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    ERROR
}

data class LiveKitVoiceState(
    val status: LiveKitStatus = LiveKitStatus.DISCONNECTED,
    val micEnabled: Boolean = false,
    val remoteAgentSpeaking: Boolean = false,
    val participantCount: Int = 0,
    val activeSpeakers: List<String> = emptyList(),
    val statusMessage: String = "LiveKit voice idle"
)

/**
 * Real LiveKit Android SDK (2.23.0) WebRTC Voice Agent Manager.
 *
 * - Enforces secure `wss://` LiveKit URLs (TLS).
 * - Connects to a LiveKit Cloud or self-hosted LiveKit room using a short-lived Access Token.
 * - Publishes local microphone track (`setMicrophoneEnabled`) and subscribes automatically
 *   to remote voice agent audio tracks.
 * - Reports real-time `remoteAgentSpeaking` cues so the OpenGL avatar animates while the agent speaks!
 */
class LiveKitVoiceManager(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var room: Room? = null
    private var eventJob: Job? = null

    private val _state = MutableStateFlow(LiveKitVoiceState())
    val state: StateFlow<LiveKitVoiceState> = _state.asStateFlow()

    fun connect(serverUrl: String, token: String, enableMic: Boolean = true) {
        val urlResult = validateServerUrl(serverUrl)
        if (urlResult.isFailure) {
            _state.update {
                it.copy(
                    status = LiveKitStatus.ERROR,
                    statusMessage = urlResult.exceptionOrNull()?.message ?: "Invalid LiveKit URL"
                )
            }
            return
        }
        val cleanToken = token.trim()
        if (cleanToken.isEmpty()) {
            _state.update {
                it.copy(
                    status = LiveKitStatus.ERROR,
                    statusMessage = "LiveKit room token is required. Add it in System → LiveKit Voice."
                )
            }
            return
        }

        disconnect()
        val cleanUrl = urlResult.getOrThrow()
        _state.update {
            it.copy(
                status = LiveKitStatus.CONNECTING,
                statusMessage = "Connecting to LiveKit voice room…"
            )
        }

        scope.launch {
            try {
                val newRoom = LiveKit.create(appContext)
                room = newRoom

                eventJob = launch {
                    newRoom.events.collect { event ->
                        when (event) {
                            is RoomEvent.Connected -> {
                                _state.update {
                                    it.copy(
                                        status = LiveKitStatus.CONNECTED,
                                        participantCount = newRoom.remoteParticipants.size + 1,
                                        statusMessage = "Connected • LiveKit WebRTC active"
                                    )
                                }
                            }
                            is RoomEvent.Reconnecting -> {
                                _state.update {
                                    it.copy(status = LiveKitStatus.RECONNECTING, statusMessage = "Reconnecting…")
                                }
                            }
                            is RoomEvent.Reconnected -> {
                                _state.update {
                                    it.copy(status = LiveKitStatus.CONNECTED, statusMessage = "Reconnected")
                                }
                            }
                            is RoomEvent.Disconnected -> {
                                _state.update {
                                    LiveKitVoiceState(
                                        status = LiveKitStatus.DISCONNECTED,
                                        statusMessage = "Disconnected from LiveKit room"
                                    )
                                }
                            }
                            is RoomEvent.FailedToConnect -> {
                                _state.update {
                                    it.copy(
                                        status = LiveKitStatus.ERROR,
                                        statusMessage = "Connection failed: ${event.error.message ?: "unknown"}"
                                    )
                                }
                            }
                            is RoomEvent.ParticipantConnected,
                            is RoomEvent.ParticipantDisconnected -> {
                                _state.update {
                                    it.copy(participantCount = newRoom.remoteParticipants.size + 1)
                                }
                            }
                            is RoomEvent.ActiveSpeakersChanged -> {
                                val remoteIds = event.speakers
                                    .filter { it.identity != newRoom.localParticipant.identity }
                                    .mapNotNull { it.identity?.value }
                                _state.update {
                                    it.copy(
                                        activeSpeakers = remoteIds,
                                        remoteAgentSpeaking = remoteIds.isNotEmpty()
                                    )
                                }
                            }
                            else -> Unit
                        }
                    }
                }

                newRoom.connect(url = cleanUrl, token = cleanToken)
                newRoom.localParticipant.setMicrophoneEnabled(enableMic)
                _state.update {
                    it.copy(
                        status = LiveKitStatus.CONNECTED,
                        micEnabled = enableMic,
                        participantCount = newRoom.remoteParticipants.size + 1,
                        statusMessage = if (enableMic) "LiveKit Voice ON • Speak naturally" else "Connected (Mic Muted)"
                    )
                }
            } catch (e: Throwable) {
                disconnect()
                _state.update {
                    it.copy(
                        status = LiveKitStatus.ERROR,
                        statusMessage = "LiveKit error: ${e.message ?: e::class.simpleName}"
                    )
                }
            }
        }
    }

    fun setMicrophoneEnabled(enabled: Boolean) {
        val activeRoom = room ?: return
        scope.launch {
            try {
                activeRoom.localParticipant.setMicrophoneEnabled(enabled)
                _state.update {
                    it.copy(
                        micEnabled = enabled,
                        statusMessage = if (enabled) "LiveKit Mic ON" else "LiveKit Mic Muted"
                    )
                }
            } catch (e: Throwable) {
                _state.update { it.copy(statusMessage = "Mic error: ${e.message}") }
            }
        }
    }

    fun disconnect() {
        eventJob?.cancel()
        eventJob = null
        try { room?.disconnect() } catch (_: Throwable) {}
        try { room?.release() } catch (_: Throwable) {}
        room = null
        _state.update {
            LiveKitVoiceState(
                status = LiveKitStatus.DISCONNECTED,
                statusMessage = "LiveKit voice idle"
            )
        }
    }

    fun close() {
        disconnect()
        scope.cancel()
    }

    companion object {
        fun validateServerUrl(raw: String): Result<String> {
            val clean = raw.trim().trimEnd('/')
            if (clean.isEmpty()) {
                return Result.failure(IllegalArgumentException("LiveKit Server URL is empty (e.g. wss://your-project.livekit.cloud)"))
            }
            if (!clean.startsWith("wss://")) {
                return Result.failure(IllegalArgumentException("For security, LiveKit Server URL must use wss:// (TLS)."))
            }
            return Result.success(clean)
        }
    }
}
