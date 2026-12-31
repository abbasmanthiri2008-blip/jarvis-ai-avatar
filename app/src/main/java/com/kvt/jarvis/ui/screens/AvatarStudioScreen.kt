package com.kvt.jarvis.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.kvt.jarvis.JarvisUiState
import com.kvt.jarvis.JarvisViewModel
import com.kvt.jarvis.avatar.AnimationQuality
import com.kvt.jarvis.avatar.AvatarExpression
import com.kvt.jarvis.avatar.AvatarGLSurfaceView
import com.kvt.jarvis.avatar.AvatarRenderMode
import com.kvt.jarvis.ui.theme.JarvisColors
import kotlin.math.roundToInt

@Composable
fun AvatarStudioScreen(
    state: JarvisUiState,
    vm: JarvisViewModel
) {
    val portraitPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) vm.importPortrait(uri)
    }

    var cloudUrlDraft by remember(state.settings.cloudServerUrl) {
        mutableStateOf(state.settings.cloudServerUrl)
    }
    var cloudTokenDraft by remember { mutableStateOf("") }
    var showPrivacyDialog by remember { mutableStateOf(false) }

    val settings = state.settings

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(JarvisColors.Background)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            "Avatar Studio",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = JarvisColors.TextPrimary
        )

        // 1. Live interactive OpenGL preview card
        Card(
            colors = CardDefaults.cardColors(containerColor = JarvisColors.Surface),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .border(1.dp, JarvisColors.CardBorder, RoundedCornerShape(16.dp))
                ) {
                    AvatarGLSurfaceView(
                        bitmap = state.avatarBitmap,
                        faceData = state.detectedFace,
                        syncEngine = vm.syncEngine,
                        settings = settings,
                        showDebugMesh = state.showDebugMesh,
                        modifier = Modifier.fillMaxSize(),
                        onDiagnostics = vm::onSyncDiagnostics,
                        onGpuDetected = vm::onGpuDetected
                    )
                    Surface(
                        color = Color(0xBB060E1A),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                    ) {
                        Text(
                            if (state.detectedFace != null)
                                "478 3D Landmarks • ${state.syncDiagnostics.currentFps} fps"
                            else state.portraitStatus,
                            color = if (state.detectedFace != null) JarvisColors.Emerald else JarvisColors.Amber,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    FilterChip(
                        selected = state.showDebugMesh,
                        onClick = { vm.setDebugMeshVisible(!state.showDebugMesh) },
                        label = { Text("Mesh Overlay", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                    )
                }

                // Upload / Replace / Reset portrait actions
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { portraitPicker.launch("image/*") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Photo, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Upload / Replace")
                    }
                    OutlinedButton(onClick = { vm.resetToDefaultPortrait() }) {
                        Text("Default")
                    }
                }

                Text(
                    state.portraitStatus,
                    style = MaterialTheme.typography.bodySmall,
                    color = JarvisColors.TextSecondary
                )

                // Real expression & blink test strip
                Text("Test Real Facial Expressions", style = MaterialTheme.typography.labelMedium, color = JarvisColors.Cyan)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AvatarExpression.entries.forEach { expr ->
                        FilterChip(
                            selected = state.activeExpression == expr,
                            onClick = { vm.testExpression(expr) },
                            label = { Text(expr.displayName, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.triggerBlink() }) {
                        Icon(Icons.Default.VisibilityOff, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Blink")
                    }
                    Button(onClick = {
                        vm.speakWithAvatar(
                            "வணக்கம்! என் பெயர் ஜார்விஸ். உங்கள் முகபாவனையும் தமிழ் உதட்டு அசைவும் ஒத்திசைவாக இயங்குகின்றன.",
                            state.activeExpression
                        )
                    }) {
                        Icon(Icons.Default.RecordVoiceOver, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Test Tamil Lip-Sync")
                    }
                }
            }
        }

        // 2. Hardware Compatibility Verification & Dual Mode Selector
        StudioSectionCard(title = "Rendering Mode & Hardware Verification") {
            state.hardwareReport?.let { hw ->
                Text(
                    "${hw.deviceModel} • ${hw.androidVersion}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "RAM: ${"%.1f".format(hw.totalRamGb)} GB total (${"%.1f".format(hw.availableRamGb)} GB free) • " +
                        "${hw.cpuCores} cores • ABI: ${hw.primaryAbi} • GLES ${hw.glesVersion}",
                    style = MaterialTheme.typography.labelSmall,
                    color = JarvisColors.TextSecondary
                )
                Text("GPU: ${hw.gpuRenderer} • Vulkan: ${if (hw.hasVulkan) "Yes" else "No"}",
                    style = MaterialTheme.typography.labelSmall, color = JarvisColors.TextSecondary)
                Spacer(Modifier.height(4.dp))
                Text("Mode A: ${hw.localModeVerdict}", style = MaterialTheme.typography.bodySmall, color = JarvisColors.Emerald)
                Text("Mode B: ${hw.cloudModeVerdict}", style = MaterialTheme.typography.bodySmall, color = JarvisColors.Amber)
                hw.warnings.forEach { w ->
                    Text("• $w", style = MaterialTheme.typography.labelSmall, color = JarvisColors.Amber)
                }
            }

            Spacer(Modifier.height(8.dp))
            AvatarRenderMode.entries.forEach { mode ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    RadioButton(
                        selected = settings.renderMode == mode,
                        onClick = { vm.updateSettings { it.copy(renderMode = mode) } }
                    )
                    Column {
                        Text(mode.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text(
                            if (mode == AvatarRenderMode.LOCAL_LIGHTWEIGHT)
                                "On-device MediaPipe 478 landmarks + OpenGL ES 3.0 mesh (<50 MB RAM)"
                            else
                                "Optional HTTPS/WSS CUDA GPU backend (MuseTalk v1.5 + LivePortrait)",
                            style = MaterialTheme.typography.labelSmall,
                            color = JarvisColors.TextSecondary
                        )
                    }
                }
            }
        }

        // 3. Optional Mode B Cloud GPU Connection, Cost & Privacy Disclosure
        if (settings.renderMode == AvatarRenderMode.CLOUD_ADVANCED) {
            StudioSectionCard(title = "Mode B • Cloud GPU Connection (MuseTalk + LivePortrait)") {
                Text(
                    "Cost estimate (self-hosted): T4/L4 GPU ~USD 0.35–0.75/hr, RTX 4090 ~USD 0.35–0.65/hr " +
                        "when active; scale-to-zero avoids idle charges.\n" +
                        "Privacy: Portraits and voice audio leave your device ONLY over HTTPS TLS " +
                        "with your Bearer token after you explicitly consent below.",
                    style = MaterialTheme.typography.bodySmall,
                    color = JarvisColors.TextSecondary
                )

                OutlinedTextField(
                    value = cloudUrlDraft,
                    onValueChange = { cloudUrlDraft = it },
                    label = { Text("HTTPS Server URL (e.g. https://gpu.example.com)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = cloudTokenDraft,
                    onValueChange = { cloudTokenDraft = it },
                    label = {
                        Text(
                            if (state.cloudTokenConfigured) "API Token (Saved in Keystore — enter to replace)"
                            else "Bearer API Token (Encrypted in Keystore)"
                        )
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = settings.cloudPrivacyConsentGiven,
                        onCheckedChange = { checked ->
                            if (checked) showPrivacyDialog = true
                            else vm.updateSettings { it.copy(cloudPrivacyConsentGiven = false) }
                        }
                    )
                    Text(
                        "I consent to sending my avatar photo & speech audio over HTTPS to my configured GPU server.",
                        style = MaterialTheme.typography.labelSmall
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        vm.updateSettings { it.copy(cloudServerUrl = cloudUrlDraft.trim()) }
                        if (cloudTokenDraft.isNotBlank()) {
                            vm.saveCloudToken(cloudTokenDraft)
                            cloudTokenDraft = ""
                        }
                        vm.checkCloudGpuHealth()
                    }) {
                        if (state.cloudChecking) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.Black)
                        } else {
                            Text("Save & Check GPU Health")
                        }
                    }
                }

                state.cloudHealth?.let { h ->
                    Text(
                        "Status: ${if (h.reachable) "Reachable" else "Offline"} • GPU: ${h.gpuName} (${h.vramGb} GB)\n" +
                            "MuseTalk: ${if (h.musetalkReady) "Ready" else "Weights Missing"} • " +
                            "LivePortrait: ${if (h.livePortraitReady) "Ready" else "Weights Missing"}\n${h.message}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (h.reachable && h.musetalkReady) JarvisColors.Emerald else JarvisColors.Amber
                    )
                }
            }
        }

        // 4. Animation Quality, Emotion Intensity & Lip-Sync Calibration
        StudioSectionCard(title = "Animation & Lip-Sync Tuning") {
            Text("Animation Quality", style = MaterialTheme.typography.labelMedium, color = JarvisColors.Cyan)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AnimationQuality.entries.forEach { q ->
                    FilterChip(
                        selected = settings.quality == q,
                        onClick = { vm.updateSettings { it.copy(quality = q) } },
                        label = { Text(q.label, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }

            StudioSlider(
                label = "Emotion Intensity: ${(settings.emotionIntensity * 100).roundToInt()}%",
                value = settings.emotionIntensity,
                range = 0f..1.5f
            ) { v -> vm.updateSettings { it.copy(emotionIntensity = v) } }

            StudioSlider(
                label = "Lip-Sync Sensitivity: ${(settings.lipSyncSensitivity * 100).roundToInt()}%",
                value = settings.lipSyncSensitivity,
                range = 0.4f..1.8f
            ) { v -> vm.updateSettings { it.copy(lipSyncSensitivity = v) } }

            StudioSlider(
                label = "A/V Sync Offset: ${settings.avOffsetMs} ms",
                value = settings.avOffsetMs.toFloat(),
                range = -150f..150f
            ) { v -> vm.updateSettings { it.copy(avOffsetMs = v.roundToInt()) } }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Audio-Driven RMS Lip Sync", style = MaterialTheme.typography.bodySmall)
                Switch(
                    checked = settings.enableAudioDrivenSync,
                    onCheckedChange = { c -> vm.updateSettings { it.copy(enableAudioDrivenSync = c) } }
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Eye Gaze Tracking (Follow User)", style = MaterialTheme.typography.bodySmall)
                Switch(
                    checked = settings.enableEyeGazeTracking,
                    onCheckedChange = { c -> vm.updateSettings { it.copy(enableEyeGazeTracking = c) } }
                )
            }
        }

        // 5. Offline Tamil Voice Selection
        StudioSectionCard(title = "Voice Selection (Offline Tamil TTS)") {
            Text(state.ttsStatus, style = MaterialTheme.typography.bodySmall, color = JarvisColors.TextSecondary)
            if (state.availableVoices.isEmpty()) {
                OutlinedButton(onClick = { vm.requestAutomationConfirmation("open_tts") }) {
                    Text("Open Android TTS Settings to Install Tamil Voice")
                }
            } else {
                state.availableVoices.forEach { voice ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = settings.selectedVoiceName == voice.name,
                            onClick = { vm.updateSettings { it.copy(selectedVoiceName = voice.name) } }
                        )
                        Text(voice.label, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            StudioSlider(
                label = "Speech Rate: ${"%.2f".format(settings.speechRate)}x",
                value = settings.speechRate,
                range = 0.6f..1.5f
            ) { v -> vm.updateSettings { it.copy(speechRate = v) } }

            StudioSlider(
                label = "Voice Pitch: ${"%.2f".format(settings.speechPitch)}x",
                value = settings.speechPitch,
                range = 0.75f..1.3f
            ) { v -> vm.updateSettings { it.copy(speechPitch = v) } }
        }

        // 6. Reference Voice Sample Studio (On-Device Pitch/Rate Matching + Cloud Cloning Hook)
        val audioPicker = rememberLauncherForActivityResult(
            ActivityResultContracts.GetContent()
        ) { uri: Uri? ->
            if (uri != null) vm.importReferenceVoiceSample(uri)
        }
        StudioSectionCard(title = "Reference Voice Sample Studio") {
            Text(
                "Give a 6-second voice sample or upload an audio clip. On-device mode analyzes pitch & cadence " +
                    "to tune your active voice; exact zero-shot voice cloning (timbre) requires a LiveKit voice agent " +
                    "or Cloud GPU XTTS-v2 / F5-TTS server.",
                style = MaterialTheme.typography.labelSmall,
                color = JarvisColors.TextSecondary
            )
            Text(
                state.referenceVoiceStatus,
                style = MaterialTheme.typography.bodySmall,
                color = if (state.hasReferenceVoice) JarvisColors.Emerald else JarvisColors.TextPrimary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    enabled = !state.referenceVoiceRecording,
                    onClick = { vm.recordReferenceVoiceSample() },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Mic, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (state.referenceVoiceRecording) "Recording 6s…" else "Record 6s")
                }
                OutlinedButton(
                    onClick = { audioPicker.launch("audio/*") },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Upload, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Upload Audio")
                }
            }
            if (state.hasReferenceVoice) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { vm.playReferenceVoiceSample() }) {
                        Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Play Sample")
                    }
                    OutlinedButton(onClick = { vm.clearReferenceVoiceSample() }) {
                        Text("Clear")
                    }
                }
            }
        }
    }

    if (showPrivacyDialog) {
        AlertDialog(
            onDismissRequest = { showPrivacyDialog = false },
            title = { Text("Cloud GPU Privacy Consent") },
            text = {
                Text(
                    "Enabling Mode B uploads your selected portrait photo and synthesized/recorded speech audio " +
                        "over HTTPS to the GPU server URL you configured so MuseTalk and LivePortrait can render frames. " +
                        "The reference server deletes temporary audio/video clips after delivery. " +
                        "You can disable consent anytime to keep 100% of processing on-device in Mode A."
                )
            },
            confirmButton = {
                Button(onClick = {
                    vm.updateSettings { it.copy(cloudPrivacyConsentGiven = true) }
                    showPrivacyDialog = false
                }) { Text("I Understand & Consent") }
            },
            dismissButton = {
                TextButton(onClick = { showPrivacyDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun StudioSectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = JarvisColors.Surface),
        shape = RoundedCornerShape(18.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, JarvisColors.CardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = JarvisColors.Cyan)
            content()
        }
    }
}

@Composable
private fun StudioSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = JarvisColors.TextPrimary)
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}
