package com.kvt.jarvis.ui.screens

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.kvt.jarvis.JarvisUiState
import com.kvt.jarvis.JarvisViewModel
import com.kvt.jarvis.ai.AiProvider
import com.kvt.jarvis.avatar.AvatarExpression
import com.kvt.jarvis.avatar.AvatarGLSurfaceView
import com.kvt.jarvis.call.UserCameraPiPPreview
import com.kvt.jarvis.ui.theme.JarvisColors
import com.kvt.jarvis.voice.LiveKitStatus
import com.kvt.jarvis.voice.OnDeviceTamilStt

@Composable
fun VideoCallScreen(
    state: JarvisUiState,
    vm: JarvisViewModel,
    onOpenStudio: () -> Unit
) {
    val context = LocalContext.current
    var cameraGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val camPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        cameraGranted = granted
        vm.updateSettings { it.copy(enableUserCameraContext = granted) }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) vm.toggleVoiceListening()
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

    // Automatically open system voice prompt if background SpeechRecognizer is blocked by OEM ROM
    LaunchedEffect(state.requestSystemVoiceDialog) {
        if (state.requestSystemVoiceDialog) {
            vm.consumeSystemVoiceDialogRequest()
            if (!OnDeviceTamilStt.canLaunchSystemVoice(context)) {
                vm.reportStatus("No voice recognition app found — install Google app or type in Chat.")
            } else {
                runCatching {
                    systemVoiceLauncher.launch(OnDeviceTamilStt.createSystemVoiceIntent())
                }.onFailure { err ->
                    vm.reportStatus("Voice dialog unavailable: ${err.message ?: "error"}")
                }
            }
        }
    }

    val liveKitConnected = state.liveKitState.status == LiveKitStatus.CONNECTED
    val micActive = state.isListening || (liveKitConnected && state.liveKitState.micEnabled)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(JarvisColors.Background)
    ) {
        // Full-bleed live OpenGL ES 3.0 talking avatar stage
        AvatarGLSurfaceView(
            bitmap = state.avatarBitmap,
            faceData = state.detectedFace,
            syncEngine = vm.syncEngine,
            settings = state.settings,
            showDebugMesh = state.showDebugMesh,
            modifier = Modifier.fillMaxSize(),
            onDiagnostics = vm::onSyncDiagnostics,
            onGpuDetected = vm::onGpuDetected
        )

        // Top HUD gradient + clean minimal badge (no model upload clutter!)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(110.dp)
                .background(Brush.verticalGradient(listOf(Color(0xBB060E1A), Color.Transparent)))
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xAA0A182B))
                        .border(1.dp, JarvisColors.CardBorder, RoundedCornerShape(20.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    liveKitConnected -> JarvisColors.Emerald
                                    state.isListening -> JarvisColors.Coral
                                    state.callActive -> JarvisColors.Cyan
                                    else -> JarvisColors.Amber
                                }
                            )
                    )
                    Text(
                        when {
                            liveKitConnected -> "LIVEKIT VOICE • ${state.syncDiagnostics.currentFps} fps"
                            state.isListening -> "LISTENING… • ${state.syncDiagnostics.currentFps} fps"
                            else -> "J.A.R.V.I.S • ${state.syncDiagnostics.currentFps} fps"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = JarvisColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Surface(color = Color(0xAA132640), shape = RoundedCornerShape(14.dp)) {
                    Text(
                        "${state.activeExpression.displayName} • ${state.activeExpression.tamilLabel}",
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = JarvisColors.Cyan
                    )
                }
            }

            // Live front-camera PiP (only when explicitly enabled by user permission)
            if (state.settings.enableUserCameraContext && cameraGranted && state.callActive) {
                Box(
                    modifier = Modifier
                        .size(width = 92.dp, height = 124.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .border(1.5.dp, JarvisColors.Cyan, RoundedCornerShape(16.dp))
                        .background(Color.Black)
                ) {
                    UserCameraPiPPreview(
                        tracker = vm.faceTracker,
                        useFrontCamera = state.useFrontCamera,
                        enableAnalysis = true,
                        onUserContext = vm::onUserVisualContext,
                        captureSnapshot = state.geminiVisionEnabled && state.aiProvider == AiProvider.CLOUD_GEMINI,
                        onSnapshotJpeg = vm::onCameraSnapshot,
                        modifier = Modifier.fillMaxSize()
                    )
                    val detected = state.userVisualContext.faceDetected
                    val visionBadge = if (state.geminiVisionEnabled && state.aiProvider == AiProvider.CLOUD_GEMINI)
                        " • Vision" else ""
                    Text(
                        (if (detected) "Tracking" else "Searching") + visionBadge,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (detected) JarvisColors.Emerald else JarvisColors.Amber,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(Color(0x99060E1A))
                            .padding(vertical = 2.dp, horizontal = 6.dp),
                        maxLines = 1
                    )
                }
            } else {
                IconButton(
                    onClick = onOpenStudio,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color(0xAA0A182B))
                        .border(1.dp, JarvisColors.CardBorder, CircleShape)
                ) {
                    Icon(Icons.Default.AutoFixHigh, contentDescription = "Avatar Studio", tint = JarvisColors.Cyan)
                }
            }
        }

        if (state.portraitLoading) {
            Surface(
                color = Color(0xCC0A182B),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.align(Alignment.Center)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(Modifier.size(22.dp), color = JarvisColors.Cyan, strokeWidth = 2.dp)
                    Text(state.portraitStatus, color = JarvisColors.TextPrimary, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        // Bottom controls
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color(0xD9060E1A), Color(0xF5060E1A))
                    )
                )
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (state.isListening) {
                Surface(
                    color = Color(0xCC1B2B44),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            state.statusText,
                            color = JarvisColors.Emerald,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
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
            } else if (state.lastSpokenCaption.isNotBlank()) {
                Surface(
                    color = Color(0xB30D1B2E),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = state.lastSpokenCaption,
                        color = JarvisColors.TextPrimary,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            // Instant live Tamil speech & emotion demo strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                QuickDemoChip("வணக்கம் சார்!") {
                    vm.speakWithAvatar(
                        "வணக்கம் சார்! அனைத்து சிஸ்டம்களும் தயாராக உள்ளன. என்ன உதவி செய்யட்டும்?",
                        AvatarExpression.HAPPY
                    )
                }
                QuickDemoChip("ஹாஹா!") {
                    vm.speakWithAvatar(
                        "ஹாஹா! அது நன்றாக இருந்தது சார்.",
                        AvatarExpression.LAUGHING
                    )
                }
                QuickDemoChip("சிந்தனை") {
                    vm.speakWithAvatar(
                        "ஒரு நொடி சார், உடனே கணக்கிடுகிறேன்.",
                        AvatarExpression.THINKING
                    )
                }
                QuickDemoChip(
                    if (liveKitConnected) "LiveKit ON" else "LiveKit Voice"
                ) {
                    vm.toggleLiveKitCall()
                }
            }

            // Main call control bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Camera toggle
                CallRoundButton(
                    icon = if (state.settings.enableUserCameraContext && cameraGranted)
                        Icons.Default.Videocam else Icons.Default.VideocamOff,
                    label = if (state.settings.enableUserCameraContext && cameraGranted) "Cam On" else "Cam Off",
                    bg = if (state.settings.enableUserCameraContext && cameraGranted)
                        JarvisColors.SurfaceElevated else Color(0xFF1A2230),
                    tint = if (state.settings.enableUserCameraContext && cameraGranted)
                        JarvisColors.Cyan else JarvisColors.TextSecondary
                ) {
                    if (!cameraGranted) {
                        camPermissionLauncher.launch(Manifest.permission.CAMERA)
                    } else {
                        vm.updateSettings { it.copy(enableUserCameraContext = !it.enableUserCameraContext) }
                    }
                }

                // Switch front/rear camera
                CallRoundButton(
                    icon = Icons.Default.FlipCameraAndroid,
                    label = "Flip",
                    bg = JarvisColors.SurfaceElevated,
                    tint = JarvisColors.TextPrimary
                ) { vm.toggleCameraFacing() }

                // Primary Center Mic Button (LiveKit WebRTC / Crash-proof Tamil STT / Live RMS Glow)
                FloatingActionButton(
                    onClick = {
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
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }.onFailure {
                                vm.reportStatus("Unable to request microphone permission — enable it in Settings.")
                            }
                        }
                    },
                    containerColor = when {
                        state.isListening -> JarvisColors.Coral
                        liveKitConnected && state.liveKitState.micEnabled -> JarvisColors.Emerald
                        else -> JarvisColors.Cyan
                    },
                    contentColor = Color(0xFF031420),
                    shape = CircleShape,
                    modifier = Modifier.size(64.dp)
                ) {
                    Icon(
                        imageVector = when {
                            state.isListening -> Icons.Default.Stop
                            liveKitConnected && !state.liveKitState.micEnabled -> Icons.Default.MicOff
                            micActive -> Icons.Default.GraphicEq
                            else -> Icons.Default.Mic
                        },
                        contentDescription = if (state.isListening) "Stop listening" else "Speak Tamil",
                        modifier = Modifier.size(30.dp)
                    )
                }

                // Stop Speech / Toggle Mesh Overlay
                CallRoundButton(
                    icon = if (state.syncDiagnostics.audioDurationMs > 0L) Icons.Default.Stop else Icons.Default.GridOn,
                    label = if (state.syncDiagnostics.audioDurationMs > 0L) "Stop" else "Mesh",
                    bg = JarvisColors.SurfaceElevated,
                    tint = if (state.showDebugMesh) JarvisColors.Emerald else JarvisColors.TextPrimary
                ) {
                    if (state.syncDiagnostics.audioDurationMs > 0L) vm.stopSpeaking()
                    else vm.setDebugMeshVisible(!state.showDebugMesh)
                }

                // End / Resume call
                CallRoundButton(
                    icon = if (state.callActive) Icons.Default.CallEnd else Icons.Default.Call,
                    label = if (state.callActive) "End" else "Start",
                    bg = if (state.callActive) JarvisColors.Coral else JarvisColors.Emerald,
                    tint = Color.White
                ) { vm.toggleCallActive() }
            }

            Text(
                text = state.statusText,
                style = MaterialTheme.typography.labelSmall,
                color = JarvisColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun QuickDemoChip(label: String, onClick: () -> Unit) {
    SuggestionChip(
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        colors = SuggestionChipDefaults.suggestionChipColors(
            containerColor = Color(0xBB132640),
            labelColor = JarvisColors.Cyan
        ),
        border = SuggestionChipDefaults.suggestionChipBorder(
            enabled = true,
            borderColor = JarvisColors.CardBorder
        )
    )
}

@Composable
private fun CallRoundButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    bg: Color,
    tint: Color,
    onClick: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        IconButton(
            onClick = onClick,
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(bg)
                .border(1.dp, JarvisColors.CardBorder, CircleShape)
        ) {
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = JarvisColors.TextSecondary)
    }
}
