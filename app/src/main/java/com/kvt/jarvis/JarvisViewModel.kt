package com.kvt.jarvis

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kvt.jarvis.ai.AiProvider
import com.kvt.jarvis.ai.AiState
import com.kvt.jarvis.ai.GeminiApiEngine
import com.kvt.jarvis.ai.GgufValidator
import com.kvt.jarvis.ai.JarvisDebugLog
import com.kvt.jarvis.ai.LlamaEngine
import com.kvt.jarvis.ai.LocalModelSpec
import com.kvt.jarvis.ai.ModelCatalog
import com.kvt.jarvis.ai.ModelDownloadManager
import com.kvt.jarvis.ai.ModelDownloadProgress
import com.kvt.jarvis.ai.PromptFormatter
import com.kvt.jarvis.ai.RequestOutcome
import com.kvt.jarvis.ai.WebSearchTool
import com.kvt.jarvis.automation.AutomationManager
import com.kvt.jarvis.avatar.AvatarExpression
import com.kvt.jarvis.avatar.AvatarRenderMode
import com.kvt.jarvis.avatar.AvatarSettings
import com.kvt.jarvis.avatar.AvatarSyncEngine
import com.kvt.jarvis.avatar.CloudAvatarClient
import com.kvt.jarvis.avatar.CloudHealthStatus
import com.kvt.jarvis.avatar.DetectedFaceData
import com.kvt.jarvis.avatar.EmotionContextAnalyzer
import com.kvt.jarvis.avatar.FaceLandmarkerTracker
import com.kvt.jarvis.avatar.HardwareCompatibilityChecker
import com.kvt.jarvis.avatar.HardwareReport
import com.kvt.jarvis.avatar.SyncDiagnostics
import com.kvt.jarvis.avatar.TamilPhonemeMapper
import com.kvt.jarvis.avatar.UserVisualContext
import com.kvt.jarvis.memory.MemoryStore
import com.kvt.jarvis.memory.StoredFact
import com.kvt.jarvis.memory.StoredMessage
import com.kvt.jarvis.skills.AiSkill
import com.kvt.jarvis.skills.SkillCategory
import com.kvt.jarvis.skills.SkillPackStore
import com.kvt.jarvis.skills.SkillPromptComposer
import com.kvt.jarvis.storage.AvatarSettingsStore
import com.kvt.jarvis.voice.GeminiLiveManager
import com.kvt.jarvis.voice.GeminiLiveStatus
import com.kvt.jarvis.voice.GeminiLiveVoiceState
import com.kvt.jarvis.voice.LiveKitStatus
import com.kvt.jarvis.voice.LiveKitVoiceManager
import com.kvt.jarvis.voice.LiveKitVoiceState
import com.kvt.jarvis.voice.OnDeviceTamilStt
import com.kvt.jarvis.voice.TamilTts
import com.kvt.jarvis.voice.TtsVoiceInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

enum class AiHealthStatus(val shortLabel: String) {
    ONLINE("AI ONLINE"),
    WORKING("WORKING…"),
    QUEUED("QUEUED"),
    SPEAKING("SPEAKING"),
    OFFLINE("NO AI"),
    ERROR("AI ERROR")
}

data class JarvisUiState(
    val settings: AvatarSettings = AvatarSettings(),
    val aiProvider: AiProvider = AiProvider.LOCAL_GEMMA,
    val geminiApiKeyConfigured: Boolean = false,
    val geminiModel: String = GeminiApiEngine.DEFAULT_MODEL,
    val geminiVisionEnabled: Boolean = false,
    val geminiTestStatus: String = "",
    val geminiTesting: Boolean = false,
    val offlineWebAccessEnabled: Boolean = true,
    val liveKitUrl: String = "",
    val liveKitTokenConfigured: Boolean = false,
    val liveKitState: LiveKitVoiceState = LiveKitVoiceState(),
    val geminiLiveState: GeminiLiveVoiceState = GeminiLiveVoiceState(),
    val skills: List<AiSkill> = emptyList(),
    val downloadedModelIds: Set<String> = emptySet(),
    val activeLocalModelId: String? = null,
    val activeDownload: ModelDownloadProgress? = null,
    val cloudTokenConfigured: Boolean = false,
    val cloudHealth: CloudHealthStatus? = null,
    val cloudChecking: Boolean = false,
    val cloudAvatarId: String? = null,
    val avatarBitmap: Bitmap? = null,
    val detectedFace: DetectedFaceData? = null,
    val portraitStatus: String = "Initializing MediaPipe 478-landmark tracker…",
    val portraitLoading: Boolean = true,
    val activeExpression: AvatarExpression = AvatarExpression.NEUTRAL,
    val showDebugMesh: Boolean = false,
    val syncDiagnostics: SyncDiagnostics = SyncDiagnostics(),
    val userVisualContext: UserVisualContext = UserVisualContext(),
    val hardwareReport: HardwareReport? = null,
    val callActive: Boolean = true,
    val micMuted: Boolean = false,
    val isListening: Boolean = false,
    val micRms: Float = 0f,
    val requestSystemVoiceDialog: Boolean = false,
    val useFrontCamera: Boolean = true,
    val wakeWordServiceRunning: Boolean = false,
    val modelLoaded: Boolean = false,
    val modelLabel: String = "",
    val nativeLlamaAvailable: Boolean = LlamaEngine.nativeLibLoaded,
    val llmContextSize: Int = 1536,
    val llmThreads: Int = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(2, 4),
    val accelerationInfo: String = "Checking runtime…",
    val queuedRequestCount: Int = 0,
    val aiBusy: Boolean = false,
    val streamingReply: String = "",
    val aiState: AiState = AiState.IDLE,
    val lastOutcome: RequestOutcome? = null,
    val lastErrorMessage: String = "",
    val lastFailedPrompt: String = "",
    val aiElapsedSeconds: Int = 0,
    val lastLatencyMs: Long = 0L,
    val lastReplyUsedWeb: Boolean = false,
    val aiErrorActive: Boolean = false,
    val healthCheckRunning: Boolean = false,
    val healthCheckReport: String = "",
    val hasReferenceVoice: Boolean = false,
    val referenceVoiceRecording: Boolean = false,
    val referenceVoiceStatus: String = "No reference voice sample saved",
    val statusText: String = "Ready • Local-first Mode A",
    val lastSpokenCaption: String = "",
    val ttsStatus: String = "Checking Tamil voices…",
    val ttsVoiceTier: String = "Checking…",
    val availableVoices: List<TtsVoiceInfo> = emptyList(),
    val messages: List<StoredMessage> = emptyList(),
    val memoryFacts: List<StoredFact> = emptyList(),
    val pendingConfirmationActionId: String? = null,
    val lastCrashLog: String = ""
) {
    val aiReady: Boolean
        get() = when (aiProvider) {
            AiProvider.CLOUD_GEMINI -> geminiApiKeyConfigured
            AiProvider.LOCAL_GEMMA -> modelLoaded
        }

    val aiHealthStatus: AiHealthStatus
        get() = when {
            aiState == AiState.LOADING_MODEL -> AiHealthStatus.WORKING
            aiBusy && queuedRequestCount > 0 -> AiHealthStatus.QUEUED
            aiState == AiState.THINKING || aiState == AiState.GENERATING || aiBusy -> AiHealthStatus.WORKING
            aiState == AiState.SPEAKING || syncDiagnostics.audioDurationMs > 0L -> AiHealthStatus.SPEAKING
            aiState == AiState.ERROR || aiErrorActive -> AiHealthStatus.ERROR
            aiReady -> AiHealthStatus.ONLINE
            else -> AiHealthStatus.OFFLINE
        }
}

class JarvisViewModel(app: Application) : AndroidViewModel(app) {

    private val settingsStore = AvatarSettingsStore(app)
    private val skillStore = SkillPackStore(app)
    val faceTracker = FaceLandmarkerTracker(app)
    val syncEngine = AvatarSyncEngine()
    val automation = AutomationManager(app)
    private val modelManager = ModelDownloadManager(app)
    private val webSearchTool = WebSearchTool()
    private val memory = MemoryStore(app)
    private val cloudClient = CloudAvatarClient()
    private val llamaEngine = LlamaEngine()
    private val liveKitManager = LiveKitVoiceManager(app)
    private val geminiLiveManager = GeminiLiveManager()
    private val refVoiceStore = com.kvt.jarvis.voice.ReferenceVoiceStore(app)
    private val modelLoadInProgress = AtomicBoolean(false)
    private val geminiEngine = GeminiApiEngine(
        apiKeyProvider = { settingsStore.loadGeminiApiKey() },
        modelProvider = { _state.value.geminiModel },
        networkAvailableProvider = { isNetworkAvailable() }
    )

