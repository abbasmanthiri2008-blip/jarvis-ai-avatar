package com.kvt.jarvis.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.kvt.jarvis.JarvisUiState
import com.kvt.jarvis.JarvisViewModel
import com.kvt.jarvis.ai.AiProvider
import com.kvt.jarvis.ai.GeminiApiEngine
import com.kvt.jarvis.ui.theme.JarvisColors
import com.kvt.jarvis.voice.GeminiLiveManager
import com.kvt.jarvis.voice.GeminiLiveStatus
import com.kvt.jarvis.voice.LiveKitStatus
import com.kvt.jarvis.voice.WakeWordService

@Composable
fun SystemScreen(
    state: JarvisUiState,
    vm: JarvisViewModel
) {
    val context = LocalContext.current
    var newFact by remember { mutableStateOf("") }
    var geminiKeyDraft by remember { mutableStateOf("") }
    var geminiModelDraft by remember(state.geminiModel) { mutableStateOf(state.geminiModel) }
    var geminiLiveVoice by remember(state.geminiLiveState.voiceName) { mutableStateOf(state.geminiLiveState.voiceName) }
    var liveKitUrlDraft by remember(state.liveKitUrl) { mutableStateOf(state.liveKitUrl) }
    var liveKitTokenDraft by remember { mutableStateOf("") }
    var customSkillName by remember { mutableStateOf("") }
    var customSkillInstr by remember { mutableStateOf("") }

    val wakePerm = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        if (perms[Manifest.permission.RECORD_AUDIO] == true) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, WakeWordService::class.java))
            }.onSuccess {
                vm.setWakeWordRunning(true)
            }.onFailure { err ->
                vm.reportStatus("Wake-word service blocked: ${err.message ?: "OS restriction"}")
            }
        }
    }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var micGranted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    var camGranted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var notifGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        )
    }

    fun refreshPermissions() {
        micGranted = runCatching {
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        camGranted = runCatching {
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        notifGranted = Build.VERSION.SDK_INT < 33 || runCatching {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) refreshPermissions()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshPermissions() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(JarvisColors.Background)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            androidx.compose.foundation.Image(
                painter = androidx.compose.ui.res.painterResource(id = com.kvt.jarvis.R.drawable.jarvis_logo_mark),
                contentDescription = "JARVIS",
                modifier = Modifier
                    .size(34.dp)
                    .then(Modifier)
            )
            Column {
                Text(
                    "System • Permissions • AI",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "Enable permissions, voice packs & brain settings in one place",
                    style = MaterialTheme.typography.labelSmall,
                    color = JarvisColors.TextSecondary
                )
            }
        }

        // 0A. Live AI Health Check (Working or Not!)
        val hs = state.aiHealthStatus
        val hsColor = when (hs) {
            com.kvt.jarvis.AiHealthStatus.ONLINE -> JarvisColors.Emerald
            com.kvt.jarvis.AiHealthStatus.WORKING -> JarvisColors.Cyan
            com.kvt.jarvis.AiHealthStatus.QUEUED -> JarvisColors.Amber
            com.kvt.jarvis.AiHealthStatus.SPEAKING -> JarvisColors.Gold
            com.kvt.jarvis.AiHealthStatus.OFFLINE -> JarvisColors.Amber
            com.kvt.jarvis.AiHealthStatus.ERROR -> JarvisColors.Coral
        }
        Card(
            colors = CardDefaults.cardColors(containerColor = JarvisColors.Surface),
            shape = RoundedCornerShape(18.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, hsColor.copy(alpha = 0.65f))
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "AI Status: ${hs.shortLabel}",
                        color = hsColor,
                        fontWeight = FontWeight.Bold
                    )
                    Button(
                        enabled = !state.healthCheckRunning,
                        onClick = { vm.runAiHealthCheck() }
                    ) {
                        Text(if (state.healthCheckRunning) "Checking…" else "Run Health Check", style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (state.healthCheckReport.isNotBlank()) {
                    Text(
                        state.healthCheckReport,
                        style = MaterialTheme.typography.labelSmall,
                        color = JarvisColors.TextPrimary
                    )
                } else {
                    Text(
                        "Tap 'Run Health Check' to verify AI brain, voice (TTS), mic permission, and internet access.",
                        style = MaterialTheme.typography.labelSmall,
                        color = JarvisColors.TextSecondary
                    )
                }
            }
        }

        // 0. In-App Permission Center (All permissions in one place!)
        Card(
            colors = CardDefaults.cardColors(containerColor = JarvisColors.Surface),
            shape = RoundedCornerShape(18.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, JarvisColors.CardBorderGlow)
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Permissions & Voice Center", color = JarvisColors.Cyan, fontWeight = FontWeight.Bold)
                PermissionRow(
                    title = "Microphone (Voice Input)",
                    granted = micGranted,
                    onEnable = { runCatching { permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO)) } }
                )
                PermissionRow(
                    title = "Camera (Live Tracking & Vision)",
                    granted = camGranted,
                    onEnable = { runCatching { permLauncher.launch(arrayOf(Manifest.permission.CAMERA)) } }
                )
                if (Build.VERSION.SDK_INT >= 33) {
                    PermissionRow(
                        title = "Notifications (Service & Downloads)",
                        granted = notifGranted,
                        onEnable = { runCatching { permLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) } }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Phone Voice Pack (TTS)", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            state.ttsVoiceTier,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (state.ttsVoiceTier.contains("Tamil", true)) JarvisColors.Emerald else JarvisColors.Amber
                        )
                    }
                    OutlinedButton(onClick = { vm.requestAutomationConfirmation("open_tts") }) {
                        Text("TTS Settings", style = MaterialTheme.typography.labelSmall)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val missing = buildList {
                        if (!micGranted) add(Manifest.permission.RECORD_AUDIO)
                        if (!camGranted) add(Manifest.permission.CAMERA)
                        if (Build.VERSION.SDK_INT >= 33 && !notifGranted) add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    Button(
                        enabled = missing.isNotEmpty(),
                        onClick = { runCatching { permLauncher.launch(missing.toTypedArray()) } },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (missing.isEmpty()) "All Permissions Enabled" else "Enable All Missing")
                    }
                    OutlinedButton(onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    android.net.Uri.fromParts("package", context.packageName, null)
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }) {
                        Text("App Info")
                    }
                }
            }
        }

        // 0. Gemini Live Real-Time Voice Card (integrated from jeshinjs/Jarvis_android_Assistant)
        Card(colors = CardDefaults.cardColors(containerColor = JarvisColors.Surface), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Gemini Live Real-Time Voice", color = JarvisColors.Cyan, fontWeight = FontWeight.Bold)
                Text(
                    "Direct bidirectional WebSocket voice (16 kHz mic in → 24 kHz audio out with echo cancellation & barge-in). Uses your Keystore Gemini API key.",
                    style = MaterialTheme.typography.labelSmall,
                    color = JarvisColors.TextSecondary
                )
                OutlinedTextField(
                    value = geminiKeyDraft,
                    onValueChange = { geminiKeyDraft = it },
                    label = {
                        Text(
                            if (state.geminiApiKeyConfigured) "Gemini API Key (Saved in Keystore — replace)"
                            else "Gemini API Key (required for Live Voice)"
                        )
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    GeminiLiveManager.AVAILABLE_VOICES.forEach { voice ->
                        FilterChip(
                            selected = geminiLiveVoice == voice,
                            onClick = { geminiLiveVoice = voice },
                            label = { Text(voice, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val gl = state.geminiLiveState
                    Button(onClick = {
                        vm.toggleGeminiLiveVoice(geminiKeyDraft, geminiLiveVoice)
                        if (geminiKeyDraft.isNotBlank()) geminiKeyDraft = ""
                    }) {
                        Text(if (gl.isActive) "Disconnect Live Voice" else "Start Live Voice")
                    }
                    if (gl.isActive) {
                        OutlinedButton(onClick = { vm.toggleGeminiLiveMute() }) {
                            Text(if (gl.muted) "Unmute" else "Mute")
                        }
                    }
                }
                Text(
                    "${state.geminiLiveState.status.name}: ${state.geminiLiveState.statusMessage}",
                    style = MaterialTheme.typography.labelSmall,
                    color = when (state.geminiLiveState.status) {
                        GeminiLiveStatus.LISTENING,
                        GeminiLiveStatus.USER_SPEAKING,
                        GeminiLiveStatus.SPEAKING -> JarvisColors.Emerald
                        GeminiLiveStatus.ERROR -> JarvisColors.Amber
                        else -> JarvisColors.TextSecondary
                    }
                )
            }
        }

        // 1. LiveKit Real-Time Voice Agent Card
        Card(colors = CardDefaults.cardColors(containerColor = JarvisColors.Surface), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("LiveKit Real-Time Voice", color = JarvisColors.Cyan, fontWeight = FontWeight.Bold)
                Text(
                    "Connect to a LiveKit Cloud (free tier: 5,000 min/mo) or self-hosted WebRTC voice agent room using wss:// TLS.",
                    style = MaterialTheme.typography.labelSmall,
                    color = JarvisColors.TextSecondary
                )
                OutlinedTextField(
                    value = liveKitUrlDraft,
                    onValueChange = { liveKitUrlDraft = it },
                    label = { Text("LiveKit URL (wss://your-project.livekit.cloud)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = liveKitTokenDraft,
                    onValueChange = { liveKitTokenDraft = it },
                    label = {
                        Text(
                            if (state.liveKitTokenConfigured) "Room Token (Saved in Keystore — replace)"
                            else "LiveKit Room Access Token"
                        )
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        vm.saveLiveKitConfig(liveKitUrlDraft, liveKitTokenDraft)
                        if (liveKitTokenDraft.isNotBlank()) liveKitTokenDraft = ""
                        vm.toggleLiveKitCall()
                    }) {
                        val lkStatus = state.liveKitState.status
                        Text(
                            if (lkStatus == LiveKitStatus.CONNECTED || lkStatus == LiveKitStatus.CONNECTING)
                                "Disconnect" else "Save & Connect Voice"
                        )
                    }
                    if (state.liveKitTokenConfigured) {
                        OutlinedButton(onClick = { vm.clearLiveKitToken() }) {
                            Text("Clear")
                        }
                    }
                }
                Text(
                    "${state.liveKitState.status.name}: ${state.liveKitState.statusMessage}",
                    style = MaterialTheme.typography.labelSmall,
                    color = when (state.liveKitState.status) {
                        LiveKitStatus.CONNECTED -> JarvisColors.Emerald
                        LiveKitStatus.ERROR -> JarvisColors.Amber
                        else -> JarvisColors.TextSecondary
                    }
                )
            }
        }

        // 2. AI Brain (Cloud Gemini / Offline Local + Internet Search Toggle)
        Card(colors = CardDefaults.cardColors(containerColor = JarvisColors.Surface), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("AI Brain (Iron Man Fast Mode Active)", color = JarvisColors.Cyan, fontWeight = FontWeight.Bold)
                Text(
                    "Answers tuned for minimal thinking delay (Gemini thinking_level=low, local max 128 tokens + crisp Tamil JARVIS persona).",
                    style = MaterialTheme.typography.labelSmall,
                    color = JarvisColors.Emerald
                )

                // Offline Model DuckDuckGo Search Switch
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Offline Model DuckDuckGo Search", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Lets Gemma/Qwen/Llama/Dolphin search DuckDuckGo live (Instant Answer + Lite HTML + Wikipedia fallback, no API key). Use /ddg or /web.",
                            style = MaterialTheme.typography.labelSmall,
                            color = JarvisColors.TextSecondary
                        )
                    }
                    Switch(
                        checked = state.offlineWebAccessEnabled,
                        onCheckedChange = { vm.setOfflineWebAccessEnabled(it) }
                    )
                }

                HorizontalDivider(color = JarvisColors.CardBorder)

                AiProvider.entries.forEach { provider ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        RadioButton(
                            selected = state.aiProvider == provider,
                            onClick = { vm.setAiProvider(provider) }
                        )
                        Column {
                            Text(provider.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        }
                    }
                }

                if (state.aiProvider == AiProvider.CLOUD_GEMINI) {
                    OutlinedTextField(
                        value = geminiKeyDraft,
                        onValueChange = { geminiKeyDraft = it },
                        label = {
                            Text(
                                if (state.geminiApiKeyConfigured) "Gemini API Key (Saved — enter to replace)"
                                else "Gemini API Key"
                            )
                        },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        GeminiApiEngine.RECOMMENDED_MODELS.forEach { opt ->
                            FilterChip(
                                selected = geminiModelDraft == opt.id,
                                onClick = {
                                    geminiModelDraft = opt.id
                                    vm.saveGeminiConfig("", opt.id)
                                },
                                label = { Text(opt.label, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = geminiModelDraft,
                        onValueChange = { geminiModelDraft = it },
                        label = { Text("Model ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Front-Camera Vision Snapshot", style = MaterialTheme.typography.bodySmall)
                            Text("Send small camera frame when Call Camera is ON", style = MaterialTheme.typography.labelSmall, color = JarvisColors.TextSecondary)
                        }
                        Switch(checked = state.geminiVisionEnabled, onCheckedChange = { vm.setGeminiVisionEnabled(it) })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = !state.geminiTesting,
                            onClick = {
                                vm.testGeminiConnection(geminiKeyDraft, geminiModelDraft)
                                if (geminiKeyDraft.isNotBlank()) geminiKeyDraft = ""
                            }
                        ) {
                            if (state.geminiTesting) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.Black)
                            else Text("Save & Test Gemini")
                        }
                        if (state.geminiApiKeyConfigured) {
                            OutlinedButton(onClick = { vm.clearGeminiApiKey() }) { Text("Clear Key") }
                        }
                    }
                    if (state.geminiTestStatus.isNotBlank()) {
                        Text(
                            state.geminiTestStatus,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (state.geminiTestStatus.startsWith("Connected")) JarvisColors.Emerald else JarvisColors.Amber
                        )
                    }
                } else {
                    Text(
                        "Runtime: ${state.accelerationInfo}",
                        style = MaterialTheme.typography.labelSmall,
                        color = JarvisColors.Emerald
                    )
                    Text(
                        "Context: ${state.llmContextSize} tokens • Threads: ${state.llmThreads} (anti-throttle cap 2–4) • Sequential queue",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(1024, 1536, 2048, 3072).forEach { ctx ->
                            FilterChip(
                                selected = state.llmContextSize == ctx,
                                onClick = { vm.updateLlmConfig(ctx, state.llmThreads) },
                                label = { Text("$ctx") }
                            )
                        }
                    }
                }
            }
        }

        // 3. AI Skill Pack Manager (Built-in + Custom)
        Card(colors = CardDefaults.cardColors(containerColor = JarvisColors.Surface), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val activeCount = state.skills.count { it.enabled }
                Text("AI Skill Pack ($activeCount active)", color = JarvisColors.Cyan, fontWeight = FontWeight.Bold)
                Text(
                    "Active skills guide both Cloud Gemini and offline llama.cpp models and add quick-action chips to Chat.",
                    style = MaterialTheme.typography.labelSmall,
                    color = JarvisColors.TextSecondary
                )
                state.skills.forEach { skill ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("${skill.name} • ${skill.tamilName}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                            Text(skill.description, style = MaterialTheme.typography.labelSmall, color = JarvisColors.TextSecondary)
                        }
                        if (!skill.isBuiltIn) {
                            IconButton(onClick = { vm.deleteCustomSkill(skill.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete skill", tint = JarvisColors.TextSecondary, modifier = Modifier.size(18.dp))
                            }
                        }
                        Switch(checked = skill.enabled, onCheckedChange = { vm.toggleSkill(skill.id) })
                    }
                }

                HorizontalDivider(color = JarvisColors.CardBorder)
                Text("Add Custom Skill", style = MaterialTheme.typography.labelMedium, color = JarvisColors.Cyan)
                OutlinedTextField(
                    value = customSkillName,
                    onValueChange = { customSkillName = it },
                    label = { Text("Skill name (e.g. Exam Coach)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = customSkillInstr,
                    onValueChange = { customSkillInstr = it },
                    label = { Text("Instruction (how JARVIS should behave)") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    enabled = customSkillName.isNotBlank() && customSkillInstr.isNotBlank(),
                    onClick = {
                        vm.addCustomSkill(customSkillName, customSkillInstr)
                        customSkillName = ""
                        customSkillInstr = ""
                    }
                ) {
                    Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add Skill")
                }
            }
        }

        // 4. Live A/V Sync Telemetry
        Card(colors = CardDefaults.cardColors(containerColor = JarvisColors.Surface), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("A/V Synchronization Diagnostics", color = JarvisColors.Cyan, fontWeight = FontWeight.Bold)
                val d = state.syncDiagnostics
                Text("Sync Clock: ${d.syncMethod}", style = MaterialTheme.typography.bodySmall)
                Text("Frame Rate: ${d.currentFps} fps • Active Viseme: ${d.activeViseme.name}", style = MaterialTheme.typography.bodySmall)
                Text("Audio Pos: ${d.audioPositionMs} / ${d.audioDurationMs} ms • Drift: ${d.estimatedDriftMs} ms", style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(
                    progress = { d.rmsEnergy.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    color = JarvisColors.Emerald
                )
            }
        }

        // 5. Wake-Word Foreground Service
        Card(colors = CardDefaults.cardColors(containerColor = JarvisColors.Surface), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Hey JARVIS Wake-Word Service", color = JarvisColors.Cyan, fontWeight = FontWeight.Bold)
                Button(onClick = {
                    if (state.wakeWordServiceRunning) {
                        runCatching {
                            context.startService(Intent(context, WakeWordService::class.java).apply { action = WakeWordService.ACTION_STOP })
                        }
                        vm.setWakeWordRunning(false)
                    } else {
                        val perms = buildList {
                            add(Manifest.permission.RECORD_AUDIO)
                            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                        }.toTypedArray()
                        val audioOk = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                        if (audioOk) {
                            runCatching {
                                ContextCompat.startForegroundService(context, Intent(context, WakeWordService::class.java))
                            }.onSuccess {
                                vm.setWakeWordRunning(true)
                            }.onFailure { err ->
                                vm.reportStatus("Wake-word service blocked: ${err.message ?: "OS restriction"}")
                            }
                        } else {
                            runCatching { wakePerm.launch(perms) }
                        }
                    }
                }) {
                    Text(if (state.wakeWordServiceRunning) "Stop Wake-Word Service" else "Start Wake-Word Service")
                }
            }
        }

        // 6. Local SQLite Memory Store
        Card(colors = CardDefaults.cardColors(containerColor = JarvisColors.Surface), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Local Memory Store (${state.memoryFacts.size} facts)", color = JarvisColors.Cyan, fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = newFact,
                        onValueChange = { newFact = it },
                        label = { Text("Add fact to remember") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { vm.addMemoryFact(newFact); newFact = "" }) {
                        Icon(Icons.Default.Add, contentDescription = "Save Fact", tint = JarvisColors.Cyan)
                    }
                }
                state.memoryFacts.forEach { fact ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("• ${fact.content}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        IconButton(onClick = { vm.deleteMemoryFact(fact.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = JarvisColors.TextSecondary, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        // 7. Safe Confirmed Android Automation
        Card(colors = CardDefaults.cardColors(containerColor = JarvisColors.Surface), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Safe Android Automation", color = JarvisColors.Cyan, fontWeight = FontWeight.Bold)
                vm.automation.availableActions().forEach { action ->
                    OutlinedButton(
                        onClick = { vm.requestAutomationConfirmation(action.id) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(action.title, style = MaterialTheme.typography.bodySmall)
                            Text(action.tamilSubtitle, style = MaterialTheme.typography.labelSmall, color = JarvisColors.TextSecondary)
                        }
                    }
                }
            }
        }
        // 8. Conditional Last Crash Log card (only shown if a previous crash occurred)
        if (state.lastCrashLog.isNotBlank()) {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF2B1717)), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Last Crash Log (for debugging)", color = JarvisColors.Coral, fontWeight = FontWeight.Bold)
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(
                            state.lastCrashLog.take(1500),
                            style = MaterialTheme.typography.labelSmall,
                            color = JarvisColors.TextPrimary
                        )
                    }
                    OutlinedButton(onClick = { vm.clearCrashLog() }) {
                        Text("Clear Crash Log")
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    granted: Boolean,
    onEnable: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            Text(
                if (granted) "GRANTED" else "NOT ENABLED",
                style = MaterialTheme.typography.labelSmall,
                color = if (granted) JarvisColors.Emerald else JarvisColors.Amber
            )
        }
        if (granted) {
            Surface(
                color = JarvisColors.Emerald.copy(alpha = 0.16f),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(
                    "ON",
                    color = JarvisColors.Emerald,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        } else {
            FilledTonalButton(onClick = onEnable) {
                Text("Enable", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
