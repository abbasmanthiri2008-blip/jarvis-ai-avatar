package com.kvt.jarvis

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kvt.jarvis.ai.AiProvider
import com.kvt.jarvis.ai.GeminiApiEngine
import com.kvt.jarvis.ai.LlamaEngine
import com.kvt.jarvis.ai.LocalModelSpec
import com.kvt.jarvis.ai.ModelCatalog
import com.kvt.jarvis.ai.ModelDownloadManager
import com.kvt.jarvis.ai.ModelDownloadProgress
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
import com.kvt.jarvis.voice.LiveKitStatus
import com.kvt.jarvis.voice.LiveKitVoiceManager
import com.kvt.jarvis.voice.LiveKitVoiceState
import com.kvt.jarvis.voice.OnDeviceTamilStt
import com.kvt.jarvis.voice.TamilTts
import com.kvt.jarvis.voice.TtsVoiceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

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
    val googleSearchKeyConfigured: Boolean = false,
    val googleSearchCx: String = "",
    val liveKitUrl: String = "",
    val liveKitTokenConfigured: Boolean = false,
    val liveKitState: LiveKitVoiceState = LiveKitVoiceState(),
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
            aiBusy && queuedRequestCount > 0 -> AiHealthStatus.QUEUED
            aiBusy -> AiHealthStatus.WORKING
            syncDiagnostics.audioDurationMs > 0L -> AiHealthStatus.SPEAKING
            aiErrorActive -> AiHealthStatus.ERROR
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
    private val webSearchTool = WebSearchTool(
        googleApiKeyProvider = { settingsStore.loadGoogleSearchApiKey() },
        googleCxProvider = { settingsStore.loadGoogleSearchCx() }
    )
    private val memory = MemoryStore(app)
    private val cloudClient = CloudAvatarClient()
    private val llamaEngine = LlamaEngine()
    private val liveKitManager = LiveKitVoiceManager(app)
    private val refVoiceStore = com.kvt.jarvis.voice.ReferenceVoiceStore(app)
    private val geminiEngine = GeminiApiEngine(
        apiKeyProvider = { settingsStore.loadGeminiApiKey() },
        modelProvider = { _state.value.geminiModel }
    )

    @Volatile private var latestCameraSnapshotJpeg: ByteArray? = null
    @Volatile private var latestCameraSnapshotTimeMs: Long = 0L
    private val inferenceQueue = com.kvt.jarvis.ai.InferenceQueue(maxPending = 3)
    private val queuedJobs = mutableListOf<kotlinx.coroutines.Job>()
    private var timerJob: kotlinx.coroutines.Job? = null

    private val _state = MutableStateFlow(
        run {
            val savedProvider = settingsStore.loadAiProvider()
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
                googleSearchKeyConfigured = settingsStore.loadGoogleSearchApiKey().isNotBlank(),
                googleSearchCx = settingsStore.loadGoogleSearchCx(),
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
                statusText = if (enabled) "Google Search enabled for offline models"
                else "Strict offline mode — Google Search disabled"
            )
        }
    }

    fun saveGoogleSearchConfig(apiKey: String, cx: String) {
        if (apiKey.isNotBlank()) settingsStore.saveGoogleSearchApiKey(apiKey)
        settingsStore.saveGoogleSearchCx(cx)
        val hasKey = settingsStore.loadGoogleSearchApiKey().isNotBlank()
        val savedCx = settingsStore.loadGoogleSearchCx()
        _state.update {
            it.copy(
                googleSearchKeyConfigured = hasKey,
                googleSearchCx = savedCx,
                statusText = if (hasKey && savedCx.isNotBlank()) {
                    "Google Custom Search API saved — full web results active"
                } else {
                    "Google News RSS search active (add API key + cx for full Google web search)"
                }
            )
        }
    }

    fun clearGoogleSearchKey() {
        settingsStore.saveGoogleSearchApiKey("")
        settingsStore.saveGoogleSearchCx("")
        _state.update {
            it.copy(
                googleSearchKeyConfigured = false,
                googleSearchCx = "",
                statusText = "Google Search API key cleared (key-free Google News RSS still active)"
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

    fun loadCatalogModel(spec: LocalModelSpec) {
        val file = modelManager.modelFile(spec)
        if (!file.exists()) {
            _state.update { it.copy(statusText = "${spec.name} is not downloaded yet.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(aiBusy = true, statusText = "Loading ${spec.name} (${spec.quantization})…") }
            inferenceQueue.enqueue {
                val cfg = _state.value
                llamaEngine.load(file.absolutePath, cfg.llmContextSize, cfg.llmThreads)
            }.getOrElse { Result.failure(it) }.onSuccess {
                llamaEngine.setTemplate(spec.template, spec.name)
                settingsStore.saveAiProvider(AiProvider.LOCAL_GEMMA)
                val accel = llamaEngine.getAccelerationInfo()
                _state.update {
                    it.copy(
                        aiProvider = AiProvider.LOCAL_GEMMA,
                        activeLocalModelId = spec.id,
                        modelLoaded = true,
                        modelLabel = spec.name,
                        accelerationInfo = accel,
                        statusText = "${spec.name} ready • Sequential mode"
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        modelLoaded = false,
                        accelerationInfo = llamaEngine.getAccelerationInfo(),
                        statusText = err.message ?: "Failed to load ${spec.name}"
                    )
                }
            }
            _state.update { it.copy(aiBusy = inferenceQueue.isRunning.value) }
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
                accelerationInfo = llamaEngine.getAccelerationInfo(),
                statusText = "Deleted ${spec.name}"
            )
        }
    }

    fun loadGemmaModel(uri: Uri) {
        viewModelScope.launch {
            _state.update { it.copy(aiBusy = true, statusText = "Copying GGUF model to private storage…") }
            try {
                val modelFile = withContext(Dispatchers.IO) {
                    val dir = File(getApplication<Application>().filesDir, "models").apply { mkdirs() }
                    val target = File(dir, "gemma-2-2b-it-Q4_K_M.gguf")
                    getApplication<Application>().contentResolver.openInputStream(uri).use { input ->
                        requireNotNull(input) { "Cannot open selected GGUF file" }
                        target.outputStream().buffered().use { output ->
                            input.buffered().copyTo(output, 1024 * 1024)
                        }
                    }
                    target
                }
                _state.update { it.copy(statusText = "Loading GGUF model…") }
                inferenceQueue.enqueue {
                    val cfg = _state.value
                    llamaEngine.load(modelFile.absolutePath, cfg.llmContextSize, cfg.llmThreads)
                }.getOrElse { Result.failure(it) }.onSuccess {
                    settingsStore.saveAiProvider(AiProvider.LOCAL_GEMMA)
                    _state.update {
                        it.copy(
                            aiProvider = AiProvider.LOCAL_GEMMA,
                            modelLoaded = true,
                            modelLabel = "Custom GGUF",
                            accelerationInfo = llamaEngine.getAccelerationInfo(),
                            statusText = "Local AI ready"
                        )
                    }
                }.onFailure { err ->
                    _state.update {
                        it.copy(
                            modelLoaded = false,
                            modelLabel = "",
                            accelerationInfo = llamaEngine.getAccelerationInfo(),
                            statusText = err.message ?: "Could not load GGUF model"
                        )
                    }
                }
            } catch (e: Exception) {
                _state.update { it.copy(modelLoaded = false, statusText = "Model error: ${e.message}") }
            } finally {
                _state.update { it.copy(aiBusy = inferenceQueue.isRunning.value) }
            }
        }
    }

    fun cancelGeneration() {
        llamaEngine.cancelGeneration()
        synchronized(queuedJobs) {
            queuedJobs.forEach { it.cancel() }
            queuedJobs.clear()
        }
        timerJob?.cancel()
        timerJob = null
        _state.update {
            it.copy(
                aiBusy = false,
                aiElapsedSeconds = 0,
                statusText = "Generation & queue stopped"
            )
        }
    }

    fun sendUserPrompt(text: String, speakReply: Boolean = true) {
        val prompt = text.trim()
        if (prompt.isEmpty()) return

        memory.addMessage("நீ", prompt, AvatarExpression.NEUTRAL)
        _state.update {
            it.copy(
                messages = memory.getRecentMessages(),
                aiBusy = true,
                statusText = if (inferenceQueue.isRunning.value)
                    "Queued sequentially behind active prompt…" else "JARVIS யோசிக்கிறது…"
            )
        }
        syncEngine.setExpression(AvatarExpression.THINKING, holdMs = 5000L)
        _state.update { it.copy(activeExpression = AvatarExpression.THINKING) }

        val snap = _state.value
        val activeEngineReady = when (snap.aiProvider) {
            AiProvider.CLOUD_GEMINI -> geminiEngine.isModelLoaded
            AiProvider.LOCAL_GEMMA -> llamaEngine.isModelLoaded
        }

        if (!activeEngineReady) {
            val hint = if (snap.aiProvider == AiProvider.CLOUD_GEMINI) {
                "Gemini API Key இன்னும் சேர்க்கப்படவில்லை. System → AI Brain பகுதியில் உங்கள் API Key-ஐ சேர்த்து 'Save & Test' அழுத்துங்கள்!"
            } else {
                "Models பக்கத்தில் ஒரு free model (எ.கா. Gemma 3 1B அல்லது Qwen 2.5 1.5B) download செய்து Load செய்யுங்கள்!"
            }
            val emo = AvatarExpression.THINKING
            memory.addMessage("JARVIS", hint, emo)
            _state.update {
                it.copy(
                    messages = memory.getRecentMessages(),
                    aiBusy = false,
                    aiElapsedSeconds = 0,
                    activeExpression = emo,
                    statusText = if (snap.aiProvider == AiProvider.CLOUD_GEMINI)
                        "Gemini key needed (System tab)" else "Select a model in Models tab"
                )
            }
            if (speakReply) speakWithAvatar(hint, emo)
            return
        }

        lateinit var job: kotlinx.coroutines.Job
        job = viewModelScope.launch {
            val qRes = inferenceQueue.enqueue {
                // Start elapsed timer only once this prompt actually holds the execution slot
                timerJob?.cancel()
                _state.update { it.copy(aiBusy = true, aiElapsedSeconds = 0, statusText = "JARVIS யோசிக்கிறது…") }
                timerJob = viewModelScope.launch {
                    var sec = 0
                    while (_state.value.aiBusy) {
                        kotlinx.coroutines.delay(1000L)
                        sec++
                        _state.update { it.copy(aiElapsedSeconds = sec) }
                    }
                }

                try {
                    val historyPairs = _state.value.messages
                        .dropLast(1)
                        .windowed(size = 2, step = 1)
                        .filter { it[0].role == "நீ" && it[1].role == "JARVIS" }
                        .map { it[0].text to it[1].text }
                    val facts = _state.value.memoryFacts.map { it.content }
                    val skillInstructions = SkillPromptComposer.composeInstructions(_state.value.skills)
                    val userCtx = _state.value.userVisualContext
                    val userMood = if (userCtx.faceDetected) {
                        when {
                            userCtx.smileScore > 0.5f -> "smiling"
                            userCtx.surpriseScore > 0.55f -> "surprised"
                            userCtx.frownScore > 0.5f -> "concerned"
                            else -> "neutral"
                        }
                    } else null

                    var webContext = ""
                    var searchedWeb = false
                    val allowWeb = _state.value.offlineWebAccessEnabled ||
                        prompt.startsWith("/web ", ignoreCase = true) ||
                        prompt.startsWith("/google ", ignoreCase = true)
                    if (allowWeb && WebSearchTool.shouldSearch(prompt)) {
                        _state.update { it.copy(statusText = "Searching Google…") }
                        webSearchTool.search(prompt, maxResults = 3).onSuccess { results ->
                            if (results.isNotEmpty()) {
                                webContext = WebSearchTool.formatSnippetsForPrompt(results)
                                searchedWeb = true
                            }
                        }
                    }

                    val t0Ns = System.nanoTime()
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
                                webContext = webContext
                            )
                        }
                        AiProvider.LOCAL_GEMMA -> {
                            llamaEngine.replyWithContext(
                                prompt = cleanPrompt,
                                conversation = historyPairs,
                                memoryFacts = facts,
                                userMoodHint = userMood,
                                skillInstructions = skillInstructions,
                                webContext = webContext
                            )
                        }
                    }
                    val elapsedMs = (System.nanoTime() - t0Ns) / 1_000_000L
                    Triple(replyRes, searchedWeb, elapsedMs)
                } finally {
                    timerJob?.cancel()
                    timerJob = null
                }
            }

            synchronized(queuedJobs) { queuedJobs.remove(job) }

            qRes.onSuccess { (replyRes, searchedWeb, elapsedMs) ->
                replyRes.onSuccess { reply ->
                    val finalText = reply.displayText.trim().ifEmpty {
                        "சரி சார், மீண்டும் ஒருமுறை தெளிவாகச் சொல்லுங்கள்."
                    }
                    memory.addMessage("JARVIS", finalText, reply.emotion)
                    val secText = "${"%.1f".format(elapsedMs / 1000.0)}s"
                    val badge = if (searchedWeb) " • Google" else ""
                    _state.update {
                        it.copy(
                            messages = memory.getRecentMessages(),
                            activeExpression = reply.emotion,
                            lastLatencyMs = elapsedMs,
                            lastReplyUsedWeb = searchedWeb,
                            aiErrorActive = false,
                            statusText = "${it.aiProvider.shortLabel}$badge • $secText • ${reply.emotion.displayName}"
                        )
                    }
                    if (speakReply) speakWithAvatar(finalText, reply.emotion)
                }.onFailure { err ->
                    val stopped = err.message?.contains("stopped", ignoreCase = true) == true
                    val msg = if (stopped) "நிறுத்தப்பட்டது சார்." else "பிழை: ${err.message}"
                    memory.addMessage("JARVIS", msg, AvatarExpression.SAD)
                    _state.update {
                        it.copy(
                            messages = memory.getRecentMessages(),
                            activeExpression = AvatarExpression.SAD,
                            aiErrorActive = !stopped,
                            statusText = if (stopped) "Generation stopped" else "AI error — check System → Health Check"
                        )
                    }
                    syncEngine.setExpression(AvatarExpression.SAD, holdMs = 3000L)
                }
            }.onFailure { queueErr ->
                if (queueErr !is kotlinx.coroutines.CancellationException) {
                    _state.update {
                        it.copy(statusText = queueErr.message ?: "Request cancelled")
                    }
                }
            }

            val stillBusy = inferenceQueue.isRunning.value || inferenceQueue.currentPendingCount() > 0
            _state.update { it.copy(aiBusy = stillBusy, aiElapsedSeconds = if (stillBusy) it.aiElapsedSeconds else 0) }
        }
        synchronized(queuedJobs) { queuedJobs.add(job) }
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
                    _state.update { it.copy(statusText = "Ready") }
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
        _state.update { it.copy(statusText = "Speech stopped") }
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
        _state.update { it.copy(messages = emptyList(), statusText = "Chat history cleared") }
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

            // 4. Google Search check (only when enabled)
            if (s.offlineWebAccessEnabled) {
                val webRes = webSearchTool.search("Tamil Nadu", maxResults = 1)
                val mode = if (s.googleSearchKeyConfigured && s.googleSearchCx.isNotBlank()) "Custom Search API" else "Google News RSS"
                lines += "Google Search: ${if (webRes.isSuccess && webRes.getOrNull()?.isNotEmpty() == true) "OK ($mode reachable)" else "LIMITED (Check network)"}"
            } else {
                lines += "Google Search: OFF (Strict offline mode)"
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
        faceTracker.close()
        llamaEngine.unload()
        geminiEngine.unload()
    }

    companion object {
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