    private fun isNetworkAvailable(): Boolean = try {
        val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val net = cm?.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } catch (_: Throwable) {
        true
    }

    @Volatile private var latestCameraSnapshotJpeg: ByteArray? = null
    @Volatile private var latestCameraSnapshotTimeMs: Long = 0L
    private val inferenceQueue = com.kvt.jarvis.ai.InferenceQueue(maxPending = 3)
    private val queuedJobs = mutableListOf<kotlinx.coroutines.Job>()
    private var timerJob: kotlinx.coroutines.Job? = null

    private val _state = MutableStateFlow(
        run {
            val savedProvider = if (ModelCatalog.SINGLE_MODEL_ONLY_MODE) AiProvider.LOCAL_GEMMA
                else settingsStore.loadAiProvider()
            val savedModel = settingsStore.loadGeminiModel()
            val keySaved = settingsStore.loadGeminiApiKey().isNotBlank()
            val downloaded = modelManager.downloadedFileIds()
            JarvisUiState(
                settings = settingsStore.loadSettings(),
                aiProvider = savedProvider,
                geminiApiKeyConfigured = keySaved,
                geminiModel = savedModel,
                geminiVisionEnabled = settingsStore.loadGeminiVisionEnabled(),
                offlineWebAccessEnabled = settingsStore.loadOfflineWebAccess(),
                liveKitUrl = settingsStore.loadLiveKitUrl(),
                liveKitTokenConfigured = settingsStore.loadLiveKitToken().isNotBlank(),
                skills = skillStore.loadAllSkills(),
                downloadedModelIds = downloaded,
                cloudTokenConfigured = settingsStore.loadCloudToken().isNotBlank(),
                hardwareReport = HardwareCompatibilityChecker.inspect(app),
                messages = memory.getRecentMessages(),
                memoryFacts = memory.getFacts(),
                modelLabel = buildModelLabel(savedProvider, keySaved, savedModel, false),
                lastCrashLog = runCatching {
                    val f = File(app.filesDir, "last_crash.txt")
                    if (f.exists()) f.readText().take(3500) else ""
                }.getOrDefault("")
            )
        }
    )
    val state: StateFlow<JarvisUiState> = _state.asStateFlow()

    val tts: TamilTts = TamilTts(
        context = app,
        onStatus = { msg ->
            _state.update { it.copy(ttsStatus = msg, ttsVoiceTier = getTtsTierSafe()) }
        },
        onVoicesLoaded = { voices ->
            _state.update { s ->
                val chosen = s.settings.selectedVoiceName ?: voices.firstOrNull()?.name
                s.copy(
                    availableVoices = voices,
                    ttsVoiceTier = getTtsTierSafe(),
                    settings = s.settings.copy(selectedVoiceName = chosen)
                )
            }
            val current = _state.value.settings
            selectVoiceInternal(current.selectedVoiceName, current.speechRate, current.speechPitch)
        }
    )

    private fun getTtsTierSafe(): String = try { tts.getVoiceTierLabel() } catch (_: Throwable) { "Checking…" }

    private fun selectVoiceInternal(voiceName: String?, rate: Float, pitch: Float) {
        tts.selectVoice(voiceName, rate, pitch)
    }

    val stt: OnDeviceTamilStt = OnDeviceTamilStt(
        context = app,
        onResult = { recognized ->
            _state.update { it.copy(statusText = "Heard: $recognized") }
            sendUserPrompt(recognized, speakReply = true)
        },
        onStatus = { status ->
            _state.update { it.copy(statusText = status) }
        },
        onListeningChanged = { active ->
            _state.update { it.copy(isListening = active) }
        },
        onRmsChanged = { rms ->
            _state.update { it.copy(micRms = rms) }
        },
        onNeedsSystemFallback = {
            _state.update { it.copy(requestSystemVoiceDialog = true) }
        }
    )

    init {
        loadActivePortrait()
        observeLiveKitState()
        observeGeminiLiveState()
        _state.update {
            val savedRef = refVoiceStore.hasSample()
            it.copy(
                accelerationInfo = llamaEngine.getAccelerationInfo(),
                hasReferenceVoice = savedRef,
                referenceVoiceStatus = if (savedRef) "Reference voice sample saved • tap Play or Re-record"
                else "Record 6s or upload audio to match pitch & speaking pace"
            )
        }
        viewModelScope.launch {
            inferenceQueue.queuedCount.collect { count ->
                _state.update { it.copy(queuedRequestCount = count) }
            }
        }
    }

    private fun observeLiveKitState() {
        viewModelScope.launch {
            liveKitManager.state.collect { lk ->
                _state.update { it.copy(liveKitState = lk) }
                // Animate avatar smoothly while remote LiveKit AI voice agent is speaking!
                if (lk.remoteAgentSpeaking) {
                    val pulse = TamilPhonemeMapper.buildTimeline("வணக்கம் உங்களுக்கு எப்படி உதவலாம்", 1.0f)
                    syncEngine.startSpeech(pulse, 1400L)
                }
            }
        }
    }

    private fun observeGeminiLiveState() {
        viewModelScope.launch {
            geminiLiveManager.state.collect { gl ->
                _state.update { it.copy(geminiLiveState = gl) }
                if (gl.status == GeminiLiveStatus.SPEAKING) {
                    val pulse = TamilPhonemeMapper.buildTimeline("வணக்கம் உங்களுக்கு எப்படி உதவலாம்", 1.0f)
                    syncEngine.startSpeech(pulse, 1400L)
                }
            }
        }
    }

