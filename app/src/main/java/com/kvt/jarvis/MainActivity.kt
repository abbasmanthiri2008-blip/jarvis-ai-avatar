package com.kvt.jarvis

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VideoCall
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kvt.jarvis.ui.screens.AvatarStudioScreen
import com.kvt.jarvis.ui.screens.ChatScreen
import com.kvt.jarvis.ui.screens.ModelHubScreen
import com.kvt.jarvis.ui.screens.SystemScreen
import com.kvt.jarvis.ui.screens.VideoCallScreen
import com.kvt.jarvis.ui.theme.JarvisColors
import com.kvt.jarvis.ui.theme.JarvisTheme

private enum class JarvisTab(val label: String, val icon: ImageVector) {
    CALL("Call", Icons.Default.VideoCall),
    CHAT("Chat", Icons.AutoMirrored.Filled.Chat),
    MODELS("Models", Icons.Default.Memory),
    STUDIO("Studio", Icons.Default.AutoFixHigh),
    SYSTEM("System", Icons.Default.Tune)
}

class MainActivity : ComponentActivity() {
    private val viewModel: JarvisViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        installCrashLogRecorder()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        setContent {
            JarvisTheme {
                JarvisAppRoot(viewModel)
            }
        }
    }

    private fun installCrashLogRecorder() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        if (prev?.javaClass?.name?.startsWith("com.kvt.jarvis") == true) return
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val trace = java.io.StringWriter().also { sw ->
                    throwable.printStackTrace(java.io.PrintWriter(sw))
                }.toString()
                val header = "Time: ${java.util.Date()}\nThread: ${thread.name}\n\n"
                java.io.File(filesDir, "last_crash.txt").writeText((header + trace).take(6000))
            } catch (_: Throwable) {}
            prev?.uncaughtException(thread, throwable)
        }
    }
}

@Composable
private fun JarvisAppRoot(vm: JarvisViewModel) {
    val state by vm.state.collectAsState()
    var activeTab by remember { mutableStateOf(JarvisTab.CALL) }
    val density = LocalDensity.current
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val imeVisible = imeBottomPx > 0

    // Prevent accidental app exit when backing out of mic listening or secondary tabs
    BackHandler(enabled = state.isListening || activeTab != JarvisTab.CALL) {
        if (state.isListening) {
            vm.stt.stop()
        } else if (activeTab != JarvisTab.CALL) {
            activeTab = JarvisTab.CALL
        }
    }

    Scaffold(
        containerColor = JarvisColors.Background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            AnimatedVisibility(
                visible = !imeVisible,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xF0050A15))
                        .navigationBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    NavigationBar(
                        containerColor = Color(0xFF0C1526),
                        tonalElevation = 0.dp,
                        windowInsets = WindowInsets(0, 0, 0, 0),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .border(1.dp, JarvisColors.CardBorder, RoundedCornerShape(24.dp))
                    ) {
                        JarvisTab.entries.forEach { tab ->
                            val selected = activeTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { activeTab = tab },
                                icon = {
                                    Icon(
                                        tab.icon,
                                        contentDescription = tab.label,
                                        modifier = Modifier.size(if (selected) 23.dp else 21.dp)
                                    )
                                },
                                label = {
                                    Text(
                                        tab.label,
                                        maxLines = 1,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = JarvisColors.Cyan,
                                    selectedTextColor = JarvisColors.Cyan,
                                    indicatorColor = Color(0xFF152946),
                                    unselectedIconColor = JarvisColors.TextSecondary,
                                    unselectedTextColor = JarvisColors.TextSecondary
                                )
                            )
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
        ) {
            when (activeTab) {
                JarvisTab.CALL -> VideoCallScreen(
                    state = state,
                    vm = vm,
                    onOpenStudio = { activeTab = JarvisTab.STUDIO },
                    onOpenPermissions = { activeTab = JarvisTab.SYSTEM }
                )
                JarvisTab.CHAT -> ChatScreen(
                    state = state,
                    vm = vm,
                    onJumpToAvatar = { activeTab = JarvisTab.CALL },
                    onOpenAiSettings = { activeTab = JarvisTab.MODELS },
                    onOpenPermissions = { activeTab = JarvisTab.SYSTEM }
                )
                JarvisTab.MODELS -> ModelHubScreen(
                    state = state,
                    vm = vm,
                    onOpenGeminiSettings = { activeTab = JarvisTab.SYSTEM }
                )
                JarvisTab.STUDIO -> AvatarStudioScreen(state = state, vm = vm)
                JarvisTab.SYSTEM -> SystemScreen(state = state, vm = vm)
            }
        }
    }

    // Explicit user confirmation dialog for Android automation actions
    state.pendingConfirmationActionId?.let { actionId ->
        val action = vm.automation.availableActions().firstOrNull { it.id == actionId }
        AlertDialog(
            containerColor = JarvisColors.SurfaceElevated,
            onDismissRequest = { vm.dismissAutomationConfirmation() },
            title = { Text("Confirm Action", color = JarvisColors.TextPrimary) },
            text = {
                Text(
                    "Allow JARVIS to execute: ${action?.title ?: actionId}?\n${action?.tamilSubtitle.orEmpty()}",
                    color = JarvisColors.TextSecondary
                )
            },
            confirmButton = {
                Button(onClick = { vm.confirmAutomationAction() }) { Text("Confirm") }
            },
            dismissButton = {
                TextButton(onClick = { vm.dismissAutomationConfirmation() }) { Text("Cancel") }
            }
        )
    }
}
