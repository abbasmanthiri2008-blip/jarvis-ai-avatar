package com.kvt.jarvis.ui.screens

import android.Manifest
import android.content.pm.PackageManager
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
import com.kvt.jarvis.avatar.AvatarExpression
import com.kvt.jarvis.avatar.AvatarGLSurfaceView
import com.kvt.jarvis.call.UserCameraPiPPreview
import com.kvt.jarvis.ui.theme.JarvisColors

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
        if (granted) vm.stt.start()
    }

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

        // Top HUD gradient + telemetry
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xCC060E1A), Color.Transparent)
                    )
                )
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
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
                            .background(if (state.callActive) JarvisColors.Emerald else JarvisColors.Amber)
                    )
                    Text(
                        "${state.settings.renderMode.shortLabel} • ${state.syncDiagnostics.currentFps} fps",
                        style = MaterialTheme.typography.labelSmall,
                        color = JarvisColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        color = Color(0xAA132640),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(
                            "${state.activeExpression.displayName} • ${state.activeExpression.tamilLabel}",
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = JarvisColors.Cyan
                        )
                    }
                    if (state.syncDiagnostics.audioDurationMs > 0L) {
                        Surface(
                            color = Color(0xAA132640),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text(
                                "Viseme: ${state.syncDiagnostics.activeViseme.name}",
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = JarvisColors.Violet
                            )
                        }
                    }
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
                        captureSnapshot = state.geminiVisionEnabled && state.aiProvider == com.kvt.jarvis.ai.AiProvider.CLOUD_GEMINI,
                        onSnapshotJpeg = vm::onCameraSnapshot,
                        modifier = Modifier.fillMaxSize()
                    )
                    val detected = state.userVisualContext.faceDetected
                    val visionBadge = if (state.geminiVisionEnabled && state.aiProvider == com.kvt.jarvis.ai.AiProvider.CLOUD_GEMINI)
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

        // Loading indicator if MediaPipe is locking 478 landmarks on a newly chosen portrait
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

        // Bottom gradient + caption + quick Tamil test chips + call controls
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
            if (state.lastSpokenCaption.isNotBlank()) {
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

            // Instant live Tamil speech & emotion demo strip (works right away out of the box!)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                QuickDemoChip("வணக்கம்! (Smile)") {
                    vm.speakWithAvatar(
                        "வணக்கம்! நான் உங்கள் JARVIS. இன்று உங்களுக்கு எப்படி உதவலாம்?",
                        AvatarExpression.HAPPY
                    )
                }
                QuickDemoChip("ஹாஹா! (Laugh)") {
                    vm.speakWithAvatar(
                        "ஹாஹா! அது மிகவும் அருமையான நகைச்சுவை. எனக்கு ரொம்ப பிடித்திருந்தது!",
                        AvatarExpression.LAUGHING
                    )
                }
                QuickDemoChip("சிந்தனை (Think)") {
                    vm.speakWithAvatar(
                        "சற்று யோசிக்கிறேன். உங்கள் கேள்விக்கு சிறந்த தமிழ் பதிலை கணக்கிடுகிறேன்.",
                        AvatarExpression.THINKING
                    )
                }
                QuickDemoChip("ஆச்சரியம் (Wow)") {
                    vm.speakWithAvatar(
                        "வாவ்! இது மிகவும் அற்புதமாக செயல்படுகிறது!",
                        AvatarExpression.SURPRISED
                    )
                }
            }

            // Main call control bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Camera toggle with explicit permission check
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

                // Primary Talk (Tamil STT -> Gemma 2 -> Synced Avatar)
                FloatingActionButton(
                    onClick = {
                        val granted = ContextCompat.checkSelfPermission(
                            context, Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (granted) vm.stt.start()
                        else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    containerColor = JarvisColors.Cyan,
                    contentColor = Color(0xFF031420),
                    shape = CircleShape,
                    modifier = Modifier.size(62.dp)
                ) {
                    Icon(Icons.Default.Mic, contentDescription = "Speak Tamil", modifier = Modifier.size(28.dp))
                }

                // Mute / Stop Speech
                CallRoundButton(
                    icon = if (state.syncDiagnostics.audioDurationMs > 0L) Icons.Default.Stop else Icons.Default.VolumeUp,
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

            // Status strip
            Text(
                text = "${state.statusText} • ${state.portraitStatus}",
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
