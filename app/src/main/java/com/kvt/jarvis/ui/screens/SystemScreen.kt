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

    val wakePerm = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        if (perms[Manifest.permission.RECORD_AUDIO] == true) {
            val intent = Intent(context, WakeWordService::class.java)
            ContextCompat.startForegroundService(context, intent)
            vm.setWakeWordRunning(true)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(JarvisColors.Background)
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "System & AI Brain",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )

        // 1. AI Brain Selector — Cloud Gemini API + Local Gemma 2
        Card(colors = CardDefaults.cardColors(containerColor = JarvisColors.Surface), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("AI Brain (Gemini API / Local Gemma 2)", color = JarvisColors.Cyan, fontWeight = FontWeight.Bold)

                AiProvider.entries.forEach { provider ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        RadioButton(
                            selected = state.aiProvider == provider,
                            onClick = { vm.setAiProvider(provider) }
                        )
                        Column {
                            Text(provider.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                if (provider == AiProvider.CLOUD_GEMINI)
                                    "Needs internet + your Google AI Studio API key (no 1.7 GB file)"
                                else
                                    "100% offline .gguf via llama.cpp (requires native build)",
                                style = MaterialTheme.typography.labelSmall,
                                color = JarvisColors.TextSecondary
                            )
                        }
                    }
                }

                if (state.aiProvider == AiProvider.CLOUD_GEMINI) {
                    HorizontalDivider(color = JarvisColors.CardBorder)
                    Text(
                        "Get a free/paid API key from https://aistudio.google.com/apikey and restrict it to the Gemini API. " +
                            "Stored encrypted in Android Keystore on this phone only.",
                        style = MaterialTheme.typography.labelSmall,
                        color = JarvisColors.TextSecondary
                    )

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

                    Text("Select Gemini Model", style = MaterialTheme.typography.labelMedium, color = JarvisColors.Cyan)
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
                            Text(
                                "Send a small camera photo with your question when Call Camera is ON",
                                style = MaterialTheme.typography.labelSmall,
                                color = JarvisColors.TextSecondary
                            )
                        }
                        Switch(
                            checked = state.geminiVisionEnabled,
                            onCheckedChange = { vm.setGeminiVisionEnabled(it) }
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = !state.geminiTesting,
                            onClick = {
                                vm.testGeminiConnection(geminiKeyDraft, geminiModelDraft)
                                if (geminiKeyDraft.isNotBlank()) geminiKeyDraft = ""
                            }
                        ) {
                            if (state.geminiTesting) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.Black)
                            } else {
                                Text("Save & Test Gemini")
                            }
                        }
                        if (state.geminiApiKeyConfigured) {
                            OutlinedButton(onClick = { vm.clearGeminiApiKey() }) {
                                Text("Clear Key")
                            }
                        }
                    }

                    if (state.geminiTestStatus.isNotBlank()) {
                        Text(
                            state.geminiTestStatus,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (state.geminiTestStatus.startsWith("Connected"))
                                JarvisColors.Emerald else JarvisColors.Amber
                        )
                    }
                } else {
                    HorizontalDivider(color = JarvisColors.CardBorder)
                    Text(
                        "Native llama.cpp JNI: ${if (state.nativeLlamaAvailable) "Compiled" else "Pending source checkout"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.nativeLlamaAvailable) JarvisColors.Emerald else JarvisColors.Amber
                    )
                    Text("Context Size: ${state.llmContextSize} tokens • CPU Threads: ${state.llmThreads}", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(1536, 2048, 3072).forEach { ctx ->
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

        // 2. Live A/V Sync Telemetry
        Card(colors = CardDefaults.cardColors(containerColor = JarvisColors.Surface), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("A/V Synchronization Diagnostics", color = JarvisColors.Cyan, fontWeight = FontWeight.Bold)
                val d = state.syncDiagnostics
                Text("Sync Clock: ${d.syncMethod}", style = MaterialTheme.typography.bodySmall)
                Text("Frame Rate: ${d.currentFps} fps • Active Viseme: ${d.activeViseme.name}", style = MaterialTheme.typography.bodySmall)
                Text("Audio Pos: ${d.audioPositionMs} / ${d.audioDurationMs} ms • Drift: ${d.estimatedDriftMs} ms", style = MaterialTheme.typography.bodySmall)
                Text("RMS Energy: ${"%.2f".format(d.rmsEnergy)} • User Offset: ${state.settings.avOffsetMs} ms", style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(
                    progress = { d.rmsEnergy.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    color = JarvisColors.Emerald
                )
            }
        }

        // 3. Preserved Wake-Word Foreground Service
        Card(colors = CardDefaults.cardColors(containerColor = JarvisColors.Surface), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Hey JARVIS Wake-Word Service", color = JarvisColors.Cyan, fontWeight = FontWeight.Bold)
                Text(
                    "Foreground microphone service with persistent notification. Attach a licensed offline keyword model (e.g., Porcupine .ppn) to activate hands-free wake detection.",
                    style = MaterialTheme.typography.bodySmall,
                    color = JarvisColors.TextSecondary
                )
                Button(onClick = {
                    if (state.wakeWordServiceRunning) {
                        val stop = Intent(context, WakeWordService::class.java).apply {
                            action = WakeWordService.ACTION_STOP
                        }
                        context.startService(stop)
                        vm.setWakeWordRunning(false)
                    } else {
                        val perms = buildList {
                            add(Manifest.permission.RECORD_AUDIO)
                            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                        }.toTypedArray()
                        val audioOk = ContextCompat.checkSelfPermission(
                            context, Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (audioOk) {
                            ContextCompat.startForegroundService(context, Intent(context, WakeWordService::class.java))
                            vm.setWakeWordRunning(true)
                        } else {
                            wakePerm.launch(perms)
                        }
                    }
                }) {
                    Text(if (state.wakeWordServiceRunning) "Stop Wake-Word Service" else "Start Wake-Word Service")
                }
            }
        }

        // 4. Persistent Local SQLite Memory
        Card(colors = CardDefaults.cardColors(containerColor = JarvisColors.Surface), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Local Memory Store (${state.memoryFacts.size} facts)", color = JarvisColors.Cyan, fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = newFact,
                        onValueChange = { newFact = it },
                        label = { Text("Add fact JARVIS should remember") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = {
                        vm.addMemoryFact(newFact)
                        newFact = ""
                    }) {
                        Icon(Icons.Default.Add, contentDescription = "Save Fact", tint = JarvisColors.Cyan)
                    }
                }
                state.memoryFacts.forEach { fact ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("• ${fact.content}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        IconButton(onClick = { vm.deleteMemoryFact(fact.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = JarvisColors.TextSecondary, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        // 5. Safe Confirmed Android Automation
        Card(colors = CardDefaults.cardColors(containerColor = JarvisColors.Surface), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Safe Android Automation", color = JarvisColors.Cyan, fontWeight = FontWeight.Bold)
                Text(
                    "All actions require explicit confirmation. No banking, payments, or silent calls/messages.",
                    style = MaterialTheme.typography.labelSmall,
                    color = JarvisColors.TextSecondary
                )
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
    }
}