    private fun loadActivePortrait() {
        viewModelScope.launch {
            _state.update { it.copy(portraitLoading = true, portraitStatus = "Detecting 478 3D facial landmarks…") }
            val result = withContext(Dispatchers.Default) {
                try {
                    val (bmp, label) = settingsStore.loadActivePortrait()
                    val detected = faceTracker.detectPortrait(bmp, label)
                    Result.success(bmp to detected)
                } catch (e: Throwable) {
                    Result.failure(e)
                }
            }
            result.onSuccess { (bmp, detectedResult) ->
                detectedResult.onSuccess { face ->
                    _state.update {
                        it.copy(
                            avatarBitmap = bmp,
                            detectedFace = face,
                            portraitLoading = false,
                            portraitStatus = face.faceConfidenceNote
                        )
                    }
                }.onFailure { err ->
                    _state.update {
                        it.copy(
                            avatarBitmap = bmp,
                            detectedFace = null,
                            portraitLoading = false,
                            portraitStatus = "Landmark error: ${err.message}"
                        )
                    }
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        portraitLoading = false,
                        portraitStatus = "Portrait load error: ${err.message ?: "unknown"}"
                    )
                }
            }
        }
    }

    /**
     * Unified handler for the center Video Call mic button & Chat mic button.
     * - Stops active TTS first so the mic never gets blocked or hears JARVIS's own output.
     * - If connected to a LiveKit voice room, toggles the LiveKit WebRTC mic!
     * - Otherwise toggles the fixed Tamil STT recognizer (with auto fallback & visual state).
     */
    fun toggleVoiceListening() {
        try {
            val gl = _state.value.geminiLiveState
            if (gl.isActive) {
                geminiLiveManager.toggleMute()
                _state.update {
                    it.copy(
                        micMuted = !gl.muted,
                        statusText = if (!gl.muted) "Gemini Live Mic Muted" else "Gemini Live Mic ON • Speak"
                    )
                }
                return
            }

            val lk = _state.value.liveKitState
            if (lk.status == LiveKitStatus.CONNECTED) {
                liveKitManager.setMicrophoneEnabled(!lk.micEnabled)
                _state.update {
                    it.copy(
                        micMuted = lk.micEnabled,
                        statusText = if (!lk.micEnabled) "LiveKit Mic ON • Speak" else "LiveKit Mic Muted"
                    )
                }
                return
            }

            if (_state.value.isListening || stt.isListening()) {
                stt.stop()
            } else {
                // Stop speaking before opening mic so audio focus is clean
                tts.stop()
                syncEngine.stopSpeech()
                syncEngine.setExpression(AvatarExpression.HAPPY, holdMs = 1200L)
                stt.start(preferOffline = false)
            }
        } catch (e: Throwable) {
            _state.update {
                it.copy(
                    isListening = false,
                    statusText = "Mic error: ${e.message ?: e::class.simpleName}"
                )
            }
        }
    }

    fun reportStatus(message: String) {
        _state.update { it.copy(statusText = message) }
    }

    fun clearCrashLog() {
        runCatching { File(getApplication<Application>().filesDir, "last_crash.txt").delete() }
        _state.update { it.copy(lastCrashLog = "", statusText = "Crash log cleared") }
    }

    fun consumeSystemVoiceDialogRequest() {
        _state.update { it.copy(requestSystemVoiceDialog = false) }
    }

    fun onSystemVoiceResult(text: String) {
        val clean = text.trim()
        if (clean.isNotEmpty()) {
            _state.update { it.copy(statusText = "Heard: $clean") }
            sendUserPrompt(clean, speakReply = true)
        }
    }

    // ---- LiveKit Voice Agent controls ----

    fun saveLiveKitConfig(url: String, token: String) {
        val cleanUrl = url.trim()
        settingsStore.saveLiveKitUrl(cleanUrl)
        if (token.isNotBlank()) {
            settingsStore.saveLiveKitToken(token.trim())
        }
        _state.update {
            it.copy(
                liveKitUrl = cleanUrl,
                liveKitTokenConfigured = settingsStore.loadLiveKitToken().isNotBlank(),
                statusText = "LiveKit config saved (token encrypted in Keystore)"
            )
        }
    }

    fun toggleLiveKitCall() {
        val lk = _state.value.liveKitState
        if (lk.status == LiveKitStatus.CONNECTED || lk.status == LiveKitStatus.CONNECTING) {
            liveKitManager.disconnect()
            _state.update { it.copy(statusText = "LiveKit voice disconnected") }
        } else {
            val url = settingsStore.loadLiveKitUrl()
            val token = settingsStore.loadLiveKitToken()
            tts.stop()
            syncEngine.stopSpeech()
            liveKitManager.connect(url, token, enableMic = true)
        }
    }

    fun clearLiveKitToken() {
        liveKitManager.disconnect()
        settingsStore.saveLiveKitToken("")
        _state.update {
            it.copy(
                liveKitTokenConfigured = false,
                statusText = "LiveKit token cleared"
            )
        }
    }

    // ---- Gemini Live Real-Time Voice controls (from jeshinjs/Jarvis_android_Assistant) ----

    fun toggleGeminiLiveVoice(apiKeyDraft: String = "", voiceName: String = "Aoede") {
        if (_state.value.geminiLiveState.isActive) {
            geminiLiveManager.disconnect()
            _state.update { it.copy(statusText = "Gemini Live voice disconnected") }
            return
        }
        val cleanDraft = apiKeyDraft.trim()
        if (cleanDraft.isNotEmpty()) {
            settingsStore.saveGeminiApiKey(cleanDraft)
            _state.update { it.copy(geminiApiKeyConfigured = true) }
        }
        val key = cleanDraft.ifEmpty { settingsStore.loadGeminiApiKey() }
        if (key.isBlank()) {
            _state.update { it.copy(statusText = "Enter your Gemini API key to start Live Voice") }
            return
        }
        tts.stop()
        stt.stop()
        liveKitManager.disconnect()
        syncEngine.stopSpeech()
        geminiLiveManager.connect(key, voiceName)
    }

    fun toggleGeminiLiveMute() {
        if (_state.value.geminiLiveState.isActive) {
            geminiLiveManager.toggleMute()
        }
    }

    // ---- AI Skill Pack controls ----

    fun toggleSkill(skillId: String) {
        _state.update { s ->
            val updated = s.skills.map { if (it.id == skillId) it.copy(enabled = !it.enabled) else it }
            skillStore.saveAllSkills(updated)
            s.copy(skills = updated, statusText = "Skill pack updated")
        }
    }

    fun addCustomSkill(name: String, instruction: String, quickPrompt: String = "") {
        val cleanName = name.trim()
        val cleanInstr = instruction.trim()
        if (cleanName.isEmpty() || cleanInstr.isEmpty()) return
        val skill = AiSkill(
            id = "custom_${UUID.randomUUID().toString().take(8)}",
            name = cleanName,
            tamilName = "தனிப்பயன்",
            category = SkillCategory.CUSTOM,
            description = cleanInstr.take(100),
            systemInstruction = cleanInstr,
            quickPrompt = quickPrompt.trim(),
            enabled = true,
            isBuiltIn = false
        )
        _state.update { s ->
            val updated = s.skills + skill
            skillStore.saveAllSkills(updated)
            s.copy(skills = updated, statusText = "Added skill: $cleanName")
        }
    }

    fun deleteCustomSkill(skillId: String) {
        _state.update { s ->
            val updated = s.skills.filterNot { it.id == skillId && !it.isBuiltIn }
            skillStore.saveAllSkills(updated)
            s.copy(skills = updated, statusText = "Custom skill removed")
        }
    }

    // ---- Offline Model Internet Search Toggle ----

    fun setOfflineWebAccessEnabled(enabled: Boolean) {
        settingsStore.saveOfflineWebAccess(enabled)
        _state.update {
            it.copy(
                offlineWebAccessEnabled = enabled,
                statusText = if (enabled) "DuckDuckGo search enabled for offline models"
                else "Strict offline mode — DuckDuckGo search disabled"
            )
        }
    }

    fun importPortrait(uri: Uri) {
        viewModelScope.launch {
            _state.update { it.copy(portraitLoading = true, portraitStatus = "Processing uploaded portrait…") }
            val saved = withContext(Dispatchers.IO) { settingsStore.saveCustomPortraitFromUri(uri) }
            saved.onSuccess { bmp ->
                val detected = withContext(Dispatchers.Default) {
                    faceTracker.detectPortrait(bmp, "Custom Portrait")
                }
                detected.onSuccess { face ->
                    _state.update {
                        it.copy(
                            avatarBitmap = bmp,
                            detectedFace = face,
                            portraitLoading = false,
                            portraitStatus = "Avatar updated • ${face.faceConfidenceNote}",
                            cloudAvatarId = null
                        )
                    }
                    syncEngine.setExpression(AvatarExpression.HAPPY, holdMs = 1800L)
                }.onFailure { err ->
                    _state.update {
                        it.copy(
                            portraitLoading = false,
                            portraitStatus = err.message ?: "No clear face detected in selected photo."
                        )
                    }
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        portraitLoading = false,
                        portraitStatus = "Portrait import failed: ${err.message}"
                    )
                }
            }
        }
    }

    fun resetToDefaultPortrait() {
        settingsStore.resetToDefaultPortrait()
        _state.update { it.copy(cloudAvatarId = null) }
        loadActivePortrait()
    }

    fun updateSettings(transform: (AvatarSettings) -> AvatarSettings) {
        _state.update { s ->
            val updated = transform(s.settings)
            settingsStore.saveSettings(updated)
            tts.selectVoice(updated.selectedVoiceName, updated.speechRate, updated.speechPitch)
            s.copy(settings = updated)
        }
    }

    fun setAiProvider(provider: AiProvider) {
        if (ModelCatalog.SINGLE_MODEL_ONLY_MODE && provider != AiProvider.LOCAL_GEMMA) {
            _state.update {
                it.copy(
                    aiProvider = AiProvider.LOCAL_GEMMA,
                    statusText = "Single-model stage active: only Dolphin 3.0 Qwen 2.5 1.5B is enabled."
                )
            }
            return
        }
        settingsStore.saveAiProvider(provider)
        _state.update { s ->
            val label = buildModelLabel(provider, s.geminiApiKeyConfigured, s.geminiModel, s.modelLoaded)
            s.copy(
                aiProvider = provider,
                modelLabel = label,
                statusText = "Switched AI brain to ${provider.shortLabel}"
            )
        }
    }

    fun saveGeminiConfig(apiKeyInput: String, modelInput: String) {
        val cleanModel = modelInput.trim().ifEmpty { GeminiApiEngine.DEFAULT_MODEL }
        settingsStore.saveGeminiModel(cleanModel)
        val trimmedKey = apiKeyInput.trim()
        if (trimmedKey.isNotEmpty()) {
            settingsStore.saveGeminiApiKey(trimmedKey)
            settingsStore.saveAiProvider(AiProvider.CLOUD_GEMINI)
        }
        geminiEngine.resetConversation()
        val keyPresent = settingsStore.loadGeminiApiKey().isNotBlank()
        val provider = if (trimmedKey.isNotEmpty()) AiProvider.CLOUD_GEMINI else _state.value.aiProvider
        _state.update { s ->
            s.copy(
                aiProvider = provider,
                geminiApiKeyConfigured = keyPresent,
                geminiModel = cleanModel,
                modelLabel = buildModelLabel(provider, keyPresent, cleanModel, s.modelLoaded),
                statusText = if (keyPresent) "Gemini configured ($cleanModel)" else "Gemini API key cleared/empty"
            )
        }
    }

    fun setGeminiVisionEnabled(enabled: Boolean) {
        settingsStore.saveGeminiVisionEnabled(enabled)
        if (!enabled) latestCameraSnapshotJpeg = null
        _state.update { it.copy(geminiVisionEnabled = enabled) }
    }

    fun clearGeminiApiKey() {
        settingsStore.saveGeminiApiKey("")
        geminiEngine.resetConversation()
        _state.update { s ->
            s.copy(
                geminiApiKeyConfigured = false,
                geminiTestStatus = "API key removed from Android Keystore.",
                modelLabel = buildModelLabel(s.aiProvider, false, s.geminiModel, s.modelLoaded)
            )
        }
    }

    fun testGeminiConnection(draftKey: String, draftModel: String) {
        val keyToTest = draftKey.trim().ifEmpty { settingsStore.loadGeminiApiKey() }
        val modelToTest = draftModel.trim().ifEmpty { _state.value.geminiModel }
        viewModelScope.launch {
            _state.update { it.copy(geminiTesting = true, geminiTestStatus = "Testing $modelToTest…") }
            val result = geminiEngine.testConnection(keyToTest, modelToTest)
            result.onSuccess { msg ->
                if (draftKey.trim().isNotEmpty()) settingsStore.saveGeminiApiKey(draftKey.trim())
                settingsStore.saveGeminiModel(modelToTest)
                settingsStore.saveAiProvider(AiProvider.CLOUD_GEMINI)
                geminiEngine.resetConversation()
                _state.update { s ->
                    s.copy(
                        geminiTesting = false,
                        geminiTestStatus = msg,
                        aiProvider = AiProvider.CLOUD_GEMINI,
                        geminiApiKeyConfigured = true,
                        geminiModel = modelToTest,
                        modelLabel = buildModelLabel(AiProvider.CLOUD_GEMINI, true, modelToTest, s.modelLoaded),
                        statusText = "Gemini connected ($modelToTest)"
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        geminiTesting = false,
                        geminiTestStatus = "Error: ${err.message}"
                    )
                }
            }
        }
    }

    fun onCameraSnapshot(jpegBytes: ByteArray) {
        latestCameraSnapshotJpeg = jpegBytes
        latestCameraSnapshotTimeMs = System.nanoTime() / 1_000_000L
    }

    fun saveCloudToken(token: String) {
        settingsStore.saveCloudToken(token)
        _state.update { it.copy(cloudTokenConfigured = token.isNotBlank()) }
    }

    fun checkCloudGpuHealth() {
        val url = _state.value.settings.cloudServerUrl
        val token = settingsStore.loadCloudToken()
        viewModelScope.launch {
            _state.update { it.copy(cloudChecking = true) }
            val health = cloudClient.checkHealth(url, token)
            _state.update {
                it.copy(
                    cloudChecking = false,
                    cloudHealth = health,
                    statusText = if (health.reachable) "Cloud GPU reachable: ${health.gpuName}" else health.message
                )
            }
        }
    }

    fun setDebugMeshVisible(enabled: Boolean) {
        _state.update { it.copy(showDebugMesh = enabled) }
    }

    fun onGpuDetected(rendererName: String) {
        val updated = HardwareCompatibilityChecker.inspect(getApplication(), rendererName)
        _state.update { it.copy(hardwareReport = updated) }
    }

    fun onSyncDiagnostics(diag: SyncDiagnostics) {
        _state.update { it.copy(syncDiagnostics = diag) }
    }

    fun onUserVisualContext(ctx: UserVisualContext) {
        syncEngine.updateUserVisualContext(ctx)
        _state.update { it.copy(userVisualContext = ctx) }
    }

    fun testExpression(expression: AvatarExpression) {
        syncEngine.setExpression(expression, holdMs = 0L)
        _state.update {
            it.copy(
                activeExpression = expression,
                statusText = "Expression: ${expression.displayName} (${expression.tamilLabel})"
            )
        }
    }

    fun triggerBlink() {
        syncEngine.triggerBlink()
    }

    fun toggleMicMute() {
        _state.update { it.copy(micMuted = !it.micMuted) }
    }

    fun toggleCameraFacing() {
        _state.update { it.copy(useFrontCamera = !it.useFrontCamera) }
    }

    fun toggleCallActive() {
        val next = !_state.value.callActive
        if (!next) {
            tts.stop()
            stt.stop()
            liveKitManager.disconnect()
            syncEngine.stopSpeech()
        }
        _state.update { it.copy(callActive = next) }
    }

    fun setWakeWordRunning(running: Boolean) {
        _state.update { it.copy(wakeWordServiceRunning = running) }
    }

    fun updateLlmConfig(contextSize: Int, threads: Int) {
        _state.update { it.copy(llmContextSize = contextSize, llmThreads = threads) }
    }

    fun downloadModel(spec: LocalModelSpec) {
        if (!ModelCatalog.isEnabledInCurrentStage(spec)) {
            _state.update {
                it.copy(statusText = "Single-model stage active: only Dolphin 3.0 Qwen 2.5 1.5B is enabled.")
            }
            return
        }
        if (_state.value.activeDownload?.isActive == true) {
            _state.update { it.copy(statusText = "Another download is already running — pause it first.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(statusText = "Downloading ${spec.name}…") }
            val result = modelManager.download(spec) { progress ->
                _state.update { it.copy(activeDownload = progress) }
            }
            result.onSuccess {
                _state.update {
                    it.copy(
                        downloadedModelIds = modelManager.downloadedFileIds(),
                        activeDownload = null,
                        statusText = "${spec.name} downloaded! Tap 'Load Model' to activate."
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        downloadedModelIds = modelManager.downloadedFileIds(),
                        statusText = err.message ?: "Download failed"
                    )
                }
            }
        }
    }

    fun cancelModelDownload() {
        modelManager.cancelActiveDownload()
    }

    private fun resolveDisplayName(uri: Uri): String? = try {
        getApplication<Application>().contentResolver.query(
            uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    } catch (_: Throwable) {
        null
    }

    fun loadCatalogModel(spec: LocalModelSpec) {
        if (!ModelCatalog.isEnabledInCurrentStage(spec)) {
            _state.update {
                it.copy(statusText = "Single-model stage active: only Dolphin 3.0 Qwen 2.5 1.5B can be loaded.")
            }
            return
        }
        if (!modelLoadInProgress.compareAndSet(false, true)) {
            _state.update { it.copy(statusText = "Another model is currently loading — please wait.") }
            return
        }
        val file = modelManager.modelFile(spec)
        val check = GgufValidator.validate(file)
        if (check.isFailure) {
            modelLoadInProgress.set(false)
            val errMsg = check.exceptionOrNull()?.message ?: "${spec.name} is not downloaded yet."
            JarvisDebugLog.w("loadCatalogModel rejected: $errMsg")
            _state.update {
                it.copy(
                    aiState = AiState.ERROR,
                    lastOutcome = RequestOutcome.ERROR,
                    lastErrorMessage = errMsg,
                    aiErrorActive = true,
                    statusText = errMsg
                )
            }
            return
        }

        viewModelScope.launch {
            timerJob?.cancel()
            _state.update {
                it.copy(
                    aiBusy = true,
                    aiState = AiState.LOADING_MODEL,
                    aiElapsedSeconds = 0,
                    aiErrorActive = false,
                    lastErrorMessage = "",
                    statusText = "Loading ${spec.name} (${spec.quantization})…"
                )
            }
            timerJob = viewModelScope.launch {
                var sec = 0
                while (_state.value.aiBusy) {
                    kotlinx.coroutines.delay(1000L)
                    sec++
                    _state.update { it.copy(aiElapsedSeconds = sec) }
                }
            }
            JarvisDebugLog.i("loadCatalogModel started: ${spec.id} path=${file.absolutePath}")

            try {
                val res = withTimeout(MODEL_LOAD_TIMEOUT_MS) {
                    inferenceQueue.enqueue {
                        val cfg = _state.value
                        llamaEngine.load(file.absolutePath, cfg.llmContextSize, cfg.llmThreads)
                    }.getOrElse { Result.failure(it) }
                }
                res.onSuccess {
                    llamaEngine.setTemplate(spec.template, spec.name)
                    settingsStore.saveAiProvider(AiProvider.LOCAL_GEMMA)
                    val accel = llamaEngine.getAccelerationInfo()
                    JarvisDebugLog.i("loadCatalogModel READY: ${spec.name} ($accel)")
                    _state.update {
                        it.copy(
                            aiProvider = AiProvider.LOCAL_GEMMA,
                            activeLocalModelId = spec.id,
                            modelLoaded = true,
                            modelLabel = spec.name,
                            aiState = AiState.READY,
                            lastOutcome = RequestOutcome.SUCCESS,
                            aiErrorActive = false,
                            lastErrorMessage = "",
                            accelerationInfo = accel,
                            statusText = "${spec.name} ready • Sequential mode"
                        )
                    }
                }.onFailure { err ->
                    val msg = err.message ?: "Failed to load ${spec.name}"
                    JarvisDebugLog.e("loadCatalogModel ERROR: $msg")
                    _state.update {
                        it.copy(
                            modelLoaded = false,
                            aiState = AiState.ERROR,
                            lastOutcome = RequestOutcome.ERROR,
                            aiErrorActive = true,
                            lastErrorMessage = msg,
                            accelerationInfo = llamaEngine.getAccelerationInfo(),
                            statusText = msg
                        )
                    }
                }
            } catch (_: TimeoutCancellationException) {
                llamaEngine.cancelGeneration()
                val msg = "Timed out loading ${spec.name}. Try a smaller 4-bit model."
                JarvisDebugLog.e("loadCatalogModel TIMEOUT: ${spec.id}")
                _state.update {
                    it.copy(
                        modelLoaded = false,
                        aiState = AiState.ERROR,
                        lastOutcome = RequestOutcome.TIMEOUT,
                        aiErrorActive = true,
                        lastErrorMessage = msg,
                        statusText = msg
                    )
                }
            } finally {
                timerJob?.cancel()
                timerJob = null
                modelLoadInProgress.set(false)
                _state.update { it.copy(aiBusy = inferenceQueue.isRunning.value, aiElapsedSeconds = 0) }
            }
        }
    }

    fun deleteCatalogModel(spec: LocalModelSpec) {
        if (_state.value.activeLocalModelId == spec.id) {
            llamaEngine.unload()
        }
        modelManager.deleteModel(spec)
        _state.update { s ->
            val wasActive = s.activeLocalModelId == spec.id
            s.copy(
                downloadedModelIds = modelManager.downloadedFileIds(),
                activeLocalModelId = if (wasActive) null else s.activeLocalModelId,
                modelLoaded = if (wasActive) false else s.modelLoaded,
                modelLabel = if (wasActive) "" else s.modelLabel,
                aiState = if (wasActive) AiState.IDLE else s.aiState,
                accelerationInfo = llamaEngine.getAccelerationInfo(),
                statusText = "Deleted ${spec.name}"
            )
        }
    }

    fun loadGemmaModel(uri: Uri) {
        if (!modelLoadInProgress.compareAndSet(false, true)) {
            _state.update { it.copy(statusText = "Another model is currently loading — please wait.") }
            return
        }
        viewModelScope.launch {
            timerJob?.cancel()
            _state.update {
                it.copy(
                    aiBusy = true,
                    aiState = AiState.LOADING_MODEL,
                    aiElapsedSeconds = 0,
                    aiErrorActive = false,
                    lastErrorMessage = "",
                    statusText = "Importing & verifying GGUF model…"
                )
            }
            timerJob = viewModelScope.launch {
                var sec = 0
                while (_state.value.aiBusy) {
                    kotlinx.coroutines.delay(1000L)
                    sec++
                    _state.update { it.copy(aiElapsedSeconds = sec) }
                }
            }
            try {
                // Preserve the original filename (e.g. Dolphin3.0-Llama3.2-3B-Q4_K_M.gguf) so
                // prompt template inference selects ChatML/Llama3/Gemma accurately!
                val displayName = GgufValidator.sanitizeFileName(resolveDisplayName(uri))
                if (!ModelCatalog.isAllowedFileName(displayName)) {
                    throw IllegalStateException(
                        "Single-model stage active: please select Dolphin3.0-Qwen2.5-1.5B-Q4_K_M.gguf"
                    )
                }
                val modelFile = withContext(Dispatchers.IO) {
                    val dir = File(getApplication<Application>().filesDir, "models").apply { mkdirs() }
                    val target = File(dir, displayName)
                    getApplication<Application>().contentResolver.openInputStream(uri).use { input ->
                        requireNotNull(input) { "Cannot open selected GGUF file" }
                        target.outputStream().buffered().use { output ->
                            input.buffered().copyTo(output, 1024 * 1024)
                        }
                    }
                    val check = GgufValidator.validate(target)
                    if (check.isFailure) {
                        target.delete()
                        throw check.exceptionOrNull()!!
                    }
                    target
                }
                val detectedTemplate = ModelCatalog.inferTemplate(modelFile.name)
                JarvisDebugLog.i("Imported GGUF verified: name=${modelFile.name} size=${modelFile.length()} template=$detectedTemplate")
                _state.update { it.copy(statusText = "Loading ${modelFile.name} ($detectedTemplate)…") }

                val loadRes = withTimeout(MODEL_LOAD_TIMEOUT_MS) {
                    inferenceQueue.enqueue {
                        val cfg = _state.value
                        llamaEngine.load(modelFile.absolutePath, cfg.llmContextSize, cfg.llmThreads)
                    }.getOrElse { Result.failure(it) }
                }
                loadRes.onSuccess {
                    llamaEngine.setTemplate(detectedTemplate, modelFile.name)
                    settingsStore.saveAiProvider(AiProvider.LOCAL_GEMMA)
                    val friendly = ModelCatalog.findByFileName(modelFile.name)?.name ?: modelFile.name
                    _state.update {
                        it.copy(
                            aiProvider = AiProvider.LOCAL_GEMMA,
                            modelLoaded = true,
                            modelLabel = friendly,
                            aiState = AiState.READY,
                            lastOutcome = RequestOutcome.SUCCESS,
                            aiErrorActive = false,
                            lastErrorMessage = "",
                            accelerationInfo = llamaEngine.getAccelerationInfo(),
                            statusText = "$friendly ready"
                        )
                    }
                }.onFailure { err ->
                    val msg = err.message ?: "Could not load GGUF model"
                    JarvisDebugLog.e("Imported model load failed: $msg")
                    _state.update {
                        it.copy(
                            modelLoaded = false,
                            modelLabel = "",
                            aiState = AiState.ERROR,
                            lastOutcome = RequestOutcome.ERROR,
                            aiErrorActive = true,
                            lastErrorMessage = msg,
                            accelerationInfo = llamaEngine.getAccelerationInfo(),
                            statusText = msg
                        )
                    }
                }
            } catch (_: TimeoutCancellationException) {
                llamaEngine.cancelGeneration()
                val msg = "Timed out loading imported GGUF model."
                _state.update {
                    it.copy(
                        modelLoaded = false,
                        aiState = AiState.ERROR,
                        lastOutcome = RequestOutcome.TIMEOUT,
                        aiErrorActive = true,
                        lastErrorMessage = msg,
                        statusText = msg
                    )
                }
            } catch (e: Exception) {
                val msg = e.message ?: "Failed to import GGUF model"
                JarvisDebugLog.e("loadGemmaModel exception: $msg")
                _state.update {
                    it.copy(
                        modelLoaded = false,
                        aiState = AiState.ERROR,
                        lastOutcome = RequestOutcome.ERROR,
                        aiErrorActive = true,
                        lastErrorMessage = msg,
                        statusText = "Model error: $msg"
                    )
                }
            } finally {
                timerJob?.cancel()
                timerJob = null
                modelLoadInProgress.set(false)
                _state.update { it.copy(aiBusy = inferenceQueue.isRunning.value, aiElapsedSeconds = 0) }
            }
        }
    }

    fun cancelGeneration() {
        JarvisDebugLog.i("User cancelled active AI generation")
        llamaEngine.cancelGeneration()
        geminiEngine.cancelActiveRequest()
        synchronized(queuedJobs) {
            queuedJobs.forEach { it.cancel() }
            queuedJobs.clear()
        }
        timerJob?.cancel()
        timerJob = null
        val ready = _state.value.aiReady
        _state.update {
            it.copy(
                aiBusy = false,
                streamingReply = "",
                aiState = if (ready) AiState.READY else AiState.IDLE,
                lastOutcome = RequestOutcome.CANCELLED,
                aiElapsedSeconds = 0,
                statusText = "Generation stopped"
            )
        }
    }

    fun retryLastPrompt() {
        val last = _state.value.lastFailedPrompt.trim()
        if (last.isEmpty()) return
        JarvisDebugLog.i("Retrying last failed prompt")
        _state.update { it.copy(lastFailedPrompt = "", lastErrorMessage = "", aiErrorActive = false) }
        sendUserPrompt(last, speakReply = true)
    }

    fun sendUserPrompt(text: String, speakReply: Boolean = true) {
        val prompt = text.trim()
        if (prompt.isEmpty()) return

        val current = _state.value
        // Prevent duplicate concurrent requests or sending while a model is loading
        if (current.aiState == AiState.LOADING_MODEL) {
            _state.update { it.copy(statusText = "Model is loading — please wait a moment.") }
            return
        }
        if (current.aiBusy || current.aiState == AiState.THINKING || current.aiState == AiState.GENERATING) {
            JarvisDebugLog.w("Ignored duplicate send request while aiState=${current.aiState}")
            _state.update { it.copy(statusText = "Still working on previous reply — tap Stop to cancel.") }
            return
        }

        val reqId = UUID.randomUUID().toString().take(8)
        JarvisDebugLog.i("[req=$reqId] REQUEST_RECEIVED provider=${current.aiProvider}")

        val activeEngineReady = when (current.aiProvider) {
            AiProvider.CLOUD_GEMINI -> geminiEngine.isModelLoaded
            AiProvider.LOCAL_GEMMA -> llamaEngine.isModelLoaded
        }

        if (!activeEngineReady) {
            memory.addMessage("நீ", prompt, AvatarExpression.NEUTRAL)
            // Never silently switch to Cloud Gemini without explicit user permission.
            val hint = if (current.aiProvider == AiProvider.CLOUD_GEMINI) {
                "Gemini API key missing. Add it in System → AI Brain and tap Save & Test."
            } else {
                LlamaEngine.MISSING_MODEL_MESSAGE
            }
            JarvisDebugLog.w("[req=$reqId] MODEL_NOT_READY provider=${current.aiProvider}")
            val emo = AvatarExpression.THINKING
            memory.addMessage("JARVIS", hint, emo)
            _state.update {
                it.copy(
                    messages = memory.getRecentMessages(),
                    aiBusy = false,
                    streamingReply = "",
                    aiState = AiState.ERROR,
                    lastOutcome = RequestOutcome.ERROR,
                    aiErrorActive = true,
                    lastErrorMessage = hint,
                    lastFailedPrompt = prompt,
                    aiElapsedSeconds = 0,
                    activeExpression = emo,
                    statusText = if (current.aiProvider == AiProvider.CLOUD_GEMINI)
                        "Gemini key needed (System tab)" else "AI model not installed"
                )
            }
            JarvisDebugLog.i("[req=$reqId] UI_STATE_RESET aiState=ERROR aiBusy=false")
            if (speakReply) speakWithAvatar(hint, emo)
            return
        }

        JarvisDebugLog.i("[req=$reqId] MODEL_READY provider=${current.aiProvider} model=${current.modelLabel}")
        memory.addMessage("நீ", prompt, AvatarExpression.NEUTRAL)
        _state.update {
            it.copy(
                messages = memory.getRecentMessages(),
                aiBusy = true,
                streamingReply = "",
                aiState = AiState.THINKING,
                aiElapsedSeconds = 0,
                aiErrorActive = false,
                lastErrorMessage = "",
                lastFailedPrompt = "",
                statusText = "Thinking…"
            )
        }
        syncEngine.setExpression(AvatarExpression.THINKING, holdMs = 5000L)
        _state.update { it.copy(activeExpression = AvatarExpression.THINKING) }

        val timeoutMs = if (current.aiProvider == AiProvider.CLOUD_GEMINI) {
            CLOUD_REQUEST_TIMEOUT_MS
        } else {
            LOCAL_REQUEST_TIMEOUT_MS
        }

        lateinit var job: kotlinx.coroutines.Job
        job = viewModelScope.launch {
            val t0Ns = System.nanoTime()

            timerJob?.cancel()
            timerJob = viewModelScope.launch {
                var sec = 0
                while (_state.value.aiBusy) {
                    kotlinx.coroutines.delay(1000L)
                    sec++
                    _state.update { it.copy(aiElapsedSeconds = sec) }
                }
            }

            try {
                val qRes = withTimeout(timeoutMs) {
                    inferenceQueue.enqueue {
                        val historyPairs = _state.value.messages
                            .dropLast(1)
                            .windowed(size = 2, step = 1)
                            .filter {
                                it[0].role == "நீ" &&
                                    it[1].role == "JARVIS" &&
                                    !it[1].text.startsWith("Error:") &&
                                    !it[1].text.startsWith("AI model not installed") &&
                                    !it[1].text.startsWith("Gemini API key missing") &&
                                    !it[1].text.startsWith("நிறுத்தப்பட்டது") &&
                                    !it[1].text.startsWith("பிழை:")
                            }
                            .map { it[0].text to it[1].text }
                        val facts = if (ModelCatalog.SINGLE_MODEL_ONLY_MODE) emptyList()
                            else _state.value.memoryFacts.map { it.content }
                        val skillInstructions = if (ModelCatalog.SINGLE_MODEL_ONLY_MODE) ""
                            else SkillPromptComposer.composeInstructions(_state.value.skills)
                        val userCtx = _state.value.userVisualContext
                        val userMood = if (!ModelCatalog.SINGLE_MODEL_ONLY_MODE && userCtx.faceDetected) {
                            when {
                                userCtx.smileScore > 0.5f -> "smiling"
                                userCtx.surpriseScore > 0.55f -> "surprised"
                                userCtx.frownScore > 0.5f -> "concerned"
                                else -> "neutral"
                            }
                        } else null

                        var webContext = ""
                        var searchedWeb = false
                        val allowWeb = !ModelCatalog.SINGLE_MODEL_ONLY_MODE && (
                            _state.value.offlineWebAccessEnabled ||
                                prompt.startsWith("/web ", ignoreCase = true) ||
                                prompt.startsWith("/ddg ", ignoreCase = true)
                            )
                        if (allowWeb && WebSearchTool.shouldSearch(prompt)) {
                            _state.update { it.copy(statusText = "Searching DuckDuckGo…") }
                            webSearchTool.search(prompt, maxResults = 3).onSuccess { results ->
                                if (results.isNotEmpty()) {
                                    webContext = WebSearchTool.formatSnippetsForPrompt(results)
                                    searchedWeb = true
                                }
                            }
                        }

                        val onFirstToken: () -> Unit = {
                            _state.update {
                                if (it.aiState == AiState.THINKING) {
                                    it.copy(aiState = AiState.GENERATING, statusText = "Generating reply…")
                                } else it
                            }
                        }
                        val onToken: (String) -> Unit = { partial ->
                            val cleanPartial = EmotionContextAnalyzer.stripEmotionTag(
                                PromptFormatter.cleanOutput(partial)
                            ).trimStart()
                            if (cleanPartial.isNotEmpty()) {
                                _state.update {
                                    it.copy(
                                        aiState = AiState.GENERATING,
                                        streamingReply = cleanPartial,
                                        statusText = "Generating reply…"
                                    )
                                }
                            }
                        }

                        val cleanPrompt = WebSearchTool.stripPrefix(prompt)
                        val replyRes = when (_state.value.aiProvider) {
                            AiProvider.CLOUD_GEMINI -> {
                                val nowMs = System.nanoTime() / 1_000_000L
                                val freshImg = if (_state.value.geminiVisionEnabled &&
                                    _state.value.settings.enableUserCameraContext &&
                                    latestCameraSnapshotJpeg != null &&
                                    (nowMs - latestCameraSnapshotTimeMs) < 3500L
                                ) latestCameraSnapshotJpeg else null

                                geminiEngine.replyWithImage(
                                    prompt = cleanPrompt,
                                    conversation = historyPairs,
                                    memoryFacts = facts,
                                    userMoodHint = userMood,
                                    imageJpegBytes = freshImg,
                                    skillInstructions = skillInstructions,
                                    webContext = webContext,
                                    onFirstToken = onFirstToken
                                )
                            }
                            AiProvider.LOCAL_GEMMA -> {
                                llamaEngine.replyWithContext(
                                    prompt = cleanPrompt,
                                    conversation = historyPairs,
                                    memoryFacts = facts,
                                    userMoodHint = userMood,
                                    skillInstructions = skillInstructions,
                                    webContext = webContext,
                                    requestId = reqId,
                                    onFirstToken = onFirstToken,
                                    onToken = onToken
                                )
                            }
                        }
                        val elapsedMs = (System.nanoTime() - t0Ns) / 1_000_000L
                        Triple(replyRes, searchedWeb, elapsedMs)
                    }
                }

                qRes.onSuccess { (replyRes, searchedWeb, elapsedMs) ->
                    replyRes.onSuccess { reply ->
                        val finalText = reply.displayText.trim()
                        if (finalText.isEmpty()) {
                            handleInferenceError(
                                prompt = prompt,
                                outcome = RequestOutcome.ERROR,
                                errorText = "Model returned an empty response. Tap Retry or try a different model."
                            )
                        } else {
                            JarvisDebugLog.i("[req=$reqId] RESPONSE_DELIVERED dur=${elapsedMs}ms web=$searchedWeb chars=${finalText.length}")
                            memory.addMessage("JARVIS", finalText, reply.emotion)
                            val secText = "${"%.1f".format(elapsedMs / 1000.0)}s"
                            val badge = if (searchedWeb) " • DDG" else ""
                            _state.update {
                                it.copy(
                                    messages = memory.getRecentMessages(),
                                    activeExpression = reply.emotion,
                                    lastLatencyMs = elapsedMs,
                                    lastReplyUsedWeb = searchedWeb,
                                    streamingReply = "",
                                    aiState = AiState.READY,
                                    lastOutcome = RequestOutcome.SUCCESS,
                                    aiErrorActive = false,
                                    lastErrorMessage = "",
                                    lastFailedPrompt = "",
                                    statusText = "${it.aiProvider.shortLabel}$badge • $secText • ${reply.emotion.displayName}"
                                )
                            }
                            if (speakReply) speakWithAvatar(finalText, reply.emotion)
                        }
                    }.onFailure { err ->
                        val stopped = err.message?.contains("stopped", ignoreCase = true) == true
                        handleInferenceError(
                            prompt = prompt,
                            outcome = if (stopped) RequestOutcome.CANCELLED else RequestOutcome.ERROR,
                            errorText = if (stopped) "Generation stopped." else (err.message ?: "Unknown AI error")
                        )
                    }
                }.onFailure { queueErr ->
                    if (queueErr !is CancellationException) {
                        handleInferenceError(
                            prompt = prompt,
                            outcome = RequestOutcome.ERROR,
                            errorText = queueErr.message ?: "Inference queue failed"
                        )
                    }
                }
            } catch (_: TimeoutCancellationException) {
                llamaEngine.cancelGeneration()
                geminiEngine.cancelActiveRequest()
                JarvisDebugLog.e("[req=$reqId] TIMEOUT after ${timeoutMs}ms (provider=${current.aiProvider})")
                handleInferenceError(
                    prompt = prompt,
                    outcome = RequestOutcome.TIMEOUT,
                    errorText = "Request timed out after ${timeoutMs / 1000}s. Tap Retry or choose a faster 0.5B–1.7B model."
                )
            } catch (_: CancellationException) {
                JarvisDebugLog.i("[req=$reqId] CANCELLED")
                _state.update {
                    it.copy(
                        streamingReply = "",
                        aiState = if (it.aiReady) AiState.READY else AiState.IDLE,
                        lastOutcome = RequestOutcome.CANCELLED,
                        statusText = "Generation stopped"
                    )
                }
            } finally {
                synchronized(queuedJobs) { queuedJobs.remove(job) }
                timerJob?.cancel()
                timerJob = null
                _state.update { it.copy(aiBusy = false, streamingReply = "", aiElapsedSeconds = 0) }
                JarvisDebugLog.i("[req=$reqId] UI_STATE_RESET aiState=${_state.value.aiState} aiBusy=false")
            }
        }
        synchronized(queuedJobs) { queuedJobs.add(job) }
    }

    private fun handleInferenceError(prompt: String, outcome: RequestOutcome, errorText: String) {
        val isCancel = outcome == RequestOutcome.CANCELLED
        val bubbleText = if (isCancel) "நிறுத்தப்பட்டது சார்." else "Error: $errorText"
        JarvisDebugLog.e("AI request ended: outcome=$outcome error=$errorText")
        memory.addMessage("JARVIS", bubbleText, AvatarExpression.SAD)
        _state.update {
            it.copy(
                messages = memory.getRecentMessages(),
                activeExpression = AvatarExpression.SAD,
                aiState = if (isCancel) (if (it.aiReady) AiState.READY else AiState.IDLE) else AiState.ERROR,
                lastOutcome = outcome,
                aiErrorActive = !isCancel,
                lastErrorMessage = if (isCancel) "" else errorText,
                lastFailedPrompt = if (isCancel) "" else prompt,
                statusText = when (outcome) {
                    RequestOutcome.TIMEOUT -> "Timed out — tap Retry"
                    RequestOutcome.CANCELLED -> "Generation stopped"
                    else -> "AI error — tap Retry"
                }
            )
        }
        syncEngine.setExpression(AvatarExpression.SAD, holdMs = 3000L)
    }

    fun speakWithAvatar(text: String, explicitEmotion: AvatarExpression? = null) {
        val clean = EmotionContextAnalyzer.stripEmotionTag(text).trim()
        if (clean.isEmpty()) return

        val emotion = explicitEmotion ?: EmotionContextAnalyzer.analyzeResponse(
            text,
            _state.value.userVisualContext
        )
        val settings = _state.value.settings
        val timeline = TamilPhonemeMapper.buildTimeline(clean, settings.speechRate)
        val estDurationMs = timeline.lastOrNull()?.let { it.timestampMs + it.durationMs } ?: 1500L

        syncEngine.setExpression(emotion, holdMs = estDurationMs + 1600L)
        _state.update {
            it.copy(
                aiState = AiState.SPEAKING,
                activeExpression = emotion,
                lastSpokenCaption = clean,
                statusText = "Speaking (${emotion.displayName}) • Tamil Lip-Sync"
            )
        }

        if (tts.isReady()) {
            tts.speakSynced(
                rawText = clean,
                onAudioReady = { durationMs, envelope, _, clockProvider ->
                    syncEngine.startSpeech(
                        timeline = timeline,
                        durationMs = durationMs,
                        envelope = envelope,
                        clockProvider = clockProvider
                    )
                },
                onDone = {
                    syncEngine.stopSpeech()
                    _state.update {
                        it.copy(
                            aiState = if (it.aiReady) AiState.READY else AiState.IDLE,
                            statusText = "Ready"
                        )
                    }
                }
            )
        } else {
            syncEngine.startSpeech(
                timeline = timeline,
                durationMs = estDurationMs,
                envelope = null,
                clockProvider = null
            )
        }
    }

    fun stopSpeaking() {
        tts.stop()
        syncEngine.stopSpeech()
        _state.update {
            it.copy(
                aiState = if (it.aiReady) AiState.READY else AiState.IDLE,
                statusText = "Speech stopped"
            )
        }
    }

    fun addMemoryFact(text: String) {
        if (memory.addFact(text) > 0) {
            _state.update { it.copy(memoryFacts = memory.getFacts(), statusText = "Saved to local memory") }
        }
    }

    fun deleteMemoryFact(id: Long) {
        memory.deleteFact(id)
        _state.update { it.copy(memoryFacts = memory.getFacts()) }
    }

    fun clearChatHistory() {
        memory.clearMessages()
        geminiEngine.resetConversation()
        llamaEngine.resetContext()
        _state.update { it.copy(messages = emptyList(), statusText = "Chat history cleared & context reset") }
    }

    fun requestAutomationConfirmation(actionId: String) {
        _state.update { it.copy(pendingConfirmationActionId = actionId) }
    }

    fun dismissAutomationConfirmation() {
        _state.update { it.copy(pendingConfirmationActionId = null) }
    }

    fun confirmAutomationAction() {
        val actionId = _state.value.pendingConfirmationActionId ?: return
        _state.update { it.copy(pendingConfirmationActionId = null) }
        automation.executeConfirmed(actionId).onSuccess { msg ->
            _state.update { it.copy(statusText = msg) }
        }.onFailure { err ->
            _state.update { it.copy(statusText = "Action failed: ${err.message}") }
        }
    }

    fun runAiHealthCheck() {
        viewModelScope.launch {
            _state.update { it.copy(healthCheckRunning = true, healthCheckReport = "Checking AI brain, voice, mic & web…") }
            val s = _state.value
            val lines = mutableListOf<String>()

            // 1. AI Brain check
            when (s.aiProvider) {
                AiProvider.CLOUD_GEMINI -> {
                    val key = settingsStore.loadGeminiApiKey()
                    if (key.isBlank()) {
                        lines += "AI Brain: FAIL (No Gemini API key)"
                    } else {
                        val t0 = System.nanoTime()
                        val res = geminiEngine.testConnection(key, s.geminiModel)
                        val ms = (System.nanoTime() - t0) / 1_000_000L
                        lines += if (res.isSuccess) "AI Brain: OK (Gemini ${s.geminiModel}, ${ms} ms)"
                        else "AI Brain: FAIL (${res.exceptionOrNull()?.message?.take(80)})"
                    }
                }
                AiProvider.LOCAL_GEMMA -> {
                    if (!LlamaEngine.nativeLibLoaded) {
                        lines += "AI Brain: FAIL (Native llama.cpp missing)"
                    } else if (!llamaEngine.isModelLoaded) {
                        lines += "AI Brain: NOT LOADED (Download & Load a model in Models tab)"
                    } else {
                        lines += "AI Brain: OK (${s.modelLabel} loaded • ${llamaEngine.getAccelerationInfo()})"
                    }
                }
            }

            // 2. Voice / TTS check
            lines += "Voice (TTS): ${if (tts.isReady()) "OK (${tts.getVoiceTierLabel()})" else "MISSING (Install Tamil voice)"}"

            // 3. Mic permission check
            val micOk = runCatching {
                androidx.core.content.ContextCompat.checkSelfPermission(
                    getApplication(), android.Manifest.permission.RECORD_AUDIO
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
            lines += "Microphone: ${if (micOk) "OK (Permission granted)" else "MISSING (Enable in Permissions)"}"

            // 4. DuckDuckGo Search check (only when enabled)
            if (s.offlineWebAccessEnabled) {
                val webRes = webSearchTool.search("Tamil Nadu", maxResults = 1)
                lines += "DuckDuckGo Search: ${if (webRes.isSuccess && webRes.getOrNull()?.isNotEmpty() == true) "OK (Live web reachable)" else "LIMITED (Check network)"}"
            } else {
                lines += "DuckDuckGo Search: OFF (Strict offline mode)"
            }

            _state.update {
                it.copy(
                    healthCheckRunning = false,
                    aiErrorActive = lines.any { l -> l.contains(": FAIL") },
                    healthCheckReport = lines.joinToString("\n"),
                    statusText = "Health check finished"
                )
            }
        }
    }

    fun recordReferenceVoiceSample() {
        if (_state.value.referenceVoiceRecording) return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    referenceVoiceRecording = true,
                    referenceVoiceStatus = "Recording 6s sample… Speak naturally in your reference voice."
                )
            }
            val res = refVoiceStore.recordWavSample(durationSec = 6)
            res.onSuccess { file ->
                val analysis = withContext(Dispatchers.Default) {
                    com.kvt.jarvis.voice.VoiceSampleAnalyzer.analyzeWav(file)
                }
                if (analysis != null) {
                    updateSettings {
                        it.copy(
                            speechPitch = analysis.recommendedTtsPitch,
                            speechRate = analysis.recommendedSpeechRate
                        )
                    }
                    _state.update {
                        it.copy(
                            referenceVoiceRecording = false,
                            hasReferenceVoice = true,
                            referenceVoiceStatus = "${analysis.summary}\n(Note: On-device matches pitch & speed. Exact timbre cloning needs LiveKit or a Cloud GPU XTTS/F5-TTS server.)"
                        )
                    }
                } else {
                    _state.update {
                        it.copy(
                            referenceVoiceRecording = false,
                            hasReferenceVoice = true,
                            referenceVoiceStatus = "Saved 6s reference sample (could not estimate pitch — try speaking slightly louder)."
                        )
                    }
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        referenceVoiceRecording = false,
                        referenceVoiceStatus = "Recording failed: ${err.message ?: "error"}"
                    )
                }
            }
        }
    }

    fun importReferenceVoiceSample(uri: Uri) {
        viewModelScope.launch {
            _state.update { it.copy(referenceVoiceStatus = "Importing reference voice sample…") }
            val res = withContext(Dispatchers.IO) { refVoiceStore.importFromUri(uri) }
            res.onSuccess { file ->
                val analysis = withContext(Dispatchers.Default) {
                    com.kvt.jarvis.voice.VoiceSampleAnalyzer.analyzeWav(file)
                }
                if (analysis != null) {
                    updateSettings {
                        it.copy(
                            speechPitch = analysis.recommendedTtsPitch,
                            speechRate = analysis.recommendedSpeechRate
                        )
                    }
                    _state.update {
                        it.copy(
                            hasReferenceVoice = true,
                            referenceVoiceStatus = "${analysis.summary}\n(Note: Exact neural timbre cloning needs LiveKit or a Cloud GPU XTTS/F5-TTS server.)"
                        )
                    }
                } else {
                    _state.update {
                        it.copy(
                            hasReferenceVoice = true,
                            referenceVoiceStatus = "Imported audio sample! Note: Automatic pitch matching works on uncompressed .wav; cloud XTTS/F5-TTS uses any format."
                        )
                    }
                }
            }.onFailure { err ->
                _state.update { it.copy(referenceVoiceStatus = "Import failed: ${err.message}") }
            }
        }
    }

    fun playReferenceVoiceSample() {
        refVoiceStore.playSample().onFailure { err ->
            _state.update { it.copy(referenceVoiceStatus = err.message ?: "Could not play sample") }
        }
    }

    fun clearReferenceVoiceSample() {
        refVoiceStore.clearSample()
        _state.update {
            it.copy(
                hasReferenceVoice = false,
                referenceVoiceStatus = "Reference voice sample cleared"
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        refVoiceStore.stopPlayback()
        stt.destroy()
        tts.close()
        liveKitManager.close()
        geminiLiveManager.release()
        faceTracker.close()
        llamaEngine.unload()
        geminiEngine.unload()
    }

    companion object {
        const val MODEL_LOAD_TIMEOUT_MS = 120_000L
        const val LOCAL_REQUEST_TIMEOUT_MS = 90_000L
        const val CLOUD_REQUEST_TIMEOUT_MS = 35_000L

        private fun buildModelLabel(
            provider: AiProvider,
            geminiKeyReady: Boolean,
            geminiModel: String,
            gemmaLoaded: Boolean
        ): String = when (provider) {
            AiProvider.CLOUD_GEMINI -> if (geminiKeyReady) geminiModel else ""
            AiProvider.LOCAL_GEMMA -> if (gemmaLoaded) "Local Ready" else ""
        }
    }
}
