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
import com.kvt.jarvis.storage.AvatarSettingsStore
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

data class JarvisUiState(
    val settings: AvatarSettings = AvatarSettings(),
    val aiProvider: AiProvider = AiProvider.LOCAL_GEMMA,
    val geminiApiKeyConfigured: Boolean = false,
    val geminiModel: String = GeminiApiEngine.DEFAULT_MODEL,
    val geminiVisionEnabled: Boolean = false,
    val geminiTestStatus: String = "",
    val geminiTesting: Boolean = false,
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
    val useFrontCamera: Boolean = true,
    val wakeWordServiceRunning: Boolean = false,
    val modelLoaded: Boolean = false,
    val modelLabel: String = "No model loaded • Open Models",
    val nativeLlamaAvailable: Boolean = LlamaEngine.nativeLibLoaded,
    val llmContextSize: Int = 2048,
    val llmThreads: Int = 4,
    val aiBusy: Boolean = false,
    val statusText: String = "Ready • Local-first Mode A",
    val lastSpokenCaption: String = "",
    val ttsStatus: String = "Checking offline Tamil voices…",
    val availableVoices: List<TtsVoiceInfo> = emptyList(),
    val messages: List<StoredMessage> = emptyList(),
    val memoryFacts: List<StoredFact> = emptyList(),
    val pendingConfirmationActionId: String? = null
)

class JarvisViewModel(app: Application) : AndroidViewModel(app) {

    private val settingsStore = AvatarSettingsStore(app)
    val faceTracker = FaceLandmarkerTracker(app)
    val syncEngine = AvatarSyncEngine()
    val automation = AutomationManager(app)
    private val modelManager = ModelDownloadManager(app)
    private val memory = MemoryStore(app)
    private val cloudClient = CloudAvatarClient()
    private val llamaEngine = LlamaEngine()
    private val geminiEngine = GeminiApiEngine(
        apiKeyProvider = { settingsStore.loadGeminiApiKey() },
        modelProvider = { _state.value.geminiModel }
    )

    @Volatile private var latestCameraSnapshotJpeg: ByteArray? = null
    @Volatile private var latestCameraSnapshotTimeMs: Long = 0L

    private val _state = MutableStateFlow(
        run {
            val savedProvider = settingsStore.loadAiProvider()
            val savedModel = settingsStore.loadGeminiModel()
            val keySaved = settingsStore.loadGeminiApiKey().isNotBlank()
            val downloaded = modelManager.downloadedFileIds()
            val label = buildModelLabel(savedProvider, keySaved, savedModel, false)
            JarvisUiState(
                settings = settingsStore.loadSettings(),
                aiProvider = savedProvider,
                geminiApiKeyConfigured = keySaved,
                geminiModel = savedModel,
                geminiVisionEnabled = settingsStore.loadGeminiVisionEnabled(),
                downloadedModelIds = downloaded,
                cloudTokenConfigured = settingsStore.loadCloudToken().isNotBlank(),
                hardwareReport = HardwareCompatibilityChecker.inspect(app),
                messages = memory.getRecentMessages(),
                memoryFacts = memory.getFacts(),
                modelLabel = label
            )
        }
    )
    val state: StateFlow<JarvisUiState> = _state.asStateFlow()

    val tts: TamilTts = TamilTts(
        context = app,
        onStatus = { msg -> _state.update { it.copy(ttsStatus = msg) } },
        onVoicesLoaded = { voices ->
            _state.update { s ->
                val chosen = s.settings.selectedVoiceName ?: voices.firstOrNull()?.name
                s.copy(
                    availableVoices = voices,
                    settings = s.settings.copy(selectedVoiceName = chosen)
                )
            }
            val current = _state.value.settings
            selectVoiceInternal(current.selectedVoiceName, current.speechRate, current.speechPitch)
        }
    )

    private fun selectVoiceInternal(voiceName: String?, rate: Float, pitch: Float) {
        tts.selectVoice(voiceName, rate, pitch)
    }

    val stt = OnDeviceTamilStt(
        context = app,
        onResult = { recognized ->
            _state.update { it.copy(statusText = "Captured: $recognized") }
            sendUserPrompt(recognized, speakReply = true)
        },
        onStatus = { status ->
            _state.update { it.copy(statusText = status) }
        }
    )

