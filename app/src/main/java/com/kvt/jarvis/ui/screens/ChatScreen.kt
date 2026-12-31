package com.kvt.jarvis.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.kvt.jarvis.JarvisUiState
import com.kvt.jarvis.JarvisViewModel
import com.kvt.jarvis.ai.AiProvider
import com.kvt.jarvis.ui.theme.JarvisColors

@Composable
fun ChatScreen(
    state: JarvisUiState,
    vm: JarvisViewModel,
    onJumpToAvatar: () -> Unit,
    onOpenAiSettings: () -> Unit = {}
) {
    val context = LocalContext.current
    var input by remember { mutableStateOf("") }

    val modelPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) vm.loadGemmaModel(uri)
    }

    val micPerm = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) vm.stt.start()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(JarvisColors.Background)
    ) {
        // Header bar supporting both Cloud Gemini API and Offline Local Gemma 2
        Surface(color = JarvisColors.Surface) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (state.aiProvider == AiProvider.CLOUD_GEMINI) "JARVIS • Gemini Tamil Chat"
                        else "JARVIS • Gemma 2 Local Chat",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    val ready = if (state.aiProvider == AiProvider.CLOUD_GEMINI)
                        state.geminiApiKeyConfigured else state.modelLoaded
                    Text(
                        state.modelLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (ready) JarvisColors.Emerald else JarvisColors.Amber
                    )
                }
                if (state.aiProvider == AiProvider.LOCAL_GEMMA) {
                    TextButton(onClick = { modelPicker.launch(arrayOf("*/*")) }) {
                        Icon(Icons.Default.AttachFile, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Model")
                    }
                } else {
                    TextButton(onClick = onOpenAiSettings) {
                        Text(if (state.geminiApiKeyConfigured) "Gemini" else "Add Key")
                    }
                }
                IconButton(onClick = { vm.clearChatHistory() }) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = "Clear history", tint = JarvisColors.TextSecondary)
                }
            }
        }

        if (state.aiProvider == AiProvider.CLOUD_GEMINI && !state.geminiApiKeyConfigured) {
            Card(
                colors = CardDefaults.cardColors(containerColor = JarvisColors.SurfaceElevated),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp)
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Add your Google AI Studio Gemini API Key in System → AI Brain to chat in fast, natural Tamil with context-driven avatar emotions.",
                        color = JarvisColors.Amber,
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedButton(onClick = onOpenAiSettings) {
                        Text("Open AI Brain Settings")
                    }
                }
            }
        } else if (state.aiProvider == AiProvider.LOCAL_GEMMA && !state.modelLoaded) {
            Card(
                colors = CardDefaults.cardColors(containerColor = JarvisColors.SurfaceElevated),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp)
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (state.nativeLlamaAvailable)
                            "Download a FREE on-device model (Gemma 3 1B, Gemma 2 2B, Qwen 2.5 Tamil, Llama 3.2, SmolLM2, Phi 3.5) right inside the Models tab!"
                        else
                            "Native llama.cpp engine is not compiled in this APK. Switch to Cloud Gemini API or rebuild with llama.cpp.",
                        color = JarvisColors.Amber,
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedButton(onClick = onOpenAiSettings) {
                        Text(if (state.nativeLlamaAvailable) "Open Free Model Hub" else "Switch to Cloud Gemini API")
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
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
                                            Icons.Default.VolumeUp,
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
                        "JARVIS யோசிக்கிறது…",
                        color = JarvisColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(8.dp)
                    )
                }
            }
        }

        Surface(color = JarvisColors.Surface) {
            Column(Modifier.padding(10.dp)) {
                Text(
                    state.ttsStatus,
                    color = JarvisColors.TextSecondary,
                    style = MaterialTheme.typography.labelSmall
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        val granted = ContextCompat.checkSelfPermission(
                            context, Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (granted) vm.stt.start()
                        else micPerm.launch(Manifest.permission.RECORD_AUDIO)
                    }) {
                        Icon(Icons.Default.Mic, contentDescription = "Tamil STT", tint = JarvisColors.Cyan)
                    }
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("தமிழில் கேள்…") },
                        maxLines = 4
                    )
                    IconButton(
                        enabled = !state.aiBusy && input.isNotBlank(),
                        onClick = {
                            val toSend = input
                            input = ""
                            vm.sendUserPrompt(toSend, speakReply = true)
                        }
                    ) {
                        Icon(Icons.Default.Send, contentDescription = "Send", tint = JarvisColors.Cyan)
                    }
                }
            }
        }
    }
}
