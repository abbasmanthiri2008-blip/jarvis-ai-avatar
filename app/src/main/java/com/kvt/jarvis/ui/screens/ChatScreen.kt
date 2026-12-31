package com.kvt.jarvis.ui.screens

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.kvt.jarvis.JarvisUiState
import com.kvt.jarvis.JarvisViewModel
import com.kvt.jarvis.ui.theme.JarvisColors
import com.kvt.jarvis.voice.OnDeviceTamilStt

@Composable
fun ChatScreen(
    state: JarvisUiState,
    vm: JarvisViewModel,
    onJumpToAvatar: () -> Unit,
    onOpenAiSettings: () -> Unit = {}
) {
    val context = LocalContext.current
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val imeBottomPx = WindowInsets.ime.getBottom(LocalDensity.current)
    val imeOpen = imeBottomPx > 0

    // Auto-scroll smoothly to the newest message whenever a message arrives or keyboard opens
    LaunchedEffect(state.messages.size, state.aiBusy, imeOpen) {
        val total = state.messages.size + if (state.aiBusy) 1 else 0
        if (total > 0) {
            listState.animateScrollToItem(total - 1)
        }
    }

    val micPerm = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) vm.toggleVoiceListening()
        else vm.reportStatus("Microphone permission denied — enable it in Settings.")
    }

    val systemVoiceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                .orEmpty()
            if (spoken.isNotBlank()) vm.onSystemVoiceResult(spoken)
        }
    }

    // Handle system voice fallback directly on Chat tab too (no need to switch back to Call tab!)
    LaunchedEffect(state.requestSystemVoiceDialog) {
        if (state.requestSystemVoiceDialog) {
            vm.consumeSystemVoiceDialogRequest()
            if (!OnDeviceTamilStt.canLaunchSystemVoice(context)) {
                vm.reportStatus("No voice recognition app found — install Google app or type below.")
            } else {
                runCatching {
                    systemVoiceLauncher.launch(OnDeviceTamilStt.createSystemVoiceIntent())
                }.onFailure { err ->
                    vm.reportStatus("Voice dialog unavailable: ${err.message ?: "error"}")
                }
            }
        }
    }

    val activeSkills = remember(state.skills) {
        state.skills.filter { it.enabled && it.quickPrompt.isNotBlank() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(JarvisColors.Background)
            .statusBarsPadding()
    ) {
        // Ultra-clean top bar — model upload/load status removed as requested
        Surface(color = JarvisColors.Surface) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "J.A.R.V.I.S.",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = JarvisColors.Cyan
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { vm.setOfflineWebAccessEnabled(!state.offlineWebAccessEnabled) }) {
                        Icon(
                            Icons.Default.Public,
                            contentDescription = "Toggle web search access",
                            tint = if (state.offlineWebAccessEnabled) JarvisColors.Emerald else JarvisColors.TextSecondary
                        )
                    }
                    IconButton(onClick = { vm.clearChatHistory() }) {
                        Icon(
                            Icons.Default.DeleteOutline,
                            contentDescription = "Clear history",
                            tint = JarvisColors.TextSecondary
                        )
                    }
                }
            }
        }

        // Scrollable chat view stays fully visible above the lifted input bar & keyboard
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            contentPadding = PaddingValues(vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(state.messages, key = { it.id }) { msg ->
                val isUser = msg.role == "நீ"
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
                ) {
                    Surface(
                        color = if (isUser) Color(0xFF16466A) else JarvisColors.Surface,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.widthIn(max = 310.dp)
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    msg.role,
                                    color = JarvisColors.Cyan,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (!isUser) {
                                    Text(
                                        msg.emotion.displayName,
                                        color = JarvisColors.Violet,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                    IconButton(
                                        onClick = {
                                            vm.speakWithAvatar(msg.text, msg.emotion)
                                            onJumpToAvatar()
                                        },
                                        modifier = Modifier.size(20.dp)
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Filled.VolumeUp,
                                            contentDescription = "Speak on Avatar",
                                            tint = JarvisColors.Cyan,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(msg.text, color = JarvisColors.TextPrimary, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            if (state.aiBusy) {
                item {
                    Text(
                        "JARVIS பதில் தயார் செய்கிறது…",
                        color = JarvisColors.Cyan,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(8.dp)
                    )
                }
            }
        }

        // Floating ChatGPT/Gemini-style composer bar riding flush above the soft keyboard
        Surface(
            color = JarvisColors.Surface,
            tonalElevation = 4.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (state.isListening) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            state.statusText,
                            color = JarvisColors.Emerald,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        LinearProgressIndicator(
                            progress = { state.micRms.coerceIn(0.05f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                            color = JarvisColors.Emerald
                        )
                    }
                }

                if (activeSkills.isNotEmpty() && !imeOpen) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        activeSkills.forEach { skill ->
                            SuggestionChip(
                                onClick = {
                                    if (skill.linkedActionId != null) {
                                        vm.requestAutomationConfirmation(skill.linkedActionId)
                                    } else {
                                        input = skill.quickPrompt
                                    }
                                },
                                label = { Text(skill.name, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.Bottom,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    IconButton(onClick = {
                        val granted = try {
                            ContextCompat.checkSelfPermission(
                                context, Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                        } catch (_: Throwable) {
                            false
                        }
                        if (granted) {
                            vm.toggleVoiceListening()
                        } else {
                            runCatching {
                                micPerm.launch(Manifest.permission.RECORD_AUDIO)
                            }.onFailure {
                                vm.reportStatus("Unable to request microphone permission — enable it in Settings.")
                            }
                        }
                    }) {
                        Icon(
                            if (state.isListening) Icons.Default.Stop else Icons.Default.Mic,
                            contentDescription = "Tamil voice input",
                            tint = if (state.isListening) JarvisColors.Coral else JarvisColors.Cyan
                        )
                    }
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(24.dp),
                        placeholder = {
                            Text(if (state.isListening) "கேட்கிறேன்…" else "சொல்லுங்கள் சார்…")
                        },
                        maxLines = 5,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = JarvisColors.Cyan,
                            unfocusedBorderColor = JarvisColors.CardBorder,
                            focusedTextColor = JarvisColors.TextPrimary,
                            unfocusedTextColor = JarvisColors.TextPrimary,
                            cursorColor = JarvisColors.Cyan
                        )
                    )
                    IconButton(
                        enabled = !state.aiBusy && input.isNotBlank(),
                        onClick = {
                            val toSend = input
                            input = ""
                            vm.sendUserPrompt(toSend, speakReply = true)
                        }
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send",
                            tint = if (input.isNotBlank() && !state.aiBusy) JarvisColors.Cyan else JarvisColors.TextSecondary
                        )
                    }
                }
            }
        }
    }
}