    init {
        loadActivePortrait()
    }

    private fun loadActivePortrait() {
        viewModelScope.launch {
            _state.update { it.copy(portraitLoading = true, portraitStatus = "Detecting 478 3D facial landmarks…") }
            val result = withContext(Dispatchers.Default) {
                val (bmp, label) = settingsStore.loadActivePortrait()
                val detected = faceTracker.detectPortrait(bmp, label)
                bmp to detected
            }
            val (bmp, detectedResult) = result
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
        if (!enabled) {
            latestCameraSnapshotJpeg = null
        }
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
                // Save verified key & model automatically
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
            _state.update { it.copy(aiBusy = true, statusText = "Loading ${spec.name}…") }
            val cfg = _state.value
            val res = llamaEngine.load(file.absolutePath, cfg.llmContextSize, cfg.llmThreads)
            res.onSuccess {
                llamaEngine.setTemplate(spec.template, spec.name)
                settingsStore.saveAiProvider(AiProvider.LOCAL_GEMMA)
                _state.update {
                    it.copy(
                        aiProvider = AiProvider.LOCAL_GEMMA,
                        activeLocalModelId = spec.id,
                        modelLoaded = true,
                        modelLabel = "${spec.name} • Loaded (${cfg.llmContextSize} ctx)",
                        statusText = "${spec.name} ready • 100% Offline!"
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        modelLoaded = false,
                        statusText = err.message ?: "Failed to load ${spec.name}"
                    )
                }
            }
            _state.update { it.copy(aiBusy = false) }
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
                modelLabel = if (wasActive) "No model loaded • Open Models" else s.modelLabel,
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
                _state.update { it.copy(statusText = "Loading Gemma 2 2B Q4…") }
                val cfg = _state.value
                val res = llamaEngine.load(modelFile.absolutePath, cfg.llmContextSize, cfg.llmThreads)
                res.onSuccess {
                    settingsStore.saveAiProvider(AiProvider.LOCAL_GEMMA)
                    _state.update {
                        it.copy(
                            aiProvider = AiProvider.LOCAL_GEMMA,
                            modelLoaded = true,
                            modelLabel = "Gemma 2 2B Q4 • Loaded (${cfg.llmContextSize} ctx)",
                            statusText = "Local AI ready • Offline"
                        )
                    }
                }.onFailure { err ->
                    _state.update {
                        it.copy(
                            modelLoaded = false,
                            modelLabel = "Load unavailable",
                            statusText = err.message ?: "Could not load GGUF model"
                        )
                    }
                }
            } catch (e: Exception) {
                _state.update { it.copy(modelLoaded = false, statusText = "Model error: ${e.message}") }
            } finally {
                _state.update { it.copy(aiBusy = false) }
            }
        }
    }

    fun sendUserPrompt(text: String, speakReply: Boolean = true) {
        val prompt = text.trim()
        if (prompt.isEmpty() || _state.value.aiBusy) return

        memory.addMessage("நீ", prompt, AvatarExpression.NEUTRAL)
        _state.update {
            it.copy(
                messages = memory.getRecentMessages(),
                aiBusy = true,
                statusText = "JARVIS யோசிக்கிறது…"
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
                "Gemini API Key இன்னும் சேர்க்கப்படவில்லை. System → AI Brain பகுதியில் உங்கள் Google AI Studio API Key-ஐ சேர்த்து 'Save & Test' அழுத்துங்கள்!"
            } else {
                "Gemma 2 GGUF மாடல் இன்னும் ஏற்றப்படவில்லை. System → AI Brain-ல் Cloud Gemini API Key சேர்க்கலாம், அல்லது Chat-ல் gemma-2-2b-it-Q4_K_M.gguf கோப்பைத் தேர்ந்தெடுக்கலாம்!"
            }
            val emo = AvatarExpression.THINKING
            memory.addMessage("JARVIS", hint, emo)
            _state.update {
                it.copy(
                    messages = memory.getRecentMessages(),
                    aiBusy = false,
                    activeExpression = emo,
                    statusText = if (snap.aiProvider == AiProvider.CLOUD_GEMINI)
                        "Gemini API key required" else "Gemma 2 model not loaded"
                )
            }
            if (speakReply) speakWithAvatar(hint, emo)
            return
        }

        viewModelScope.launch {
            val historyPairs = _state.value.messages
                .windowed(size = 2, step = 1)
                .filter { it[0].role == "நீ" && it[1].role == "JARVIS" }
                .map { it[0].text to it[1].text }
            val facts = _state.value.memoryFacts.map { it.content }
            val userCtx = _state.value.userVisualContext
            val userMood = if (userCtx.faceDetected) {
                when {
                    userCtx.smileScore > 0.5f -> "smiling"
                    userCtx.surpriseScore > 0.55f -> "surprised"
                    userCtx.frownScore > 0.5f -> "concerned"
                    else -> "neutral"
                }
            } else null

            val replyRes = when (_state.value.aiProvider) {
                AiProvider.CLOUD_GEMINI -> {
                    val nowMs = System.nanoTime() / 1_000_000L
                    val freshImg = if (_state.value.geminiVisionEnabled &&
                        _state.value.settings.enableUserCameraContext &&
                        latestCameraSnapshotJpeg != null &&
                        (nowMs - latestCameraSnapshotTimeMs) < 3500L
                    ) latestCameraSnapshotJpeg else null

                    geminiEngine.replyWithImage(
                        prompt = prompt,
                        conversation = historyPairs,
                        memoryFacts = facts,
                        userMoodHint = userMood,
                        imageJpegBytes = freshImg
                    )
                }
                AiProvider.LOCAL_GEMMA -> {
                    llamaEngine.reply(prompt, historyPairs, facts, userMood)
                }
            }

            replyRes.onSuccess { reply ->
                memory.addMessage("JARVIS", reply.displayText, reply.emotion)
                _state.update {
                    it.copy(
                        messages = memory.getRecentMessages(),
                        aiBusy = false,
                        activeExpression = reply.emotion,
                        statusText = "${it.aiProvider.shortLabel} • Emotion: ${reply.emotion.displayName}"
                    )
                }
                if (speakReply) speakWithAvatar(reply.displayText, reply.emotion)
            }.onFailure { err ->
                val msg = "பிழை: ${err.message}"
                memory.addMessage("JARVIS", msg, AvatarExpression.SAD)
                _state.update {
                    it.copy(
                        messages = memory.getRecentMessages(),
                        aiBusy = false,
                        activeExpression = AvatarExpression.SAD,
                        statusText = "Generation failed"
                    )
                }
                syncEngine.setExpression(AvatarExpression.SAD, holdMs = 3500L)
            }
        }
    }

    /**
     * Speaks Tamil text with REAL synchronized lip animation:
     * - Builds Tamil phoneme → viseme timeline
     * - Synthesizes offline Tamil WAV via `TamilTts.synthesizeToFile()`
     * - Extracts real PCM RMS envelope and binds the MediaPlayer playback clock
     * - Falls back cleanly to live visual Tamil phoneme playback if no offline Tamil voice is installed
     */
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
                statusText = if (settings.renderMode == AvatarRenderMode.CLOUD_ADVANCED) {
                    "Mode B ready • Using local preview until cloud GPU session connected"
                } else {
                    "Speaking (${emotion.displayName}) • Tamil Lip-Sync"
                }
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
                    _state.update { it.copy(statusText = "Ready • Synced playback complete") }
                }
            )
        } else {
            // Honest visual phoneme preview when device lacks offline Tamil TTS pack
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

    override fun onCleared() {
        super.onCleared()
        stt.destroy()
        tts.close()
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
            AiProvider.CLOUD_GEMINI ->
                if (geminiKeyReady) "Gemini • $geminiModel (Ready)"
                else "Gemini • API Key needed"
            AiProvider.LOCAL_GEMMA ->
                if (gemmaLoaded) "Gemma 2 2B Q4 • Loaded"
                else if (LlamaEngine.nativeLibLoaded) "Gemma 2 2B Q4 • Ready to load"
                else "Gemma 2 JNI • llama.cpp source required"
        }
    }
}
