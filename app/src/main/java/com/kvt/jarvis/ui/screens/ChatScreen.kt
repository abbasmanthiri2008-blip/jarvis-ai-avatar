package com.kvt.jarvis.ui.screens

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.kvt.jarvis.JarvisUiState
import com.kvt.jarvis.JarvisViewModel
import com.kvt.jarvis.R
import com.kvt.jarvis.ui.theme.JarvisColors
import com.kvt.jarvis.voice.OnDeviceTamilStt

@Composable
fun ChatScreen(
    state: JarvisUiState,
    vm: JarvisViewModel,
    onJumpToAvatar: () -> Unit,
    onOpenAiSettings: () -> Unit = {},
    onOpenPermissions: () -> Unit = {}
) {
    val context = LocalContext.current
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val imeBottomPx = WindowInsets.ime.getBottom(LocalDensity.current)
    val imeOpen = imeBottomPx > 0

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
        else vm.reportStatus("Microphone permission needed — tap the Shield icon to enable.")
    }

    val systemVoiceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        runCatching {
            if (result.resultCode == Activity.RESULT_OK) {
                val spoken = result.data
                    ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                    ?.firstOrNull()
                    .orEmpty()
                if (spoken.isNotBlank()) vm.onSystemVoiceResult(spoken)
                else vm.reportStatus("No speech detected — tap mic to retry.")
            } else {
                vm.reportStatus("Mic closed — ready.")
            }
        }
    }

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
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF060D1C), JarvisColors.Background, Color(0xFF03060C))
                )
            )
            .statusBarsPadding()
    ) {
        // Premium obsidian-glass header with new JARVIS Arc Reactor logo
        Surface(
            color = Color(0xDD091120),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.jarvis_logo_mark),
                            contentDescription = "JARVIS Logo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .border(1.dp, JarvisColors.CardBorderGlow, CircleShape)
                        )
                        Column {
                            Text(
                                "J.A.R.V.I.S.",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.4.sp,
                                color = JarvisColors.Cyan
                            )
                            Text(
                                when {
                                    state.isListening -> "Listening…"
                                    state.aiBusy && state.queuedRequestCount > 0 ->
                                        "Thinking ${state.aiElapsedSeconds}s • ${state.queuedRequestCount} queued"
                                    state.aiBusy -> "Thinking • ${state.aiElapsedSeconds}s"
                                    else -> "Voice: ${state.ttsVoiceTier}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = when {
                                    state.isListening || state.aiBusy -> JarvisColors.Emerald
                                    else -> JarvisColors.TextSecondary
                                },
                                maxLines = 1
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onOpenPermissions) {
                            Icon(
                                Icons.Default.Security,
                                contentDescription = "Permissions Center",
                                tint = JarvisColors.Cyan
                            )
                        }
                        IconButton(onClick = { vm.setOfflineWebAccessEnabled(!state.offlineWebAccessEnabled) }) {
                            Icon(
                                Icons.Default.Public,
                                contentDescription = "Toggle DuckDuckGo search access",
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
                // Always-visible live AI working / online / error indicator bar
                val hs = state.aiHealthStatus
                val statusColor = when (hs) {
                    com.kvt.jarvis.AiHealthStatus.ONLINE -> JarvisColors.Emerald
                    com.kvt.jarvis.AiHealthStatus.WORKING -> JarvisColors.Cyan
                    com.kvt.jarvis.AiHealthStatus.QUEUED -> JarvisColors.Amber
                    com.kvt.jarvis.AiHealthStatus.SPEAKING -> JarvisColors.Gold
                    com.kvt.jarvis.AiHealthStatus.OFFLINE -> JarvisColors.Amber
                    com.kvt.jarvis.AiHealthStatus.ERROR -> JarvisColors.Coral
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(statusColor.copy(alpha = 0.09f))
                        .clickable { if (hs == com.kvt.jarvis.AiHealthStatus.OFFLINE) onOpenAiSettings() else onOpenPermissions() }
                        .padding(horizontal = 14.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(statusColor))
                        Text(
                            when (hs) {
                                com.kvt.jarvis.AiHealthStatus.ONLINE -> "AI Working • ${state.aiProvider.shortLabel} Ready"
                                com.kvt.jarvis.AiHealthStatus.WORKING -> "AI Working • Generating (${state.aiElapsedSeconds}s)"
                                com.kvt.jarvis.AiHealthStatus.QUEUED -> "AI Working • ${state.queuedRequestCount} queued"
                                com.kvt.jarvis.AiHealthStatus.SPEAKING -> "AI Speaking • ${state.ttsVoiceTier}"
                                com.kvt.jarvis.AiHealthStatus.OFFLINE -> "No AI Loaded — Tap to choose model or Gemini key"
                                com.kvt.jarvis.AiHealthStatus.ERROR -> "AI Error — Tap to run Health Check"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = statusColor,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    val latText = buildString {
                        if (state.lastLatencyMs > 0L) append("${"%.1f".format(state.lastLatencyMs / 1000.0)}s")
                        if (state.offlineWebAccessEnabled) {
                            if (isNotEmpty()) append(" • ")
                            append("DDG")
                        }
                    }
                    if (latText.isNotBlank()) {
                        Text(latText, style = MaterialTheme.typography.labelSmall, color = JarvisColors.TextSecondary)
                    }
                }
                HorizontalDivider(color = JarvisColors.CardBorder.copy(alpha = 0.65f))
            }
        }

        // Messages list or premium empty state
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (state.messages.isEmpty() && !state.aiBusy) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.jarvis_logo_mark),
                        contentDescription = "JARVIS Core",
                        modifier = Modifier
                            .size(84.dp)
                            .clip(CircleShape)
                            .border(1.5.dp, JarvisColors.CardBorderGlow, CircleShape)
                    )
                    Text(
                        "வணக்கம் சார்!",
                        style = MaterialTheme.typography.headlineSmall,
                        color = JarvisColors.TextPrimary
                    )
                    Text(
                        "என்ன உதவி செய்யட்டும்? டைப் செய்யுங்கள் அல்லது மைக்கைத் தட்டி பேசுங்கள்.",
                        style = MaterialTheme.typography.bodySmall,
                        color = JarvisColors.TextSecondary
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("வணக்கம் சார்!", "இன்றைய முக்கிய செய்தி", "Open Models").forEach { starter ->
                            Surface(
                                color = JarvisColors.SurfaceElevated,
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier
                                    .border(1.dp, JarvisColors.CardBorder, RoundedCornerShape(18.dp))
                                    .clickable {
                                        if (starter == "Open Models") onOpenAiSettings()
                                        else vm.sendUserPrompt(starter, speakReply = true)
                                    }
                            ) {
                                Text(
                                    starter,
                                    color = JarvisColors.Cyan,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(state.messages, key = { it.id }) { msg ->
                        val isUser = msg.role == "நீ"
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
                        ) {
                            Surface(
                                color = if (isUser) JarvisColors.UserBubble else JarvisColors.Surface,
                                shape = RoundedCornerShape(
                                    topStart = 18.dp,
                                    topEnd = 18.dp,
                                    bottomStart = if (isUser) 18.dp else 4.dp,
                                    bottomEnd = if (isUser) 4.dp else 18.dp
                                ),
                                modifier = Modifier
                                    .widthIn(max = 315.dp)
                                    .border(
                                        width = 1.dp,
                                        color = if (isUser) JarvisColors.Cyan.copy(alpha = 0.35f) else JarvisColors.CardBorder,
                                        shape = RoundedCornerShape(
                                            topStart = 18.dp,
                                            topEnd = 18.dp,
                                            bottomStart = if (isUser) 18.dp else 4.dp,
                                            bottomEnd = if (isUser) 4.dp else 18.dp
                                        )
                                    )
                            ) {
                                Column(Modifier.padding(horizontal = 13.dp, vertical = 10.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                                    ) {
                                        Text(
                                            if (isUser) "நீங்கள்" else "J.A.R.V.I.S",
                                            color = if (isUser) Color(0xFF93C5FD) else JarvisColors.Cyan,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        if (!isUser) {
                                            Surface(
                                                color = JarvisColors.Violet.copy(alpha = 0.16f),
                                                shape = RoundedCornerShape(8.dp)
                                            ) {
                                                Text(
                                                    msg.emotion.displayName,
                                                    color = JarvisColors.Violet,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                                )
                                            }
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
                                    Text(
                                        msg.text,
                                        color = JarvisColors.TextPrimary,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                            }
                        }
                    }

                    if (state.aiBusy) {
                        item {
                            Surface(
                                color = JarvisColors.Surface,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.border(1.dp, JarvisColors.CardBorderGlow, RoundedCornerShape(16.dp))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = JarvisColors.Cyan
                                    )
                                    val label = when {
                                        state.streamingReply.isNotBlank() -> state.streamingReply
                                        state.aiState == com.kvt.jarvis.ai.AiState.LOADING_MODEL -> "Loading AI model… (${state.aiElapsedSeconds}s)"
                                        state.aiState == com.kvt.jarvis.ai.AiState.GENERATING -> "Generating reply… (${state.aiElapsedSeconds}s)"
                                        else -> "Thinking… (${state.aiElapsedSeconds}s)"
                                    }
                                    Text(
                                        label,
                                        color = if (state.streamingReply.isNotBlank()) JarvisColors.TextPrimary else JarvisColors.Cyan,
                                        style = if (state.streamingReply.isNotBlank()) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    } else if (state.lastFailedPrompt.isNotBlank() && state.aiState == com.kvt.jarvis.ai.AiState.ERROR) {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                horizontalArrangement = Arrangement.Start
                            ) {
                                OutlinedButton(
                                    onClick = { vm.retryLastPrompt() },
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Retry", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Floating ChatGPT/Gemini-style obsidian-glass composer bar flush above keyboard
        Surface(
            color = Color(0xEE091120),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                HorizontalDivider(color = JarvisColors.CardBorder.copy(alpha = 0.65f))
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
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(4.dp)),
                                color = JarvisColors.Emerald,
                                trackColor = JarvisColors.SurfaceElevated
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
                                    colors = SuggestionChipDefaults.suggestionChipColors(
                                        containerColor = JarvisColors.SurfaceElevated,
                                        labelColor = JarvisColors.TextPrimary
                                    ),
                                    border = SuggestionChipDefaults.suggestionChipBorder(
                                        enabled = true,
                                        borderColor = JarvisColors.CardBorder
                                    ),
                                    label = { Text(skill.name, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }

                    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        IconButton(
                            onClick = {
                                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                val granted = try {
                                    ContextCompat.checkSelfPermission(
                                        context, Manifest.permission.RECORD_AUDIO
                                    ) == PackageManager.PERMISSION_GRANTED
                                } catch (_: Throwable) {
                                    false
                                }
                                if (granted) vm.toggleVoiceListening()
                                else runCatching { micPerm.launch(Manifest.permission.RECORD_AUDIO) }
                                    .onFailure { vm.reportStatus("Enable Mic in System → Permissions.") }
                            },
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(
                                    if (state.isListening) JarvisColors.Coral.copy(alpha = 0.22f)
                                    else JarvisColors.SurfaceElevated
                                )
                                .border(
                                    1.dp,
                                    if (state.isListening) JarvisColors.Coral else JarvisColors.CardBorder,
                                    CircleShape
                                )
                        ) {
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
                                Text(
                                    if (state.isListening) "கேட்கிறேன்…" else "சொல்லுங்கள் சார்…",
                                    color = JarvisColors.TextSecondary
                                )
                            },
                            maxLines = 5,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = Color(0xFF0E182B),
                                unfocusedContainerColor = Color(0xFF0B1424),
                                focusedBorderColor = JarvisColors.Cyan,
                                unfocusedBorderColor = JarvisColors.CardBorder,
                                focusedTextColor = JarvisColors.TextPrimary,
                                unfocusedTextColor = JarvisColors.TextPrimary,
                                cursorColor = JarvisColors.Cyan
                            )
                        )

                        // Smart Send / Stop button so user can cancel a slow reply immediately
                        IconButton(
                            enabled = state.aiBusy || input.isNotBlank(),
                            onClick = {
                                if (state.aiBusy) {
                                    vm.cancelGeneration()
                                } else {
                                    val toSend = input
                                    input = ""
                                    vm.sendUserPrompt(toSend, speakReply = true)
                                }
                            },
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        state.aiBusy -> JarvisColors.Coral
                                        input.isNotBlank() -> JarvisColors.Cyan
                                        else -> JarvisColors.SurfaceElevated
                                    }
                                )
                        ) {
                            Icon(
                                imageVector = if (state.aiBusy) Icons.Default.Stop else Icons.AutoMirrored.Filled.Send,
                                contentDescription = if (state.aiBusy) "Stop generating" else "Send",
                                tint = when {
                                    state.aiBusy -> Color.White
                                    input.isNotBlank() -> Color(0xFF02111D)
                                    else -> JarvisColors.TextSecondary
                                },
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
