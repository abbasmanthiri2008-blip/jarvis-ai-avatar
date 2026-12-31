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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.kvt.jarvis.JarvisUiState
import com.kvt.jarvis.JarvisViewModel
import com.kvt.jarvis.R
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
    onOpenStudio: () -> Unit,
    onOpenPermissions: () -> Unit = {}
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
        if (!granted) vm.reportStatus("Camera permission needed — tap Shield icon to enable.")
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) vm.toggleVoiceListening()
        else vm.reportStatus("Microphone permission needed — tap Shield icon to enable.")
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

        // Subtle top vignette gradient
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(126.dp)
                .background(Brush.verticalGradient(listOf(Color(0xD904070F), Color.Transparent)))
        )

        // Premium glass top HUD
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xBF091221))
                        .border(1.dp, JarvisColors.CardBorderGlow.copy(alpha = 0.7f), RoundedCornerShape(22.dp))
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.jarvis_logo_mark),
                        contentDescription = "JARVIS",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                    )
                    Box(
                        Modifier
                            .size(7.dp)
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
                            liveKitConnected -> "LIVEKIT • ${state.syncDiagnostics.currentFps} fps"
                            state.isListening -> "LISTENING • ${state.syncDiagnostics.currentFps} fps"
                            else -> "J.A.R.V.I.S • ${state.syncDiagnostics.currentFps} fps"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = JarvisColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    val hs = state.aiHealthStatus
                    val hsColor = when (hs) {
                        com.kvt.jarvis.AiHealthStatus.ONLINE -> JarvisColors.Emerald
                        com.kvt.jarvis.AiHealthStatus.WORKING -> JarvisColors.Cyan
                        com.kvt.jarvis.AiHealthStatus.QUEUED -> JarvisColors.Amber
                        com.kvt.jarvis.AiHealthStatus.SPEAKING -> JarvisColors.Gold
                        com.kvt.jarvis.AiHealthStatus.OFFLINE -> JarvisColors.Amber
                        com.kvt.jarvis.AiHealthStatus.ERROR -> JarvisColors.Coral
                    }
                    Surface(
                        color = Color(0xCC0D182B),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.border(1.dp, hsColor.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
                    ) {
                        Text(
                            hs.shortLabel,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = hsColor,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Surface(
                        color = Color(0xBB0D182B),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.border(1.dp, JarvisColors.CardBorder, RoundedCornerShape(14.dp))
                    ) {
                        Text(
                            "${state.activeExpression.displayName} • ${state.activeExpression.tamilLabel}",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = JarvisColors.Cyan
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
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
                                .background(Color(0xAA04070F))
                                .padding(vertical = 2.dp, horizontal = 6.dp),
                            maxLines = 1
                        )
                    }
                } else {
                    IconButton(
                        onClick = onOpenPermissions,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color(0xBF091221))
                            .border(1.dp, JarvisColors.CardBorder, CircleShape)
                    ) {
                        Icon(
                            Icons.Default.Security,
                            contentDescription = "Permissions Center",
                            tint = JarvisColors.Cyan,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(
                        onClick = onOpenStudio,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color(0xBF091221))
                            .border(1.dp, JarvisColors.CardBorder, CircleShape)
                    ) {
                        Icon(
                            Icons.Default.AutoFixHigh,
                            contentDescription = "Avatar Studio",
                            tint = JarvisColors.Cyan,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        if (state.portraitLoading) {
            Surface(
                color = Color(0xDD091221),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .align(Alignment.Center)
                    .border(1.dp, JarvisColors.CardBorderGlow, RoundedCornerShape(18.dp))
            ) {
                Row(
                    modifier = Modifier.padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(Modifier.size(22.dp), color = JarvisColors.Cyan, strokeWidth = 2.dp)
                    Text(state.portraitStatus, color = JarvisColors.TextPrimary, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        // Premium bottom call dock
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color(0xCC04070F), Color(0xF504070F))
                    )
                )
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (state.isListening) {
                Surface(
                    color = Color(0xDD0E1D33),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, JarvisColors.Emerald.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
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
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                            color = JarvisColors.Emerald,
                            trackColor = JarvisColors.SurfaceElevated
                        )
                    }
                }
            } else if (state.lastSpokenCaption.isNotBlank()) {
                Surface(
                    color = Color(0xCC0A1324),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, JarvisColors.CardBorder, RoundedCornerShape(16.dp))
                ) {
                    Text(
                        text = state.lastSpokenCaption,
                        color = JarvisColors.TextPrimary,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)
                    )
                }
            }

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
                    vm.speakWithAvatar("ஹாஹா! அது நன்றாக இருந்தது சார்.", AvatarExpression.LAUGHING)
                }
                QuickDemoChip("சிந்தனை") {
                    vm.speakWithAvatar("ஒரு நொடி சார், உடனே கணக்கிடுகிறேன்.", AvatarExpression.THINKING)
                }
                QuickDemoChip(if (liveKitConnected) "LiveKit ON" else "LiveKit Voice") {
                    vm.toggleLiveKitCall()
                }
            }

            Surface(
                color = Color(0xD90A1322),
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, JarvisColors.CardBorder, RoundedCornerShape(28.dp))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CallRoundButton(
                        icon = if (state.settings.enableUserCameraContext && cameraGranted)
                            Icons.Default.Videocam else Icons.Default.VideocamOff,
                        label = if (state.settings.enableUserCameraContext && cameraGranted) "Cam On" else "Cam Off",
                        bg = if (state.settings.enableUserCameraContext && cameraGranted)
                            JarvisColors.SurfaceElevated else Color(0xFF131D2E),
                        tint = if (state.settings.enableUserCameraContext && cameraGranted)
                            JarvisColors.Cyan else JarvisColors.TextSecondary
                    ) {
                        if (!cameraGranted) {
                            runCatching { camPermissionLauncher.launch(Manifest.permission.CAMERA) }
                                .onFailure { vm.reportStatus("Enable Camera in System → Permissions.") }
                        } else {
                            vm.updateSettings { it.copy(enableUserCameraContext = !it.enableUserCameraContext) }
                        }
                    }

                    CallRoundButton(
                        icon = Icons.Default.FlipCameraAndroid,
                        label = "Flip",
                        bg = JarvisColors.SurfaceElevated,
                        tint = JarvisColors.TextPrimary
                    ) { vm.toggleCameraFacing() }

                    val callHaptics = androidx.compose.ui.platform.LocalHapticFeedback.current
                    // Center Mic Button with glowing halo ring
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .border(
                                width = 2.dp,
                                color = when {
                                    state.isListening -> JarvisColors.Coral.copy(alpha = 0.65f)
                                    liveKitConnected && state.liveKitState.micEnabled -> JarvisColors.Emerald.copy(alpha = 0.65f)
                                    else -> JarvisColors.Cyan.copy(alpha = 0.35f)
                                },
                                shape = CircleShape
                            )
                            .padding(4.dp)
                    ) {
                        FloatingActionButton(
                            onClick = {
                                callHaptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                val granted = try {
                                    ContextCompat.checkSelfPermission(
                                        context, Manifest.permission.RECORD_AUDIO
                                    ) == PackageManager.PERMISSION_GRANTED
                                } catch (_: Throwable) {
                                    false
                                }
                                if (granted) vm.toggleVoiceListening()
                                else runCatching { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }
                                    .onFailure { vm.reportStatus("Enable Mic in System → Permissions.") }
                            },
                            containerColor = when {
                                state.isListening -> JarvisColors.Coral
                                liveKitConnected && state.liveKitState.micEnabled -> JarvisColors.Emerald
                                else -> JarvisColors.Cyan
                            },
                            contentColor = Color(0xFF02111D),
                            shape = CircleShape,
                            modifier = Modifier.fillMaxSize()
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
                    }

                    CallRoundButton(
                        icon = if (state.syncDiagnostics.audioDurationMs > 0L) Icons.Default.Stop else Icons.Default.GridOn,
                        label = if (state.syncDiagnostics.audioDurationMs > 0L) "Stop" else "Mesh",
                        bg = JarvisColors.SurfaceElevated,
                        tint = if (state.showDebugMesh) JarvisColors.Emerald else JarvisColors.TextPrimary
                    ) {
                        if (state.syncDiagnostics.audioDurationMs > 0L) vm.stopSpeaking()
                        else vm.setDebugMeshVisible(!state.showDebugMesh)
                    }

                    CallRoundButton(
                        icon = if (state.callActive) Icons.Default.CallEnd else Icons.Default.Call,
                        label = if (state.callActive) "End" else "Start",
                        bg = if (state.callActive) JarvisColors.Coral else JarvisColors.Emerald,
                        tint = Color.White
                    ) { vm.toggleCallActive() }
                }
            }

            Text(
                text = state.statusText,
                style = MaterialTheme.typography.labelSmall,
                color = JarvisColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 4.dp)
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
            containerColor = Color(0xCC0D182B),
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
                .size(46.dp)
                .clip(CircleShape)
                .background(bg)
                .border(1.dp, JarvisColors.CardBorder, CircleShape)
        ) {
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(21.dp))
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = JarvisColors.TextSecondary)
    }
}
